package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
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
    public static void cut(AbilityRuntime.Cast c,Vec3 at,Vec3 facing,int i,boolean echo){
        Vec3 side=facing.cross(new Vec3(0,1,0)).normalize();
        double angle=Math.toRadians(new int[]{-45,225,0,90,180,-90}[i]);
        Vec3 delta=side.scale((echo?-1:1)*Math.cos(angle)).add(0,Math.sin(angle),0).scale(i==5?1.5:1);
        send(c,recipe(c,TRAIL,at.subtract(delta),at.add(delta),.25,echo?82:81,4,-1,0));
        impact(c,at);
        KehengAudio.playAt(c.player.level(),at,i==5?"pierce":"hit",echo?.12f:.26f,i==5?.85f:1.1f+i*.09f);
    }
    public static void rift(AbilityRuntime.Cast c,Vec3 a,Vec3 b,int life,boolean active){
        send(c,recipe(c,TRAIL,a,b,.6,active?84:83,life,-1,0));
        if(active)KehengAudio.playAt(c.player.level(),a.lerp(b,.5),"pierce",.3f,1.2f);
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
