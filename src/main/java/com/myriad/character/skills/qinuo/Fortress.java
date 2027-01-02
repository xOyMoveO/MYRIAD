package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.WeaponPosePayload;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.skills.qinuo.OrbitRules.*;

final class Fortress extends QinuoRework.Art {
    static final class Base {
        final Vec3 a,b,origin,core;
        final int rank;
        final long end;
        Vec3 left,right;
        double hp,wall;
        long q,w,revealedUntil;
        boolean finishing;
        Base(QinuoState s,int rank,Vec3 origin) {
            this.rank=rank;
            this.origin=origin;
            left=a=s.guns[0].pos;
            right=b=s.guns[1].pos;
            core=a.add(b).add(origin).scale(1.0/3).add(0,.45,0);
            end=s.now()+fortTicks(rank);
            hp=coreHealth(rank);
            wall=wallHealth(rank);
        }
        boolean inside(Vec3 at) {
            double sign=Math.signum(side(a,b,origin));
            return side(a,b,at)*sign>=0 && side(b,origin,at)*sign>=0 && side(origin,a,at)*sign>=0;
        }
        Vec3 intercept(Vec3 from,Vec3 to) {
            if (wall<=0 || inside(from)) return null;
            double home=side(left,right,core), d=side(left,right,from), e=side(left,right,to);
            if (home*d>=0 || d*e>1e-7 || Math.abs(d-e)<1e-7) return null;
            Vec3 at=from.lerp(to,d/(d-e));
            Vec3 v=right.subtract(left).multiply(1,0,1);
            double u=at.subtract(left).dot(v)/v.lengthSqr();
            if (u<0 || u>1) return null;
            double height=at.y-left.lerp(right,u).y;
            return height>=-1.1 && height<=2.5?at:null;
        }
    }
    Fortress(Definition def) { super(def); }
    static boolean legal(QinuoState s) { return legal(s,s.p.position().add(0,1,0)); }
    private static boolean legal(QinuoState s,Vec3 at) {
        if (s.base!=null || !s.guns[0].placed() || !s.guns[1].placed()) return false;
        // A static fort cannot span independently moving supports.
        if (s.guns[0].deck!=null || s.guns[1].deck!=null) return false;
        Vec3 a=s.guns[0].pos, b=s.guns[1].pos;
        return triangle(a,b,at) && OrbitShot.clear(s,a,b) && OrbitShot.clear(s,a,at) && OrbitShot.clear(s,b,at);
    }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && legal(QinuoState.of(c.player)); }
    @Override public void release(Cast c) {
        var s=QinuoState.of(c.player);
        Vec3 at=s.p.position().add(0,1,0);
        WeaponPosePayload.play(s.p, WeaponPosePayload.Move.FOLLOW_READY, 12);
        AbilityVisuals.beam(c,s.guns[0].pos,s.guns[1].pos,.08);
        OrbitView.sound(s,"charge",.52f,.90f);
        Runnable refund=()->c.data.setCooldown(getId(),0);
        s.windup(12,12,()->{
            if (!legal(s,at)) { refund.run(); return; }
            s.base=new Base(s,c.rank,at);
            OrbitView.sound(s,"fort");
        },refund);
    }
    static void enter(QinuoState s) {
        if (s.p.distanceToSqr(s.base.core)>9 || s.piloting() || !OrbitShot.clear(s,s.p.getEyePosition(),s.base.core)) return;
        s.switching=4;
        s.switchAt=s.now()+7;
        s.anchor=s.p.position();
        s.sync();
        OrbitView.sound(s,s.base.core,"link",.54f,.86f);
    }
    static void collapse(QinuoState s) {
        if (s.mode==4 || s.switching==4) s.leave();
        s.base=null;
    }
    static void tick(QinuoState s) {
        var b=s.base;
        if ((!b.finishing && s.now()>=b.end) || b.hp<=0 || !s.guns[0].placed() || !s.guns[1].placed()) {
            if (b.hp>0 && s.now()>=b.end) s.lesson(6);
            if (b.hp<=0) OrbitView.sound(s,b.core,"break",.62f,.84f);
            else if (!b.finishing) OrbitView.sound(s,b.core,"recall",.48f,.82f);
            collapse(s);
        }
    }
    static void command(QinuoState s,int key) {
        var b=s.base;
        if (b==null) { s.leave(); return; }
        if (key==2) { OrbitView.sound(s,b.core,"link",.36f,.78f); s.switching=-1; s.switchAt=s.now()+7; return; }
        var c=s.context(7);
        if (key==1 && b.w<=s.now() && b.wall>0) {
            Vec3 mid=b.left.lerp(b.right,.5);
            Vec3 half=s.forward(1).yRot((float)Math.PI/2).scale(b.a.distanceTo(b.b)*.5);
            if (!OrbitShot.clear(s,mid.subtract(half),mid.add(half))) return;
            b.left=mid.subtract(half);
            b.right=mid.add(half);
            b.w=s.now()+60;
            OrbitView.sound(s,b.core,"barrier",.58f,1f);
            return;
        }
        if (key!=3 && (key!=0 || b.q>s.now())) return;
        boolean salvo=key==3;
        int ticks=salvo?12:14;
        Vec3 at=AbilityGeometry.clip(s.p,b.core,b.core.add(s.aim().scale(24))).subtract(s.aim().scale(.04));
        if (salvo && (!OrbitShot.clear(s,b.a,at) || !OrbitShot.clear(s,b.b,at))) return;
        if (!salvo) b.q=s.now()+80;
        else b.finishing=true;
        AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,at,at.add(0,1,0),3,359,ticks,false);
        OrbitView.sound(s,b.core.lerp(at,.35),"charge",salvo?.60f:.52f,salvo?.82f:.96f);
        s.windup(ticks,ticks,()->{
            if (s.base!=b) return;
            for (var from:salvo?new Vec3[]{b.a,b.b,b.core}:new Vec3[]{b.core}) {
                if (!OrbitShot.clear(s,from,at)) continue;
                if (from == b.core) b.revealedUntil = s.now() + com.myriad.game.lane.VisionSystem.COMBAT_REVEAL_TICKS;
                else s.guns[from == b.a ? 0 : 1].disclose(s);
                AbilityVisuals.beam(c,from,at,.2);
                OrbitShot.area(s,c,at,3,(salvo?.55:1.10)*k(b.rank));
            }
            OrbitView.sound(s,b.core.lerp(at,.35),salvo?"salvo":"blast",salvo?.86f:.74f,1f);
            if (salvo) { s.lesson(6); collapse(s); }
        },()->{ if (salvo) collapse(s); });
    }
}
