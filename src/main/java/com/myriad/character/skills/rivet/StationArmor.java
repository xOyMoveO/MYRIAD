package com.myriad.character.skills.rivet;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.player.ModShieldSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.util.*;

/** Grounded time is cumulative inside the station; damage exhaustion owns the ten-second lock. */
public final class StationArmor extends RivetSkill {
    public static final double ANCHOR_RADIUS = 4;
    public static final int GROUNDED_TICKS = 40, LEAVE_TICKS = 40, BREAK_RECOVERY_TICKS = 200;
    public static final float RETURN_SHIELD_FRACTION = .2f, STRIKE_RESTORE_FRACTION = .5f;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 68, 21.6f, .4f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    private static final class State {
        long last = Long.MIN_VALUE, outside = -1, brokenUntil;
        int grounded;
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
        boolean inside = TacticalAnchor.nearAnchor(c.player, ANCHOR_RADIUS);
        if (!inside) {
            if (state.outside < 0) state.outside = c.now();
            if (c.now() - state.outside >= LEAVE_TICKS) {
                ModShieldSystem.removeSource(c.player, source(c.player));
                state.effectiveLeave = true;
                state.fullRecovery = false;
                state.grounded = 0;
            }
            return;
        }
        state.outside = -1;
        if (c.player.onGround()) state.grounded++;
        if (state.grounded < GROUNDED_TICKS || c.now() < state.brokenUntil) return;
        float full = SHIELD.value(c);
        if (!state.initialized || state.fullRecovery) {
            ModShieldSystem.grant(c.player, source(c.player), full, Integer.MAX_VALUE);
            state.initialized = true;
            state.fullRecovery = false;
            state.effectiveLeave = false;
            RivetVfx.shield(c, c.player, .7);
        } else if (state.effectiveLeave) {
            ModShieldSystem.grantMaxSource(c.player, source(c.player), full * RETURN_SHIELD_FRACTION, Integer.MAX_VALUE);
            state.effectiveLeave = false;
            RivetVfx.shield(c, c.player, .5);
        }
    }
    /** Called when Rivet triggers an anchor strike during a wall slam; restores 50% of full Station Armor shield. */
    public static void onAnchorStrike(ServerPlayer player) {
        var skill = com.myriad.character.FirstGroupSkills.node("rivet", 0);
        if (skill == null || com.myriad.player.PlayerDataProvider.get(player).skillLevel(skill.getId()) <= 0) return;
        var c = AbilityRuntime.context(player, skill);
        float full = SHIELD.value(c);
        float current = ModShieldSystem.sourceValue(player, source(player));
        float restored = Math.min(full, current + full * STRIKE_RESTORE_FRACTION);
        ModShieldSystem.grantMaxSource(player, source(player), restored, Integer.MAX_VALUE);
        var state = STATES.computeIfAbsent(player.getUUID(), ignored -> new State());
        state.initialized = true;
        state.effectiveLeave = false;
        RivetVfx.shield(c, player, .7);
    }
    /** Called only when real damage consumes this exact source, never on expiry or lifecycle removal. */
    public static void shieldBroken(LivingEntity target, String source) {
        if (!(target instanceof ServerPlayer player) || !source.equals(source(player))) return;
        var state = STATES.get(player.getUUID());
        if (state == null) return;
        state.brokenUntil = player.level().getGameTime() + BREAK_RECOVERY_TICKS;
        state.grounded = 0;
        state.fullRecovery = !state.effectiveLeave;
    }
    public static void clear(ServerPlayer player) { STATES.remove(player.getUUID()); ModShieldSystem.removeSource(player, source(player)); }
}
