package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Visual cues follow the same contacts and clipped paths used by Cendu's skills. */
public final class CenduVfx {
    public static final int THEME = 15;
    public static final int TIP = 1, BASIC = 2, LOCKED = 3, BRACED = 4, CREST_WAVE = 5;
    public static final int PERFECT=6, BASIC_TIP=7, BASIC_PERFECT=8, BASIC_SHAFT=9, PREVIEW=10,
            SHIELD_HIT=11, SHIELD_BREAK=12, EVADE=13, METAL=14, SILVER=15;
    public static boolean basic(float stage) {
        return stage==BASIC || stage==BASIC_TIP || stage==BASIC_PERFECT || stage==BASIC_SHAFT;
    }

    private CenduVfx() {}

    /** A short visible-only lease covers spectators entering range during a full crest. */
    static void crestPose(ServerPlayer player, int count) {
        Cast cast = AbilityRuntime.context(player, FirstGroupSkills.node(CenduRework.ID, 0));
        AbilityVisuals.following(cast, SEAL, player, Vec3.ZERO, 0, count, 15);
    }

    public static boolean crestPose(com.myriad.network.payload.AbilityVfxPayload p) {
        return p.theme()==THEME && p.variant()==0 && p.kind()==SEAL && p.owner()==p.anchor() && p.radius()==0;
    }

    public static final int FRACTURE=16, SPLINTER=17, SPIRAL=18;
    static void fracture(ServerPlayer owner, LivingEntity target, boolean impact) {
        var c = AbilityRuntime.context(owner, FirstGroupSkills.node(CenduRework.ID,7));
        if (impact) CenduAudio.play(owner,"fracture",.31f,false);
        AbilityVisuals.following(c, SEAL, target, target.getBbHeight(), impact ? SPLINTER : FRACTURE, impact ? 4 : 7);
    }

    static void spiral(Cast c, Vec3 point) {
        AbilityVisuals.emit(c,BEAM,c.player.getEyePosition().add(0,-.12,0),point,.16,SPIRAL,6,false);
    }

    public static final int HINT=20, RETREAT=30;
    static void retreat(Cast c, Vec3 at) {
        var p = c.player;
        Vec3 start = at.add(0, p.getEyeHeight() - .12, 0);
        Vec3 end = SpearCombat.limit(c, start, start.add(p.getLookAngle().scale(MeasureTide.RANGE)), .4, false);
        double nearest = Double.POSITIVE_INFINITY;
        for (var target : p.level().getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(start,end).inflate(.4),
                t -> c.hero(t) && c.enemy(t) && !t.isInvisibleTo(p) && p.hasLineOfSight(t)
                        && com.myriad.game.lane.VisionSystem.canSee(p,t))) {
            var hit = TideRange.surface(p,target.getBoundingBox(),start,end,.4);
            if (hit != null) nearest = Math.min(nearest, start.distanceTo(hit));
        }
        var zone = TideRange.thrust(nearest,false,CenduTideCrests.hasTipWindow(p) || CenduTideCrests.isFull(p));
        AbilityVisuals.emit(c, SEAL, at, at, 0, RETREAT + zone.ordinal(), 3, true);
    }

    public static boolean hint(com.myriad.network.payload.AbilityVfxPayload p) {
        return p.theme()==THEME && p.kind()==SEAL && p.personal() && ((p.angle()>=HINT
                && p.angle()<HINT+TideRange.Zone.values().length) || (p.angle()>=RETREAT
                && p.angle()<RETREAT+TideRange.Zone.values().length));
    }

    static void aim(ServerPlayer p) {
        if (!CenduRework.holdsSpear(p)) return;
        String preparing=AbilityRuntime.preparingSkill(p);
        var c=AbilityRuntime.context(p,FirstGroupSkills.node(CenduRework.ID,2));
        var guardNode=FirstGroupSkills.node(CenduRework.ID,4);
        var cGuard=AbilityRuntime.context(p,guardNode);
        var sideNode=FirstGroupSkills.node(CenduRework.ID,5);
        boolean q=MeasureTide.ID.equals(preparing);
        boolean side=!q && AbilityRuntime.context(p,sideNode).movingWith(sideNode);
        boolean guard=!q && !side && (guardNode.getId().equals(preparing) || cGuard.guarding());
        boolean close=!q && !side && !guard && CloseCrossing.ID.equals(preparing);
        boolean rush=!q && !side && !guard && !close && BreakTide.ID.equals(preparing);
        boolean skillMode=q || side || guard || close || rush;
        var start=p.getEyePosition().add(0,skillMode?-.12:0,0);
        var aim=q && c.memory("input").until==0 && c.memory().point!=null ? c.memory().point : p.getLookAngle();
        double probeReach=rush ? BreakTide.DASH_RANGE + BreakTide.SHOCKWAVE_RANGE + 1
                : close ? CloseCrossing.EMPOWERED_REACH + 1 : 6;
        double pad=rush ? BreakTide.SHOCKWAVE_RADIUS : guard ? BridgeGuard.HALF_WIDTH : skillMode ? .4 : 0;
        var end=SpearCombat.limit(c,start,start.add(aim.scale(probeReach)),pad,false);
        double nearest=Double.POSITIVE_INFINITY;
        for (var target:p.level().getEntitiesOfClass(LivingEntity.class,
                new net.minecraft.world.phys.AABB(start,end).inflate(Math.max(.45,pad)),
                t -> t!=p && t.isAlive() && !t.isSpectator() && !t.isInvisibleTo(p)
                        && com.myriad.game.lane.VisionSystem.canSee(p,t) && com.myriad.combat.SkillTargets.enemy(p,t))) {
            if ((q || rush) && target instanceof com.myriad.game.lane.LaneMinionEntity) continue;
            if (target instanceof net.minecraft.world.entity.player.Player hero && hero.isCreative()) continue;
            var hit=skillMode ? TideRange.surface(p,target.getBoundingBox(),start,end,pad) : TideRange.basicPoint(p,target);
            if (!skillMode && hit==null && p.hasLineOfSight(target)) {
                var far=TideRange.surface(p,target.getBoundingBox(),start,end,target.getPickRadius());
                if (far!=null && start.distanceTo(far)>TideRange.REACH && SpearCombat.blocker(p,start,far,0)==null)
                    nearest=Math.min(nearest,start.distanceTo(far));
            }
            if (hit==null || (skillMode ? SpearCombat.blocker(p,start,hit,pad)!=null
                    : !p.hasLineOfSight(target) || !TideRange.first(p,target))) continue;
            nearest=Math.min(nearest,start.distanceTo(hit));
        }
        TideRange.Zone zone;
        if (q) {
            zone=TideRange.thrust(nearest,false,CenduTideCrests.empowered(c)||CenduTideCrests.hasTipWindow(p));
        } else if (side) {
            zone=TideRange.thrust(nearest,true,false);
        } else if (guard) {
            zone=!Double.isFinite(nearest) || nearest>BridgeGuard.STRIP_FAR+1e-7 ? TideRange.Zone.MISS
                    : nearest<BridgeGuard.STRIP_NEAR-1e-7 ? TideRange.Zone.SHAFT
                    : cGuard.guarding() ? TideRange.Zone.PERFECT : TideRange.Zone.TIP;
        } else if (close) {
            boolean emp=CenduTideCrests.empowered(AbilityRuntime.context(p,FirstGroupSkills.node(CenduRework.ID,6)));
            double reach=emp ? CloseCrossing.EMPOWERED_REACH : CloseCrossing.REACH;
            zone=!Double.isFinite(nearest) || nearest>reach+1e-7 ? TideRange.Zone.MISS
                    : emp ? (Math.abs(nearest-CloseCrossing.PERFECT_TIP_LINE)<=.4 ? TideRange.Zone.PERFECT : TideRange.Zone.TIP)
                    : nearest>=CloseCrossing.EDGE-1e-7 ? TideRange.Zone.TIP : TideRange.Zone.SHAFT;
        } else if (rush) {
            boolean emp=CenduTideCrests.empowered(AbilityRuntime.context(p,FirstGroupSkills.node(CenduRework.ID,7)));
            double reach=BreakTide.DASH_RANGE + (emp ? BreakTide.SHOCKWAVE_RANGE : BreakTide.THRUST_RANGE);
            zone=!Double.isFinite(nearest) || nearest>reach+1e-7 ? TideRange.Zone.MISS
                    : nearest<=BreakTide.DASH_RANGE+BreakTide.THRUST_RANGE+1e-7
                    ? (emp ? TideRange.Zone.PERFECT : TideRange.Zone.TIP) : TideRange.Zone.TIP;
        } else {
            zone=TideRange.basic(nearest,CenduTideCrests.hasTipWindow(p));
        }
        var memory=c.memory("hint");
        double distance = Double.isFinite(nearest) ? nearest : 0;
        if (memory.count!=zone.ordinal()+1 || Math.abs(distance-memory.distance)>.08 || distance>0 && c.now()>=memory.until) {
            memory.distance=distance;
            memory.count=zone.ordinal()+1;
            memory.until=c.now()+4;
            AbilityVisuals.emit(c,SEAL,start,start,distance,HINT+zone.ordinal(),6,true);
        }
    }

    static void charge(Cast c, Vec3 aim, double size, int life) {
        CenduAudio.play(c.player,"draw",.36f,false);
        Vec3 facing = aim.normalize();
        Vec3 side = facing.cross(new Vec3(0, 1, 0)).normalize();
        double handOffset = c.player.getMainArm() == HumanoidArm.LEFT ? -.32 : .32;
        Vec3 point = c.player.getEyePosition().add(0, -.24, 0).add(facing.scale(.92)).add(side.scale(handOffset));
        AbilityVisuals.emit(c, CHARGE, point, point.add(facing), size, 0, life, false);
    }

    static void thrust(Cast c, Vec3 from, Vec3 to) {
        AbilityVisuals.emit(c, BEAM, from, to, c.skill.index() == 7 ? .24 : .16, 0, 7, false);
    }

    static void impact(Cast c, LivingEntity target, Vec3 point, boolean tip) {
        var box = target.getBoundingBox();
        Vec3 surface = new Vec3(Math.clamp(point.x, box.minX, box.maxX),
                Math.clamp(point.y, box.minY, box.maxY), Math.clamp(point.z, box.minZ, box.maxZ));
        Vec3 heading = surface.subtract(c.player.getEyePosition()).normalize();
        AbilityVisuals.emit(c, BURST, surface, surface.add(heading), tip ? .54 : .34,
                tip ? TIP : 0, tip ? 10 : 7, false);
    }

    static void refund(Cast c) {
        Vec3 at = c.player.position().add(0, .12, 0);
        AbilityVisuals.emit(c, SEAL, at, at.add(SpearCombat.aimFlat(c)), .8, 0, 9, false);
    }

    static void perfectLine(Cast c, Vec3 heading, double radius) {
        Vec3 at = c.player.position().add(0, .12, 0);
        AbilityVisuals.emit(c, SEAL, at, at.add(heading), radius, 0, 12, false);
    }

    static void crestWave(Cast c, Vec3 from, Vec3 to, double width) {
        CenduAudio.play(c.player,"wave",.58f,false);
        AbilityVisuals.emit(c, BEAM, from, to, width, CREST_WAVE, 9, false);
    }

    static void evade(Cast c, Vec3 at) {
        c.buff("g1_cendu_evade", 18);
        CenduAudio.play(c.player,"dodge",.5f,false);
        AbilityVisuals.emit(c, BURST, at, at.add(SpearCombat.aimFlat(c)), .85, EVADE, 9, false);
        SpearCombat.sound(c, net.minecraft.sounds.SoundEvents.TRIDENT_RETURN, .52f, 1.65f);
        com.myriad.player.PlayerDataProvider.syncToClient(c.player);
    }

    static void guardIntercept(Cast c, LivingEntity mover, boolean perfect) {
        CenduAudio.play(c.player,"catch",.75f,false);
        if (perfect) {
            var at = c.player.position().add(0, .18, 0);
            AbilityVisuals.emit(c, SEAL, at, at.add(c.memory().point), 1.35, PERFECT, 11, false);
        }
        var contact = mover.getBoundingBox().getCenter();
        String role = mover instanceof ServerPlayer player ? com.myriad.player.PlayerDataProvider.get(player).getCharacterId() : "";
        int style = switch (role) {
            case "rivet" -> METAL;
            case "shuo" -> SILVER;
            default -> TIP;
        };
        AbilityVisuals.emit(c, BURST, contact, contact.add(c.memory().point), .72, style, 10, false);
        refund(c);
        SpearCombat.sound(c, net.minecraft.sounds.SoundEvents.ANVIL_LAND, .35f, 1.45f);
    }

    static void shieldHit(Cast c,boolean broken) {
        CenduAudio.play(c.player,broken ? "break" : "shield",.45f,false);
        Vec3 at=c.player.position().add(0,.8,0);
        AbilityVisuals.emit(c,BURST,at,at.add(c.forward(1)),broken?.85:.35,broken?SHIELD_BREAK:SHIELD_HIT,7,false);
    }

    static void contact(Cast c,LivingEntity target,Vec3 point,TideRange.Zone zone,boolean basic) {
        TideDrill.log(c,target,point,zone,basic);
        int stage=switch(zone) {
            case PERFECT -> basic ? BASIC_PERFECT : PERFECT;
            case TIP -> basic ? BASIC_TIP : TIP;
            case SHAFT -> basic ? BASIC_SHAFT : 0;
            default -> BASIC;
        };
        boolean tip=zone==TideRange.Zone.PERFECT || zone==TideRange.Zone.TIP;
        var heading=point.subtract(c.player.getEyePosition()).normalize();
        AbilityVisuals.emit(c,BURST,point,point.add(heading),tip?.54:.32,stage,tip?10:7,false);
        CenduAudio.play(c.player,zone==TideRange.Zone.PERFECT ? "perfect" : tip ? "ring" : "wood",.52f,false);
    }
}
