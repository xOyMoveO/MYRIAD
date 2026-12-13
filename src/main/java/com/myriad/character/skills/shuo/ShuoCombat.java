package com.myriad.character.skills.shuo;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.character.CharacterType;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.character.ability.*;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.*;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.player.*;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import com.myriad.network.Packets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.myriad.network.payload.ShuoViewPayload.*;

/** Shuo's weapon state only. Each concrete ability retains its own combat formula. */
public final class ShuoCombat {
    private static final WeakHashMap<ServerPlayer,State> STATES=new WeakHashMap<>();
    private static final AtomicInteger SEQUENCE=new AtomicInteger();
    public static final int GUARD_TICKS = 7, COUNTER_WINDOW_TICKS = 80, RIPOSTE_READY_TICKS = 140;
    public static final int FOLLOWUP_WINDOW_TICKS = 50;
    public static final float EMPOWERED_WINDUP_SCALE = .50f;
    public static final int GAUGE_MAX = 100, GAUGE_PER_TICK = 2, SHEATHE_TICKS = 8;
    public static final double GUARD_HALF_ANGLE_DEGREES = 65;
    public static final float JIANQIE_PARRY_COOLDOWN_REDUCTION = .50f;
    public static final String HUD_FOLLOWUP_KEY = "g1_shuo_followup";
    public record DrawResult(float bonus, boolean empowered) {}
    private static final class State {final ShuoBasicCombo combo=new ShuoBasicCombo();boolean drawn,charging;ActionTime.Progress sheath,busy;int busyTicks;long guardUntil,riposteUntil,followupUntil,lastTick=-1,bonusTick=-1;int gauge,chargeSkill=-1;float basicBonus;Object level;}
    private ShuoCombat(){}
    private static State state(ServerPlayer p){var s=STATES.computeIfAbsent(p,k->new State());if(s.level!=p.level()){s=new State();s.level=p.level();STATES.put(p,s);}return s;}
    public static boolean isShuo(ServerPlayer p){return "shuo".equals(PlayerDataProvider.get(p).getCharacterId());}
    public static boolean blocked(ServerPlayer p){if(!isShuo(p))return false;var s=state(p);advance(p,s);return CrescentGesture.waiting(p)||s.charging||s.sheath!=null||s.busy!=null||AbilityRuntime.moving(p);}
    public static boolean drawn(ServerPlayer p){return state(p).drawn;}
    public static int gauge(ServerPlayer p){return state(p).gauge;}
    public static boolean inFollowupWindow(ServerPlayer p){var s=state(p);return s.followupUntil>p.level().getGameTime();}
    public static boolean hasEmpoweredDraw(ServerPlayer p){
        var s=state(p);if(s.drawn)return false;
        var d=PlayerDataProvider.get(p);var passive=FirstGroupSkills.selected("shuo",0,d.getSkillLevels());
        if(passive==null||d.skillLevel(passive.getId())<=0)return false;
        if(passive instanceof CangFengSkill)return s.gauge>=GAUGE_MAX;
        return passive instanceof JianQieSkill&&s.riposteUntil>p.level().getGameTime();
    }
    public static int effectiveWindup(ServerPlayer p,int baseTicks){
        if(baseTicks<=0)return 0;
        if(inFollowupWindow(p))return 0;
        if(hasEmpoweredDraw(p))return Math.max(1,Math.round(baseTicks*EMPOWERED_WINDUP_SCALE));
        return baseTicks;
    }
    public static void addGauge(ServerPlayer p,int amount){
        if(!isShuo(p)||amount<=0)return;
        var d=PlayerDataProvider.get(p);
        if(d.skillLevel("shuo_cangfeng")<=0)return;
        var s=state(p);if(s.drawn)return;
        int old=s.gauge;s.gauge=Math.min(GAUGE_MAX,s.gauge+amount);
        if(old<GAUGE_MAX&&s.gauge==GAUGE_MAX)ShuoVisuals.body(p,0,ShuoSkillVfx.READY,12);
        d.setBuff("g1_shuo_gauge",s.gauge);
    }
    public static void cue(ServerPlayer p,int action,int ticks){int token=SEQUENCE.updateAndGet(v->v==Integer.MAX_VALUE?1:v+1);Packets.sendToPlayer(p,new ShuoViewPayload(action,ticks,p.level().getGameTime(),token));
        var move=switch(action){
            case MOON_FIRST -> Move.FIRST; case MOON_SECOND -> Move.SECOND; case MOON_THIRD -> Move.THIRD;
            case RETURNING_MOON -> Move.FINAL; case PURSUIT -> Move.PURSUE; case SHEATHE -> Move.SHEATHE;
            case CANCEL -> Move.RELAX; case CHARGE -> state(p).chargeSkill==7?Move.MOON_READY:null;
            default -> null;
        };
        if(move!=null)WeaponPosePayload.play(p,move,action==MOON_FIRST||action==MOON_SECOND?40:Math.max(3,ticks));
    }
    public static void clear(ServerPlayer p){
        CrescentGesture.clear(p);
        ShuoBladeMarks.clear(p);
        ShuoWeaponState.sync(p,false);
        if(STATES.remove(p)!=null&&p.connection!=null)cue(p,CANCEL,0);
        var d=PlayerDataProvider.get(p);for(String key:List.of("g1_shuo_drawn","g1_shuo_gauge","g1_shuo_ready","g1_shuo_sheathing",HUD_FOLLOWUP_KEY,ShuoBladeMarks.HUD_COUNT_KEY,"shuo_qiaofan_recast","shuo_canyue_recast","g1_shuo_moon_0","g1_shuo_moon_1","g1_shuo_moon_2","g1_shuo_moon_3"))d.setBuff(key,0);
    }
    public static void tick(ServerPlayer p){if(!isShuo(p))return;
        var s=state(p);long now=p.level().getGameTime();
        advance(p,s);
        if(s.charging&&!AbilityRuntime.channeling(p)){s.charging=false;s.busy=null;ShuoVisuals.cancel(p,s.chargeSkill);s.chargeSkill=-1;cue(p,CANCEL,0);}
        if(PlayerDataProvider.get(p).getBuff("g1_stun")>0){if(s.guardUntil>now)ShuoVisuals.cancel(p,3);s.guardUntil=0;s.riposteUntil=0;s.followupUntil=0;if(s.sheath!=null){s.sheath=null;cue(p,CANCEL,0);}}
        if(s.guardUntil>now)ShuoVisuals.guard(p);
        ShuoBladeMarks.tick(p);
        var d=PlayerDataProvider.get(p);d.setBuff("g1_shuo_drawn",s.drawn?2:0);d.setBuff("g1_shuo_gauge",s.gauge);
        ShuoWeaponState.sync(p,s.drawn);
        d.setBuff("g1_shuo_sheathing",s.sheath==null?0:Math.max(1,(int)Math.ceil((SHEATHE_TICKS-s.sheath.completed())/ActionTime.multiplier(p.getUUID(),now))));d.setBuff("g1_shuo_ready",s.riposteUntil>now?2:0);
        d.setBuff(HUD_FOLLOWUP_KEY,s.followupUntil>now?(int)Math.min(Integer.MAX_VALUE,s.followupUntil-now):0);
    }
    private static void advance(ServerPlayer p,State s){long now=p.level().getGameTime();double rate=ActionTime.multiplier(p.getUUID(),now);
        if(s.busy!=null&&s.busy.advance(now,rate,s.busyTicks))s.busy=null;
        if(s.sheath!=null&&s.sheath.advance(now,rate,SHEATHE_TICKS)){s.sheath=null;s.drawn=false;s.gauge=0;ShuoAudio.play(p,"sheathe");ShuoBladeMarks.detonateAll(p,true);}}
    public static void chargeEdge(ServerPlayer p){var s=state(p);long now=p.level().getGameTime();if(s.lastTick==now)return;s.lastTick=now;
        if(!s.drawn&&!blocked(p)){int old=s.gauge;s.gauge=Math.min(GAUGE_MAX,s.gauge+GAUGE_PER_TICK);if(old<GAUGE_MAX&&s.gauge==GAUGE_MAX)ShuoVisuals.body(p,0,ShuoSkillVfx.READY,12);}
        PlayerDataProvider.get(p).setBuff("g1_shuo_gauge",s.gauge);
    }
    public static void windup(AbilityRuntime.Cast c,int ticks,Runnable fire){
        if(ticks<=0){fire.run();return;}
        var s=state(c.player);s.charging=true;
        s.chargeSkill=c.skill.index();ShuoVisuals.charge(c,ticks);
        cue(c.player,CHARGE,ticks);ShuoAudio.play(c.player,"charge");
        c.windup(ticks,0,()->{s.charging=false;s.chargeSkill=-1;ShuoVisuals.cancel(c.player,c.skill.index());fire.run();});
    }
    public static float draw(ServerPlayer p,int action,int ticks){return drawEx(p,action,ticks).bonus();}
    public static float previewDrawBonus(ServerPlayer p) { return pendingDraw(p).bonus(); }
    private static DrawResult pendingDraw(ServerPlayer p){
        var s=state(p);float bonus=0;boolean empowered=false;var d=PlayerDataProvider.get(p);long now=p.level().getGameTime();
        if(!s.drawn){var passive=FirstGroupSkills.selected("shuo",0,d.getSkillLevels());int r=passive==null?0:d.skillLevel(passive.getId());
            if(r>0){
                double attack=p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
                double bonusAttack=FirstGroupGrowth.bonusPhysicalAttack(CharacterType.SHUO,attack);
                if(passive instanceof CangFengSkill){
                    bonus=CangFengSkill.BONUS.value(r,attack,0,bonusAttack,0)*s.gauge/GAUGE_MAX;
                    empowered=s.gauge>=GAUGE_MAX;
                }else if(s.riposteUntil>now){
                    bonus=JianQieSkill.BONUS.value(r,attack,0,bonusAttack,0);
                    empowered=true;
                }
            }}
        return new DrawResult(bonus,empowered);
    }
    public static DrawResult drawEx(ServerPlayer p,int action,int ticks){
        var s=state(p);var d=PlayerDataProvider.get(p);
        var result=pendingDraw(p);
        var passive=FirstGroupSkills.selected("shuo",0,d.getSkillLevels());
        int passiveIndex=passive==null?-1:passive.index();
        s.drawn=true;s.charging=false;s.sheath=null;s.gauge=0;s.riposteUntil=0;s.followupUntil=0;
        ShuoWeaponState.sync(p,true);
        s.guardUntil=0;d.setBuff("g1_shuo_drawn",2);d.setBuff(HUD_FOLLOWUP_KEY,0);
        if(!basicAction(action))s.combo.reset();
        cue(p,action,ticks);if(action < MOON_FIRST || action > MOON_THIRD)ShuoAudio.play(p,"draw");if(result.bonus()>0||result.empowered())ShuoVisuals.body(p,Math.max(0,passiveIndex),ShuoSkillVfx.EMPOWER,8);return result;
    }
    /** 鞘返二段反击结算：命中后瞬速归鞘保留满势/见切并刷新追拔窗口，挥空则正常进入出鞘态。 */
    public static void completeCounter(ServerPlayer p,int action,int ticks,boolean hit){
        var s=state(p);var d=PlayerDataProvider.get(p);long now=p.level().getGameTime();
        s.guardUntil=0;s.charging=false;s.sheath=null;s.combo.reset();
        if(hit){
            s.drawn=false;
            s.followupUntil=now+FOLLOWUP_WINDOW_TICKS;
            ShuoWeaponState.sync(p,false);
            d.setBuff("g1_shuo_drawn",0);
            d.setBuff(HUD_FOLLOWUP_KEY,FOLLOWUP_WINDOW_TICKS);
            cue(p,action,ticks);
            ShuoAudio.play(p,"sheathe");
            ShuoBladeMarks.detonateAll(p,true);
        }else{
            s.drawn=true;s.gauge=0;s.riposteUntil=0;s.followupUntil=0;
            ShuoWeaponState.sync(p,true);
            d.setBuff("g1_shuo_drawn",2);
            d.setBuff("g1_shuo_gauge",0);
            d.setBuff("g1_shuo_ready",0);
            d.setBuff(HUD_FOLLOWUP_KEY,0);
            cue(p,action,ticks);
            ShuoAudio.play(p,"draw");
        }
    }
    public static void basic(ServerPlayer p){if(!isShuo(p))return;var s=state(p);boolean wasDrawn=s.drawn;
        int action=s.combo.select(p.level().getGameTime(),wasDrawn);s.basicBonus=draw(p,action,9);s.bonusTick=p.level().getGameTime();
        ShuoVisuals.basic(p,wasDrawn,action);
    }
    public static void basicExtra(AbilityRuntime.Hit hit,AbilitySkill passive){if(!hit.basic()||!isShuo(hit.player()))return;
        var s=state(hit.player());if(s.bonusTick!=hit.player().level().getGameTime()||s.basicBonus<=0)return;
        float amount=s.basicBonus;s.basicBonus=0;
        float before=hit.target().getHealth()+ModShieldSystem.value(hit.target());
        AbilityRuntime.context(hit.player(),passive).damage(hit.target(),amount,DamageCalc.Kind.PHYSICAL,false);
        if(hit.target().getHealth()+ModShieldSystem.value(hit.target())<before)ShuoVisuals.contact(hit.player(),passive.index(),hit.target(),.7f);
    }
    public static boolean requestSheathe(ServerPlayer p){
        if(!AbilityRuntime.valid(p)||!isShuo(p)||blocked(p)||AbilityRuntime.channeling(p)||AbilityRuntime.moving(p)||PlayerDataProvider.get(p).getBuff("g1_stun")>0||!state(p).drawn)return false;
        sheathe(p);return true;
    }
    public static void sheathe(ServerPlayer p){if(!AbilityRuntime.valid(p)||!isShuo(p))return;var s=state(p);s.charging=false;s.sheath=new ActionTime.Progress(p.level().getGameTime());s.busy=null;
        ShuoVisuals.body(p,2,ShuoSkillVfx.SHEATHING,8);
        s.combo.reset();
        cue(p,SHEATHE,8);PlayerDataProvider.get(p).setBuff("g1_shuo_sheathing",SHEATHE_TICKS);}
    public static void motion(ServerPlayer p,int ticks){var s=state(p);s.busy=new ActionTime.Progress(p.level().getGameTime());s.busyTicks=ticks;cue(p,RETREAT,ticks);ShuoAudio.play(p,"draw");}
    public static void guard(AbilityRuntime.Cast c){state(c.player).guardUntil=c.now()+GUARD_TICKS;c.memory().until=0;c.buff("shuo_qiaofan_recast",0);ShuoVisuals.guard(c.player);cue(c.player,GUARD,GUARD_TICKS);}
    /** Short exposed-blade cut, not a new draw: no gauge/passive bonus is created. */
    public static void cut(AbilityRuntime.Cast c,int action,int ticks){state(c.player).combo.reset();cue(c.player,action,ticks);}
    /** Follow-ups latch even a brief control interruption; they never fire after a cancelled sequence. */
    public static void follow(AbilityRuntime.Cast c,int ticks,Runnable fire){
        var s=state(c.player);s.busy=new ActionTime.Progress(c.now());s.busyTicks=ticks;
        c.actionWhile(ticks,age->{
            if(c.data.getBuff("g1_stun")>0||c.data.getBuff("g1_root")>0||com.myriad.combat.effect.SilenceSystem.isSilenced(c.player)){
                s.busy=null;cue(c.player,CANCEL,0);return false;
            }
            if(age+1E-9<ticks)return true;s.busy=null;fire.run();return false;
        });
    }
    public static boolean parry(ServerPlayer p,DamageSource source,DamageCalc.Kind kind){
        if(!isShuo(p)||!AbilityRuntime.valid(p)||kind==DamageCalc.Kind.TRUE)return false;
        var s=state(p);long now=p.level().getGameTime();
        if(s.guardUntil<=now||PlayerDataProvider.get(p).getBuff("g1_stun")>0||!(source.getEntity() instanceof LivingEntity enemy)||enemy instanceof DefenseTowerEntity||!SkillTargets.enemy(p,enemy))return false;
        Vec3 toward=enemy.position().subtract(p.position()).multiply(1,0,1).normalize();
        Vec3 facing=p.getLookAngle().multiply(1,0,1).normalize();if(toward.dot(facing)<Math.cos(Math.toRadians(GUARD_HALF_ANGLE_DEGREES)))return false;
        s.guardUntil=0;s.riposteUntil=now+RIPOSTE_READY_TICKS;s.followupUntil=now+FOLLOWUP_WINDOW_TICKS;
        ShuoVisuals.cancel(p,3);ShuoVisuals.body(p,3,ShuoSkillVfx.PARRY,8);
        var skill=FirstGroupSkills.byId("shuo_qiaofan");AbilityRuntime.context(p,skill).memory().until=now+COUNTER_WINDOW_TICKS;
        var data=PlayerDataProvider.get(p);
        data.setBuff("shuo_qiaofan_recast",COUNTER_WINDOW_TICKS);
        data.setBuff(HUD_FOLLOWUP_KEY,FOLLOWUP_WINDOW_TICKS);
        if(data.skillLevel("shuo_jianqie")>0){
            int cd=data.getCooldown("shuo_qiaofan");
            if(cd>0)data.setCooldown("shuo_qiaofan",cd/2);
        }
        ShuoAudio.play(p,"parry");cue(p,COUNTER,6);return true;
    }
    public static void cone(AbilityRuntime.Cast c,double range,double degrees,float amount,int stun){
        cone(c,range,degrees,amount,stun,0,0);
    }
    /** A visual hit requires effective health/shield loss; invulnerability is not an impact. */
    public static boolean physicalHit(AbilityRuntime.Cast c,LivingEntity target,float amount){
        float before=target.getHealth()+ModShieldSystem.value(target);
        c.damage(target,amount,DamageCalc.Kind.PHYSICAL);
        return target.getHealth()+ModShieldSystem.value(target)<before;
    }
    /** 按 DamageCalc 护甲公式补偿无视一定比例目标护甲后的物理伤害。 */
    public static boolean physicalHitArmorPen(AbilityRuntime.Cast c,LivingEntity target,float amount,float ignoreArmorRatio){
        float adjusted=amount;
        if(ignoreArmorRatio>0&&target!=null){
            double armor=DamageCalc.defenseValue(target,DamageCalc.Kind.PHYSICAL);
            double pctPen=Math.clamp(c.player.getAttributeValue(ModAttributes.PERCENT_ARMOR_PEN),0,45);
            double flatPen=c.player.getAttributeValue(ModAttributes.FLAT_ARMOR_PEN);
            double effNormal=Math.max(armor*(1.0-pctPen/100.0)-flatPen,0.0);
            double effPierce=Math.max(armor*(1.0-ignoreArmorRatio)*(1.0-pctPen/100.0)-flatPen,0.0);
            double mNormal=100.0/(100.0+effNormal);
            double mPierce=100.0/(100.0+effPierce);
            if(mNormal>0&&mPierce>mNormal)adjusted=(float)(amount*(mPierce/mNormal));
        }
        return physicalHit(c,target,adjusted);
    }
    public static void cone(AbilityRuntime.Cast c,double range,double degrees,float amount,int stun,float slow,int slowTicks){
        coneAt(c,c.player.position(),c.forward(1),range,degrees,amount,stun,slow,slowTicks);
    }
    /** Fixed spatial cuts do not rotate or follow the caster after being committed. */
    public static Set<UUID> coneAt(AbilityRuntime.Cast c,Vec3 origin,Vec3 facing,double range,double degrees,float amount,int stun,float slow,int slowTicks){
        var hits=new HashSet<UUID>();
        for(var target:c.player.level().getEntitiesOfClass(LivingEntity.class,new net.minecraft.world.phys.AABB(origin,origin).inflate(range,1.5,range),t->!(t instanceof DefenseTowerEntity)&&c.enemy(t))){
            if(!BasicAttackSystem.inMeleeArc(origin,facing,target.getBoundingBox(),range,Math.toRadians(degrees*.5)))continue;
            if(!clearCut(c,origin,target)||!physicalHit(c,target,amount))continue;
            hits.add(target.getUUID());if(stun>0)c.root(target,stun,true);
            ShuoVisuals.hit(c,target);if(slow>0)c.slow(target,slow,slowTicks);
        }
        com.myriad.character.skills.rivet.RivetBarricades.onSkillCone(c, origin, facing, range, degrees);
        ShuoAudio.play(c.player,"slash");return hits;
    }
    public static boolean clearCut(AbilityRuntime.Cast c,Vec3 origin,LivingEntity target){
        var from=origin.add(0,.9,0);var to=target.getBoundingBox().getCenter();
        return c.player.level().clip(new net.minecraft.world.level.ClipContext(from,to,net.minecraft.world.level.ClipContext.Block.COLLIDER,
            net.minecraft.world.level.ClipContext.Fluid.NONE,c.player)).getType()==net.minecraft.world.phys.HitResult.Type.MISS;
    }
    /** Target geometry and the visible strip use the same finite length and half-width. */
    public static Set<UUID> line(AbilityRuntime.Cast c,Vec3 origin,Vec3 facing,double length,double width,float amount){
        var hits=new HashSet<UUID>();var a=origin.add(0,.9,0);var b=a.add(facing.normalize().scale(length));
        com.myriad.character.skills.rivet.RivetBarricades.onSkillLine(c, a, b, width);
        var axis=facing.normalize();var side=new Vec3(axis.z,0,-axis.x);
        for(var t:c.player.level().getEntitiesOfClass(LivingEntity.class,new net.minecraft.world.phys.AABB(a,b).inflate(width,1,width),
                t->!(t instanceof DefenseTowerEntity)&&c.enemy(t))){
            var bounds=t.getBoundingBox().inflate(width,.5,width);
            var box=t.getBoundingBox();var relative=box.getCenter().subtract(a);
            double along=relative.dot(axis),across=relative.dot(side);
            double extAlong=(Math.abs(axis.x)*box.getXsize()+Math.abs(axis.z)*box.getZsize())*.5;
            double extAcross=(Math.abs(side.x)*box.getXsize()+Math.abs(side.z)*box.getZsize())*.5;
            if(along+extAlong<0||along-extAlong>length||Math.abs(across)>width+extAcross)continue;
            if(!(bounds.contains(a)||bounds.clip(a,b).isPresent())||!clearCut(c,origin,t)||!physicalHit(c,t,amount))continue;
            hits.add(t.getUUID());ShuoVisuals.hit(c,t);
        }
        ShuoAudio.play(c.player,"slash");return hits;
    }
}
