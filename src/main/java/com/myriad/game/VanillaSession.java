package com.myriad.game;

import com.myriad.game.arena.MatchArena;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.training.TrainingGroundMap;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.myriad.player.PlayerNames;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** The player's ordinary loadout and origin location are saved until returned. */
public final class VanillaSession {
    private record Origin(
            Optional<ResourceKey<Level>> dimension,
            Optional<Double> x,
            Optional<Double> y,
            Optional<Double> z,
            Optional<Float> yaw,
            Optional<Float> pitch) {
        private static final Origin EMPTY = new Origin(
                Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());

        private static final MapCodec<Origin> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Level.RESOURCE_KEY_CODEC.optionalFieldOf("dimension").forGetter(Origin::dimension),
                Codec.DOUBLE.optionalFieldOf("x").forGetter(Origin::x),
                Codec.DOUBLE.optionalFieldOf("y").forGetter(Origin::y),
                Codec.DOUBLE.optionalFieldOf("z").forGetter(Origin::z),
                Codec.FLOAT.optionalFieldOf("yaw").forGetter(Origin::yaw),
                Codec.FLOAT.optionalFieldOf("pitch").forGetter(Origin::pitch)
        ).apply(instance, Origin::new));

        private static Origin capture(ServerPlayer player) {
            ResourceKey<Level> dim = player.level().dimension();
            if (isSpecialDimension(dim)) {
                // Preserve a player's pre-lobby origin if they entered myriad:lobby before mod/session capture.
                if (LobbyMap.KEY.equals(dim)) {
                    Origin preLobby = readPreLobbyOrigin(player);
                    if (preLobby.dimension().isPresent()) return preLobby;
                }
                return EMPTY;
            }
            return new Origin(
                    Optional.of(dim),
                    Optional.of(player.getX()),
                    Optional.of(player.getY()),
                    Optional.of(player.getZ()),
                    Optional.of(player.getYRot()),
                    Optional.of(player.getXRot()));
        }
    }

    private record Snapshot(
            String session,
            List<ItemStack> items,
            List<MobEffectInstance> effects,
            int slot,
            int mode,
            float health,
            int food,
            float saturation,
            int xp,
            int level,
            float progress,
            Optional<String> team,
            Origin origin) {
        private static final Codec<Snapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("session").forGetter(Snapshot::session),
                ItemStack.OPTIONAL_CODEC.listOf().fieldOf("items").forGetter(Snapshot::items),
                MobEffectInstance.CODEC.listOf().fieldOf("effects").forGetter(Snapshot::effects),
                Codec.INT.fieldOf("slot").forGetter(Snapshot::slot),
                Codec.INT.fieldOf("mode").forGetter(Snapshot::mode),
                Codec.FLOAT.fieldOf("health").forGetter(Snapshot::health),
                Codec.INT.fieldOf("food").forGetter(Snapshot::food),
                Codec.FLOAT.fieldOf("saturation").forGetter(Snapshot::saturation),
                Codec.INT.fieldOf("xp").forGetter(Snapshot::xp),
                Codec.INT.fieldOf("level").forGetter(Snapshot::level),
                Codec.FLOAT.fieldOf("progress").forGetter(Snapshot::progress),
                Codec.STRING.optionalFieldOf("team").forGetter(Snapshot::team),
                Origin.MAP_CODEC.forGetter(Snapshot::origin)
        ).apply(instance, Snapshot::new));
    }

    private static final String BEFORE_LOBBY_KEY = "myriad_before_lobby";

    private static final AttachmentType<Snapshot> SAVED = AttachmentRegistry.create(
            Identifier.parse("myriad:vanilla_session"), builder -> builder.persistent(Snapshot.CODEC).copyOnDeath());

    private VanillaSession() {}

    /** Register the persistent type before player data is decoded. */
    public static void initialize() {}

    private static boolean isSpecialDimension(ResourceKey<Level> dimension) {
        if (dimension == null) return false;
        return LobbyMap.KEY.equals(dimension)
                || TrainingGroundMap.KEY.equals(dimension)
                || MatchArena.ARENA_3V3_KEY.equals(dimension)
                || MatchArena.isLegacyMyriadDimension(dimension.identifier());
    }

    public static boolean hasSnapshot(ServerPlayer player) {
        return player != null && ((AttachmentTarget) player).getAttached(SAVED) != null;
    }

    public static void capture(ServerPlayer player) {
        var target = (AttachmentTarget) player;
        Snapshot previous = target.getAttached(SAVED);
        if (previous != null) {
            if (previous.session().equals(ModState.session())) return;
            // This player was offline for both closing the previous session and opening this one.
            restore(player);
        }
        // Closing even the personal inventory returns its 2x2 crafting inputs and carried stack.
        player.closeContainer();
        var inventory = player.getInventory();
        var items = new ArrayList<ItemStack>(inventory.getContainerSize());
        for (int i = 0; i < inventory.getContainerSize(); i++) items.add(inventory.getItem(i).copy());
        var effects = player.getActiveEffects().stream().map(MobEffectInstance::new).toList();
        var team = player.getTeam();
        target.setAttached(SAVED, new Snapshot(
                ModState.session(),
                List.copyOf(items),
                effects,
                inventory.getSelectedSlot(),
                player.gameMode.getGameModeForPlayer().getId(),
                player.getHealth(),
                player.getFoodData().getFoodLevel(),
                player.getFoodData().getSaturationLevel(),
                player.totalExperience,
                player.experienceLevel,
                player.experienceProgress,
                team == null ? Optional.empty() : Optional.of(team.getName()),
                Origin.capture(player)));
    }

    public static void restore(ServerPlayer player) {
        restore(player, true);
    }

    /** Restores vanilla inventory/effects/attributes/gamemode/team, optionally skipping origin teleport. */
    public static void restoreWithoutTeleport(ServerPlayer player) {
        restore(player, false);
    }

    private static void restore(ServerPlayer player, boolean teleportToOrigin) {
        com.myriad.game.lobby.MatchSpectators.restoreMode(player);
        Origin preLobby = readPreLobbyOrigin(player);
        com.myriad.player.EntityState.data(player).remove(BEFORE_LOBBY_KEY);
        var target = (AttachmentTarget) player;
        Snapshot saved = target.getAttached(SAVED);
        if (saved == null) {
            if (teleportToOrigin && LobbyMap.isLobby(player.level())) {
                teleportToOrigin(player, preLobby, true);
            }
            return;
        }
        com.myriad.player.PlayerDataProvider.set(player, new com.myriad.player.PlayerData());
        com.myriad.character.CharacterType.applyVanillaAttributes(player);
        player.setCamera(player);
        player.setGameMode(GameType.byId(saved.mode()));
        var inventory = player.getInventory();
        inventory.clearContent();
        for (int i = 0; i < saved.items().size() && i < inventory.getContainerSize(); i++) {
            inventory.setItem(i, saved.items().get(i).copy());
        }
        inventory.setSelectedSlot(saved.slot());
        player.removeAllEffects();
        for (var effect : saved.effects()) player.addEffect(new MobEffectInstance(effect));
        player.setHealth(Math.min(saved.health(), player.getMaxHealth()));
        player.getFoodData().setFoodLevel(saved.food());
        player.getFoodData().setSaturation(saved.saturation());
        player.totalExperience = saved.xp();
        player.experienceLevel = saved.level();
        player.experienceProgress = saved.progress();
        var board = player.level().getServer().getScoreboard();
        board.removePlayerFromTeam(player.getScoreboardName());
        saved.team().map(board::getPlayerTeam).ifPresent(team -> board.addPlayerToTeam(player.getScoreboardName(), team));
        player.containerMenu.broadcastChanges();
        PlayerNames.refresh(player);
        target.removeAttached(SAVED);
        if (teleportToOrigin) {
            teleportToOrigin(player, saved.origin(), LobbyMap.isLobby(player.level()));
        }
    }

    private static Origin readPreLobbyOrigin(ServerPlayer player) {
        return com.myriad.player.EntityState.data(player).getCompound(BEFORE_LOBBY_KEY)
                .flatMap(tag -> tag.read("origin", Origin.MAP_CODEC.codec()))
                .filter(origin -> origin.dimension().filter(d -> !isSpecialDimension(d)).isPresent())
                .orElse(Origin.EMPTY);
    }

    public static void recordPreLobbyLocation(ServerPlayer player) {
        Origin origin = Origin.capture(player);
        if (origin.dimension().isEmpty()) return;
        var tag = new net.minecraft.nbt.CompoundTag();
        tag.store("origin", Origin.MAP_CODEC.codec(), origin);
        com.myriad.player.EntityState.data(player).put(BEFORE_LOBBY_KEY, tag);
    }

    public static boolean teleportToSavedOriginOrSpawn(ServerPlayer player) {
        Origin preLobby = readPreLobbyOrigin(player);
        com.myriad.player.EntityState.data(player).remove(BEFORE_LOBBY_KEY);
        if (preLobby.dimension().isPresent()) {
            return teleportToOrigin(player, preLobby, true);
        }
        Snapshot saved = ((AttachmentTarget) player).getAttached(SAVED);
        return teleportToOrigin(player, saved == null ? Origin.EMPTY : saved.origin(), true);
    }

    private static boolean teleportToOrigin(ServerPlayer player, Origin origin, boolean fallbackToOverworldSpawn) {
        var server = player.level().getServer();
        ServerLevel targetLevel = origin.dimension()
                .filter(dim -> !isSpecialDimension(dim))
                .map(server::getLevel)
                .orElse(null);
        if (targetLevel != null
                && origin.x().filter(Double::isFinite).isPresent()
                && origin.y().filter(Double::isFinite).isPresent()
                && origin.z().filter(Double::isFinite).isPresent()) {
            double x = origin.x().get();
            double y = origin.y().get();
            double z = origin.z().get();
            float yaw = origin.yaw().filter(Float::isFinite).orElse(player.getYRot());
            float pitch = origin.pitch().filter(Float::isFinite).orElse(player.getXRot());
            player.setCamera(player);
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            boolean moved = player.teleportTo(targetLevel, x, y, z, Set.of(), yaw, pitch, true);
            player.setYRot(yaw);
            player.setXRot(pitch);
            return moved;
        }
        if (!fallbackToOverworldSpawn) return false;
        ServerLevel overworld = server.overworld();
        var respawn = overworld.getRespawnData();
        var pos = respawn.pos();
        player.setCamera(player);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        boolean moved = player.teleportTo(overworld, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
                Set.of(), respawn.yaw(), respawn.pitch(), true);
        player.setYRot(respawn.yaw());
        player.setXRot(respawn.pitch());
        return moved;
    }
}
