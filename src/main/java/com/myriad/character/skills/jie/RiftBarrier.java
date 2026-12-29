package com.myriad.character.skills.jie;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/**
 * E2 · 横关：释放后 5 秒内获得 15%+5%/级攻速加成并将普攻转化为远程弯刃镰气，高速撕破前方空间并留下可与天地合缝共振的空间裂痕。
 */
final class RiftBarrier extends JieRework.Art {
    static final int BUFF_TICKS = 100;
    static final double WAVE_RANGE = 11.0;
    static final double WAVE_SPEED = 1.1;
    static final Identifier ATTACK_SPEED_ID = Identifier.fromNamespaceAndPath("myriad", "jie_hengguan_as");
    static final AbilityDamageFormula BASE = AbilityDamageFormula.bonusPhysical(70, 20, .50f).segment("skill.myriad.damage.jie_base", 1);
    static final AbilityDamageFormula CENTER = AbilityDamageFormula.bonusPhysical(32, 10, .15f).segment("skill.myriad.damage.jie_center", 1);

    RiftBarrier(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(BASE, CENTER); }
    @Override public boolean canRelease(Cast c) { return RiftWalk.canOpen(c); }

    static double attackSpeedBonus(int rank) {
        return 0.15 + 0.05 * Math.max(0, rank - 1);
    }

    static void clearAttackSpeed(ServerPlayer p) {
        var attr = p.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null && attr.getModifier(ATTACK_SPEED_ID) != null) {
            attr.removeModifier(ATTACK_SPEED_ID);
            syncVanillaAttackSpeed(p);
        }
    }

    private static void syncVanillaAttackSpeed(ServerPlayer p) {
        var vanilla = p.getAttribute(Attributes.ATTACK_SPEED);
        if (vanilla != null) {
            vanilla.setBaseValue(p.getAttributeValue(ModAttributes.ATTACK_SPEED));
        }
    }

    private static double reach(ServerPlayer p, Vec3 start, Vec3 dir) {
        // Compute reachable 3D flight endpoint against solid blocks and duel boundaries.
        double reach = 0;
        for (int i = 1; i <= WAVE_RANGE * 2; i++) {
            double d = i * .5;
            Vec3 probe = start.add(dir.scale(d));
            if (!SolitarySky.inside(p, probe) || !JieCombat.sight(p, start, probe)) break;
            reach = d;
        }
        return Math.max(1.5, reach);
    }

    static void preview(Cast c, boolean empowered) {
        var p = c.player;
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 start = p.getEyePosition().add(0, -.22, 0).add(dir.scale(.55));
        JieState.preview(c, start, start.add(dir.scale(reach(p, start, dir))), empowered ? 1.8 : 1.4, 0);
    }

    static boolean active(ServerPlayer p) {
        var s = JieState.find(p);
        return s != null && s.barrierCast != null && DuelClock.now(p) < s.barrierUntil;
    }

    @Override public void release(Cast c) {
        if (RiftWalk.exitFor(c, () -> activate(c))) return;
        var s = JieState.of(c.player);
        s.casting = true;
        JieAudio.pose(c.player, Move.CLEAVE, 10);
        JieAudio.play(c.player, "tear", .56f, .96f);
        c.actionLater(4, () -> {
            s.casting = false;
            if (c.data.getBuff("g1_stun") == 0) activate(c);
        });
    }

    private static void activate(Cast c) {
        var p = c.player;
        var s = JieState.of(p);
        long now = DuelClock.now(p);
        s.barrierCast = c;
        s.barrierUntil = now + BUFF_TICKS;
        c.data.setBuff("jie_barrier_wave", BUFF_TICKS);
        var attr = p.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null) {
            attr.addOrUpdateTransientModifier(new AttributeModifier(
                    ATTACK_SPEED_ID, attackSpeedBonus(c.rank), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            syncVanillaAttackSpeed(p);
        }
        JieBlade.refresh(p);
        JieAudio.pose(p, Move.BOUNDARY, 11);
        JieAudio.play(p, "pulse", .64f, 1.04f);
        AbilityVisuals.arc(c, p.position(), 3.6, 130);
        AbilityVisuals.burst(c, p.position().add(c.forward(1.6)).add(0, .9, 0), 1.35);
        PlayerDataProvider.syncToClient(p);
    }

    /** Launch a wide, piercing space-tearing crescent scythe wave along Jie's full 3D aim direction. */
    static void launchWave(ServerPlayer p, int step, boolean empowered) {
        var s = JieState.find(p);
        if (s == null || s.barrierCast == null) return;
        Cast c = s.barrierCast;
        long now = DuelClock.now(p);
        Vec3 rawLook = p.getLookAngle();
        Vec3 dir = rawLook.lengthSqr() > 1e-6 ? rawLook.normalize() : c.forward(1);
        Vec3 right = dir.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() > 1e-4 ? right.normalize() : JieCombat.side(c.forward(1));
        Vec3 up = right.cross(dir).normalize();
        Vec3 start = p.getEyePosition().add(0, -0.22, 0).add(dir.scale(0.55));
        double effectiveReach = reach(p, start, dir);
        Vec3 visualEnd = start.add(dir.scale(effectiveReach));
        double halfWidth = empowered ? 1.8 : 1.4;
        float mult = (step == 3 ? 1.15f : 1.0f) * (empowered ? 1.30f : 1.0f);
        int travelTicks = Math.max(4, (int) Math.ceil(effectiveReach / WAVE_SPEED));
        // Encode signed slash tilt in [0..360]: 180 + tilt for alternating diagonals, 330 for crossed heavy/empowered cleave.
        double encodedAngle = (empowered || step == 3) ? 330.0 : (step == 1 ? 158.0 : 202.0);

        p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
        JieAudio.pose(p, empowered ? Move.FINAL : step == 1 ? Move.IAI_SWEEP : step == 2 ? Move.IAI_BACK : Move.RECAST_LIFT, 13);
        JieAudio.play(p, "wave", empowered ? .64f : step == 3 ? .58f : .50f, step == 3 ? .88f : empowered ? .94f : 1.04f);
        AbilityVisuals.emit(c, 8, start, visualEnd, halfWidth, encodedAngle, travelTicks + 3, false);

        var wave = new Wave(c, start, dir, right, up, effectiveReach, halfWidth, mult, step == 3, empowered, SolitarySky.layer(p));
        s.waves.add(wave);
        // The residual seam retains its original two-block minimum independently of the wave.
        s.seam = new Seam(c, start.add(dir.scale(.5)), start.add(dir.scale(Math.max(2, effectiveReach))),
                dir, right, up, now + 50, SolitarySky.layer(p));
        wave.advance(0, Math.min(wave.reach, WAVE_SPEED));
    }

    static final class Wave {
        final Cast c;
        final Vec3 origin, dir, right, up;
        final double reach, halfWidth;
        final float mult;
        final boolean thirdStep, empowered;
        final SolitarySky.Duel layer;
        final Set<UUID> hitIds = new HashSet<>();
        double traveled;
        int ticks;
        boolean impacted;

        Wave(Cast c, Vec3 origin, Vec3 dir, Vec3 right, Vec3 up, double reach, double halfWidth, float mult,
             boolean thirdStep, boolean empowered, SolitarySky.Duel layer) {
            this.c = c;
            this.origin = origin;
            this.dir = dir;
            this.right = right;
            this.up = up;
            this.reach = reach;
            this.halfWidth = halfWidth;
            this.mult = mult;
            this.thirdStep = thirdStep;
            this.empowered = empowered;
            this.layer = layer;
        }

        boolean tick(long now) {
            var p = c.player;
            if (!p.isAlive() || p.isRemoved() || SolitarySky.layer(p) != layer || JieState.outside(p)) return false;
            double step = WAVE_SPEED * ActionTime.multiplier(p.getUUID(), now);
            double prev = traveled;
            traveled = Math.min(reach, traveled + step);
            ticks++;
            advance(prev, traveled);
            if (ticks % 2 == 0) {
                Vec3 wake = origin.add(dir.scale(Math.max(.5, traveled - .5)));
                SolitarySky.spark(p, wake, ParticleTypes.REVERSE_PORTAL);
            }
            return traveled < reach - .01;
        }

        void advance(double fromDist, double toDist) {
            var p = c.player;
            Vec3 mid = origin.add(dir.scale((fromDist + toDist) * .5));
            double scan = (toDist - fromDist) * .5 + halfWidth + 1.8;
            for (var t : c.enemies(mid, scan)) {
                if (hitIds.contains(t.getUUID())) continue;
                Vec3 targetCenter = t.position().add(0, t.getBbHeight() * .5, 0);
                Vec3 delta = targetCenter.subtract(origin);
                double z = delta.dot(dir);
                double x = Math.abs(delta.dot(right));
                double yOff = Math.abs(delta.dot(up));
                if (z < fromDist - .7 || z > toDist + .7 || x > halfWidth + t.getBbWidth() * .5
                        || yOff > 1.25 + t.getBbHeight() * .5) continue;
                if (!JieCombat.sight(p, origin, targetCenter)) continue;
                hitIds.add(t.getUUID());
                float raw = BASE.value(c) * mult;
                if (JieCombat.hit(c, t, raw)) {
                    if (thirdStep && !JieCombat.immune(t)) JieState.slow(c, t, .30f, 20);
                    AbilityVisuals.burst(c, targetCenter, empowered ? 1.45 : 1.15);
                    if (!impacted) {
                        impacted = true;
                        JieAudio.contact(p, empowered ? 80 : 60);
                        JieAudio.play(p, targetCenter, "hit", empowered ? .62f : .52f, empowered ? 1.08f : 1.0f);
                    }
                }
            }
        }
    }

    /** Lingering spatial seam left by the latest crescent wave; resonates with FoldHeavens (R2). */
    static final class Seam {
        final Cast c;
        final Vec3 from, to, dir, right, up;
        final long until;
        final SolitarySky.Duel layer;
        boolean resonated;

        Seam(Cast c, Vec3 from, Vec3 to, Vec3 dir, Vec3 right, Vec3 up, long until, SolitarySky.Duel layer) {
            this.c = c;
            this.from = from;
            this.to = to;
            this.dir = dir;
            this.right = right;
            this.up = up;
            this.until = until;
            this.layer = layer;
        }

        boolean overlaps(Vec3 origin, Vec3 forward) {
            if (resonated || SolitarySky.layer(c.player) != layer) return false;
            for (int i = 0; i <= 10; i++) {
                Vec3 pt = from.lerp(to, i / 10.0);
                if (FoldHeavens.within(c, origin, forward, pt, 1.8)) return true;
            }
            return false;
        }

        void detonate(JieState state) {
            if (resonated) return;
            resonated = true;
            state.seam = null;
            Vec3 mid = from.lerp(to, .5);
            double halfLen = Math.max(1.0, from.distanceTo(to) * .5);
            JieAudio.play(c.player, mid, "tear", .72f, .86f);
            JieAudio.play(c.player, mid, "pulse", .62f, 1.05f);
            AbilityVisuals.emit(c, 5, from, to, 1.35, 0, 12, false);
            AbilityVisuals.burst(c, mid, 1.9);
            for (var t : c.enemies(mid, halfLen + 2.2)) {
                Vec3 targetCenter = t.position().add(0, t.getBbHeight() * .5, 0);
                Vec3 delta = targetCenter.subtract(from);
                double z = delta.dot(dir);
                if (z < -.5 || z > halfLen * 2 + .5
                        || Math.abs(delta.dot(right)) > 1.8 + t.getBbWidth() * .5
                        || Math.abs(delta.dot(up)) > 1.8 + t.getBbHeight() * .5) continue;
                if (JieCombat.sight(c.player, from, targetCenter)) {
                    JieCombat.hit(c, t, CENTER.value(c));
                }
            }
        }
    }
}
