package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.Vec3;
import java.util.HashSet;
import java.util.UUID;

final class Curtain extends HuzuoRework.Art {
    Curtain(Definition d) { super(d); }
    @Override boolean ready(TwinState s,Cast c) {
        return s.partnerAlive() && s.p.distanceToSqr(s.actor)<=400 && !s.controlled();
    }
    @Override public boolean recastAvailable(Cast c) {
        var s=TwinState.of(c.player);
        return s.rank(7)>0 && s.free() && s.company.target(true)!=null;
    }
    @Override public void recast(Cast c) { TwinState.of(c.player).company.exchange(true); }
    @Override void cast(TwinState s,Cast c) {
        var from=s.p.position();
        s.busy=Long.MAX_VALUE;
        OperaCues.costume(c,from,OperaCues.PAPER,false);
        s.cue("paper",from,.54f,.95f);
        WeaponPosePayload.play(s.p, Move.RECAST_LIFT, 7);
        c.actionLater(7,()->{
            s.busy=0;
            if (!s.partnerAlive() || s.controlled() || s.solo.pending()) return;
            s.cue("curtain",from,.80f,1f);
            WeaponPosePayload.play(s.p, Move.DOME, 13);
            int count=TwinRules.actors(c.rank);
            stage(s,c,from);
            var troupe=s.company;
            int ticks=80+20*c.rank;
            troupe.until=s.now()+ticks;
            troupe.range=TwinRules.radius(c.rank);
            troupe.swaps=TwinRules.swaps(c.rank);
            for (int i=0;i<count;i++) {
                Vec3 dir=s.forward().yRot((float)(Math.PI*2*i/count));
                var at=from.add(dir.scale(1.5));
                if (!s.legal(at) || !s.clear(from.add(0,1,0),at.add(0,1,0))) at=from;
                troupe.add(at,i%2==1,Company.Kind.CURTAIN,ticks,dir.scale(i%3==1?-.18:.21));
            }
            if (s.wei) s.hide(20);
            else {
                s.hide(20);
                s.actor.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.INVISIBILITY,20,0,false,false));
            }
        });
    }

    /** A fixed stage, independent of paper movement. Only those caught on both beats are rooted. */
    private static void stage(TwinState s,Cast c,Vec3 from) {
        c.offensiveAction();
        var floor=from.add(0,.055,0);
        s.company.stageUntil=s.now()+TwinRules.STAGE_TICKS;
        AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,floor,floor.add(s.forward()),TwinRules.STAGE_RADIUS,
                OperaCues.STAGE,TwinRules.STAGE_TICKS,false);
        var caught=new HashSet<UUID>();
        for (var target:c.enemies(from,TwinRules.STAGE_RADIUS)) {
            if (!s.clear(from.add(0,1,0),target.getEyePosition())) continue;
            caught.add(target.getUUID());
            c.slow(target,(float)TwinRules.STAGE_SLOW,TwinRules.STAGE_TICKS);
        }
        c.later(TwinRules.STAGE_TICKS,false,()->{
            if (!s.partnerAlive() || s.solo.pending() || s.solo() || s.company.until<=s.now()) return;
            AbilityVisuals.emit(c,AbilityVfxGeometry.BURST,floor,floor.add(s.forward()),
                    TwinRules.STAGE_RADIUS,OperaCues.CLOSE,7,false);
            for (var target:c.enemies(from,TwinRules.STAGE_RADIUS)) {
                if (caught.contains(target.getUUID()) && s.clear(from.add(0,1,0),target.getEyePosition())) {
                    c.root(target,TwinRules.stageRoot(c.rank),false);
                    OperaCues.accent(s,target,OperaCues.BIND,11);
                }
            }
        });
    }
}
