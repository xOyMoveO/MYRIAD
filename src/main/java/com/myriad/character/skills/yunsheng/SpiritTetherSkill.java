package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** W 定契索：双源同索（双索合锁触发双铃共振沉默，连满升级 0.9s 二段禁锢）；单人无铃台时自动留 6s 临时回音小铃。 */
public final class SpiritTetherSkill extends AbilitySkill {
    public static final double RANGE = 12.0;
    public static final double MIRROR_RANGE = 10.0;
    public static final int TETHER_TICKS = 40;
    public static final int ROOT_TICKS = 10;
    public static final int RESONANT_END_ROOT_TICKS = 14;
    public static final float MIRROR_DAMAGE_RATIO = 0.50f;
    public static final float ARTIFICIAL_MIRROR_DAMAGE_RATIO = 0.30f;
    public static final float BEACON_ECHO_RATIO = 0.30f;
    public static final float SLOW = 0.25f;
    public static final int SLOW_TICKS = 30;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 30, 12, 0.23f).segment("skill.myriad.damage.segment.tether", 2);

    public SpiritTetherSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "targetRange", RANGE,
                "mirrorRange", MIRROR_RANGE,
                "tetherSeconds", TETHER_TICKS / 20.0,
                "rootSeconds", ROOT_TICKS / 20.0,
                "resonantRootSeconds", RESONANT_END_ROOT_TICKS / 20.0,
                "mirrorDamagePercent", Math.round(100 * MIRROR_DAMAGE_RATIO),
                "artificialMirrorDamagePercent", Math.round(100 * ARTIFICIAL_MIRROR_DAMAGE_RATIO),
                "tempBellSeconds", CovenantLink.TEMP_BELL_TICKS / 20.0,
                "slowPercent", Math.round(100 * SLOW),
                "slowSeconds", SLOW_TICKS / 20.0);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public boolean canRelease(Cast c) {
        return c.target(RANGE, false) != null;
    }

    @Override
    public void release(Cast c) {
        CovenantLink.casting(c);
        LivingEntity primary = c.target(RANGE, false);
        if (primary == null) return;
        c.offensiveAction();
        WarSpiritHandCues.cast(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.PURSUE, 10);

        // 先读取当前第二源（在留临时小铃之前，避免单人首次 W 立刻自我触发共振）
        CovenantLink.SecondarySource secondary = CovenantLink.secondarySource(c.player);
        Vec3 thirdBeacon = CovenantLink.thirdCornerBeacon(c.player, primary.position());

        SpiritCues.start(c, c.player.getEyePosition(), primary.getBoundingBox().getCenter(), SpiritCues.MAIN, c.player);
        c.damage(primary, DAMAGE.value(c), DAMAGE.kind());
        AbilityVisuals.following(c, AbilityVfxGeometry.BURST, primary, .72, SpiritCues.ROOT, ROOT_TICKS);
        c.root(primary, ROOT_TICKS, false);
        thread(c, c.player.position().add(0, 0.8, 0), primary, 0);
        CovenantLink.recordHit(c, primary, CovenantLink.SourceKind.SELF);

        LivingEntity mirrorTarget = null;
        if (secondary != null) {
            mirrorTarget = pickMirrorTarget(c, secondary.position(), primary);
        }

        boolean dualLocked = mirrorTarget == primary;
        boolean[] resonantEndApplied = {false};

        if (mirrorTarget != null) {
            LivingEntity mt = mirrorTarget;
            boolean artificial = secondary.type() != CovenantLink.SecondaryType.ALLY;
            float mirrorRatio = artificial ? ARTIFICIAL_MIRROR_DAMAGE_RATIO : MIRROR_DAMAGE_RATIO;
            SpiritCues.start(c, secondary.position().add(0, .8, 0), mt.getBoundingBox().getCenter(),
                    SpiritCues.MIRROR, secondary.ally());
            c.damage(mt, DAMAGE.value(c) * mirrorRatio, DAMAGE.kind(), false);
            thread(c, secondary.position().add(0, 0.8, 0), mt, 0);
            CovenantLink.recordHit(c, mt, artificial ? CovenantLink.SourceKind.ARTIFICIAL_MIRROR : CovenantLink.SourceKind.MIRROR);

            ServerPlayer anchorAlly = secondary.ally();
            Vec3 fixedOrigin = secondary.position();
            c.whileActive(TETHER_TICKS, a -> {
                Vec3 origin = anchorAlly != null && anchorAlly.isAlive() && anchorAlly.level() == c.player.level()
                        ? anchorAlly.position() : fixedOrigin;
                if (!mt.isAlive() || mt.level() != c.player.level()
                        || mt.position().distanceToSqr(origin) > MIRROR_RANGE * MIRROR_RANGE
                        || !hasClearSight(c, origin.add(0, 1.0, 0), mt)) {
                    return false;
                }
                if (a < TETHER_TICKS) {
                    if (a > 0 && a % 5 == 0) thread(c, origin.add(0, 0.8, 0), mt, a);
                    return true;
                }
                c.damage(mt, DAMAGE.value(c) * mirrorRatio, DAMAGE.kind(), false);
                if (dualLocked && mt == primary) {
                    if (!resonantEndApplied[0]) {
                        resonantEndApplied[0] = true;
                        finishLock(c, mt);
                    }
                } else {
                    c.slow(mt, SLOW, SLOW_TICKS);
                }
                thread(c, origin.add(0, 0.8, 0), mt, TETHER_TICKS);
                if (!dualLocked) AbilityVisuals.burst(c, mt.position(), 0.9);
                return false;
            });
        }

        if (thirdBeacon != null) {
            SpiritCues.start(c, thirdBeacon.add(0, .8, 0), primary.position(), SpiritCues.ECHO, null);
            c.damage(primary, DAMAGE.value(c) * BEACON_ECHO_RATIO, DAMAGE.kind(), false);
            thread(c, thirdBeacon.add(0, 0.8, 0), primary, 0);
            CovenantLink.recordHit(c, primary, CovenantLink.SourceKind.MIRROR);
        }

        // 单人无契约队友且无 E-A 铃台时，自动在云笙/目标侧 3 格留下 6 秒临时回音小铃
        if (secondary == null) {
            Vec3 bellPos = CovenantLink.placeTempBellIfNeeded(c.player, primary.position());
            if (bellPos != null) {
                AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL, bellPos, bellPos.add(c.forward(1)),
                        1.35, SpiritCues.BELL, 10 - (int) (c.now() % 10), false);
            }
        }

        c.whileActive(TETHER_TICKS, a -> {
            if (!primary.isAlive() || primary.level() != c.player.level()
                    || primary.distanceToSqr(c.player) > RANGE * RANGE || !c.player.hasLineOfSight(primary)) {
                return false;
            }
            if (a < TETHER_TICKS) {
                if (a > 0 && a % 5 == 0) thread(c, c.player.position().add(0, 0.8, 0), primary, a);
                return true;
            }
            c.damage(primary, DAMAGE.value(c), DAMAGE.kind());
            if (dualLocked) {
                if (!resonantEndApplied[0]) {
                    resonantEndApplied[0] = true;
                    finishLock(c, primary);
                }
            } else {
                c.slow(primary, SLOW, SLOW_TICKS);
            }
            WarSpiritHandCues.follow(c);
            com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.IAI_BACK, 9);
            thread(c, c.player.position().add(0, 0.8, 0), primary, TETHER_TICKS);
            if (!dualLocked) AbilityVisuals.burst(c, primary.position(), 1.0);
            return false;
        });
    }

    private static LivingEntity pickMirrorTarget(Cast c, Vec3 origin, LivingEntity primary) {
        if (primary.position().distanceToSqr(origin) <= MIRROR_RANGE * MIRROR_RANGE
                && hasClearSight(c, origin.add(0, 1.0, 0), primary)) {
            return primary;
        }
        return c.enemies(origin, MIRROR_RANGE).stream().filter(c::canAcquire)
                .filter(c::hero)
                .filter(e -> hasClearSight(c, origin.add(0, 1.0, 0), e))
                .min(Comparator.comparingDouble(e -> e.position().distanceToSqr(origin)))
                .orElse(null);
    }

    private static boolean hasClearSight(Cast c, Vec3 from, LivingEntity target) {
        Vec3 to = target.position().add(0, target.getBbHeight() * 0.6, 0);
        return c.player.level().clip(new ClipContext(from, to,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() == HitResult.Type.MISS;
    }

    private static void finishLock(Cast c, LivingEntity target) {
        c.root(target, RESONANT_END_ROOT_TICKS, false);
        AbilityVisuals.following(c, AbilityVfxGeometry.BURST, target, 1, SpiritCues.LOCK, RESONANT_END_ROOT_TICKS);
    }

    private static void thread(Cast c, Vec3 from, LivingEntity t, int elapsed) {
        boolean close = elapsed == TETHER_TICKS;
        var line = new AbilityVfxPayload(c.player.getId(), -1, 9, c.skill.index(),
                AbilityVfxGeometry.BEAM, from, t.position().add(0, .8, 0), .09f, elapsed / (float) TETHER_TICKS,
                close ? 8 : 5, c.wallTime(), false);
        AbilityVisuals.broadcast(c.player, line, viewer -> SpiritCues.clear(viewer, from)
                && (viewer == t || viewer.hasLineOfSight(t) && VisionSystem.canSee(viewer, t)));
    }
}
