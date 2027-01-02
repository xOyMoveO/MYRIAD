package com.myriad.character.skills.keheng;
import com.myriad.game.duel.DuelClock;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.network.payload.WeaponPosePayload;

import com.myriad.character.ability.*;
import com.myriad.combat.*;
import com.myriad.game.*;
import com.myriad.player.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import java.util.*;

/** Keheng's real-time field lifecycle and source publication. Does not change the world clock.
 * Actor rates and independent projectile sampling deliberately have separate entry points. */
public final class KehengTimeFields {
    private KehengTimeFields(){}
    private static final Identifier MOVE=Identifier.fromNamespaceAndPath("myriad","local_action_movement");
    private record Entry(LivingEntity target,float amount,Runnable apply){}
    private static final class Field {
        final AbilityRuntime.Cast cast;
        final Vec3 center;
        final double radius,actorRate,flightRate;
        final long begins,ends;
        final boolean independent;
        final int visual;
        final List<Entry> hits=new ArrayList<>();
        long lastTick=Long.MIN_VALUE, lastChime=Long.MIN_VALUE;
        Field(AbilityRuntime.Cast c,Vec3 center,double radius,int delay,int duration,double actors,double flights,boolean independent){
            cast=c;this.center=center;this.radius=radius;actorRate=actors;flightRate=flights;
            begins=c.now()+delay;ends=begins+duration;this.independent=independent;visual=c.newVisualInstance();
        }
        boolean active(long now){return now>=begins&&now<ends;}
        boolean contains(Vec3 at){
            return center.distanceToSqr(at)<=radius*radius && clear(cast.player,center.add(0,.3,0),at.add(0,.3,0));
        }
        boolean affects(LivingEntity target){
            return active(cast.now())&&target.level()==cast.player.level()&&SkillTargets.enemy(cast.player,target)
                    &&eligible(target,cast.now())&&contains(target.position());
        }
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

    // Explicit rate sources for shared action-clock fixtures. Only open() owns a settlement queue.
    public static void ground(AbilityRuntime.Cast c,Vec3 at,double radius,int warning,int duration,double rate,float opening,float pulse){
        ground(c,at,radius,warning,duration,rate,rate,opening,pulse);
    }
    public static void ground(AbilityRuntime.Cast c,Vec3 at,double radius,int warning,int duration,double actorRate,double flightRate,float opening,float pulse){
        FIELDS.add(new Field(c,at,radius,warning,duration,actorRate,flightRate,false));
        refreshPublished();
    }
    static void open(AbilityRuntime.Cast c){
        FIELDS.add(new Field(c,c.player.position(),7,0,40,.05,.05,true));
        c.buff("g1_keheng_field",40);
        KehengAudio.play(c.player,"bell",.84f,1f);
        tick(c.player.level());
        refreshPublished();
    }
    /** Only the caster's own HUD receives visible outstanding receipts. No target list is broadcast. */
    public static void appendPreview(ServerPlayer p,Map<String,Integer> hud){
        for(var field:FIELDS)if(field.cast.player==p&&field.independent){
            Map<UUID,Float> amounts=new HashMap<>();
            for(var hit:field.hits)if(hit.target.isAlive()&&!hit.target.isRemoved()
                    &&com.myriad.game.lane.VisionSystem.canSee(p,hit.target))
                amounts.merge(hit.target.getUUID(),hit.amount,Float::sum);
            amounts.forEach((id,amount)->hud.put("g1_keheng_due/"+id,Float.floatToIntBits(amount)));
        }
    }
    public static float pending(ServerPlayer p,UUID id){
        float sum=0;
        for(var f:FIELDS)if(f.cast.player==p&&f.independent)
            for(var hit:f.hits)if(hit.target.getUUID().equals(id)&&hit.target.isAlive()
                    && com.myriad.game.lane.VisionSystem.canSee(p,hit.target))sum+=hit.amount;
        return sum;
    }
    public static boolean active(){return !FIELDS.isEmpty();}
    /** Synchronous hit check. Avoid re-evaluating HUD visibility for every earlier receipt. */
    static int queuedHits(ServerPlayer source,LivingEntity target){
        int count=0;
        for(var f:FIELDS)if(f.cast.player==source&&f.independent)
            for(var hit:f.hits)if(hit.target==target)count++;
        return count;
    }
    public static float record(ServerPlayer source,LivingEntity target,float damage,Runnable settle){
        boolean ally=false;
        for(var f:FIELDS){
            if(!f.independent||!f.affects(target))continue;
            if(f.cast.player==source){
                f.hits.add(new Entry(target,damage,settle));
                if(f.cast.now()>=f.lastChime+4){
                    f.lastChime=f.cast.now();
                    KehengAudio.receipt(source);
                }
                return 0;
            }
            ally|=SkillTargets.sameTeam(f.cast.player,source);
        }
        return ally?damage*.5f:damage;
    }
    private static final Set<LivingEntity> SETTLING=new HashSet<>();
    private static final Set<LivingEntity> DEAD=new HashSet<>();
    private static void end(Field f,boolean settle){
        if(!FIELDS.remove(f))return;
        refreshPublished();
        if(!f.independent)return;
        f.cast.data.setBuff("g1_keheng_field",0);
        KehengVisuals.end(f.cast,f.center,f.radius,settle,f.visual,!settle);
        if(!settle)return;
        KehengAudio.playAt(f.cast.player.level(),f.center,"end",.82f,1f);
        int kills=0;
        var fallen=new HashSet<UUID>();
        for(var hit:f.hits){
            var t=hit.target;
            if(!t.isAlive()||t.isRemoved()||t.level()!=f.cast.player.level()||DEAD.contains(t))continue;
            SETTLING.add(t);
            try { hit.apply.run(); } finally { SETTLING.remove(t); }
            if(t instanceof ServerPlayer&&(!t.isAlive()||DEAD.contains(t))&&fallen.add(t.getUUID()))kills++;
        }
        if(SETTLING.isEmpty())DEAD.clear();
        if(!f.hits.isEmpty())KehengAudio.playAt(f.cast.player.level(),f.center,"break",.48f,1.05f);
        KehengAudio.play(f.cast.player,kills>=2?"multi":"resume",.85f,1);
    }
    public static void death(ServerPlayer p){
        if(!SETTLING.isEmpty())DEAD.add(p);
        for(var f:List.copyOf(FIELDS)){
            f.hits.removeIf(h->h.target==p);
            if(f.cast.player==p)end(f,true);
        }
    }
    public static void tick(ServerLevel level){
        for(var f:List.copyOf(FIELDS)){
            if(f.cast.player.level()!=level||com.myriad.game.duel.DuelCombat.frozen(f.cast.player))continue;
            long now=f.cast.now();
            if(f.lastTick==now)continue;
            f.lastTick=now;
            if(!AbilityRuntime.valid(f.cast.player)||!"keheng".equals(f.cast.data.getCharacterId())){end(f,false);continue;}
            if(now>=f.ends){end(f,true);continue;}
            if(f.independent&&f.active(now)&&(now-f.begins)%3==0){
                KehengVisuals.field(f.cast,f.center,f.radius,false,now-f.begins,f.visual);
                if(f.ends-now<=10)KehengAudio.play(f.cast.player,"pulse",.42f,1f+(10-(f.ends-now))*.03f);
            }
        }
        NEEDLES.removeIf(n->n.target.level()==level && (n.until<=n.cast.now()||!n.target.isAlive()||n.target.isRemoved()));
        if(!FIELDS.isEmpty()||!PUBLISHED.isEmpty())
            for(var p:List.copyOf(ACTORS.values()))if(p.level()==level&&!p.isRemoved())refreshActor(p);
    }
    public static void needle(AbilityRuntime.Cast c,LivingEntity t,double rate){slow(c,t,rate,30);}
    static void slow(AbilityRuntime.Cast c,LivingEntity t,double rate,int ticks){
        if(!SkillTargets.enemy(c.player,t)||!eligible(t,c.now()))return;
        NEEDLES.add(new Needle(c,t,rate,c.now()+ticks,"keheng_"+c.skill.index()+"_"+c.castId()));
        if(t instanceof ServerPlayer p)refreshActor(p);
    }
    private static boolean eligible(LivingEntity t,long now){
        return t instanceof ServerPlayer p?susceptible(p,now):susceptibleNpc(t)||com.myriad.game.arena.JiarenManager.isJiaren(t.getUUID());
    }
    public static float bonus(ServerPlayer p,LivingEntity target){
        long now=DuelClock.now(p);
        if(!eligible(target,now))return 1;
        double rate=1;
        for(var n:NEEDLES)if(n.cast.player==p&&n.target==target&&n.until>now)rate=Math.min(rate,n.rate);
        for(var f:FIELDS)if(f.cast.player==p&&f.affects(target))rate=Math.min(rate,f.actorRate);
        return (float)(1+Math.min(.2,(1-rate)*.25));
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
            if (applyFields) for(var f:FIELDS)if(f.cast.player.level()==p.level()&&f.active(now)&&SkillTargets.enemy(f.cast.player,p)&&f.contains(p.position())){
                ActionTime.apply(p.getUUID(),f.cast.player.getUUID(),"keheng_field_"+f.visual,f.actorRate,now+2);sources.add(new Published(f.cast.player.getUUID(),"keheng_field_"+f.visual,f.actorRate));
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
                &&f.contains(target.position()))rate=Math.min(rate,f.actorRate);
        return rate;
    }
    public static double projectileRate(ServerPlayer owner,Vec3 at,long now){return projectileRate((Entity)owner,at,now);}
    /** Vanilla arrows retain their actual entity owner (player or mob); ownerless arrows have no enemy attribution. */
    public static double projectileRate(Entity owner,Vec3 at,long now){double rate=1;
        if(owner==null||!ModState.isEnabled())return rate;
        for(var f:FIELDS)if(f.cast.player.level()==owner.level()&&f.active(now)&&SkillTargets.hostile(f.cast.player,owner)&&f.contains(at))rate=Math.min(rate,f.flightRate);
        return rate;
    }


    public static void reconnect(ServerPlayer previous,ServerPlayer player){
        clear(previous);
        KehengState.clear(previous);
    }
    public static void clear(ServerPlayer p){
        for(var f:List.copyOf(FIELDS)){
            f.hits.removeIf(h->h.target==p);
            if(f.cast.player==p)end(f,false);
        }
        NEEDLES.removeIf(n->n.cast.player==p||n.target==p);
        CLEANSED.remove(p.getUUID());
        refreshPublished();var previous=PUBLISHED.remove(p.getUUID());if(previous!=null)for(var s:previous)ActionTime.remove(p.getUUID(),s.owner,s.key);
        var attr=p.getAttribute(Attributes.MOVEMENT_SPEED);if(attr!=null)attr.removeModifier(MOVE);ACTORS.remove(p.getUUID());
    }
    public static void clearAll(){
        FIELDS.clear();NEEDLES.clear();PUBLISHED.clear();CLEANSED.clear();ACTORS.clear();
        KehengState.clearAll();
    }
    public static void clock(net.minecraft.server.MinecraftServer server){for(var level:server.getAllLevels())tick(level);}
    public static void movement(net.minecraft.world.entity.player.Player subject){if(subject instanceof ServerPlayer p&&ModState.isActiveFor(p))refreshActor(p);}
}
