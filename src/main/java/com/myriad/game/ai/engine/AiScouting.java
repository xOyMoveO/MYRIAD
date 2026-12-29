package com.myriad.game.ai.engine;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

/** A short interruption of ordinary travel. Interactions use the player's actual
 * view, belt and sneak input. Only released, personal device reports reach here. */
final class AiScouting {
    private Vec3 target;
    private long started, retry;
    private float life;

    void reset() {
        target = null;
        started = retry = 0;
        life = 0;
    }

    boolean tick(AiHeroPlayer player, AiObservation obs, AiReactionBuffer memory,
                 AiMicroEngine.Decision intent, AiNavigator nav, AiMotionController motion,
                 AiActionGateway actions, boolean urgent, long now) {
        var self = obs.self();
        float health = self.health() + self.shield();
        if (health < life) retry = now + 40;
        life = health;
        if (obs.scouting().brushes().isEmpty() || now < retry || urgent || self.inOwnFountain()
                || self.hpRatio() < .55 || self.stunned() || self.rooted() || self.casting() || self.dashing()
                || intent.stance() != AiMicroEngine.Stance.POKE || intent.focusEnemyId() != null
                || !obs.visibleHazards().isEmpty() || obs.nearDanger(self.pos(), 2)
                || !obs.teamSignals().isEmpty() || !obs.mapOrders().isEmpty()
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, self.pos())
                || player.isUsingItem() || PlayerDataProvider.get(player).getPlacementType() != 0
                || !AbilityRuntime.preparingSkill(player).isEmpty()) {
            target = null;
            return false;
        }
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.pos().distanceToSqr(self.pos()) < 18 * 18) return false;
        }
        var tier = memory.difficulty();
        var device = nearest(obs, tier == AiDifficulty.HARD ? 9 : TacticalSupplySystem.DISMANTLE_RANGE);
        if (device != null && tier != AiDifficulty.EASY) {
            var at = device.position();
            var delta = at.subtract(self.eyePos());
            double range = TacticalSupplySystem.DISMANTLE_RANGE;
            if (!begin(at, now, TacticalSupplySystem.DISMANTLE_TICKS + 50)) return false;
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
            if (device.trap() && Math.max(Math.abs(ahead.x - at.x), Math.abs(ahead.z - at.z))
                    <= TacticalSupplySystem.TRAP_RADIUS + player.getBbWidth() * .5) return false;
            if (!nav.canEvade(player, obs, self.pos(), ahead, now)) return false;
            face(player, motion, at, memory, now);
            boolean aligned = player.getLookAngle().multiply(1, 0, 1).normalize().dot(direction) > .96;
            motion.submitMove(aligned ? new MoveInput(.6f, 0, false, false, false) : MoveInput.NONE, now);
            return true;
        }

        if (!self.hasWardItem() || !player.onGround() || obs.arena().matchElapsedTicks() < 3000
                || !AiProgressionManager.isStrategicWardLocation(obs)) return false;
        Vec3 point = wardPoint(obs);
        if (point == null || !begin(point, now, 18)) return false;
        face(player, motion, point.add(0, -.08, 0), memory, now);
        motion.submitMove(MoveInput.NONE, now);
        var actual = TacticalSupplySystem.resolveTotemPlacement(player.level(), player);
        if (actual != null && actual.distanceToSqr(point) < .25) {
            actions.useSupplyBelt(player, UseSupplyPayload.ITEM_SCOUT_TOTEM);
            retry = now + 20;
            target = null;
        }
        return true;
    }

    private boolean begin(Vec3 point, long now, int limit) {
        if (!point.equals(target)) {
            started = now;
            target = point;
        }
        if (now - started <= limit) return true;
        target = null;
        retry = now + 40;
        return false;
    }

    private static void face(AiHeroPlayer player, AiMotionController motion, Vec3 at, AiReactionBuffer memory, long now) {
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

    private static Vec3 wardPoint(AiObservation obs) {
        Vec3 eye = obs.self().eyePos();
        for (var brush : obs.scouting().brushes()) {
            Vec3 center = AiObservation.Scouting.center(brush);
            if (eye.distanceToSqr(center) > 5.7 * 5.7) continue;
            for (var ward : obs.scouting().wards()) {
                if (brush.id().equals(obs.scouting().brushAt(ward))) return null;
            }
            return center;
        }
        // A forward marker on the approach to a camp or a bridge. Never use an
        // unobserved occupant to choose the ground point or duplicate an allied ward.
        Vec3 direction = Vec3.directionFromRotation(0, obs.self().yaw());
        var floor = obs.self().pos().add(direction.scale(3));
        Vec3 point = new Vec3(Math.floor(floor.x) + .5, Math.floor(floor.y), Math.floor(floor.z) + .5);
        for (var ward : obs.scouting().wards()) if (ward.distanceToSqr(point) < 12 * 12) return null;
        return point;
    }
}
