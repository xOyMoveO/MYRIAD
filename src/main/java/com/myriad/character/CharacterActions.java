package com.myriad.character;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.chixiao.ChiXiaoSkills;
import com.myriad.character.skills.fenjue.RongYanLaoLongSkill;
import com.myriad.character.skills.hanze.HanzeSkills;
import com.myriad.character.skills.qingluo.QingLuoSkills;
import com.myriad.character.skills.xuanchen.ChuanSongZhenSkill;
import com.myriad.character.skills.xuanchen.MoYangHuZhenSkill;
import com.myriad.character.skills.yunsheng.YunShengSkills;
import com.myriad.game.GameManager;
import com.myriad.game.GameRules;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.BattleSnapshots;
import com.myriad.player.InitialLoadout;
import com.myriad.player.LevelSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModAttributes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 集中处理角色选择、属性成长应用、技能升级与布点确认/取消。
 */
public final class CharacterActions {
    private CharacterActions() { }

    /** 选择角色（UI 与 /myriad char 命令共用）：每个角色仅一人可选，校验后设置并同步 */
    public static void chooseCharacter(ServerPlayer player, CharacterType type) {
        if (com.myriad.game.duel.Duels.participant(player.getUUID())) return;
        if (com.myriad.game.intro.Trial.owns(player)) return;
        if (!ModState.isActiveFor(player)) {
            player.sendSystemMessage(Component.translatable("message.myriad.mod_off"));
            return;
        }
        if (type == null) {
            player.sendSystemMessage(Component.translatable("message.myriad.invalid_character"));
            return;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) {
            return;
        }
        var match = GameManager.get();
        if (match != null && match.isQueuedMatch() && match.isParticipant(player.getUUID())) {
            player.sendSystemMessage(Component.translatable("message.myriad.training_character_locked"));
            return;
        }
        if (BattleSnapshots.takenByOthers(player, true).getOrDefault(type.getId(), false)) {
            player.sendSystemMessage(Component.translatable("message.myriad.character_taken",
                    Component.translatable(type.nameKey())));
            return;
        }
        if (!TrainingGround.isTraining(player) && match != null && match.getPhase() == GameManager.Phase.PICKING) {
            // 开局选人阶段：必须轮到该玩家且角色未被选（服务端统一轮次/唯一性校验）
            if (!match.onPick(player, type)) {
                player.sendSystemMessage(Component.translatable("message.myriad.pick_not_your_turn"));
            }
            return;
        }

        ModShieldSystem.clearFor(player);
        if (TrainingMode.isEnabled(player)
                && !type.getId().equalsIgnoreCase(data.getCharacterId() == null ? "" : data.getCharacterId())) {
            data.refundAllSkillPointsForTraining();
        }
        AbilityRuntime.clear(player);
        data.clearPursuit();
        data.setCharacterId(type.getId());
        // Selecting the same hero again must not mint an already spent opening point.
        if (FirstGroupSkills.active(type.getId())) data.ensureLevelRewards(data.getLevel());
        else data.setSkillPoints(Math.max(1, data.getSkillPoints()));
        player.sendSystemMessage(Component.translatable("message.myriad.character_set",
                Component.translatable(type.nameKey())));
        applyChosenCharacter(player, data);
        BattleSnapshots.syncPlayerHud(player, true);
    }

    /** 选择角色后应用角色专属初始属性（并重算成长加成），供选角流程复用 */
    public static void applyChosenCharacter(ServerPlayer player, PlayerData data) {
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (type == null || !ModState.isActiveFor(player)) {
            return;
        }
        CharacterType.applyInitialAttributes(player, type);
        LevelSystem.applyLevelAttributes(player, data.getLevel());
        FirstGroupGrowth.apply(player, data);
        PlayerHealthSystem.fill(player);
        if (FirstGroupSkills.active(data.getCharacterId()))
            data.setMana((float) player.getAttributeValue(ModAttributes.MAX_MANA));
        InitialLoadout.applyWeaponLock(player, data);
        if (type == CharacterType.YINZHE) player.sendSystemMessage(
                net.minecraft.network.chat.Component.translatable("line.myriad.yinzhe.select"),true);
        if (type == CharacterType.JIE) com.myriad.character.skills.jie.JieAudio.voice(player,"select");
        if (type == CharacterType.RIVET) com.myriad.character.skills.rivet.RivetVfx.prepareAnchorDepth();
        if (type == CharacterType.SHUO)
            com.myriad.character.skills.shuo.ShuoCombat.introduce(player);
    }

    /** 技能升级：普通技能与大招共用技能点（每级 +1）；
     * 小技能最高 4 级；大招在角色 4/8/12 级解锁升级，最高 3 级；
     * 单个技能等级不能超过其他技能等级之和（防止只加一个技能）。 */
    public static void upgradeSkill(ServerPlayer player, String skillId) {
        if (com.myriad.game.duel.Duels.participant(player.getUUID())) return;
        if (!ModState.isActiveFor(player)) {
            return;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null || data.getCharacterId() == null) {
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (type == null) {
            return;
        }
        if (FirstGroupSkills.active(data.getCharacterId())) {
            if (!TrainingGround.canFight(player) && (GameManager.get() == null
                    || !GameManager.get().canPrepare(player))) return;
            String error = FirstGroupSkills.learnError(
                    data.getCharacterId(), data.getSkillLevels(), data.getSkillPoints(), data.getLevel(), skillId, data.automaticPassives());
            if (error != null) { player.sendSystemMessage(Component.translatable(error)); return; }
            if (data.automaticPassives() && FirstGroupSkills.byId(skillId).isPassive()) {
                data.setSkillLevel(skillId, FirstGroupSkills.passiveRank(data.getLevel()));
            } else {
                data.setSkillLevel(skillId, data.skillLevel(skillId) + 1);
                data.setSkillPoints(data.getSkillPoints() - 1);
            }
            BattleSnapshots.syncPlayerHud(player, true);
            return;
        }
        Skill skill = null;
        for (int slot = 0; slot < CharacterType.SKILL_SLOTS; slot++) {
            Skill s = type.skill(slot);
            if (s != null && s.getId().equals(skillId)) {
                skill = s;
                break;
            }
        }
        if (skill == null) {
            return;
        }
        boolean ultimate = skill.isUltimate();
        int current = data.skillLevel(skillId);
        // 15 点技能点正好分配为 Q/W/E 各 4 级、R 3 级。
        int maxLevel = ultimate ? GameRules.ULTIMATE_MAX : 4;
        if (current >= maxLevel) {
            player.sendSystemMessage(Component.translatable("message.myriad.skill_max"));
            return;
        }
        // 大招：需达到对应门槛等级才能升下一级
        if (ultimate) {
            int[] gates = GameRules.ULTIMATE_GATES;
            int need = current + 1 < gates.length ? gates[current + 1] : Integer.MAX_VALUE;
            if (data.getLevel() < need) {
                player.sendSystemMessage(Component.translatable(
                        "message.myriad.ultimate_level_gate", need));
                return;
            }
        }
        // Q/W/E 三个小技能互相制约：当前技能等级达到另外两个小技能之和后，
        // 必须先给其它小技能加点。全零时允许投入本局第一个技能点；大招只受等级门槛限制。
        if (!ultimate) {
            int otherSmallSkillSum = 0;
            boolean smallSkill = false;
            for (int slot = CharacterType.SLOT_Q; slot <= CharacterType.SLOT_E; slot++) {
                Skill other = type.skill(slot);
                if (other == null) continue;
                if (other.getId().equals(skillId)) smallSkill = true;
                else otherSmallSkillSum += data.skillLevel(other.getId());
            }
            if (smallSkill && !(current == 0 && otherSmallSkillSum == 0)
                    && current >= otherSmallSkillSum) {
                player.sendSystemMessage(Component.translatable("message.myriad.skill_sum_limit"));
                return;
            }
        }
        if (data.getSkillPoints() <= 0) {
            player.sendSystemMessage(Component.translatable("message.myriad.no_skill_points"));
            return;
        }
        data.setSkillPoints(data.getSkillPoints() - 1);
        data.setSkillLevel(skillId, current + 1);
        player.sendSystemMessage(Component.translatable("message.myriad.skill_upgraded",
                Component.translatable(skill.nameKey()), current + 1));
        BattleSnapshots.syncPlayerHud(player, true);
    }

    /** 布阵：左键确认（1=墨灵护阵，2=传送阵，3=熔岩牢笼，4=绝对零度） */
    public static void confirmPlacement(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null || !ModState.isEnabled()) {
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (data.getPlacementType() >= 100 && FirstGroupSkills.active(data.getCharacterId())) {
            AbilityRuntime.confirm(player);
            return;
        }
        if (data.getPlacementType() == 1) {
            if (type != CharacterType.XUANCHEN) return;
            MoYangHuZhenSkill.confirm(player, data);
        } else if (data.getPlacementType() == 2) {
            if (type != CharacterType.XUANCHEN) return;
            ChuanSongZhenSkill.confirm(player, data);
        } else if (data.getPlacementType() == 3) {
            if (type != CharacterType.FENJUE) return;
            RongYanLaoLongSkill.confirm(player, data);
        } else if (data.getPlacementType() == HanzeSkills.ABSOLUTE_ZERO_PLACEMENT) {
            if (type != CharacterType.HANZE) return;
            HanzeSkills.confirm(player, data);
        } else if (data.getPlacementType() == QingLuoSkills.HUXIN_PLACEMENT && type == CharacterType.QINGLUO) {
            QingLuoSkills.confirmW(player, data);
        } else if (data.getPlacementType() == ChiXiaoSkills.POJUN_PLACEMENT && type == CharacterType.CHIXIAO) {
            ChiXiaoSkills.confirmR(player, data);
        } else if ((data.getPlacementType() == YunShengSkills.BEACON_PLACEMENT
                || data.getPlacementType() == YunShengSkills.CHORUS_PLACEMENT)
                && type == CharacterType.YUNSHENG) {
            YunShengSkills.confirmPlacement(player, data);
        }
    }

    /** 布阵：右键取消（服务端按布阵类型分派） */
    public static void cancelPlacement(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null && data.getPlacementType() >= 100 && FirstGroupSkills.active(data.getCharacterId())) {
            AbilityRuntime.cancel(player);
            return;
        }
        if (com.myriad.character.skills.sulan.GaleThrustSkill.hasOpenWindow(player)) {
            AbilityRuntime.cancel(player);
            return;
        }
        if (data == null || !ModState.isEnabled()) {
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (data.getPlacementType() == 1) {
            if (type != CharacterType.XUANCHEN) return;
            MoYangHuZhenSkill.cancel(player, data);
        } else if (data.getPlacementType() == 2) {
            if (type != CharacterType.XUANCHEN) return;
            ChuanSongZhenSkill.cancel(player, data);
        } else if (data.getPlacementType() == 3) {
            if (type != CharacterType.FENJUE) return;
            RongYanLaoLongSkill.cancel(player, data);
        } else if (data.getPlacementType() == HanzeSkills.ABSOLUTE_ZERO_PLACEMENT) {
            if (type != CharacterType.HANZE) return;
            HanzeSkills.cancel(player, data);
        } else if (data.getPlacementType() == QingLuoSkills.HUXIN_PLACEMENT && type == CharacterType.QINGLUO) {
            QingLuoSkills.cancelW(player, data);
        } else if (data.getPlacementType() == ChiXiaoSkills.POJUN_PLACEMENT && type == CharacterType.CHIXIAO) {
            ChiXiaoSkills.cancelR(player, data);
        } else if ((data.getPlacementType() == YunShengSkills.BEACON_PLACEMENT
                || data.getPlacementType() == YunShengSkills.CHORUS_PLACEMENT)
                && type == CharacterType.YUNSHENG) {
            YunShengSkills.cancelPlacement(player, data);
        }
    }
}
