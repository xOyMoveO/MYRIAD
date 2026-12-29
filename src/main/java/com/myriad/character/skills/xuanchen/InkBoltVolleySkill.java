package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.combat.SkillTargets;
import com.myriad.registry.ModSounds;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** E-A 墨矢连阵：0.25s 蓄势后连射 3 枚穿透小兵的玄墨法矢，命中英雄或撞墙爆裂，可穿门齐射强化。 */
public final class InkBoltVolleySkill extends AbilitySkill {
    public static final int WINDUP_TICKS = 5;
    public static final int SHOTS = 3;
    public static final int SHOT_GAP_TICKS = 4;
    public static final double RANGE = 14.0;
    public static final double SPEED = 1.4;
    public static final double HIT_RADIUS = 0.65;
    public static final double BLAST_RADIUS = 1.8;
    public static final float REPEAT_SCALE = 0.65f;
    public static final float THREE_PORTAL_SLOW = 0.30f;
    public static final int THREE_PORTAL_SLOW_TICKS = 30;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 42, 13.5f, 0.28f)
                    .segment("skill.myriad.damage.segment.projectile", SHOTS);

    public InkBoltVolleySkill(Definition definition) {
        super(definition);
    }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "windupSeconds", WINDUP_TICKS / 20.0,
                "shots", SHOTS,
                "range", RANGE,
                "blastRadius", BLAST_RADIUS,
                "repeatPercent", Math.round(100 * REPEAT_SCALE),
                "slowPercent", Math.round(100 * THREE_PORTAL_SLOW),
                "slowSeconds", THREE_PORTAL_SLOW_TICKS / 20.0);
    }

    @Override public void windupPose(Cast c, boolean winding) { InkCastCues.charge(c, winding); }

    private static final class BurstAudio {
        Vec3 lastPos;
        long lastTick = Long.MIN_VALUE;
        int nearbyCount;
    }

    @Override
    public void release(Cast c) {
        float baseDamage = DAMAGE.value(c);
        c.windup(WINDUP_TICKS, 0, () -> {
            c.offensiveAction();
            Map<UUID, Integer> hitCounts = new HashMap<>();
            Map<UUID, Integer> portaledCounts = new HashMap<>();
            BurstAudio burstAudio = new BurstAudio();
            fireBolt(c, 0, baseDamage, hitCounts, portaledCounts, burstAudio);
            for (int shot = 1; shot < SHOTS; shot++) {
                int shotIndex = shot;
                c.actionLater(shot * SHOT_GAP_TICKS, () -> fireBolt(c, shotIndex, baseDamage, hitCounts, portaledCounts, burstAudio));
            }
        });
    }

    private static void fireBolt(Cast c, int shotIndex, float baseDamage,
                                 Map<UUID, Integer> hitCounts, Map<UUID, Integer> portaledCounts,
                                 BurstAudio burstAudio) {
        if (!c.player.isAlive() || !c.data.getCharacterId().equals("xuanchen")) return;
        InkCastCues.release(c);
        InkVisuals.soundAt(c, c.player.getEyePosition(), SoundEvents.BOOK_PAGE_TURN, 0.48f, 1.18f + shotIndex * 0.08f);
        Vec3 aim = c.player.getLookAngle();
        InkPortals.launchRefractable(c, aim, RANGE, SPEED, HIT_RADIUS,
                (target, contact, portaled) -> {
                    if (!c.hero(target)) {
                        // 穿透非英雄目标（小兵/野怪），不引发爆裂且不扣减后续法矢
                        return false;
                    }
                    burst(c, contact, contact, portaled, baseDamage, hitCounts, portaledCounts, burstAudio);
                    return true;
                },
                (impactPos, travelDir, portaled) -> {
                    Vec3 sightOrigin = travelDir == null
                            ? impactPos.add(0, 0.1, 0)
                            : impactPos.subtract(travelDir.normalize().scale(0.15));
                    burst(c, impactPos, sightOrigin, portaled, baseDamage, hitCounts, portaledCounts, burstAudio);
                });
    }

    private static void burst(Cast c, Vec3 center, Vec3 sightOrigin, boolean portaled,
                              float baseDamage, Map<UUID, Integer> hitCounts, Map<UUID, Integer> portaledCounts,
                              BurstAudio burstAudio) {
        ServerLevel level = c.player.level();
        double radiusSqr = BLAST_RADIUS * BLAST_RADIUS;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(center, center).inflate(BLAST_RADIUS + 0.8),
                t -> SkillTargets.enemy(c.player, t)
                        && t.getBoundingBox().distanceToSqr(center) <= radiusSqr
                        && InkPortals.clearSight(level, sightOrigin, t.getBoundingBox().getCenter()))) {
            UUID id = target.getUUID();
            int prior = hitCounts.getOrDefault(id, 0);
            float dmg = baseDamage
                    * (prior == 0 ? 1.0f : REPEAT_SCALE)
                    * (portaled ? InkPortals.REFRACT_DAMAGE_MULTIPLIER : 1.0f);
            hitCounts.put(id, prior + 1);
            c.damageRapid(target, dmg, DAMAGE.kind());
            if (portaled) {
                int pCount = portaledCounts.getOrDefault(id, 0) + 1;
                portaledCounts.put(id, pCount);
                if (pCount == SHOTS) {
                    c.slow(target, THREE_PORTAL_SLOW, THREE_PORTAL_SLOW_TICKS);
                }
            }
        }
        RefractionPrisms.onSkillArea(c, center, sightOrigin, BLAST_RADIUS);
        com.myriad.character.skills.rivet.RivetBarricades.onSkillArea(c, center, sightOrigin, BLAST_RADIUS);
        long now = c.now();
        boolean nearPrev = burstAudio.lastPos != null
                && burstAudio.lastPos.distanceToSqr(center) <= 2.5 * 2.5
                && now - burstAudio.lastTick <= 6;
        if (!nearPrev || now > burstAudio.lastTick) {
            int cluster = nearPrev ? ++burstAudio.nearbyCount : (burstAudio.nearbyCount = 0);
            float volume = cluster == 0 ? 0.58f : cluster == 1 ? 0.34f : 0.22f;
            float pitch = (portaled ? 1.24f : 1.08f) + cluster * 0.10f;
            InkVisuals.soundAt(c, center, ModSounds.foley("wood"), volume, pitch);
            burstAudio.lastPos = center;
            burstAudio.lastTick = now;
        }
        AbilityVisuals.burst(c, center, BLAST_RADIUS * 0.55);
        AbilityVisuals.seal(c, center, BLAST_RADIUS * 0.45, false);
    }
}
