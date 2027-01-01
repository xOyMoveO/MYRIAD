package com.myriad.character;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.chixiao.ChiXiaoSkills;
import com.myriad.character.skills.qingluo.QingLuoSkills;
import com.myriad.character.skills.xuanchen.XuanChenPassiveSkill;
import com.myriad.character.skills.yunsheng.YunShengSkills;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.myriad.Myriad;
import com.myriad.combat.InputFailure;
import com.myriad.game.GameManager;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;

/**
 * 技能释放的统一前置校验与分发（服务端）。
 * 校验顺序：对局进行中 -> 阵营已分配 -> 已选择角色 -> 角色阵营匹配 -> 已学习(等级>0) -> 冷却 -> 法力。
 */
public final class SkillSystem {
    private SkillSystem() {}

    /** 槽位技能：0=Q, 1=W, 2=E, 3=R, 4=F；训练模式下跳过对局/阵营/法力/冷却校验与扣除 */
    public static void cast(ServerPlayer player, int slot) {
        var trial = GameManager.realmTrial();
        if (trial != null && trial.seated(player.getUUID())) return;
        com.myriad.game.lobby.RecallSystem.cancel(player);
        if (player.isSpectator() || !player.isAlive()) return;
        if (!com.myriad.game.ModState.isActiveFor(player)) {
            player.sendSystemMessage(Component.translatable("message.myriad.mod_off"));
            return;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null ) {
            return;
        }

        boolean training = TrainingMode.isEnabled(player);
        GameManager manager = GameManager.get();
        if (!TrainingGround.canFight(player)) {
            Myriad.LOGGER.info("[cast] {} rejected: phase={}", player.getName().getString(),
                    manager == null ? "no-manager" : manager.getPhase());
            player.sendSystemMessage(Component.translatable("message.myriad.match_not_playing"));
            return;
        }
        if (!training && data.getFaction() == null) {
            Myriad.LOGGER.info("[cast] {} rejected: no faction (phase={})",
                    player.getName().getString(), manager == null ? "-" : manager.getPhase());
            player.sendSystemMessage(Component.translatable("message.myriad.no_faction"));
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (type == null) {
            player.sendSystemMessage(Component.translatable("message.myriad.no_character"));
            return;
        }
        if (com.myriad.character.FirstGroupSkills.active(data.getCharacterId())) {
            Skill selected = com.myriad.character.FirstGroupSkills.resolve(type, slot, data.getSkillLevels());
            if (selected instanceof com.myriad.character.ability.AbilitySkill ability) {
                boolean rivet = type == CharacterType.RIVET;
                int beforeToken = rivet ? com.myriad.character.ability.AbilityRuntime.castToken(player) : 0;
                boolean wasTowing = rivet && com.myriad.character.skills.rivet.RivetInertia.isTowing(player);
                com.myriad.character.ability.AbilityRuntime.request(player, data, ability);
                if (rivet) {
                    com.myriad.character.skills.rivet.RivetInputBuffer.onSlotCastAttempt(player, slot, beforeToken, wasTowing);
                }
            }
            return;
        }
        if (com.myriad.character.ability.SkillChargeSystem.active(player)) { InputFailure.CHANNEL.send(player); return; }
        if (data.getBuff("g1_stun") > 0) { InputFailure.STUN.send(player); return; }
        if (com.myriad.combat.effect.SilenceSystem.isSilenced(player)) {
            InputFailure.SILENCE.send(player);
            return;
        }
        Skill skill = type.skill(slot);
        if (skill == null) {
            return;
        }
        // 未学习（等级 0）：加点后才可释放（训练模式为测试沙盒，不受限）
        if (!training && data.skillLevel(skill.getId()) <= 0) {
            InputFailure.UNLEARNED.send(player);
            return;
        }
        boolean noCd = TrainingMode.isNoCooldown(player);
        boolean noMana = TrainingMode.isNoMana(player);

        // 冷却（训练模式无冷却开关开启时跳过）
        boolean chixiaoReturn = type == CharacterType.CHIXIAO && slot == CharacterType.SLOT_W
                && com.myriad.character.skills.chixiao.ChiXiaoSkills.canReturn(player);
        int cd = data.getCooldown(skill.getId());
        if (!chixiaoReturn && !noCd && cd > 0) {
            InputFailure.COOLDOWN.send(player);
            return;
        }
        // 法力（训练模式无限蓝开关开启时跳过）
        boolean swordUser = type == CharacterType.LINGYUAN;
        if (swordUser && slot == CharacterType.SLOT_R && data.getFlyingSwords() <= 0) {
            player.sendSystemMessage(Component.literal("至少需要 1 把飞剑才能施展万剑归宗"));
            return;
        }
        if (swordUser && slot == CharacterType.SLOT_W && data.getFlyingSwords() < 3) {
            player.sendSystemMessage(Component.translatable("message.myriad.lingyuan_sword_form_need_swords"));
            return;
        }
        if (type == CharacterType.QINGLUO && slot == CharacterType.SLOT_E
                && !com.myriad.character.skills.qingluo.QingLuoSkills.hasLinkTarget(player)) {
            player.sendSystemMessage(Component.literal("请面朝18格内的友方英雄施放牵丝夺厄"));
            return;
        }
        if (type == CharacterType.YUNSHENG
                && !com.myriad.character.skills.yunsheng.YunShengSkills.hasTarget(player, slot)) {
            InputFailure.TARGET.send(player);
            return;
        }

        if (!chixiaoReturn && !swordUser && !noMana && data.getMana() < skill.getManaCost()) {
            InputFailure.MANA.send(player);
            return;
        }
        skill.cast(player, data);
        SkillPresentation.cast(player, skill);
        // 墨尘被动【阵眼共鸣】：每次释放技能为周围 8 格友方回复 5 法力
        if (CharacterType.byId(data.getCharacterId()) == CharacterType.XUANCHEN) {
            com.myriad.character.skills.xuanchen.XuanChenPassiveSkill.onSkillCast(player);
        }
        if (!chixiaoReturn && !swordUser && !noMana) {
            data.spendMana(skill.getManaCost());
        }
        if (!chixiaoReturn && !noCd) {
            // 冷却缩减：cdr 百分比缩短冷却
            double cdr = Math.max(0.0, Math.min(60.0,
                    player.getAttributeValue(com.myriad.registry.ModAttributes.COOLDOWN_REDUCTION)));
            int cdTicks = (int) Math.max(1,
                    skill.getCooldownTicks(data.skillLevel(skill.getId())) * (1.0 - cdr / 100.0));
            // 墨尘被动【阵眼共鸣】：8 格内存在可见存活队友，技能冷却再缩减 20%。
            if (CharacterType.byId(data.getCharacterId()) == CharacterType.XUANCHEN
                    && com.myriad.character.skills.xuanchen.XuanChenPassiveSkill.nearAlly(player)) {
                cdTicks = (int) Math.max(1, cdTicks * 0.8);
            }
            data.setCooldown(skill.getId(), cdTicks);
        }
        PlayerDataProvider.syncToClient(player);
    }
}
