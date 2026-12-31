package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** R-B 灵契同舟：双源 7 格群盾加速 + 4 秒免蓝二段「同舟牵引」（0.4s 拉回契约队友并净化双方减速/禁锢刷新 3s 护盾，单人 6 格滑撤兜底）。 */
public final class CovenantShelterSkill extends AbilitySkill {
    public static final double ALLY_RANGE = 7.0;
    public static final int SHIELD_TICKS = 100;
    public static final float HASTE = 0.25f;
    public static final int HASTE_TICKS = 60;
    public static final int RECAST_WINDOW_TICKS = 80;
    public static final int RECAST_SHIELD_TICKS = 60;
    public static final double SELF_RETREAT_RANGE = 6.0;
    public static final int SELF_RETREAT_TICKS = 8;
    public static final float SELF_SHIELD_RATIO = .65f;
    public static final float RECAST_SHIELD_RATIO = .65f;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 140f, 48f, 0.42f);

    public CovenantShelterSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "allyRange", ALLY_RANGE,
                "shieldSeconds", SHIELD_TICKS / 20.0,
                "hastePercent", Math.round(100 * HASTE),
                "hasteSeconds", HASTE_TICKS / 20.0,
                "recastSeconds", RECAST_WINDOW_TICKS / 20.0,
                "pullSeconds", CovenantLink.PULL_TICKS / 20.0,
                "recastShieldSeconds", RECAST_SHIELD_TICKS / 20.0,
                "retreatRange", SELF_RETREAT_RANGE,
                "selfShieldPercent", Math.round(100 * SELF_SHIELD_RATIO),
                "recastShieldPercent", Math.round(100 * RECAST_SHIELD_RATIO));
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public void release(Cast c) {
        List<ServerPlayer> selfAllies = c.allies(c.player.position(), ALLY_RANGE);
        CovenantLink.bindNearestIfAbsent(c.player, selfAllies, c.player.position());

        ServerPlayer linked = CovenantLink.activeAlly(c.player);
        Set<ServerPlayer> recipients = new HashSet<>(selfAllies);
        if (linked != null) {
            recipients.addAll(c.allies(linked.position(), ALLY_RANGE));
        }

        float amount = SHIELD.value(c);
        for (ServerPlayer ally : recipients) {
            c.shield(ally, amount * (ally == c.player ? SELF_SHIELD_RATIO : 1f), SHIELD_TICKS);
            c.slow(ally, -HASTE, HASTE_TICKS);
        }

        if (linked != null) {
            AbilityVisuals.field(c, linked.position(), ALLY_RANGE, 24);
        }

        CovenantLink.openRescueWindow(c.player, RECAST_WINDOW_TICKS, amount * RECAST_SHIELD_RATIO, RECAST_SHIELD_TICKS);
    }

    @Override
    public boolean recastAvailable(Cast c) {
        return CovenantLink.canRecastRescue(c.player);
    }

    @Override
    public boolean recastWhileMoving() {
        return true;
    }

    @Override
    public boolean recastWhileRooted() {
        return true;
    }

    @Override
    public void recast(Cast c) {
        if (CovenantLink.tryStartAllyRescue(c)) {
            WarSpiritHandCues.follow(c);
            com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.RECAST_LIFT, 10);
            return;
        }
        // 单人或无可用契约队友：向面朝方向 6 格云光滑撤并刷新 3 秒护盾
        float amount = CovenantLink.consumeRescueWindow(c.player) * SELF_SHIELD_RATIO;
        c.shield(c.player, amount, RECAST_SHIELD_TICKS);
        AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, c.player, .75, SpiritCues.REFRESH, 10);
        WarSpiritHandCues.follow(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.RECAST_LIFT, 10);
        if (c.data.getBuff("g1_root") == 0 && c.data.getBuff("g1_stun") == 0) {
            c.actionDash(c.forward(SELF_RETREAT_RANGE), SELF_RETREAT_TICKS, 0, (t, first) -> {}, () -> {}, false, false);
        }
    }

    @Override
    public void present(Cast c) {
        WarSpiritHandCues.cast(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.DOME, 12);
        AbilityVisuals.field(c, c.player.position(), ALLY_RANGE, 24);
    }
}
