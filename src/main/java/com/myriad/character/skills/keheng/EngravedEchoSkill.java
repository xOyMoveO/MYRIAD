package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** 被动 A：窃时错拍 — 窃时叠时痕、破招双倍、3 层引爆魔伤并赋予 2 秒 +15% 移速。 */
public final class EngravedEchoSkill extends KehengSkill {
    public static final int WINDOW_TICKS = TimeTheft.MARK_WINDOW_TICKS;
    public static final int TRIGGER_STACKS = TimeTheft.MAX_MARKS;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 55, 16f, .32f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "damage_rank_growth", DAMAGE.rankGrowth(),
                "w_refund", TimeTheft.W_COOLDOWN_REFUND_TICKS / 20.0,
                "q_refund", TimeTheft.Q_COOLDOWN_REFUND_TICKS / 20.0,
                "icd", TimeTheft.HERO_THEFT_ICD_TICKS / 20.0,
                "window", WINDOW_TICKS / 20.0,
                "haste_pct", Math.round(TimeTheft.PA_HASTE_PERCENT * 100),
                "haste_time", TimeTheft.PA_HASTE_TICKS / 20.0);
    }

    public EngravedEchoSkill(Definition d) {
        super(d);
    }

    @Override public void release(AbilityRuntime.Cast c) {}

    public static void detonate(ServerPlayer keheng, LivingEntity target) {
        var skill = FirstGroupSkills.node("keheng", 0);
        if (skill == null) return;
        var c = AbilityRuntime.context(keheng, skill);
        WeaponPosePayload.play(c.player, Move.ECHO, 5);
        KehengVisuals.mark(c, target, TRIGGER_STACKS, 5);
        c.damage(target, DAMAGE.value(c), DamageCalc.Kind.MAGIC, false);
        c.haste(TimeTheft.PA_HASTE_PERCENT, TimeTheft.PA_HASTE_TICKS);
        c.buff("g1_keheng_haste", TimeTheft.PA_HASTE_TICKS);
        com.myriad.player.PlayerDataProvider.syncToClient(keheng);
        KehengAudio.playAt(keheng.level(), target.getBoundingBox().getCenter(), "echo", 0.48f, 1.0f);
    }

    public static void clear(ServerPlayer p) {
        TimeTheft.clear(p);
    }
}
