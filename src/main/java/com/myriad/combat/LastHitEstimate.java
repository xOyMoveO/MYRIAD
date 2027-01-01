package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.qinuo.QinuoState;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.chixiao.WarBladeSkill;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.character.skills.tianxing.ThunderResonanceSkill;
import com.myriad.character.skills.lingyuan.SwordHeartSkill;
import com.myriad.character.skills.lingyuan.SwordResonanceSkill;
import com.myriad.character.skills.rivet.BreachRhythm;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.sulan.LingFengBiaoJiSkill;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.game.lane.LaneSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Read-only estimate for the next full basic. Never roll RNG, spend a proc or run onHit. */
public final class LastHitEstimate {
    private LastHitEstimate() {}

    public static float damage(ServerPlayer player, LivingEntity target) {
        if (!SkillTargets.enemy(player, target)) return 0;
        if (LaneSystem.canExecuteMinion(player, target)) return LaneSystem.health(target);
        var data = PlayerDataProvider.get(player);
        var id = data.getCharacterId();
        boolean magic = MagicBullet.isMage(player);
        var kind = magic ? DamageCalc.Kind.MAGIC : DamageCalc.Kind.PHYSICAL;
        float raw = magic ? MagicBullet.rawDamage(CharacterType.byId(id), player.getAttributeValue(ModAttributes.SPELL_POWER))
                : (float)player.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
        if ("keheng".equals(id)) { kind = DamageCalc.Kind.MAGIC; raw = com.myriad.character.skills.keheng.KehengBasic.raw(player, target); }
        else if ("luoxia".equals(id)) raw = LuoxiaBow.previewBasicDamage(player, target, raw);
        else if (!magic && !"yike".equals(id) && !"keheng".equals(id)) {
            if ("qinuo".equals(id)) {
                raw = QinuoState.previewBasicDamage(player, player.getAttributeValue(ModAttributes.PHYSICAL_ATTACK));
            } else {
                raw *= .95f; // minimum melee roll
                if (player.fallDistance > 0) raw *= 1.1f;
            }
            if (player.getAttributeValue(ModAttributes.CRIT_CHANCE) >= 100)
                raw *= (float)(DamageCalc.effectiveCritDamage(player) / 100);
        }
        float base = DamageCalc.applyMitigation(player, target, raw, kind);
        base *= (float)AbilityRuntime.modifyDamage(player, target, base, true, "", true, kind);
        float bonus = 0;
        var passive = FirstGroupSkills.selected(id, 0, data.getSkillLevels());
        if (passive != null && data.skillLevel(passive.getId()) > 0) {
            if ("shuo".equals(id)) {
                bonus = DamageCalc.applyMitigation(player, target, ShuoCombat.previewDrawBonus(player), DamageCalc.Kind.PHYSICAL);
            } else if (passive instanceof WindComboBladeSkill || passive instanceof BreachRhythm
                    || passive instanceof WindWalkingBladeSkill || passive instanceof ThunderResonanceSkill
                    || passive instanceof SwordHeartSkill || passive instanceof SwordResonanceSkill) {
                var cast = AbilityRuntime.context(player, passive);
                boolean ready = switch (passive) {
                    case WindWalkingBladeSkill walking -> cast.memory().count > 0;
                    case SwordHeartSkill heart -> cast.memory().count + 1 >= SwordHeartSkill.HITS_PER_WAVE
                            && cast.memory().last != cast.now();
                    default -> cast.memory().until > cast.now();
                };
                if (ready) {
                    var formula = passive.damageFormulas().getFirst();
                    bonus = DamageCalc.applyMitigation(player, target, formula.value(cast), formula.kind());
                }
            }
        }
        if ("chixiao".equals(id) && ChixiaoValor.isWarGodActive(player) && ChixiaoValor.remainingUbCleaves(player)>0
                && FirstGroupSkills.resolve(CharacterType.CHIXIAO,3,data.getSkillLevels()) instanceof WarBladeSkill blade) {
            var cast = AbilityRuntime.context(player,blade);
            if (cast.now() - cast.memory().last >= WarBladeSkill.HIT_INTERVAL_TICKS) {
                var formula = blade.damageFormulas().getLast();
                bonus += DamageCalc.applyMitigation(player,target,formula.value(cast),formula.kind());
            }
        }
        float damage = (float)((base + bonus) * HoldProtocol.incoming(target) * (LingFengBiaoJiSkill.isMarked(target) ? 1.1 : 1));
        return LaneSystem.applyMinionProtection(target, damage);
    }
}
