package com.myriad.character.skills.keheng;
import com.myriad.game.duel.DuelClock;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.Myriad;
import com.myriad.character.ability.*;
import com.myriad.combat.*;
import com.myriad.game.*;
import com.myriad.player.*;
import com.myriad.registry.ModAttributes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import java.util.*;
import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** Keheng's real-time field lifecycle and source publication. Does not change the world clock.
 * Actor rates and independent projectile sampling deliberately have separate entry points. */
public final class KehengTimeFields {
    private KehengTimeFields(){}
    public static final int FIELD_PULSE_TICKS = 10, NEEDLE_TICKS = 25;
    public static final double FOLLOW_RADIUS = 3;
    public static final double FOLLOW_SHIELD_PER_PROJECTILE = 20.0;
    public static final int FOLLOW_SHIELD_CAP = 3, FOLLOW_SHIELD_TICKS = 50;
    public static final int DOME_SHATTER_CAP = 4, CORRIDOR_SHATTER_CAP = 4;
    public static final double CORRIDOR_SPLASH_RADIUS = 2.5;
    private static final Identifier MOVE=Identifier.fromNamespaceAndPath("myriad","local_action_movement");
    private static final double CORRIDOR_LENGTH=14, CORRIDOR_HALF_WIDTH=1.8;
    public static final class Field {
        final AbilityRuntime.Cast cast;final String key;final Vec3 origin,direction;final double radius,actorRate,flightRate;
        final long begins,ends,impulse,created;final int visual;final boolean follows,corridor;final float opening,pulse,ending,shatterBlast;
        final Map<UUID,Integer> pulseCounts=new HashMap<>();
        long lastTick=Long.MIN_VALUE;boolean opened,inside,removed;
        Field(AbilityRuntime.Cast c,Vec3 at,Vec3 facing,double r,int warning,int duration,double actor,double flight,float open,float pulse,float end,float shatter,boolean follow,boolean corridor){
            cast=c;created=c.now();visual=c.newVisualInstance();origin=at;direction=facing;radius=r;actorRate=actor;flightRate=flight;begins=c.now()+warning;ends=begins+duration;
            impulse=KnockbackBuffer.impulseToken(c.player);follows=follow;this.corridor=corridor;opening=open;this.pulse=pulse;ending=end;shatterBlast=shatter;
            key="keheng_field_"+c.castId();
        }
        public Vec3 center(){return follows?cast.player.position():origin;}
        public double length(){
            var from=origin.add(0,1.5,0);var to=from.add(direction.scale(CORRIDOR_LENGTH));
            var hit=cast.player.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,cast.player));
            return hit.getType()==HitResult.Type.MISS?CORRIDOR_LENGTH:Math.max(0,from.distanceTo(hit.getLocation())-.02);
        }
        public boolean contains(Vec3 point){
            var at=center();
            if(corridor){var delta=point.subtract(origin.add(0,1.5,0));var side=new Vec3(direction.z,0,-direction.x);
                double along=delta.dot(direction);if(along<0||along>length()||Math.abs(delta.dot(side))>radius||Math.abs(delta.y)>1.5)return false;
                return clear(cast.player,origin.add(0,1.5,0),point);
            }
            return point.distanceToSqr(at)<=radius*radius+.00001&&clear(cast.player,at.add(0,.12,0),point.add(0,.12,0));
        }
        boolean active(long now){return !removed&&now>=begins&&now<ends&&(!corridor||AbilityRuntime.channeling(cast.player));}
        boolean interrupted(){var d=cast.data;return d.getBuff("g1_stun")>0||SilenceSystem.isSilenced(cast.player)||KnockbackBuffer.impulseToken(cast.player)!=impulse;}
    }
    private record Needle(AbilityRuntime.Cast cast,LivingEntity target,double rate,long until,String key){}
    private record Published(UUID owner,String key,double rate){}
    private static final List<Field> FIELDS=new ArrayList<>();
    private static final List<Needle> NEEDLES=new ArrayList<>();
    private static final Map<UUID,List<Published>> PUBLISHED=new HashMap<>();
    private static final Map<UUID,Long> CLEANSED=new HashMap<>();
    private static final Map<UUID,ServerPlayer> ACTORS=new HashMap<>();

    public static float health(LivingEntity t){return (MonsterManager.isMonster(t)?MonsterManager.modHealth(t):LaneSystem.isManaged(t)?LaneSystem.health(t):t.getHealth())+ModShieldSystem.value(t);}
    public static boolean clear(ServerPlayer p,Vec3 from,Vec3 to){return p.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;}
    public static void ground(AbilityRuntime.Cast c,Vec3 at,double radius,int warning,int duration,double rate,float opening,float pulse){
        ground(c,at,radius,warning,duration,rate,rate,opening,pulse);
    }
    public static void ground(AbilityRuntime.Cast c,Vec3 at,double radius,int warning,int duration,double actorRate,double flightRate,float opening,float pulse){
        add(new Field(c,at,Vec3.ZERO,radius,warning,duration,actorRate,flightRate,opening,pulse,0,0,false,false));
    }
    public static void dome(AbilityRuntime.Cast c,Vec3 at,double radius,int warning,int duration,double actorRate,double flightRate,float pulse,float shatterBlast){
        add(new Field(c,at,Vec3.ZERO,radius,warning,duration,actorRate,flightRate,0,pulse,0,shatterBlast,false,false));
    }
    public static void follow(AbilityRuntime.Cast c,int duration,double rate,float ending){
        WeaponPosePayload.play(c.player, Move.FOLLOW, duration);
        add(new Field(c,c.player.position(),Vec3.ZERO,FOLLOW_RADIUS,0,duration,rate,rate,0,0,ending,0,true,false));
        c.buff("g1_keheng_follow",duration);
    }
    public static Field corridor(AbilityRuntime.Cast c,Vec3 origin,Vec3 facing){
        var f=new Field(c,origin,facing.normalize(),CORRIDOR_HALF_WIDTH,0,Integer.MAX_VALUE,.60,.4,0,0,0,0,false,true);FIELDS.add(f);return f;
    }
    private static void add(Field field){FIELDS.add(field);tick(field.cast.player.level());refreshActor(field.cast.player);}
    public static boolean following(ServerPlayer p){return FIELDS.stream().anyMatch(f->f.follows&&f.cast.player==p&&!f.removed);}
    public static void cancelFollowing(ServerPlayer p){for(var f:new ArrayList<>(FIELDS))if(f.follows&&f.cast.player==p)remove(f);}
    public static void remove(Field f){remove(f,false,false);}
    private static void remove(Field f,boolean natural,boolean clear){if(f.removed)return;f.removed=true;FIELDS.remove(f);KehengVisuals.end(f.cast,f.center(),f.radius,natural,f.visual,clear);
        if(f.follows){f.cast.buff("g1_keheng_follow",0);WeaponPosePayload.play(f.cast.player, natural?Move.CLOSE_FIELD:Move.DROP_FIELD, 6);}
        if(f.follows||f.corridor)KehengAudio.play(f.cast.player,"end");
        else KehengAudio.playAt(f.cast.player.level(),f.center(),"end",.42f,1f);
        refreshPublished();}
    public static void penetrate(Field f,float damage){penetrate(f,damage,0,0);}
    public static void penetrate(Field f,float damage,float shatterSplash,float markExecute){if(f.removed)return;
        long now=f.cast.now();
        WeaponPosePayload.aimed(f.cast.player, Move.LINE, 8, f.direction);
        List<Vec3> shatteredPositions=new ArrayList<>();
        Vec3 shatterCentroid=Vec3.ZERO;
        int totalShattered=0;
        if(shatterSplash>0||f.flightRate<1.0){
            for(var proj:enemyProjectilesInField(f)){
                if(AbilityRuntime.shatterProjectile(proj.flightId())){
                    KehengVisuals.shatterProjectile(f.cast,proj.position());
                    shatterCentroid=shatterCentroid.add(proj.position());
                    totalShattered++;
                    if(shatteredPositions.size()<CORRIDOR_SHATTER_CAP){
                        shatteredPositions.add(proj.position());
                        if(shatterSplash>0)KehengVisuals.shatterSplash(f.cast,proj.position(),CORRIDOR_SPLASH_RADIUS);
                    }
                }
            }
        }
        int counted=shatteredPositions.size();
        float boostedMain=damage*(1.0f+0.15f*counted);
        if(totalShattered>0){
            KehengAudio.playAt(f.cast.player.level(),shatterCentroid.scale(1.0/totalShattered),"echo",0.65f,0.88f);
        }
        var searchBox=new AABB(f.origin,f.origin.add(f.direction.scale(f.length()))).inflate(f.radius+CORRIDOR_SPLASH_RADIUS+.5,3,f.radius+CORRIDOR_SPLASH_RADIUS+.5);
        for(var target:f.cast.player.level().getEntitiesOfClass(LivingEntity.class,searchBox,t->SkillTargets.enemy(f.cast.player,t))){
            boolean inCorridor=f.contains(target.getBoundingBox().getCenter());
            if(inCorridor){
                boolean slowed=isActorSlowedBy(f.cast.player,target,now)||(!(target instanceof ServerPlayer sp)||susceptible(sp,now));
                int preMarks=(markExecute>0&&slowed)?TimeTheft.marks(f.cast.player,target,now):0;
                if(f.cast.damage(target,boostedMain,MAGIC,false)){
                    KehengVisuals.impact(f.cast,target.position().add(0,.9,0));
                    int consumed=preMarks>0?TimeTheft.consumeMarks(f.cast.player,target,now):0;
                    if(consumed>0){
                        f.cast.damage(target,markExecute*consumed,MAGIC,false);
                    }
                    if(slowed){
                        TimeTheft.tryHeroTimeTheft(f.cast.player,target,now,consumed==0,true);
                    }
                }
            }
            if(shatterSplash>0&&!shatteredPositions.isEmpty()){
                double radiusSqr=CORRIDOR_SPLASH_RADIUS*CORRIDOR_SPLASH_RADIUS;
                Vec3 targetCenter=target.getBoundingBox().getCenter();
                for(Vec3 pos:shatteredPositions){
                    if(target.getBoundingBox().distanceToSqr(pos)<=radiusSqr&&clear(f.cast.player,pos,targetCenter)){
                        f.cast.damage(target,shatterSplash,MAGIC,false);
                        KehengVisuals.impact(f.cast,target.position().add(0,.9,0));
                    }
                }
            }
        }
        KehengVisuals.penetrate(f.cast,f.origin.add(0,1.3,0),f.origin.add(f.direction.scale(f.length())).add(0,1.3,0),f.radius);KehengAudio.play(f.cast.player,"pierce");
    }
    private static List<LivingEntity> targets(Field f){var at=f.center();return f.cast.player.level().getEntitiesOfClass(LivingEntity.class,
            new AABB(at,at).inflate(f.radius),t->SkillTargets.enemy(f.cast.player,t)&&f.contains(t.position()));}
    private static void damage(Field f,float amount){for(var target:targets(f)){f.cast.damage(target,amount,MAGIC);KehengVisuals.impact(f.cast,target.position().add(0,.9,0));}}
    private static void followEnd(Field f,long now){
        for(var target:targets(f)){
            int marks=TimeTheft.marks(f.cast.player,target,now);
            float boosted=f.ending*(1.0f+0.15f*marks);
            f.cast.damage(target,boosted,MAGIC);
            KehengVisuals.impact(f.cast,target.position().add(0,.9,0));
        }
        int shattered=0;
        for(var proj:enemyProjectilesInField(f)){
            if(AbilityRuntime.shatterProjectile(proj.flightId())){
                KehengVisuals.shatterProjectile(f.cast,proj.position());
                shattered++;
            }
        }
        int counted=Math.min(FOLLOW_SHIELD_CAP,shattered);
        if(counted>0){
            f.cast.shield(f.cast.player,(float)(FOLLOW_SHIELD_PER_PROJECTILE*counted),FOLLOW_SHIELD_TICKS);
            KehengAudio.play(f.cast.player,"shield",0.55f,1.35f);
        }
    }
    private static void pulseDamage(Field f,long now){
        for(var target:targets(f)){
            if(f.cast.damage(target,f.pulse,MAGIC,false)){
                KehengVisuals.impact(f.cast,target.position().add(0,.9,0));
                if(TimeTheft.isHero(target)){
                    int count=f.pulseCounts.merge(target.getUUID(),1,Integer::sum);
                    if(count%2==0){
                        TimeTheft.addMarks(f.cast.player,target,1,now);
                    }
                }
            }
        }
    }
    private static void domeShatter(Field f){
        if(f.shatterBlast<=0)return;
        int shattered=0;
        for(var proj:enemyProjectilesInField(f)){
            if(AbilityRuntime.shatterProjectile(proj.flightId())){
                KehengVisuals.shatterProjectile(f.cast,proj.position());
                shattered++;
            }
        }
        int counted=Math.min(DOME_SHATTER_CAP,shattered);
        if(counted<=0)return;
        float burst=f.shatterBlast*counted;
        for(var target:targets(f)){
            if(f.cast.damage(target,burst,MAGIC,false)){
                KehengVisuals.impact(f.cast,target.position().add(0,.9,0));
            }
        }
        KehengAudio.playAt(f.cast.player.level(),f.center(),"echo",0.65f,0.85f);
    }
    public static void tick(ServerLevel level){
        for(var f:new ArrayList<>(FIELDS)){
            if(f.cast.player.level()!=level || com.myriad.game.duel.DuelCombat.frozen(f.cast.player))continue;
            long now = f.cast.now();
            if(f.lastTick==now)continue;f.lastTick=now;
            if(!AbilityRuntime.valid(f.cast.player)||!"keheng".equals(PlayerDataProvider.get(f.cast.player).getCharacterId())){remove(f);continue;}
            if(f.follows&&f.interrupted()||f.corridor&&(!AbilityRuntime.channeling(f.cast.player)||f.interrupted())){remove(f);continue;}
            if(now>=f.ends){
                if(f.follows)followEnd(f,now);
                if(f.pulse>0&&now==f.ends){pulseDamage(f,now);KehengVisuals.pulse(f.cast,f.center(),f.radius);}
                if(f.shatterBlast>0&&now==f.ends)domeShatter(f);
                remove(f,true,false);continue;
            }
            if(now<f.begins){if(now==f.created||(now-f.created)%3==0)KehengVisuals.warning(f.cast,f.center(),f.radius,now-f.created,f.visual);continue;}
            if(!f.opened){
                if(f.opening>0){
                    KehengVisuals.pulse(f.cast,f.center(),f.radius);
                    for(var target:targets(f)){
                        if(f.cast.damage(target,f.opening,MAGIC)){
                            KehengVisuals.impact(f.cast,target.position().add(0,.9,0));
                            TimeTheft.onBoundaryOpenHit(f.cast,target,now);
                        }
                    }
                }
                f.opened=true;
                if(f.follows||f.corridor)KehengAudio.play(f.cast.player,"field");
                else KehengAudio.playAt(level,f.center(),"field",.42f,1f);
            }
            if(f.pulse>0&&now>f.begins&&(now-f.begins)%FIELD_PULSE_TICKS==0){pulseDamage(f,now);KehengVisuals.pulse(f.cast,f.center(),f.radius);KehengAudio.playAt(level,f.center(),"pulse",.22f,1f);}
            if(now==f.begins||now%3==0){if(f.corridor)KehengVisuals.corridor(f.cast,f.origin,f.origin.add(f.direction.scale(f.length())),f.radius,f.visual);else KehengVisuals.field(f.cast,f.center(),f.radius,f.follows,now-f.begins,f.visual);}
            boolean inside=!f.corridor&&f.contains(f.cast.player.position());if(inside&&!f.inside)ConstantStepSkill.entered(f.cast.player);f.inside=inside;
        }
        NEEDLES.removeIf(n -> !com.myriad.game.duel.DuelCombat.frozen(n.cast.player)
                && (n.cast.player.level() != n.target.level() || !n.target.isAlive()
                || n.cast.now() >= n.until || !AbilityRuntime.valid(n.cast.player)));
        CLEANSED.entrySet().removeIf(e -> e.getValue() <= DuelClock.at(e.getKey(), level.getGameTime()));
    }
    public static void needle(AbilityRuntime.Cast c,LivingEntity t,double rate){
        needle(c, t, rate, 0);
    }
    public static void needle(AbilityRuntime.Cast c,LivingEntity t,double rate,int extraBaseTicks){
        if (!SkillTargets.enemy(c.player, t)) return;
        if(t instanceof ServerPlayer p){if(!susceptible(p,c.now()))return;}
        else if(!susceptibleNpc(t))return;
        var tenacity=t.getAttribute(ModAttributes.TENACITY);
        int baseTicks = NEEDLE_TICKS + Math.max(0, extraBaseTicks);
        int duration=(int)Math.ceil(baseTicks*(1-Math.clamp(tenacity==null?0:tenacity.getValue(),0,60)/100));
        NEEDLES.add(new Needle(c,t,rate,c.now()+duration,"keheng_needle_"+c.castId()));
        if(t instanceof ServerPlayer p)refreshActor(p);
    }
    public static void cleanse(ServerPlayer p, boolean grace){
        NEEDLES.removeIf(n -> n.target == p);
        if (grace) CLEANSED.put(p.getUUID(), DuelClock.now(p) + 15);
        refreshActor(p, false);
    }
    private static boolean susceptible(ServerPlayer p,long now){
        // Existing invulnerable control phases are supplied by these actor-owned flags; no new immunity ability is granted.
        var d=PlayerDataProvider.get(p);
        return p.isAlive()&&!p.isSpectator()&&CLEANSED.getOrDefault(p.getUUID(),0L)<=now&&d.getBuff("g1_unstoppable")==0&&d.getBuff("g1_control_immune")==0;
    }
    public static void refreshActor(ServerPlayer p){
        refreshActor(p, true);
    }
    private static void refreshActor(ServerPlayer p, boolean applyFields){
        if (com.myriad.game.duel.DuelCombat.frozen(p)) return;
        ACTORS.put(p.getUUID(),p);var previous=PUBLISHED.remove(p.getUUID());
        if(previous!=null)for(var source:previous)ActionTime.remove(p.getUUID(),source.owner,source.key);
        long now=DuelClock.now(p);var sources=new ArrayList<Published>();
        if(susceptible(p,now)){
            for(var n:NEEDLES)if(n.target==p&&now<n.until&&SkillTargets.enemy(n.cast.player,p)){
                ActionTime.apply(p.getUUID(),n.cast.player.getUUID(),n.key,n.rate,n.until);sources.add(new Published(n.cast.player.getUUID(),n.key,n.rate));
                com.myriad.combat.effect.DeathRecaps.control(n.cast.player,p,n.cast.skill.getId(),2,now);}
            if (applyFields) for(var f:FIELDS)if(f.cast.player.level()==p.level()&&f.active(now)&&SkillTargets.enemy(f.cast.player,p)&&f.contains(f.corridor?p.getBoundingBox().getCenter():p.position())){
                ActionTime.apply(p.getUUID(),f.cast.player.getUUID(),f.key,f.actorRate,now+2);sources.add(new Published(f.cast.player.getUUID(),f.key,f.actorRate));
                com.myriad.combat.effect.DeathRecaps.control(f.cast.player,p,f.cast.skill.getId(),2,now);}
        }
        if(!sources.isEmpty())PUBLISHED.put(p.getUUID(),sources);
        double rate=ActionTime.multiplier(p.getUUID(),now);updateMovement(p,rate);
        if (rate < 1) {
            for (Published source : sources) {
                if (Double.compare(source.rate(), rate) != 0) continue;
                ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(p.level().getServer(), source.owner());
                if (owner != null) MatchAssists.controlled(owner, p);
            }
        }
        var data=PlayerDataProvider.get(p);int display=rate<1?(int)Math.round(rate*100):0;boolean changed=data.getBuff("g1_keheng_rate")!=display;
        data.setBuff("g1_keheng_rate",display);if(changed&&p.connection!=null)PlayerDataProvider.syncToClient(p);
    }
    /** Take the stronger ordinary slow or local movement limit, while keeping stance/root/charge restrictions. */
    private static void updateMovement(ServerPlayer p,double rate){
        var attr=p.getAttribute(Attributes.MOVEMENT_SPEED);if(attr==null)return;attr.removeModifier(MOVE);
        double ordinary=AbilityRuntime.ordinarySlowRate(p);double factor=Math.min(rate,ordinary)/Math.max(.0001,ordinary);
        if(factor<1)attr.addTransientModifier(new AttributeModifier(MOVE,factor-1,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }
    private static void refreshPublished(){for(var p:new ArrayList<>(ACTORS.values()))if(!p.isRemoved())refreshActor(p);}
    /** Only match-owned ordinary combatants consume NPC action time; structures and all four large bosses do not. */
    private static boolean susceptibleNpc(LivingEntity target){
        if(!ModState.isEnabled()||!target.isAlive()||LaneSystem.isTower(target))return false;
        if(com.myriad.integration.RealmSession.isManaged()&&target instanceof ServerPlayer sp&&!ModState.isActiveFor(sp))return false;
        var type=MonsterManager.typeOf(target);
        return type==null?LaneSystem.isManaged(target):!type.isLargeBoss();
    }
    public static double managedNpcRate(LivingEntity target,long now){
        if(!susceptibleNpc(target))return 1;
        double rate=1;
        for(var n:NEEDLES)if(n.target==target&&now<n.until&&n.cast.player.level()==target.level())rate=Math.min(rate,n.rate);
        for(var f:FIELDS)if(f.cast.player.level()==target.level()&&f.active(now)&&SkillTargets.enemy(f.cast.player,target)
                &&f.contains(f.corridor?target.getBoundingBox().getCenter():target.position()))rate=Math.min(rate,f.actorRate);
        return rate;
    }
    public static double projectileRate(ServerPlayer owner,Vec3 at,long now){return projectileRate((Entity)owner,at,now);}
    /** Vanilla arrows retain their actual entity owner (player or mob); ownerless arrows have no enemy attribution. */
    public static double projectileRate(Entity owner,Vec3 at,long now){double rate=1;
        if(owner==null||!ModState.isEnabled())return rate;
        for(var f:FIELDS)if(f.cast.player.level()==owner.level()&&f.active(now)&&SkillTargets.hostile(f.cast.player,owner)&&f.contains(at))rate=Math.min(rate,f.flightRate);
        return rate;
    }

    /** 列出当前正处于指定刻衡自身缓时域内、且受缓时减速的敌方独立弹体。 */
    public static List<AbilityRuntime.ProjectileSnapshot> slowedEnemyProjectiles(ServerPlayer keheng, long now) {
        if (keheng == null || !ModState.isActiveFor(keheng) || FIELDS.isEmpty()) return List.of();
        var level = keheng.level();
        var projectiles = AbilityRuntime.trackedProjectiles(level);
        if (projectiles.isEmpty()) return List.of();
        var result = new ArrayList<AbilityRuntime.ProjectileSnapshot>();
        for (var proj : projectiles) {
            if (proj.owner() == null || !SkillTargets.hostile(keheng, proj.owner())) continue;
            if (isPositionSlowedByOwner(keheng, proj.position(), now)) {
                result.add(proj);
            }
        }
        return result;
    }

    /** 列出处于指定领域内的敌方独立弹体（含刚到期瞬间待斩爆的弹体）。 */
    public static List<AbilityRuntime.ProjectileSnapshot> enemyProjectilesInField(Field f) {
        if (f == null || f.removed || !ModState.isActiveFor(f.cast.player)) return List.of();
        ServerPlayer keheng = f.cast.player;
        var projectiles = AbilityRuntime.trackedProjectiles(keheng.level());
        if (projectiles.isEmpty()) return List.of();
        var result = new ArrayList<AbilityRuntime.ProjectileSnapshot>();
        for (var proj : projectiles) {
            if (proj.owner() == null || !SkillTargets.hostile(keheng, proj.owner())) continue;
            if (f.flightRate < 1.0 && f.contains(proj.position())) {
                result.add(proj);
            }
        }
        return result;
    }

    public static int activeCapturedProjectileCount(ServerPlayer keheng, long now) {
        return slowedEnemyProjectiles(keheng, now).size();
    }

    public static boolean isPositionSlowedByOwner(ServerPlayer keheng, Vec3 pos, long now) {
        for (var f : FIELDS) {
            if (f.cast.player == keheng && f.cast.player.level() == keheng.level()
                    && f.active(now) && f.flightRate < 1.0 && f.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    public static Field activeOwnFieldAt(ServerPlayer keheng, Vec3 pos, long now) {
        for (var f : FIELDS) {
            if (f.cast.player == keheng && f.cast.player.level() == keheng.level()
                    && f.active(now) && f.contains(pos)) {
                return f;
            }
        }
        return null;
    }

    /** Returns the earliest boundary entry point along [from, to] into any active own field, or null. */
    public static Vec3 fieldEntryPoint(ServerPlayer keheng, Vec3 from, Vec3 to, long now) {
        if (keheng == null || from == null || to == null) return null;
        double bestT = Double.POSITIVE_INFINITY;
        for (var f : FIELDS) {
            if (f.cast.player != keheng || f.cast.player.level() != keheng.level() || !f.active(now)) continue;
            if (f.contains(from)) return from;
            int samples = 16;
            double lo = 0.0;
            double hi = -1.0;
            for (int i = 1; i <= samples; i++) {
                double t = i / (double) samples;
                if (f.contains(from.lerp(to, t))) {
                    hi = t;
                    break;
                }
                lo = t;
            }
            if (hi < 0) continue;
            for (int iter = 0; iter < 8; iter++) {
                double mid = (lo + hi) * 0.5;
                if (f.contains(from.lerp(to, mid))) hi = mid;
                else lo = mid;
            }
            if (hi < bestT) bestT = hi;
        }
        return Double.isFinite(bestT) ? from.lerp(to, bestT) : null;
    }

    public static boolean isTargetInOwnField(ServerPlayer keheng, LivingEntity target, long now) {
        if (keheng == null || target == null || keheng.level() != target.level()) return false;
        for (var f : FIELDS) {
            if (f.cast.player == keheng && f.active(now) && (f.opened || f.corridor)
                    && f.contains(f.corridor ? target.getBoundingBox().getCenter() : target.position())) {
                return true;
            }
        }
        return false;
    }

    public static boolean insideOwnField(ServerPlayer keheng, long now) {
        if (keheng == null) return false;
        for (var f : FIELDS) {
            if (f.cast.player == keheng && !f.corridor && f.active(now) && f.contains(keheng.position())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isActorSlowedBy(ServerPlayer keheng, LivingEntity target, long now) {
        if (keheng == null || target == null || keheng.level() != target.level()) return false;
        if (!SkillTargets.enemy(keheng, target)) return false;
        if (target instanceof ServerPlayer sp) {
            if (!susceptible(sp, now)) return false;
        } else if (!susceptibleNpc(target)) {
            return false;
        }
        for (var n : NEEDLES) {
            if (n.cast.player == keheng && n.target == target && now < n.until) return true;
        }
        return isTargetInOwnField(keheng, target, now);
    }
    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        ACTORS.replace(player.getUUID(), previous, player);
        NEEDLES.replaceAll(n -> n.target == previous ? new Needle(n.cast,player,n.rate,n.until,n.key) : n);
    }
    public static void clear(ServerPlayer p){
        for(var f:new ArrayList<>(FIELDS))if(f.cast.player==p)remove(f,false,true);
        NEEDLES.removeIf(n->n.cast.player==p||n.target==p);CLEANSED.remove(p.getUUID());EngravedEchoSkill.clear(p);
        ModShieldSystem.removeSource(p,"keheng_hengbu/"+p.getUUID());ModShieldSystem.removeSource(p,"keheng_cuopaibu/"+p.getUUID());ModShieldSystem.removeSource(p,"keheng_suixing/"+p.getUUID());
        refreshPublished();var previous=PUBLISHED.remove(p.getUUID());if(previous!=null)for(var s:previous)ActionTime.remove(p.getUUID(),s.owner,s.key);
        var attr=p.getAttribute(Attributes.MOVEMENT_SPEED);if(attr!=null)attr.removeModifier(MOVE);ACTORS.remove(p.getUUID());
    }
    public static void clock(net.minecraft.server.MinecraftServer server){for(var level:server.getAllLevels())tick(level);}
    public static void movement(net.minecraft.world.entity.player.Player subject){if(subject instanceof ServerPlayer p&&ModState.isActiveFor(p))refreshActor(p);}
}
