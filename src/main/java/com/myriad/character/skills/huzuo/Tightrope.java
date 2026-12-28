package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.*;

final class Tightrope extends HuzuoRework.Art {
    Tightrope(Definition d) { super(d); }
    private static Vec3 endpoint(TwinState s) {
        Vec3 from=s.p.getEyePosition(),to=from.add(s.p.getLookAngle().scale(9));
        if (s.partnerAlive() && s.actor.distanceTo(s.p)<=9 && s.p.hasLineOfSight(s.actor)
                && s.actor.getBoundingBox().inflate(.5).clip(from,to).isPresent()) return s.actor.position();
        var hit=s.p.pick(9,1,false);
        return hit instanceof BlockHitResult block && hit.getType()==HitResult.Type.BLOCK && block.getDirection().getAxis().isHorizontal()
                ?new Vec3(hit.getLocation().x,s.p.getY(),hit.getLocation().z):null;
    }
    @Override boolean ready(TwinState s,Cast c) { return !s.controlled() && (s.wei || endpoint(s)!=null); }
    @Override void cast(TwinState s,Cast c) {
        var from=s.p.position();
        if (!s.wei) {
            var end=endpoint(s);
            if (end==null) return;
            boolean partner=s.partnerAlive() && end.equals(s.actor.position());
            var delta=end.subtract(from);
            s.cue("rope_pull",from,partner?.64f:.58f,partner?1.04f:.98f);
            WeaponPosePayload.play(s.p, Move.PURSUE, 12);
            AbilityVisuals.beam(c,from.add(0,1,0),end.add(0,1,0),.1);
            c.actionDash(delta.normalize().scale(Math.max(0,delta.length()-1)),8,.1,(t,b)->{},(a,b)->{},result->{
                if (result==AbilityRuntime.DashOutcome.INTERRUPTED) return;
                s.bridgeHaste=s.now()+20;
                if (partner && s.partnerAlive()) {
                    s.lineA=from.add(0,.12,0);
                    s.lineB=s.p.position().add(0,.12,0);
                    s.lineUntil=s.now()+60;
                }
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
