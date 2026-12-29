package com.myriad.character.skills.yike;
import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.*;
import com.myriad.character.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Rolling horizontal path length, rather than net displacement or stance transitions. */
public final class SteadyBarrier extends AbilitySkill {
    public static final int PATH_WINDOW_TICKS = 30;
    public static final double MAX_PATH_BLOCKS = 2.0;
    public static final int INTERNAL_COOLDOWN_TICKS = 160;
    public static final int SHIELD_TICKS = 60;
    public static final double PRISM_RESONANCE_RADIUS = 6.0;
    public static final float PRISM_SHIELD_BONUS = 1.30f;
    public static final float PRISM_MANA_RESTORE = 10.0f;

    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 65, 18, .25f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    private record Step(long time,double distance){}
    private static final class State {
        Vec3 position;
        long last = Long.MIN_VALUE, started, ready, shieldUntil;
        int lastCastId = -1, lastManaCastId = -1;
        float baseAmount;
        boolean boosted;
        final Deque<Step> path = new ArrayDeque<>();
    }
    private static final Map<UUID,State> STATES=new HashMap<>();
    public SteadyBarrier(Definition d){super(d);}
    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("path_window_seconds", PATH_WINDOW_TICKS / 20.0,
                "max_path_blocks", MAX_PATH_BLOCKS,
                "shield_seconds", SHIELD_TICKS / 20.0,
                "internal_cooldown_seconds", INTERNAL_COOLDOWN_TICKS / 20.0,
                "prism_radius_blocks", PRISM_RESONANCE_RADIUS,
                "prism_shield_bonus_percent", (PRISM_SHIELD_BONUS - 1.0f) * 100.0,
                "prism_mana_restore", PRISM_MANA_RESTORE);
    }
    @Override public void release(AbilityRuntime.Cast c){}
    private static State sample(ServerPlayer p){
        long now=DuelClock.now(p);var s=STATES.computeIfAbsent(p.getUUID(),u->{var n=new State();n.started=now;n.position=p.position();return n;});
        if(now!=s.last){double distance=p.position().subtract(s.position).multiply(1,0,1).length();s.path.addLast(new Step(now,distance));s.position=p.position();s.last=now;}
        while(!s.path.isEmpty()&&s.path.peekFirst().time<=now-PATH_WINDOW_TICKS)s.path.removeFirst();return s;
    }
    public static boolean ready(ServerPlayer p){var s=sample(p);return DuelClock.now(p)-s.started>=PATH_WINDOW_TICKS&&DuelClock.now(p)>=s.ready&&s.path.stream().mapToDouble(Step::distance).sum()<=MAX_PATH_BLOCKS + 1E-6;}
    public static int cooldown(ServerPlayer p){var s=STATES.get(p.getUUID());return s==null?0:(int)Math.max(0,s.ready-DuelClock.now(p));}
    private static boolean nearFriendlyPrism(ServerPlayer p){
        double maxSqr = PRISM_RESONANCE_RADIUS * PRISM_RESONANCE_RADIUS;
        for(var prism : RefractionPrisms.active(p)){
            if(prism.pos().distanceToSqr(p.position()) <= maxSqr)return true;
        }
        return false;
    }
    private static void restoreMana(ServerPlayer p, float amount){
        var d = PlayerDataProvider.get(p);
        double max = p.getAttributeValue(ModAttributes.MAX_MANA);
        d.setMana((float) Math.min(max, d.getMana() + amount));
        PlayerDataProvider.syncToClient(p);
    }
    @Override public void tickPassive(AbilityRuntime.Cast c){sample(c.player);}
    @Override public void onCast(AbilityRuntime.Cast cast){
        if(!cast.committed()||cast.skill.isPassive()||!ready(cast.player))return;
        var c=AbilityRuntime.context(cast.player,this);var s=sample(c.player);
        long now=c.now();
        boolean nearPrism=nearFriendlyPrism(c.player);
        float base=SHIELD.value(c);
        float amount=nearPrism?base*PRISM_SHIELD_BONUS:base;
        s.ready=now+INTERNAL_COOLDOWN_TICKS;
        s.lastCastId=cast.castId();
        s.baseAmount=base;
        s.shieldUntil=now+SHIELD_TICKS;
        s.boosted=nearPrism;
        c.shield(c.player,amount,SHIELD_TICKS);
        if(nearPrism){
            s.lastManaCastId=cast.castId();
            restoreMana(c.player,PRISM_MANA_RESTORE);
        }
        WeaponPosePayload.play(c.player, Move.BARRIER, 6);
        YikeVfx.target(c,"barrier",c.player,nearPrism?.88f:.7f,SHIELD_TICKS);
        YikeAudio.play(c.player,"barrier",c.player.position(),.4f,nearPrism?1.15f:1f);
    }
    /** 炮台姿态下折射炮弹命中敌方英雄时触发稳态共鸣（+30% 护盾并回复 10 法力）。 */
    public static void onRefractedStanceHit(AbilityRuntime.Cast shellCast, boolean hitHero){
        if(!hitHero||shellCast==null||shellCast.player==null)return;
        ServerPlayer p=shellCast.player;
        var data=PlayerDataProvider.get(p);
        if(!"yike".equals(data.getCharacterId()))return;
        AbilitySkill selected=FirstGroupSkills.selected("yike",0,data.getSkillLevels());
        if(!(selected instanceof SteadyBarrier)||data.skillLevel(selected.getId())<=0)return;
        var c=AbilityRuntime.context(p,selected);
        var s=sample(p);
        long now=c.now();
        if(s.lastManaCastId!=shellCast.castId()){
            s.lastManaCastId=shellCast.castId();
            restoreMana(p,PRISM_MANA_RESTORE);
        }
        if(s.lastCastId==shellCast.castId()&&!s.boosted&&now<s.shieldUntil){
            int remaining=(int)(s.shieldUntil-now);
            c.shield(p,s.baseAmount*PRISM_SHIELD_BONUS,remaining);
            s.boosted=true;
            WeaponPosePayload.play(p, Move.BARRIER, 6);
            YikeVfx.target(c,"barrier",p,.88f,Math.max(1,remaining));
            YikeAudio.play(p,"barrier",p.position(),.4f,1.18f);
        }else if(ready(p)){
            float base=SHIELD.value(c);
            s.ready=now+INTERNAL_COOLDOWN_TICKS;
            s.lastCastId=shellCast.castId();
            s.baseAmount=base;
            s.shieldUntil=now+SHIELD_TICKS;
            s.boosted=true;
            c.shield(p,base*PRISM_SHIELD_BONUS,SHIELD_TICKS);
            WeaponPosePayload.play(p, Move.BARRIER, 6);
            YikeVfx.target(c,"barrier",p,.88f,SHIELD_TICKS);
            YikeAudio.play(p,"barrier",p.position(),.4f,1.15f);
        }
    }
    public static void clear(ServerPlayer p){STATES.remove(p.getUUID());com.myriad.player.ModShieldSystem.removeSource(p,"yike_steady_barrier/"+p.getUUID());}
}
