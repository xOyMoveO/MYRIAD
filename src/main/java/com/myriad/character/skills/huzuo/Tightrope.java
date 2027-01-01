package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.*;

final class Tightrope extends HuzuoRework.Art {
    Tightrope(Definition d) { super(d); }
    private static Vec3 endpoint(TwinState s,Cast c) {
        Vec3 from=s.p.getEyePosition(),to=from.add(s.p.getLookAngle().scale(9));
        if (s.partnerAlive() && s.actor.distanceTo(s.p)<=9 && s.p.hasLineOfSight(s.actor)
                && s.actor.getBoundingBox().inflate(.5).clip(from,to).isPresent()) return s.actor.position();
        var enemy=c.target(9,false);
        if (enemy!=null && s.p.distanceToSqr(enemy)<=81) return enemy.position();
        var hit=s.p.pick(9,1,false);
        return hit instanceof BlockHitResult block && hit.getType()==HitResult.Type.BLOCK && block.getDirection().getAxis().isHorizontal()
                ?new Vec3(hit.getLocation().x,s.p.getY(),hit.getLocation().z):null;
    }
    private static void arm(TwinState s,Vec3 from) {
        s.lineA=from.add(0,.12,0);
        s.lineB=s.p.position().add(0,.12,0);
        s.lineCaught.clear();
        s.lineUntil=s.now()+TwinRules.LINE_TICKS;
        if (s.clear(s.lineA,s.lineB)) showLine(s,s.context(4));
    }

    private static void showLine(TwinState s,Cast c) {
        AbilityVisuals.emit(c,AbilityVfxGeometry.BEAM,s.lineA,s.lineB,.065,OperaCues.TRIP_LINE,3,false);
    }

    /** Use the path actually traversed. A swap cannot refresh the same trap. */
    static void trip(TwinState s) {
        var c=s.context(4);
        if (!s.clear(s.lineA,s.lineB)) { s.lineUntil=0; return; }
        long left=s.lineUntil-s.now();
        if (left<TwinRules.LINE_TICKS && left%3==0) showLine(s,c);
        var center=s.lineA.lerp(s.lineB,.5);
        for (var target:c.enemies(center,s.lineA.distanceTo(s.lineB)*.5+2)) {
            if (s.lineCaught.contains(target.getUUID())) continue;
            var box=target.getBoundingBox().inflate(TwinRules.LINE_WIDTH,.1,TwinRules.LINE_WIDTH);
            if (!box.contains(s.lineA) && box.clip(s.lineA,s.lineB).isEmpty()) continue;
            s.lineCaught.add(target.getUUID());
            c.root(target,TwinRules.snare(c.rank),false);
            OperaCues.accent(s,target,OperaCues.TRIP,9);
        }
    }

    @Override boolean ready(TwinState s,Cast c) {
        if (s.controlled()) return false;
        if (s.wei) return true;
        var end=endpoint(s,c);
        return end!=null && end.distanceToSqr(s.p.position())>1.21;
    }
    @Override void cast(TwinState s,Cast c) {
        var from=s.p.position();
        if (!s.wei) {
            var end=endpoint(s,c);
            if (end==null) return;
            boolean partner=s.partnerAlive() && end.equals(s.actor.position());
            var delta=end.subtract(from);
            s.cue("rope_pull",from,partner?.64f:.58f,partner?1.04f:.98f);
            WeaponPosePayload.play(s.p, Move.PURSUE, 12);
            AbilityVisuals.beam(c,from.add(0,1,0),end.add(0,1,0),.1);
            c.actionDash(delta.normalize().scale(Math.max(0,delta.length()-1)),8,.1,(t,b)->{},(a,b)->{},result->{
                if (result==AbilityRuntime.DashOutcome.INTERRUPTED) return;
                s.bridgeHaste=s.now()+20;
                if (!s.solo() && !s.solo.pending() && s.partnerAlive() && from.distanceToSqr(s.p.position())>.01) arm(s,from);
            },false,false);
        } else {
            Vec3 destination=null;
            if (s.lineUntil>s.now()) {
                if (from.distanceTo(s.lineA)<=2) destination=s.lineB;
                else if (from.distanceTo(s.lineB)<=2) destination=s.lineA;
            }
            var delta=s.forward().scale(5);
            if (destination!=null) {
                var v=destination.subtract(from);
                delta=v.normalize().scale(Math.min(9,v.length()));
                s.lineUntil=0;
                s.rollUntil=s.now()+40;
            }
            s.cue("dash",from,destination!=null?.66f:.58f,destination!=null?1.08f:1f);
            WeaponPosePayload.play(s.p, Move.PURSUE, 12);
            c.actionDash(delta,6,.1,(t,b)->{},()->{},false,false);
        }
    }
}
