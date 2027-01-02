package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.myriad.network.Packets;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.skills.keheng.KehengVfx.*;

/** Real event stages and bounded refresh TTLs; no damage or action timing lives here. */
public final class KehengVisuals {
    private KehengVisuals(){}
    public static void transition(net.minecraft.server.level.ServerPlayer player, boolean returning) {
        if(!"keheng".equals(com.myriad.player.PlayerDataProvider.get(player).getCharacterId()))return;
        var c=AbilityRuntime.context(player,com.myriad.character.FirstGroupSkills.node("keheng",1));
        var forward=Vec3.directionFromRotation(0,player.getYRot());
        for(int i=0;i<3;i++){
            var at=player.position().subtract(forward.scale(.48*i));
            send(c,recipe(c,TRAIL,at,at.add(forward),2.2,returning?89:88,14-i*3,-1,0));
        }
        pulse(c,player.position(),1.1);
    }
    /** Freeze a short imprint on the incoming face. Never track a target after it leaves sight. */
    public static Vec3 surface(AABB box,Vec3 from){
        Vec3 center=box.getCenter();
        return box.inflate(.065).clip(from,center).orElseGet(()->center.lerp(from,.8));
    }
    static void contact(AbilityRuntime.Cast c,LivingEntity target,Vec3 from,int stage,int life){
        var box=target.getBoundingBox();
        Vec3 at=surface(box,from);
        Vec3 heading=AbilityMeshBuilder.direction(from,box.getCenter());
        var packet=recipe(c,BURST,at,at.add(heading),1,stage,life,-1,0);
        AbilityVisuals.broadcast(c.player,packet,viewer->VisionSystem.canSee(viewer,target));
    }
    static void cut(AbilityRuntime.Cast c,LivingEntity target,Vec3 from,int i,boolean echo){
        int stage = (echo ? ECHO_CUT : CUT) + i;
        var center = target.getBoundingBox().getCenter();
        var launch = from.add(0, -.55, 0);
        if (i == 5) {
            // Freeze the victim's front at impact, even if Keheng blinked behind them.
            launch = center.add(Vec3.directionFromRotation(0, target.getYRot()).scale(1.95));
        } else if (i > 0) {
            var radial = launch.subtract(center).multiply(1, 0, 1);
            if (radial.lengthSqr() < 1e-6) radial = AbilityMeshBuilder.Z;
            double turn = Math.toRadians(i * 144 * (echo ? -1 : 1));
            launch = center.add(radial.normalize().yRot((float) turn).scale(1.95))
                    .add(0, i % 2 == 0 ? .08 : .44, 0);
        }
        var phantom = recipe(c, TRAIL, launch, center, 2.2, stage, i == 5 ? 7 : 3, -1, 0);
        AbilityVisuals.broadcast(c.player, phantom, viewer -> VisionSystem.canSee(viewer, target));
        contact(c,target,launch,stage,i==5?8:5);
        KehengAudio.playAt(c.player.level(),target.getBoundingBox().getCenter(),i==5?"finale":"cut",
                i==5?(echo?.38f:.72f):(echo?.24f:.48f),i==5?(echo?1.08f:1f):(echo?1.08f:.96f+i*.06f));
    }
    public static void rift(AbilityRuntime.Cast c,Vec3 a,Vec3 b,int life,boolean active){
        send(c,recipe(c,TRAIL,a,b,.6,active?84:83,life,-1,0));
        if(active)KehengAudio.playAt(c.player.level(),a.lerp(b,.5),"pierce",.56f,1f);
    }
    public static AbilityVfxPayload recipe(AbilityRuntime.Cast c,int kind,Vec3 at,Vec3 end,double radius,double stage,int life,int anchor,int instance){
        return new AbilityVfxPayload(c.player.getId(),anchor,THEME,c.skill.index(),kind,at,end,(float)radius,(float)stage,life,c.wallTime(),false,instance);
    }
    public static void send(AbilityRuntime.Cast c,AbilityVfxPayload packet){
        if(!packet.valid())return;
        var anchor=packet.anchor()>=0?c.player.level().getEntity(packet.anchor()):null;
        double limit=Math.pow(64+packet.radius(),2);
        for(var viewer:c.player.level().players()){
            if(viewer.position().distanceToSqr(packet.from())>limit&&viewer.position().distanceToSqr(packet.to())>limit)continue;
            if(anchor!=null){
                if(viewer==c.player||viewer==anchor||VisionSystem.canSee(viewer,anchor))Packets.sendToPlayer(viewer,packet);
                continue;
            }
            if(viewer==c.player||VisionSystem.canSeePosition(viewer,packet.from())||VisionSystem.canSeePosition(viewer,packet.to()))
                Packets.sendToPlayer(viewer,packet);
        }
    }
    public static void warning(AbilityRuntime.Cast c,Vec3 at,double radius,long elapsed,int instance){
        send(c,recipe(c,SEAL,at.add(0,.04,0),at.add(0,1,0),radius,WARNING+elapsed,5,-1,instance));
    }
    public static void field(AbilityRuntime.Cast c,Vec3 at,double radius,boolean moving,long elapsed,int instance){
        send(c,recipe(c,SEAL,at.add(0,.04,0),at.add(0,1,0),radius,Math.min(100,elapsed),5,moving?c.player.getId():-1,instance));
    }
    public static void impact(AbilityRuntime.Cast c,Vec3 at){AbilityVisuals.emit(c,BURST,at,at.add(c.player.getLookAngle()),.55,0,5,false);}
    public static void pulse(AbilityRuntime.Cast c,Vec3 at,double radius){AbilityVisuals.emit(c,ARC,at.add(0,.05,0),at.add(0,1,0),radius,0,5,false);}
    public static void hoverRing(AbilityRuntime.Cast c,Vec3 at){
        hoverRing(c,at,Vec3.ZERO);
    }
    public static void hoverRing(AbilityRuntime.Cast c,Vec3 at,Vec3 dir){
        Vec3 heading=dir!=null&&dir.lengthSqr()>1E-8?dir.normalize():new Vec3(0,1,0);
        send(c,recipe(c,ARC,at,at.add(heading),.42,HOVER_RING,4,-1,0));
    }
    public static void finish(AbilityRuntime.Cast c,int instance){
        var packet=recipe(c,CANCEL,Vec3.ZERO,Vec3.ZERO,0,2,1,-1,instance);
        for(var viewer:c.player.level().players())Packets.sendToPlayer(viewer,packet);
    }
    public static void end(AbilityRuntime.Cast c,Vec3 at,double radius,boolean natural,int instance,boolean clear){
        finish(c,instance);
        if(!clear)AbilityVisuals.emit(c,BURST,at.add(0,.04,0),at.add(0,1,0),radius,natural?NATURAL_END:INTERRUPTED_END,natural?6:4,false);
    }
}
