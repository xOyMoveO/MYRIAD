package com.myriad.character.skills.yike;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import java.util.*;

/** Independently clocked swept flights. Every termination has one explicit outcome. */
public final class YikeProjectiles {
    public static final double HEAVY_MINIMUM_BASE_FLIGHT_TICKS = 8;
    public static final double HEAVY_BASE_SPEED = 32;
    public static final double SHELL_MUZZLE_OFFSET = .45;

    public static final int MAX_REFRACTIONS = 2;
    public static final double REFRACTED_SPEED_MULTIPLIER = 1.2;
    public static final double REFRACTED_RADIUS_BONUS = 0.5;
    public static final float FIRST_REFRACTION_DAMAGE_MULTIPLIER = 1.22f;
    public static final float SECOND_REFRACTION_DAMAGE_MULTIPLIER = 1.37f;

    private YikeProjectiles(){}
    public static void shell(Cast c,Vec3 direction,double range,double blocksPerSecond,double radius,float damage){
        shell(c, direction, range, blocksPerSecond, radius, damage, false);
    }

    public static void shell(Cast c,Vec3 direction,double range,double blocksPerSecond,double radius,float damage,boolean stanceShot){
        shell(c,direction,range,blocksPerSecond,radius,damage,stanceShot,YikeStance.mobile(c.player));
    }

    static void shell(Cast c,Vec3 direction,double range,double blocksPerSecond,double radius,float damage,
                      boolean stanceShot,boolean mobile){
        // Lock the firing mode before recoil or the last round can close the stance.
        final int originalSignal=!stanceShot?0:mobile?YikeVfx.MOBILE_SHELL:YikeVfx.FIXED_SHELL;
        final Vec3[] dir={direction.normalize()};final UUID flight=UUID.randomUUID();final int visual=c.newVisualInstance();
        final Vec3 launchEye=c.player.getEyePosition();
        final Vec3[] pos={launchEye.add(dir[0].scale(SHELL_MUZZLE_OFFSET))};final double[] distance={0};final long[] last={c.now()};
        final double baseSpeed=blocksPerSecond/20*HeroProjectileTuning.SPEED;
        final double padding=.35*HeroProjectileTuning.ENTITY_PADDING;
        final int natural=(int)Math.ceil(range/baseSpeed);
        final int[] legStartAge={0};
        final int[] refractions={0};
        final double[] curSpeed={baseSpeed};
        final double[] curRadius={radius};
        final float[] curDamage={damage};
        final Set<Integer> refractedPrisms=new HashSet<>();
        c.whileActive((MAX_REFRACTIONS+1)*HeroProjectileTuning.timeout(natural)+10,age->{
            long now=c.now();if(now<=last[0])return true;last[0]=now;
            if(age-legStartAge[0]>HeroProjectileTuning.timeout(natural)){finish(c,visual,flight);return false;}
            if (refractions[0] == 0 && distance[0] == 0) {
                var muzzle=ProjectileBasicAttack.clip(c.player,launchEye,pos[0]);
                if (muzzle.blocked()) {
                    muzzle.showWindIntercept();
                    if (!muzzle.windBlocked()) {
                        Vec3 outside=muzzle.end().subtract(dir[0].scale(.035));
                        explodeShell(c,outside,curRadius[0],curDamage[0],false,stanceShot);
                    }
                    finish(c,visual,flight);
                    return false;
                }
            }
            double remaining=range-distance[0];
            double rate=AbilityRuntime.projectileRate(c.player,flight,pos[0],now),step=Math.min(remaining,curSpeed[0]*rate);
            Vec3 from=pos[0], desired=from.add(dir[0].scale(step));
            var segment=ProjectileBasicAttack.clip(c.player,from,desired);
            Vec3 next=segment.end();
            var contact=c.player.level().getEntitiesOfClass(LivingEntity.class,new AABB(from,next).inflate(padding),t->SkillTargets.enemy(c.player,t))
                .stream().map(t->segment.contact(t.getBoundingBox(),padding,remaining))
                .flatMap(Optional::stream).min(Comparator.comparingDouble(from::distanceToSqr));
            var prismHit=refractions[0]<MAX_REFRACTIONS
                ? RefractionPrisms.findFirstFriendlyOnSegment(c.player,from,next,refractedPrisms)
                : null;
            int flightSignal=refractions[0]==0?originalSignal:refractions[0]==1?YikeVfx.SHELL_REFRACT_1:YikeVfx.SHELL_REFRACT_2;
            float flightRadius=refractions[0]==0?.14f:refractions[0]==1?.17f:.19f;
            if(prismHit!=null&&(contact.isEmpty()||prismHit.distSqr()<=from.distanceToSqr(contact.get()))){
                Vec3 hitPoint=prismHit.contact();
                YikeVfx.flight(c,from,hitPoint,flightSignal,flightRadius,visual);
                refractedPrisms.add(prismHit.prism().id());
                refractions[0]++;
                Vec3 outbound=prismHit.prism().outboundOrigin(hitPoint.y);
                Vec3 outboundDir=RefractionPrisms.computeRefractedDirection(c,prismHit.prism(),outbound,range);
                YikeVfx.event(c,"refract_burst",hitPoint,hitPoint.add(outboundDir),refractions[0]==1?.78f:1.02f,6);
                YikeAudio.play(c.player,"mark",hitPoint,refractions[0]==1?.5f:.58f,refractions[0]==1?1.24f:1.62f);
                pos[0]=outbound;
                distance[0]=0;
                legStartAge[0]=age;
                dir[0]=outboundDir;
                curSpeed[0]=baseSpeed*REFRACTED_SPEED_MULTIPLIER;
                curRadius[0]=radius+REFRACTED_RADIUS_BONUS;
                curDamage[0]=refractions[0]==1?damage*FIRST_REFRACTION_DAMAGE_MULTIPLIER:damage*SECOND_REFRACTION_DAMAGE_MULTIPLIER;
                return true;
            }
            boolean refracted = refractions[0] > 0;
            RefractionPrisms.onSkillSegment(c,from,contact.orElse(next),padding);
            Vec3 barricadeHit = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(c, from, contact.orElse(next), padding);
            if (barricadeHit != null) {
                YikeVfx.flight(c, from, barricadeHit, flightSignal, flightRadius, visual);
                explodeShell(c, barricadeHit, curRadius[0], curDamage[0], refracted, stanceShot);
                finish(c, visual, flight);
                return false;
            }
            if(contact.isPresent()){next=contact.get();YikeVfx.flight(c,from,next,flightSignal,flightRadius,visual);explodeShell(c,next,curRadius[0],curDamage[0],refracted,stanceShot);finish(c,visual,flight);return false;}
            if(segment.windBlocked()){segment.showWindIntercept();finish(c,visual,flight);YikeVfx.event(c,"dissipate",next,next,.25f,4);return false;}
            YikeVfx.flight(c,from,next,flightSignal,flightRadius,visual);distance[0]+=from.distanceTo(next);pos[0]=next;
            if(segment.blocked()){var wall=c.player.level().clip(new ClipContext(from,desired,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,c.player));
                Vec3 outside=next.add(Vec3.atLowerCornerOf(wall.getDirection().getUnitVec3i()).scale(.035));explodeShell(c,outside,curRadius[0],curDamage[0],refracted,stanceShot);finish(c,visual,flight);return false;}
            if(distance[0]+1E-7>=range){explodeShell(c,next,curRadius[0],curDamage[0],refracted,stanceShot);finish(c,visual,flight);return false;}return true;
        },()->finish(c,visual,flight));
    }
    private static double arcHeight(Vec3 begin, Vec3 end) {
        return Math.max(2,begin.subtract(end).horizontalDistance()*.18);
    }
    static Vec3 launchAim(Cast c) {
        Vec3 begin=c.player.getEyePosition().add(c.player.getLookAngle().scale(.4));
        Vec3 end=c.point.add(0,.10,0);
        return end.subtract(begin).add(0,4*arcHeight(begin,end),0).normalize();
    }
    public static double heavyFlightTicks(double horizontalDistance) {
        return Math.max(HEAVY_MINIMUM_BASE_FLIGHT_TICKS, horizontalDistance / HEAVY_BASE_SPEED * 20)
                / HeroProjectileTuning.SPEED;
    }
    public static void heavy(Cast c,Vec3 ground,float damage){
        Vec3 begin=c.player.getEyePosition().add(c.player.getLookAngle().scale(.4)),end=ground.add(0,.10,0);
        double duration=heavyFlightTicks(begin.subtract(end).horizontalDistance()),height=arcHeight(begin,end);
        UUID flight=UUID.randomUUID();int visual=c.newVisualInstance();double[] progress={0};Vec3[] pos={begin};long[] last={c.now()};
        WeaponPosePayload.play(c.player, Move.HEAVY_FIRE, 9);
        YikeAudio.play(c.player,"heavy_flight",begin,.55f,.95f);
        // Local slowing can extend flight, so the actual landing warning is refreshed along the real flight.
        c.whileActive(HeroProjectileTuning.timeout(duration)+1,age->{
            if(c.now()<=last[0])return true;last[0]=c.now();
            if(age>HeroProjectileTuning.timeout(duration)){finish(c,visual,flight);YikeVfx.cancel(c.player,6);return false;}
            progress[0]+=AbilityRuntime.projectileRate(c.player,flight,pos[0],c.now());double t=Math.min(1,progress[0]/duration);
            Vec3 next=begin.lerp(end,t).add(0,4*height*t*(1-t),0);
            var segment=ProjectileBasicAttack.clip(c.player,pos[0],next);
            if(segment.blocked()){
                segment.showWindIntercept();
                Vec3 at=segment.end();YikeVfx.event(c,"dissipate",at,at,.6f,5);finish(c,visual,flight);YikeVfx.cancel(c.player,6);return false;
            }
            YikeVfx.flight(c,pos[0],next,true,visual);YikeVfx.event(c,"heavy_warning",ground.add(0,.06,0),ground.add(0,.06,0),DistantBombardment.BLAST_RADIUS,3);pos[0]=next;
            if(t>=1){
                YikeVfx.cancel(c.player,6);
                explode(c,end,DistantBombardment.BLAST_RADIUS,damage,true);
                detonatePrismsOnHeavy(c,end,damage);
                finish(c,visual,flight);
                return false;
            }return true;
        },()->finish(c,visual,flight));
    }

    private static void detonatePrismsOnHeavy(Cast c, Vec3 end, float mainDamage) {
        double r2 = DistantBombardment.BLAST_RADIUS * DistantBombardment.BLAST_RADIUS;
        List<RefractionPrisms.Prism> hitPrisms = new ArrayList<>();
        for (var prism : RefractionPrisms.active(c.player)) {
            if (prism.bodyBox(0).distanceToSqr(end) <= r2) {
                hitPrisms.add(prism);
            }
        }
        if (hitPrisms.isEmpty()) return;
        Map<UUID, Integer> shrapnelHits = new HashMap<>();
        double[] angles = {-DistantBombardment.SHRAPNEL_SPREAD_DEGREES, 0.0, DistantBombardment.SHRAPNEL_SPREAD_DEGREES};
        for (var prism : hitPrisms) {
            Vec3 origin = prism.outboundOrigin(end.y);
            Vec3 forward = prism.forward();
            RefractionPrisms.removePrism(c.player, prism, true);
            YikeVfx.event(c, "refract_burst", origin, origin, 1.0f, 8);
            for (double deg : angles) {
                Vec3 dir = YikeGeometry.rotateHorizontal(forward, Math.toRadians(deg));
                launchShrapnel(c, origin, dir, mainDamage, shrapnelHits);
            }
        }
    }

    private static void launchShrapnel(Cast c, Vec3 origin, Vec3 direction, float mainDamage,
            Map<UUID, Integer> shrapnelHits) {
        final Vec3 dir = direction.normalize();
        final UUID flight = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final Vec3[] pos = {origin};
        final double[] distance = {0};
        final long[] last = {c.now()};
        final double range = DistantBombardment.SHRAPNEL_RANGE;
        final double speed = DistantBombardment.SHRAPNEL_SPEED / 20.0 * HeroProjectileTuning.SPEED;
        final double padding = 0.35 * HeroProjectileTuning.ENTITY_PADDING;
        final int natural = (int) Math.ceil(range / speed);
        c.whileActive(HeroProjectileTuning.timeout(natural) + 2, age -> {
            long now = c.now();
            if (now <= last[0]) return true;
            last[0] = now;
            if (age > HeroProjectileTuning.timeout(natural)) { finish(c, visual, flight); return false; }
            double remaining = range - distance[0];
            double rate = AbilityRuntime.projectileRate(c.player, flight, pos[0], now);
            double step = Math.min(remaining, speed * rate);
            Vec3 from = pos[0], desired = from.add(dir.scale(step));
            var segment = ProjectileBasicAttack.clip(c.player, from, desired);
            Vec3 next = segment.end();
            LivingEntity hitTarget = null;
            Vec3 hitPos = null;
            double bestDist = Double.MAX_VALUE;
            for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class,
                    new AABB(from, next).inflate(padding), t -> SkillTargets.enemy(c.player, t))) {
                var contact = segment.contact(target.getBoundingBox(), padding, remaining);
                if (contact.isPresent()) {
                    double d2 = from.distanceToSqr(contact.get());
                    if (d2 < bestDist) {
                        bestDist = d2;
                        hitPos = contact.get();
                        hitTarget = target;
                    }
                }
            }
            RefractionPrisms.onSkillSegment(c, from, hitPos != null ? hitPos : next, padding);
            Vec3 barricadeHit = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(
                    c, from, hitPos != null ? hitPos : next, padding);
            if (barricadeHit != null) {
                YikeVfx.flight(c, from, barricadeHit, YikeVfx.SHRAPNEL, .11f, visual);
                YikeVfx.event(c, "dissipate", barricadeHit, barricadeHit, 0.25f, 4);
                finish(c, visual, flight);
                return false;
            }
            if (hitTarget != null) {
                YikeVfx.flight(c, from, hitPos, YikeVfx.SHRAPNEL, .11f, visual);
                damageShrapnelTarget(c, hitTarget, mainDamage, shrapnelHits);
                YikeVfx.event(c, "impact", hitPos, hitPos, (float) DistantBombardment.SHRAPNEL_END_RADIUS, 6);
                YikeAudio.play(c.player, "impact", hitPos, 0.45f, 1.25f);
                finish(c, visual, flight);
                return false;
            }
            if (segment.windBlocked()) {
                segment.showWindIntercept();
                YikeVfx.event(c, "dissipate", next, next, 0.25f, 4);
                finish(c, visual, flight);
                return false;
            }
            YikeVfx.flight(c, from, next, YikeVfx.SHRAPNEL, .11f, visual);
            distance[0] += from.distanceTo(next);
            pos[0] = next;
            if (segment.blocked()) {
                YikeVfx.event(c, "dissipate", next, next, 0.25f, 4);
                finish(c, visual, flight);
                return false;
            }
            if (distance[0] + 1E-7 >= range) {
                for (var t : YikeGeometry.sphere(c, next, DistantBombardment.SHRAPNEL_END_RADIUS)) {
                    damageShrapnelTarget(c, t, mainDamage, shrapnelHits);
                }
                YikeVfx.event(c, "impact", next, next, (float) DistantBombardment.SHRAPNEL_END_RADIUS, 6);
                finish(c, visual, flight);
                return false;
            }
            return true;
        }, () -> finish(c, visual, flight));
    }

    private static void damageShrapnelTarget(Cast c, LivingEntity target, float mainDamage,
            Map<UUID, Integer> shrapnelHits) {
        int prior = shrapnelHits.getOrDefault(target.getUUID(), 0);
        float dmg = mainDamage * DistantBombardment.SHRAPNEL_DAMAGE_SHARE
                * (float) Math.pow(DistantBombardment.SHRAPNEL_REPEAT_DECAY, prior);
        shrapnelHits.put(target.getUUID(), prior + 1);
        RainbowCalibration.withRefractedHit(true, () -> c.damage(target, dmg, DamageCalc.Kind.MAGIC));
    }
    private static void finish(Cast c,int visual,UUID flight){ActionTime.clearTarget(flight);YikeVfx.finish(c,visual);}
    private static void explodeShell(Cast c,Vec3 center,double radius,float damage,boolean refracted,boolean stanceShot){
        var targets = YikeGeometry.sphere(c,center,radius);
        boolean[] hitHero = {false};
        RainbowCalibration.withRefractedHit(refracted, () -> {
            for(var t : targets){
                if(c.damage(t,damage,DamageCalc.Kind.MAGIC) && c.hero(t)) hitHero[0] = true;
            }
        });
        RefractionPrisms.onSkillArea(c,center,radius);
        com.myriad.character.skills.rivet.RivetBarricades.onSkillArea(c, center, center, radius);
        if(refracted && hitHero[0]){
            if(stanceShot) SteadyBarrier.onRefractedStanceHit(c, true);
            YikeStance.onRefractedHit(c.player);
        }
        YikeVfx.event(c,"impact",center,center,(float)radius,8);
        YikeAudio.play(c.player,"impact",center,.6f,1);
    }

    private static void explode(Cast c,Vec3 center,double radius,float damage,boolean heavy){
        for(var t:YikeGeometry.sphere(c,center,radius))c.damage(t,damage,DamageCalc.Kind.MAGIC);
        RefractionPrisms.onSkillArea(c,center,radius);
        com.myriad.character.skills.rivet.RivetBarricades.onSkillArea(c, center, center, radius);
        YikeVfx.event(c,heavy?"heavy_impact":"impact",center,center,(float)radius,heavy?14:8);
        YikeAudio.play(c.player,heavy?"heavy_impact":"impact",center,heavy?.9f:.6f,1);
    }
}
