package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;

/** 瞬隙. Spend at commit only. Both uses share one sequential recovery clock. */
public final class OffbeatStepSkill extends KehengSkill {
    public static final double DASH_RANGE=6;
    public OffbeatStepSkill(Definition d){super(d);}
    @Override public void present(Cast c){}
    @Override public int cooldownTicks(Cast c){return 0;}
    @Override public boolean cooldownReady(Cast c){
        var s=KehengState.of(c.player);
        return s.charges>0 && c.now()>=s.nextBlink && super.cooldownReady(c);
    }
    private static int period(ServerPlayer p) {
        var d=PlayerDataProvider.get(p);
        return AbilityRuntime.effectiveCooldownTicks(p,d,FirstGroupSkills.node("keheng",3)
                .getCooldownTicks(d.skillLevel("keheng_cuopaibu")));
    }
    static void refill(Cast c) {
        var state = KehengState.of(c.player);
        state.charges = 2;
        state.nextCharge = state.nextBlink = 0;
        c.buff("g1_keheng_charges", state.charges);
        c.buff("g1_keheng_recharge", 0);
        c.buff("g1_keheng_period", 0);
    }
    static void recharge(ServerPlayer p,KehengState s,long now){
        var data=PlayerDataProvider.get(p);
        if(s.charges<2 && now>=s.nextCharge){
            s.charges++;
            if(s.charges<2)s.nextCharge=now+period(p);
            data.setCooldown("keheng_cuopaibu",0);
            data.setBuff("g1_keheng_recharge",s.charges==2?0:period(p));
            data.setBuff("g1_keheng_period",s.charges==2?0:period(p));
            data.setBuff("g1_keheng_charges",s.charges);
            PlayerDataProvider.syncToClient(p);
        }
        if(data.skillLevel("keheng_cuopaibu")>0)data.setBuff("g1_keheng_charges",s.charges);
    }
    private record Landing(Vec3 feet,LivingEntity focus){}
    private static boolean legal(ServerPlayer p,Vec3 at){
        Vec3 from=p.position();
        if(!AbilityTargeting.inRange(from,at,DASH_RANGE)||!AbilityTargeting.canStand(p,at)
                ||com.myriad.character.skills.hanze.IceBarriers.blocksDash(p,from,at)
                ||com.myriad.character.skills.rivet.RivetBarricades.blocksDash(p,from,at))return false;
        int steps=(int)Math.ceil(at.distanceTo(from)*10);
        var walls=new HashSet<net.minecraft.core.BlockPos>();
        for(int i=1;i<=steps;i++){
            var point=from.lerp(at,(double)i/steps);
            var base=net.minecraft.core.BlockPos.containing(point);
            if(!p.level().hasChunkAt(base)||!p.level().getWorldBorder().isWithinBounds(base)
                    ||!com.myriad.game.arena.CloudforgeLayout.landing(p,point)
                    ||com.myriad.game.duel.DuelArena.bound(p)&&!com.myriad.game.duel.DuelArena.allowed(point))return false;
            for(int j=0;j<2;j++){
                var pos=base.above(j);
                var block=p.level().getBlockState(pos);
                if(block.getCollisionShape(p.level(),pos).isEmpty())continue;
                if(block.getDestroySpeed(p.level(),pos)<0||block.hasBlockEntity())return false;
                walls.add(base);
                if(walls.size()>2)return false;
            }
        }
        return true;
    }
    static Vec3 safeNear(ServerPlayer p,Vec3 center,boolean blink){
        for(int ring=0;ring<=3;ring++)for(int i=0;i<(ring==0?1:8);i++){
            var offset=new Vec3(0,0,ring*.5).yRot((float)(Math.PI*i/4));
            for(int y:new int[]{0,1,-1}){
                var at=center.add(offset).add(0,y,0);
                if(blink?legal(p,at):AbilityTargeting.canStand(p,at))return at;
            }
        }
        return null;
    }
    private Landing landing(Cast c){
        var p=c.player;
        var eye=p.getEyePosition();
        var aim=p.getLookAngle();
        if(!p.isShiftKeyDown()){
            var target=c.enemies(p.position(),6).stream().filter(t->c.hero(t)&&c.canAcquire(t)
                    &&t.getBoundingBox().inflate(.38).clip(eye,eye.add(aim.scale(6))).isPresent())
                    .max(Comparator.comparingDouble(t->t.getBoundingBox().getCenter().subtract(eye).normalize().dot(aim))).orElse(null);
            if(target!=null){
                var behind=target.position().subtract(Vec3.directionFromRotation(0,target.getYRot()).scale(1.25));
                var at=safeNear(p,behind,true);
                if(at!=null)return new Landing(at,target);
                return null;
            }
        }
        var at=freeLanding(p,c.forward(1));
        return at==null?null:new Landing(at,null);
    }

    /** Shared terrain-only check. No opponent state or hidden target acquisition for bots. */
    public static Vec3 freeLanding(ServerPlayer p,Vec3 direction){
        var heading=direction.multiply(1,0,1).normalize();
        if(heading.lengthSqr()<.9)return null;
        for(double length=6;length>=1;length-=.25)for(int height:new int[]{0,1,-1}){
            var point=p.position().add(heading.scale(length));
            point=new Vec3(point.x,Math.floor(point.y+.5)+height,point.z);
            if(legal(p,point))return point;
        }
        return null;
    }
    @Override public boolean canRelease(Cast c){
        return c.data.getBuff("g1_root")==0 && c.now()>=KehengState.of(c.player).nextBlink && landing(c)!=null;
    }
    @Override public void release(Cast c){
        var p=c.player;
        var landing=landing(c);
        var s=KehengState.of(p);
        s.nextBlink=c.now()+8;
        if(!TrainingMode.isNoCooldown(p)){
            if(s.charges--==2){
                s.nextCharge=c.now()+period(p);
                c.buff("g1_keheng_recharge",period(p));
                c.buff("g1_keheng_period",period(p));
            }
            c.buff("g1_keheng_charges",s.charges);
            c.data.setCooldown(getId(),s.charges==0?(int)(s.nextCharge-c.now()):8);
        }
        var from=p.position();
        var to=landing.feet;
        for(var t:c.enemies(from,7)){
            var box=t.getBoundingBox().inflate(.4);
            if(box.contains(from)||box.clip(from.add(0,.7,0),to.add(0,.7,0)).isPresent())
                KehengTimeFields.slow(c,t,.4,12);
        }
        KehengAudio.play(p,"blink",.60f,1f);
        if(landing.focus==null)WeaponPosePayload.play(p,Move.STEP,4);
        AbilityVisuals.emit(c,AbilityVfxGeometry.TRAIL,from,to,.6,0,6,false);
        p.teleportTo(to.x,to.y,to.z);
        p.setDeltaMovement(Vec3.ZERO);
        if(landing.focus!=null){
            var diff=landing.focus.position().subtract(to);
            float yaw=(float)Math.toDegrees(Math.atan2(-diff.x,diff.z));
            WeaponPosePayload.aimed(p,Move.PURSUE,3,diff);
            if(p instanceof com.myriad.game.ai.AiHeroPlayer)p.setYRot(yaw);
        }
        KehengState.vanish(c,3);
        c.later(3,false,()->KehengVisuals.pulse(c,to,.8));
    }
}
