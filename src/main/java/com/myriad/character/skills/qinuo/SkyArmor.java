package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.player.ModShieldSystem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import static com.myriad.character.skills.qinuo.OrbitRules.*;
import static com.myriad.combat.DamageCalc.Kind.PHYSICAL;

final class SkyArmor extends QinuoRework.Art {
    static final String SHIELD="qinuo_armor";
    static final class Suit {
        int tier, rank, charges=2, hover;
        long q,w,next,ground;
        double startY;
    }
    SkyArmor(Definition def) { super(def); }
    @Override public boolean canRelease(Cast c) {
        var s=QinuoState.of(c.player);
        return super.canRelease(c) && s.base==null && s.usable()>0;
    }
    @Override public void release(Cast c) {
        var s=QinuoState.of(c.player);
        s.assembling=true;
        s.boostUntil=s.enhanceUntil=0;
        for (var gun:s.guns) gun.recall(s);
        OrbitView.sound(s,"assemble");
        WeaponPosePayload.play(s.p, WeaponPosePayload.Move.FOLLOW_READY, 18);
        AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,s.p.position(),s.p.getEyePosition(),1.2,360,18,false);
        s.windup(18,12,()->{
            s.assembling=false;
            if (s.usable()==0) { c.data.setCooldown(getId(),100); return; }
            var suit=s.suit=new Suit();
            suit.tier=tier(s.energy);
            suit.rank=c.rank;
            suit.startY=s.p.getY();
            s.energy=0;
            int duration=armorTicks(suit.tier);
            s.expires=s.now()+duration;
            ModShieldSystem.grant(s.p,SHIELD,(float)(s.p.getMaxHealth()*shield(suit.rank)),duration);
            AbilityVisuals.emit(c,AbilityVfxGeometry.SHIELD,s.p.position(),s.p.getEyePosition(),.85,100,4,false);
            s.camera(3);
        },()->{ s.assembling=false; c.data.setCooldown(getId(),100); });
    }
    static void tick(QinuoState s) {
        var a=s.suit;
        if (a.charges<2 && s.now()>=a.next) { a.charges++; a.next+=80; }
        if (s.p.onGround()) {
            if (a.ground==0) a.ground=s.now();
            if (s.now()-a.ground>=40) a.hover=0;
            a.startY=s.p.getY();
        } else {
            a.ground=0;
            if (s.stunned() || s.data.getBuff("g1_root")>0) a.hover=50;
            Vec3 pos=s.p.position();
            if (a.hover<50 && s.p.getLastClientInput().jump() && !AbilityRuntime.moving(s.p)
                    && s.level.clip(new ClipContext(pos,pos.add(0,-5,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,s.p)).getType()!=HitResult.Type.MISS) {
                a.hover++;
                var v=s.p.getDeltaMovement();
                s.p.setDeltaMovement(v.x,s.p.getY()-a.startY<4.8?.10:0,v.z);
                s.p.syncVelocity=true;
                s.p.resetFallDistance();
            }
        }
    }
    static void command(QinuoState s,int key) {
        var a=s.suit;
        var c=s.context(6);
        Vec3 dir=s.p.getLookAngle(), from=s.p.getEyePosition();
        double k=k(a.rank);
        if (key==0 && s.now()>=a.q) {
            a.q=s.now()+60;
            WeaponPosePayload.aimed(s.p, WeaponPosePayload.Move.LINE_READY, 8, dir);
            AbilityVisuals.emit(c,AbilityVfxGeometry.CHARGE,from,AbilityGeometry.clip(s.p,from,from.add(dir.scale(15))),.2,0,8,false);
            OrbitView.sound(s,"charge",.56f,1.18f);
            s.windup(8,8,()->{
                c.offensiveAction();
                OrbitView.sound(s,"star",.74f,1f);
                WeaponPosePayload.aimed(s.p, WeaponPosePayload.Move.LINE, 8, dir);
                OrbitShot.fire(s,c,s.p.getEyePosition(),dir,15,1.3*k,100,0,null,null);
            },()->WeaponPosePayload.play(s.p, WeaponPosePayload.Move.RELAX, 4));
        } else if (key==1 && s.now()>=a.w) {
            a.w=s.now()+80;
            java.util.function.Consumer<Boolean> cut=second->{
                if (s.suit!=a || s.stunned()) return;
                OrbitView.sound(s,"blade",.62f,1f);
                WeaponPosePayload.play(s.p, second ? WeaponPosePayload.Move.SECOND : WeaponPosePayload.Move.FIRST, second ? 10 : 7);
                AbilityVisuals.arc(c,s.p.position(),3,110);
                for (var t:s.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,s.p.getBoundingBox().inflate(3),c::enemy)) {
                    Vec3 center=t.getBoundingBox().getCenter();
                    if (s.p.distanceTo(t)<=3 && center.subtract(s.p.getEyePosition()).normalize().dot(dir)>.57 && OrbitShot.clear(s,s.p.getEyePosition(),center))
                        c.damageRapid(t,(float)(s.ad()*.65*k),PHYSICAL);
                }
            };
            c.offensiveAction();
            cut.accept(false); c.actionLater(5,()->cut.accept(true));
        } else if (key==2 && a.charges>0 && s.data.getBuff("g1_root")==0 && !AbilityRuntime.moving(s.p)) {
            if (a.charges--==2) a.next=s.now()+80;
            PulseBoost.dash(s,c,true,false);
        } else if (key==3) {
            double power=k*(1+.15*a.tier)*(1+Math.min(.2,.03*((s.expires-s.now())/20)));
            WeaponPosePayload.play(s.p, WeaponPosePayload.Move.DOME, 10);
            AbilityVisuals.emit(c,AbilityVfxGeometry.CHARGE,from,AbilityGeometry.clip(s.p,from,from.add(dir.scale(18))),.35,0,10,false);
            OrbitView.sound(s,"charge",.64f,.84f);
            s.windup(10,10,()->{
                c.offensiveAction();
                WeaponPosePayload.play(s.p, WeaponPosePayload.Move.HEAVY_FIRE, 10);
                for (int i=0;i<4;i++) OrbitShot.fire(s,c,from,dir,18,.15*power,1,0,null,null);
                OrbitShot.fire(s,c,from,dir,18,.90*power,100,0,null,null);
                OrbitView.sound(s,"finale");
                exit(s, false);
            },()->exit(s, true));
        }
    }
    static void exit(QinuoState s) { exit(s, true); }
    static void exit(QinuoState s, boolean sendRelax) {
        s.suit=null;
        s.linkBlocked=s.now()+40;
        ModShieldSystem.removeSource(s.p,SHIELD);
        if (sendRelax) WeaponPosePayload.play(s.p, WeaponPosePayload.Move.RELAX, 8);
        s.camera(0);
    }
}
