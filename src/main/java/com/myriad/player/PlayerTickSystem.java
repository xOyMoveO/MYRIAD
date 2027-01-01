package com.myriad.player;

import com.myriad.game.duel.DuelClock;
import com.myriad.Myriad;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.CombatTelemetry;
import com.myriad.combat.effect.FrozenControlSystem;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.signal.MatchReminders;
import com.myriad.game.ModState;
import com.myriad.game.lane.SpiritFlow;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

/**
 * 玩家逐刻更新编排：按既有顺序推进基础维护、复活等待、护盾、资源回复、增益/冷却、
 * 武器锁定与技能运行时状态，并统一经 {@link BattleSnapshots#syncPlayerHud(ServerPlayer, boolean)} 结束。
 */
public final class PlayerTickSystem {
    /** 影刹脱战移速加成的修饰符 id（用于清理旧版残留） */
    private static final Identifier OUT_OF_COMBAT_SPEED =
            Identifier.fromNamespaceAndPath(Myriad.MODID, "yingxiao_out_of_combat_speed");
    private static final Identifier SPIRIT_CDR_ID = Identifier.parse("myriad:buff_spirit_cdr");

    private PlayerTickSystem() {}

    public static void tick(Player subject) {
        if (!(subject instanceof ServerPlayer player)) {
            return;
        }
        if (com.myriad.game.duel.Duels.frozen(player.getUUID())) return;
        if (com.myriad.game.ai.MatchControl.recovering() && com.myriad.game.GameManager.get().isParticipant(player.getUUID())) return;
        if (!ModState.isActiveFor(player)) {
            return;
        }
        if (player.tickCount % 20 == 0) {
            tickTwentyTickMaintenance(player);
        }
        if (HeroRespawnSystem.tick(player)) {
            BattleSnapshots.syncPlayerHud(player, false);
            return;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) {
            return;
        }
        FirstGroupGrowth.refreshMovementSpeed(player, data);
        if (ModState.isActiveFor(player)) {
            ModShieldSystem.tick(player);
        }
        if (player.tickCount % 20 == 0) {
            tickRegenAndRunes(player, data);
        }
        applyBossBuffs(player, data);
        data.tickCooldowns();
        data.tickBuffs();
        clearRetiredShadowSpeed(player);
        if (player.tickCount % 20 == 0) {
            PlayerNames.refresh(player);
        }
        InitialLoadout.applyWeaponLock(player, data);
        if (player.tickCount % 20 == 0) {
            syncVanillaAttackSpeed(player);
        }
        AbilityRuntime.tick(player);
        WindWallSystem.tick(player, data);
        SilenceSystem.tick(player.level().getGameTime());
        FrozenControlSystem.tick(player, player.level());
        if (!FirstGroupSkills.active(data.getCharacterId())) {
            tickLegacySkills(player, data);
        }
        MagicBullet.tickBullets(player, data);
        SpiritFlow.tick(player);
        // 所有角色资源、技能窗口、冷却、生命、法力、金币与 HUD 计数均在逻辑推进后逐 tick 校正。
        BattleSnapshots.syncPlayerHud(player, false);
    }

    private static void tickTwentyTickMaintenance(ServerPlayer player) {
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(20);
        player.addEffect(new MobEffectInstance(MobEffects.SATURATION, -1, 0, false, false));
        LevelSystem.addXp(player, PlayerDataProvider.get(player), 0);
        MatchReminders.tick(player);
    }

    private static void tickRegenAndRunes(ServerPlayer player, PlayerData data) {
        double regen = player.getAttributeValue(ModAttributes.MANA_REGEN);
        double max = player.getAttributeValue(ModAttributes.MAX_MANA);
        data.setMana((float) Math.min(max, data.getMana() + regen));

        // 灵石灌顶：脱战 +10 法力回复、+20% 冷却缩减（90 秒）
        long nowTick = player.level().getGameTime();
        if (nowTick < data.getSpiritRuneUntil()) {
            AttributeInstance cdr = player.getAttribute(ModAttributes.COOLDOWN_REDUCTION);
            if (cdr != null && !cdr.hasModifier(SPIRIT_CDR_ID)) {
                cdr.addTransientModifier(new AttributeModifier(
                        SPIRIT_CDR_ID, 20.0, AttributeModifier.Operation.ADD_VALUE));
            }
            if (!isInCombat(player, data) && player.getHealth() > 0) {
                double maxManaNow = player.getAttributeValue(ModAttributes.MAX_MANA);
                data.setMana((float) Math.min(maxManaNow, data.getMana() + 10));
            }
            data.setBuff("spirit_rune", (int) (data.getSpiritRuneUntil() - nowTick));
            spawnBuffRing(player, ParticleTypes.ELECTRIC_SPARK);
        } else {
            AttributeInstance cdr = player.getAttribute(ModAttributes.COOLDOWN_REDUCTION);
            if (cdr != null) {
                cdr.removeModifier(SPIRIT_CDR_ID);
            }
            data.setBuff("spirit_rune", 0);
        }

        // 荒古灌顶：攻击减速（90 秒），右侧 buff 显示
        if (nowTick < data.getBeastRuneUntil()) {
            data.setBuff("beast_rune", (int) (data.getBeastRuneUntil() - nowTick));
            spawnBuffRing(player, ParticleTypes.FLAME);
        } else {
            data.setBuff("beast_rune", 0);
        }

        // 生命回复：以整数脉冲结算。脱战100%，战斗中10%；技能治疗、吸血和泉水不受影响。
        double hpRegen = player.getAttributeValue(ModAttributes.HEALTH_REGEN);
        if (isInCombat(player, data)) {
            hpRegen *= PlayerDataProvider.IN_COMBAT_HEALTH_REGEN_MULTIPLIER;
        }
        int regenInterval = PlayerDataProvider.healthRegenPulseTicks(hpRegen);
        if (hpRegen > 0 && regenInterval != Integer.MAX_VALUE && player.tickCount % regenInterval == 0
                && player.getHealth() < player.getMaxHealth()) {
            float before = player.getHealth();
            int pulse = PlayerDataProvider.healthRegenPulseAmount(hpRegen);
            CombatTelemetry.heal(player, Math.min(pulse, player.getMaxHealth() - before), "regeneration");
            int actual = Math.max(0, (int) Math.ceil(player.getHealth() - before));
            if (actual > 0) {
                Packets.sendToPlayer(player, new NetworkSetup.HealFloatPayload(actual));
            }
        }
    }

    /** 四只大型野怪的阵营共享增益；属性修饰器在到期时自动移除。 */
    static void applyBossBuffs(ServerPlayer player, PlayerData data) {
        long now = player.level().getGameTime();
        applyTimedModifier(player, ModAttributes.PHYSICAL_ATTACK, "myriad:buff_azure_horn_attack",
                PlayerDataProvider.AZURE_HORN_ATTACK_BONUS, data.getAzureHornUntil() > now);
        applyTimedModifier(player, ModAttributes.SPELL_POWER, "myriad:buff_vermilion_flame_spell",
                0.15, data.getVermilionFlameUntil() > now);
        applyTimedModifier(player, Attributes.MOVEMENT_SPEED, "myriad:buff_gale_roc_speed",
                0.15, data.getGaleRocUntil() > now);
        applyTimedModifier(player, Attributes.MOVEMENT_SPEED, "myriad:buff_gold_wind_speed",
                0.10, data.getGoldWindUntil() > now);
        applyTimedModifier(player, ModAttributes.ATTACK_SPEED, "myriad:buff_gale_roc_attack_speed",
                0.20, data.getGaleRocUntil() > now);
        applyTimedFlatModifier(player, ModAttributes.MANA_REGEN, "myriad:buff_spring_well_mana_regen",
                8.0, data.getSpringWellUntil() > now);
        data.setBuff("azure_horn", data.getAzureHornUntil() > now ? (int) (data.getAzureHornUntil() - now) : 0);
        data.setBuff("vermilion_flame", data.getVermilionFlameUntil() > now ? (int) (data.getVermilionFlameUntil() - now) : 0);
        data.setBuff("gale_roc", data.getGaleRocUntil() > now ? (int) (data.getGaleRocUntil() - now) : 0);
        data.setBuff("gold_wind", data.getGoldWindUntil() > now ? (int) (data.getGoldWindUntil() - now) : 0);
        data.setBuff("spring_well", data.getSpringWellUntil() > now ? (int) (data.getSpringWellUntil() - now) : 0);
        data.setBuff("rift_siege", data.getRiftSiegeUntil() > now ? (int) (data.getRiftSiegeUntil() - now) : 0);
        if (data.getObsidianTortoiseUntil() > now) {
            data.setBuff("obsidian_tortoise", (int) (data.getObsidianTortoiseUntil() - now));
            player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 25, 0, false, false, true));
        } else {
            data.setBuff("obsidian_tortoise", 0);
        }
    }

    private static void applyTimedModifier(ServerPlayer player, Holder<Attribute> attribute,
            String idText, double amount, boolean active) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        Identifier id = Identifier.parse(idText);
        if (active && !instance.hasModifier(id)) {
            instance.addTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        } else if (!active && instance.hasModifier(id)) {
            instance.removeModifier(id);
        }
    }

    private static void applyTimedFlatModifier(ServerPlayer player, Holder<Attribute> attribute,
            String idText, double amount, boolean active) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        Identifier id = Identifier.parse(idText);
        if (active && !instance.hasModifier(id)) {
            instance.addTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_VALUE));
        } else if (!active && instance.hasModifier(id)) {
            instance.removeModifier(id);
        }
    }

    private static void clearRetiredShadowSpeed(ServerPlayer player) {
        AttributeInstance shadowSpeed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (shadowSpeed != null && shadowSpeed.hasModifier(OUT_OF_COMBAT_SPEED)) {
            shadowSpeed.removeModifier(OUT_OF_COMBAT_SPEED);
        }
    }

    private static void syncVanillaAttackSpeed(ServerPlayer player) {
        AttributeInstance vanillaAs = player.getAttribute(Attributes.ATTACK_SPEED);
        if (vanillaAs != null) {
            for (AttributeModifier m : new ArrayList<>(vanillaAs.getModifiers())) {
                vanillaAs.removeModifier(m.id());
            }
            vanillaAs.setBaseValue(player.getAttributeValue(ModAttributes.ATTACK_SPEED));
        }
    }

    private static void tickLegacySkills(ServerPlayer player, PlayerData data) {
        com.myriad.character.skills.yingxiao.YingXiSkill.tickDash(player, data);
        com.myriad.character.skills.yingxiao.YingShaSkill.tickDagger(player, data);
        com.myriad.character.skills.tianxing.ShanLeiSkill.tick(player, data);
        com.myriad.character.skills.tianxing.LeiJieZhanSkill.tick(player, data);
        com.myriad.character.skills.tianxing.TianLeiHuTiSkill.tick(player, data);
        com.myriad.character.skills.tianxing.JiuTianShenLeiSkill.tick(player, data);
        com.myriad.character.skills.xuanchen.LingFuSkill.tickChain(player, data);
        com.myriad.character.skills.xuanchen.ChuanSongZhenSkill.tick(player, data);
        com.myriad.character.skills.xuanchen.MoYangHuZhenSkill.tick(player, data);
        com.myriad.character.skills.xuanchen.ZhouTianFuZhenSkill.tick(player, data);
        com.myriad.character.skills.fenjue.LieYanZhanSkill.tick(player, data);
        com.myriad.character.skills.fenjue.RongYanLaoLongSkill.tick(player, data);
        com.myriad.character.skills.fenjue.FenTianHuoHaiSkill.tick(player, data);
        com.myriad.character.skills.fenjue.FenJueBaoFaSkill.tick(player, data);
        com.myriad.character.skills.fenjue.FenJuePassiveSkill.tick(player, data);
        com.myriad.character.skills.sulan.SuLanPassiveSkill.tick(player, data);
        com.myriad.character.skills.sulan.JiFengTuCiSkill.tick(player, data);
        com.myriad.character.skills.sulan.LingFengBiaoJiSkill.tick(player, data);
        com.myriad.character.skills.sulan.YuFengQianLiSkill.tick(player, data);
        com.myriad.character.skills.lingyuan.LingYuanSkills.tick(player, data);
        com.myriad.character.skills.hanze.HanzeSkills.tick(player, data);
        com.myriad.character.skills.qingluo.QingLuoSkills.tick(player, data);
        com.myriad.character.skills.chixiao.ChiXiaoSkills.tick(player, data);
        com.myriad.character.skills.yunsheng.YunShengSkills.tick(player, data);
    }

    private static boolean isInCombat(ServerPlayer player, PlayerData data) {
        return PlayerDataProvider.isInCombat(DuelClock.now(player), data.getLastCombatGameTime());
    }

    /** 玩家脚下生成一圈粒子光环（buff 显示用） */
    private static void spawnBuffRing(ServerPlayer player, ParticleOptions particle) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        double x = player.getX();
        double y = player.getY() + 0.15;
        double z = player.getZ();
        for (int i = 0; i < 24; i++) {
            double angle = Math.PI * 2.0 * i / 24.0;
            level.sendParticles(particle, x + Math.cos(angle) * 1.3, y, z + Math.sin(angle) * 1.3,
                    1, 0, 0, 0, 0);
        }
    }
}
