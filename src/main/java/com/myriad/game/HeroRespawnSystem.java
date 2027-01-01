package com.myriad.game;

import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.network.payload.SpectatorTargetPayload;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.network.Packets;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 本局死亡等待：临时旁观队友，倒计时结束固定恢复冒险模式。 */
public final class HeroRespawnSystem {
    private record Waiting(long until, Vec3 point, GameType mode, UUID target) {}
    private static final Map<UUID, Waiting> WAITING = new HashMap<>();
    private HeroRespawnSystem() {}
    public static void delay(long ticks) {
        WAITING.replaceAll((id,w)->GameManager.get().isParticipant(id) ?
                new Waiting(w.until+ticks,w.point,w.mode,w.target):w);
    }
    public static void clear() { WAITING.clear(); }
    public static boolean isWaiting(ServerPlayer player) { return WAITING.containsKey(player.getUUID()); }
    public static long deadline(UUID id) {
        Waiting waiting = WAITING.get(id);
        return waiting == null ? -1 : waiting.until();
    }

    public static ServerPlayer followedAlly(ServerPlayer player) {
        var waiting = WAITING.get(player.getUUID());
        if (waiting == null || !(player.getCamera() instanceof ServerPlayer teammate)
                || !teammate.getUUID().equals(waiting.target()) || !isEligibleAlly(player, teammate)) return null;
        return teammate;
    }
    public static com.google.gson.JsonElement snapshot() { return MatchProgress.JSON.toJsonTree(WAITING); }
    public static void restore(com.google.gson.JsonElement json) {
        WAITING.clear();
        if(json!=null) WAITING.putAll(MatchProgress.JSON.fromJson(json,
                new com.google.gson.reflect.TypeToken<Map<UUID,Waiting>>(){}.getType()));
    }
    public static void reset(net.minecraft.server.MinecraftServer server) {
        reset(server, java.util.List.copyOf(WAITING.keySet()));
    }
    public static void reset(net.minecraft.server.MinecraftServer server, java.util.Collection<UUID> participants) {
        for (UUID id : participants) {
            ServerPlayer player = com.myriad.game.ai.AiMatchRuntime.resolveHero(server, id);
            if (player == null) {
                WAITING.remove(id);
                continue;
            }
            Waiting waiting = WAITING.remove(player.getUUID());
            if (waiting != null) {
                player.setCamera(player);
                Packets.sendToPlayer(player, new SpectatorTargetPayload(false, ""));
                player.setGameMode(GameType.ADVENTURE);
                player.setHealth(player.getMaxHealth());
                PlayerDataProvider.get(player).setBuff("hero_respawn", 0);
            }
        }
    }
    public static int waitTicks(int heroLevel, boolean respawnRune) {
        int ticks = levelWaitTicks(heroLevel);
        return respawnRune ? Math.max(20, ticks / 2) : ticks;
    }

    private static int levelWaitTicks(int heroLevel) {
        int level = Math.clamp(heroLevel, 1, 20);
        return (2 * Math.min(15, level) + 7) * 20 + Math.max(0, level - 15) * 32;
    }

    public static int timeFloorTicks(long elapsedTicks, MatchTempo tempo) {
        if (tempo == null || !tempo.usesTimeFloorRespawn()) return 0;
        long safeElapsed = Math.max(0L, elapsedTicks);
        long start = 6L * 60 * 20;
        if (safeElapsed < start) return 0;
        long rampEnd = 15L * 60 * 20;
        int seconds;
        if (safeElapsed <= rampEnd) {
            double progress = (safeElapsed - start) / (double) (rampEnd - start);
            seconds = (int) Math.round(18.0 + 32.0 * progress);
        } else {
            long extraMinutes = (safeElapsed - rampEnd) / (60L * 20);
            seconds = (int) Math.min(55L, 50L + extraMinutes);
        }
        return seconds * 20;
    }

    public static int waitTicks(int heroLevel, long elapsedTicks, MatchTempo tempo, boolean respawnRune) {
        int ticks = Math.max(levelWaitTicks(heroLevel), timeFloorTicks(elapsedTicks, tempo));
        return respawnRune ? Math.max(20, ticks / 2) : ticks;
    }

    public static int waitTicks(int heroLevel, long elapsedTicks, boolean respawnRune) {
        return waitTicks(heroLevel, elapsedTicks, GameManager.combatTempo(), respawnRune);
    }

    public static void begin(ServerPlayer player) {
        begin(player, false);
    }

    private static ServerLevel respawnLevel(ServerPlayer player) {
        var server = player.level().getServer();
        if (TrainingGround.isTraining(player)) return player.level();
        ServerLevel arena = MatchArena.arenaLevel(server);
        return arena != null ? arena : player.level();
    }

    /** Ensures a reconnecting player waiting for respawn is placed in the arena dimension as spectator. */
    public static void onReconnect(ServerPlayer player) {
        Waiting waiting = WAITING.get(player.getUUID());
        if (waiting == null) return;
        ServerLevel arena = respawnLevel(player);
        if (player.level() != arena) {
            player.teleportTo(arena, waiting.point.x, waiting.point.y, waiting.point.z,
                    java.util.Set.of(), player.getYRot(), player.getXRot(), true);
        } else {
            player.teleportTo(waiting.point.x, waiting.point.y, waiting.point.z);
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.setGameMode(GameType.SPECTATOR);
        selectFirstTarget(player, true);
    }

    public static void begin(ServerPlayer player, boolean fromVoid) {
        var data = PlayerDataProvider.get(player);
        var fountain = LaneSystem.fountainPoint(data.getFaction());
        if (fountain == null && fromVoid) {
            fountain = LaneSystem.respawnPoint(data.getFaction());
            if (fountain == null) fountain = respawnLevel(player).getRespawnData().pos();
        }
        Vec3 point = fountain == null ? player.position() : Vec3.atBottomCenterOf(fountain).add(0, 1, 0);
        boolean respawnRune = data.getBuff("rune_realm_respawn") > 0;
        var match = GameManager.get();
        long elapsed = TrainingGround.isTraining(player) || match == null || match.getPhase() != GameManager.Phase.PLAYING
                ? 0L
                : Math.max(0L, match.getMatchElapsedTicks(player.level().getServer().overworld().getGameTime()));
        int ticks = waitTicks(data.getLevel(), elapsed, GameManager.combatTempo(), respawnRune);
        if (respawnRune) data.setBuff("rune_realm_respawn", 0);
        WAITING.put(player.getUUID(), new Waiting(player.level().getServer().overworld().getGameTime() + ticks,
                point, GameType.ADVENTURE, null));
        player.setHealth(1);
        player.setGameMode(GameType.SPECTATOR);
        player.setCamera(player);
        if (fromVoid) {
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
        }
        ServerLevel targetLevel = respawnLevel(player);
        if (player.level() != targetLevel) {
            player.teleportTo(targetLevel, point.x, point.y, point.z,
                    java.util.Set.of(), player.getYRot(), player.getXRot(), true);
        } else {
            player.teleportTo(point.x, point.y, point.z);
        }
        data.setBuff("hero_respawn", ticks);
        PlayerDataProvider.syncToClient(player);
        selectFirstTarget(player, true);
    }

    /** 左键切换到下一名仍存活的同阵营玩家；请求仅在死亡等待状态内有效。 */
    public static void cycleTarget(ServerPlayer player) {
        Waiting waiting = WAITING.get(player.getUUID());
        if (waiting == null || !player.isSpectator()) return;
        List<ServerPlayer> allies = eligibleAllies(player);
        if (allies.isEmpty()) {
            attach(player, waiting, null, true);
            return;
        }
        int current = -1;
        for (int i = 0; i < allies.size(); i++) {
            if (allies.get(i).getUUID().equals(waiting.target)) {
                current = i;
                break;
            }
        }
        attach(player, waiting, allies.get((current + 1) % allies.size()), true);
    }

    // The same server entity must survive the spectator interval. A late
    // health write must not restart the timer or run death rewards again.
    public static void protectWaitingPlayer(ServerPlayer player) {
        if (!player.isRemoved() && player.getHealth() <= 0 && isWaiting(player)) player.setHealth(1);
    }

    public static boolean tick(ServerPlayer player) {
        Waiting waiting = WAITING.get(player.getUUID());
        if (waiting == null) return false;
        protectWaitingPlayer(player);
        var match = GameManager.get();
        if (match != null && match.getPhase() == GameManager.Phase.ENDED && match.isParticipant(player.getUUID())
                && ModState.isActiveFor(player) && !TrainingGround.isTraining(player)) {
            // Preserve the death state even when the old respawn deadline falls inside the outro.
            // The match reset releases this spectator and restores the lobby loadout.
            player.setDeltaMovement(Vec3.ZERO);
            return true;
        }
        var data = PlayerDataProvider.get(player);
        long remaining = waiting.until - player.level().getServer().overworld().getGameTime();
        boolean active = ModState.isActiveFor(player) && (TrainingMode.isEnabled(player)
                || GameManager.get() != null && GameManager.get().getPhase() == GameManager.Phase.PLAYING);
        ServerLevel arena = respawnLevel(player);
        if (active && player.level() != arena) {
            player.teleportTo(arena, waiting.point.x, waiting.point.y, waiting.point.z,
                    java.util.Set.of(), player.getYRot(), player.getXRot(), true);
        }
        ServerPlayer ally = waiting.target == null ? null : com.myriad.game.ai.AiMatchRuntime.resolveHero(player.level().getServer(), waiting.target);
        if (!isEligibleAlly(player, ally)) ally = null;
        if (ally == null) {
            List<ServerPlayer> allies = eligibleAllies(player);
            ally = allies.isEmpty() ? null : allies.getFirst();
        }
        if (remaining > 0 && active) {
            attach(player, waiting, ally, false);
            player.setDeltaMovement(Vec3.ZERO);
        }
        if (remaining <= 0 || !active) {
            WAITING.remove(player.getUUID());
            player.setCamera(player);
            Packets.sendToPlayer(player, new SpectatorTargetPayload(false, ""));
            if (player.level() != arena) {
                player.teleportTo(arena, waiting.point.x, waiting.point.y, waiting.point.z,
                        java.util.Set.of(), player.getYRot(), player.getXRot(), true);
            } else {
                player.teleportTo(waiting.point.x, waiting.point.y, waiting.point.z);
            }
            player.setGameMode(GameType.ADVENTURE);
            if (GameManager.get() != null) GameManager.get().assists().newLife(player.getUUID());
            com.myriad.combat.effect.DeathRecaps.lifeStarted(player.getUUID());
            com.myriad.combat.DeathEventSystem.beginHeroLife(player.getUUID());
            com.myriad.player.PlayerHealthSystem.fill(player);
            player.clearFire();
            player.resetFallDistance();
            data.setMana((float) player.getAttributeValue(ModAttributes.MAX_MANA));
            data.setBuff("hero_respawn", 0);
            if(active)com.myriad.character.skills.keheng.KehengVisuals.transition(player,true);
        } else {
            data.setBuff("hero_respawn", (int) remaining);
            data.tickCooldowns();
        }
        PlayerDataProvider.syncToClient(player);
        return true;
    }

    private static void selectFirstTarget(ServerPlayer player, boolean forceSync) {
        Waiting waiting = WAITING.get(player.getUUID());
        if (waiting == null) return;
        List<ServerPlayer> allies = eligibleAllies(player);
        attach(player, waiting, allies.isEmpty() ? null : allies.getFirst(), forceSync);
    }

    private static List<ServerPlayer> eligibleAllies(ServerPlayer player) {
        return player.level().players().stream()
                .filter(candidate -> isEligibleAlly(player, candidate))
                .sorted(Comparator.comparing(candidate -> candidate.getGameProfile().name(),
                        String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static boolean isEligibleAlly(ServerPlayer player, ServerPlayer candidate) {
        GameManager manager = GameManager.get();
        Faction team = manager == null ? null : manager.factionOf(player);
        return candidate != null && candidate != player && candidate.level() == player.level()
                && candidate.isAlive() && !candidate.isSpectator() && team != null
                && team == manager.factionOf(candidate);
    }

    private static void attach(ServerPlayer player, Waiting waiting, ServerPlayer target, boolean forceSync) {
        boolean cameraChanged = player.getCamera() != (target == null ? player : target);
        UUID targetId = target == null ? null : target.getUUID();
        if (!java.util.Objects.equals(waiting.target, targetId)) {
            waiting = new Waiting(waiting.until, waiting.point, waiting.mode, targetId);
            WAITING.put(player.getUUID(), waiting);
            cameraChanged = true;
        }
        if (target == null) {
            player.setCamera(player);
            player.teleportTo(waiting.point.x, waiting.point.y, waiting.point.z);
        } else {
            // 原版 setCamera 直接把客户端相机附着到目标；同步旁观者实体位置以持续发送目标区块。
            player.teleportTo(target.getX(), target.getY(), target.getZ());
            player.setCamera(target);
        }
        if (player instanceof com.myriad.game.ai.AiHeroPlayer) return;
        if (!forceSync && !cameraChanged && (target == null || player.tickCount % 3 != 0)) return;
        ServerPlayer ally = followedAlly(player);
        if (ally == null) {
            Packets.sendToPlayer(player, new SpectatorTargetPayload(true, ""));
            return;
        }
        var hud = com.myriad.network.BattleSnapshots.spectatorHud(ally);
        Packets.sendToPlayer(player, new SpectatorTargetPayload(true, ally.getName().getString(), hud,
                com.myriad.combat.effect.ControlStatusSystem.snapshot(ally),
                com.myriad.character.skills.huzuo.TwinState.spectatorView(ally),
                com.myriad.character.skills.qinuo.QinuoState.spectatorView(ally)));
    }
}
