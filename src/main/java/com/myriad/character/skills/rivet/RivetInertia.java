package com.myriad.character.skills.rivet;

import com.myriad.game.duel.DuelClock;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 铆钉【惯性重锤】与【护盾重压】状态管理。
 */
public final class RivetInertia {
    public static final int INERTIA_TICKS = 32;
    public static final int SHIELD_CRUSH_TICKS = 120;
    public static final float CRUSH_CAP = .08f;
    public static final float SHIELD_CRUSH_RATIO = 0.35f;

    public static final String BUFF_INERTIA = "g1_rivet_inertia";
    public static final String BUFF_SHIELD_CRUSH = "g1_rivet_shield_crush";

    private static final class State {
        boolean towing;
        double distance;
        TowCable.Pull pull;
        long inertiaUntil;
        long shieldCrushUntil;
        float crushDamage;
        boolean syncedInertia;
        boolean syncedShieldCrush;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    private RivetInertia() {}

    private static State state(ServerPlayer player) {
        return STATES.computeIfAbsent(player.getUUID(), ignored -> new State());
    }

    static TowCable.Pull pull(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        return s == null ? null : s.pull;
    }

    static void detach(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        if (s != null) s.pull = null;
    }

    public static int tier(double distance) { return distance < 2 ? 1 : distance < 5 ? 2 : 3; }

    public static int tier(ServerPlayer player) {
        return hasInertia(player) ? tier(state(player).distance) : 0;
    }

    static void advance(ServerPlayer player, double distance) {
        State s = state(player);
        s.distance += distance;
        sync(player, s);
    }

    static void beginTow(ServerPlayer player, TowCable.Pull pull) {
        if (player == null) return;
        State s = state(player);
        s.towing = true;
        s.inertiaUntil = 0;
        s.pull = pull;
        s.distance = 0;
        sync(player, s);
    }

    public static void endTow(ServerPlayer player, boolean grantAfterWindow) {
        if (player == null) return;
        State s = STATES.get(player.getUUID());
        if (s == null || !s.towing) return;
        s.towing = false;
        s.inertiaUntil = grantAfterWindow ? DuelClock.now(player) + INERTIA_TICKS : 0;
        sync(player, s);
    }

    public static boolean isTowing(ServerPlayer player) {
        if (player == null) return false;
        State s = STATES.get(player.getUUID());
        return s != null && s.towing;
    }

    public static boolean hasInertia(ServerPlayer player) {
        if (player == null) return false;
        State s = STATES.get(player.getUUID());
        return s != null && (s.towing || DuelClock.now(player) < s.inertiaUntil);
    }

    public static void grantShieldCrush(ServerPlayer player) {
        if (player == null) return;
        State s = state(player);
        s.crushDamage = Math.min(player.getMaxHealth() * CRUSH_CAP,
                com.myriad.player.ModShieldSystem.value(player) * SHIELD_CRUSH_RATIO);
        s.shieldCrushUntil = DuelClock.now(player) + SHIELD_CRUSH_TICKS;
        sync(player, s);
    }

    public static float consumeShieldCrush(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        if (s == null || DuelClock.now(player) >= s.shieldCrushUntil) return 0;
        float damage = s.crushDamage;
        s.shieldCrushUntil = 0;
        sync(player, s);
        return damage;
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        State s = STATES.get(player.getUUID());
        if (s == null) return;
        sync(player, s);
    }

    private static void sync(ServerPlayer player, State s) {
        long now = DuelClock.now(player);
        int inertia = s.towing ? INERTIA_TICKS : (int) Math.max(0, s.inertiaUntil - now);
        int crush = (int) Math.max(0, s.shieldCrushUntil - now);
        if (crush == 0) s.crushDamage = 0;
        float cap = Math.max(1f, player.getMaxHealth() * CRUSH_CAP);
        int crushDmg = crush > 0 ? Math.max(0, Math.round(s.crushDamage)) : 0;
        int crushPct = crush > 0 ? Math.clamp(Math.round(s.crushDamage * 100f / cap), 1, 100) : 0;
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_INERTIA, inertia);
        data.setBuff("g1_rivet_towing", s.towing ? 1 : 0);
        data.setBuff("g1_rivet_tier", inertia > 0 ? tier(s.distance) : 0);
        data.setBuff("g1_rivet_travel", inertia > 0 ? (int)(s.distance * 10) : 0);
        data.setBuff(BUFF_SHIELD_CRUSH, crush);
        data.setBuff("g1_rivet_shield_crush_dmg", crushDmg);
        data.setBuff("g1_rivet_shield_crush_pct", crushPct);
        boolean inActive = inertia > 0;
        boolean crActive = crush > 0;
        if (s.syncedInertia != inActive || s.syncedShieldCrush != crActive) {
            s.syncedInertia = inActive;
            s.syncedShieldCrush = crActive;
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        var pull = pull(player);
        if (pull != null) pull.finish(false);
        STATES.remove(player.getUUID());
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_INERTIA, 0);
        data.setBuff("g1_rivet_towing", 0);
        data.setBuff("g1_rivet_tier", 0);
        data.setBuff("g1_rivet_travel", 0);
        data.setBuff(BUFF_SHIELD_CRUSH, 0);
        data.setBuff("g1_rivet_shield_crush_dmg", 0);
        data.setBuff("g1_rivet_shield_crush_pct", 0);
    }

    public static void clearAll() {
        STATES.clear();
    }
}
