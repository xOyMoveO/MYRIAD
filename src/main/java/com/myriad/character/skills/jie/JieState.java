package com.myriad.character.skills.jie;

import com.myriad.game.duel.DuelClock;
import net.minecraft.world.phys.Vec3;

import com.myriad.character.ability.ActionTime;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/** Owned by the server tick and cleared alongside AbilityRuntime's actor. */
public final class JieState {
    private static final Map<UUID, JieState> STATES = new HashMap<>();
    long nextVoice;
    int step, recoveryTotal = 20;
    long comboUntil, crescentUntil, barrierUntil;
    double recovery;
    boolean casting;
    RiftWalk.Trip trip;
    MoonHunt.Sequence hunt;
    MoonHook.Mark hook;
    com.myriad.character.ability.AbilityRuntime.Cast barrierCast;
    RiftBarrier.Seam seam;
    final java.util.List<RiftBarrier.Wave> waves = new java.util.ArrayList<>();
    long untargetableUntil;
    final java.util.ArrayDeque<Long> kills = new java.util.ArrayDeque<>();
    private record Pair(Entity from, Entity to) {}
    private static final ThreadLocal<Pair> ATTACHED = new ThreadLocal<>();
    private record Slow(float rate,long end) {}
    private final Map<UUID,Slow> slows = new HashMap<>();

    static JieState find(ServerPlayer p) { return STATES.get(p.getUUID()); }

    static void slow(com.myriad.character.ability.AbilityRuntime.Cast c,net.minecraft.world.entity.LivingEntity t,
                     float amount,int ticks) {
        var state=of(c.player);
        var old=state.slows.get(t.getUUID());
        if(old!=null && old.end>c.now() && old.rate>amount)return;
        state.slows.put(t.getUUID(),new Slow(amount,c.now()+ticks));
        // Use one modifier per owner so the barrier and ring never multiply each other.
        var source=com.myriad.character.FirstGroupSkills.byId("jie_liubai");
        com.myriad.character.ability.AbilityRuntime.context(c.player,source).slow(t,amount,ticks);
    }

    public static void attached(Entity owner,Entity target,Runnable tick) {
        var saved=ATTACHED.get();
        ATTACHED.set(new Pair(owner,target));
        try { tick.run(); } finally {
            if (saved==null) ATTACHED.remove(); else ATTACHED.set(saved);
        }
    }

    static void changeLayer(ServerPlayer p) {
        var state=find(p);
        if (state==null) return;
        state.barrierUntil=0;
        state.barrierCast=null;
        state.seam=null;
        state.waves.clear();
        RiftBarrier.clearAttackSpeed(p);
        PlayerDataProvider.get(p).setBuff("jie_barrier_wave",0);
        if(state.hunt!=null)state.hunt.finish(state);
    }

    void refreshKills(ServerPlayer p,long now) {
        int count=kills.size();
        while(!kills.isEmpty() && now-kills.peek()>=200)kills.remove();
        if (count==0) return;
        var d=PlayerDataProvider.get(p);
        for (int i=1;i<=5;i++) d.setBuff("jie_chain_"+i,i==Math.min(5,kills.size()) ?
                (int)(kills.getLast()+200-now) : 0);
    }

    public static boolean innerKey(ServerPlayer p, com.myriad.character.ability.AbilitySkill skill) {
        var room=SolitarySky.layer(p);
        return room!=null && room.owner==p && skill.getId().equals("jie_ruxi");
    }

    public static boolean isolated(Entity p) { return outside(p) || SolitarySky.layer(p)!=null; }
    public static boolean hiddenFromLock(Entity p) {
        var state=p instanceof ServerPlayer actor ? find(actor):null;
        return state!=null && state.untargetableUntil > DuelClock.now(p);
    }

    public static double duelBonus(ServerPlayer p, Entity target, boolean basic, String source) {
        var room=SolitarySky.layer(p);
        if(room==null || room.owner!=p || room.enemy!=target || !basic && !"jie_gouyue".equals(source)
                && !"jie_tanyue".equals(source) && !"jie_hengguan".equals(source)) return 1;
        return switch(room.c.rank) { case 1 -> 1.10; case 2 -> 1.12; default -> 1.15; };
    }

    static JieState of(ServerPlayer p) {
        return STATES.computeIfAbsent(p.getUUID(), key -> new JieState());
    }

    static boolean busy(ServerPlayer p) {
        var s = STATES.get(p.getUUID());
        return s != null && (s.casting || s.trip != null);
    }

    /** Owner-only, sampled at emission. A breath is a sound marker two blocks away, never a target. */
    public record RiftCue(Vec3 point, long tick, boolean ripple) {}

    public static RiftCue riftCue(ServerPlayer player) {
        var state = find(player);
        var trip = state == null ? null : state.trip;
        if (trip == null || trip.exit != null || trip.inner) return null;
        long now = DuelClock.now(player);
        if (trip.ripple != null && now - trip.ripple.tick() < 18) return trip.ripple;
        return trip.breath != null && now - trip.breath.tick() < 12 ? trip.breath : null;
    }

    public static boolean outside(Entity actor) {
        if (!(actor instanceof ServerPlayer)) return false;
        var s = STATES.get(actor.getUUID());
        return s != null && s.trip != null;
    }

    public static boolean canPhase(ServerPlayer p) {
        var s = STATES.get(p.getUUID());
        return s != null && s.trip != null && s.trip.exit == null;
    }

    public static boolean together(Entity a, Entity b) {
        if(a==b)return true;
        var pair=ATTACHED.get();
        if(pair!=null && pair.from==a && pair.to==b)return true;
        return !outside(a) && !outside(b) && SolitarySky.layer(a)==SolitarySky.layer(b);
    }

    static void preview(com.myriad.character.ability.AbilityRuntime.Cast c, Vec3 from, Vec3 to,
                        double radius, double angle) {
        var packet = new com.myriad.network.payload.AbilityVfxPayload(c.player.getId(), -1, 16, c.skill.index(),
                com.myriad.character.ability.AbilityVfxGeometry.RETICLE, from, to, (float) radius, (float) angle,
                4, c.wallTime(), true);
        com.myriad.network.Packets.sendToPlayer(c.player, packet);
    }

    public static void tick(ServerPlayer p) {
        var room=SolitarySky.layer(p);
        if(room!=null)room.update(DuelClock.now(p));
        var s = STATES.get(p.getUUID());
        if (s == null) return;
        if (!"jie".equals(PlayerDataProvider.get(p).getCharacterId())) {
            clear(p);
            return;
        }
        long now = DuelClock.now(p);
        s.recovery = Math.max(0, s.recovery - ActionTime.multiplier(p.getUUID(), now));
        s.slows.values().removeIf(v->v.end<=now);
        s.refreshKills(p,now);
        if (s.trip != null) s.trip.tick(s, now);
        if (s.hunt != null && now > s.hunt.until) s.hunt.finish(s);
        if (s.hook != null) s.hook.tick(s, now);
        if (s.barrierUntil > 0 && now >= s.barrierUntil) {
            s.barrierUntil = 0;
            s.barrierCast = null;
            RiftBarrier.clearAttackSpeed(p);
            PlayerDataProvider.get(p).setBuff("jie_barrier_wave", 0);
        }
        if (!s.casting && s.trip == null && !p.isSpectator() && p.isAlive()) {
            if (s.hunt != null) s.hunt.preview();
            if (s.barrierCast != null) RiftBarrier.preview(s.barrierCast, s.crescentUntil > now);
        }
        if (s.seam != null && now >= s.seam.until) s.seam = null;
        if (!s.waves.isEmpty()) s.waves.removeIf(w -> !w.tick(now));
    }

    public static void reconnect(ServerPlayer oldPlayer, ServerPlayer player) {
        var room = SolitarySky.layer(player);
        if (room != null) {
            if (room.owner == oldPlayer) room.owner = player;
            if (room.enemy == oldPlayer) room.enemy = player;
        }
        var s = find(player);
        for (var state : STATES.values()) {
            if (state.hook != null && state.hook.target == oldPlayer) state.hook.target = player;
        }
        if (s != null && s.trip != null) s.trip.p = player;
    }

    public static void clear(ServerPlayer p) {
        var room=SolitarySky.layer(p);
        if (room!=null) room.close();
        var s = STATES.remove(p.getUUID());
        if (s == null) return;
        if (s.trip != null) s.trip.close();
        RiftBarrier.clearAttackSpeed(p);
        if(s.hunt!=null) for(UUID id:s.hunt.both) PlayerDataProvider.get(p).setBuff("jie_mark_"+id,0);
        var data = PlayerDataProvider.get(p);
        data.setBuff("jie_crescent", 0);
        data.setBuff("jie_third", 0);
        data.setBuff("jie_hunt_recast",0);
        data.setBuff("jie_hunt_second",0);
        data.setBuff("jie_hook_recast",0);
        data.setBuff("jie_barrier_wave",0);
        data.setBuff("jie_fold_lock",0);
        data.setBuff("jie_reset",0);
        for(int i=1;i<=5;i++)data.setBuff("jie_chain_"+i,0);
    }
}
