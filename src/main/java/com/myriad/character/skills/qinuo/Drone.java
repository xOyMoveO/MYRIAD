package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.combat.IncomingDamage;
import com.myriad.combat.SkillTargets;
import com.myriad.game.arena.*;
import com.myriad.game.lane.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.*;
import static com.myriad.character.skills.qinuo.OrbitRules.*;

final class Drone {
    enum Phase { ESCORT, FLIGHT, PLACED, RETURN, BROKEN }
    final int id;
    Phase phase = Phase.ESCORT;
    Phase publishedPhase;
    Vec3 pos = Vec3.ZERO, destination, aim;
    com.myriad.game.realm.SkyShuttle deck;
    Vec3 deckPoint;
    LivingEntity lastTarget;
    private LivingEntity pendingTarget;
    private long revealedUntil;

    void disclose(QinuoState s) {
        if (placed() && VisionSystem.tactical(s.p)) {
            revealedUntil = s.now() + VisionSystem.COMBAT_REVEAL_TICKS;
            publishedPhase = null; // publish even if the normal three-tick refresh is not due
        }
    }

    boolean visibleAt(QinuoState s, ServerPlayer viewer) {
        if (!com.myriad.character.skills.jie.JieState.together(viewer, s.p)) return false;
        return viewer == s.p || SkillTargets.sameTeam(viewer, s.p)
                || (s.now() < revealedUntil ? VisionSystem.canSeeRevealedPosition(viewer, pos)
                                           : VisionSystem.canSeePosition(viewer, pos));
    }

    long lastHit, landed, fix, over, cool, qReady, wReady, brace;
    double hp, wait, warning;
    boolean manual;
    Drone(int id) { this.id=id; hp=3+id; }
    boolean escort() { return phase==Phase.ESCORT; }
    boolean placed() { return phase==Phase.PLACED; }
    boolean broken() { return phase==Phase.BROKEN; }
    boolean exposed() { return placed() || phase==Phase.RETURN; }
    boolean linked(QinuoState s) { return placed() && pos.distanceToSqr(s.p.position())<=324; }
    boolean calibrated(QinuoState s) { return placed() && s.rank(1)>0 && s.now()-landed>=40; }
    boolean available(QinuoState s) {
        return (escort() || placed() && s.now()-landed>=6) && s.suit==null
                && (s.now()<over || s.now()>=cool) && !s.assembling;
    }
    double range(QinuoState s) {
        double base = placed() ? (id==0?18:25) : (id==0?15:20);
        if (calibrated(s)) base += matrixRange(s.rank(1));
        if (s.now()<brace) base += 3;
        return base * (s.base!=null?1+fortBonus(s.base.rank):1);
    }
    double damage() { return id==0 ? placed()?.07:.05 : placed()?.38:.28; }
    double delay(QinuoState s) {
        double rate = 1 + .5*(s.speed()/.70-1) + (calibrated(s)?matrixRate(s.rank(1)):0);
        return (id==0?7:36)*(s.now()<over?(id==0?.6:.7):1)/rate;
    }
    AABB box() { return new AABB(pos,pos).inflate(.58,.72,.58); }
    Vec3 shoulder(QinuoState s) {
        return OrbitPose.shoulder(s.p.getEyePosition(),s.p.getYRot(),id);
    }
    void set(QinuoState s,Phase next) {
        var before = s.gun();
        if (placed() && next!=Phase.PLACED) {
            if (s.mode==id+1) s.leave();
            if (s.base!=null) Fortress.collapse(s);
        }
        pendingTarget = null;
        revealedUntil = 0;
        phase = next;
        if (next!=Phase.FLIGHT && next!=Phase.PLACED) { deck=null; deckPoint=null; }
        aim = null;
        warning = 0;
        if (before != s.gun()) s.regroup = 5;
    }
    void move(QinuoState s,Vec3 at) {
        if (escort()) pos = shoulder(s);
        destination = at;
        set(s,Phase.FLIGHT);
        deck=null;
        deckPoint=null;
        var city=com.myriad.game.realm.SkyCity.active(s.level);
        if (city!=null) for (var ferry:city.ferries()) if (ferry.carries(at.add(0,-1,0))) {
            deck=ferry;
            deckPoint=at.subtract(ferry.world(Vec3.ZERO));
            break;
        }
        OrbitView.sound(s,"deploy");
    }
    void recall(QinuoState s) {
        if (placed() || phase==Phase.FLIGHT) set(s,Phase.RETURN);
    }
    void hit(QinuoState s,double amount) {
        if (!exposed()) return;
        hp = Math.max(0,hp-amount);
        if (hp<1e-6) {
            set(s,Phase.BROKEN);
            fix = s.now()+120;
            OrbitView.sound(s,"break");
        }
    }
    void repair() { phase=Phase.ESCORT; hp=3+id; fix=0; }
    boolean canAim(QinuoState s,LivingEntity t) {
        if (!t.isAlive() || t.isSpectator() || !SkillTargets.hostile(s.p,t)
                || (VisionSystem.tactical(s.p) ? !VisionSystem.canLock(s.p,t)
                                              : t.isInvisibleTo(s.p) || !VisionSystem.canSee(s.p,t))
                || t instanceof ServerPlayer hero && hero.isCreative()) return false;
        if (LaneSystem.isBuilding(t)) {
            if (!OrbitShot.canFollow(s,t)) return false;
        } else if (!(t instanceof ServerPlayer || JiarenManager.isJiaren(t.getUUID())) && !(t instanceof LaneMinionEntity)
                && !(MonsterManager.isMonster(t) && t instanceof Mob m && m.getTarget()!=null)) return false;
        Vec3 end = t.getBoundingBox().getCenter();
        return pos.distanceTo(end)<=range(s) && OrbitShot.clear(s,pos,end);
    }
    int priority(QinuoState s,LivingEntity t) {
        if (s.marked() && t==s.mark) return 0;
        if (t==s.tracked && s.trackUntil>s.now()) return 1;
        if (t==s.aggressor && s.lastHit+120>s.now()) return 2;
        return (t instanceof ServerPlayer || JiarenManager.isJiaren(t.getUUID()))?3:4;
    }
    void manual(QinuoState s) {
        if (!available(s) || wait>0 || warning>0) return;
        fire(s,pos.add(s.aim().scale(range(s))),true);
    }
    void fire(QinuoState s, Vec3 at, boolean piloted) {
        aim = at;
        manual = piloted;
        wait = delay(s)+Math.min(0,wait);
        if (id==1) {
            if (piloted) pendingTarget = null;
            warning = 7;
            AbilityVisuals.beam(s.context(2),pos,at,.045);
            OrbitView.sound(s,pos,"charge",.36f,1.28f);
        } else shoot(s,at,damage(),true,true);
    }
    void shoot(QinuoState s,Vec3 at,double scale,boolean energy,boolean regularFire) {
        disclose(s);
        var c = s.context(2);
        OrbitView.sound(s,pos,id==0?"shot":"rail",id==0?.16f:.44f,id==0?1.32f:1.12f);
        OrbitShot.fire(s,c,pos,at.subtract(pos),range(s),scale,1,0,this,t -> {
            if (c.hero(t)) {
                if (energy) {
                    s.gain(id==0?1:4);
                    Matrix.hit(s,this,t,true);
                }
                if (regularFire && escort()) Resonance.hit(s,t,false);
            }
        },regularFire ? IncomingDamage.Impact.KEEP_PLAYER_MOTION : IncomingDamage.Impact.DEFAULT);
    }
    void volley(QinuoState s,LivingEntity t,boolean reward) {
        if (available(s) && canAim(s,t)) {
            warning=0;
            wait=delay(s);
            shoot(s,t.getBoundingBox().getCenter(),damage(),reward,false);
        }
    }
    void tick(QinuoState s,double rate) {
        long now = s.now();
        if (broken()) {
            if (now>=fix && s.suit==null) { repair(); OrbitView.sound(s,"repair",.38f,1.12f); }
            else return;
        }
        if (escort()) pos=shoulder(s);
        if (placed() && s.p.distanceToSqr(pos)>784) recall(s);
        if (placed() && s.now()%4==0) {
            for (var enemy:s.level.getEntitiesOfClass(ServerPlayer.class,box().inflate(5))) {
                if (enemy.distanceToSqr(pos)<=25 && SkillTargets.enemy(s.p,enemy) && (VisionSystem.tactical(s.p)
                        ? VisionSystem.canLock(s.p, enemy) : !enemy.isInvisible())
                        && OrbitShot.clear(s,pos,enemy.getEyePosition())) { s.alarm=id==0?-1:1; break; }
            }
        }
        if (phase==Phase.FLIGHT || phase==Phase.RETURN) {
            Vec3 goal = phase==Phase.RETURN ? shoulder(s) : destination;
            Vec3 delta = goal.subtract(pos);
            if (delta.length()>rate) { pos=pos.add(delta.normalize().scale(rate)); return; }
            pos=goal;
            if (phase==Phase.RETURN) set(s,Phase.ESCORT);
            else {
                set(s,Phase.PLACED);
                landed=now;
                if (id==1) s.lesson(1);
            }
        }
        if (!available(s)) { warning=0; pendingTarget=null; return; }
        wait=wait>0?wait-rate:0;
        if (warning>0) {
            warning-=rate;
            if (warning<=0) {
                if (manual ? s.mode==2 : !VisionSystem.tactical(s.p)
                        || pendingTarget != null && canAim(s,pendingTarget))
                    shoot(s,aim,damage(),true,true);
                pendingTarget=null;
            }
            return;
        }
        if (s.mode==id+1 || wait>0) return;
        if (aim==null && now%3!=id && wait==0) return;
        var targets=s.level.getEntitiesOfClass(LivingEntity.class,box().inflate(range(s)),t->canAim(s,t));
        if (targets.isEmpty()) { aim=null; return; }
        targets.stream().min(Comparator.<LivingEntity>comparingInt(t->priority(s,t))
                .thenComparingDouble(t->t.distanceToSqr(pos))).ifPresent(t->{
                    if (id==1) pendingTarget=t;
                    fire(s,t.getBoundingBox().getCenter(),false);
                });
    }
}
