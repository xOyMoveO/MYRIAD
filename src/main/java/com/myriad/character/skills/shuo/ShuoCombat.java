package com.myriad.character.skills.shuo;
import com.myriad.game.duel.DuelClock;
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
    public static final int INPUT_TICKS = 3;
    public static final int GUARD_TICKS = 7, COUNTER_WINDOW_TICKS = 80, RIPOSTE_READY_TICKS = 140;
    public static final int FOLLOWUP_WINDOW_TICKS = 50, PERFECT_FOLLOWUP = 60, PERFECT_TICKS = 3;
    public static final int PERFECT_GAUGE=50, GUARD_GAUGE=30, GRAZE_GAUGE=15, FULL_MOON_GAUGE=30, CANCEL_COOLDOWN=30;
    public static final float FULL_MOON_SHIELD=.06f, GRAZE_REFUND=.20f;
    public static final float PERFECT_REFUND=.65f, PERFECT_DAMAGE=1.15f, MOON_FLASH=.25f;
    public static final float EMPOWERED_WINDUP_SCALE = .50f;
    public static final int GAUGE_MAX = 100, GAUGE_PER_TICK = 2, SHEATHE_TICKS = 8;
    public static final double GUARD_HALF_ANGLE_DEGREES = 65;
    public static final float JIANQIE_PARRY_COOLDOWN_REDUCTION = .50f;
    public static final String HUD_FOLLOWUP_KEY = "g1_shuo_followup";
    public record DrawResult(float bonus, boolean empowered) {}
    private static final class State {
        final ShuoBasicCombo combo=new ShuoBasicCombo();
        boolean drawn,charging,perfect,moonFlash,lastEmpowered;
        net.minecraft.world.phys.AABB vacated;
        Pending queued;
        long counterHit = -100, lastAction = -1, lastFinisher = -100;
        boolean readyPose;
        int windupTicks;
        ActionTime.Progress sheath,busy;
        int busyTicks,sheathTicks,moonReward;
        Runnable afterLock;
        long guardUntil,riposteUntil,followupUntil,lastTick=-1,bonusTick=-1;
        int gauge,chargeSkill=-1;
        float basicBonus;
        Object level;
    }
    private ShuoCombat(){}
    private static State state(ServerPlayer p){var s=STATES.computeIfAbsent(p,k->new State());if(s.level!=p.level()){s=new State();s.level=p.level();STATES.put(p,s);}return s;}
    public static boolean isShuo(ServerPlayer p){return "shuo".equals(PlayerDataProvider.get(p).getCharacterId());}
    public static boolean blocked(ServerPlayer p){if(!isShuo(p))return false;var s=state(p);advance(p,s);return CrescentGesture.waiting(p)||s.charging||s.sheath!=null||s.busy!=null||AbilityRuntime.moving(p);}

    private record Pending(AbilitySkill skill, CrescentGesture gesture, long ready, long expires, boolean recast) {}

    /** Only the first two prepared cuts open another link. The opener can be accelerated. */
    public static boolean buffer(AbilityRuntime.Cast c, boolean affordable, long ready) {
        if (!isShuo(c.player) || interrupted(c.player)) return false;
        var s = state(c.player);
        double window = INPUT_TICKS * ActionTime.multiplier(c.player.getUUID(), c.now());
        var cut = AbilityRuntime.winding(c.player);
        boolean recast = false;
        if (s.sheath != null) {
            if (s.sheathTicks - s.sheath.completed() > window) return false;
        } else if (cut != null && cut.skill instanceof CanYueSkill && cut.memory().tag.startsWith("sheathed")
                && cut.memory().count <= 2 && s.windupTicks * (1 - cut.windupProgress()) <= window) {
            recast = c.skill == cut.skill;
        } else return false;
        if (!recast && !affordable) return false;
        reserve(c, recast ? c.now() : ready, recast);
        return true;
    }

    public static boolean bufferCounter(AbilityRuntime.Cast c, long ready) {
        if (!isShuo(c.player) || interrupted(c.player) || c.now() - state(c.player).counterHit >= INPUT_TICKS
                || ready > c.now() + INPUT_TICKS) return false;
        reserve(c, ready, false);
        return true;
    }

    private static void reserve(AbilityRuntime.Cast c, long ready, boolean recast) {
        var gesture = c.skill instanceof CanYueSkill ? CrescentGesture.accepted(c.player) : null;
        state(c.player).queued = new Pending(c.skill, gesture, ready, c.now() + INPUT_TICKS, recast);
    }

    public static void cancelInput(ServerPlayer p) {
        discardInput(p);
        if(CrescentGesture.waiting(p)){
            CrescentGesture.cancel(p);
            CanYueSkill.display(AbilityRuntime.context(p,FirstGroupSkills.node("shuo",7)),-1,0);
            cue(p,CANCEL,0);
        }
    }
    public static void discardInput(ServerPlayer p) {
        var s = STATES.get(p);
        if (s != null) s.queued = null;
    }

    private static void releaseInput(ServerPlayer p, State s, long now) {
        var next = s.queued;
        if (next == null) return;
        if (interrupted(p) || now > next.expires || !AbilityRuntime.valid(p)) {
            s.queued = null;
            return;
        }
        if (now < next.ready || s.sheath != null || s.charging || CrescentGesture.waiting(p)) return;
        s.queued = null;
        var data = PlayerDataProvider.get(p);
        if (FirstGroupSkills.resolve(CharacterType.SHUO, next.skill.slot(), data.getSkillLevels()) != next.skill) return;
        if (next.recast && !next.skill.recastAvailable(AbilityRuntime.context(p, next.skill))) return;
        if (next.gesture != null) next.gesture.cast(p);
        else com.myriad.character.SkillSystem.cast(p, next.skill.slot());
    }
    public static boolean drawn(ServerPlayer p){return state(p).drawn;}
    static boolean lastDrawEmpowered(ServerPlayer p){return state(p).lastEmpowered;}
    public static int gauge(ServerPlayer p){return state(p).gauge;}
    public static boolean inFollowupWindow(ServerPlayer p){var s=state(p);return s.followupUntil>DuelClock.now(p);}
    public static boolean hasEmpoweredDraw(ServerPlayer p){
        var s=state(p);if(s.drawn)return false;
        var d=PlayerDataProvider.get(p);var passive=FirstGroupSkills.selected("shuo",0,d.getSkillLevels());
        if(passive==null||d.skillLevel(passive.getId())<=0)return false;
        if(passive instanceof CangFengSkill)return s.gauge>=GAUGE_MAX;
        return passive instanceof JianQieSkill&&s.riposteUntil>DuelClock.now(p);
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
        if(old<GAUGE_MAX&&s.gauge==GAUGE_MAX){ShuoVisuals.body(p,0,ShuoSkillVfx.READY,12);ShuoAudio.play(p,"ready");}
        d.setBuff("g1_shuo_gauge",s.gauge);
    }
    public static void introduce(ServerPlayer p) {
        state(p).lastAction = DuelClock.now(p);
        WeaponPosePayload.play(p, Move.IAI_PICK, 32);
    }
    static void finisher(ServerPlayer p) {
        var s = state(p);
        long now = DuelClock.now(p);
        if (now - s.lastFinisher < 10) return;
        s.lastFinisher = now;
        ShuoAudio.play(p,"kill");
        ShuoVisuals.body(p,6,ShuoSkillVfx.FINISH,10);
        WeaponPosePayload.play(p,Move.IAI_FINISH,18);
        PlayerDataProvider.get(p).setBuff("g1_shuo_finish",12);
    }
    public static void cue(ServerPlayer p,int action,int ticks){int token=SEQUENCE.updateAndGet(v->v==Integer.MAX_VALUE?1:v+1);Packets.sendToPlayer(p,new ShuoViewPayload(action,ticks,p.level().getGameTime(),token));
        var s=state(p);
        s.lastAction=DuelClock.now(p);
        s.readyPose=false;
        var move=switch(action){
            case MOON_FIRST -> Move.FIRST; case MOON_SECOND -> Move.SECOND; case MOON_THIRD -> Move.THIRD;
            case RETURNING_MOON -> Move.FINAL; case PURSUIT -> Move.PURSUE; case SHEATHE -> Move.SHEATHE;
            case CANCEL -> Move.RELAX; case CHARGE -> Move.MOON_READY;
            case GUARD,COUNTER -> Move.IAI_GUARD;
            case RIPOSTE -> Move.IAI_RIPOSTE;
            case RETREAT,FLASH -> Move.IAI_DASH;
            case DRAW,CUT_DOWN -> Move.IAI_LOW;
            case CUT_LEFT,BASIC_RETURN -> Move.IAI_BACK;
            case BASIC_RISE -> Move.IAI_RISE;
            case CUT_RIGHT,BASIC_SWEEP -> Move.IAI_SWEEP;
            default -> null;
        };
        if(move!=null)WeaponPosePayload.play(p,move,action==MOON_FIRST||action==MOON_SECOND?40:Math.max(3,ticks));
    }
    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        var state = STATES.remove(previous);
        if (state != null) STATES.put(player, state);
        CrescentGesture.reconnect(previous, player);
    }

    public static void clear(ServerPlayer p){
        CrescentGesture.clear(p);
        ShuoBladeMarks.clear(p);
        ShuoWeaponState.sync(p,false);
        if(STATES.containsKey(p)&&p.connection!=null)cue(p,CANCEL,0);
        STATES.remove(p);
        var d=PlayerDataProvider.get(p);for(String key:List.of("g1_shuo_perfect","g1_shuo_finish","g1_shuo_moon_gold","g1_shuo_recent","g1_shuo_eclipse","g1_shuo_drawn","g1_shuo_gauge","g1_shuo_ready","g1_shuo_sheathing",HUD_FOLLOWUP_KEY,ShuoBladeMarks.HUD_COUNT_KEY,"shuo_qiaofan_recast","shuo_canyue_recast","g1_shuo_moon_0","g1_shuo_moon_1","g1_shuo_moon_2","g1_shuo_moon_3"))d.setBuff(key,0);
    }
    public static void tick(ServerPlayer p){if(!isShuo(p))return;
        var s=state(p);long now=DuelClock.now(p);
        advance(p,s);
        if(s.charging&&!AbilityRuntime.channeling(p)){s.charging=false;s.busy=null;ShuoVisuals.cancel(p,s.chargeSkill);s.chargeSkill=-1;cue(p,CANCEL,0);}
        if(PlayerDataProvider.get(p).getBuff("g1_stun")>0){if(s.guardUntil>now)ShuoVisuals.cancel(p,3);s.guardUntil=0;s.riposteUntil=0;s.followupUntil=0;closeCounter(p);if(s.sheath!=null){s.sheath=null;cue(p,CANCEL,0);}}
        if(s.guardUntil>now)ShuoVisuals.guard(p);
        if(s.guardUntil==now&&now>0){ShuoVisuals.cancel(p,3);cue(p,CANCEL,0);s.guardUntil=0;}
        if (s.chargeSkill==6 || s.afterLock!=null || AbilityRuntime.moving(p) && PlayerDataProvider.get(p).getBuff("g1_shuo_eclipse")>0)
            PlayerDataProvider.get(p).setBuff("g1_shuo_eclipse",4);
        else PlayerDataProvider.get(p).setBuff("g1_shuo_eclipse",0);
        ShuoBladeMarks.tick(p);
        releaseInput(p,s,now);
        var d=PlayerDataProvider.get(p);d.setBuff("g1_shuo_drawn",s.drawn?2:0);d.setBuff("g1_shuo_gauge",s.gauge);
        if (s.lastAction < 0) {
            s.lastAction=now;
            WeaponPosePayload.play(p, Move.IAI_SPAWN, 18);
        }
        boolean combat=PlayerDataProvider.isInCombat(now,d.getLastCombatGameTime());
        boolean ready=hasEmpoweredDraw(p);
        if (now-s.lastAction>=260 && !combat && !interrupted(p) && !blocked(p) && !p.isSprinting()) {
            WeaponPosePayload.play(p,Move.IAI_WATCH,44);
            s.lastAction=now;
            s.readyPose=false;
        } else if (ready && !s.readyPose && now-s.lastAction>12 && !blocked(p)) {
            WeaponPosePayload.play(p,Move.IAI_READY,240);
            s.readyPose=true;
        } else if (!ready) s.readyPose=false;
        if(combat||now-s.lastAction<20||s.charging||s.sheath!=null) d.setBuff("g1_shuo_recent",40);
        ShuoWeaponState.sync(p,s.drawn);
        d.setBuff("g1_shuo_sheathing",s.sheath==null?0:Math.max(1,(int)Math.ceil((s.sheathTicks-s.sheath.completed())/ActionTime.multiplier(p.getUUID(),now))));d.setBuff("g1_shuo_ready",(int)Math.max(0,s.riposteUntil-now));
        d.setBuff("g1_shuo_perfect",s.perfect && s.followupUntil>now?(int)(s.followupUntil-now):0);
        d.setBuff(HUD_FOLLOWUP_KEY,s.followupUntil>now?(int)Math.min(Integer.MAX_VALUE,s.followupUntil-now):0);
    }
    private static void advance(ServerPlayer p,State s){long now=DuelClock.now(p);double rate=ActionTime.multiplier(p.getUUID(),now);
        if(s.busy!=null&&s.busy.advance(now,rate,s.busyTicks))s.busy=null;
        if(s.sheath==null)return;
        if(interrupted(p)){
            s.sheath=null;s.afterLock=null;s.queued=null;s.moonReward=0;
            ShuoVisuals.cancel(p,2);cue(p,CANCEL,0);return;
        }
        if(!s.sheath.advance(now,rate,s.sheathTicks))return;
        Runnable finish=s.afterLock;
        s.sheath=null;s.afterLock=null;s.drawn=false;s.gauge=0;
        ShuoWeaponState.sync(p,false);
        ShuoAudio.play(p,"sheathe");
        ShuoBladeMarks.detonateAll(p,true);
        if(s.moonReward>0) rewardLock(p,0);
        if(finish!=null)finish.run();
    }
    static void rewardLock(ServerPlayer p,int heroes) {
        var s=state(p);
        addGauge(p,Math.min(50,s.moonReward+Math.min(3,heroes)*10));
        s.moonReward=0;
    }
    static void fullMoon(AbilityRuntime.Cast c) {
        c.shield(c.player,c.player.getMaxHealth()*FULL_MOON_SHIELD,40);
        if(c.data.skillLevel("shuo_cangfeng")>0) state(c.player).moonReward=FULL_MOON_GAUGE;
        else if(c.data.skillLevel("shuo_jianqie")>0) refund(c.player,"shuo_qiaofan",.25f);
    }
    static void refund(ServerPlayer p,String id,float fraction){
        var data=PlayerDataProvider.get(p);
        data.setCooldown(id,Math.round(data.getCooldown(id)*(1-fraction)));
    }
    public static void chargeEdge(ServerPlayer p){var s=state(p);long now=DuelClock.now(p);if(s.lastTick==now)return;s.lastTick=now;
        if(!s.drawn&&s.guardUntil<=now&&!interrupted(p)&&!blocked(p))addGauge(p,GAUGE_PER_TICK);
        PlayerDataProvider.get(p).setBuff("g1_shuo_gauge",s.gauge);
    }
    public static void windup(AbilityRuntime.Cast c,int ticks,Runnable fire){
        if(ticks<=0){c.offensiveAction();fire.run();return;}
        var s=state(c.player);s.charging=true;s.windupTicks=ticks;
        s.chargeSkill=c.skill.index();
        ShuoVisuals.charge(c,Math.min(120,(int)Math.ceil(ticks/ActionTime.multiplier(c.player.getUUID(),c.now()))));
        if(s.chargeSkill>=4&&s.chargeSkill<=6)c.whileActive(120,age->{
            if(!s.charging||AbilityRuntime.winding(c.player)!=c)return false;
            if(age%2==0){
                ShuoVisuals.cancel(c.player,c.skill.index());
                ShuoVisuals.charge(c,3);
            }
            return true;
        });
        cue(c.player,CHARGE,ticks);ShuoAudio.play(c.player,c.skill.index()==6?"silent":"charge");
        c.windup(ticks,0,()->{s.charging=false;s.chargeSkill=-1;ShuoVisuals.cancel(c.player,c.skill.index());c.offensiveAction();fire.run();});
    }
    public static float draw(ServerPlayer p,int action,int ticks){return drawEx(p,action,ticks).bonus();}
    public static float previewDrawBonus(ServerPlayer p) { return pendingDraw(p).bonus(); }
    private static DrawResult pendingDraw(ServerPlayer p){
        var s=state(p);float bonus=0;boolean empowered=false;var d=PlayerDataProvider.get(p);long now=DuelClock.now(p);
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
        var result=pendingDraw(p);s.lastEmpowered=result.empowered();
        var passive=FirstGroupSkills.selected("shuo",0,d.getSkillLevels());
        int passiveIndex=passive==null?-1:passive.index();
        s.drawn=true;s.charging=false;s.sheath=null;s.gauge=0;s.riposteUntil=0;s.followupUntil=0;
        ShuoWeaponState.sync(p,true);
        s.guardUntil=0;closeCounter(p);d.setBuff("g1_shuo_perfect",0);d.setBuff("g1_shuo_ready",0);d.setBuff("g1_shuo_gauge",0);d.setBuff("g1_shuo_drawn",2);d.setBuff(HUD_FOLLOWUP_KEY,0);
        if(!basicAction(action))s.combo.reset();
        cue(p,action,ticks);if(action>=MOON_FIRST && action<=MOON_THIRD)ShuoAudio.play(p,"moon_"+(action-MOON_FIRST+1));
        else if(!basicAction(action))ShuoAudio.play(p,action==FLASH?"flash":"draw");
        if(result.bonus()>0||result.empowered())ShuoVisuals.body(p,Math.max(0,passiveIndex),ShuoSkillVfx.EMPOWER,8);return result;
    }
    /** 鞘返二段反击结算：命中后瞬速归鞘保留满势/见切并刷新追拔窗口，挥空则正常进入出鞘态。 */
    public static void completeCounter(ServerPlayer p,int action,int ticks,boolean hit){
        var s=state(p);var d=PlayerDataProvider.get(p);long now=DuelClock.now(p);
        s.guardUntil=0;s.charging=false;s.sheath=null;s.combo.reset();
        s.counterHit=hit?now:-100;
        if(hit){
            s.drawn=false;
            s.followupUntil=now+followupTicks(p);
            ShuoWeaponState.sync(p,false);
            d.setBuff("g1_shuo_drawn",0);
            d.setBuff("g1_shuo_perfect",s.perfect?PERFECT_FOLLOWUP:0);
            d.setBuff(HUD_FOLLOWUP_KEY,followupTicks(p));
            cue(p,RIPOSTE,ticks);
            ShuoVisuals.body(p,3,ShuoSkillVfx.EMPOWER,6);ShuoAudio.play(p,"pursuit");ShuoAudio.play(p,"sheathe");
            ShuoBladeMarks.detonateAll(p,true);
        }else{
            s.drawn=true;s.gauge=0;s.riposteUntil=0;s.followupUntil=0;
            ShuoWeaponState.sync(p,true);
            d.setBuff("g1_shuo_drawn",2);
            d.setBuff("g1_shuo_gauge",0);
            d.setBuff("g1_shuo_ready",0);
            d.setBuff("g1_shuo_perfect",0);
            d.setBuff(HUD_FOLLOWUP_KEY,0);
            cue(p,action,ticks);
            ShuoAudio.play(p,"draw");
        }
    }
    public static void basic(ServerPlayer p){if(!isShuo(p))return;var s=state(p);s.queued=null;boolean wasDrawn=s.drawn;
        int action=s.combo.select(DuelClock.now(p),wasDrawn);s.moonFlash=!wasDrawn&&s.gauge==GAUGE_MAX;
        s.basicBonus=draw(p,action,s.moonFlash?6:9);s.bonusTick=DuelClock.now(p);
        ShuoAudio.play(p,!wasDrawn?"draw":switch(action){
            case BASIC_RISE->"cut_rise";case BASIC_SWEEP->"cut_sweep";case BASIC_RETURN->"cut_return";default->"cut_down";
        });
        ShuoVisuals.basic(p,wasDrawn,action);
    }
    public static void basicExtra(AbilityRuntime.Hit hit,AbilitySkill passive){if(!hit.basic()||!isShuo(hit.player()))return;
        var s=state(hit.player());if(s.bonusTick!=DuelClock.now(hit.player())||s.basicBonus<=0)return;
        float amount=s.basicBonus;s.basicBonus=0;
        if(s.moonFlash && passive instanceof CangFengSkill){
            var facing=hit.player().getLookAngle().multiply(1,0,1).normalize();
            var at=hit.target().getBoundingBox().getCenter().add(facing.scale(.43));
            ShuoVisuals.send(hit.player(),ShuoVisuals.recipe(hit.player().getId(),-1,0,ShuoSkillVfx.FLASH_CUT,
                    at,at.add(facing),.65f,3,hit.player().level().getGameTime()));
            ShuoBladeMarks.apply(AbilityRuntime.context(hit.player(),passive),hit.target(),
                    (float)hit.player().getAttributeValue(ModAttributes.PHYSICAL_ATTACK)*MOON_FLASH,0,0);
        }
        float before=hit.target().getHealth()+ModShieldSystem.value(hit.target());
        AbilityRuntime.context(hit.player(),passive).damage(hit.target(),amount,DamageCalc.Kind.PHYSICAL,false);
        if(hit.target().getHealth()+ModShieldSystem.value(hit.target())<before)ShuoVisuals.contact(hit.player(),passive.index(),hit.target(),.7f);
    }
    static boolean interrupted(ServerPlayer p){
        var data=PlayerDataProvider.get(p);
        return data.getBuff("g1_stun")>0 || data.getBuff("g1_root")>0 || SilenceSystem.isSilenced(p);
    }
    public static boolean requestSheathe(ServerPlayer p){
        if(!AbilityRuntime.valid(p)||!isShuo(p))return false;
        var state=state(p);
        if(state.charging&&(state.chargeSkill==4||state.chargeSkill==5)&&AbilityRuntime.channeling(p)&&!interrupted(p)){
            var skill=FirstGroupSkills.node("shuo",state.chargeSkill);
            var data=PlayerDataProvider.get(p);
            AbilityRuntime.cancel(p);
            if(!com.myriad.game.training.TrainingMode.isNoMana(p))
                data.setMana(data.getMana()+skill.manaCost(AbilityRuntime.context(p,skill).rank));
            if(!com.myriad.game.training.TrainingMode.isNoCooldown(p))data.setCooldown(skill.getId(),CANCEL_COOLDOWN);
            ShuoVisuals.cancel(p,state.chargeSkill);
            state.charging=false;state.chargeSkill=-1;cue(p,CANCEL,0);PlayerDataProvider.syncToClient(p);
            return true;
        }
        if(blocked(p)||AbilityRuntime.channeling(p)||AbilityRuntime.moving(p)||PlayerDataProvider.get(p).getBuff("g1_stun")>0||!state(p).drawn)return false;
        sheathe(p);return true;
    }
    public static void sheathe(ServerPlayer p){sheathe(p,SHEATHE_TICKS,null);}
    static void sheathe(ServerPlayer p,int ticks,Runnable afterLock){if(!AbilityRuntime.valid(p)||!isShuo(p))return;var s=state(p);var moon=AbilityRuntime.context(p,FirstGroupSkills.node("shuo",7));
        moon.memory().until=0;moon.memory().count=0;moon.memory().targets.clear();
        moon.buff("g1_shuo_moon_gold",0);moon.buff("shuo_canyue_recast",0);CanYueSkill.display(moon,-1,0);discardInput(p);
        s.sheathTicks=ticks;s.afterLock=afterLock;s.charging=false;s.sheath=new ActionTime.Progress(DuelClock.now(p));s.busy=null;
        ShuoVisuals.body(p,2,ShuoSkillVfx.SHEATHING,ticks);
        s.combo.reset();
        ShuoAudio.play(p,"friction");cue(p,SHEATHE,ticks);PlayerDataProvider.get(p).setBuff("g1_shuo_sheathing",ticks);}
    public static void motion(ServerPlayer p,int ticks){var s=state(p);s.vacated=p.getBoundingBox();s.busy=new ActionTime.Progress(DuelClock.now(p));s.busyTicks=ticks;cue(p,RETREAT,ticks);ShuoAudio.play(p,"step");}
    /** Called only for a traversed, unobstructed projectile segment after hit testing. */
    public static void missedSegment(ServerPlayer source,Vec3 from,Vec3 to,double padding){
        for(var p:source.level().players()){
            var s=STATES.get(p);
            if(s==null||s.vacated==null||s.busy==null||!AbilityRuntime.moving(p)||interrupted(p)
                    ||!SkillTargets.enemy(source,p)||s.vacated.intersects(p.getBoundingBox()))continue;
            var current=p.getBoundingBox().inflate(padding);
            if(current.contains(from)||current.clip(from,to).isPresent()||s.vacated.clip(from,to).isEmpty())continue;
            // A projectile still approaching the new body can yet hit. Require it to have passed.
            if(to.subtract(from).dot(to.subtract(current.getCenter()))<=0)continue;
            s.vacated=null;
            refund(p,"shuo_nadao",GRAZE_REFUND);
            if(PlayerDataProvider.get(p).skillLevel("shuo_jianqie")>0)ShuoVisuals.guard(p);
            else if(s.drawn)s.moonReward+=GRAZE_GAUGE;
            else addGauge(p,GRAZE_GAUGE);
            ShuoAudio.play(p,"graze");
            ShuoVisuals.body(p,2,ShuoSkillVfx.PARRY,4);
        }
    }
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
    static boolean perfect(ServerPlayer p){return state(p).perfect;}
    private static int followupTicks(ServerPlayer p){return perfect(p)?PERFECT_FOLLOWUP:FOLLOWUP_WINDOW_TICKS;}
    private static void closeCounter(ServerPlayer p){
        AbilityRuntime.context(p,FirstGroupSkills.node("shuo",3)).memory().until=0;
        PlayerDataProvider.get(p).setBuff("shuo_qiaofan_recast",0);
    }
    public static boolean parry(ServerPlayer p,DamageSource source,DamageCalc.Kind kind){
        if(!isShuo(p)||!AbilityRuntime.valid(p)||kind==DamageCalc.Kind.TRUE)return false;
        var s=state(p);long now=DuelClock.now(p);
        if(s.guardUntil<=now||PlayerDataProvider.get(p).getBuff("g1_stun")>0||!(source.getEntity() instanceof LivingEntity enemy)||enemy instanceof DefenseTowerEntity||!SkillTargets.enemy(p,enemy))return false;
        Vec3 toward=enemy.position().subtract(p.position()).multiply(1,0,1).normalize();
        Vec3 facing=p.getLookAngle().multiply(1,0,1).normalize();if(toward.dot(facing)<Math.cos(Math.toRadians(GUARD_HALF_ANGLE_DEGREES)))return false;
        s.perfect=s.guardUntil-now>GUARD_TICKS-PERFECT_TICKS;
        s.guardUntil=0;
        s.riposteUntil=PlayerDataProvider.get(p).skillLevel("shuo_jianqie")>0?now+RIPOSTE_READY_TICKS:0;
        s.followupUntil=now+followupTicks(p);
        addGauge(p,s.perfect?PERFECT_GAUGE:GUARD_GAUGE);
        ShuoVisuals.cancel(p,3);
        var impact=p.position().add(0,1.05,0).add(toward.scale(.9));
        ShuoVisuals.send(p,ShuoVisuals.recipe(p.getId(),p.getId(),3,ShuoSkillVfx.PARRY,
                impact,impact.add(toward),.6f,s.perfect?4:8,now));
        var skill=FirstGroupSkills.byId("shuo_qiaofan");AbilityRuntime.context(p,skill).memory().until=now+COUNTER_WINDOW_TICKS;
        var data=PlayerDataProvider.get(p);
        data.setBuff("shuo_qiaofan_recast",COUNTER_WINDOW_TICKS);
        data.setBuff("g1_shuo_perfect",s.perfect?PERFECT_FOLLOWUP:0);
        data.setBuff(HUD_FOLLOWUP_KEY,followupTicks(p));
        if(data.skillLevel("shuo_jianqie")>0){
            refund(p,"shuo_qiaofan",s.perfect?PERFECT_REFUND:JIANQIE_PARRY_COOLDOWN_REDUCTION);
        }
        ShuoAudio.play(p,s.perfect?"perfect":"parry");cue(p,COUNTER,6);return true;
    }
    public static void cone(AbilityRuntime.Cast c,double range,double degrees,float amount,int stun){
        cone(c,range,degrees,amount,stun,0,0);
    }
    /** A visual hit requires effective health/shield loss; invulnerability is not an impact. */
    public static boolean physicalHit(AbilityRuntime.Cast c,LivingEntity target,float amount){
        float shield=ModShieldSystem.value(target);
        float before=target.getHealth()+shield;
        boolean hero=c.skill.isUltimate() && target instanceof ServerPlayer victim && target.isAlive() && c.enemy(target)
                && !com.myriad.game.HeroRespawnSystem.isWaiting(victim);
        boolean dummy=com.myriad.game.arena.JiarenManager.isJiaren(target.getUUID());
        float tracked=dummy?com.myriad.game.arena.JiarenManager.hp(target.getUUID()):0;
        boolean confirmed=c.damage(target,amount,DamageCalc.Kind.PHYSICAL);

        if(hero && (!target.isAlive() || com.myriad.game.HeroRespawnSystem.isWaiting((ServerPlayer)target)))finisher(c.player);
        return confirmed || target.getHealth()+ModShieldSystem.value(target)<before
                || dummy && tracked!=com.myriad.game.arena.JiarenManager.hp(target.getUUID());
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
        if(c.skill.index()!=7)ShuoAudio.play(c.player,c.skill.index()==5?"reverse":"slash");return hits;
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
        if(c.skill.index()!=7)ShuoAudio.play(c.player,c.skill.index()==5?"reverse":"slash");return hits;
    }
}
