package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.WeaponPosePayload;
import java.util.List;
import net.minecraft.world.phys.Vec3;

final class Authorization extends QinuoRework.Art {
    Authorization(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(AbilityDamageFormula.physicalAttack(DamageCalc.Kind.PHYSICAL,20,15,.60f));
    }
    @Override public boolean recastAvailable(Cast c) {
        var s = QinuoState.of(c.player);
        return c.data.skillLevel(getId())>0 && (c.player.isShiftKeyDown() || s.enhanceUntil>c.now() && s.marked());
    }
    @Override public void recast(Cast c) {
        var s = QinuoState.of(c.player);
        if (!s.free() || !s.guns[0].available(s) && !s.guns[1].available(s)) return;
        if (s.p.isShiftKeyDown()) {
            if (s.overclockReady>c.now() || !s.pay(40)) return;
            s.overclockReady = c.now()+320;
            WeaponPosePayload.play(s.p, WeaponPosePayload.Move.MARK_TICK, 7);
            for (var g:s.guns) if (g.available(s)) { g.over=c.now()+60; g.cool=g.over+40; }
            OrbitView.sound(s,"overclock",.66f,1f);
        } else if (s.pay(20)) {
            s.enhanceUntil=0;
            OrbitView.sound(s,"mark",.56f,1.14f);
            WeaponPosePayload.play(s.p, WeaponPosePayload.Move.MARK_TICK, 7);
            order(s,c,false);
        }
    }
    @Override public void release(Cast c) {
        var s=QinuoState.of(c.player);
        Vec3 aim=s.p.getLookAngle();
        OrbitView.sound(s,"mark",.52f,.96f);
        WeaponPosePayload.play(s.p, WeaponPosePayload.Move.MARK_TICK, 7);
        s.windup(3,3,()->OrbitShot.marker(s,c,aim,t->{
            s.mark=t;
            s.markedAt=t.getBoundingBox().getCenter();
            s.markUntil=s.now()+60;
            s.enhanceUntil=s.now()+20;
            OrbitView.sound(s,s.markedAt,"mark",.50f,1.20f);
            order(s,c,true);
        }),()->{});
    }
    private static void order(QinuoState s,Cast c,boolean reward) {
        Vec3 old=s.markedAt;
        var target=s.mark;
        boolean cross=s.gun()==OrbitRules.Gun.RAIL;
        boolean charged=false;
        for (var g:s.guns) {
            if (!g.available(s) || !g.canAim(s,target)) continue;
            g.warning=0;
            g.wait=g.delay(s);
            if (cross) {
                AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,old,old.add(0,1,0),2,359,8,false);
                AbilityVisuals.beam(c,g.pos,old,.05);
                if (!charged) { OrbitView.sound(s,old,"charge",.50f,1.18f); charged=true; }
            }
            int count=!cross && g.id==0?3:1;
            for (int i=0;i<count;i++) {
                int shot=i;
                boolean area=g.placed();
                c.actionLater(cross?8:1+i*2,()->{
                    if (!g.available(s) || s.mode==g.id+1) return;
                    if (!area && com.myriad.game.lane.VisionSystem.tactical(s.p) && !g.canAim(s,target)) return;
                    Vec3 at=area?old:target.getBoundingBox().getCenter();
                    if (!OrbitShot.clear(s,g.pos,at) || g.pos.distanceTo(at)>g.range(s)) return;
                    if (!area) g.shoot(s,at,g.damage(),reward && shot==0,false);
                    else {
                        g.disclose(s);
                        AbilityVisuals.beam(c,g.pos,at,.10);
                        var enemy=OrbitShot.area(s,c,at,2,g.damage()*(cross?2:1));
                        OrbitView.sound(s,at,cross||g.id==1?"blast":"shot",
                                cross?.62f:g.id==1?.52f:.28f,cross?1f:g.id==1?1.08f:1.18f);
                        if (reward && shot==0 && enemy!=null) {
                            s.gain(g.id==0?1:4);
                            Matrix.hit(s,g,enemy,true);
                        }
                    }
                });
            }
        }
    }
}
