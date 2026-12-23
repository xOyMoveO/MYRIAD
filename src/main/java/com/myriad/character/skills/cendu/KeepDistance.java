package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import java.util.Map;

public final class KeepDistance extends CenduSkill {
    public static final String ID = "cendu_keep_distance";
    public static final float BASIC_REFUND=.5f, BASIC_PERFECT=.75f, SKILL_PERFECT=1.25f;
    public static final int BASE_REFUND_TICKS = 12, RANK_REFUND_TICKS = 4;
    public static final float TIP_DAMAGE_BASE = 0.06f, TIP_DAMAGE_GROWTH = 0.03f;
    public static final float PERFECT_DAMAGE_BASE = 0.10f, PERFECT_DAMAGE_GROWTH = 0.05f;
    KeepDistance(Definition definition) { super(definition); }

    public static int refund(int rank) { return BASE_REFUND_TICKS + RANK_REFUND_TICKS * (Math.max(1, rank) - 1); }
    public static float tipDamageBonus(int rank) { return TIP_DAMAGE_BASE + TIP_DAMAGE_GROWTH * (Math.max(1, rank) - 1); }
    public static float perfectDamageBonus(int rank) { return PERFECT_DAMAGE_BASE + PERFECT_DAMAGE_GROWTH * (Math.max(1, rank) - 1); }

    public static int rank(ServerPlayer player) {
        if (player == null) return 0;
        var data = PlayerDataProvider.get(player);
        return data == null ? 0 : Math.clamp(data.skillLevel(ID), 0, 5);
    }

    public static boolean isLearned(ServerPlayer player) {
        return rank(player) > 0;
    }

    public static float damageMultiplier(ServerPlayer player, TideRange.Zone zone) {
        int lv = rank(player);
        if (lv <= 0 || zone == null) return 1.0f;
        return switch (zone) {
            case PERFECT -> 1.0f + perfectDamageBonus(lv);
            case TIP -> 1.0f + tipDamageBonus(lv);
            default -> 1.0f;
        };
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "refund", refund(rank) / 20.0,
                "maxRefund", refund(maxRank()) / 20.0,
                "tipBonus", Math.round(tipDamageBonus(rank) * 100),
                "maxTipBonus", Math.round(tipDamageBonus(maxRank()) * 100),
                "perfectBonus", Math.round(perfectDamageBonus(rank) * 100),
                "maxPerfectBonus", Math.round(perfectDamageBonus(maxRank()) * 100));
    }
    @Override public void release(Cast c) {
        refund(c,false,false);
    }

    static void refund(Cast c,boolean basic,boolean perfect) {
        int remaining = c.data.getCooldown(YieldShore.ID);
        if (remaining <= 0) return;
        float factor=basic ? (perfect ? BASIC_PERFECT : BASIC_REFUND) : (perfect ? SKILL_PERFECT : 1);
        c.data.setCooldown(YieldShore.ID, Math.max(0, remaining - Math.round(refund(c.rank)*factor)));
        CenduVfx.refund(c);
    }
}
