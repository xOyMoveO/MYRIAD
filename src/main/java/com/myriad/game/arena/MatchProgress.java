package com.myriad.game.arena;

import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.training.TrainingMode;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** World-local checkpoint; player progression uses Fabric's persistent attachment. */
public final class MatchProgress {
    // Fabric may run the normal shutdown callbacks after SERVER_STARTED throws.
    // A server may replace its checkpoint only after it has finished loading it.
    private static MinecraftServer writableServer;
    private static long generation;
    private static final java.util.Map<MinecraftServer,Long> restored=new java.util.WeakHashMap<>();
    public static final Gson JSON = new GsonBuilder().enableComplexMapKeySerialization().create();
    private static Path path(MinecraftServer s) { return s.getWorldPath(LevelResource.ROOT).resolve("myriad_fabric_match.json"); }
    public static void save(MinecraftServer server) { persist(server); }

    static boolean persist(MinecraftServer server) {
        if (Boolean.getBoolean("myriad.combatTests") || com.myriad.game.ai.MatchControl.recovering()) return true;
        if (server != writableServer || GameManager.get()==null) return false;
        try {
            JsonObject root = checkpoint();
            Path target=path(server), temp=Files.createTempFile(target.getParent(),"myriad-match-",".tmp");
            try {
                Files.writeString(temp,JSON.toJson(root));
                try { Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
                catch(java.nio.file.AtomicMoveNotSupportedException e) { Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING); }
            } finally { Files.deleteIfExists(temp); }
            return true;
        } catch(Exception e) {
            com.myriad.Myriad.LOGGER.error("Unable to save match checkpoint",e);
            return false;
        }
    }

    public static JsonObject checkpoint() {
        var root = new JsonObject();
        root.addProperty("version", 2);
        root.addProperty("generation",++generation);
        if (com.myriad.game.ai.MatchControl.active() && GameManager.get().getPhase()!=GameManager.Phase.ENDED
                && GameManager.get().getPhase()!=GameManager.Phase.WAITING) {
            root.add("controllers",com.myriad.game.ai.MatchControl.checkpoint(GameManager.get().serverForCheckpoint()));
        }
        root.addProperty("enabled", ModState.isEnabled());
        if (ModState.isEnabled()) root.addProperty("session", ModState.session());
        root.addProperty("arena", MatchArena.active().id);
        root.addProperty("training", TrainingMode.isEnabled());
        root.addProperty("noCooldown", TrainingMode.isNoCooldown());
        root.addProperty("noGoldCost", TrainingMode.isNoGoldCost());
        root.addProperty("noMana", TrainingMode.isNoMana());
        boolean aiMatchActive = !com.myriad.game.duel.Duels.active() && GameManager.get() != null
                && GameManager.get().isAiMatch()
                && GameManager.get().getPhase() != GameManager.Phase.WAITING;
        if (aiMatchActive) {
            root.addProperty("aiMatch", true);
        }
        root.add("match", GameManager.snapshot());
        root.add("lanes", LaneSystem.snapshot());
        root.add("monsters", MonsterManager.snapshot());
        root.add("respawns", HeroRespawnSystem.snapshot());
        return root;
    }

    public static void load(MinecraftServer server) {
        writableServer = null;
        // A local/LAN match belongs to the host's current world session.
        // Never resume it when the host opens the world again.
        if (!server.isDedicatedServer()) {
            openHostSession(server);
            writableServer = server;
            return;
        }
        if (Boolean.getBoolean("myriad.combatTests")) return;
        if (Files.notExists(path(server))) {
            writableServer = server;
            return;
        }
        try {
            restoreCheckpoint(server, JSON.fromJson(Files.readString(path(server)), JsonObject.class));
            writableServer = server;
        } catch(Exception e) { throw new IllegalStateException("Failed to restore myriad_fabric_match.json; preserve the checkpoint before retrying",e); }
    }

    public static void restoreCheckpoint(MinecraftServer server, JsonObject root) {
        if (root.has("arena") && !root.get("arena").getAsString().equals(MatchArena.active().id))
            throw new IllegalStateException("Checkpoint arena does not match available map configuration");
        boolean savedAiMatch = root.has("aiMatch") && root.get("aiMatch").getAsBoolean();
        if (!savedAiMatch && root.has("match") && root.get("match").isJsonObject()) {
            var mObj = root.getAsJsonObject("match");
            savedAiMatch = mObj.has("aiMatch") && mObj.get("aiMatch").getAsBoolean();
        }
        boolean frozen = hasFrozenResult(root);
        boolean current=root.has("controllers") && root.has("version") && root.get("version").getAsInt()==2;
        long seq=root.has("generation")?root.get("generation").getAsLong():0;
        if (current && restored.getOrDefault(server,-1L)>=seq) return;
        generation=Math.max(generation,seq);
        boolean oldActive=!current && (!root.has("version") || root.get("version").getAsInt()<2)
                && root.has("match") && root.getAsJsonObject("match").has("phase")
                && !"WAITING".equals(root.getAsJsonObject("match").get("phase").getAsString());
        if (!current && (savedAiMatch || oldActive) && !frozen) {
            if (MatchArena.cloudforge()) CloudforgeEvents.close(MatchArena.arenaLevel(server));
            // Unfinished AI matches are never resumed across restarts: mark no-fault abort and return humans to lobby.
            GameManager.abortRestoredAiMatch(root.get("match"), server);
            ModState.resume(root.get("enabled").getAsBoolean(), root.has("session") ? root.get("session").getAsString() : "");
            TrainingMode.setEnabled(false);
            TrainingMode.setNoCooldown(false);
            TrainingMode.setNoGoldCost(false);
            TrainingMode.setNoMana(false);
            HeroRespawnSystem.clear();
            net.minecraft.server.level.ServerLevel arena = MatchArena.arenaLevel(server);
            if (arena != null) {
                LaneSystem.tick(arena);
            }
            return;
        }
        // Only the immutable result and the original ending deadline survive. Neither AI
        // controllers nor live objectives are restored and endMatch is never evaluated again.
        if (savedAiMatch || current) com.myriad.game.ai.AiMatchRuntime.cleanup(server);
        GameManager.restore(root.get("match"), server);
        ModState.resume(root.get("enabled").getAsBoolean(), root.has("session") ? root.get("session").getAsString() : "");
        TrainingMode.setEnabled(root.has("training") && root.get("training").getAsBoolean());
        TrainingMode.setNoCooldown(root.has("noCooldown") && root.get("noCooldown").getAsBoolean());
        TrainingMode.setNoGoldCost(root.has("noGoldCost") && root.get("noGoldCost").getAsBoolean());
        TrainingMode.setNoMana(root.has("noMana") && root.get("noMana").getAsBoolean());
        if (ModState.isEnabled() && GameManager.get().getPhase() == GameManager.Phase.PLAYING) {
            net.minecraft.server.level.ServerLevel arena = MatchArena.arenaLevel(server);
            if (arena != null) {
                LaneSystem.restore(arena, root.getAsJsonObject("lanes"));
                MonsterManager.restore(arena, root.getAsJsonObject("monsters"));
            }
        }
        if (ModState.isEnabled() && (GameManager.get().getPhase() == GameManager.Phase.PLAYING || frozen)) {
            HeroRespawnSystem.restore(root.get("respawns"));
        }
        if (current && !frozen && ModState.isEnabled()) {
            com.myriad.game.lobby.MatchRooms.clear();
            try {
                com.myriad.game.ai.MatchControl.restore(server,root.get("controllers"));
                restored.put(server,seq);
            } catch (RuntimeException failure) {
                com.myriad.Myriad.LOGGER.error("Cannot restore room generation {}",seq,failure);
                try {
                    var path=path(server);
                    if (Files.isRegularFile(path)) Files.copy(path,path.resolveSibling("myriad_failed_match_"+seq+".json"));
                } catch (Exception copyFailure) { failure.addSuppressed(copyFailure); }
                GameManager.abortRestoredAiMatch(root.get("match"),server);
                HeroRespawnSystem.clear();
            }
        }
    }

    private static boolean hasFrozenResult(JsonObject root) {
        if (!(root.get("match") instanceof JsonObject match)
                || !(match.get("phase") instanceof com.google.gson.JsonPrimitive phase)
                || !GameManager.Phase.ENDED.name().equals(phase.getAsString())
                || !(match.get("pendingResults") instanceof JsonObject result)) return false;
        return result.get("entries") instanceof com.google.gson.JsonArray rows && !rows.isEmpty();
    }

    /** Host leaving a local/LAN world ends the session before the final checkpoint. */
    public static void onServerStopping(MinecraftServer server) {
        try {
            if (!server.isDedicatedServer()) endHostSession(server);
            save(server);
        } finally {
            if (writableServer == server) writableServer = null;
        }
    }

    /** Local/LAN world sessions intentionally do not resume a checkpoint. */
    public static void openHostSession(MinecraftServer server) {
        if (MatchArena.cloudforge()) CloudforgeEvents.close(MatchArena.arenaLevel(server));
        ModState.setEnabled(false);
        TrainingMode.setEnabled(false);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoGoldCost(false);
        TrainingMode.setNoMana(false);
        HeroRespawnSystem.clear();
        com.myriad.player.PlayerLifecycleSystem.clearModGeneratedState(server);
        ModEntityTracker.clearGenerated(server);
    }

    public static void endHostSession(MinecraftServer server) {
        if (MatchArena.cloudforge()) CloudforgeEvents.close(MatchArena.arenaLevel(server));
        com.myriad.game.ai.AiMatchRuntime.cleanup(server);
        GameManager.create();
        GameManager.get().setServer(server);
        HeroRespawnSystem.clear();
        net.minecraft.server.level.ServerLevel arena = MatchArena.arenaLevel(server);
        if (arena != null) LaneSystem.tick(arena);
    }
}
