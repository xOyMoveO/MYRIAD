package com.myriad.character.skills.rivet;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import com.myriad.network.Packets;
import java.util.*;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Industrial solids, staged high-resolution layers and sparse pixel sparks; never a combat instruction. */
public final class RivetVfx {
    public static final int THEME=13,STEEL=0x9CAFB5,AMBER=0xEBAF4C,CYAN=0x70D8E0,DARK=0x35464F,
            ORANGE=0xFF812B,HOT_WHITE=0xFFF4D6,ALERT_RED=0xE74732,WOOD_BROWN=0x9E7348,DIRT_TAN=0x8B7355;
    public static final int WALL_HIT=0,ANCHOR_HIT=1,CHARGE_HIT=2,ANCHOR_SET=3,ANCHOR_END=4,RHYTHM_HIT=5,BARRICADE_SHATTER=6,
            PERFECT_ANCHOR_HIT=7,PRECISION_RHYTHM_HIT=8,BARRICADE_EXPIRE=9,BARRICADE_RETRACT=10,BARRICADE_BREAK=11;
    public static final int WALL_HIT_METAL=12,WALL_HIT_WOOD=13,WALL_HIT_DIRT=14,WALL_HIT_ICE=15,WALL_HIT_BARRICADE=16;
    public static final int BARRICADE_VARIANT=3,SHOCKWAVE_VARIANT=2;
    public static final double LOD_NEAR_DIST = 14.0, LOD_MID_DIST = 32.0;
    public enum LodTier { NEAR, MID, FAR }
    public static LodTier lodTier(double distance, int effectsDensity, boolean reducedMotion) {
        if (!Double.isFinite(distance) || distance > LOD_MID_DIST) return LodTier.FAR;
        if (distance > LOD_NEAR_DIST || effectsDensity <= 1 || reducedMotion) return LodTier.MID;
        return LodTier.NEAR;
    }
    // Every direct basic hit checks basicContact, even in matches without Rivet.
    // Only mesh drawing and a cable attached to terrain need the model data.
    private static final class Geometry {
        static final RosterProjectileModels MODELS = RosterProjectileModels.load("rivet_models_mesh.json");
        static final double TERRAIN_ANCHOR_DEPTH = MODELS.tipOffset("anchor", 1.2) + .045;
    }
    private RivetVfx(){}

    /** Resolve the terrain cable attachment once at Rivet selection, before the first tow. */
    public static double prepareAnchorDepth() {
        return Geometry.TERRAIN_ANCHOR_DEPTH;
    }

    public static boolean stationary(AbilityVfxPayload p){return p.theme()==THEME&&p.anchor()<0
            &&(p.kind()==WALL||p.kind()==SEAL||p.kind()==BURST&&p.variant()==3);}
    /** Position-authorized attachments/regions do not require a tracked caster entity beside them. */
    public static boolean survivesOwner(AbilityVfxPayload p,boolean present,boolean alive){return present?alive:stationary(p);}
    public static boolean replaces(AbilityVfxPayload a,AbilityVfxPayload b){
        return a.theme()==THEME&&b.theme()==THEME&&a.owner()==b.owner()&&a.variant()==b.variant()&&a.kind()==b.kind()
                &&((a.kind()==WALL&&Math.abs(a.radius()-b.radius())<.05)||a.kind()==CHARGE||a.kind()==BEAM||a.kind()==SEAL||a.kind()==SHIELD&&a.anchor()==b.anchor());
    }
    public static boolean usesModel(AbilityVfxPayload p){return p.theme()==THEME&&(p.kind()==WALL||p.kind()==ARC||p.kind()==CHARGE&&p.variant()==2||isPreviewModel(p));}
    public static boolean isPreviewModel(AbilityVfxPayload p){return p.theme()==THEME&&p.personal()&&p.variant()==BARRICADE_VARIANT&&(p.kind()==RETICLE||p.kind()==INVALID);}
    public static void barricade(Cast c,Vec3 groundCenter,Vec3 normal,int hitsTaken){
        barricade(c, groundCenter, normal, hitsTaken, TacticalAnchor.anchorState(c.player));
    }
    public static void barricade(Cast c,Vec3 groundCenter,Vec3 normal,int hitsTaken,int anchorState){
        int encoded = Math.clamp(hitsTaken, 0, 3) + Math.clamp(anchorState, 0, 2) * 10;
        world(c,BARRICADE_VARIANT,WALL,groundCenter,groundCenter.add(normal),RivetBarricades.HALF_WIDTH,encoded,6);
    }
    public static void barricadeClear(Cast c){
        var p=new AbilityVfxPayload(c.player.getId(),-1,THEME,BARRICADE_VARIANT,CANCEL,Vec3.ZERO,Vec3.ZERO,0,1,1,c.wallTime(),false);
        for(var viewer:c.player.level().players())Packets.sendToPlayer(viewer,p);
    }
    public static void barricadeRemoved(Cast c,Vec3 center,Vec3 normal,RivetBarricades.RemovalReason reason){
        int stage = switch (reason) {
            case EXPIRED -> BARRICADE_EXPIRE;
            case REPLACED, RECLAIMED, CLEARED -> BARRICADE_RETRACT;
            case ENEMY_BROKEN -> BARRICADE_BREAK;
            case BREACH_SHATTERED -> BARRICADE_SHATTER;
        };
        if (reason == RivetBarricades.RemovalReason.BREACH_SHATTERED) {
            RivetAudio.playAt(c.player, center, "barricade_shatter", 0.90f, 1.0f);
        } else if (reason == RivetBarricades.RemovalReason.ENEMY_BROKEN) {
            RivetAudio.playAt(c.player, center, "barricade_break", 0.80f, 1.0f);
        } else if (reason == RivetBarricades.RemovalReason.EXPIRED) {
            RivetAudio.playAt(c.player, center, "mech_valve", 0.50f, 0.95f);
        } else {
            RivetAudio.playAt(c.player, center, "anchor_reclaim", 0.55f, 1.0f);
        }
        action(c, BURST, center, center.add(normal), reason == RivetBarricades.RemovalReason.BREACH_SHATTERED ? 1.45 : 1.1,
                stage, reason == RivetBarricades.RemovalReason.BREACH_SHATTERED ? 14 : 9);
    }
    public static void barricadeShatter(Cast c,Vec3 center,Vec3 normal){
        barricadeRemoved(c, center, normal, RivetBarricades.RemovalReason.BREACH_SHATTERED);
    }
    public static void shockwave(Cast c,Vec3 center,double radius,boolean doubled){
        if (!doubled) RivetAudio.playAt(c.player,center,"anchor_hit");
        world(c,SHOCKWAVE_VARIANT,SEAL,center.add(0,.08,0),center.add(0,1,0),radius,doubled?1:0,10);
    }
    private static void world(Cast c,int kind,Vec3 from,Vec3 to,double radius,double stage,int life){
        world(c,c.skill.index(),kind,from,to,radius,stage,life);
    }
    private static void world(Cast c,int variant,int kind,Vec3 from,Vec3 to,double radius,double stage,int life){
        var p=new AbilityVfxPayload(c.player.getId(),-1,THEME,variant,kind,from,to,(float)radius,(float)stage,life,c.wallTime(),false);
        if(!p.valid())return;
        for(var viewer:c.player.level().players())if(viewer.position().distanceToSqr(from)<=Math.pow(64+radius,2)
                &&(viewer==c.player||VisionSystem.canSeePosition(viewer,from)))Packets.sendToPlayer(viewer,p);
    }
    private static void action(Cast c,int kind,Vec3 from,Vec3 to,double radius,double stage,int life){AbilityVisuals.emit(c,kind,from,to,radius,stage,life,false);}
    private static final int BASIC_CONTACT=6;
    public static boolean basicContact(AbilityVfxPayload p) {
        return p.theme()==THEME && p.personal() && p.kind()==BURST && p.angle()==BASIC_CONTACT
                && p.variant()<=TOWER && p.anchor()==-1 && p.radius()==0 && p.valid();
    }
    public static boolean ownerContact(AbilityVfxPayload p, int localId) {
        return p.owner()==localId && basicContact(p);
    }
    public static final int HERO=0, ARMOR=1, PARRY=2, MINION=3, TOWER=4;
    public static void basicContact(ServerPlayer p, LivingEntity target, int surface) {
        if (!AbilityRuntime.valid(p) || !com.myriad.combat.SkillTargets.hostile(p,target)) return;
        if (!"rivet".equals(com.myriad.player.PlayerDataProvider.get(p).getCharacterId())) return;
        if (surface==HERO && target instanceof com.myriad.game.lane.DefenseTowerEntity) surface=TOWER;
        if (surface==HERO && target instanceof com.myriad.game.lane.LaneMinionEntity) surface=MINION;
        var at=p.position();
        com.myriad.network.Packets.sendToPlayer(p,new AbilityVfxPayload(p.getId(),-1,THEME,surface,BURST,
                at,at,0,BASIC_CONTACT,3,p.level().getGameTime(),true));
    }
    public static void hammerCharge(Cast c, float progress) {
        action(c, CHARGE, c.player.position(), c.player.position().add(c.forward(3.0 + 0.5 * progress)),
                3.0 + 0.5 * progress, progress, 3);
    }
    public static void hammerWindup(Cast c){
        RivetAudio.play(c.player,"hammer_lift");
        c.whileActive(2400,age->{if(!AbilityRuntime.preparingSkill(c.player).equals(c.skill.getId()))return false;
            if(age%2==0)action(c,CHARGE,c.player.position(),c.player.position().add(c.forward(3)),3,c.windupProgress(),3);return true;});
    }
    public static void hammer(Cast c,boolean inertia,double range){
        RivetAudio.play(c.player, inertia ? "swing_heavy" : "hammer_swing");
        action(c,ARC,c.player.position(),c.player.position().add(c.forward(range)),range,inertia?111:110,7);
    }
    public static void anchor(Cast c,Vec3 point,Vec3 normal,boolean ready){
        anchor(c, point, normal, ready ? 1 : 0);
    }
    public static void anchor(Cast c,Vec3 point,Vec3 normal,int state){
        var memory=c.memory("anchor_visual");
        if(memory.point==null||memory.point.distanceToSqr(point)>.0001||c.now()-memory.last>8){
            RivetAudio.playAt(c.player,point,"anchor");world(c,BURST,point,point.add(normal),.55,ANCHOR_SET,10);
        }
        memory.point=point;memory.lastPosition=normal;memory.last=c.now();
        world(c,WALL,point,point.add(normal),.38,state,5);
    }
    public static void anchorInactive(ServerPlayer player){
        var skill=com.myriad.character.FirstGroupSkills.node("rivet",3);if(skill==null)return;
        var c=AbilityRuntime.context(player,skill);var memory=c.memory("anchor_visual");
        if(memory.point!=null){AbilityVisuals.cancelSkill(c);
            world(c,BURST,memory.point,memory.point.add(memory.lastPosition),.45,ANCHOR_END,7);memory.point=null;}
    }
    public static void wall(Cast c,Vec3 point,Vec3 direction,boolean anchored){
        wall(c, point, direction, anchored ? TacticalAnchor.StrikeResult.ANCHOR : TacticalAnchor.StrikeResult.NONE,
                RivetPush.WallMaterial.STONE);
    }
    public static void wall(Cast c,Vec3 point,Vec3 direction,TacticalAnchor.StrikeResult strike,RivetPush.WallMaterial material){
        RivetAudio.wallHit(c.player, point, material, strike);
        int stage = switch (strike) {
            case PERFECT -> PERFECT_ANCHOR_HIT;
            case ANCHOR -> ANCHOR_HIT;
            case NONE -> switch (material) {
                case METAL -> WALL_HIT_METAL;
                case WOOD -> WALL_HIT_WOOD;
                case DIRT -> WALL_HIT_DIRT;
                case ICE -> WALL_HIT_ICE;
                case BARRICADE -> WALL_HIT_BARRICADE;
                case STONE -> WALL_HIT;
            };
        };
        double rad = strike == TacticalAnchor.StrikeResult.PERFECT ? 1.0
                : strike == TacticalAnchor.StrikeResult.ANCHOR ? 0.9 : 0.6;
        int life = strike == TacticalAnchor.StrikeResult.NONE ? 11 : 14;
        action(c,BURST,point,point.add(direction),rad,stage,life);
    }
    static final int RAIL=17, WELD=18, CRUSH=19, RETURN=20, VENT=21, CLAMP=22;
    static void rail(Cast c, Vec3 center, Vec3 contact) {
        // Preserve both endpoints so light can follow the perimeter without another damage query.
        world(c,3,BURST,center,contact,HoldProtocol.ZONE_RADIUS,RAIL,10);
    }
    static void mechanism(Cast c, Vec3 point, Vec3 normal, int stage){
        if (stage == WELD) RivetAudio.playAt(c.player, point, "barricade_repair");
        else if (stage == CRUSH) RivetAudio.playAt(c.player, point, "strut_crush_ready");
        else if (stage == RETURN) RivetAudio.playAt(c.player, point, "mech_latch");
        world(c,3,BURST,point,point.add(normal),1,stage,10);
    }
    public static void shield(Cast c,LivingEntity target,double radius){
        RivetAudio.playAt(c.player,target.position(),"strut");
        AbilityVisuals.following(c,SHIELD,target,radius,0,12);
    }
    static Vec3 ring(TacticalAnchor.Anchor anchor) {
        double depth = anchor.barricade() ? .045 : prepareAnchorDepth();
        return anchor.point().add(anchor.normalVec().scale(depth));
    }

    public static void plunge(Cast c, Vec3 center) {
        RivetAudio.playAt(c.player, center, "plunge_land");
        world(c,5,SEAL,center.add(0,.06,0),center.add(0,1,0),ImpactHammer.PLUNGE_RADIUS,0,10);
    }

    public static void cable(Cast c,Vec3 to,double lock){
        var memory=c.memory("cable_visual");if(memory.point==null||c.now()-memory.last>8){RivetAudio.play(c.player,"cable");}memory.last=c.now();
        memory.point=to;
        action(c,BEAM,c.player.position(),to,.045,lock < 0 ? 3-lock : 0,3);
    }
    public static void cableEnd(Cast c, boolean cut){
        var memory=c.memory("cable_visual");if(memory.point==null)return;
        RivetAudio.play(c.player, cut ? "mech_valve" : "winch_release");
        action(c,BEAM,c.player.position(),memory.point,.045,cut?2:1,cut?3:6);memory.point=null;
    }
    public static void rhythmHit(Cast c,LivingEntity target){
        rhythmHit(c, target, false);
    }
    public static void rhythmHit(Cast c,LivingEntity target,boolean precision){
        RivetAudio.playAt(c.player, target.position(), precision ? "overload_precision" : "overload_hit");
        action(c,BURST,target.getBoundingBox().getCenter(),target.getBoundingBox().getCenter().add(c.forward(1)),
                precision ? 0.85 : .52, precision ? PRECISION_RHYTHM_HIT : RHYTHM_HIT, precision ? 10 : 8);
    }
    public static void field(Cast c,Vec3 center,int ticks){
        RivetAudio.playAt(c.player,center,"protocol");
        world(c,SEAL,center,center.add(0,1,0),4,0,6);
        var state=c.memory("field_visual");int token=++state.count;
        c.whileActive(ticks,age->{if(token!=state.count)return false;if(age%4==0)world(c,SEAL,center,center.add(0,1,0),4,age,6);return true;});
    }
    public static void chargeWindup(Cast c){
        RivetAudio.play(c.player,"charge");
        c.whileActive(2400,age->{if(!AbilityRuntime.preparingSkill(c.player).equals(c.skill.getId())){
                if (!c.committed()) route(c,c.forward(1),0);
                return false;
            }
            if(age%2==0)action(c,CHARGE,c.player.position(),c.player.position().add(c.forward(BreachCharge.DISTANCE)),.7,c.windupProgress(),3);return true;});
    }
    public static void route(Cast c,Vec3 heading,double left) {
        Vec3 at = c.player.position();
        if (left > .1) action(c,CHARGE,at,at.add(heading.scale(left)),.7,2,2);
        else action(c,BURST,at.add(0,.8,0),at.add(heading).add(0,.8,0),.45,VENT,6);
    }
    public static void chargeStart(Cast c){
        RivetAudio.play(c.player,"charge_release");
        final Vec3[] previous={c.player.position()};
        c.whileActive(2400,age->{if(!AbilityRuntime.moving(c.player))return false;
            chargeTrail(c,previous[0],c.player.position());previous[0]=c.player.position();return true;});
    }
    public static void chargeTrail(Cast c,Vec3 from,Vec3 to){if(from.distanceToSqr(to)>.001)action(c,TRAIL,from.add(0,.3,0),to.add(0,.3,0),.8,0,7);}
    static void clamp(Cast c,LivingEntity target,Vec3 direction){
        AbilityVisuals.following(c,BURST,target,direction,.6,CLAMP,2);
    }
    public static void chargeHit(Cast c,LivingEntity target,Vec3 direction){
        RivetAudio.playAt(c.player,target.position(),"wall_hit");
        action(c,BURST,target.position().add(0,.7,0),target.position().add(direction).add(0,.7,0),1,CHARGE_HIT,10);
    }
    private static void box(AbilityMeshBuilder g,Vec3 at,Vec3 a,Vec3 b,Vec3 n,double w,double h,double depth,int rgb,double alpha){
        Vec3 x=a.scale(w),y=b.scale(h),z=n.scale(depth);Vec3 p=at.subtract(z),q=at.add(z);
        g.quad(p.subtract(x).subtract(y),p.add(x).subtract(y),p.add(x).add(y),p.subtract(x).add(y),rgb,alpha,RIVET_STEEL);
        g.quad(q.subtract(x).subtract(y),q.subtract(x).add(y),q.add(x).add(y),q.add(x).subtract(y),rgb,alpha,RIVET_STEEL);
        g.quad(p.subtract(x).subtract(y),q.subtract(x).subtract(y),q.add(x).subtract(y),p.add(x).subtract(y),DARK,alpha,RIVET_STEEL);
        g.quad(p.subtract(x).add(y),p.add(x).add(y),q.add(x).add(y),q.subtract(x).add(y),STEEL,alpha,RIVET_STEEL);
        g.quad(p.subtract(x).subtract(y),p.subtract(x).add(y),q.subtract(x).add(y),q.subtract(x).subtract(y),DARK,alpha,RIVET_STEEL);
        g.quad(p.add(x).subtract(y),q.add(x).subtract(y),q.add(x).add(y),p.add(x).add(y),rgb,alpha,RIVET_STEEL);
    }
    private static void previewRing(AbilityMeshBuilder g,Vec3 center,double radius,double width,int color,double alpha,int segs){
        for(int i=0;i<segs;i++){
            double a0=Math.TAU*i/segs,a1=Math.TAU*(i+1)/segs;
            g.line(center.add(Math.cos(a0)*radius,0,Math.sin(a0)*radius),
                    center.add(Math.cos(a1)*radius,0,Math.sin(a1)*radius),UP,width,color,alpha);
        }
    }
    /** Four open corners read as a mechanical clamp without painting an opaque targeting disc. */
    private static void brackets(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,Vec3 normal,double radius,double arm,int color,double alpha){
        for(int x:new int[]{-1,1})for(int y:new int[]{-1,1}){
            Vec3 corner=at.add(right.scale(x*radius)).add(up.scale(y*radius));
            g.line(corner,corner.subtract(right.scale(x*arm)),normal,.035,color,alpha);
            g.line(corner,corner.subtract(up.scale(y*arm)),normal,.035,color,alpha);
        }
    }
    private static double smooth(double value){double t=Math.clamp(value,0,1);return t*t*(3-2*t);}
    public static float brightAlpha(float alpha){return (float)(1-Math.pow(1-Math.clamp(alpha,0,1),2));}
    private static Quad brighten(Quad q){
        if(q.material()==RIVET_MODEL)return q;
        int color=0;
        // Lift the luminous layers, retaining dark steel/dent contrast and the original model texture.
        double gain=q.color()==DARK?1.08:1.25;
        for(int shift:new int[]{0,8,16})color|=(int)Math.min(255,Math.round(((q.color()>>shift)&255)*gain))<<shift;
        return new Quad(q.a(),q.b(),q.c(),q.d(),color,brightAlpha(q.alpha()),q.material()==0 ? RIVET_STEEL : q.material(),q.reverseV(),q.startU(),q.endU(),q.startV(),q.endV());
    }
    /** Suppress duplicate floating hammer solid whenever the wielder's held hammer model is already rendered. */
    public static List<Quad> withoutDuplicateHammer(AbilityVfxPayload p,List<Quad> mesh){
        if(p.kind()==ARC||p.kind()==CHARGE&&p.variant()==2)return mesh.stream().filter(q->q.material()!=RIVET_MODEL).toList();
        return mesh;
    }
    /** First-person has its own gripped hammer. Keep the world arc, suppress only the duplicate solid. */
    public static List<Quad> firstPerson(AbilityVfxPayload p,List<Quad> mesh){
        mesh=withoutDuplicateHammer(p,mesh);
        if(p.kind()==SHIELD)return mesh.stream().map(q->new Quad(q.a(),q.b(),q.c(),q.d(),q.color(),q.alpha()*.32f,
                q.material(),q.reverseV(),q.startU(),q.endU(),q.startV(),q.endV())).toList();
        return mesh;
    }
    /** One piston seats on the front of the hit target. The jaws recoil out of phase. */
    private static void hammerContact(AbilityMeshBuilder g,Vec3 at,Vec3 d,Vec3 s,Vec3 up,boolean far) {
        double t=g.progress, spread=1-Math.pow(1-t,3);
        Vec3 face=at.subtract(d.scale(.36+.11*(1-spread)));
        double radius=.23+.29*spread;
        g.plane(face,s,up,radius,radius,RIVET_HD_COMPRESSION,HOT_WHITE,.98*(1-t));
        g.plane(face.subtract(d.scale(.022)),s,up,radius*.8,radius*.8,RIVET_COIL,AMBER,.92);
        if(far)return;
        for(int i=0;i<4;i++) {
            double a=Math.PI*(.25+i*.5);
            Vec3 radial=s.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
            Vec3 tangent=d.cross(radial);
            Vec3 jaw=face.add(radial.scale(radius*(.89+.32*t))).add(d.scale((i%2==0?.11:-.11)*spread));
            g.plane(jaw,radial,tangent,.18,.098,RIVET_ARC,HOT_WHITE,.97);
            g.plane(jaw.subtract(d.scale(.016)),radial,tangent,.17,.056,RIVET_HD_FRICTION,CYAN,.96*(1-t));
            if(!g.reduced){
                Vec3 chip=jaw.add(radial.scale(.17*spread)).add(tangent.scale(.06)).add(0,-.25*t*t,0);
                g.plane(chip,radial.add(d.scale(.45)),tangent,.24,.12,RIVET_HD_FRICTION,AMBER,.97);
                g.line(chip,chip.add(radial.scale(.15*(1-t))),d,.025,HOT_WHITE,.91);
            }
        }
    }

    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced){
        return build(p, age, reduced, reduced ? LodTier.MID : LodTier.NEAR);
    }
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced,LodTier lod){
        if(!p.valid()||age<0||age>=p.life())return List.of();
        LodTier tier = lod == null ? (reduced ? LodTier.MID : LodTier.NEAR) : lod;
        boolean useLod = reduced || tier != LodTier.NEAR;
        boolean far = tier == LodTier.FAR;
        boolean debris = !useLod && !far;
        var g=new AbilityMeshBuilder(p,age,useLod);var solids=new ArrayList<Quad>();
        Vec3 at=p.from(),end=p.to(),d=direction(at,end),s=side(d),v=s.cross(d).normalize();double t=g.progress;
        switch(p.kind()){
            case WALL->{
                if(p.radius()>1.0f){
                    int encoded=(int)p.angle();
                    int hits=encoded%10;
                    int anchorState=encoded>=10?encoded/10:1;
                    String model=useLod?"barricade_lod":"barricade";
                    Vec3 rightAxis=d.cross(UP);
                    if(rightAxis.lengthSqr()<1e-6)rightAxis=s; else rightAxis=rightAxis.normalize();
                    double scale=2.8;
                    Vec3 tip=at.add(0,Geometry.MODELS.tipOffset(model,scale),0);
                    Geometry.MODELS.appendOriented(solids,model,tip,UP,rightAxis,scale,RIVET_MODEL,1);
                    double hw=p.radius(),hh=RivetBarricades.HEIGHT*.5,hd=RivetBarricades.HALF_DEPTH;
                    Vec3 mid=at.add(0,hh,0);
                    // Three top status lights: 3 white (intact), 2 amber (damaged), 1 pulsing red (critical)
                    int remaining=Math.clamp(3-hits,1,3);
                    int lampColor=hits==0?HOT_WHITE:hits==1?AMBER:ALERT_RED;
                    double lampAlpha=hits>=2?.65+.30*Math.sin((p.started()+age)*.45):.92;
                    for(int i=0;i<remaining;i++){
                        double ox=(i-1)*0.95;
                        Vec3 lp=at.add(rightAxis.scale(ox)).add(0,RivetBarricades.HEIGHT+.09,0);
                        g.plane(lp,rightAxis,d,.22,.14,RIVET_ARC,lampColor,lampAlpha);
                    }
                    // Built-in central front anchor socket status indicator (ready / recovery / tow-latched)
                    Vec3 socketCenter=at.add(0,1.15,0).add(d.scale(hd+.08));
                    boolean latched=anchorState>=2,ready=anchorState==1;
                    int aColor=latched?HOT_WHITE:(ready?CYAN:AMBER);
                    brackets(g,socketCenter,rightAxis,UP,d,latched?.20:.30,.09,aColor,.90);
                    if(latched){
                        g.plane(socketCenter,rightAxis,UP,.19,.19,RIVET_COIL,CYAN,.95);
                    }else if(!ready){
                        double spin=(p.started()+age)*.09;
                        Vec3 lug=socketCenter.add(rightAxis.scale(Math.cos(spin)*.30)).add(0,Math.sin(spin)*.30,0);
                        g.plane(lug,rightAxis,UP,.035,.035,RIVET_ARC,AMBER,.92);
                    }else for(int i=0;i<4;i++){
                        double a=i*Math.PI/2;
                        Vec3 lug=socketCenter.add(rightAxis.scale(Math.cos(a)*.29)).add(0,Math.sin(a)*.29,0);
                        g.plane(lug,rightAxis,UP,.025,.025,RIVET_ARC,CYAN,.88);
                    }
                    // Damage visual cue overlay: dent/crack at hits>=1, heavy sparks & red alert brackets at hits>=2
                    if(hits>=1){
                        g.plane(mid.add(d.scale(hd+.03)),rightAxis,UP,hw*.85,hh*.75,RIVET_HD_FRICTION,hits>=2?ALERT_RED:AMBER,hits>=2?.62:.38);
                    }
                    brackets(g,mid.add(d.scale(hd+.05)),rightAxis,UP,d,hw*.88,.24,hits==0?CYAN:hits==1?AMBER:ALERT_RED,.88);
                    if(debris&&hits>=2)g.sparks(mid.add(d.scale(hd+.06)),.42,ALERT_RED);
                    break;
                }
                // Mesh +Y is the wall-normal. The back plate sits beyond the real wall face.
                String model=useLod?"anchor_lod":"anchor";double tip=Geometry.MODELS.tipOffset(model,1.2)+.015;
                Geometry.MODELS.append(solids,model,at.add(d.scale(tip)),d,1.2,RIVET_MODEL,1);
                Vec3 center=at.add(d.scale(tip+.03));
                int anchorState=(int)p.angle();
                boolean latched=anchorState>=2;
                boolean ready=anchorState==1;
                int color=latched?HOT_WHITE:(ready?CYAN:AMBER);
                double pulse=.68+.16*Math.sin((p.started()+age)*.12);
                double bracketRadius=latched?.22:.35;
                brackets(g,center,s,v,d,bracketRadius,.11,color,ready||latched?.92:pulse*.55);
                g.plane(center.add(v.scale(.12)),s,v,.10,.025,RIVET_HD_FRICTION,latched?CYAN:color,.88);
                if(latched){
                    // Contracted tow-latch ring + central magnetic cyan lock pulse.
                    g.plane(center,s,v,.20,.20,RIVET_COIL,CYAN,.95);
                    g.plane(center,s,v,.09,.09,RIVET_ARC,HOT_WHITE,.95);
                }else if(!ready){
                    // One amber moving lug denotes recovery; ready has four stationary cyan lugs.
                    double spin=(p.started()+age)*.09;
                    Vec3 lug=center.add(s.scale(Math.cos(spin)*.36)).add(v.scale(Math.sin(spin)*.36));
                    g.plane(lug,s,v,.035,.035,RIVET_ARC,AMBER,.9);
                }else for(int i=0;i<4;i++){
                    double a=i*Math.PI/2;Vec3 lug=center.add(s.scale(Math.cos(a)*.35)).add(v.scale(Math.sin(a)*.35));
                    g.plane(lug,s,v,.025,.025,RIVET_ARC,CYAN,.85);
                }
            }
            case CHARGE->{
                if(p.variant()==2){
                    double lift=smooth(p.angle());Vec3 head=at.add(d.scale(.55-.22*lift)).add(s.scale(-.64)).add(0,1.75+.30*lift,0);
                    double ready=-Math.toRadians(ImpactHammer.ARC_DEGREES / 2.0);Vec3 hammerX=d.scale(Math.sin(ready)).subtract(s.scale(Math.cos(ready)));
                    Geometry.MODELS.appendOriented(solids,useLod?"hammer_lod":"hammer",head,UP,hammerX,1.45,RIVET_MODEL,1);
                    g.plane(head.add(d.scale(.025)),s,UP,.28,.13,RIVET_FLUX,AMBER,.35+.35*lift);
                    // Short piston compression lines hug the head, rather than covering the full melee arc.
                    for(int i=0;i<3;i++){
                        Vec3 c=head.add(s.scale((i-1)*.16)).add(d.scale(.10));
                        g.line(c.add(0,-.12-.13*(1-lift),0),c.add(0,-.08,0),d,.025,CYAN,.4+.45*lift);
                    }
                    g.line(at.add(0,.06,0).add(d.scale(.45)),end.add(0,.06,0),UP,.025,AMBER,.38);
                }else{
                    double length=at.distanceTo(end);
                    double progress=smooth(p.angle());
                    for(int sign:new int[]{-1,1}){
                        Vec3 edge=at.add(s.scale(sign*.7)).add(0,.05,0);
                        g.line(edge,edge.add(d.scale(length)),UP,.065,DARK,.9);
                        for(double z=0;z<length;z+=.65)
                            g.line(edge.add(d.scale(z)),edge.add(d.scale(Math.min(z+.36,length))),UP,.055,AMBER,.95);
                    }
                    for(int i=0;i<(useLod?3:5);i++){
                        Vec3 c=at.add(d.scale(.7+i*(length-.7)/5)).add(0,.055,0);double alpha=.25+.6*Math.clamp(progress*5-i,0,1);
                        g.line(c.subtract(s.scale(.42)),c.add(d.scale(.22)),UP,.045,AMBER,alpha);
                        g.line(c.add(s.scale(.42)),c.add(d.scale(.22)),UP,.045,AMBER,alpha);
                    }
                    brackets(g,at.add(d.scale(.55)).add(0,.72,0),s,UP,d,.48-.08*progress,.17,AMBER,.45+.4*progress);
                    g.plane(at.add(d.scale(.58)).add(0,.72,0),s,UP,.38,.25,RIVET_FLUX,STEEL,.24+.2*progress);
                    if(debris)g.sparks(at.add(s.scale(.5)).add(0,.15,0),.28,AMBER);
                }
            }
            case ARC->{
                double sweep=smooth(t/.62),half=Math.toRadians(ImpactHammer.ARC_DEGREES / 2.0),angle=-half+2*half*sweep;
                Vec3 f=d.scale(Math.cos(angle)).add(s.scale(Math.sin(angle))),head=at.add(f.scale(2.35)).add(0,1.28-.16*sweep,0);
                Vec3 hammerX=d.scale(Math.sin(angle)).subtract(s.scale(Math.cos(angle)));
                Geometry.MODELS.appendOriented(solids,useLod?"hammer_lod":"hammer",head,UP,hammerX,1.5,RIVET_MODEL,(float)(1-.32*smooth((t-.65)/.35)));
                // A short, moving three-band wake follows the actual head; it never fills the whole cone.
                int steps=far?3:useLod?4:6;double tail=Math.max(-half,angle-.70);
                for(int i=0;i<steps;i++){
                    double a=tail+(angle-tail)*i/steps,b=tail+(angle-tail)*(i+1)/steps;
                    Vec3 fa=d.scale(Math.cos(a)).add(s.scale(Math.sin(a))),fb=d.scale(Math.cos(b)).add(s.scale(Math.sin(b)));
                    Vec3 ca=at.add(fa.scale(2.35)).add(0,.95,0),cb=at.add(fb.scale(2.35)).add(0,.95,0);
                    double opacity=(.2+.7*(i+1.0)/steps)*(1-.7*t);
                    g.quad(ca.add(0,-.05,0),cb.add(0,-.05,0),cb.add(0,.14,0),ca.add(0,.14,0),DARK,opacity,RIVET_STEEL);
                    g.quad(ca,cb,cb.add(0,.07,0),ca.add(0,.07,0),p.angle()==111?ORANGE:CYAN,opacity,RIVET_HD_FRICTION);
                    g.line(ca.add(0,.07,0),cb.add(0,.07,0),UP,.025,p.angle()==111?HOT_WHITE:STEEL,opacity);
                }
                if(debris&&age>1&&age<5)g.sparks(head.add(0,-.1,0),.35,AMBER);
            }
            case BEAM->{
                boolean released=p.angle()==1 || p.angle()==2;
                double lock=Math.clamp(p.angle()-3,0,1);
                double retract=released?smooth(t):0;
                Vec3 start=at,stop=end.lerp(at,Math.max(retract*.96,lock*.85));
                double alpha=released?1-t:.95;
                // Double-sided hex rod + two strands use 16 quads per segment. Reserve the latch.
                int steps=far?1:useLod?2:Math.clamp((int)(start.distanceTo(stop)*3),6,10);
                Vec3 prev=start, strand=start;
                for(int i=1;i<=steps;i++){
                    double u=i/(double)steps, phase=u*steps*1.6;
                    Vec3 core=start.lerp(stop,u).add(0,-4*u*(1-u)*(.18*lock+.12*retract),0);
                    g.rod(prev,core,useLod?.035:.021,STEEL,DARK,DARK,alpha);
                    Vec3 twist=core.add(s.scale(.027*Math.cos(phase))).add(v.scale(.027*Math.sin(phase)));
                    if(debris)g.line(strand,twist,v,.014,AMBER,.88*alpha);
                    g.line(prev.add(v.scale(.022)),core.add(v.scale(.022)),s,.014,CYAN,alpha);
                    prev=core;
                    strand=twist;
                }
                if(!released){
                    double phase=((p.started()+age)*.11)%1;Vec3 pulse=start.lerp(stop,1-phase);
                    g.plane(pulse,s,v,.065,.065,RIVET_ARC,CYAN,.8);
                    brackets(g,stop.subtract(d.scale(.025)),s,v,d,.15,.06,CYAN,.65);
                }else{
                    g.plane(stop,s,v,.13+.09*t,.13+.09*t,RIVET_HD_COMPRESSION,AMBER,.65*(1-t));
                    if(debris&&age<3)g.sparks(end,.25,AMBER);
                }
            }
            case SHIELD->{
                double radius=p.radius();
                boolean station=p.variant()==0,protocol=p.variant()==6;
                boolean module=p.variant()==4 && radius<.5;
                int code=(int)p.angle(), stage=code==0?4:code%50/10, level=code==0?4:code%10;
                int panels=station?6:module?1:4;
                if(station && code>0){
                    int tint=level==0?DARK:level==1?ALERT_RED:CYAN;
                    g.ring(at.add(0,.08,0),radius,.025,tint,.75);
                    for(int i=0;i<6;i++){
                        double a=i*Math.PI/3;
                        Vec3 f=new Vec3(Math.cos(a),0,Math.sin(a)),right=side(f);
                        Vec3 foot=at.add(f.scale(radius)).add(0,.1,0);
                        g.line(at.add(0,.4,0),foot,UP,.017,AMBER,.65);
                        if(stage<2)continue;
                        box(g,foot,right,UP,f,.12,.08,.06,STEEL,.8);
                        if(stage<3)continue;
                        Vec3 plate=foot.add(0,.75,0);
                        if(stage==4 && level==2 && i%3==0){
                            plate=plate.add(f.scale(.15)).add(0,-.35,0);
                            if(debris)g.sparks(plate,.1,CYAN);
                        }
                        box(g,plate,right,UP,f,.23,.33,.035,level==0&&stage==4?DARK:STEEL,.65);
                        Vec3 face=plate.add(f.scale(.045));
                        if(stage==4){
                            g.line(face.add(right.scale(-.19)),face.add(right.scale(.19)),UP,.04,tint,.95);
                            if(level<4 && level>0)g.line(face.add(0,.3,0),face.add(right.scale(.16)).add(0,-.2,0),right,.022,DARK,.95);
                        }
                        if(code>=50)box(g,plate.add(f.scale(.09)).add(0,.46,0),right,UP,f,.21,.10,.15,AMBER,.9);
                    }
                    break;
                }
                double deployment=smooth(age/3),opacity=1-smooth((t-.65)/.35);
                for(int i=0;i<(useLod?Math.min(3,panels):panels);i++){
                    double a=i*Math.PI*2/panels;Vec3 f=new Vec3(Math.cos(a),0,Math.sin(a)),right=side(f);
                    double rebound=p.variant()==4?.08*Math.sin(age*1.5)*Math.exp(-age*.3):0;
                    Vec3 c=at.add(f.scale(radius*(1.18-.18*deployment)+rebound)).add(0,station?.52:.8,0);
                    if(module){
                        box(g,c,right,UP,f,.12,.09,.05,STEEL,.8*opacity);
                        g.plane(c.add(f.scale(.06)),right,UP,.06,.04,RIVET_ARC,CYAN,opacity);
                        continue;
                    }
                    box(g,c,right,UP,f,station?.18:.26,station?.25:.42,.025,STEEL,.34*opacity);
                    // Mechanical braces stay separate from the translucent shield pane.
                    g.line(c.add(right.scale(-.23)).add(0,-.28,0),c.add(right.scale(.23)).add(0,.28,0),f,.032,AMBER,.8*opacity);
                    g.plane(c.add(f.scale(.03)),right,UP,.28,station?.29:.46,RIVET_GUARD,protocol?AMBER:CYAN,.47*opacity);
                }
                g.ring(at.add(0,.05,0),radius,.035,protocol?CYAN:AMBER,.55*opacity);
            }
            case SEAL->{
                if(p.variant()==5){
                    double radius=p.radius()*smooth(t);
                    g.ring(at,radius,.075,AMBER,1-t);
                    if(debris)for(int i=0;i<12;i++){
                        Vec3 chip=at.add(Math.sin(i*2.4)*radius,.42*Math.sin(t*Math.PI),Math.cos(i*2.4)*radius);
                        box(g,chip,X,UP,Z,.065,.045,.075,DIRT_TAN,1-t);
                    }
                    break;
                }
                if(p.variant()!=6){
                    boolean doubled=p.angle()>0;
                    double radius=p.radius()*(.35+.75*smooth(t)),opacity=1-t;
                    g.ring(at,radius,doubled?.085:.055,doubled?AMBER:CYAN,.92*opacity);
                    g.ring(at.add(0,.12,0),radius*.72,.04,STEEL,.75*opacity);
                    if(debris)g.sparks(at.add(0,.2,0),radius*.45,doubled?AMBER:CYAN);
                    break;
                }
                // Anchor-relative spherical safety boundary, exactly matching the four-block region.
                double elapsed=p.angle()+age,opacity=Math.min(1,Math.max(0,(120-elapsed)/20));
                double radius=p.radius(),deploy=smooth(elapsed/12);
                boolean warning=elapsed>=80,finalSecond=elapsed>=100;
                // Final second lowers the main ring/arc cue and folds outer nodes inward and down to expiry.
                double hint=finalSecond?.5:1;
                double fold=finalSecond?smooth((elapsed-100)/20):0;
                int signal=warning?ALERT_RED:AMBER;
                g.ring(at,radius,.035,signal,.68*opacity*hint);
                int arcSegs=far?6:useLod?8:12;
                double arcRadius=radius*(1-.12*fold),arcHeightScale=1-.28*fold;
                for(Vec3 axis:new Vec3[]{X,Z})for(int segment=0;segment<arcSegs;segment++){
                    double a=segment*Math.PI*2/arcSegs,b=(segment+1)*Math.PI*2/arcSegs;
                    Vec3 x=at.add(axis.scale(arcRadius*Math.cos(a))).add(UP.scale(arcRadius*Math.sin(a)*arcHeightScale));
                    Vec3 y=at.add(axis.scale(arcRadius*Math.cos(b))).add(UP.scale(arcRadius*Math.sin(b)*arcHeightScale));
                    g.line(x,x.lerp(y,.7),axis.cross(UP),.024,CYAN,.38*opacity*deploy*hint);
                }
                int nodeStep=far?2:1,drawnNodes=8/nodeStep;
                int wave=warning?Math.floorMod((int)Math.floor((elapsed-80)/(20.0/drawnNodes)),drawnNodes):-1;
                for(int i=0;i<8;i+=nodeStep){
                    boolean flashing=warning&&wave==i/nodeStep;
                    double a=i*Math.PI/4;Vec3 f=new Vec3(Math.cos(a),0,Math.sin(a)),right=side(f);
                    double nodeRadius=(radius-.1)*(1-.25*fold),nodeY=-.4*(1-opacity)-.9*fold;
                    Vec3 node=at.add(f.scale(nodeRadius)).add(0,nodeY,0);
                    g.line(node.add(right.scale(-.85)).add(0,.16*deploy*(1-.5*fold),0),
                            node.add(right.scale(.85)).add(0,.16*deploy*(1-.5*fold),0),UP,.06,flashing?HOT_WHITE:signal,
                            (flashing?1:warning?.42:.85)*opacity*deploy);
                    if(!far)box(g,node.add(0,.10+.10*deploy*(1-fold),0),right,UP,f,.12,.18*(1-.45*fold),.05,
                            AMBER,(flashing?1:.8)*opacity);
                    Vec3 lamp=node.add(0,.35*(1-.45*fold),0);
                    g.plane(lamp,right,UP,flashing?.07:.045,flashing?.14:.10,RIVET_ARC,flashing?HOT_WHITE:CYAN,
                            (flashing?1:warning?.45:.8)*opacity);
                    g.line(node.add(right.scale(-.27)),node.add(right.scale(.27)),UP,.035,flashing?HOT_WHITE:STEEL,
                            (flashing?1:.7)*opacity);
                }
                // A single expanding commissioning wave; refreshes continue the original field age.
                if(elapsed<10)g.ring(at.add(0,.015,0),radius*deploy,.045,CYAN,.48*(1-elapsed/10));
            }
            case TRAIL->{
                // Two floor-skimming skid rails leave the centre and crosshair clear.
                for(int sign:new int[]{-1,1}){
                    Vec3 offset=s.scale(sign*.38);
                    g.trail(at.add(offset),end.add(offset),.065,RIVET_HD_FRICTION,AMBER,.75*(1-t));
                    g.line(at.add(offset).add(0,.02,0),end.add(offset).add(0,.02,0),UP,.028,STEEL,.65*(1-t));
                }
                if(debris)g.sparks(end,.23,AMBER);
            }
            case BURST->{
                int stage=(int)p.angle();double fade=1-t;
                if(p.variant()==0 && stage==0 && p.life()==7) {
                    hammerContact(g,at,d,s,v,far);
                }else if(stage==RAIL){
                    double lift=smooth(age/2)*(1-smooth((t-.6)/.4));
                    Vec3 normal=end.subtract(at).multiply(1,0,1).normalize(), tangent=side(normal);
                    Vec3 mid=end.add(0,lift-1,0);
                    box(g,mid,tangent,UP,normal,.75,.72,.08,STEEL,.9*lift);
                    for(int i=-1;i<=1;i++)g.line(mid.add(tangent.scale(-.6)).add(0,.35*i,0),
                            mid.add(tangent.scale(.6)).add(0,.35*i,0),UP,.05,AMBER,lift);
                    if(!far)for(int i=0;i<8;i++){
                        Vec3 radial=new Vec3(Math.cos(i*Math.PI/4),0,Math.sin(i*Math.PI/4));
                        double phase=Math.acos(Math.clamp(normal.dot(radial),-1,1))/Math.PI;
                        double pulse=Math.max(0,1-Math.abs(phase-t*1.3)*4);
                        if(pulse>0)g.plane(at.add(radial.scale(3.9)).add(0,.35,0),side(radial),UP,
                                .14,.24,RIVET_ARC,HOT_WHITE,pulse);
                    }
                }else if(stage==WELD || stage==CRUSH){
                    if(debris)g.sparks(at,.7,stage==WELD?ORANGE:CYAN);
                    g.plane(at,s,v,.5*fade,.5*fade,RIVET_HD_COMPRESSION,HOT_WHITE,fade);
                }else if(stage==RETURN){
                    g.line(at,at.lerp(end,1-t),s,.045,CYAN,fade);
                    if(debris)g.sparks(at.lerp(end,1-t),.18,HOT_WHITE);
                }else if(stage==ANCHOR_SET||stage==ANCHOR_END){
                    double r=stage==ANCHOR_SET?.7-.33*smooth(t):.35+.25*t;
                    brackets(g,at.add(d.scale(.41)),s,v,d,r,.15,stage==ANCHOR_SET?CYAN:AMBER,.85*fade);
                    if(age<4)g.plane(at.add(d.scale(.43)),s,v,.20+.2*t,.20+.2*t,RIVET_HD_COMPRESSION,STEEL,.65*fade);
                }else if(stage==PERFECT_ANCHOR_HIT){
                    // White-cyan double ring + radial steel lock spikes + intense central piston flash.
                    double spread=.40+.75*smooth(t);
                    g.plane(at.subtract(d.scale(.03)),s,v,spread*.95,spread*.95,RIVET_COIL,CYAN,.95*fade);
                    g.plane(at.subtract(d.scale(.06)),s,v,spread*.62,spread*.62,RIVET_COIL,HOT_WHITE,.98*fade);
                    brackets(g,at.subtract(d.scale(.08)),s,v,d,.95-.48*smooth(t),.24,HOT_WHITE,.95*fade);
                    int n=useLod?4:8;
                    for(int i=0;i<n;i++){
                        double a=i*Math.PI*2/n;Vec3 f=s.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
                        g.line(at.add(f.scale(.15)).subtract(d.scale(.10)),at.add(f.scale(.58+.25*t)).subtract(d.scale(.10)),d,.038,i%2==0?HOT_WHITE:CYAN,.92*fade);
                    }
                    if(debris&&age<7)g.sparks(at.subtract(d.scale(.12)),.75,CYAN);
                }else if(stage==PRECISION_RHYTHM_HIT){
                    // Orange-white double ring for Precision Breach empowered basic + 2-block pressure wave.
                    double spread=.55+1.35*smooth(t);
                    g.ring(at.add(0,-.4,0),spread,.075,ORANGE,.95*fade);
                    g.ring(at.add(0,-.32,0),spread*.65,.055,HOT_WHITE,.95*fade);
                    g.plane(at.subtract(d.scale(.04)),s,v,.45+.35*t,.45+.35*t,RIVET_HD_COMPRESSION,ORANGE,.92*fade);
                    if(debris&&age<6)g.sparks(at,.65,HOT_WHITE);
                }else if(stage==BARRICADE_EXPIRE){
                    // Folding downward collapse.
                    double drop=smooth(t)*.95;
                    if(!far)box(g,at.add(0,-drop,0),s,UP,d,1.35*(1-.2*t),.45*(1-.4*t),.22,STEEL,.72*fade);
                    brackets(g,at.add(0,-drop*.5,0),s,UP,d,1.1*(1-.3*t),.18,DARK,.75*fade);
                }else if(stage==BARRICADE_RETRACT){
                    // Compact cyan-steel retraction on replacement or reclaim.
                    double shrink=1-.65*smooth(t);
                    brackets(g,at,s,UP,d,1.25*shrink,.22,CYAN,.88*fade);
                    g.plane(at,s,UP,.95*shrink,.75*shrink,RIVET_HD_COMPRESSION,CYAN,.70*fade);
                }else if(stage==BARRICADE_BREAK){
                    // Structural crumble on 3rd enemy hit.
                    double spread=.45+.85*smooth(t);
                    if(!far)for(int i=-1;i<=1;i++){
                        Vec3 shard=at.add(s.scale(i*(.55+.45*t))).add(0,-.35*t*t,0).add(d.scale(.18*t));
                        box(g,shard,s,UP,d,.32,.26,.09,i==0?ALERT_RED:STEEL,.82*fade);
                    }
                    g.plane(at,s,UP,spread,spread*.7,RIVET_HD_FRICTION,AMBER,.75*fade);
                    if(debris&&age<6)g.sparks(at,.65,ALERT_RED);
                }else if(stage==CLAMP){
                    brackets(g,at.add(0,.85,0),s,UP,d,.54+.025*Math.sin(age*5),.22,AMBER,.95);
                }else if(stage==VENT){
                    if(!far)for(int sign:new int[]{-1,1})
                        g.plane(at.add(s.scale(sign*(.3+.4*t))).add(0,t*.45,0),s,UP,.16,.22,RIVET_FLUX,HOT_WHITE,fade*.6);
                }else if(stage==BARRICADE_SHATTER){
                    // High-pressure explosive burst on R-B carrying enemy through own barricade.
                    double spread=.65+1.45*smooth(t);
                    g.plane(at,s,UP,spread,spread,RIVET_COIL,CYAN,.95*fade);
                    g.plane(at.add(d.scale(.05)),s,UP,spread*.72,spread*.72,RIVET_HD_COMPRESSION,ORANGE,.95*fade);
                    g.ring(at.add(0,-.6,0),spread*1.25,.08,HOT_WHITE,.92*fade);
                    if(!far)for(int sign:new int[]{-1,1}){
                        Vec3 plate=at.add(s.scale(sign*(.65+1.2*t))).add(d.scale(.55*t)).add(0,.25*t-.35*t*t,0);
                        box(g,plate,s,UP,d,.45,.55,.10,STEEL,.88*fade);
                    }
                    if(debris){
                        for(int i=0;i<6;i++){
                            Vec3 bolt=at.add(s.scale((i-2.5)*(.25+.4*t))).add(0,2*t*(1-t),0);
                            g.rod(bolt,bolt.add(d.scale(.28)),.028,HOT_WHITE,STEEL,DARK,fade);
                        }
                        if(age<8)g.sparks(at,.95,ORANGE);
                    }
                }else if(stage==ANCHOR_HIT){
                    // Compression first, four jaws close next, then a separate cyan lock flash.
                    double close=smooth((age-1)/4),r=.92-.45*close;
                    g.plane(at.subtract(d.scale(.025)),s,v,.38+.35*t,.38+.35*t,RIVET_HD_COMPRESSION,DARK,.8*fade);
                    if(age<4)g.plane(at.subtract(d.scale(.045)),s,v,.32+.18*t,.32+.18*t,RIVET_HD_COMPRESSION,AMBER,.95*(1-age/4));
                    brackets(g,at.subtract(d.scale(.065)),s,v,d,r,.22,CYAN,.95*fade);
                    if(age>2){
                        g.plane(at.subtract(d.scale(.085)),s,v,.28,.28,RIVET_COIL,CYAN,.85*fade);
                        for(int i=0;i<4;i++){
                            double a=i*Math.PI/2;Vec3 f=s.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
                            g.line(at.add(f.scale(.12)).subtract(d.scale(.10)),at.add(f.scale(.35)).subtract(d.scale(.10)),d,.032,STEEL,.8*fade);
                        }
                    }
                    if(debris&&age<7)g.sparks(at.subtract(d.scale(.12)),.65,AMBER);
                }else{
                    boolean charge=stage==CHARGE_HIT,rhythm=stage==RHYTHM_HIT;
                    int primaryCol=switch(stage){
                        case WALL_HIT_METAL->HOT_WHITE;
                        case WALL_HIT_ICE->CYAN;
                        case WALL_HIT_WOOD->WOOD_BROWN;
                        case WALL_HIT_DIRT->DIRT_TAN;
                        case WALL_HIT_BARRICADE->ORANGE;
                        default->rhythm?ORANGE:AMBER;
                    };
                    int secondaryCol=switch(stage){
                        case WALL_HIT_METAL->ORANGE;
                        case WALL_HIT_ICE->HOT_WHITE;
                        case WALL_HIT_WOOD->AMBER;
                        case WALL_HIT_DIRT->DARK;
                        case WALL_HIT_BARRICADE->STEEL;
                        default->STEEL;
                    };
                    double spread=(charge?.50:.30)+(charge?.75:.50)*smooth(t);
                    // Dark contact dent, sharp HD compression, then hard-edged radial splinters.
                    g.plane(at.subtract(d.scale(.025)),s,v,spread*.85,spread*.85,RIVET_HD_COMPRESSION,DARK,.9*fade);
                    if(age<5)g.plane(at.subtract(d.scale(.045)),s,v,spread,spread,RIVET_HD_COMPRESSION,primaryCol,.95*fade);
                    int n=far?4:useLod?5:8;
                    for(int i=0;i<n;i++){
                        double a=i*Math.PI*2/n+.16;Vec3 f=s.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
                        Vec3 start=at.add(f.scale(spread*.40)).subtract(d.scale(.06+.10*t));
                        Vec3 stop=at.add(f.scale(spread*(1.1+.3*t))).subtract(d.scale(.06+.22*t));
                        g.line(start,stop,d,i%2==0?.04:.025,i%2==0?secondaryCol:primaryCol,.88*fade);
                    }
                    if(charge)brackets(g,at.subtract(d.scale(.08)),s,v,d,.50+.30*t,.19,AMBER,.85*fade);
                    if(debris&&age<6)g.sparks(at.subtract(d.scale(.1)),p.radius()*.65,primaryCol);
                }
            }
            case RETICLE, INVALID -> {
                if(p.variant()!=BARRICADE_VARIANT)break;
                boolean valid=p.kind()==RETICLE;
                int tint=valid?CYAN:ALERT_RED;
                boolean showStation=p.angle()>0.5f;
                if(p.radius()>1.0f){
                    String model=useLod?"barricade_lod":"barricade";
                    Vec3 rightAxis=d.cross(UP);
                    if(rightAxis.lengthSqr()<1e-6)rightAxis=s; else rightAxis=rightAxis.normalize();
                    double scale=2.8;
                    Vec3 tip=at.add(0,Geometry.MODELS.tipOffset(model,scale),0);
                    var raw=new ArrayList<Quad>();
                    Geometry.MODELS.appendOriented(raw,model,tip,UP,rightAxis,scale,RIVET_MODEL,.52f);
                    for(var q:raw){
                        solids.add(new Quad(q.a(),q.b(),q.c(),q.d(),tint,.46f,q.material(),q.reverseV(),q.startU(),q.endU(),q.startV(),q.endV()));
                    }
                    Vec3 mid=at.add(0,RivetBarricades.HEIGHT*.5,0);
                    brackets(g,mid.add(d.scale(RivetBarricades.HALF_DEPTH+.06)),rightAxis,UP,d,RivetBarricades.HALF_WIDTH*.92,.28,tint,.92);
                    Vec3 anchorFloor=at.add(d.scale(RivetBarricades.HALF_DEPTH+.035)).add(0,.06,0);
                    previewRing(g,anchorFloor,TacticalAnchor.STRIKE_RADIUS,.045,tint,.88,14);
                    if(showStation)previewRing(g,anchorFloor,4.0,.04,valid?AMBER:ALERT_RED,.65,18);
                }else{
                    String model=useLod?"anchor_lod":"anchor";
                    double tipOff=Geometry.MODELS.tipOffset(model,1.2)+.015;
                    var raw=new ArrayList<Quad>();
                    Geometry.MODELS.append(raw,model,at.add(d.scale(tipOff)),d,1.2,RIVET_MODEL,.58f);
                    for(var q:raw){
                        solids.add(new Quad(q.a(),q.b(),q.c(),q.d(),tint,.52f,q.material(),q.reverseV(),q.startU(),q.endU(),q.startV(),q.endV()));
                    }
                    brackets(g,at.add(d.scale(tipOff+.04)),s,v,d,.36,.12,tint,.92);
                    previewRing(g,at.add(0,.06,0),TacticalAnchor.STRIKE_RADIUS,.045,tint,.88,16);
                    if(showStation)previewRing(g,at.add(0,.06,0),4.0,.04,valid?AMBER:ALERT_RED,.65,24);
                }
            }
            default->{}
        }
        solids.addAll(g.result());return solids.stream().map(RivetVfx::brighten).toList();
    }
}
