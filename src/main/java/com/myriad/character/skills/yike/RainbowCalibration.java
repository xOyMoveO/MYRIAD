package com.myriad.character.skills.yike;
import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.*;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;

/** One paid cast can mark each hero up to 1 time (or 2 when refracted/split), even after clearing the stack. */
public final class RainbowCalibration extends AbilitySkill {
    public static final int TRIGGER_MARKS = 3;
    public static final int MARK_WINDOW_TICKS = 80;
    public static final int REFUND_W_COOLDOWN_TICKS = 40;
    public static final String MARKS_COUNTER = "g1_yike_marks";
    public static final String MARK_WINDOW_COUNTER = "g1_yike_mark_window";

    private static final String W_SKILL_ID = "yike_refraction_denial";
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 45, 14, .25f);
    private static final ThreadLocal<Boolean> REFRACTED_HIT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    private static final class Mark {int count;long until;final Map<Integer,Integer> castMarks=new HashMap<>();}
    private static final Map<UUID,Map<UUID,Mark>> MARKS=new HashMap<>();
    public RainbowCalibration(Definition d){super(d);}
    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("trigger_marks", TRIGGER_MARKS,
                "mark_window_seconds", MARK_WINDOW_TICKS / 20.0,
                "w_cooldown_refund_seconds", REFUND_W_COOLDOWN_TICKS / 20.0);
    }
    public static void withRefractedHit(boolean refracted, Runnable action) {
        Boolean prev = REFRACTED_HIT.get();
        REFRACTED_HIT.set(refracted);
        try {
            action.run();
        } finally {
            REFRACTED_HIT.set(prev);
        }
    }
    @Override public void release(AbilityRuntime.Cast c){}
    @Override public void onHit(AbilityRuntime.Hit hit){
        if(hit.basic()||!hit.direct()||!hit.skillId().startsWith("yike_")||AbilityRuntime.sourceCast()<=0)return;
        var paid=FirstGroupSkills.byId(hit.skillId());if(paid==null||paid.getManaCost()<=0)return;
        var c=hit.passiveContext();if(c==null||!c.hero(hit.target()))return;
        var targets=MARKS.computeIfAbsent(c.player.getUUID(),u->new HashMap<>());
        var m=targets.computeIfAbsent(hit.target().getUUID(),u->new Mark());
        int desired=Boolean.TRUE.equals(REFRACTED_HIT.get())?2:1;
        int castId=AbilityRuntime.sourceCast();
        int already=m.castMarks.getOrDefault(castId,0);
        if(already>=desired)return;
        int add=desired-already;
        m.castMarks.put(castId,desired);
        if(c.now()>=m.until)m.count=0;
        m.until=c.now()+MARK_WINDOW_TICKS;
        m.count+=add;
        if(m.count>=TRIGGER_MARKS){
            m.count=0;
            m.until=0;
            c.damage(hit.target(),DAMAGE.value(c),DamageCalc.Kind.MAGIC,false);
            int wCd=c.data.getCooldown(W_SKILL_ID);
            if(wCd>0){
                c.data.setCooldown(W_SKILL_ID,Math.max(0,wCd-REFUND_W_COOLDOWN_TICKS));
            }
            WeaponPosePayload.play(c.player, Move.CALIBRATE, 6);
            YikeVfx.target(c,"mark_burst",hit.target(),.7f,8);
            YikeAudio.play(c.player,"mark",hit.target().position(),.45f,1.25f);
        }else {
            WeaponPosePayload.play(c.player,Move.MARK_TICK,4);
            int visualLife=Math.min(8,Math.max(1,(int)(m.until-c.now())));
            YikeVfx.target(c,"mark_"+Math.min(2,m.count),hit.target(),.7f,visualLife);
        }
        syncHudCounters(c.player,targets,c.now());
    }
    @Override public void tickPassive(AbilityRuntime.Cast c){
        var targets=MARKS.get(c.player.getUUID());if(targets==null){syncHudCounters(c.player,null,c.now());return;}
        // Keep cast identities until ordinary lifecycle cleanup, so expired/cleared stacks do not re-mark a long cast.
        for(var e:targets.entrySet())if(e.getValue().count>0){
            if(c.now()>=e.getValue().until)e.getValue().count=0;
            else if(c.now()%6==0&&c.player.level().getEntity(e.getKey()) instanceof net.minecraft.world.entity.LivingEntity target){
                int visualLife=Math.min(8,Math.max(1,(int)(e.getValue().until-c.now())));
                YikeVfx.target(c,"mark_"+Math.min(2,e.getValue().count),target,.7f,visualLife);
            }
        }
        syncHudCounters(c.player,targets,c.now());
    }
    private static void syncHudCounters(ServerPlayer p, Map<UUID,Mark> targets, long now){
        int maxCount=0;
        int maxWindow=0;
        if(targets!=null){
            for(var m:targets.values()){
                if(m.count>0&&now<m.until){
                    if(m.count>maxCount)maxCount=m.count;
                    int rem=(int)(m.until-now);
                    if(rem>maxWindow)maxWindow=rem;
                }
            }
        }
        var d=PlayerDataProvider.get(p);
        boolean changed=d.getDirectBuff(MARKS_COUNTER)!=maxCount||d.getDirectBuff(MARK_WINDOW_COUNTER)!=maxWindow;
        d.setBuff(MARKS_COUNTER,maxCount);
        d.setBuff(MARK_WINDOW_COUNTER,maxWindow);
        if(changed)PlayerDataProvider.syncToClient(p);
    }
    public static int count(ServerPlayer p,UUID target){var m=MARKS.getOrDefault(p.getUUID(),Map.of()).get(target);return m==null||DuelClock.now(p)>=m.until?0:m.count;}
    public static void clear(ServerPlayer p){
        MARKS.remove(p.getUUID());
        var d=PlayerDataProvider.get(p);
        d.setBuff(MARKS_COUNTER,0);
        d.setBuff(MARK_WINDOW_COUNTER,0);
    }
}
