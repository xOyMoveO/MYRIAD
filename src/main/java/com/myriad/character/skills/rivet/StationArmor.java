package com.myriad.character.skills.rivet;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.player.ModShieldSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.util.*;

/** Grounded time is cumulative inside the station; damage exhaustion owns the ten-second lock. */
public final class StationArmor extends RivetSkill {
    public static final int DEFENSE_TICKS = 80;
    public static final double DEFENSE_FACTOR = .7;
    public static final double ANCHOR_RADIUS = 4;
    public static final int GROUNDED_TICKS = 40, LEAVE_TICKS = 40, BREAK_RECOVERY_TICKS = 200;
    public static final float RETURN_SHIELD_FRACTION = .4f, STRIKE_RESTORE_FRACTION = .5f;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 68, 21.6f, .4f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    /** One synchronized counter carries stage (0–4), exact whole percent and the independent brace flag. */
    public record Display(int stage, int percent, boolean fortified) {
        public static final String KEY = "g1_rivet_armor";
        public static Display decode(int value) {
            return new Display(value % 1000 / 101, value % 1000 % 101, value >= 1000);
        }
        int counter() { return (fortified ? 1000 : 0) + stage * 101 + percent; }
        int visual() { return (fortified ? 50 : 0) + stage * 10 + (percent + 24) / 25; }
    }

    private static final class State {
        long last = Long.MIN_VALUE, outside = -1, brokenUntil;
        int grounded, anchorTicks, coreTicks;
        TacticalAnchor.Anchor anchor;
        net.minecraft.world.phys.Vec3 core;
        boolean initialized, effectiveLeave, fullRecovery;
    }
    private static final Map<UUID, State> STATES = new HashMap<>();
    public StationArmor(Definition definition) { super(definition); }
    @Override public void release(AbilityRuntime.Cast c) { }
    public static String source(ServerPlayer owner) { return "rivet_station_armor/" + owner.getUUID(); }
    @Override public void tickPassive(AbilityRuntime.Cast c) {
        var state = STATES.computeIfAbsent(c.player.getUUID(), ignored -> new State());
        if (state.last == c.now()) return;
        state.last = c.now();
        var anchor = TacticalAnchor.nearAnchor(c.player, ANCHOR_RADIUS) ? TacticalAnchor.anchor(c.player) : null;
        var core = HoldProtocol.contains(c.player, c.player.position()) ? HoldProtocol.center(c.player) : null;
        // Track continuous residence independently, without double-counting shared shield progress.
        if (state.anchor != anchor) state.anchorTicks = 0;
        if (state.core != core) state.coreTicks = 0;
        state.anchor = anchor;
        state.core = core;
        boolean inside = anchor != null || core != null;
        if (state.outside >= 0 && c.now() - state.outside >= LEAVE_TICKS && !state.effectiveLeave) {
            ModShieldSystem.removeSource(c.player, source(c.player));
            state.effectiveLeave = true;
            state.grounded = 0;
        }
        if (!inside) {
            if (state.outside < 0) state.outside = c.now();
            publish(c, state);
            return;
        }
        state.outside = -1;
        boolean wasFortified = fortified(c.player);
        if (c.player.onGround()) {
            state.grounded = Math.min(GROUNDED_TICKS, state.grounded + 1);
            if (anchor != null) state.anchorTicks = Math.min(DEFENSE_TICKS, state.anchorTicks + 1);
            if (core != null) state.coreTicks = Math.min(DEFENSE_TICKS, state.coreTicks + 1);
        }
        if (state.grounded >= GROUNDED_TICKS && c.now() >= state.brokenUntil && c.player.onGround()) {
            recover(c, state);
        }
        if (!wasFortified && fortified(c.player)) {
            RivetAudio.play(c.player, "armor_fortify");
        }
        publish(c, state);
    }
    public static boolean fortified(LivingEntity target) {
        if (!(target instanceof ServerPlayer player)) return false;
        State state = STATES.get(player.getUUID());
        return state != null && ModShieldSystem.sourceValue(player, source(player)) > 0
                && (state.anchorTicks >= DEFENSE_TICKS && state.anchor == TacticalAnchor.anchor(player) && TacticalAnchor.nearAnchor(player, ANCHOR_RADIUS)
                || state.coreTicks >= DEFENSE_TICKS && state.core == HoldProtocol.center(player) && HoldProtocol.contains(player, player.position()));
    }
    private static void publish(AbilityRuntime.Cast c, State state) {
        float amount = ModShieldSystem.sourceValue(c.player, source(c.player));
        int percent = amount <= 0 ? 0 : Math.clamp(Math.round(100 * amount / SHIELD.value(c)), 1, 100);
        int stage = state.anchor == null && state.core == null ? 0 : Math.min(4, state.grounded / 10);
        int residenceTicks = Math.max(state.anchorTicks, state.coreTicks);
        int groundedSync = state.anchor == null && state.core == null ? 0 : Math.max(state.grounded, residenceTicks);
        int shieldInt = Math.max(0, Math.round(amount));
        var display = new Display(stage, percent, fortified(c.player));
        boolean changed = c.data.getDirectBuff(Display.KEY) != display.counter()
                || c.data.getDirectBuff("g1_rivet_grounded") != groundedSync
                || c.data.getDirectBuff("g1_rivet_station_shield") != shieldInt;
        if (changed) {
            c.data.setBuff(Display.KEY, display.counter());
            c.data.setBuff("g1_rivet_grounded", groundedSync);
            c.data.setBuff("g1_rivet_station_shield", shieldInt);
            com.myriad.player.PlayerDataProvider.syncToClient(c.player);
        }
        if (stage > 0 && (changed || c.now() % 5 == 0)) {
            com.myriad.character.ability.AbilityVisuals.following(c,
                    com.myriad.character.ability.AbilityVfxGeometry.SHIELD, c.player, .65, display.visual(), 6);
        }
    }
    private static void recover(AbilityRuntime.Cast c, State state) {
        float full = SHIELD.value(c);
        if (!state.initialized || state.fullRecovery) {
            ModShieldSystem.grant(c.player, source(c.player), full, Integer.MAX_VALUE);
            state.initialized = true;
            state.fullRecovery = false;
            state.effectiveLeave = false;
            RivetAudio.play(c.player, "armor_lock");
            RivetVfx.shield(c, c.player, .7);
        } else if (state.effectiveLeave) {
            ModShieldSystem.grantMaxSource(c.player, source(c.player), full * RETURN_SHIELD_FRACTION, Integer.MAX_VALUE);
            state.effectiveLeave = false;
            RivetAudio.play(c.player, "mech_latch");
            RivetVfx.shield(c, c.player, .5);
        }
    }
    /** Called when Rivet triggers an anchor strike during a wall slam; restores 50% of full Station Armor shield. */
    public static boolean onAnchorStrike(ServerPlayer player) {
        var skill = com.myriad.character.FirstGroupSkills.node("rivet", 0);
        if (skill == null || com.myriad.player.PlayerDataProvider.get(player).skillLevel(skill.getId()) <= 0) return false;
        var c = AbilityRuntime.context(player, skill);
        float full = SHIELD.value(c);
        float current = ModShieldSystem.sourceValue(player, source(player));
        float restored = Math.min(full, current + full * STRIKE_RESTORE_FRACTION);
        ModShieldSystem.grantMaxSource(player, source(player), restored, Integer.MAX_VALUE);
        var state = STATES.computeIfAbsent(player.getUUID(), ignored -> new State());
        state.effectiveLeave = false;
        publish(c, state);
        RivetVfx.shield(c, player, .7);
        return restored > current;
    }
    /** Called only when real damage consumes this exact source, never on expiry or lifecycle removal. */
    public static void shieldBroken(LivingEntity target, String source) {
        if (!(target instanceof ServerPlayer player) || !source.equals(source(player))) return;
        var state = STATES.get(player.getUUID());
        if (state == null) return;
        state.brokenUntil = DuelClock.now(player) + BREAK_RECOVERY_TICKS;
        state.anchorTicks = state.coreTicks = 0;
        state.fullRecovery = true;
        RivetAudio.play(player, "armor_break");
        com.myriad.combat.DamageContext.playedShieldBreak(player);
    }
    public static void clear(ServerPlayer player) {
        STATES.remove(player.getUUID());
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setBuff(Display.KEY, 0);
        data.setBuff("g1_rivet_grounded", 0);
        data.setBuff("g1_rivet_station_shield", 0);
        ModShieldSystem.removeSource(player, source(player));
    }
}
