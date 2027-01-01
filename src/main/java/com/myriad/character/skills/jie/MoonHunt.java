package com.myriad.character.skills.jie;

import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.combat.DamageCalc;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

final class MoonHunt extends JieRework.Art {
    static final double DASH_DISTANCE = 7.0;
    static final AbilityDamageFormula CUT = AbilityDamageFormula.bonusPhysical(180, 60, .5f).segment("skill.myriad.damage.jie_cut",1);
    static final AbilityDamageFormula TEAR = AbilityDamageFormula.bonusPhysical(90, 36, .25f).segment("skill.myriad.damage.jie_tear",1);
    MoonHunt(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(CUT, TEAR); }
    @Override public int cooldownTicks(Cast c) { return 0; }
    @Override public boolean recastWhileRooted() { return true; }

    @Override public boolean canRelease(Cast c) {
        return JieState.of(c.player).hunt == null && RiftWalk.canOpen(c);
    }

    @Override public boolean recastAvailable(Cast c) { return JieState.of(c.player).hunt != null; }

    @Override public void recast(Cast c) {
        var state = JieState.of(c.player);
        var hunt = state.hunt;
        if (hunt == null || state.casting || c.now() < hunt.ready || c.now() > hunt.until) return;
        AbilityRuntime.recordInputRecovery(c.player);
        hunt.begin(state, false);
    }

    @Override public void release(Cast c) {
        var state = JieState.of(c.player);
        var hunt = new Sequence(c);
        if (!RiftWalk.exitFor(c, () -> hunt.begin(state, true))) hunt.begin(state, false);
    }

    static final class Sequence {
        final Cast c;
        final Set<UUID> first = new HashSet<>(), both = new HashSet<>();
        int step, discounts;
        long ready, until;
        Vec3 facing, dashFrom;

        Sequence(Cast c) { this.c = c; facing = c.forward(1); }

        void begin(JieState state, boolean fromRift) {
            state.hunt = this;
            state.casting = true;
            step++;
            dashFrom = c.player.position();
            facing = c.forward(1);
            JieAudio.play(c.player, step == 1 ? "draw" : step == 2 ? "rise" : "tear",
                    step == 1 ? .56f : step == 2 ? .60f : .60f,
                    step == 1 ? 1.04f : step == 2 ? 1.08f : 1.0f);
            JieAudio.pose(c.player, step == 1 ? Move.IAI_LOW : step == 2 ? Move.IAI_DASH : Move.IAI_FINISH,
                    step == 3 ? 14 : 10);
            until = Long.MAX_VALUE;
            c.data.setBuff("jie_hunt_recast", 0);
            if (fromRift) {
                resolve(state, true);
                return;
            }
            if (step == 1) JieState.preview(c, dashFrom, dashFrom.add(facing), 3.5, 85);
            if (step == 2 && c.data.getBuff("g1_root") <= 0) {
                stepThrough();
                state.untargetableUntil = c.now() + 3;
                Vec3 dashTo = c.player.position();
                AbilityVisuals.burst(c, dashFrom.add(0, .9, 0), 1.05);
                if (dashFrom.distanceToSqr(dashTo) > .25) {
                    AbilityVisuals.emit(c, 5, dashFrom.add(0, .95, 0), dashTo.add(0, .95, 0), .92, 0, 10, false);
                    for (int i = 1; i <= 4; i++) {
                        SolitarySky.spark(c.player, dashFrom.lerp(dashTo, i / 5.0).add(0, .7, 0),
                                net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL);
                    }
                }
            }
            int ticks = step == 1 ? 3 : step == 2 ? 2 : 4;
            c.actionWhile(ticks, progress -> {
                if (state.hunt != this) return false;
                if (c.data.getBuff("g1_stun") > 0) { resolve(state, false); return false; }
                if (step == 2 || step == 3 && progress <= 3) facing = c.forward(1);
                if (progress < ticks) return true;
                resolve(state, true);
                return false;
            });
        }

        void preview() {
            if (step != 1 && step != 2 || c.now() < ready || c.now() > until) return;
            Vec3 from = c.player.position();
            boolean dash = step == 1;
            Vec3 end = dash && c.data.getBuff("g1_root") <= 0 ? destination(true) : from;
            var look = c.forward(1);
            double yaw = (Math.toDegrees(Math.atan2(-look.x, look.z)) + 360) % 360;
            JieState.preview(c, from, end, dash ? 3.2 : 3.8, yaw);
        }

        private void stepThrough() {
            var end = destination(false);
            c.player.teleportTo(end.x, end.y, end.z);
        }

        private Vec3 destination(boolean preview) {
            var p = c.player;
            Vec3 from = p.position(), dir = JieCombat.input(c);
            double maxDist = DASH_DISTANCE;
            for (var t : c.enemies(from.add(dir.scale(DASH_DISTANCE * .5)), DASH_DISTANCE * .5 + 2.0)) {
                if (t instanceof LaneMinionEntity || JieState.hiddenFromLock(t)) continue;
                if (preview && !c.canAcquire(t)) continue;
                if (Math.abs(t.getY() - from.y) > 1.8) continue;
                Vec3 rel = t.position().subtract(from).multiply(1, 0, 1);
                double proj = rel.dot(dir);
                if (proj <= .05 || proj > DASH_DISTANCE + t.getBbWidth() * .5) continue;
                double lat = Math.abs(rel.x * -dir.z + rel.z * dir.x);
                if (lat > (p.getBbWidth() + t.getBbWidth()) * .5 + .45) continue;
                double standoff = Math.max(.9, (p.getBbWidth() + t.getBbWidth()) * .5 + .3);
                maxDist = Math.min(maxDist, Math.max(0.0, proj - standoff));
            }
            Vec3 lastLegal = from;
            double solid = 0;
            int steps = (int) Math.round(maxDist * 20.0);
            for (int i = 1; i <= steps; i++) {
                var at = from.add(dir.scale(i / 20.0));
                if (!SolitarySky.inside(p, at) || RiftWalk.forbidden(p, at)) break;
                // Measure the wall itself, excluding the player width on either side.
                var column = new net.minecraft.world.phys.AABB(at.x - .001, at.y + .01, at.z - .001,
                        at.x + .001, at.y + p.getBbHeight() - .01, at.z + .001);
                if (p.level().getBlockCollisions(p, column).iterator().hasNext()) {
                    solid += .05;
                    if (solid > 2.051) break;
                }
                if (RiftWalk.legal(p, at)) lastLegal = at;
            }
            return lastLegal;
        }

        void resolve(JieState state, boolean strike) {
            state.casting = false;
            if (strike) {
                c.offensiveAction();
                int angle = step == 1 ? 85 : step == 2 ? 165 : 180;
                double radius = step == 2 ? 3.2 : step == 3 ? 3.8 : 3.5;
                var origin = c.player.position();
                AbilityVisuals.arc(c, origin, radius, angle);
                if (step == 1) {
                    AbilityVisuals.emit(c, 5, origin.add(0, .95, 0), origin.add(facing.scale(3.6)).add(0, .95, 0), .52, 0, 7, false);
                } else if (step == 2) {
                    Vec3 sweepFrom = dashFrom != null ? dashFrom : origin;
                    AbilityVisuals.emit(c, 8, sweepFrom.add(0, 1.0, 0), origin.add(facing.scale(2.6)).add(0, 1.0, 0), 1.35, 202.0, 7, false);
                } else {
                    JieAudio.play(c.player, "tear", .68f, .88f);
                    AbilityVisuals.emit(c, 8, origin.add(0, 1.05, 0), origin.add(facing.scale(4.2)).add(0, 1.05, 0), 1.65, 330.0, 9, false);
                }
                Vec3 searchCenter = step == 2 && dashFrom != null ? dashFrom.lerp(origin, .5) : origin;
                double searchRadius = step == 2 && dashFrom != null ? dashFrom.distanceTo(origin) * .5 + radius + 1.0 : radius + .5;
                boolean impact = false;
                for (var t : c.enemies(searchCenter, searchRadius)) {
                    var delta = t.position().subtract(origin);
                    boolean inSlash = delta.horizontalDistance() <= radius
                            && (step == 2 && delta.horizontalDistance() <= 1.6 || JieCombat.inArc(delta, facing, angle * .5));
                    boolean inDashCorridor = step == 2 && dashFrom != null && alongCorridor(dashFrom, origin, t.position(), 1.55 + t.getBbWidth() * .5);
                    if (!inSlash && !inDashCorridor) continue;
                    var id = t.getUUID();
                    boolean tip = delta.horizontalDistance() >= 2.75 && JieCombat.inArc(delta, facing, 15);
                    float part = step == 1 ? (tip ? .3f : .2f) : step == 2 ? .2f : .5f;
                    boolean marked = step == 3 && both.contains(id);
                    if (!JieCombat.hit(c, t, CUT.value(c)*part + (marked ? TEAR.value(c) : 0))) continue;
                    if (!impact) {
                        impact = true;
                        JieAudio.contact(c.player, step == 3 ? (marked ? 115 : 85) : step == 2 ? 60 : (tip ? 65 : 45));
                        JieAudio.play(c.player, "hit", step == 3 ? (marked ? .66f : .60f) : .54f,
                                step == 3 ? (marked ? .92f : 1.0f) : step == 2 ? 1.10f : (tip ? 1.14f : 1.02f));
                    }
                    AbilityVisuals.burst(c, t.position().add(0, .92, 0),
                            step == 3 ? (marked ? 1.65 : 1.2) : step == 2 ? 1.05 : (tip ? 1.15 : .85));
                    if (marked) {
                        AbilityVisuals.emit(c, 6, t.position(), t.position().add(facing), 1.25, 0, 10, false);
                        JieAudio.play(c.player, "pulse", .64f, .95f);
                    }
                    if (step == 1) first.add(id);
                    if (step == 2 && first.contains(id)) {
                        both.add(id);
                        c.data.setBuff("jie_mark_"+id,31);
                    }
                    if (marked && t instanceof ServerPlayer v && v.isAlive() && v.getHealth() > 0
                            && v.getHealth() * 200 < v.getMaxHealth() * (9+c.rank)
                            && !BorrowedLife.isOverdraft(v) && !v.isInvulnerable()) {
                        JieAudio.contact(c.player,130);
                        JieAudio.play(c.player, "execute", .84f, 1f);
                        AbilityVisuals.burst(c, v.position().add(0, 1.0, 0), 2.35);
                        AbilityVisuals.emit(c, 2, v.position().add(0, .06, 0), v.position().add(facing), 2.2, 360, 14, false);
                        c.damageRapid(v, v.getMaxHealth() * 2 + com.myriad.player.ModShieldSystem.value(v), DamageCalc.Kind.TRUE);
                    }
                }
            }
            if (state.hunt != this) return;
            if (step == 1 && first.isEmpty()) JieAudio.voice(c.player,"miss");
            if (step == 3) finish(state);
            else {
                ready = c.now()+1;
                until = c.now()+30;
                c.data.setBuff("jie_hunt_recast",30);
                c.data.setBuff("jie_hunt_second",step == 1 ? 30 : 0);
                PlayerDataProvider.syncToClient(c.player);
            }
        }

        private static boolean alongCorridor(Vec3 from, Vec3 to, Vec3 pt, double halfWidth) {
            Vec3 seg = to.subtract(from).multiply(1, 0, 1);
            double lenSqr = seg.lengthSqr();
            if (lenSqr < .04) return false;
            double len = Math.sqrt(lenSqr);
            Vec3 dir = seg.scale(1.0 / len);
            Vec3 rel = pt.subtract(from).multiply(1, 0, 1);
            double proj = rel.dot(dir);
            if (proj < -.5 || proj > len + .6) return false;
            double lat = Math.abs(rel.x * -dir.z + rel.z * dir.x);
            return lat <= halfWidth && Math.abs(pt.y - from.y) <= 1.8;
        }

        void finish(JieState state) {
            if (state.hunt != this) return;
            for (UUID id:both) c.data.setBuff("jie_mark_"+id,0);
            state.hunt = null;
            // Only an unfinished swing owns the cast lock. During the recast
            // window resolve() has released it and another skill can be winding up.
            if (until == Long.MAX_VALUE) state.casting = false;
            c.data.setBuff("jie_hunt_recast",0);
            c.data.setBuff("jie_hunt_second",0);
            if (!TrainingMode.isNoCooldown(c.player)) {
                int ticks = AbilityRuntime.effectiveCooldownTicks(c.player,c.data,c.skill.getCooldownTicks(c.rank));
                for (int i=0; i<discounts; i++) ticks = (ticks + 9) / 10;
                c.data.setCooldown(c.skill.getId(), ticks);
            }
            PlayerDataProvider.syncToClient(c.player);
        }
    }
}
