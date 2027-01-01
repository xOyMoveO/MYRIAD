package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;

/** Paper actors never enter the hero roster. Movement and swings are purely for deception. */
final class Company {
    enum Kind { TRICK, ENTRY, RUNNER, SHADOW, WHITE, CURTAIN }
    record Paper(ActorEntity actor,Kind kind,boolean wei,Vec3 velocity,long end) {}
    final List<Paper> papers=new ArrayList<>();
    final TwinState s;
    long until, stageUntil;
    int swaps,range;
    Company(TwinState s) { this.s=s; }
    void add(Vec3 at,boolean wei,Kind kind,int ticks,Vec3 velocity) {
        if (kind==Kind.TRICK || kind==Kind.ENTRY) {
            for (var p:papers) if ((p.kind==Kind.TRICK || p.kind==Kind.ENTRY) && p.actor.distanceToSqr(at)<.09) return;
        }
        if (kind==Kind.RUNNER) papers.removeIf(p->{
            if (p.kind!=kind) return false;
            p.actor.discard();
            return true;
        });
        var a=s.spawn(at,true);
        a.look(wei,false,velocity.lengthSqr()>0,false);
        papers.add(new Paper(a,kind,wei,velocity,s.now()+ticks));
    }
    void breakPaper(ActorEntity a, Entity source) {
        for (var p:papers) if (p.actor==a && p.kind==Kind.TRICK && source instanceof ServerPlayer hero)
            Trick.shattered(s,hero);
        s.cue("paper",a.position(),.48f,1.12f);
        OperaCues.costume(s.context(1),a.position(),OperaCues.SHATTER,true);
        a.discard();
        papers.removeIf(p->p.actor==a);
    }
    void cancelSwaps() {
        if (stageUntil>s.now()) AbilityVisuals.cancelSkill(s.context(7));
        stageUntil=0;
        swaps=0;
        until=0;
    }
    void clear() {
        papers.forEach(p->p.actor.discard());
        papers.clear();
    }
    Paper target(boolean ult) {
        if (ult && (swaps<=0 || until<=s.now() || s.solo())) return null;
        Vec3 from=s.p.getEyePosition(),to=from.add(s.p.getLookAngle().scale(range));
        return papers.stream().filter(p->p.kind==(ult?Kind.CURTAIN:Kind.RUNNER) && p.end>s.now() && p.actor.isAlive()
                && s.p.distanceTo(p.actor)<=(ult?range:10) && s.p.hasLineOfSight(p.actor) && s.legal(p.actor.position())
                && (!ult || p.actor.getBoundingBox().inflate(.45).clip(from,to).isPresent()))
                .min(Comparator.comparingDouble(p->p.actor.distanceToSqr(s.p))).orElse(null);
    }
    boolean exchange(boolean ult) {
        var p=target(ult);
        if (p==null || s.controlled() || !s.free()) return false;
        var at=s.p.position();
        s.reveal();
        s.move(p.actor.position(),s.p.getYRot(),s.p.getXRot());
        p.actor.setPos(at);
        WeaponPosePayload.play(s.p, ult ? Move.STEP : Move.DROP_FIELD, 10);
        if (ult) swaps--;
        else { papers.remove(p); p.actor.discard(); }
        s.cue("swap_paper",at,ult?.66f:.60f,ult?1.04f:1f);
        OperaCues.costume(s.context(ult ? 7 : 3),at,OperaCues.PAPER,false);
        s.learn(5);
        return true;
    }
    void tick() {
        for (var it=papers.iterator();it.hasNext();) {
            var p=it.next();
            var a=p.actor;
            long left=p.end-s.now();
            if (left<=0 || a.isRemoved()) { a.discard(); it.remove(); continue; }
            var v=p.velocity.scale(ActionTime.multiplier(a.getUUID(),s.now()));
            if (p.kind==Kind.CURTAIN && (left/22)%2==0) v=v.scale(-1);
            if (v.lengthSqr()>0 && s.legal(a.position().add(v))) {
                a.move(MoverType.SELF,v);
                a.setYRot((float)Math.toDegrees(Math.atan2(-v.x,v.z)));
            }
            a.look(p.wei,false,v.lengthSqr()>0,left%24<6);
        }
    }
}
