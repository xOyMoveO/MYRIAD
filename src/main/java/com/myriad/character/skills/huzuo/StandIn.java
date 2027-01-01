package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

final class StandIn extends HuzuoRework.Art {
    StandIn(Definition d) { super(d); }
    @Override public boolean recastAvailable(Cast c) {
        var s=TwinState.of(c.player);
        return s.rank(3)>0 && !s.wei && !s.controlled() && s.free() && s.company.target(false)!=null;
    }
    @Override public void recast(Cast c) {
        var s=TwinState.of(c.player);
        if (s.wei || !s.company.exchange(false)) return;
        // Only the real body lands a hit. A destroyed or obstructed paper cannot detonate.
        c.offensiveAction();
        var at=s.p.position();
        var foot=at.add(0,.055,0);
        AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,foot,foot.add(s.forward()),
                TwinRules.PAPER_RADIUS,OperaCues.LAND,10,false);
        float hit=(float)TwinRules.paperHit(c.rank,s.ad(false));
        for (var target:c.enemies(at,TwinRules.PAPER_RADIUS)) {
            if (c.damageRapid(target,hit,DamageCalc.Kind.PHYSICAL))
                c.slow(target,(float)TwinRules.PAPER_SLOW,TwinRules.PAPER_SLOW_TICKS);
        }
    }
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
