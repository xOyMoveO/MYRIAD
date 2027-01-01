package com.myriad.character.ability;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerPlayer;
import java.util.function.Predicate;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Skill-owned recipes, authoritative endpoints, client-side tessellation and fading. */
public final class AbilityVisuals {
    private AbilityVisuals() { }
    public static void cancel(net.minecraft.server.level.ServerPlayer player){
        var packet=new AbilityVfxPayload(player.getId(),-1,0,0,CANCEL,Vec3.ZERO,Vec3.ZERO,0,0,1,
                player.level().getGameTime(),false);
        for(var viewer:player.level().players())Packets.sendToPlayer(viewer,packet);
    }
    /** Cancel this skill's visuals only; do not erase other active fields or passive blades. */
    public static void cancelSkill(Cast c){
        var packet=new AbilityVfxPayload(c.player.getId(),-1,theme(c),c.skill.index(),CANCEL,Vec3.ZERO,Vec3.ZERO,0,1,1,c.wallTime(),false);
        for(var viewer:c.player.level().players())Packets.sendToPlayer(viewer,packet);
    }
    /** End just this flight or field instance, including already queued visual frames. No hidden coordinates. */
    public static void finishFlight(Cast c,int instance){
        finishInstance(c.player, c.skill, instance);
    }
    /** Cleanup may run after the owner's runtime has been detached. Do not recreate a Cast. */
    public static void finishInstance(ServerPlayer player, AbilitySkill skill, int instance) {
        var packet = new AbilityVfxPayload(player.getId(), -1, theme(skill), skill.index(), CANCEL,
                Vec3.ZERO, Vec3.ZERO, 0, 2, 1, player.level().getGameTime(), false, instance);
        for (var viewer : player.level().players()) Packets.sendToPlayer(viewer, packet);
    }
    private static int theme(Cast c){return theme(c.skill);}
    private static int theme(AbilitySkill skill){return switch(skill.role()){
        case "yingxiao"->0;case "tianxing"->1;case "fenjue"->2;case "xuanchen"->3;case "sulan"->4;
        case "lingyuan"->5;case "hanze"->6;case "qingluo"->7;case "chixiao"->8;case "yunsheng"->9;case "shuo"->10;case "keheng"->11;case "yike"->12;case "rivet"->13;case "luoxia"->14;case "cendu"->15;case "jie"->16;case "qinuo"->17;
        case "yinzhe"->AbilityVfxPayload.YINZHE_THEME;case "huzuo"->AbilityVfxPayload.HUZUO_THEME;default->0;};}
    public static void emit(Cast c,int kind,Vec3 from,Vec3 to,double radius,double angle,int life,boolean personal) {
        send(c,kind,from,to,radius,angle,life,personal,-1);
    }
    public static void fieldLayer(Cast c, int kind, Vec3 from, Vec3 to, double radius, int signal, int life, int instance) {
        if (kind == FLIGHT && instance > 0) AbilityRuntime.bindFlightVisual(c, instance);
        send(c, kind, from, to, radius, signal, life, false, -1, instance);
    }
    /** Position-gated flight segment visible to viewers who can see either endpoint. */
    public static void flightVisibleAtEndpoints(Cast c, Vec3 from, Vec3 to, double radius, int life, int instance) {
        if (instance > 0) AbilityRuntime.bindFlightVisual(c, instance);
        var packet = new AbilityVfxPayload(c.player.getId(), -1, theme(c), c.skill.index(), FLIGHT,
                from, to, (float) radius, 0, life, c.wallTime(), false, instance);
        if (!packet.valid()) return;
        double limit = 64.0 * 64.0;
        for (var viewer : c.player.level().players()) {
            if (viewer.distanceToSqr(from) > limit && viewer.distanceToSqr(to) > limit) continue;
            if (viewer == c.player || VisionSystem.canSeePosition(viewer, from)
                    || VisionSystem.canSeePosition(viewer, to)) {
                Packets.sendToPlayer(viewer, packet);
            }
        }
    }
    /** A cancellable ground warning shares the instance lifetime used by flight visuals. */
    public static void groundWarning(Cast c, Vec3 from, Vec3 to, double radius, int signal, int instance) {
        send(c, BURST, from, to, radius, signal, 120, false, -1, instance);
    }
    /** Cancellable ground seal (e.g. leap landing outline held from takeoff until impact or cancel). */
    public static void groundSeal(Cast c, Vec3 at, double radius, int signal, int life, int instance) {
        send(c, SEAL, at.add(0, .055, 0), facing(c, at), radius, signal, life, false, -1, instance);
    }

    public static void following(Cast c,int kind,net.minecraft.world.entity.LivingEntity target,double radius,int life){
        following(c,kind,target,radius,0,life);
    }
    /** Role-owned visual state, e.g. blade count or charge stage. Not a combat value. */
    public static void following(Cast c,int kind,net.minecraft.world.entity.LivingEntity target,double radius,double stage,int life){
        following(c,kind,target,c.forward(1),radius,stage,life);
    }
    public static void following(Cast c,int kind,net.minecraft.world.entity.LivingEntity target,Vec3 heading,double radius,double stage,int life){
        send(c,kind,target.position(),target.position().add(heading),radius,stage,life,false,target.getId());
    }
    private static void send(Cast c,int kind,Vec3 from,Vec3 to,double radius,double angle,int life,boolean personal,int anchor) {
        send(c,kind,from,to,radius,angle,life,personal,anchor,0);
    }
    private static void send(Cast c,int kind,Vec3 from,Vec3 to,double radius,double angle,int life,boolean personal,int anchor,int instance) {
        if(theme(c)==10&&!com.myriad.character.skills.shuo.ShuoVisuals.allowsSkill(kind))return;
        var packet=new AbilityVfxPayload(c.player.getId(),anchor,theme(c),c.skill.index(),kind,from,to,
                (float)radius,(float)angle,life,c.wallTime(),personal,instance);
        var attached=anchor<0?null:c.player.level().getEntity(anchor);
        broadcast(c.player, packet, viewer -> (attached == null || VisionSystem.canSee(viewer, attached))
                && c.skill.visibleEffect(viewer, packet));
    }

    /** A deployed weapon is a separate visibility subject. Never attach its recipe to its owner's body. */
    public static void device(Cast c, Vec3 pos, Vec3 facing, double radius, int id, int life,
                              Predicate<ServerPlayer> visible) {
        var packet = new AbilityVfxPayload(c.player.getId(), -1, theme(c), c.skill.index(), PILLAR,
                pos, facing, (float) radius, id, life, c.wallTime(), false);
        if (!packet.valid()) return;
        for (var viewer : c.player.level().players()) {
            if (viewer.distanceToSqr(pos) <= 65 * 65 && visible.test(viewer)) Packets.sendToPlayer(viewer, packet);
        }
    }

    /** World-space target cue. The endpoint stays fixed even if its visibility subject moves. */
    public static void targeted(ServerPlayer owner, AbilityVfxPayload packet, Entity target) {
        if (!packet.valid() || packet.personal() || target == null || target.level() != owner.level()) return;
        Packets.sendToPlayer(owner, packet);
        broadcast(owner, packet, viewer -> viewer != owner && VisionSystem.canSee(viewer, target));
    }

    public static void broadcast(ServerPlayer owner, AbilityVfxPayload packet, Predicate<ServerPlayer> visible) {
        if (!packet.valid()) return;
        if (packet.personal()) {
            Packets.sendToPlayer(owner, packet);
            return;
        }
        double limit = Math.pow(64 + packet.radius(), 2);
        for (var viewer : owner.level().players()) {
            if (viewer.distanceToSqr(packet.from()) > limit && viewer.distanceToSqr(packet.to()) > limit) continue;
            if ((viewer == owner || VisionSystem.canSee(viewer, owner)) && visible.test(viewer)
                    && VisionSystem.prepareVisibleEffect(viewer, owner))
                Packets.sendToPlayer(viewer, packet);
        }
    }
    private static Vec3 facing(Cast c,Vec3 at){return at.add(c.forward(1));}
    /** A private selection is renewed in place. Its lease never defines cast progress. */
    static void selection(Cast c, Vec3 point, double range, double radius) {
        int life = AbilityVisualLifetime.SELECTION_LIFE;
        int signal = AbilityVisualLifetime.SELECTION;
        Vec3 feet = c.player.position();
        send(c, SEAL, feet.add(0,.055,0), facing(c,feet), range, signal, life, true, c.player.getId());
        if (point != null) {
            emit(c, SEAL, point.add(0,.055,0), facing(c,point), radius, signal, life, true);
            emit(c, RETICLE, point.add(0,.045,0), facing(c,point), radius, signal, life, true);
        } else {
            Vec3 candidate = AbilityTargeting.ground(c.player, range, false);
            if (candidate != null)
                emit(c, INVALID, candidate.add(0,.05,0), facing(c,candidate), .5, signal, life, true);
        }
    }

    public static void reticle(Cast c,Vec3 at,double radius){emit(c,RETICLE,at.add(0,.045,0),facing(c,at),radius,360,2,true);}
    public static void invalidReticle(Cast c,Vec3 at){emit(c,INVALID,at.add(0,.05,0),facing(c,at),.5,360,2,true);}
    public static void seal(Cast c,Vec3 at,double radius,boolean personal){emit(c,SEAL,at.add(0,.055,0),facing(c,at),radius,360,personal?2:5,personal);}
    public static void burst(Cast c,Vec3 at,double radius){emit(c,BURST,at.add(0,.06,0),facing(c,at),radius,360,9,false);}
    public static void dissipate(Cast c,Vec3 at){emit(c,BURST,at,facing(c,at),.3,1,6,false);}
    public static void arc(Cast c,Vec3 at,double reach,double degrees){emit(c,ARC,at.add(0,.65,0),facing(c,at).add(0,.65,0),reach,degrees,8,false);}
    public static void beam(Cast c,Vec3 from,Vec3 to,double width){emit(c,BEAM,from,to,width,0,6,false);}
    public static void pillar(Cast c,Vec3 at,double height){emit(c,PILLAR,at.add(0,.05,0),at.add(0,height,0),.75,0,9,false);}
    public static void shield(Cast c,Vec3 feet){emit(c,SHIELD,feet,feet.add(0,1.7,0),.6,360,12,false);}
    public static void shield(Cast c,net.minecraft.world.entity.LivingEntity target){
        send(c,SHIELD,target.position(),target.position().add(0,1.7,0),.6,360,12,false,target.getId());
    }
    /** Continue presentation only while this exact skill still owns a real shield. */
    public static void maintainShield(Cast c,net.minecraft.world.entity.LivingEntity target,int ticks){
        var state=c.memory("vfxShield/"+target.getUUID());int token=++state.count;
        c.whileActive(ticks,age->{if(token!=state.count||!target.isAlive()||target.level()!=c.player.level())return false;
            if(!c.ownShield(target))return false;
            if(age>0&&age%6==0)following(c,SHIELD,target,.65,8);return true;});
    }
    public static void portalAnchor(Cast c,Vec3 at,Vec3 exit,int life){
        Vec3 heading=exit.subtract(at).multiply(1,0,1).normalize();
        if(heading.lengthSqr()<1E-8)heading=c.forward(1);
        emit(c,SEAL,at.add(0,.055,0),at.add(heading).add(0,.055,0),.9,0,life,false);
    }
    public static void motionTrail(Cast c,Vec3 from,Vec3 to){
        if(from.distanceToSqr(to)<.0025)return;
        boolean warReturn=c.skill.role().equals("chixiao")&&c.skill.index()==3&&c.memory("vfxDashPhase").count==1;
        emit(c,TRAIL,from.add(0,.4,0),to.add(0,.4,0),.18,warReturn?180:0,7,false);
    }
    public static void flight(Cast c,Vec3 from,Vec3 to,int age,boolean returning){
        flight(c,from,to,age,returning,0);
    }
    public static void flight(Cast c,Vec3 from,Vec3 to,int age,boolean returning,int instance){
        fieldLayer(c,FLIGHT,from,to,c.skill.role().equals("sulan")?.45:.22,returning?180:0,
                c.skill.role().equals("yingxiao")?2:3,instance);
    }
    public static void warning(Cast c,Vec3 at,double radius,int ticks){
        emit(c,SEAL,at.add(0,.055,0),facing(c,at),radius,359,5,false);
        c.whileActive(ticks,age->{if(age%3==0){
            if(!c.skill.needsPoint()&&!AbilityRuntime.channeling(c.player))return false;
            double fill=Math.clamp(age/(double)Math.max(1,ticks),.03,1);
            emit(c,SEAL,at.add(0,.07,0),facing(c,at),radius*fill,359,4,false);
            emit(c,SEAL,at.add(0,.055,0),facing(c,at),radius,359,5,false);
        }return true;});
    }
    public static void charging(Cast c,int ticks,double range,double width){
        c.whileActive(ticks,age->{if(!AbilityRuntime.channeling(c.player))return false;
            if(age%3==0){Vec3 from=c.player.position().add(0,.1,0);
                emit(c,CHARGE,from,from.add(c.forward(range)),width,0,4,false);
            }return true;});
    }
    /** Event-confirmed impact; purely visual and rate-limited independently of damage. */
    public static void impact(Cast c,Vec3 at){
        long previous=com.myriad.player.EntityState.data(c.player).getLongOr("myriad_g1_vfx_hit",-10);
        if(previous<=c.now()&&c.now()-previous<3)return;
        com.myriad.player.EntityState.data(c.player).putLong("myriad_g1_vfx_hit",c.now());
        emit(c,BURST,at,at.add(c.forward(1)),.55,0,7,false);
    }
    public static void field(Cast c,Vec3 at,double radius,int ticks){
        emit(c,SEAL,at.add(0,.06,0),facing(c,at),radius,360,ticks,false);
    }
    public static void ready(Cast c){
        if(c.player.tickCount%12==0)emit(c,SEAL,c.player.position().add(0,.08,0),c.player.position().add(c.forward(1)),.42,360,13,true);
    }
    public static void wall(Cast c,Vec3 center,Vec3 normal,double halfWidth){
        emit(c,WALL,center,center.add(normal),halfWidth,0,5,false);
    }
}
