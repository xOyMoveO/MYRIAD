package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

final class StandIn extends HuzuoRework.Art {
    StandIn(Definition d) { super(d); }
    @Override public boolean recastAvailable(Cast c) {
        var s=TwinState.of(c.player);
        return s.rank(3)>0 && !s.wei && s.free() && s.company.target(false)!=null;
    }
    @Override public void recast(Cast c) { TwinState.of(c.player).company.exchange(false); }
    @Override void cast(TwinState s,Cast c) {
        WeaponPosePayload.play(s.p, Move.IAI_SPAWN, 11);
        OperaCues.costume(c,s.p.position(),s.wei ? OperaCues.VEIL : OperaCues.PAPER,false);
        if (s.wei) {
            s.hide(35+5*c.rank);
            s.ambush=s.veilUntil;
            s.cue("veil",s.p.position(),.58f,1f);
        } else {
            var v=s.forward().scale((2.5+.5*c.rank)/20);
            s.company.add(s.p.position(),false,Company.Kind.RUNNER,80,v);
            if (s.solo()) s.company.add(s.p.position(),false,Company.Kind.WHITE,80,v.yRot(.8f));
            s.cue("paper",s.p.position(),.58f,1f);
        }
    }
}
