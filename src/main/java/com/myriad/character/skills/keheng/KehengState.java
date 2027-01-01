package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.duel.DuelClock;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;

/** The server owns the queue. Only the next validated input survives a short cast lock. */
public final class KehengState {
    private static final Map<UUID,KehengState> STATES = new HashMap<>();
    private record Input(int index, long until, LivingEntity target) {}
    private Input next;
    private long hiddenUntil, lockUntil;
    boolean cutting, basic;
    int charges = 2, recovery;
    long nextCharge, nextBlink, lastTick = Long.MIN_VALUE;
    ActionTime.Progress attack;
    final Deque<BeyondOneSecondSkill.Sample> history = new ArrayDeque<>();
    Runnable interrupt;
    final List<EngravedEchoSkill.Forecast> echoes=new ArrayList<>();

    static KehengState of(ServerPlayer p) {
        return STATES.computeIfAbsent(p.getUUID(), k -> new KehengState());
    }
    public static int charges(ServerPlayer p) {
        var s = STATES.get(p.getUUID());
        return s == null ? 2 : s.charges;
    }
    public static boolean hidden(net.minecraft.world.entity.Entity entity) {
        if (!(entity instanceof ServerPlayer p)) return false;
        var s = STATES.get(p.getUUID());
        return s != null && s.hiddenUntil > DuelClock.now(p);
    }
    static void vanish(Cast c, int ticks) {
        var state = of(c.player);
        state.hiddenUntil = Math.max(state.hiddenUntil,c.now()+ticks);
        state.lockUntil = Math.max(state.lockUntil,state.hiddenUntil);
        c.buff("g1_keheng_vanish",ticks);
    }
    static boolean interrupted(ServerPlayer p) {
        return PlayerDataProvider.get(p).getBuff("g1_stun")>0 || SilenceSystem.isSilenced(p);
    }
    public static boolean busy(ServerPlayer p, int index) {
        var s = STATES.get(p.getUUID());
        return s != null && (s.basic || s.lockUntil>DuelClock.now(p) || s.interrupt!=null
                || s.cutting && index!=3 && index!=6) || AbilityRuntime.channeling(p);
    }
    public static boolean blocked(Cast c) { return buffer(c.player,c.skill.index()); }
    static boolean buffer(ServerPlayer p, int index) {
        var s = of(p);
        if (!busy(p,index)) { s.next = null; return false; }
        if (!interrupted(p) && (index!=3 || PlayerDataProvider.get(p).getBuff("g1_root")==0)) {
            var target = index==4 || index==-1 ? KehengBasic.pick(p,index==-1) : null;
            if(index==4 && target==null)return true;
            s.next = new Input(index,DuelClock.now(p)+3,target);
        }
        return true;
    }
    public static void tick(ServerPlayer p) {
        var d=PlayerDataProvider.get(p);
        if (!"keheng".equals(d.getCharacterId())) return;
        var s=of(p);
        long now=DuelClock.now(p);
        if (s.lastTick==now) return;
        s.lastTick=now;
        if (s.attack!=null && s.attack.advance(now,ActionTime.multiplier(p.getUUID(),now),s.recovery)) s.attack=null;
        OffbeatStepSkill.recharge(p,s,now);
        BeyondOneSecondSkill.sample(p,s,now);
        var input=s.next;
        if (input==null) return;
        if (interrupted(p) || now>input.until || input.target!=null && (!input.target.isAlive()
                || input.target!=KehengBasic.pick(p,input.index==-1))) { s.next=null; return; }
        if (busy(p,input.index)) return;
        s.next=null;
        if (input.index==-1) BasicAttackSystem.tryAttack(p,-1);
        else SkillSystem.cast(p,FirstGroupSkills.node("keheng",input.index).slot());
    }
    public static void clear(ServerPlayer p) { clear(p,false); }
    public static void clear(ServerPlayer p, boolean died) {
        var s=STATES.remove(p.getUUID());
        if (s==null) return;
        if (died && s.interrupt!=null) s.interrupt.run();
        var data=PlayerDataProvider.get(p);
        for(String id:List.of("period","charges","vanish","heal","field","echo","preview","rewind","recharge"))
            data.setBuff("g1_keheng_"+id,0);
    }
    static void clearAll(){STATES.clear();}
}
