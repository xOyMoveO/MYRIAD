package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** A short interruption of ordinary travel. Interactions use the player's actual
 * view, belt and sneak input. Only released, personal device reports reach here. */
final class AiScouting {
    // Leave enough of the six-block ray for the final sample below the surface.
    private static final double AIM_RANGE = TacticalSupplySystem.WARD_CAST_RADIUS - .25;
    private long started, lastAttempt, retry;
    private float life;

    void reset() {
        started = lastAttempt = retry = 0;
        life = 0;
    }

    boolean tick(ServerPlayer player, AiObservation obs, AiReactionBuffer memory,
                 AiMicroEngine.Decision intent, AiNavigator nav, AiMotionController motion,
                 AiActionGateway actions, boolean urgent, long now) {
        var self = obs.self();
        float health = self.health() + self.shield();
        if (health < life) retry = now + 40;
        life = health;
        var tier = memory.difficulty();
        var lost = memory.trackedEnemy(intent.focusEnemyId());
        // A healthy scout may cover a suspected ambush from outside the grass after
        // the combat router has had its blind shot. Never trace the hidden occupant.
        boolean counter = tier != AiDifficulty.EASY && self.hpRatio() >= .7
                && intent.stance() == AiMicroEngine.Stance.PURSUE_LAST_KNOWN && !intent.blindCastOpportunity()
                && lost != null && !lost.isCurrentlyVisible() && lost.hasLineOfSight
                && lost.vanishReason == AiReactionBuffer.VanishReason.BRUSH_OR_CORNER;
        if (obs.scouting().brushes().isEmpty() || now < retry || urgent || self.inOwnFountain()
                || self.hpRatio() < .55 || self.stunned() || self.rooted() || self.casting() || self.dashing()
                || !counter && (intent.stance() != AiMicroEngine.Stance.POKE || intent.focusEnemyId() != null)
                || !obs.visibleHazards().isEmpty() || obs.nearDanger(self.pos(), 2)
                || !obs.teamSignals().isEmpty() || !obs.mapOrders().isEmpty()
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, self.pos())
                || player.isUsingItem() || PlayerDataProvider.get(player).getPlacementType() != 0
                || !AbilityRuntime.preparingSkill(player).isEmpty()) return false;
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.pos().distanceToSqr(self.pos()) < 18 * 18) return false;
        }
        var device = counter ? null : nearest(obs, tier == AiDifficulty.HARD ? 9 : TacticalSupplySystem.DISMANTLE_RANGE);
        if (device != null && tier != AiDifficulty.EASY) {
            var at = device.position();
            var delta = at.subtract(self.eyePos());
            double range = TacticalSupplySystem.DISMANTLE_RANGE;
            if (!begin(now, TacticalSupplySystem.DISMANTLE_TICKS + 50)) return false;
            if (delta.lengthSqr() <= range * range) {
                // Keep looking at the display while the eye drops to crouching height.
                face(player, motion, at, memory, now);
                motion.submitMove(new MoveInput(0, 0, false, false, true), now);
                return true;
            }
            var direction = delta.multiply(1, 0, 1).normalize();
            var ahead = self.pos().add(direction.scale(.55));
            // Trigger checks use the player's box against a square. Do not walk
            // diagonally into a corner just because the circular distance is safe.
            for (var seen : obs.scouting().devices()) {
                var p = seen.position();
                if (seen.trap() && Math.max(Math.abs(ahead.x - p.x), Math.abs(ahead.z - p.z))
                        <= TacticalSupplySystem.TRAP_RADIUS + player.getBbWidth() * .5) return false;
            }
            if (!nav.canEvade(player, obs, self.pos(), ahead, now)) return false;
            face(player, motion, at, memory, now);
            boolean aligned = player.getLookAngle().multiply(1, 0, 1).normalize().dot(direction) > .96;
            motion.submitMove(aligned ? new MoveInput(.6f, 0, false, false, false) : MoveInput.NONE, now);
            return true;
        }

        boolean duel = com.myriad.game.duel.Duels.participant(player.getUUID());
        if (!self.hasWardItem() || !player.onGround()) return false;
        if (duel) {
            if (obs.arena().matchElapsedTicks() >= 1000 || obs.scouting().brushes().stream()
                    .noneMatch(b -> AiObservation.Scouting.ground(b).distanceToSqr(self.pos()) < 64)) return false;
        } else if (obs.arena().matchElapsedTicks() < 3000 || !AiProgressionManager.isStrategicWardLocation(obs)) {
            return false;
        }
        Vec3 point = wardPoint(player, obs, counter ? lost.lastKnownPos : null);
        if (point == null || !begin(now, 18)) return false;
        face(player, motion, point.add(0, -.08, 0), memory, now);
        motion.submitMove(MoveInput.NONE, now);
        var actual = TacticalSupplySystem.resolveTotemPlacement(player.level(), player);
        if (actual != null && actual.distanceToSqr(point) < .25) {
            // Two allies may have started aiming on the same observation. Fresh friendly
            // positions can veto this transaction only, never select another target.
            var friendly = TacticalSupplySystem.wardPositions(player.level(), self.faction());
            boolean placed = !covered(obs, friendly, actual)
                    && actions.useSupplyBelt(player, UseSupplyPayload.ITEM_SCOUT_TOTEM).accepted();
            retry = now + (placed ? 20 : 40);
        }
        return true;
    }

    private boolean begin(long now, int limit) {
        // A moving objective must not renew the interruption by changing the aim tile.
        if (now != lastAttempt + 1) started = now;
        lastAttempt = now;
        if (now - started <= limit) return true;
        retry = now + 40;
        return false;
    }

    private static void face(ServerPlayer player, AiMotionController motion, Vec3 at, AiReactionBuffer memory, long now) {
        var aim = AiTacticalBrain.directAimAngles(player.getEyePosition(), at);
        motion.submitAim(aim.yaw(), aim.pitch(), memory.profile().maxTurnDegPerTick(), now);
    }

    private static TacticalSupplySystem.DeviceView nearest(AiObservation obs, double range) {
        TacticalSupplySystem.DeviceView best = null;
        double distance = range * range;
        for (var device : obs.scouting().devices()) {
            double d = device.position().distanceToSqr(obs.self().eyePos());
            if (d > distance || obs.nearDanger(device.position(), 1)
                    || AiTerritorySafety.isInEnemyDefenseDanger(obs, device.position())) continue;
            best = device;
            distance = d;
        }
        return best;
    }

    private static Vec3 wardPoint(ServerPlayer player, AiObservation obs, Vec3 lastSeen) {
        Vec3 here = obs.self().pos();
        Vec3 best = null;
        double score = Double.POSITIVE_INFINITY;
        boolean nearBrush = false;
        for (var brush : obs.scouting().brushes()) {
            // Even-width custom patches can straddle a block boundary.
            var floor = Vec3.atBottomCenterOf(BlockPos.containing(AiObservation.Scouting.ground(brush)));
            if (here.distanceToSqr(floor) > 10 * 10) continue;
            nearBrush = true;
            if (lastSeen != null && lastSeen.distanceToSqr(floor) > 7 * 7) continue;
            if (covered(obs, obs.scouting().wards(), floor)) continue;
            Vec3 goal = lastSeen == null ? here : lastSeen;
            double cost = floor.distanceToSqr(goal);
            if (cost >= score) continue;
            Vec3 point = grounded(player, obs, brush, floor);
            if (point == null) continue;
            best = point;
            score = cost;
        }
        // An outside ward cannot see into this patch. Wait for reach or a clear ray.
        if (nearBrush || lastSeen != null) return best;

        // On open ground cover the actual approach to the objective or the visible
        // advance. Facing while travelling can be sideways or back toward our base.
        Vec3 approach = null;
        for (var camp : obs.camps()) {
            double radius = camp.riftCrab() ? 28 : 20;
            double distance = here.distanceToSqr(camp.pos());
            if (distance > radius * radius || camp.respawnAtTick() > obs.tick() + TacticalSupplySystem.WARD_DURATION) continue;
            if (approach == null || distance < here.distanceToSqr(approach)) approach = camp.pos();
        }
        for (var enemy : obs.visibleEnemies()) {
            double distance = here.distanceToSqr(enemy.pos());
            if (distance <= 24 * 24 && (approach == null || distance < here.distanceToSqr(approach))) {
                approach = enemy.pos();
            }
        }
        if (approach == null) return null;
        Vec3 toward = approach.subtract(here).multiply(1, 0, 1);
        // The crab approach starts outside ward range. Keep the item until
        // the public site actually fits inside the ward's unobstructed circle.
        double reach = Math.min(5, toward.length());
        Vec3 point = Vec3.atBottomCenterOf(BlockPos.containing(here.add(toward.normalize().scale(reach))));
        if (point.distanceToSqr(approach) > TacticalSupplySystem.wardVisionRadiusSqr()
                || covered(obs, obs.scouting().wards(), point) || !clear(player, obs, point)
                || !VisionSystem.clearSight(player.level(), point.add(0, .5, 0), approach.add(0, 1, 0))) return null;
        return point;
    }

    private static boolean covered(AiObservation obs, List<Vec3> wards, Vec3 point) {
        String id = obs.scouting().brushAt(point);
        for (var ward : wards) {
            if (id != null ? id.equals(obs.scouting().brushAt(ward)) : ward.distanceToSqr(point) < 12 * 12) return true;
        }
        return false;
    }

    private static Vec3 grounded(ServerPlayer player, AiObservation obs, VisionSystem.BrushInfo brush, Vec3 floor) {
        if (clear(player, obs, floor)) return floor;
        // The near edge can be in range even if the middle is occluded or too far.
        // Bound the search by cast range, including for custom map-sized volumes.
        var eye = obs.self().eyePos();
        int r = (int) Math.ceil(AIM_RANGE);
        int x = (int) Math.floor(eye.x), z = (int) Math.floor(eye.z);
        Vec3 best = null;
        for (int i = Math.max(brush.min().getX(), x - r); i <= Math.min(brush.max().getX(), x + r); i++) {
            for (int j = Math.max(brush.min().getZ(), z - r); j <= Math.min(brush.max().getZ(), z + r); j++) {
                Vec3 point = new Vec3(i + .5, floor.y, j + .5);
                if (point.equals(floor) || best != null && best.distanceToSqr(floor) <= point.distanceToSqr(floor)) continue;
                if (clear(player, obs, point)) best = point;
            }
        }
        return best;
    }

    private static boolean clear(ServerPlayer player, AiObservation obs, Vec3 point) {
        Vec3 eye = obs.self().eyePos();
        if (eye.distanceToSqr(point) > AIM_RANGE * AIM_RANGE || obs.nearDanger(point, 1)
                || !VisionSystem.clearSight(player.level(), eye, point.add(0, .01, 0))) return false;
        return player.level().getBlockState(BlockPos.containing(point).below()).isSolid();
    }
}
