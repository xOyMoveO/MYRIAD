package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.combat.DamageCalc;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

final class MoonHunt extends JieRework.Art {
    static final AbilityDamageFormula CUT = AbilityDamageFormula.bonusPhysical(60, 20, .5f);
    static final AbilityDamageFormula TEAR = AbilityDamageFormula.bonusPhysical(30, 12, .25f);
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
        Vec3 facing;

        Sequence(Cast c) { this.c = c; facing = c.forward(1); }

        void begin(JieState state, boolean fromRift) {
            state.hunt = this;
            state.casting = true;
            step++;
            until = Long.MAX_VALUE;
            c.data.setBuff("jie_hunt_recast", 0);
            if (fromRift) {
                resolve(state, true);
                return;
            }
            if (step == 2 && c.data.getBuff("g1_root") <= 0) {
                stepThrough();
                state.untargetableUntil = c.now() + 3;
            }
            int ticks = step == 1 ? 5 : step == 2 ? 3 : 7;
            c.actionWhile(ticks, progress -> {
                if (state.hunt != this) return false;
                if (c.data.getBuff("g1_stun") > 0) { resolve(state, false); return false; }
                if (step == 2 || step == 3 && progress <= 4) facing = c.forward(1);
                if (progress < ticks) return true;
                resolve(state, true);
                return false;
            });
        }

        private void stepThrough() {
            var p = c.player;
            Vec3 from = p.position(), dir = JieCombat.input(c), before = from, end = from.add(dir.scale(3));
            double solid = 0;
            boolean crossed = false;
            for (int i=1; i<=60; i++) {
                var at = from.add(dir.scale(i / 20.0));
                if (!SolitarySky.inside(p, at) || RiftWalk.forbidden(p, at)) { end = before; break; }
                if (!RiftWalk.legal(p, at)) crossed = true;
                if (!crossed) before = at;
                // Measure the wall itself, excluding the player width on either side.
                var column = new net.minecraft.world.phys.AABB(at.x-.001,at.y+.01,at.z-.001,
                        at.x+.001,at.y+p.getBbHeight()-.01,at.z+.001);
                if (p.level().getBlockCollisions(p,column).iterator().hasNext()) solid += .05;
            }
            if (solid > 2.051 || !RiftWalk.legal(p, end)) end = before;
            p.teleportTo(end.x, end.y, end.z);
        }

        void resolve(JieState state, boolean strike) {
            state.casting = false;
            if (strike) {
                int angle = step == 1 ? 70 : step == 2 ? 110 : 180;
                double radius = step == 2 ? 3 : 3.5;
                var origin = c.player.position();
                AbilityVisuals.arc(c, origin, radius, angle);
                for (var t : c.enemies(origin, radius + .5)) {
                    var delta = t.position().subtract(origin);
                    if (delta.horizontalDistance() > radius || !JieCombat.inArc(delta, facing, angle * .5)) continue;
                    var id = t.getUUID();
                    boolean tip = delta.horizontalDistance() >= 2.75 && JieCombat.inArc(delta, facing, 15);
                    float part = step == 1 ? (tip ? .3f : .2f) : step == 2 ? .2f : .5f;
                    boolean marked = step == 3 && both.contains(id);
                    if (!JieCombat.hit(c, t, CUT.value(c)*part + (marked ? TEAR.value(c) : 0))) continue;
                    if (step == 1) first.add(id);
                    if (step == 2 && first.contains(id)) {
                        both.add(id);
                        c.data.setBuff("jie_mark_"+id,31);
                    }
                    if (marked && t instanceof ServerPlayer v && v.isAlive() && v.getHealth() > 0
                            && v.getHealth() * 200 < v.getMaxHealth() * (9+c.rank)
                            && !BorrowedLife.isOverdraft(v) && !v.isInvulnerable()) {
                        c.damageRapid(v, v.getMaxHealth() * 2 + com.myriad.player.ModShieldSystem.value(v), DamageCalc.Kind.TRUE);
                    }
                }
            }
            if (state.hunt != this) return;
            if (step == 3) finish(state);
            else {
                ready = c.now()+3;
                until = c.now()+30;
                c.data.setBuff("jie_hunt_recast",30);
                c.data.setBuff("jie_hunt_second",step == 1 ? 30 : 0);
                PlayerDataProvider.syncToClient(c.player);
            }
        }

        void finish(JieState state) {
            if (state.hunt != this) return;
            for (UUID id:both) c.data.setBuff("jie_mark_"+id,0);
            state.hunt = null;
            state.casting = false;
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
