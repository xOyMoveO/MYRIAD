package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.arena.MatchAssists;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.Vec3;

final class Masks extends HuzuoRework.Art {
    Masks(Definition d) { super(d); }
    @Override boolean ready(TwinState s,Cast c) {
        return !s.wei || !s.controlled();
    }
    @Override void cast(TwinState s,Cast c) {
        WeaponPosePayload.play(s.p, Move.IAI_WATCH, 13);
        // Do not label the true body for a spectator during disguise or shadow substitution.
        OperaCues.costume(c,s.p.position(),s.wei ? OperaCues.VEIL : OperaCues.SWAP_RED,true);
        if (!s.wei) {
            c.offensiveAction();
            if (s.partnerAlive() && s.p.distanceToSqr(s.actor)<=625) s.disguise=s.now()+30+10*c.rank;
            var foot=s.p.position().add(0,.055,0);
            AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,foot,foot.add(s.forward()),
                    TwinRules.MASK_RADIUS,OperaCues.HUSH,8,false);
            int duration=TwinRules.silence(c.rank);
            float hit=(float)TwinRules.maskHit(c.rank,s.ad(false));
            for (var target:c.enemies(s.p.position(),TwinRules.MASK_RADIUS)) {
                if (!c.damageRapid(target,hit,DamageCalc.Kind.PHYSICAL) || !target.isAlive()
                        || !(c.hero(target) || TwinState.isPartner(target))
                        || SilenceSystem.remaining(target)>=duration) continue;
                SilenceSystem.apply(target,duration);
                if (SilenceSystem.remaining(target)>0) OperaCues.accent(s,target,OperaCues.SILENCE,10);
                MatchAssists.controlled(s.p,target);
                if (target instanceof ServerPlayer hero)
                    DeathRecaps.control(s.p,hero,getId(),6,s.now(),duration);
            }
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
