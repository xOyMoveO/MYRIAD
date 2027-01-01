package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** Q 纸鹤传音：指友结契相向互奶回蓝；指敌本体与契约队友/铃台双鹤合围触发双铃共振沉默。 */
public final class PaperCraneSkill extends AbilitySkill {
    public static final double RANGE = 14.0;
    public static final double MAX_TETHER_RANGE = 22.0;
    public static final int BASE_FLIGHT_TICKS = 12;
    public static final int MANA_RESTORE = 25;
    public static final float RETURN_HEAL_RATIO = 0.35f;
    public static final float SELF_HEAL_RATIO = 0.45f;
    public static final float MIRROR_DAMAGE_RATIO = 0.50f;
    public static final float ARTIFICIAL_MIRROR_DAMAGE_RATIO = 0.20f;
    public static final float BEACON_ECHO_RATIO = 0.30f;
    public static final float SLOW = 0.20f;
    public static final int SLOW_TICKS = 24;

    private static final SupportAmount HEAL =
            new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 24f, 8f, 0.16f);

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 26, 9, 0.19f);

    public PaperCraneSkill(Definition definition) {
        super(definition);
    }

    public static double flightWork() {
        return BASE_FLIGHT_TICKS / HeroProjectileTuning.SPEED;
    }

    public static int flightTicks() {
        return (int) Math.ceil(flightWork());
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "targetRange", RANGE,
                "manaRestore", MANA_RESTORE,
                "returnHealPercent", Math.round(100 * RETURN_HEAL_RATIO),
                "selfHealPercent", Math.round(100 * SELF_HEAL_RATIO),
                "mirrorDamagePercent", Math.round(100 * MIRROR_DAMAGE_RATIO),
                "artificialMirrorDamagePercent", Math.round(100 * ARTIFICIAL_MIRROR_DAMAGE_RATIO),
                "slowPercent", Math.round(100 * SLOW),
                "slowSeconds", SLOW_TICKS / 20.0);
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(HEAL);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public void release(Cast c) {
        CovenantLink.casting(c);
        LivingEntity enemy = c.target(RANGE, false);
        LivingEntity friend = c.target(RANGE, true);
        boolean chooseEnemy = enemy != null
                && (friend == null || enemy.distanceToSqr(c.player) <= friend.distanceToSqr(c.player));
        if (chooseEnemy) {
            c.offensiveAction();
            com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.NEEDLE, 10);
            launchEnemyCrane(c, c.player.getEyePosition(), enemy, -1.0, 1.0f, true, SpiritCues.MAIN, c.player, CovenantLink.SourceKind.SELF);

            CovenantLink.SecondarySource secondary = CovenantLink.secondarySource(c.player);
            if (secondary != null) {
                Vec3 mirrorStart = secondary.ally() != null
                        ? secondary.ally().getEyePosition()
                        : secondary.position().add(0, 1.2, 0);
                boolean artificial = secondary.type() != CovenantLink.SecondaryType.ALLY;
                launchEnemyCrane(c, mirrorStart, enemy, 1.0,
                        artificial ? ARTIFICIAL_MIRROR_DAMAGE_RATIO : MIRROR_DAMAGE_RATIO,
                        false, SpiritCues.MIRROR, secondary.ally(),
                        artificial ? CovenantLink.SourceKind.ARTIFICIAL_MIRROR : CovenantLink.SourceKind.MIRROR);
            }

            Vec3 thirdBeacon = CovenantLink.thirdCornerBeacon(c.player, enemy.position());
            if (thirdBeacon != null) {
                launchEnemyCrane(c, thirdBeacon.add(0, 1.2, 0), enemy, 0.45, BEACON_ECHO_RATIO, false,
                        SpiritCues.ECHO, null, CovenantLink.SourceKind.MIRROR);
            }
            return;
        }

        if (friend instanceof ServerPlayer ally) {
            com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.BOUNDARY, 10);
            CovenantLink.bind(c.player, ally);
            launchAllyCrane(c, c.player.getEyePosition(), ally, -1.0, 1.0f, true);
            launchAllyCrane(c, ally.getEyePosition(), c.player, 1.0, RETURN_HEAL_RATIO, false);
            return;
        }

        // 无目标时纸鹤绕回云笙自身
        com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.BOUNDARY, 10);
        launchAllyCrane(c, c.player.getEyePosition(), c.player, 1.0, SELF_HEAL_RATIO, true);
    }

    private void launchEnemyCrane(Cast c, Vec3 start, LivingEntity target, double bend,
                                  float damageScale, boolean applySlow, int source, LivingEntity anchor,
                                  CovenantLink.SourceKind hitSource) {
        launchArc(c, start, target, bend, true, source, anchor, (at, f) -> {
            float dmg = DAMAGE.value(c) * damageScale;
            boolean direct = source == SpiritCues.MAIN;
            boolean hit = direct ? c.damage(target, dmg, DAMAGE.kind()) : c.damage(target, dmg, DAMAGE.kind(), false);
            if (applySlow) {
                c.slow(target, SLOW, SLOW_TICKS);
            }
            if (hit || target.isAlive()) {
                if (CovenantLink.recordHit(c, target, hitSource)) return;
            }
            AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, at, at.add(f), 0.8, 2, 9, false);
        });
    }

    private void launchAllyCrane(Cast c, Vec3 start, LivingEntity target, double bend,
                                 float healScale, boolean restoreMana) {
        launchArc(c, start, target, bend, false, restoreMana ? SpiritCues.MAIN : SpiritCues.RETURN,
                restoreMana ? c.player : CovenantLink.activeAlly(c.player), (at, f) -> {
            c.heal(target, HEAL.value(c) * healScale);
            if (restoreMana && target instanceof ServerPlayer ally) {
                var d = PlayerDataProvider.get(ally);
                d.setMana(Math.min((float) ally.getAttributeValue(ModAttributes.MAX_MANA), d.getMana() + MANA_RESTORE));
                PlayerDataProvider.syncToClient(ally);
            }
            AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, at, at.add(f), 0.8, 3, 9, false);
        });
    }

    @FunctionalInterface
    private interface Arrival {
        void onArrive(Vec3 at, Vec3 forward);
    }

    private void launchArc(Cast c, Vec3 start, LivingEntity target, double bend, boolean checkLineOfSight,
                           int source, LivingEntity anchor, Arrival onArrive) {
        SpiritCues.start(c, start, target.getBoundingBox().getCenter(), source, anchor);
        final Vec3[] last = {start};
        int visual = c.newVisualInstance();
        UUID flight = UUID.randomUUID();
        var progress = new ActionTime.Progress(c.now());
        Runnable finish = () -> {
            ActionTime.clearTarget(flight);
            AbilityVisuals.finishFlight(c, visual);
        };
        double duration = flightWork();
        int timeout = HeroProjectileTuning.timeout(duration);
        c.whileActive(timeout, age -> {
            if (!target.isAlive() || target.level() != c.player.level()
                    || checkLineOfSight && !com.myriad.combat.SkillTargets.enemy(c.player,target)
                    || target.position().distanceToSqr(start) > MAX_TETHER_RANGE * MAX_TETHER_RANGE) {
                finish.run();
                return false;
            }
            progress.advance(c.now(), AbilityRuntime.projectileRate(c.player, flight, last[0], c.now()), duration);
            double u = Math.min(1, progress.completed() / duration);
            Vec3 end = target.position().add(0, target.getBbHeight() * 0.6, 0);
            Vec3 delta = end.subtract(start);
            Vec3 f = delta.lengthSqr() < 1e-6 ? c.forward(1) : delta.normalize();
            Vec3 side = AbilityMeshBuilder.side(f);
            Vec3 at = start.lerp(end, u).add(side.scale(bend * Math.sin(Math.PI * u) * 1.5))
                    .add(0, Math.sin(Math.PI * u) * 1.1, 0);
            var block = c.player.level().clip(new ClipContext(last[0], at,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
            if (block.getType() != HitResult.Type.MISS
                    || WindWallSystem.interceptProjectile(c.player, last[0], at) != null
                    || com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(c, last[0], at, 0.25) != null) {
                finish.run();
                AbilityVisuals.dissipate(c, at);
                return false;
            }
            AbilityVisuals.fieldLayer(c, AbilityVfxGeometry.FLIGHT, last[0], at, .22, source, 3, visual);
            last[0] = at;
            if (u < 1) {
                if (age >= timeout) {
                    finish.run();
                    AbilityVisuals.dissipate(c, at);
                    return false;
                }
                return true;
            }
            finish.run();
            if (checkLineOfSight && !c.player.hasLineOfSight(target)
                    && c.player.level().clip(new ClipContext(start, end,
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() != HitResult.Type.MISS) {
                AbilityVisuals.dissipate(c, at);
                return false;
            }
            onArrive.onArrive(at, f);
            return false;
        }, finish);
    }

    @Override
    public boolean visibleEffect(ServerPlayer viewer, com.myriad.network.payload.AbilityVfxPayload effect) {
        return effect.kind() != AbilityVfxGeometry.FLIGHT || SpiritCues.clear(viewer, effect.from());
    }

    @Override
    public void present(Cast c) {
        WarSpiritHandCues.cast(c);
        AbilityVisuals.seal(c, c.player.position(), 0.6, false);
    }
}
