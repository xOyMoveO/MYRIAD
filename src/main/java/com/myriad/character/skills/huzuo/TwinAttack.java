package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.combat.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MonsterManager;
import com.myriad.player.ModShieldSystem;
import com.myriad.registry.ModAttributes;
import java.util.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;

final class TwinAttack {
    static final class Rhythm {
        int count;
        long last;
        double remaining;
    }
    final TwinState s;
    final Rhythm zuo=new Rhythm(),wei=new Rhythm();
    final List<Dart> darts=new ArrayList<>();
    TwinAttack(TwinState s) { this.s=s; }
    void reset() { zuo.remaining=wei.remaining=0; }
    void clear() {
        darts.forEach(Dart::remove);
        darts.clear();
    }
    void tick() {
        for (var r:List.of(zuo,wei)) {
            if (s.now()-r.last>=100) r.count=0;
            var actor=s.body(r==wei);
            r.remaining-=actor==null?1:ActionTime.multiplier(actor.getUUID(),s.now());
        }
        for (var it=darts.iterator();it.hasNext();) {
            var d=it.next();
            if (!d.step()) { d.remove(); it.remove(); }
        }
    }
    void start() {
        if (AbilityRuntime.channeling(s.p) || AbilityRuntime.winding(s.p)!=null || AbilityRuntime.moving(s.p)) return;
        var r=s.wei?wei:zuo;
        if (r.remaining>0) return;
        r.remaining=20/Math.max(.1,s.p.getAttributeValue(ModAttributes.ATTACK_SPEED));
        boolean third=r.count==2;
        boolean hidden=s.ambush>s.now();
        com.myriad.combat.BasicAttackSystem.released(s.p);
        s.reveal();
        if (!s.wei) {
            present(r);
            darts.add(new Dart(third));
            return;
        }
        if (s.arrival>s.now() && !s.controlled()) {
            var target=s.context(2).target(s.enhanced?6:5,false);
            var mark=s.chain.marks.get(target);
            if (mark!=null && !mark.wei && mark.until>s.now()) {
                s.arrival=0;
                double reach=Math.min(s.enhanced?3:2,s.p.distanceTo(target)-1);
                if (reach>.1) {
                    present(r);
                    s.context(2).actionDash(s.forward().scale(reach),3,.15,(t,b)->{},()->slash(hidden,third,true),false,true);
                    return;
                }
            }
        }
        slash(hidden,third,false);
    }
    private void present(Rhythm rhythm) {
        boolean third = rhythm.count == 2;
        s.p.swing(net.minecraft.world.InteractionHand.MAIN_HAND,s.p.getMainHandItem().getAttackAnimation(),false);
        Move basicMove = third ? Move.FINAL : (rhythm.count == 1 ? Move.SECOND : Move.FIRST);
        WeaponPosePayload.play(s.p, basicMove, third ? 13 : 10);
        s.cue(s.wei?(third?"cross":"blade"):"dart",s.p.position(),s.wei?(third?.58f:.46f):(third?.52f:.44f),third?.96f:1f);
    }
    private void slash(boolean hidden,boolean third,boolean dashed) {
        if (!s.wei || s.data.getBuff("g1_stun")>0) return;
        var c=s.context(3);
        var from=s.p.getEyePosition();
        var path=ProjectileBasicAttack.clip(s.p,from,from.add(s.p.getLookAngle().scale(TwinRules.BLADE_RANGE)));
        var hit=ProjectileBasicAttack.firstAssistedHit(path,path.candidates(.45,t->true),.45,TwinRules.BLADE_RANGE);
        if (hit==null) return;
        if (!dashed) present(wei);
        AbilityVisuals.emit(c,AbilityVfxGeometry.ARC,from,hit.point(),.66,third?125:80,8,false);
        var t=hit.target();
        boolean back=c.behind(t);
        double scale=third?1.25:.95;
        if (hidden || back) scale+=.15+(s.solo()?.10:0);
        double bonus=hidden?TwinRules.first(s.rank(3)):0;
        if (s.rollUntil>s.now()) { bonus+=TwinRules.roll(s.rank(4)); s.rollUntil=0; }
        double amount = s.ad(true) * scale + bonus * s.bonusAd();
        if (com.myriad.combat.IncomingDamage.melee(s.p, t, () -> basic(t, amount, 1, false))) {
            WeaponPosePayload.play(s.p, Move.MARK_TICK, 4);
            OperaCues.contact(s,t,OperaCues.CUT);
            advance(wei);
            s.chain.contact(s,t,true,third,false,back);
            hunt(t);
        }
    }
    void hunt(LivingEntity t) {
        if (s.solo() && s.solo.huntUntil>s.now()) {
            s.solo.huntUntil=0;
            s.bonus(t,TwinRules.hunt(Math.max(s.rank(6),s.rank(7)),s.bonusAd()));
        }
    }
    private static float pool(LivingEntity t) {
        if (LaneSystem.isManaged(t)) return LaneSystem.health(t);
        if (MonsterManager.isMonster(t)) return MonsterManager.modHealth(t);
        return TwinState.hp(t)+ModShieldSystem.value(t);
    }
    boolean basic(LivingEntity t,double amount,double weight,boolean dart) {
        float before=pool(t);
        s.inFlightBasic=dart && s.wei;
        try { DamageCalc.dealRapidBasic(s.p,t,(float)amount,weight); }
        finally { s.inFlightBasic=false; }
        return pool(t)<before;
    }
    void advance(Rhythm r) { r.count=(r.count+1)%3; r.last=s.now(); }
    /** The return endpoint follows Hu Zuo, never the currently selected camera. */
    final class Dart {
        final boolean third;
        final UUID id=UUID.randomUUID();
        Vec3 at=s.p.getEyePosition(),dir=s.p.getLookAngle();
        final Set<UUID> seen=new HashSet<>();
        boolean back,dead,marked,advanced;
        double left=TwinRules.DART_RANGE;
        Dart(boolean third) {
            this.third=third;
            AbilityRuntime.registerProjectile(id,s.p,s.level,at,()->dead=true);
        }
        void remove() {
            AbilityRuntime.untrackProjectile(id);
            ActionTime.clearTarget(id);
        }
        boolean step() {
            if (dead) return false;
            double step=Math.min(left,TwinRules.DART_SPEED*AbilityRuntime.projectileRate(s.p,id,at,s.now()));
            if (back) {
                var owner=s.body(false);
                if (owner==null) return false;
                var delta=owner.getEyePosition().subtract(at);
                if (delta.length()<.08) return false;
                step=Math.min(step,delta.length());
                dir=delta.normalize();
            }
            var seg=ProjectileBasicAttack.clip(s.p,at,at.add(dir.scale(step)));
            var hits=new ArrayList<ProjectileBasicAttack.Hit>();
            for (var t:seg.candidates(TwinRules.DART_PADDING,t->!seen.contains(t.getUUID())))
                seg.contact(t.getBoundingBox(),TwinRules.DART_PADDING,left).ifPresent(point->hits.add(new ProjectileBasicAttack.Hit(t,point)));
            hits.sort(Comparator.comparingDouble(h->h.point().distanceToSqr(at)));
            Vec3 end=seg.end();
            for (var hit:hits) {
                var t=hit.target();
                seen.add(t.getUUID());
                if (com.myriad.combat.IncomingDamage.flight(s.p, t, at, hit.point(),
                        () -> basic(t,s.ad(false)*(third?(back?.45:.65):.8),third?.5:1,true))) {
                    OperaCues.contact(s,t,OperaCues.DART);
                    if (!advanced) { advance(zuo); advanced=true; }
                    if (!marked && (s.context(2).hero(t) || TwinState.isPartner(t))) {
                        marked=true;
                        s.chain.contact(s,t,false,third,false,false);
                    }
                }
                if (!third || LaneSystem.isBuilding(t)) { end=hit.point(); dead=true; break; }
            }
            AbilityVisuals.emit(s.context(2),AbilityVfxGeometry.FLIGHT,at,end,.12,back ? 180 : 0,4,false);
            if (seg.windBlocked()) seg.showWindIntercept();
            if (dead || seg.blocked()) return false;
            at=end;
            AbilityRuntime.updateProjectilePosition(id,at);
            left-=step;
            if (left<=1e-5) {
                if (back || !third) return false;
                back=true; left=12; seen.clear();
            }
            return true;
        }
    }
}
