package com.myriad.character.skills.yingxiao;

import static com.myriad.registry.ModSounds.Night.*;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Q「影杀」：主匕 15 格飞匕 + 18 格内所有存活影分身同步朝准星落点甩出影匕，独立判背刺，多匕同中 60% 衰减并延长减速 0.5s，任意背刺返 1.5s CD。 */
public final class ShadowDaggerSkill extends AbilitySkill {
    public static final double RANGE = 15.0;
    public static final double SPEED = 1.5;
    public static final double RADIUS = 0.8;
    public static final float SLOW_RATE = 0.25f;
    public static final int SLOW_TICKS = 30;
    public static final int EXTRA_SLOW_TICKS = 10;
    public static final float CLONE_DAMAGE_RATIO = 0.60f;
    public static final int BACKSTAB_REFUND_TICKS = 30;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(45, 20.25f, .55f, .5f);

    private static final class RoundState {
        final Set<UUID> hitTargets = new HashSet<>();
        final Map<UUID, Long> slowDeadlines = new HashMap<>();
        boolean refunded;
        final Map<UUID, Long> lastImpact = new HashMap<>();
    }

    public ShadowDaggerSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "range", RANGE,
                "speedBps", Math.round(SPEED * HeroProjectileTuning.SPEED * 20.0),
                "hitRadius", Math.round(RADIUS * HeroProjectileTuning.ENTITY_PADDING * 100.0) / 100.0,
                "slowPercent", Math.round(100 * SLOW_RATE),
                "slowSeconds", SLOW_TICKS / 20.0,
                "cloneRadius", ShadowClones.LINK_RANGE,
                "cloneDamagePercent", Math.round(100 * CLONE_DAMAGE_RATIO),
                "slowExtendSeconds", EXTRA_SLOW_TICKS / 20.0,
                "refundSeconds", BACKSTAB_REFUND_TICKS / 20.0);
    }

    @Override
    public boolean hasOwnCastSound() {
        return true;
    }

    @Override
    public void present(Cast c) {
        NightVisuals.daggerRelease(c);
        NightSkillPresentation.play(c, com.myriad.network.payload.NightSkillViewPayload.THROW, 9);
    }

    @Override
    public void release(Cast c) {
        c.offensiveAction();
        RoundState round = new RoundState();
        Vec3 eye = c.player.getEyePosition();
        Vec3 look = c.player.getLookAngle();
        Vec3 aimPoint = resolveAimPoint(c, eye, look);

        // 主匕优先注册，确保同刻抵达时优先以主匕作为首支 100% 结算
        c.actionProjectileFrom(eye, look, RANGE, SPEED, RADIUS,
                (target, contact) -> applyDaggerHit(c, round, c.player.position(), target, contact));

        for (ShadowClones.Clone clone : ShadowClones.linkedClones(c.player)) {
            Vec3 launchOrigin = clone.pos().add(0, c.player.getEyeHeight(), 0);
            Vec3 cloneAim = aimPoint.subtract(launchOrigin);
            if (cloneAim.lengthSqr() < 1.0E-6) cloneAim = look;
            Vec3 dir = cloneAim.normalize();
            int source = NightVisuals.pattern(clone);
            NightVisuals.daggerReleaseAt(c, launchOrigin, dir, source);
            if (launchOrigin.distanceToSqr(eye) > 4) NightAudio.play(c, launchOrigin, THROW);
            Vec3 cloneGroundPos = clone.pos();
            c.actionProjectileFrom(launchOrigin, dir, RANGE, SPEED, RADIUS, source,
                    (target, contact) -> ShadowClones.withCloneOrigin(cloneGroundPos,
                            () -> applyDaggerHit(c, round, cloneGroundPos, target, contact)));
        }

        NightAudio.play(c, eye.add(look.scale(.4)), THROW);
    }

    private static Vec3 resolveAimPoint(Cast c, Vec3 eye, Vec3 look) {
        LivingEntity locked = c.target(RANGE, false);
        if (locked != null) return locked.getBoundingBox().getCenter();
        var clip = c.player.level().clip(new ClipContext(eye, eye.add(look.scale(RANGE)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
        return clip.getType() != HitResult.Type.MISS ? clip.getLocation() : eye.add(look.scale(RANGE));
    }

    private void applyDaggerHit(Cast c, RoundState round, Vec3 originPos, LivingEntity target, Vec3 contact) {
        boolean firstHit = round.hitTargets.add(target.getUUID());
        float ratio = firstHit ? 1.0f : CLONE_DAMAGE_RATIO;
        boolean damaged = firstHit
                ? c.damage(target, DAMAGE.value(c) * ratio, DAMAGE.kind())
                : c.damageRapid(target, DAMAGE.value(c) * ratio, DAMAGE.kind());
        if (damaged) {
            Long previous = round.lastImpact.put(target.getUUID(), c.now());
            if (previous == null || previous != c.now()) NightAudio.impact(c, target, contact, HIT);
        }
        applyOrExtendSlow(c, round, target, firstHit);
        if (damaged && !round.refunded && ShadowClones.isBehind(originPos, target)) {
            round.refunded = true;
            int currentCd = c.data.getCooldown(getId());
            if (currentCd > 0) {
                c.data.setCooldown(getId(), Math.max(0, currentCd - BACKSTAB_REFUND_TICKS));
                PlayerDataProvider.syncToClient(c.player);
            }
        }
    }

    private static void applyOrExtendSlow(Cast c, RoundState round, LivingEntity target, boolean firstHit) {
        long now = c.now();
        double tenacity = target instanceof ServerPlayer
                ? Math.clamp(target.getAttributeValue(ModAttributes.TENACITY), 0, 60) / 100.0
                : 0.0;
        if (firstHit) {
            int effective = Math.max(1, (int) Math.ceil(SLOW_TICKS * (1.0 - tenacity)));
            round.slowDeadlines.put(target.getUUID(), now + effective);
            c.slow(target, SLOW_RATE, SLOW_TICKS);
            return;
        }
        int extra = Math.max(1, (int) Math.ceil(EXTRA_SLOW_TICKS * (1.0 - tenacity)));
        long deadline = Math.max(round.slowDeadlines.getOrDefault(target.getUUID(), now), now) + extra;
        round.slowDeadlines.put(target.getUUID(), deadline);
        int remaining = (int) Math.max(1L, deadline - now);
        int raw = tenacity >= 0.999 ? remaining : (int) Math.ceil(remaining / (1.0 - tenacity));
        c.slow(target, SLOW_RATE, raw);
    }

    @Override
    public void projectileBlockedByWind(Cast c, Vec3 contact) {
        NightAudio.play(c, contact, BLOCK);
    }
}
