package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.phys.Vec3;

final class NeuralLink extends QinuoRework.Art {
    NeuralLink(Definition def) { super(def); }
    @Override public boolean canRelease(Cast c) {
        var s=QinuoState.of(c.player);
        var g=s.aimed(18);
        return super.canRelease(c) && c.now()>=s.linkBlocked && g!=null && g.linked(s)
                && OrbitShot.clear(s,c.player.getEyePosition(),g.pos);
    }
    @Override public void release(Cast c) {
        var s=QinuoState.of(c.player);
        Drone gun=s.aimed(18);
        if (gun==null) return;
        s.expires=c.now()+120;
        OrbitView.sound(s,gun.pos,"link",.58f,1f);
        s.camera(gun.id+1);
    }
    static void command(QinuoState s,int key) {
        var g=s.guns[s.mode-1];
        long now=s.now();
        if (key==2 || key==3 && s.base!=null) { OrbitView.sound(s,"link",.36f,.80f); s.leave(); return; }
        if (s.remaining()>0) return;
        if (key==3) {
            int r=s.rank(7)>0?7:6;
            var cast=s.context(r);
            if (s.rank(r)==0 || !cast.skill.cooldownReady(cast)
                    || !AbilityRuntime.canStartManualCast(s.p,cast.skill)
                    || !(r==6?s.usable()>0:Fortress.legal(s))) return;
            s.leave();
            com.myriad.character.SkillSystem.cast(s.p,3);
            return;
        }
        var c=s.context(5);
        Vec3 dir=s.p.getLookAngle();
        if (key==0 && g.qReady<=now && g.available(s)) {
            g.qReady=now+(g.id==0?60:80);
            if (g.id==0) {
                g.disclose(s);
                OrbitView.sound(s,g.pos,"sweep",.58f,1f);
                for (int i=-2;i<=2;i++) OrbitShot.fire(s,c,g.pos,dir.yRot((float)Math.toRadians(i*15)),g.range(s),.07,1,0,null,null);
            } else {
                AbilityVisuals.beam(c,g.pos,AbilityGeometry.clip(s.p,g.pos,g.pos.add(dir.scale(25))),.055);
                OrbitView.sound(s,g.pos,"charge",.56f,1f);
                s.windup(12,12,()->{
                    g.disclose(s);
                    OrbitView.sound(s,g.pos,"rail",.70f,.88f);
                    OrbitShot.fire(s,c,g.pos,dir,25,.80,100,0,null,null);
                },()->{});
            }
        } else if (key==1 && g.wReady<=now) {
            if (g.id==0) {
                Vec3 at=g.pos.add(c.forward(2));
                if (!OrbitShot.clear(s,g.pos,at) || !AbilityTargeting.canStand(s.p,at.add(0,-1,0))) return;
                if (s.base!=null) s.p.sendSystemMessage(net.minecraft.network.chat.Component.translatable("qinuo.collapse"));
                g.move(s,at);
            } else {
                g.brace=now+40;
                OrbitView.sound(s,g.pos,"deploy",.52f,.78f);
            }
            g.wReady=now+80;
        }
    }
}
