package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.player.PlayerDataProvider;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Q · 钩月（断影背刺）：
 * 一段沿 3D 准星甩出 6.5 格暗月镰链，命中首个目标拉近并在目标身上钉入 2.5 秒「月楔」；
 * 二段续按 Q 撕裂空间瞬身闪现至目标正背后挥出背刺月斩（减速 + 立即刷新普攻），支持从入隙直接破壁背刺。
 */
final class MoonHook extends JieRework.Art {
    static final double HOOK_RANGE = 6.5;
    static final double BLINK_RANGE = 14.0;
    static final int MARK_TICKS = 50;
    static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(45, 26, .55f)
            .segment("skill.myriad.damage.jie_hook", 1);
    static final AbilityDamageFormula BACKSTAB = AbilityDamageFormula.bonusPhysical(65, 25, .45f)
            .segment("skill.myriad.damage.jie_backstab", 1);

    MoonHook(Definition def) { super(def); }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE, BACKSTAB); }
    @Override public int cooldownTicks(Cast c) { return 0; }

    @Override public boolean canRelease(Cast c) {
        return JieState.of(c.player).hook == null && super.canRelease(c);
    }

    @Override public boolean recastAvailable(Cast c) {
        var mark = JieState.of(c.player).hook;
        return mark != null && !mark.committed && mark.targetValid(c.player);
    }

    @Override public void recast(Cast c) {
        var state = JieState.of(c.player);
        var mark = state.hook;
        if (mark == null || mark.committed || state.casting || c.now() < mark.ready || c.now() > mark.until) return;
        if (c.data.getBuff("g1_root") > 0 || !mark.targetValid(c.player)) return;
        if (state.trip != null && (state.trip.exit != null || !RiftWalk.legal(c.player, c.player.position())
                || state.trip.inner && c.now() < state.trip.expires - 15)) return;
        mark.committed = true;
        c.data.setBuff("jie_hook_recast", 0);
        AbilityRuntime.recordInputRecovery(c.player);
        if (RiftWalk.exitFor(c, () -> mark.execute(state))) return;
        mark.execute(state);
    }

    @Override public void release(Cast c) {
        var p = c.player;
        var state = JieState.of(p);
        state.casting = true;
        JieAudio.pose(p, Move.NEEDLE, 11);
        JieAudio.play(p, "hook", .58f, 1f);
        Vec3 rawLook = p.getLookAngle();
        Vec3 dir = rawLook.lengthSqr() > 1e-6 ? rawLook.normalize() : c.forward(1);
        Vec3 right = dir.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() > 1e-4 ? right.normalize() : JieCombat.side(c.forward(1));
        Vec3 up = right.cross(dir).normalize();
        Vec3 finalRight = right;
        var launch = p.getEyePosition().add(0, -.2, 0);
        JieState.preview(c, launch, launch.add(dir.scale(HOOK_RANGE)), .60, 0);
        c.actionLater(3, () -> {
            state.casting = false;
            if (c.data.getBuff("g1_stun") > 0) {
                startCooldown(c, 0);
                return;
            }
            var origin = p.position();
            c.offensiveAction();
            var start = p.getEyePosition().add(0, -0.2, 0);
            AbilityVisuals.emit(c, 5, start, start.add(dir.scale(HOOK_RANGE)), .52, 0, 8, false);
            AbilityVisuals.arc(c, origin, Math.min(4.8, HOOK_RANGE), 34);
            var hit = c.enemies(origin.add(dir.scale(HOOK_RANGE * .5)), HOOK_RANGE * .5 + 1.5).stream()
                    .filter(t -> {
                        var tc = t.position().add(0, t.getBbHeight() * .5, 0);
                        var delta = tc.subtract(start);
                        double proj = delta.dot(dir);
                        if (proj < 0 || proj > HOOK_RANGE + t.getBbWidth() * .5) return false;
                        double lat = Math.abs(delta.dot(finalRight));
                        double vert = Math.abs(delta.dot(up));
                        return lat <= .60 + t.getBbWidth() * .5 && vert <= 1.15 + t.getBbHeight() * .5
                                && JieCombat.sight(p, start, tc);
                    })
                    .min(Comparator.comparingDouble(t -> t.distanceToSqr(origin)));
            if (hit.isPresent()) {
                catchTarget(c, state, hit.get());
            } else {
                startCooldown(c, 0);
            }
        });
    }

    private static void catchTarget(Cast c, JieState state, LivingEntity t) {
        var p = c.player;
        var delta = p.position().subtract(t.position()).multiply(1, 0, 1);
        double distance = delta.length();
        float damage = DAMAGE.value(c) * (distance >= 3.5 ? 1.2f : 1);
        // Unmanaged training targets may lose health without a hero combat receipt.
        // Register before damage so a synchronous lethal hit banks the same refund as Q2.
        var mark = new Mark(c, t, SolitarySky.layer(p));
        state.hook = mark;
        float before = t.getHealth();
        boolean hit = c.damageRapid(t, damage, DamageCalc.Kind.PHYSICAL) || t.getHealth() < before;
        if (!hit && !mark.lethal) {
            mark.finish(state);
            return;
        }
        JieAudio.contact(p, distance >= 3.5 ? 75 : 55);
        JieAudio.play(p, "hit", distance >= 3.5 ? .64f : .54f, distance >= 3.5 ? 1.12f : 1.02f);
        AbilityVisuals.emit(c, 5, p.position().add(0, .85, 0), t.position().add(0, .85, 0), .68, 0, 10, false);
        AbilityVisuals.burst(c, t.position().add(0, .9, 0), distance >= 3.5 ? 1.45 : 1.05);

        if (t.isAlive() && !mark.lethal) {
            // Pin 2.5s Moon Wedge mark on the hooked target for Stage 2 shadow-blink backstab.
            c.data.setBuff("jie_hook_recast", MARK_TICKS);
            AbilityVisuals.emit(c, 2, t.position().add(0, .06, 0), t.position().add(c.forward(1)), 1.15, 360, 10, false);
            PlayerDataProvider.syncToClient(p);
        } else {
            mark.finish(state);
            return;
        }

        if (distance <= 3.5) return;
        if (t instanceof ServerPlayer target) {
            var data = PlayerDataProvider.get(target);
            if (data.getBuff("g1_unstoppable") > 0 || data.getBuff("g1_control_immune") > 0) return;
        }
        if (!KnockbackBuffer.allow(t)) return;
        var room = SolitarySky.layer(p);
        var step = delta.normalize().scale((distance - 3.5) / 4);
        c.repeat(4, 1, tick -> {
            if (SolitarySky.layer(p) != room || !t.isAlive() || !c.enemy(t)) return;
            int pieces = Math.max(1, (int) Math.ceil(step.length() * 5));
            Vec3 sub = step.scale(1.0 / pieces);
            var stepOrigin = t.position();
            for (int i = 0; i < pieces; i++) {
                if (!JieCombat.move(t, sub)) break;
            }
            if (stepOrigin.distanceToSqr(t.position()) > .0001) com.myriad.game.realm.SkyDescent.displaced(c.player,t);
        });
    }

    static void startCooldown(Cast c, int discounts) {
        if (!TrainingMode.isNoCooldown(c.player)) {
            int ticks = AbilityRuntime.effectiveCooldownTicks(c.player, c.data, c.skill.getCooldownTicks(c.rank));
            for (int i = 0; i < discounts; i++) ticks = (ticks + 9) / 10;
            c.data.setCooldown(c.skill.getId(), ticks);
        }
        PlayerDataProvider.syncToClient(c.player);
    }

    static final class Mark {
        final Cast c;
        LivingEntity target;
        final SolitarySky.Duel layer;
        final long ready, until;
        int discounts;
        boolean done, committed, lethal;

        Mark(Cast c, LivingEntity target, SolitarySky.Duel layer) {
            this.c = c;
            this.target = target;
            this.layer = layer;
            this.ready = c.now() + 2;
            this.until = c.now() + MARK_TICKS;
        }

        boolean targetValid(ServerPlayer p) {
            if (done || lethal || target == null || !target.isAlive() || target.isRemoved() || target.level() != p.level()) return false;
            if (SolitarySky.layer(p) != layer || SolitarySky.layer(target) != layer) return false;
            if (JieState.hiddenFromLock(target) || !c.canAcquire(target)) return false;
            return p.distanceToSqr(target) <= BLINK_RANGE * BLINK_RANGE;
        }

        void tick(JieState state, long now) {
            if (done) return;
            var p = c.player;
            if (lethal || (!committed && now >= until) || target == null || !target.isAlive() || target.isRemoved()
                    || target.level() != p.level() || SolitarySky.layer(p) != layer
                    || SolitarySky.layer(target) != layer) {
                finish(state);
                return;
            }
            if (!committed && (now - ready) % 8 == 0 && c.canAcquire(target)) {
                AbilityVisuals.emit(c, 2, target.position().add(0, .06, 0),
                        target.position().add(c.forward(1)), 1.05, 360, 8, false);
                SolitarySky.spark(p, target.position().add(0, target.getBbHeight() * .7, 0), ParticleTypes.REVERSE_PORTAL);
            }
        }

        void execute(JieState state) {
            if (done) return;
            var p = c.player;
            if (!targetValid(p) || c.data.getBuff("g1_root") > 0 || c.data.getBuff("g1_stun") > 0) {
                finish(state);
                return;
            }
            Vec3 from = p.position();
            c.offensiveAction();
            Vec3 dest = findBehindSpot(p, target);
            Vec3 lookVec = target.getEyePosition().subtract(dest.add(0, p.getEyeHeight(), 0));
            float yaw = lookVec.horizontalDistanceSqr() > 1e-6
                    ? (float) (Mth.atan2(lookVec.z, lookVec.x) * (180.0 / Math.PI)) - 90.0f
                    : p.getYRot();
            float pitch = (float) Mth.clamp(
                    -(Mth.atan2(lookVec.y, Math.sqrt(lookVec.x * lookVec.x + lookVec.z * lookVec.z)) * (180.0 / Math.PI)),
                    -75.0, 75.0);

            // Brief untargetable shadow-blink shimmer + instant behind-target turn.
            state.untargetableUntil = c.now() + 3;
            p.teleportTo(p.level(), dest.x, dest.y, dest.z, Set.of(), yaw, pitch, false);
            p.setDeltaMovement(Vec3.ZERO);
            p.syncVelocity = true;

            Vec3 flatFace = target.position().subtract(dest).multiply(1, 0, 1);
            Vec3 strikeDir = flatFace.lengthSqr() > 1e-6 ? flatFace.normalize() : c.forward(1);

            // Departure rift shatter + full blink slash line + crossed backstab crescent.
            AbilityVisuals.burst(c, from.add(0, .95, 0), 1.25);
            AbilityVisuals.emit(c, 6, from, from.add(strikeDir), 1.1, 0, 8, false);
            if (from.distanceToSqr(dest) > .25) {
                AbilityVisuals.emit(c, 5, from.add(0, .95, 0), dest.add(0, .95, 0), .95, 0, 11, false);
                for (int i = 1; i <= 5; i++) {
                    SolitarySky.spark(p, from.lerp(dest, i / 6.0).add(0, .85, 0), ParticleTypes.REVERSE_PORTAL);
                }
            }
            AbilityVisuals.arc(c, dest, 3.2, 150);
            AbilityVisuals.emit(c, 8, dest.add(0, 1.0, 0), dest.add(strikeDir.scale(3.6)).add(0, 1.0, 0),
                    1.45, 330.0, 8, false);

            JieAudio.pose(p, Move.IAI_RISE, 11);
            JieAudio.play(p, "backstab", .72f, 1f);

            if (JieCombat.hit(c, target, BACKSTAB.value(c))) {
                if (!JieCombat.immune(target)) JieState.slow(c, target, .30f, 20);
                JieAudio.contact(p, 95);
                JieAudio.play(p, "hit", .66f, 1.08f);
                AbilityVisuals.burst(c, target.position().add(0, .95, 0), 1.6);
            }
            JieBlade.refresh(p);
            finish(state);
        }

        private static Vec3 findBehindSpot(ServerPlayer p, LivingEntity target) {
            Vec3 tPos = target.position();
            Vec3 tLook = Vec3.directionFromRotation(0, target.getYRot());
            Vec3 back = tLook.lengthSqr() > 1e-6 ? tLook.normalize().scale(-1) : p.position().subtract(tPos).multiply(1, 0, 1).normalize();
            if (back.lengthSqr() < 1e-6) back = new Vec3(0, 0, 1);
            double[] angles = {0, 45, -45, 90, -90, 135, -135};
            double[] radii = {1.5, 1.0};
            for (double rad : radii) {
                for (double deg : angles) {
                    double r = Math.toRadians(deg);
                    Vec3 dir = new Vec3(
                            back.x * Math.cos(r) - back.z * Math.sin(r),
                            0,
                            back.x * Math.sin(r) + back.z * Math.cos(r));
                    Vec3 candidate = tPos.add(dir.scale(rad));
                    if (RiftWalk.legal(p, candidate)) return candidate;
                }
            }
            return RiftWalk.legal(p, tPos) ? tPos : p.position();
        }

        void finish(JieState state) {
            if (done) return;
            done = true;
            if (state.hook == this) state.hook = null;
            c.data.setBuff("jie_hook_recast", 0);
            startCooldown(c, discounts);
        }
    }
}
