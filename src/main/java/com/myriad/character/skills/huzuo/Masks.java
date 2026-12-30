package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.Vec3;

final class Masks extends HuzuoRework.Art {
    Masks(Definition d) { super(d); }
    @Override boolean ready(TwinState s,Cast c) {
        return s.wei?!s.controlled():s.partnerAlive() && s.p.distanceToSqr(s.actor)<=625;
    }
    @Override void cast(TwinState s,Cast c) {
        WeaponPosePayload.play(s.p, Move.IAI_WATCH, 13);
        // Do not label the true body for a spectator during disguise or shadow substitution.
        OperaCues.costume(c,s.p.position(),s.wei ? OperaCues.VEIL : OperaCues.SWAP_RED,true);
        if (!s.wei) {
            s.disguise=s.now()+30+10*c.rank;
            s.cue("mask_swap",s.p.position(),.62f,1f);
        } else {
            s.company.add(s.p.position(),true,Company.Kind.SHADOW,40,Vec3.ZERO);
            var f=s.forward();
            var side=new Vec3(f.z,0,-f.x);
            if (s.p.getLastClientInput().left()) side=side.scale(-1);
            s.cue("dash",s.p.position(),.54f,1.06f);
            s.cue("veil",s.p.position(),.48f,1.08f);
            c.actionDash(side.scale(3),4,.1,(t,b)->{},()->{},false,false);
            s.hide(6+2*c.rank);
        }
    }
}
