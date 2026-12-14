package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A stationary counterfactual for one server-owned movement. No damage is suppressed. */
public final class TideEvasion {
    private final Cast cast;
    private final AABB start;
    private boolean paid;

    private TideEvasion(Cast cast) {
        this.cast = cast;
        start = cast.player.getBoundingBox();
        cast.memory("evaded").targets.clear();
    }

    public static TideEvasion begin(Cast cast) {
        return cast.skill instanceof YieldShore || cast.skill instanceof SidestepThrust ? new TideEvasion(cast) : null;
    }

    private static boolean intersects(AABB box, Vec3 from, Vec3 to) {
        return box.contains(from) || box.clip(from, to).isPresent();
    }

    public void projectile(com.myriad.combat.ProjectileBasicAttack.Segment segment, double padding,
            double remaining, Vec3 stop) {
        var old = segment.contact(start, padding, remaining);
        if (old.isEmpty() || old.get().distanceToSqr(segment.from()) > stop.distanceToSqr(segment.from())) return;
        // Moving along the flight only delays contact. Require lateral clearance of the continuing ray.
        var direction = segment.end().subtract(segment.from()).normalize();
        if (intersects(cast.player.getBoundingBox().inflate(padding), segment.from(), stop.add(direction.scale(8)))) return;
        reward(segment.caster());
    }

    public void trace(ServerPlayer attacker, Vec3 from, Vec3 to, double padding) {
        if (paid || from.distanceToSqr(to) < 1e-8 || !intersects(start.inflate(padding), from, to)) return;
        var hit = TideRange.surface(attacker, start, from, to, padding);
        if (hit == null || SpearCombat.blocker(attacker, from, hit, padding) != null
                || TideRange.surface(attacker, cast.player.getBoundingBox(), from, to, padding) != null) return;
        reward(attacker);
    }

    private void reward(ServerPlayer attacker) {
        if (paid || !SkillTargets.enemy(attacker, cast.player) || !cast.skill.motionAvailable(cast)) return;
        if (cast.skill instanceof YieldShore) {
            paid = true;
            CenduTideCrests.dodge(cast.player, cast.castId(), YieldShore.DODGE_GAIN);
            CenduVfx.evade(cast, start.getCenter());
        } else {
            cast.memory("evaded").targets.put(attacker.getUUID(), (long)cast.castId());
        }
    }

    static boolean counter(Cast c, LivingEntity target) {
        var id = c.memory("evaded").targets.remove(target.getUUID());
        if (id == null || id != c.castId()) return false;
        CenduVfx.evade(c, target.getBoundingBox().getCenter());
        return true;
    }
}
