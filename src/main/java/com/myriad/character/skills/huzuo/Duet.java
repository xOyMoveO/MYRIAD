package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** One mark per player and victim. A lockout protects the next mark from early consumption. */
final class Duet extends AbilitySkill {
    Duet(Definition def) { super(def); }
    @Override public void release(Cast c) {}
    static final class Mark {
        boolean wei;
        long until, next, last=-1000, applause, lock;
        boolean relay(boolean fromWei,boolean apply,long now) {
            if (until>now && wei!=fromWei) {
                if (now<next) return false;
                until=0;
                next=now+50;
                return true;
            }
            if (apply) { wei=fromWei; until=now+TwinRules.MARK_TICKS; }
            return false;
        }
    }
    final static class Chain {
        final Map<LivingEntity,Mark> marks=new HashMap<>();
        int count;
        boolean enhanced;
        void tick(long now) {
            marks.entrySet().removeIf(e -> !e.getKey().isAlive() ||
                    Math.max(e.getValue().until,Math.max(e.getValue().lock,e.getValue().last+160))<now);
        }
        boolean applause(TwinState s,LivingEntity t) {
            if (s.solo() || !s.partnerAlive() || !s.p.hasLineOfSight(t) || !s.actor.hasLineOfSight(t)
                    || s.p.distanceToSqr(t)>100 || s.actor.distanceToSqr(t)>100) return false;
            return TwinState.hp(t)<.35*TwinState.max(t);
        }
        boolean contact(TwinState s,LivingEntity t,boolean wei,boolean strong,boolean q,boolean behind) {
            if (!t.isAlive() || s.solo() || !(s.context(2).hero(t) || TwinState.isPartner(t))) return false;
            long now=s.now();
            var mark=marks.computeIfAbsent(t,k->new Mark());
            if (strong && !q && mark.applause>now && applause(s,t) && Opening.flank(s,t)) {
                mark.applause=0;
                mark.lock=now+400;
                s.bonus(t,40+4*s.data.getLevel()+.5*s.bonusAd(wei)+.08*(TwinState.max(t)-TwinState.hp(t)));
                s.cue("applause",t.position(),.82f,1f);
                OperaCues.contact(s,t,OperaCues.FINALE);
                s.learn(4);
                return false;
            }
            if (s.wei!=wei && !wei && strong) s.learn(3);
            if (!mark.relay(wei,strong||q,now)) {
                if ((strong || q) && mark.wei==wei && mark.until>now)
                    OperaCues.contact(s,t,wei ? OperaCues.MARK_JADE : OperaCues.MARK_RED);
                return false;
            }
            int rank=s.rank(0);
            boolean repeat=now-mark.last<=160;
            mark.last=now;
            double amount=TwinRules.relay(s.data.getLevel(),s.bonusAd(wei));
            if (repeat && rank>0) amount*=1+TwinRules.duet(rank);
            if (rank>0 && ++count==2) { enhanced=true; count=0; }
            if (s.close && s.ready>now+10) s.ready=Math.max(now+10,s.ready-20-2*rank);
            if (wei) s.resetWeiQ();
            if (wei && behind) s.refundE();
            if (!wei && !q && s.body(false).distanceToSqr(t)>=16) Invitation.pull(s,t,1.5);
            s.bonus(t,amount);
            if (repeat && now>=mark.lock && applause(s,t)) mark.applause=now+40;
            s.cue("gong",t.position(),repeat?.72f:.64f,repeat?1.04f:1f);
            OperaCues.contact(s,t,OperaCues.DUET);
            s.learn(2);
            if (s.wei!=wei) s.learn(3);
            return true;
        }
    }
}
