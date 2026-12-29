package com.myriad.character.skills.fenjue;

import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.InputFailure;
import com.myriad.combat.SkillTargets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.myriad.character.skills.fenjue.vfx.FlameRouteVfx;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Q: 烈焰斩 — 0 mana, +25 heat. Two cross blade sweeps; in Red Blade (>=50) fires a 3rd 10-block Fissure Wave (+25% slow).
 * Sweeping over friendly W Flame/Magma Trails ignites and consumes the entire trail for bonus AoE damage.
 */
public final class FlameSlashSkill extends AbilitySkill {
    public static final int HEAT_GAIN = 25, WAVE_HIT_TICK = 10, WAVE_SLOW_TICKS = 24;
    public static final double WAVE_RANGE = 10, WAVE_HALF_WIDTH = 1.6;
    public static final float WAVE_SLOW_RATE = 0.25f;

    private static final AbilityDamageFormula SWEEP =
            AbilityDamageFormula.bonusPhysical(46, 14, .35f).segment("skill.myriad.damage.segment.sweep", 2);
    private static final AbilityDamageFormula WAVE =
            AbilityDamageFormula.bonusPhysical(42, 14, .35f).segment("skill.myriad.damage.segment.chain", 1);
    private static final AbilityDamageFormula TRAIL_DETONATE =
            AbilityDamageFormula.bonusPhysical(35, 12, .30f).segment("skill.myriad.damage.segment.splash", 1);

    static float trailDetonateDamage(Cast c) {
        int qRank = Math.clamp(Math.max(1, c.data.skillLevel("g1_fenjue_n1")), 1, 5);
        return TRAIL_DETONATE.value(qRank, c.totalPhysicalAttack, c.totalSpellPower, c.bonusPhysicalAttack, 0);
    }

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(SWEEP, WAVE, TRAIL_DETONATE);
    }

    public FlameSlashSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public boolean canRelease(Cast c) {
        return FurnaceHeat.canCastMinor(c.player);
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return InputFailure.CHANNEL;
    }

    @Override public void present(Cast c) {
        var p = FlameSlashAim.recipe(c.player.getId(), c.player.getEyePosition(), c.player.getLookAngle(), c.player.getYRot(), c.now());
        double rate = ActionTime.multiplier(c.player.getUUID(), c.now());
        int life = Math.min(120, (int)Math.ceil(p.life() / rate));
        AbilityVisuals.emit(c, p.kind(), p.from(), p.to(), p.radius(), p.angle(), life, false);
        FlameSlashAudio.play(c);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        boolean redBlade = FurnaceHeat.spendRedBladeAndAddHeat(c.player, HEAT_GAIN);
        if (redBlade) {
            FurnaceHeat.markHotCast(c.player, c.castId());
        }
        var visual = FlameSlashAim.recipe(c.player.getId(), c.player.getEyePosition(), c.player.getLookAngle(), c.player.getYRot(), c.now());
        Vec3 castOrigin = c.player.position();
        Vec3 flatDir = c.forward(1);
        float sweepDmg = SWEEP.value(c);
        float trailDmg = TRAIL_DETONATE.value(c);

        for (int cut = 0; cut < 2; cut++) {
            var sweep = FlameSlashAim.sweep(visual, cut);
            c.actionLater(FlameSlashAim.hitTick(cut), () -> {
                Set<UUID> struck = new HashSet<>();
                for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class, sweep.bounds(),
                        t -> SkillTargets.enemy(c.player, t))) {
                    if (sweep.contains(target.getBoundingBox())
                            && c.player.level().clip(new ClipContext(visual.from(), target.getBoundingBox().getCenter(),
                                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() == HitResult.Type.MISS) {
                        if (c.damage(target, sweepDmg, SWEEP.kind())) struck.add(target.getUUID());
                    }
                }
                FlameTrails.detonateIntersectingSweep(c, sweep, trailDmg, struck);
            });
        }

        if (redBlade) {
            float waveDmg = WAVE.value(c);
            int warning = FlameTrails.nextVisualId();
            AbilityVisuals.groundWarning(c, castOrigin, waveEnd(c, castOrigin, flatDir),
                    WAVE_HALF_WIDTH, FlameRouteVfx.WAVE_AIM, warning);
            c.actionLater(WAVE_HIT_TICK, () -> {
                AbilityVisuals.finishFlight(c, warning);
                fireFissureWave(c, castOrigin, flatDir, waveDmg, trailDmg);
            });
        }
    }

    private static Vec3 waveEnd(Cast c, Vec3 origin, Vec3 direction) {
        ServerLevel level = (ServerLevel) c.player.level();
        Vec3 rayStart = origin.add(0, 0.8, 0);
        Vec3 rayDesired = rayStart.add(direction.scale(WAVE_RANGE));
        var block = level.clip(new ClipContext(rayStart, rayDesired, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
        Vec3 rayEnd = block.getType() == HitResult.Type.MISS ? rayDesired : block.getLocation();
        return new Vec3(rayEnd.x, origin.y, rayEnd.z);
    }

    private void fireFissureWave(Cast c, Vec3 origin, Vec3 direction, float waveDmg, float trailDmg) {
        ServerLevel level = (ServerLevel) c.player.level();
        Vec3 rayStart = origin.add(0, 0.8, 0);
        Vec3 groundEnd = waveEnd(c, origin, direction);
        double length = origin.distanceTo(groundEnd);

        AABB search = new AABB(origin, groundEnd).inflate(WAVE_HALF_WIDTH + 0.5, 2.2, WAVE_HALF_WIDTH + 0.5);
        Set<UUID> hit = new HashSet<>();
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, search,
                t -> SkillTargets.enemy(c.player, t))) {
            Vec3 rel = target.position().subtract(origin);
            double along = rel.x * direction.x + rel.z * direction.z;
            if (along < -0.5 || along > length + 0.5 || Math.abs(rel.y) > 2.2) continue;
            double side = Math.abs(rel.x * (-direction.z) + rel.z * direction.x);
            if (side > WAVE_HALF_WIDTH + target.getBbWidth() * 0.4) continue;
            if (level.clip(new ClipContext(rayStart, target.getBoundingBox().getCenter(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() != HitResult.Type.MISS) {
                continue;
            }
            if (hit.add(target.getUUID())) {
                c.damageRapid(target, waveDmg, WAVE.kind());
                c.slow(target, WAVE_SLOW_RATE, WAVE_SLOW_TICKS);
            }
        }
        FlameTrails.detonateIntersectingLine(c, origin, groundEnd, WAVE_HALF_WIDTH, trailDmg, hit);

        AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, origin, groundEnd,
                WAVE_HALF_WIDTH, FlameRouteVfx.WAVE_HIT, 8, false);
        level.playSound(null, origin.x, origin.y + 0.5, origin.z,
                SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 0.85f, 0.85f);
    }
}
