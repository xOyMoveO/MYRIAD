package com.myriad.character.skills.keheng;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.SkillTargets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.skills.keheng.BeyondOneSecondSkill.*;

/** The private ribbon and the sweep share the same rounded path, including the live cast position. */
final class RewindTrail {
    private static final double MAX_SEGMENT_SQ = 16 * 16;
    private RewindTrail() {}

    static void preview(Cast c, Collection<Sample> history, Vec3 end) {
        draw(c, curve(history, c.player.position(), end), true);
    }

    static void strike(Cast c, List<Sample> history, Vec3 end, float damage) {
        var points = curve(history, c.player.position(), end);
        draw(c, points, false);
        var hit = new HashSet<UUID>();
        int hitSounds = 0;
        for (int i = 1; i < points.size(); i++) {
            var a = points.get(i - 1).add(0, .85, 0);
            var b = points.get(i).add(0, .85, 0);
            if (a.distanceToSqr(b) > MAX_SEGMENT_SQ) continue; // Never sweep a map relocation.
            var bounds = new AABB(a, b).inflate(TRAIL_RADIUS);
            for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class, bounds,
                    t -> !hit.contains(t.getUUID()) && SkillTargets.enemy(c.player, t))) {
                var box = target.getBoundingBox();
                var at = closest(a, b, box.getCenter());
                if (box.distanceToSqr(at) > TRAIL_RADIUS * TRAIL_RADIUS
                        || !KehengTimeFields.clear(c.player, at, box.getCenter())) continue;
                hit.add(target.getUUID());
                if (EngravedEchoSkill.hit(c, target, damage, 1)) {
                    KehengTimeFields.slow(c, target, ACTION_RATE, SLOW_TICKS);
                    KehengVisuals.contact(c, target, at, KehengVfx.RIFT_HIT, 6);
                    if (hitSounds++ < 2)
                        KehengAudio.playAt(c.player.level(), box.getCenter(), "pierce", .48f, 1.04f);
                }
            }
        }
    }

    private static void draw(Cast c, List<Vec3> points, boolean preview) {
        for (int i = 1; i < points.size(); i++) {
            var a = points.get(i - 1);
            var b = points.get(i);
            double lengthSq = a.distanceToSqr(b);
            if (lengthSq > MAX_SEGMENT_SQ || lengthSq < 1e-6 && (preview || points.size() > 2)) continue;
            var from = a.add(0, .18, 0);
            var to = b.add(0, .18, 0);
            if (preview) {
                AbilityVisuals.emit(c, AbilityVfxGeometry.TRAIL, from, to, TRAIL_RADIUS, KehengVfx.REWIND_PREVIEW, 5, true);
            } else {
                // The caster vanishes during the return. Gate the warning by the path itself.
                KehengVisuals.send(c, KehengVisuals.recipe(c, AbilityVfxGeometry.TRAIL, from, to,
                        TRAIL_RADIUS, KehengVfx.REWIND_STRIKE, 20, -1, 0));
            }
        }
    }

    private static List<Vec3> curve(Collection<Sample> history, Vec3 start, Vec3 end) {
        var raw = new ArrayList<Vec3>(history.size() + 2);
        raw.add(end);
        for (var sample : history) raw.add(sample.pos());
        raw.add(start);
        var turns = new ArrayList<Vec3>();
        turns.add(start);
        simplify(raw, 0, raw.size() - 1, turns);
        var path = new ArrayList<Vec3>();
        path.add(start);
        for (int i = 1; i < turns.size() - 1; i++) {
            var corner = turns.get(i);
            var before = turns.get(i - 1).subtract(corner);
            var after = turns.get(i + 1).subtract(corner);
            double cosine = before.normalize().dot(after.normalize());
            if (Math.abs(cosine) > .999 || before.lengthSqr() > MAX_SEGMENT_SQ || after.lengthSqr() > MAX_SEGMENT_SQ) {
                path.add(corner);
                continue;
            }
            // Limit rounding to half a block even at the ends of a six-block blink.
            double trim = Math.min(.5, .45 * Math.min(before.length(), after.length()));
            var a = corner.add(before.normalize().scale(trim));
            var b = corner.add(after.normalize().scale(trim));
            // Spend more samples on broad corners, keeping dense histories below the particle cap.
            int steps = Math.min(Math.clamp(180 / turns.size(), 2, 8),
                    Math.clamp((int) Math.ceil(trim * Math.sqrt(2 + 2 * cosine) * 10), 2, 8));
            for (int j = 0; j <= steps; j++) {
                double t = (double) j / steps;
                path.add(a.lerp(corner, t).lerp(corner.lerp(b, t), t));
            }
        }
        path.add(end);
        return path;
    }

    // Keep turns and reversals, while a straight run needs only one visual packet.
    private static void simplify(List<Vec3> raw, int lo, int hi, List<Vec3> turns) {
        double worst = .07 * .07;
        int split = -1;
        for (int i = lo + 1; i < hi; i++) {
            var p = raw.get(i);
            double error = p.distanceToSqr(closest(raw.get(lo), raw.get(hi), p));
            if (error > worst) {
                worst = error;
                split = i;
            }
        }
        if (split < 0 && hi > lo + 1 && raw.get(lo).distanceToSqr(raw.get(hi)) > MAX_SEGMENT_SQ)
            split = (lo + hi) / 2;
        if (split < 0) turns.add(raw.get(lo));
        else {
            simplify(raw, split, hi, turns);
            simplify(raw, lo, split, turns);
        }
    }

    private static Vec3 closest(Vec3 a, Vec3 b, Vec3 p) {
        var step = b.subtract(a);
        double lengthSq = step.lengthSqr();
        return lengthSq < 1e-8 ? a : a.lerp(b, Math.clamp(p.subtract(a).dot(step) / lengthSq, 0, 1));
    }
}
