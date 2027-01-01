package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiNavigator.NavCommand;
import net.minecraft.world.phys.Vec3;

/** Local steering after path following. A safe macro goal alone cannot prevent crossing a field. */
final class AiAreaAvoidance {
    private static final Vec3[] DIRECTIONS = new Vec3[16];
    static {
        for (int i = 0; i < DIRECTIONS.length; i++) {
            double angle = Math.PI * 2 * i / DIRECTIONS.length;
            DIRECTIONS[i] = new Vec3(Math.cos(angle), 0, Math.sin(angle));
        }
    }

    private Vec3 previous = Vec3.ZERO;

    void reset() { previous = Vec3.ZERO; }

    /** Null leaves the ordinary movement (including role-specific keys) untouched. */
    NavCommand steer(ServerPlayer player, AiObservation obs, MoveInput requested,
            AiNavigator navigator, AiDifficulty tier, long now) {
        var self = obs.self();
        if (obs.dangerZones().isEmpty() || self.stunned() || self.rooted() || self.dashing()) {
            reset();
            return null;
        }
        if (self.casting()) {
            var charge = SkillChargeSystem.view(player);
            if (charge == null || charge.walkFactor() <= 0) return null;
        }

        var pos = self.pos();
        double margin = switch (tier) { case EASY -> .35; case NORMAL -> .5; case HARD -> .7; };
        double look = switch (tier) { case EASY -> 1.2; case NORMAL -> 1.9; case HARD -> 2.6; };
        double current = clearance(obs, pos);
        if (current > look + margin) {
            reset();
            return null;
        }
        var forward = Vec3.directionFromRotation(0, player.getYRot());
        var left = new Vec3(forward.z, 0, -forward.x);
        var goal = forward.scale(requested.forward()).add(left.scale(requested.strafe())).normalize();
        if (current > margin && clearApproach(obs, pos, goal, look, margin)) {
            reset();
            return null;
        }

        // Prefer an exit over progress, then keep the chosen side around a circle or a wall.
        // Evaluate the near segment as well as its end so thin lines cannot be stepped across.
        int stride = tier == AiDifficulty.EASY ? 2 : 1;
        double best = Double.NEGATIVE_INFINITY;
        Vec3 choice = null;
        for (int i = 0; i < DIRECTIONS.length; i += stride) {
            var dir = DIRECTIONS[i];
            var near = pos.add(dir.scale(.55));
            var end = pos.add(dir.scale(1.15));
            if (crossesRing(obs, pos, end)) continue;
            double first = clearance(obs, near);
            double second = clearance(obs, end);
            double floor = Math.min(current, margin);
            if (first < floor - .02 || second < floor - .02) continue;
            double score = goal.dot(dir) + .42 * previous.dot(dir);
            if (current <= margin) {
                score += 4 * (first - current) + 3 * (second - current);
            } else {
                score += Math.min(.6, second - margin) * .45;
                if (!clearApproach(obs, pos, dir, look, margin)) score -= 2;
            }
            if (score <= best || !navigator.canEvade(player, obs, pos, end, now)) continue;
            choice = dir;
            best = score;
        }
        if (choice == null) {
            reset();
            return new NavCommand(MoveInput.NONE, player.getYRot(), false);
        }
        previous = choice;
        float f = (float) choice.dot(forward);
        float strafe = (float) choice.dot(left);
        float yaw = (float) Math.toDegrees(Math.atan2(-choice.x, choice.z));
        return new NavCommand(new MoveInput(f, strafe, false, f > .52 && !self.casting(), false), yaw, false);
    }

    private static boolean clearApproach(AiObservation obs, Vec3 pos, Vec3 dir, double length, double margin) {
        for (int i = 1; i <= 4; i++) {
            if (obs.nearDanger(pos.add(dir.scale(length * i / 4)), margin)) return false;
        }
        return true;
    }

    private static boolean crossesRing(AiObservation obs, Vec3 pos, Vec3 end) {
        for (var zone : obs.dangerZones()) if (zone.crossesRing(pos, end)) return true;
        return false;
    }

    private static double clearance(AiObservation obs, Vec3 pos) {
        double nearest = Double.POSITIVE_INFINITY;
        for (var zone : obs.dangerZones()) nearest = Math.min(nearest, zone.clearance(pos));
        return nearest;
    }
}
