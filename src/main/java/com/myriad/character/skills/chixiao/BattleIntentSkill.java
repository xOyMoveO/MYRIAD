package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * 被动 A「破阵战意」：
 * - 豪烈势 ≥50 时，近战普攻命中敌方英雄附加 14 + 5(r-1) + 0.16×额外物攻 真实伤害（满 100 势翻倍）；
 * - 通过 E / R 泄出 ≥50 点豪烈势后，立即保留 20 点余势并获得 3 秒 +15% 移速与 +15% 攻速。
 */
public final class BattleIntentSkill extends AbilitySkill {
    public static final int EMPOWERED_THRESHOLD = ChixiaoValor.EMPOWERED_THRESHOLD;
    public static final float FULL_VALOR_MULTIPLIER = 2.0f;
    public static final int RETAINED_VALOR = 20;
    public static final int BURST_TICKS = 60;
    public static final float MOVE_SPEED_BONUS = 0.15f;
    public static final float ATTACK_SPEED_BONUS = 0.15f;
    public static final int HIT_INTERVAL_TICKS = 4;

    private static final AbilityDamageFormula DAMAGE = new AbilityDamageFormula(
            DamageCalc.Kind.TRUE, 14, 5, 0.16f, 0, AbilityDamageFormula.Scaling.BONUS_PHYSICAL, 1, "", 1);

    public BattleIntentSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        if (!c.hero(h.target())) return;
        int valor = ChixiaoValor.valor(h.player());
        if (valor < EMPOWERED_THRESHOLD) return;
        var m = c.memory();
        if (c.now() - m.last < HIT_INTERVAL_TICKS) return;
        m.last = c.now();
        float amount = DAMAGE.value(c) * (valor >= ChixiaoValor.MAX_VALOR ? FULL_VALOR_MULTIPLIER : 1.0f);
        c.damage(h.target(), amount, DAMAGE.kind(), false);
        AbilityVisuals.burst(c, h.target().position().add(0, 0.6, 0), valor >= ChixiaoValor.MAX_VALOR ? 0.95 : 0.7);
    }

    public static void onVent(ServerPlayer player, int vented) {
        if (vented < EMPOWERED_THRESHOLD || !ChixiaoValor.hasSelectedPassive(player, BattleIntentSkill.class)) return;
        AbilitySkill skill = FirstGroupSkills.node("chixiao", 0);
        Cast c = AbilityRuntime.context(player, skill);
        ChixiaoValor.setValor(player, RETAINED_VALOR);
        ChixiaoValor.recordPaRetain(player, RETAINED_VALOR, BURST_TICKS);
        c.haste(MOVE_SPEED_BONUS, BURST_TICKS);
        ChixiaoValor.grantPaAttackSpeed(player, BURST_TICKS);
    }

    @Override
    public void release(Cast c) {}
}
