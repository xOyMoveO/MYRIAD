package com.myriad.game;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lane.LaneSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.MatchScenePayload;
import com.myriad.network.payload.MatchScenePayload.Stage;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Transient movement locks and camera hints. Only GameManager owns the two deadlines. */
final class MatchSequence {
    private record Pose(Vec3 location, float yaw, float pitch) {
        static Pose of(ServerPlayer p) {
            return new Pose(p.position(), p.getYRot(), p.getXRot());
        }
    }

    private final Map<UUID, Pose> locks = new HashMap<>();
    private final Map<UUID, BlockPos> fountains = new HashMap<>();

    void clear() {
        locks.clear();
        fountains.clear();
    }

    void enter(ServerPlayer player, Faction faction, boolean ending) {
        player.stopRiding();
        player.stopUsingItem();
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        BlockPos base = ending ? null : LaneSystem.respawnPoint(faction);
        Vec3 point = base == null ? player.position() : Vec3.atBottomCenterOf(base).add(0, 1, 0);
        locks.putIfAbsent(player.getUUID(), new Pose(point, player.getYRot(), player.getXRot()));
        if (base != null) fountains.put(player.getUUID(), base);
    }

    boolean inFountain(ServerPlayer player, Vec3 target) {
        BlockPos base = fountains.get(player.getUUID());
        return base != null && MatchArena.isArenaLevel(player.level())
                && Vec3.atCenterOf(base).distanceToSqr(target) <= LaneSystem.FOUNTAIN_RADIUS * LaneSystem.FOUNTAIN_RADIUS;
    }

    boolean reject(ServerPlayer player, Vec3 target, boolean mobile) {
        Pose pose = locks.get(player.getUUID());
        // Initial arrival and server corrections must work even from an unexpected dimension.
        if (pose == null || target.distanceToSqr(pose.location) <= 1e-6) return false;
        return !mobile || !inFountain(player, target);
    }

    /** Also catches pushes, direct setPos, vehicles and movement supplied by other mods. */
    void enforce(ServerPlayer player, ServerLevel arena, boolean mobile, boolean ending) {
        if (!ModState.isActiveFor(player) || arena == null) return;
        Pose pose = locks.get(player.getUUID());
        if (pose == null) return;
        if (player.isPassenger()) player.stopRiding();
        if (!ending && player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
            player.setCamera(player);
            player.setGameMode(GameType.ADVENTURE);
        }
        if (mobile && inFountain(player, player.position())) {
            locks.put(player.getUUID(), Pose.of(player));
            return;
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        float yaw = mobile ? player.getYRot() : pose.yaw;
        float pitch = mobile ? player.getXRot() : pose.pitch;
        if (player.level() != arena || player.position().distanceToSqr(pose.location) > 1e-6
                || Math.abs(player.getYRot() - yaw) > .01f || Math.abs(player.getXRot() - pitch) > .01f) {
            player.teleportTo(arena, pose.location.x, pose.location.y, pose.location.z, Set.of(), yaw, pitch, true);
        }
    }

    void sync(ServerPlayer player, Faction side, Stage stage, long now, int remaining) {
        if (player instanceof AiHeroPlayer || side == null) return;
        if (stage == Stage.PREPARATION) {
            Packets.sendToPlayer(player, new MatchScenePayload(stage, now, remaining, "", null, null, null, null));
            return;
        }
        Faction other = side == Faction.GUARDIAN ? Faction.DESTRUCTION : Faction.GUARDIAN;
        BlockPos base = LaneSystem.respawnPoint(side);
        BlockPos tower = LaneSystem.towerPoint(side, LaneSystem.Lane.MID, 1);
        BlockPos crystal = LaneSystem.crystalPoint(side);
        BlockPos opposite = LaneSystem.crystalPoint(other);
        // A map without crystals can still supply a safe view of its lanes and bases.
        if (opposite == null && stage == Stage.OPENING) opposite = LaneSystem.respawnPoint(other);
        Packets.sendToPlayer(player, new MatchScenePayload(stage, now, remaining, MatchArena.active().id,
                base, tower, crystal, opposite));
    }

    static void openShop(ServerPlayer player) {
        PlayerDataProvider.get(player).grantOpeningPurse();
        if (!(player instanceof AiHeroPlayer)) {
            PlayerDataProvider.syncToClient(player);
            BaseRules.syncShopAccess(player);
        }
    }
}
