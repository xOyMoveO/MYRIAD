package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * U-B: 一剑开天 — 24t gather + 6t chop overhead giant sword.
 * 0-sword baseline: 15x3 rectangle for 300 + 125(r-1) + 120%S magic damage.
 * Interrupted during gather consumes NO swords. On chop release, absorbs all embedded swords within 22 blocks:
 * +10% damage per sword (up to 6 = +60%); >=3 swords widens to 4.5 blocks, stuns 16t (0.8s), and triggers P-B.
 */
public final class HeavenSwordSkill extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 300, 125, 1.2f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public static final int CHARGE_TICKS = 24, CHOP_TICKS = 6,
            MAX_DAMAGE_SWORDS = 6, ENHANCE_MIN_SWORDS = 3, STUN_TICKS = 16;
    public static final double REACH = 15, WIDTH = 3, ENHANCED_WIDTH = 4.5,
            SKY_HEIGHT = 4.5, ABSORB_RANGE = EmbeddedSwords.RECALL_RANGE;
    public static final float DAMAGE_BONUS_PER_SWORD = 0.10f;

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("charge", CHARGE_TICKS / 20.0, "chop", CHOP_TICKS / 20.0,
                "range", REACH, "width", WIDTH, "enhanced_width", ENHANCED_WIDTH,
                "bonus_pct", DAMAGE_BONUS_PER_SWORD * 100, "max_bonus_pct", DAMAGE_BONUS_PER_SWORD * MAX_DAMAGE_SWORDS * 100,
                "stun", STUN_TICKS / 20.0);
    }

    public HeavenSwordSkill(Definition definition) {
        super(definition);
    }

    @Override public void windupPose(Cast c, boolean active) {
        LingyuanHandCues.heaven(c, active);
    }

    @Override public void release(Cast c) {
        Vec3 origin = c.player.position(), forward = c.forward(1);
        c.memory("hand_phase").count = 0;
        c.windup(CHARGE_TICKS, 0, () -> {
            Vec3 chopOrigin = new Vec3(origin.x, c.player.getY(), origin.z);
            List<EmbeddedSwords.Sword> absorbed = EmbeddedSwords.absorbWithinRange(c.player, chopOrigin, ABSORB_RANGE);
            // End the gather epoch before emitting any chop visuals, including fusion flights.
            AbilityVisuals.cancelSkill(c);
            Vec3 sky = chopOrigin.add(0, SKY_HEIGHT, 0);
            for (EmbeddedSwords.Sword s : absorbed) {
                SwordVisuals.convergeBeam(c, s.pos().add(0, 0.85, 0), sky);
            }
            int counted = Math.min(MAX_DAMAGE_SWORDS, absorbed.size());
            boolean enhanced = absorbed.size() >= ENHANCE_MIN_SWORDS;
            double chopWidth = enhanced ? ENHANCED_WIDTH : WIDTH;
            float finalDamage = DAMAGE.value(c) * (1.0f + DAMAGE_BONUS_PER_SWORD * counted);

            c.memory("hand_phase").count = 1;
            SwordVisuals.heavenRelease(c, chopOrigin, forward, chopWidth);
            c.windup(CHOP_TICKS, 0, () -> {
                c.offensiveAction();
                LingyuanHandCues.impact(c);
                SwordVisuals.heavenImpact(c, chopOrigin, forward, chopWidth);
                Vec3 end = chopOrigin.add(forward.scale(REACH));
                AABB candidates = new AABB(chopOrigin, end).inflate(chopWidth / 2, 4, chopWidth / 2);
                for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class, candidates,
                        t -> c.enemy(t) && intersects(chopOrigin, forward, t.getBoundingBox(), chopWidth))) {
                    c.damage(target, finalDamage, DAMAGE.kind());
                    if (enhanced) {
                        c.root(target, STUN_TICKS, true);
                        SwordVisuals.heavenStun(c, target);
                    }
                }
            });
        });
    }

    @Override public void present(Cast c) {
        SwordVisuals.heaven(c);
    }

    /** Rectangle vs body AABB: four separating axes, no rounded end caps or center-only misses. */
    public static boolean intersects(Vec3 origin, Vec3 direction, AABB box) {
        return intersects(origin, direction, box, WIDTH);
    }

    public static boolean intersects(Vec3 origin, Vec3 direction, AABB box, double width) {
        Vec3 f = direction.multiply(1, 0, 1).normalize();
        if (f.lengthSqr() < 1E-8) f = new Vec3(0, 0, 1);
        Vec3 s = new Vec3(-f.z, 0, f.x), center = origin.add(f.scale(REACH / 2));
        if (box.maxY < origin.y - .5 || box.minY > origin.y + 4) return false;
        Vec3 delta = box.getCenter().subtract(center);
        double ex = (box.maxX - box.minX) / 2, ez = (box.maxZ - box.minZ) / 2;
        return Math.abs(delta.dot(f)) <= REACH / 2 + Math.abs(f.x) * ex + Math.abs(f.z) * ez
                && Math.abs(delta.dot(s)) <= width / 2 + Math.abs(s.x) * ex + Math.abs(s.z) * ez
                && Math.abs(delta.x) <= ex + REACH / 2 * Math.abs(f.x) + width / 2 * Math.abs(s.x)
                && Math.abs(delta.z) <= ez + REACH / 2 * Math.abs(f.z) + width / 2 * Math.abs(s.z);
    }
}
