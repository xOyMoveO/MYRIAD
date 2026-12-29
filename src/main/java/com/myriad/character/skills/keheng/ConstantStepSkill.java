package com.myriad.character.skills.keheng;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.*;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.FirstGroupSkills;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;

/** 被动 B：恒步时护 — 入域 8s ICD 护盾（2.5s）；域内触发窃时每 2s 补 40% 护盾并回复 25 法力。 */
public final class ConstantStepSkill extends KehengSkill {
    public static final int SHIELD_TICKS = 50, COOLDOWN_TICKS = 160, SUSTAIN_COOLDOWN_TICKS = 40;
    public static final float SUSTAIN_SHIELD_RATIO = 0.40f, SUSTAIN_MANA = 25f;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 75, 18, .3f);

    @Override public List<SupportAmount> supportAmounts() { return List.of(SHIELD); }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "shield_duration", SHIELD_TICKS / 20.0,
                "icd", COOLDOWN_TICKS / 20.0,
                "sustain_pct", Math.round(SUSTAIN_SHIELD_RATIO * 100),
                "sustain_mana", SUSTAIN_MANA,
                "sustain_icd", SUSTAIN_COOLDOWN_TICKS / 20.0);
    }

    public ConstantStepSkill(Definition d) { super(d); }

    @Override public void release(AbilityRuntime.Cast c) {}

    public static void entered(ServerPlayer p) {
        var skill = FirstGroupSkills.node("keheng", 1);
        var data = PlayerDataProvider.get(p);
        if (skill == null || data.skillLevel(skill.getId()) <= 0) return;
        var c = AbilityRuntime.context(p, skill);
        if (c.memory().cooldown > c.now()) return;
        c.memory().cooldown = c.now() + COOLDOWN_TICKS;
        c.shield(p, SHIELD.value(c), SHIELD_TICKS);
        WeaponPosePayload.play(p, Move.FIELD_SHIELD, 6);
        KehengVisuals.watchShield(c, SHIELD_TICKS);
        c.buff("g1_keheng_step_cd", COOLDOWN_TICKS);
        KehengAudio.play(p, "shield");
    }

    /** 处于自身缓时域内触发窃时：补充 40% 恒步护盾值并回复 25 点法力（每 2s 至多 1 次）。 */
    public static void onTimeTheft(ServerPlayer p) {
        if (p == null) return;
        var skill = FirstGroupSkills.node("keheng", 1);
        var data = PlayerDataProvider.get(p);
        if (skill == null || data.skillLevel(skill.getId()) <= 0) return;
        long now = DuelClock.now(p);
        if (!KehengTimeFields.insideOwnField(p, now)) return;
        var c = AbilityRuntime.context(p, skill);
        var sustainMem = c.memory("sustain");
        if (sustainMem.cooldown > now) return;
        sustainMem.cooldown = now + SUSTAIN_COOLDOWN_TICKS;

        String source = skill.getId() + "/" + p.getUUID();
        float full = AttributeSpecializations.allySupport(data, p, p, SHIELD.value(c));
        float current = ModShieldSystem.sourceValue(p, source);
        float replenished = Math.min(full, current + full * SUSTAIN_SHIELD_RATIO);
        ModShieldSystem.removeSource(p, source);
        ModShieldSystem.grantMaxSource(p, source, replenished, SHIELD_TICKS, null, p.getUUID());
        AbilityVisuals.shield(c, p);
        AbilityVisuals.maintainShield(c, p, SHIELD_TICKS);
        KehengVisuals.watchShield(c, SHIELD_TICKS);

        float maxMana = (float) p.getAttributeValue(ModAttributes.MAX_MANA);
        data.setMana(Math.min(maxMana, data.getMana() + SUSTAIN_MANA));
        WeaponPosePayload.play(p, Move.FIELD_SHIELD, 6);
        KehengAudio.play(p, "shield");
        PlayerDataProvider.syncToClient(p);
    }
}
