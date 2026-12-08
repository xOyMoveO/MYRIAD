package com.myriad.player;

import com.myriad.character.rework.AttributeSpecializations;
import com.myriad.character.rework.FirstGroupGrowth;

import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import com.myriad.combat.DamageContext;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.GameRules;
import com.myriad.game.LaneSystem;
import com.myriad.game.TrainingGround;
import com.myriad.game.TrainingMode;
import com.myriad.game.SpiritFlow;
import com.myriad.network.NetworkSetup;
import com.myriad.registry.ModAttributes;

/**
 * 玩家持久状态与游戏回调；Fabric attachments 负责新数据保存。
 * getAttachedOrCreate 将状态绑定到实体，生命周期由 ServerCallbacks 显式接合。
 */
public final class PlayerDataProvider {
    /** Registers saved/synced types before any world or entity data is decoded. */
    public static void initialize() { }

    private PlayerDataProvider() {}

    public static final net.fabricmc.fabric.api.attachment.v1.AttachmentType<PlayerData> PLAYER_DATA =
            net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry.create(Identifier.parse("myriad:player_data"), b -> b.initializer(PlayerData::new).persistent(PlayerData.CODEC));

    static void clearCombatTracking() {
        LAST_PLAYER_DEATH_EVENT.clear();
    }

    static void clearDeathCooldown(UUID playerId) {
        LAST_PLAYER_DEATH_EVENT.remove(playerId);
    }

    /** 同一死亡流程可能被嵌套伤害重复触发；短窗口内只结算一次 K/D、赏金和播报。 */
    private static final java.util.Map<UUID, Long> LAST_PLAYER_DEATH_EVENT = new java.util.HashMap<>();

    /** 获取玩家数据（自动创建并缓存，同一实体始终同一实例） */
    public static PlayerData get(LivingEntity player) {
        return ((net.fabricmc.fabric.api.attachment.v1.AttachmentTarget) player).getAttachedOrCreate(PLAYER_DATA);
    }

    public static void set(LivingEntity player, PlayerData state) {
        ((net.fabricmc.fabric.api.attachment.v1.AttachmentTarget) player).setAttached(PLAYER_DATA, state);
    }

    /** Explicit refreshes (login, UI request, or an action) always deliver a complete snapshot. */
    public static void syncToClient(ServerPlayer player) {
        com.myriad.network.BattleSnapshots.syncPlayerHud(player, true);
    }

    private static void syncToClient(ServerPlayer player, boolean force) {
        com.myriad.network.BattleSnapshots.syncPlayerHud(player, force);
    }

    public static java.util.Map<String,Boolean> takenByOthers(ServerPlayer self) {
        return com.myriad.network.BattleSnapshots.takenByOthers(self, true);
    }

    /** 选择角色（UI 与 /myriad char 命令共用）：每个角色仅一人可选，校验后设置并同步 */
    public static void chooseCharacter(ServerPlayer player, CharacterType type) {
        if (!com.myriad.game.ModState.isEnabled()) {
            player.sendSystemMessage(Component.translatable("message.myriad.mod_off"));
            return;
        }
        if (type == null) {
            player.sendSystemMessage(Component.translatable("message.myriad.invalid_character"));
            return;
        }
        PlayerData data = get(player);
        if (data == null) {
            return;
        }
        var match = GameManager.get();
        if (match != null && match.isQueuedMatch() && match.isParticipant(player.getUUID())) {
            player.sendSystemMessage(Component.translatable("message.myriad.training_character_locked"));
            return;
        }
        if (takenByOthers(player).getOrDefault(type.getId(), false)) {
            player.sendSystemMessage(Component.translatable("message.myriad.character_taken",
                    Component.translatable(type.nameKey())));
            return;
        }
        if (!TrainingGround.isTraining(player) && GameManager.get() != null && GameManager.get().getPhase() == GameManager.Phase.PICKING) {
            // 开局选人阶段：必须轮到该玩家且角色未被选（服务端统一轮次/唯一性校验）
            if (!GameManager.get().onPick(player, type)) {
                player.sendSystemMessage(Component.translatable("message.myriad.pick_not_your_turn"));
            }
            return;
        }

        ModShieldSystem.clearFor(player);
        if (TrainingMode.isEnabled(player)
                && !type.getId().equalsIgnoreCase(data.getCharacterId() == null ? "" : data.getCharacterId())) {
            data.refundAllSkillPointsForTraining();
        }
        com.myriad.character.ability.AbilityRuntime.clear(player);
        data.clearPursuit();
        data.setCharacterId(type.getId());
        // Selecting the same hero again must not mint an already spent opening point.
        if (com.myriad.character.rework.FirstGroupSkills.active(type.getId())) data.ensureLevelRewards(data.getLevel());
        else data.setSkillPoints(Math.max(1, data.getSkillPoints()));
        player.sendSystemMessage(Component.translatable("message.myriad.character_set",
                Component.translatable(type.nameKey())));
        applyChosenCharacter(player, data);
        syncToClient(player);
    }

    /** 选择角色后应用角色专属初始属性（并重算成长/装备），供选角流程复用 */
    public static void applyChosenCharacter(ServerPlayer player, PlayerData data) {
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (type == null || !com.myriad.game.ModState.isEnabled()) {
            return;
        }
        CharacterType.applyInitialAttributes(player, type);
        LevelSystem.applyLevelAttributes(player, data.getLevel());
        data.resetEquipApplied();
        com.myriad.player.EquipmentSystem.apply(player, data);
        PlayerHealthSystem.fill(player);
        if (com.myriad.character.rework.FirstGroupSkills.active(data.getCharacterId()))
            data.setMana((float)player.getAttributeValue(ModAttributes.MAX_MANA));
        applyWeaponLock(player, data);
    }

    /** 技能升级：普通技能与大招共用技能点（每级 +1）；
     * 小技能最高 4 级；大招在角色 4/8/12 级解锁升级，最高 3 级；
     * 单个技能等级不能超过其他技能等级之和（防止只加一个技能）。 */
    public static void upgradeSkill(ServerPlayer player, String skillId) {
        if (!com.myriad.game.ModState.isEnabled()) {
            return;
        }
        PlayerData data = get(player);
        if (data == null || data.getCharacterId() == null) {
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (type == null) {
            return;
        }
        if (com.myriad.character.rework.FirstGroupSkills.active(data.getCharacterId())) {
            if (!TrainingGround.canFight(player) && (GameManager.get() == null
                    || !GameManager.get().preparationFor(player))) return;
            String error = com.myriad.character.rework.FirstGroupSkills.learnError(
                    data.getCharacterId(), data.getSkillLevels(), data.getSkillPoints(), data.getLevel(), skillId, data.automaticPassives());
            if (error != null) { player.sendSystemMessage(Component.translatable(error)); return; }
            if (data.automaticPassives() && com.myriad.character.rework.FirstGroupSkills.byId(skillId).isPassive()) {
                data.setSkillLevel(skillId, com.myriad.character.rework.FirstGroupSkills.passiveRank(data.getLevel()));
            } else {
                data.setSkillLevel(skillId, data.skillLevel(skillId) + 1);
                data.setSkillPoints(data.getSkillPoints() - 1);
            }
            syncToClient(player);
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
        int maxLevel = ultimate ? com.myriad.game.GameRules.ULTIMATE_MAX : 4;
        if (current >= maxLevel) {
            player.sendSystemMessage(Component.translatable("message.myriad.skill_max"));
            return;
        }
        // 大招：需达到对应门槛等级才能升下一级
        if (ultimate) {
            int[] gates = com.myriad.game.GameRules.ULTIMATE_GATES;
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
        syncToClient(player);
    }

    /** 布阵：左键确认（1=墨灵护阵，2=传送阵，3=熔岩牢笼，4=绝对零度） */
    public static void confirmPlacement(ServerPlayer player) {
        PlayerData data = get(player);
        if (data == null || !com.myriad.game.ModState.isEnabled()) {
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (data.getPlacementType() >= 100 && com.myriad.character.rework.FirstGroupSkills.active(data.getCharacterId())) {
            com.myriad.character.ability.AbilityRuntime.confirm(player);
            return;
        }
        if (data.getPlacementType() == 1) {
            if (type != CharacterType.XUANCHEN) {
                return;
            }
            com.myriad.character.skills.xuanchen.MoYangHuZhenSkill.confirm(player, data);
        } else if (data.getPlacementType() == 2) {
            if (type != CharacterType.XUANCHEN) {
                return;
            }
            com.myriad.character.skills.xuanchen.ChuanSongZhenSkill.confirm(player, data);
        } else if (data.getPlacementType() == 3) {
            if (type != CharacterType.FENJUE) {
                return;
            }
            com.myriad.character.skills.fenjue.RongYanLaoLongSkill.confirm(player, data);
        } else if (data.getPlacementType() == com.myriad.character.skills.hanze.HanzeSkills.ABSOLUTE_ZERO_PLACEMENT) {
            if (type != CharacterType.HANZE) {
                return;
            }
            com.myriad.character.skills.hanze.HanzeSkills.confirm(player, data);
        } else if (data.getPlacementType() == com.myriad.character.skills.qingluo.QingLuoSkills.HUXIN_PLACEMENT
                && type == CharacterType.QINGLUO) {
            com.myriad.character.skills.qingluo.QingLuoSkills.confirmW(player, data);
        } else if (data.getPlacementType() == com.myriad.character.skills.chixiao.ChiXiaoSkills.POJUN_PLACEMENT
                && type == CharacterType.CHIXIAO) {
            com.myriad.character.skills.chixiao.ChiXiaoSkills.confirmR(player, data);
        } else if ((data.getPlacementType() == com.myriad.character.skills.yunsheng.YunShengSkills.BEACON_PLACEMENT
                || data.getPlacementType() == com.myriad.character.skills.yunsheng.YunShengSkills.CHORUS_PLACEMENT)
                && type == CharacterType.YUNSHENG) {
            com.myriad.character.skills.yunsheng.YunShengSkills.confirmPlacement(player, data);
        }
    }

    /** 布阵：右键取消（服务端按布阵类型分派） */
    public static void cancelPlacement(ServerPlayer player) {
        if (get(player).getPlacementType() >= 100 && com.myriad.character.rework.FirstGroupSkills.active(get(player).getCharacterId())) {
            com.myriad.character.ability.AbilityRuntime.cancel(player);
            return;
        }
        PlayerData data = get(player);
        if (data == null || !com.myriad.game.ModState.isEnabled()) {
            return;
        }
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (data.getPlacementType() == 1) {
            if (type != CharacterType.XUANCHEN) {
                return;
            }
            com.myriad.character.skills.xuanchen.MoYangHuZhenSkill.cancel(player, data);
        } else if (data.getPlacementType() == 2) {
            if (type != CharacterType.XUANCHEN) {
                return;
            }
            com.myriad.character.skills.xuanchen.ChuanSongZhenSkill.cancel(player, data);
        } else if (data.getPlacementType() == 3) {
            if (type != CharacterType.FENJUE) {
                return;
            }
            com.myriad.character.skills.fenjue.RongYanLaoLongSkill.cancel(player, data);
        } else if (data.getPlacementType() == com.myriad.character.skills.hanze.HanzeSkills.ABSOLUTE_ZERO_PLACEMENT) {
            if (type != CharacterType.HANZE) {
                return;
            }
            com.myriad.character.skills.hanze.HanzeSkills.cancel(player, data);
        } else if (data.getPlacementType() == com.myriad.character.skills.qingluo.QingLuoSkills.HUXIN_PLACEMENT
                && type == CharacterType.QINGLUO) {
            com.myriad.character.skills.qingluo.QingLuoSkills.cancelW(player, data);
        } else if (data.getPlacementType() == com.myriad.character.skills.chixiao.ChiXiaoSkills.POJUN_PLACEMENT
                && type == CharacterType.CHIXIAO) {
            com.myriad.character.skills.chixiao.ChiXiaoSkills.cancelR(player, data);
        } else if ((data.getPlacementType() == com.myriad.character.skills.yunsheng.YunShengSkills.BEACON_PLACEMENT
                || data.getPlacementType() == com.myriad.character.skills.yunsheng.YunShengSkills.CHORUS_PLACEMENT)
                && type == CharacterType.YUNSHENG) {
            com.myriad.character.skills.yunsheng.YunShengSkills.cancelPlacement(player, data);
        }
    }

    /** Credit a tower/minion last hit to the last enemy hero that dealt real damage within ten seconds. */
    private static net.minecraft.world.entity.Entity creditedKiller(ServerPlayer victim, net.minecraft.world.entity.Entity source) {
        if (!(source instanceof com.myriad.game.LaneMinionEntity)
                && !(source instanceof com.myriad.game.DefenseTowerEntity)) return source;
        long age=victim.level().getGameTime()-com.myriad.player.EntityState.data(victim).getLongOr("myriad_last_hero_at",-1000);
        if(age<0||age>200)return source;
        try {
            var p=victim.level().getServer().getPlayerList().getPlayer(UUID.fromString(com.myriad.player.EntityState.data(victim).getStringOr("myriad_last_hero","")));
            var m=GameManager.get();
            return p!=null&&p.level()==victim.level()&&m!=null&&m.factionOf(p)!=null
                    &&m.factionOf(p)!=m.factionOf(victim)?p:source;
        } catch(IllegalArgumentException ignored){return source;}
    }

    // ---- 对局生命周期 ----

    // ---- 服务端与玩家生命周期（编排已收拢至 PlayerLifecycleSystem） ----

    public static void onServerStarting(MinecraftServer server) {
        PlayerLifecycleSystem.onServerStarting(server);
    }

    public static void onServerStarted(MinecraftServer server) {
        PlayerLifecycleSystem.onServerStarted(server);
    }

    public static void onServerStopping(MinecraftServer server) {
        PlayerLifecycleSystem.onServerStopping(server);
    }

    public static void onServerStopped(MinecraftServer server) {
        PlayerLifecycleSystem.onServerStopped(server);
    }

    public static void onServerTick(MinecraftServer server) {
        PlayerLifecycleSystem.onServerTick(server);
    }

    // ---- Tab 列表：阵营前缀 + K/D + 当局进行时间 ----

    public static Component tabListName(Player subject) {
        // A null custom name lets vanilla apply the current scoreboard team's color/prefix.
        if (!com.myriad.game.ModState.isEnabled()) return null;
        if (!(subject instanceof ServerPlayer player)) {
            return null;
        }
        PlayerData data = get(player);
        Faction faction = data == null ? null : data.getFaction();
        int color;
        if (faction == Faction.GUARDIAN) {
            color = Faction.GUARDIAN.argb();
        } else if (faction == Faction.DESTRUCTION) {
            color = Faction.DESTRUCTION.argb();
        } else {
            color = 0xFFFFFFFF;
        }
        net.minecraft.network.chat.MutableComponent display = Component.empty();
        if (faction != null) {
            display.append(Component.literal("[").withStyle(
                            net.minecraft.network.chat.Style.EMPTY.withColor(color)))
                    .append(faction.displayName().copy().withStyle(
                            net.minecraft.network.chat.Style.EMPTY.withColor(color)))
                    .append(Component.literal("] ").withStyle(
                            net.minecraft.network.chat.Style.EMPTY.withColor(color)));
        }
        display.append(Component.literal(player.getName().getString()).withStyle(
                net.minecraft.ChatFormatting.WHITE));
        GameManager manager = GameManager.get();
        if (manager != null && manager.isParticipant(player.getUUID()) && !TrainingGround.isTraining(player)
                && (manager.getPhase() == GameManager.Phase.PLAYING || manager.getPhase() == GameManager.Phase.ENDED)) {
            display.append(Component.literal("  " + manager.killsOf(player) + "/" + manager.deathsOf(player))
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }
        return display;
    }

    // ---- 玩家加入/离开（委托给 PlayerLifecycleSystem） ----

    public static void resetForHostSession(ServerPlayer player) {
        PlayerLifecycleSystem.resetForHostSession(player);
    }

    public static void onPlayerLoggedIn(Player subject) {
        PlayerLifecycleSystem.onPlayerLoggedIn(subject);
    }

    public static final double AZURE_HORN_ATTACK_BONUS = .15;

    public static void onPlayerLoggedOut(Player subject) {
        PlayerLifecycleSystem.onPlayerLoggedOut(subject);
    }

    public static void clearModGeneratedState(net.minecraft.server.MinecraftServer server) {
        PlayerLifecycleSystem.clearModGeneratedState(server);
    }

    public static void clearMatchPlayerState(ServerPlayer player) {
        PlayerLifecycleSystem.clearMatchPlayerState(player);
    }

    public static void onPlayerClone(Player original, Player newPlayer) {
        PlayerLifecycleSystem.onPlayerClone(original, newPlayer);
    }

    // ---- 每 tick 逻辑常量与回复计算（逐刻编排已收拢至 PlayerTickSystem） ----

    /** 脱离战斗 5 秒判定 */
    public static final int COMBAT_WINDOW_TICKS = 100;
    /** “生命恢复”属性在战斗状态下仅保留10%，技能治疗、吸血与泉水不走该倍率。 */
    public static final double IN_COMBAT_HEALTH_REGEN_MULTIPLIER = 0.10;

    /**
     * 将内部的每秒生命回复换算为整数脉冲。正常情况固定每5秒结算并向下取整；
     * 5秒总量不足1时改为每 ceil(1/每秒回复) 秒恢复1点，杜绝小数生命回复。
     */
    public static int healthRegenPulseAmount(double healthPerSecond) {
        if (!Double.isFinite(healthPerSecond) || healthPerSecond <= 0) return 0;
        double perFiveSeconds = healthPerSecond * 5.0;
        return perFiveSeconds >= 1.0 ? Math.max(1, (int)Math.floor(perFiveSeconds)) : 1;
    }

    public static int healthRegenPulseTicks(double healthPerSecond) {
        if (!Double.isFinite(healthPerSecond) || healthPerSecond <= 0) return Integer.MAX_VALUE;
        if (healthPerSecond * 5.0 >= 1.0) return 5 * 20;
        long seconds = Math.max(1L, (long)Math.ceil(1.0 / healthPerSecond));
        return seconds >= Integer.MAX_VALUE / 20L ? Integer.MAX_VALUE : (int)(seconds * 20L);
    }

    public static boolean isInCombat(long now, long lastCombatTick) {
        return lastCombatTick >= 0 && now - lastCombatTick <= COMBAT_WINDOW_TICKS;
    }

    /** 每个角色的初始武器（无法破坏）：物品栏第一格锁定，无法移动/拖动
     *  墨尘/寒泽=木棒法器，其他角色使用对应的近战初始武器。 */
    static void applyWeaponLock(ServerPlayer player, PlayerData data) {
        if (data.getCharacterId() == null || !com.myriad.game.ModState.isEnabled()) {
            return;
        }
        net.minecraft.world.item.ItemStack weapon = initialWeapon(data);
        net.minecraft.world.item.ItemStack offhand = player.getOffhandItem();
        if (isInitialWeapon(offhand)) {
            net.minecraft.world.item.ItemStack recovered = offhand.copy();
            net.minecraft.world.item.ItemStack displaced = player.getInventory().getItem(0).copy();
            player.getInventory().setItem(0, recovered);
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,
                    isInitialWeapon(displaced) ? net.minecraft.world.item.ItemStack.EMPTY : displaced);
        }
        net.minecraft.world.item.ItemStack slot0 = player.getInventory().getItem(0);
        if (!slot0.is(weapon.getItem())) {
            // 替换品放回背包；背包满则掉落在地（可见，不消失）
            if (!slot0.isEmpty()) {
                if (!player.getInventory().add(slot0)) {
                    player.drop(slot0, false, net.minecraft.util.Prediction.SERVER_ONLY);
                }
            }
            player.getInventory().setItem(0, weapon);
        } else {
            // 已是初始武器：仅确保名字/不可破坏正确（用户拖到别处也会带名字）
            slot0.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                    initialWeaponName(data.getCharacterId()));
            slot0.set(net.minecraft.core.component.DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
            slot0.set(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                    net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY);
        }
        ensureTacticalMap(player);
    }

    /** 阵营战图是对局基础工具：可自由换手，但丢失后会自动补回。 */
    private static void ensureTacticalMap(ServerPlayer player) {
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(com.myriad.registry.ModItems.TACTICAL_MAP.get())) return;
        }
        if (player.getOffhandItem().is(com.myriad.registry.ModItems.TACTICAL_MAP.get())) return;
        net.minecraft.world.item.ItemStack map = new net.minecraft.world.item.ItemStack(
                com.myriad.registry.ModItems.TACTICAL_MAP.get());
        if (inv.getItem(8).isEmpty()) inv.setItem(8, map);
        else if (!inv.add(map)) player.drop(map, false, net.minecraft.util.Prediction.SERVER_ONLY);
    }

    /** 专属初始武器模型，无法破坏；名字/颜色按角色区分。 */
    private static net.minecraft.world.item.ItemStack initialWeapon(PlayerData data) {
        String charId = data == null ? null : data.getCharacterId();
        net.minecraft.world.item.ItemStack weapon = new net.minecraft.world.item.ItemStack(
                com.myriad.registry.ModItems.initialWeaponItem(charId));
        // 初始剑仅保留外观；移除原版武器属性（尤其横扫伤害比），所有平砍伤害由模组公式接管。
        weapon.set(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY);
        weapon.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                initialWeaponName(charId));
        weapon.set(net.minecraft.core.component.DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
        return weapon;
    }

    /** 初始武器名字与颜色（按角色区分：墨尘=墨杖黑色，夜影=影刺金色，天刑=雷霆剑蓝色） */
    private static net.minecraft.network.chat.Component initialWeaponName(String characterId) {
        if("rivet".equalsIgnoreCase(characterId))return Component.translatable("item.myriad.rivet_hammer").withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xEBAF4C));
        if("luoxia".equalsIgnoreCase(characterId))return Component.translatable("item.myriad.guixia_bow").withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFC65D));
        if("cendu".equalsIgnoreCase(characterId))return Component.translatable("item.myriad.liangchao_spear").withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xAD8053));
        if("keheng".equalsIgnoreCase(characterId))return Component.translatable("item.myriad.hengke").withStyle(net.minecraft.ChatFormatting.BOLD)
                .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0x42D9BD));

        if ("xuanchen".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.zhenqi")
                    .withStyle(net.minecraft.ChatFormatting.BLACK)
                    .withStyle(net.minecraft.ChatFormatting.BOLD);
        }
        if ("hanze".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.shuangbing")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF8FE8FF));
        }
        if ("tianxing".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.leitingjian")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF55AAFF));
        }
        if ("fenjue".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.lieyanjian")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFF7F27));
        }
        if ("sulan".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.fengren")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF55F0B0));
        }
        if ("lingyuan".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.durandal")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFBFE8FF));
        }
        if ("qingluo".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.qingluo_staff")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF7FE6A1));
        }
        if ("chixiao".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.chixiao_blade")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFF5A38));
        }
        if ("yunsheng".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.yunsheng_bell")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF9EFFF2));
        }

        if ("yike".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.hong_lie").withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF5DDEFF));
        if ("shuo".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.shuo_sword").withStyle(net.minecraft.ChatFormatting.WHITE);
        return Component.translatable("item.myriad.yingci")
                .withStyle(net.minecraft.ChatFormatting.GOLD)
                .withStyle(net.minecraft.ChatFormatting.BOLD);
    }

    /** 开局重置初始物品：仅保留初始武器和不可消耗的阵营战图。 */
    public static void resetInitialInventory(ServerPlayer player) {
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        for (int i = 1; i < inv.getContainerSize(); i++) {
            inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
        }
        inv.setItem(0, initialWeapon(get(player)));
        inv.setItem(8, new net.minecraft.world.item.ItemStack(
                com.myriad.registry.ModItems.TACTICAL_MAP.get()));
    }

    /** 锁定初始武器：禁止 Q 键/扔出（打开物品栏或热键均无法丢弃） */
    public static boolean onItemToss(Player actor, net.minecraft.world.entity.item.ItemEntity item) {
        boolean cancelled=false;
        if (!com.myriad.game.ModState.isEnabled()) {
            return cancelled;
        }
        net.minecraft.world.item.ItemStack stack = item.getItem();
        if (stack.is(com.myriad.registry.ModItems.TACTICAL_MAP.get())) {
            cancelled=true;
            item.discard();
            net.minecraft.world.entity.player.Inventory inv = actor.getInventory();
            boolean alreadyHasMap = actor.getOffhandItem().is(
                    com.myriad.registry.ModItems.TACTICAL_MAP.get());
            for (int i = 0; i < inv.getContainerSize() && !alreadyHasMap; i++) {
                alreadyHasMap = inv.getItem(i).is(com.myriad.registry.ModItems.TACTICAL_MAP.get());
            }
            if (!alreadyHasMap) {
                if (inv.getItem(8).isEmpty()) inv.setItem(8, stack);
                else if (!inv.add(stack)) {
                    net.minecraft.world.item.ItemStack displaced = inv.getItem(8);
                    inv.setItem(8, stack);
                    actor.drop(displaced, false, net.minecraft.util.Prediction.SERVER_ONLY);
                }
            }
            return cancelled;
        }
        if (!isInitialWeapon(stack)) {
            return cancelled;
        }
        cancelled=true;
        item.discard();
        net.minecraft.world.entity.player.Player player = actor;
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        net.minecraft.world.item.ItemStack slot0 = inv.getItem(0);
        if (!slot0.isEmpty() && !isInitialWeapon(slot0)) {
            if (!inv.add(slot0)) {
                player.drop(slot0, false, net.minecraft.util.Prediction.SERVER_ONLY);
            }
        }
        inv.setItem(0, stack);

        return cancelled;
    }

    /** F 键交换前由服务端拦截：专属初始武器不可进入副手。 */
    public static boolean onSwapHands(LivingEntity subject, net.minecraft.world.item.ItemStack toOffhand) {
        boolean cancelled=false;
        if (!com.myriad.game.ModState.isEnabled()
                || !(subject instanceof ServerPlayer)) {
            return cancelled;
        }
        if (isInitialWeapon(toOffhand)) {
            cancelled=true;
        }

        return cancelled;
    }

    /** 是否为已注册的专属初始武器。 */
    public static boolean isInitialWeapon(net.minecraft.world.item.ItemStack stack) {
        return com.myriad.registry.ModItems.isInitialWeaponItem(stack)
                && stack.has(net.minecraft.core.component.DataComponents.UNBREAKABLE);
    }

    public static void onPlayerTick(Player subject) {
        PlayerTickSystem.tick(subject);
    }

    // ---- 传送阵交互（墨尘 W：队友右键传送） ----

    /** 右键隐形盔甲架 = 墨尘传送阵：传送至另一个传送阵或己方基地传送门 */
    public static boolean onEntityInteract(Player subject, net.minecraft.world.entity.Entity target) {
        boolean cancelled=false;
        if (subject.level().isClientSide()) {
            return cancelled;
        }
        if (!(subject instanceof ServerPlayer player)) {
            return cancelled;
        }
        if (com.myriad.game.LobbyEntities.onEntityInteract(player, target)) {
            return true;
        }
        if (target instanceof LivingEntity living
                && com.myriad.game.JiarenManager.isJiaren(living.getUUID())) {
            if (!com.myriad.game.JiarenManager.mayEdit(player, living)) return true;
            com.myriad.network.Packets.sendToPlayer(player,
                    new NetworkSetup.OpenJiarenSettingsPayload(living.getId(),
                            (float) com.myriad.game.JiarenManager.physicalDefense(living),
                            (float) com.myriad.game.JiarenManager.magicDefense(living)));
            cancelled=true;
            return cancelled;
        }
        if (!(target instanceof net.minecraft.world.entity.decoration.ArmorStand stand)) {
            return cancelled;
        }
        com.myriad.character.skills.xuanchen.ChuanSongZhenSkill.onInteract(player, stand);

        return cancelled;
    }

    /** 法师手持初始武器右键发射魔法弹，攻速决定发射间隔。 */
    public static void onRightClickItem(Player subject, net.minecraft.world.item.ItemStack stack) {
        if (subject.level().isClientSide()) {
            return;
        }
        if (!(subject instanceof ServerPlayer player)) {
            return;
        }
        if (com.myriad.game.LobbySafety.isLobby(player)) {
            return;
        }
        if (!com.myriad.game.ModState.isEnabled()) {
            return;
        }
        if (com.myriad.game.TacticalSupplySystem.tryUse(player, stack)) {
            return;
        }
        if (player.isUsingItem()) {
            return;
        }
        com.myriad.combat.MagicBullet.tryFire(player, stack);
    }

    /** 准星指向方块时仍允许侦灵图腾按选点规则放置，并阻止方块交互吞掉右键。 */
    public static boolean onRightClickBlock(Player subject, net.minecraft.world.item.ItemStack stack) {
        boolean cancelled=false;
        if (subject.level().isClientSide()
                || !(subject instanceof ServerPlayer player)
                || !com.myriad.game.ModState.isEnabled()
                || !stack.is(com.myriad.registry.ModItems.SCOUT_TOTEM.get())) {
            return cancelled;
        }
        if (com.myriad.game.TacticalSupplySystem.tryUse(player, stack)) {
            cancelled=true;
        }

        return cancelled;
    }

    // ---- 伤害：打断汲取 + 影刹被动挂钩 ----

    // ---- 攻击/伤害事件 ----

    /** 近战允许原版点选攻击，远程仍禁止原版近战包绕过各自的弹体与冷却。 */
    public static boolean onPlayerAttack(Player subject, net.minecraft.world.entity.Entity target) {
        boolean cancelled=false;
        if (com.myriad.game.LobbySafety.blockAttack(subject, target)) {
            return true;
        }
        if (!com.myriad.game.ModState.isEnabled()) {
            return cancelled;
        }
        if (subject instanceof ServerPlayer player && target instanceof net.minecraft.world.entity.Interaction interaction
                && com.myriad.character.skills.yike.RefractionPrisms.onInteractionAttack(player, interaction)) {
            return true;
        }
        if (subject instanceof ServerPlayer player && !(target instanceof net.minecraft.world.entity.Interaction)
                && (target instanceof LivingEntity living && !TrainingGround.mayInteract(player, living)
                        || !com.myriad.combat.VanillaMeleeAttack.prepare(player, target))) cancelled = true;

        return cancelled;
    }

    // ---- 伤害进入、实际扣血与反馈（已收拢至 DamageEventSystem） ----

    public static void onIncomingDamage(DamageContext event) {
        com.myriad.combat.DamageEventSystem.onIncomingDamage(event);
    }

    public static void onDamageApplied(DamageContext transaction, float damage) {
        com.myriad.combat.DamageEventSystem.onDamageApplied(transaction, damage);
    }

    // ---- 死亡、击杀奖励 ----

    public static boolean blockVanillaKnockback(LivingEntity subject) {
        return com.myriad.combat.DamageEventSystem.blockVanillaKnockback(subject);
    }

    public static void beginHeroLife(UUID player) {
        LAST_PLAYER_DEATH_EVENT.remove(player);
    }

    public static boolean onMatchVoid(ServerPlayer player) {
        GameManager manager = GameManager.get();
        if (manager == null || !manager.isMatchHero(player) || player.isSpectator() || !player.isAlive()) return false;
        onLivingDeath(player, player.damageSources().fellOutOfWorld(), true);
        player.connection.resetPosition();
        return true;
    }

    public static boolean onLivingDeath(LivingEntity subject, net.minecraft.world.damagesource.DamageSource source) {
        return onLivingDeath(subject, source, false);
    }

    private static boolean onLivingDeath(LivingEntity subject, net.minecraft.world.damagesource.DamageSource source,
                                         boolean matchVoid) {
        boolean cancelled=false;
        com.myriad.combat.KnockbackBuffer.clear(subject.getUUID());
        ModShieldSystem.clearFor(subject.getUUID());
        if (!com.myriad.game.ModState.isEnabled()) {
            return cancelled;
        }
        if (subject.level().isClientSide()) {
            return cancelled;
        }
        if (com.myriad.game.LobbySafety.cancelDeath(subject)) {
            return true;
        }
        if (subject instanceof ServerPlayer player) {
            if (com.myriad.game.HeroRespawnSystem.isWaiting(player)) return true;
            if (!matchVoid && com.myriad.character.skills.qingluo.rework.BorrowedLife.interceptLethal(
                    player, source, creditedKiller(player, source.getEntity()))) {
                return true;
            }
            long deathTick = player.level().getGameTime();
            Long previousDeath = LAST_PLAYER_DEATH_EVENT.put(player.getUUID(), deathTick);
            if (previousDeath != null && deathTick - previousDeath <= 10L) {
                cancelled=true;
                return cancelled;
            }
            net.minecraft.world.entity.Entity deathKiller = creditedKiller(player, source.getEntity());
            if (deathKiller instanceof ServerPlayer killerPlayer && killerPlayer != player) {
                com.myriad.character.ability.AbilityRuntime.onHeroKilled(killerPlayer, player);
            }
            com.myriad.character.ability.AbilityRuntime.clear(player);

            com.myriad.game.TacticalSupplySystem.clearRegeneration(player);
            ModShieldSystem.clearFor(player);
            GameManager manager = GameManager.get();
            if (TrainingMode.isEnabled(player)) {
                cancelled=true;
                if (TrainingGround.isTraining(player)) TrainingGround.teleportToSpawn(player, player.level());
                player.setCamera(player);
                player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                player.fallDistance = 0;
                player.clearFire();
                player.damageCooldownTime = 20;
                PlayerHealthSystem.fill(player);
                get(player).setMana((float)player.getAttributeValue(ModAttributes.MAX_MANA));
                syncToClient(player);
                return cancelled;
            }

            net.minecraft.world.entity.Entity credited = creditedKiller(player, source.getEntity());
            if (matchVoid && manager != null) {
                com.myriad.combat.DeathRecaps.diedInVoid(player, source, manager.recordVoidDeath(player));
            } else {
                com.myriad.combat.DeathRecaps.died(player, source);
                if (manager != null) manager.recordHeroDeath(player, credited);
            }
            if (credited instanceof ServerPlayer killer) {

                if (killer != player && killer.isAlive() && !killer.isSpectator()
                        && CharacterType.byId(get(killer).getCharacterId()) == CharacterType.FENJUE
                        && !com.myriad.character.rework.FirstGroupSkills.active(get(killer).getCharacterId())
                        && get(killer).getFaction() != null && get(killer).getFaction() != get(player).getFaction()) {
                    com.myriad.combat.CombatTelemetry.heal(killer,
                            Math.max(0, killer.getMaxHealth() - killer.getHealth()) * .30F, "kill");
                }
            }
            com.myriad.player.EntityState.data(player).putInt("myriad_deaths_without_kill",
                    Math.min(20,com.myriad.player.EntityState.data(player).getIntOr("myriad_deaths_without_kill",0)+1));
            com.myriad.player.EntityState.data(player).remove("myriad_last_hero");
            com.myriad.player.EntityState.data(player).remove("myriad_last_hero_at");
            if (TrainingGround.canFight(player)) {
                cancelled=true;
                com.myriad.game.HeroRespawnSystem.begin(player, matchVoid);
            }
            return cancelled;
        }
        // 野怪死亡：先发放击杀奖励（依赖存活标记），再清理标记 + 安排重生
        if (subject instanceof net.minecraft.world.entity.LivingEntity living
                && com.myriad.game.MonsterManager.isMonster(living)) {
            ServerPlayer killer = source.getEntity() instanceof ServerPlayer player ? player : null;
            if (killer != null) com.myriad.game.MonsterManager.onKill(killer, living);
            com.myriad.game.MonsterManager.onDeath(living, killer);
        }
        if (subject instanceof net.minecraft.world.entity.LivingEntity living
                && com.myriad.game.LaneSystem.isManaged(living)) {

            com.myriad.game.LaneSystem.onDeath(living, source.getEntity(),
                    source.is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL));
            return cancelled;
        }

        // 焚诀被动【焚天战意】：每击杀一名敌方玩家，回复自身 30% 已损失生命值
        if (source.getEntity() instanceof ServerPlayer killer
                && subject instanceof ServerPlayer victim
                && CharacterType.byId(get(killer).getCharacterId()) == CharacterType.FENJUE
                && !com.myriad.character.rework.FirstGroupSkills.active(get(killer).getCharacterId())) {
            GameManager mgr = GameManager.get();
            boolean enemy = mgr == null
                    || mgr.factionOf(killer) != mgr.factionOf(victim);
            if (enemy && killer.isAlive()) {
                float lost = killer.getMaxHealth() - killer.getHealth();
                if (lost > 0) {
                    com.myriad.combat.CombatTelemetry.heal(killer, lost * 0.30f, "kill");
                    killer.level().sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                            killer.getX(), killer.getY() + 1.0, killer.getZ(),
                            24, 0.4, 0.4, 0.4, 0.06);
                }
            }
        }

        return cancelled;
    }

    public static void assignTeam(ServerPlayer player, Faction faction) {
        // Consume a pending round reset before writing the administrator's new choice.
        if (GameManager.get() != null) {
            GameManager.get().onPlayerJoin(player);
        }
        PlayerData data = get(player);
        if (data != null) {
            data.setFaction(faction);
        }
        com.myriad.player.PlayerNames.refresh(player);
        syncToClient(player);
    }

    // ---- 游戏设置 UI（服务端处理） ----

    /** 发送当前游戏设置 */
    public static void sendGameSettings(ServerPlayer requester) {
        java.util.Map<String, Integer> settings = new java.util.HashMap<>();
        if (!LaneSystem.hasCrystals()) settings.put("matchDuration", GameRules.MATCH_DURATION_SECONDS);
        var manager = GameManager.get();
        boolean editable = requester.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)
                && manager != null && manager.getPhase() == GameManager.Phase.WAITING;
        settings.put("editable", editable ? 1 : 0);
        settings.put("spiritPerExtract", com.myriad.game.GameRules.SPIRIT_PER_EXTRACT);
        settings.put("channelTicks", com.myriad.game.GameRules.CHANNEL_TICKS);
        com.myriad.network.Packets.sendToPlayer(requester,
                new NetworkSetup.GameSettingsPayload(settings));
    }

    /** 修改游戏设置（仅开局前、管理员；值域约束后应用） */
    public static void updateGameSetting(ServerPlayer admin, String key, int value) {
        if (!admin.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)) {
            return;
        }
        GameManager manager = GameManager.get();
        if (manager == null || manager.getPhase() != GameManager.Phase.WAITING) {
            admin.sendSystemMessage(Component.translatable("message.myriad.settings_only_before"));
            sendGameSettings(admin);
            return;
        }
        switch (key) {
            case "matchDuration" -> {
                if (!LaneSystem.hasCrystals()) GameRules.MATCH_DURATION_SECONDS = Math.clamp(value, 60, 7200);
            }
            case "spiritPerExtract" -> com.myriad.game.GameRules.SPIRIT_PER_EXTRACT =
                    Math.max(1, Math.min(value, 1000));
            case "channelTicks" -> com.myriad.game.GameRules.CHANNEL_TICKS =
                    Math.max(20, Math.min(value, 600));
            default -> {
                return;
            }
        }
        sendGameSettings(admin);
    }

    // ---- 装备系统 ----

    /** 商店购买装备 */
    public static void buyEquipment(ServerPlayer player, String equipId) {
        PlayerData data = get(player);
        boolean bought = data != null && com.myriad.game.ModState.isEnabled()
                && com.myriad.player.EquipmentSystem.buy(player, data, equipId);
        com.myriad.network.UiFeedbackPayload.purchase(player, bought);
        if (bought) {
            syncToClient(player);
        }
    }

    /** 商店购买消耗品、陷阱或视野饰品。 */
    public static void buySupply(ServerPlayer player, String supplyId) {
        boolean bought = com.myriad.game.ModState.isEnabled()
                && com.myriad.game.TacticalSupplySystem.buy(player, supplyId);
        com.myriad.network.UiFeedbackPayload.purchase(player, bought);
    }

    /** 出售装备（返还 70% 价格） */
    public static void sellEquipment(ServerPlayer player, int slot) {
        PlayerData data = get(player);
        if (data == null || !com.myriad.game.ModState.isEnabled()) {
            return;
        }
        if (com.myriad.player.EquipmentSystem.sell(player, data, slot)) {
            syncToClient(player);
        }
    }

    /** 合成装备（组件原价抵消） */
    public static void craftEquipment(ServerPlayer player, String equipId) {
        PlayerData data = get(player);
        if (data == null || !com.myriad.game.ModState.isEnabled()) {
            return;
        }
        if (com.myriad.player.EquipmentSystem.buy(player, data, equipId)) {
            syncToClient(player);
        }
    }

    /** 训练模式 GUI 操作（仅训练模式）：升级、金币、阵营与训练开关。 */
    public static void trainAction(ServerPlayer player, String type, boolean value) {
        com.myriad.game.TrainingActions.apply(player,type,value);
    }

    /** 模组开关广播：通知全体并同步客户端状态；关闭时重置全体为原版属性，开启时恢复模组初始属性 */
    public static void broadcastModState(MinecraftServer server) {
        Component message = Component.translatable(
                com.myriad.game.ModState.isEnabled()
                        ? "message.myriad.mod_enabled_broadcast"
                        : "message.myriad.mod_disabled_broadcast");
        server.getPlayerList().broadcastSystemMessage(message, false);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // 先彻底重置（清除全部 modifier + 恢复注册默认值），再应用目标属性集
            CharacterType.applyVanillaAttributes(player);
            if (com.myriad.game.ModState.isEnabled()) {
                PlayerData d = get(player);
                CharacterType.applyInitialAttributes(player,
                        CharacterType.byId(d == null ? null : d.getCharacterId()));
                if (d != null) {
                    LevelSystem.applyLevelAttributes(player, d.getLevel());
                    d.resetEquipApplied();
                    com.myriad.player.EquipmentSystem.apply(player, d);
                    RetiredRuneCleanup.clean(player);
                }
            }
            com.myriad.player.PlayerNames.refresh(player);
            syncToClient(player);
        }
    }

    // ---- 开局管理 UI（服务端处理） ----

    /** 发送在线玩家与阵营列表（factionId 0=未分配 1=守护 2=毁灭） */
    public static void sendTeamList(ServerPlayer requester) {
        java.util.Map<String, Integer> teams = new java.util.HashMap<>();
        MinecraftServer server = ((net.minecraft.server.level.ServerLevel) requester.level()).getServer();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            PlayerData d = get(p);
            Faction f = d == null ? null : d.getFaction();
            teams.put(p.getName().getString(), f == null ? 0 : (f == Faction.GUARDIAN ? 1 : 2));
        }
        com.myriad.network.Packets.sendToPlayer(requester,
                new NetworkSetup.TeamListPayload(teams, com.myriad.game.MatchArena.active().id,
                        com.myriad.game.MatchArena.available(server, com.myriad.game.MatchArena.Mode.DUEL)));
    }

    public static void broadcastArenaTeams(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sendTeamList(player);
    }

    public static void selectArenaByAdmin(ServerPlayer admin, String arenaId) {
        if (!admin.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)) {
            admin.sendSystemMessage(Component.translatable("message.myriad.no_permission"));
            sendTeamList(admin);
            return;
        }
        MinecraftServer server = admin.level().getServer();
        var error = com.myriad.game.MatchArena.selectError(server, arenaId);
        if (error != null) admin.sendSystemMessage(error);
        broadcastArenaTeams(server);
    }

    /** UI 中把玩家拖入阵营 */
    public static void setTeamByAdmin(ServerPlayer admin, String playerName, int factionId) {
        if (!admin.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)) {
            return;
        }
        if (GameManager.get() == null || GameManager.get().getPhase() != GameManager.Phase.WAITING
                || factionId < 0 || factionId > 2) return;
        ServerPlayer target = null;
        MinecraftServer server = ((net.minecraft.server.level.ServerLevel) admin.level()).getServer();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.getName().getString().equals(playerName)) {
                target = p;
                break;
            }
        }
        if (target == null) {
            return;
        }
        Faction faction = factionId == 1 ? Faction.GUARDIAN : factionId == 2 ? Faction.DESTRUCTION : null;
        assignTeam(target, faction);
        sendTeamList(admin);
    }

}
