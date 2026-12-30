package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.combat.*;
import com.myriad.game.lane.*;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;
import static com.myriad.combat.DamageCalc.Kind.PHYSICAL;

/** One independently tracked projectile. A piercing shot spends the proc budget only once. */
final class OrbitShot {
    private final UUID id=UUID.randomUUID();
    private final Set<UUID> contacts=new HashSet<>();
    private final QinuoState s;
    private final Cast c;
    private final Drone drone;
    private final Vec3 direction;
    private final Consumer<LivingEntity> receipt;
    private final double scale, weight;
    private final int limit;
    private Vec3 pos;
    private double left;
    private boolean dead, earned, marker;
    private final int visual;
    private final IncomingDamage.Impact motion;

    private OrbitShot(QinuoState s,Cast c,Vec3 pos,Vec3 aim,double range,double scale,int limit,
                      double weight,Drone drone,Consumer<LivingEntity> receipt,IncomingDamage.Impact motion) {
        this.motion=motion;
        this.s=s; this.c=c; this.pos=pos; direction=aim.normalize(); left=range;
        this.scale=scale; this.limit=limit; this.weight=weight; this.drone=drone; this.receipt=receipt;
        visual=c.newVisualInstance();
        AbilityRuntime.registerProjectile(id,s.p,s.level,pos,()->dead=true);
        s.shots.add(this);
    }
    static void fire(QinuoState s,Cast c,Vec3 pos,Vec3 aim,double range,double scale,int limit,
                     double weight,Drone drone,Consumer<LivingEntity> receipt) {
        fire(s,c,pos,aim,range,scale,limit,weight,drone,receipt,IncomingDamage.Impact.DEFAULT);
    }
    static void fire(QinuoState s,Cast c,Vec3 pos,Vec3 aim,double range,double scale,int limit,
                     double weight,Drone drone,Consumer<LivingEntity> receipt,IncomingDamage.Impact motion) {
        if (aim.lengthSqr()>.0001) new OrbitShot(s,c,pos,aim,range,scale,limit,weight,drone,receipt,motion);
    }
    static void marker(QinuoState s,Cast c,Vec3 dir,Consumer<LivingEntity> hit) {
        c.offensiveAction();
        new OrbitShot(s,c,s.p.getEyePosition(),dir,22,.60,1,0,null,hit,IncomingDamage.Impact.DEFAULT).marker=true;
    }
    static boolean clear(QinuoState s,Vec3 from,Vec3 to) {
        return AbilityGeometry.clip(s.p,from,to).distanceToSqr(to)<1e-6;
    }
    static boolean canFollow(QinuoState s,LivingEntity t) {
        return t==s.building && towerSupport(s.followUntil-s.now(),s.p.distanceToSqr(t),LaneSystem.hasEscort(s.p,t))
                && clear(s,s.p.getEyePosition(),t.getBoundingBox().getCenter());
    }
    static boolean towerSupport(long orderLeft,double distanceSquared,boolean escort) {
        return orderLeft>0 && distanceSquared<=18*18 && escort;
    }
    static LivingEntity area(QinuoState s,Cast c,Vec3 at,double r,double scale) {
        AbilityVisuals.burst(c,at,r);
        RefractionPrisms.onSkillArea(c,at,r);
        RivetBarricades.onSkillArea(c,at,at,r);
        LivingEntity first=null;
        for (var t:s.level.getEntitiesOfClass(LivingEntity.class,new AABB(at,at).inflate(r),c::enemy)) {
            Vec3 point=t.getBoundingBox().getCenter();
            if (at.distanceTo(point)<=r && clear(s,at,point) && c.damageRapid(t,(float)(scale*s.ad()),PHYSICAL)
                    && c.hero(t) && first==null) first=t;
        }
        return first;
    }
    void close() { ActionTime.clearTarget(id); }
    boolean step() {
        if (dead) return false;
        double travel=Math.min(left,(limit>1?5:2.6)*AbilityRuntime.projectileRate(s.p,id,pos,s.now()));
        Vec3 from=pos;
        var part=ProjectileBasicAttack.clip(s.p,from,from.add(direction.scale(travel)));
        Vec3 to=part.end();
        var hits=new ArrayList<ProjectileBasicAttack.Hit>();
        for (var t:part.candidates(.10,t->!contacts.contains(t.getUUID()))) {
            part.contact(t.getBoundingBox(),.10,left).ifPresent(at->hits.add(new ProjectileBasicAttack.Hit(t,at)));
        }
        hits.sort(Comparator.comparingDouble(h->h.point().distanceToSqr(from)));
        for (int i=0;i<=hits.size();i++) {
            var contact=i==hits.size()?null:hits.get(i);
            Vec3 end=contact==null?to:contact.point();
            Vec3 device=OrbitDevices.segment(s.p,pos,end,.10,weight>0?weight:1,
                    weight>0?id:c,drone==null);
            if (device==null && weight>0) {
                device=RefractionPrisms.onBasicSegment(s.p,pos,end,.10,id,weight);
                if (device==null) device=RivetBarricades.onBasicSegment(s.p,pos,end,.10,id,weight);
            }
            if (device!=null) { to=device; dead=true; break; }
            if (contact==null) break;
            var target=contact.target();
            contacts.add(target.getUUID());
            IncomingDamage.flight(s.p, target, pos, end, motion, () -> {
                impact(target, end);
                return null;
            });
            if (contacts.size()>=limit || LaneSystem.isBuilding(target)) { to=end; dead=true; break; }
            pos=end;
        }
        AbilityRuntime.attackTrace(s.p,from,to,.10);
        if (VisionSystem.tactical(s.p) && (drone != null || c.skill.index() == 5 || c.skill.index() == 7))
            AbilityVisuals.flightVisibleAtEndpoints(c,from,to,.085,3,visual);
        else AbilityVisuals.fieldLayer(c,AbilityVfxGeometry.FLIGHT,from,to,.085,0,3,visual);
        if (!dead && part.windBlocked()) {
            // The drone is intercepted, but like device contacts above it earns no independent hit.
            Object source = drone != null ? null : weight > 0 ? id : c;
            if (OrbitDevices.barrier(s.p, from, to, weight > 0 ? weight : 1, source) == null) part.showWindIntercept();
        }
        pos=to;
        left-=travel;
        return !dead && !part.blocked() && left>1e-6;
    }
    private static float vitality(LivingEntity t) {
        var id=t.getUUID();
        if (com.myriad.game.arena.JiarenManager.isJiaren(id))
            return com.myriad.game.arena.JiarenManager.hp(id);
        if (LaneSystem.isManaged(t)) return LaneSystem.health(t);
        if (com.myriad.game.arena.MonsterManager.isMonster(t)) return com.myriad.game.arena.MonsterManager.modHealth(t);
        return t.getHealth()+com.myriad.player.ModShieldSystem.value(t);
    }
    private void impact(LivingEntity t,Vec3 at) {
        if (drone!=null && com.myriad.game.arena.MonsterManager.isMonster(t)
                && (!(t instanceof net.minecraft.world.entity.Mob m) || m.getTarget()==null)) return;
        boolean structure=LaneSystem.isBuilding(t);
        double damage=s.ad()*scale;
        if (marker) damage+=20+15*(c.rank-1);
        if (limit==2 && contacts.size()>1) damage*=.5;
        if (structure) {
            if (weight>0 && c.skill.index()==2) {
                s.building=t;
                s.followUntil=s.now()+40;
            } else if (drone!=null && canFollow(s,t)) damage*=.30;
            else return;
            DamageCalc.dealBasicDamage(s.p,t,(float)damage,PHYSICAL);
            return;
        }
        boolean confirmed;
        if (weight>0) {
            float before=vitality(t);
            DamageCalc.dealRapidBasic(s.p,t,(float)damage,earned?0:weight);
            confirmed=before>vitality(t);
        } else confirmed=c.damageRapid(t,(float)damage,PHYSICAL);
        if (!confirmed) return;
        AbilityVisuals.impact(c,at);
        if (weight>0) {
            s.tracked=t;
            s.trackUntil=s.now()+40;
        }
        if (c.hero(t)) {
            s.combat=s.now();
            if (!earned && weight>0 && c.skill.index()==2) {
                s.gain(weight*(s.shredded.containsKey(t)?4:3));
                Resonance.hit(s,t,true);
            }
            if (!earned && c.skill.index()==5 && limit>2) s.lesson(3);
            if (!earned && c.skill.index()==6 && s.suit!=null) s.lesson(5);
            earned=true;
        }
        if (receipt!=null) receipt.accept(t);
    }
}
