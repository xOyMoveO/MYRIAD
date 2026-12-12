package com.myriad.player;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.FirstGroupGrowth;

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
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.lane.SpiritFlow;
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
    // ---- 选角、技能升级与布阵（已收拢至 CharacterActions） ----

    public static void chooseCharacter(ServerPlayer player, CharacterType type) {
        com.myriad.character.CharacterActions.chooseCharacter(player, type);
    }

    public static void applyChosenCharacter(ServerPlayer player, PlayerData data) {
        com.myriad.character.CharacterActions.applyChosenCharacter(player, data);
    }

    public static void upgradeSkill(ServerPlayer player, String skillId) {
        com.myriad.character.CharacterActions.upgradeSkill(player, skillId);
    }

    public static void confirmPlacement(ServerPlayer player) {
        com.myriad.character.CharacterActions.confirmPlacement(player);
    }

    public static void cancelPlacement(ServerPlayer player) {
        com.myriad.character.CharacterActions.cancelPlacement(player);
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
        if (!(subject instanceof ServerPlayer player) || !com.myriad.game.ModState.isActiveFor(player)) {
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
    // ---- 初始武器与物品交互（已收拢至 InitialLoadout / PlayerInteractions） ----

    static void applyWeaponLock(ServerPlayer player, PlayerData data) {
        InitialLoadout.applyWeaponLock(player, data);
    }

    public static void resetInitialInventory(ServerPlayer player) {
        InitialLoadout.resetInitialInventory(player);
    }

    public static boolean onItemToss(Player actor, net.minecraft.world.entity.item.ItemEntity item) {
        return InitialLoadout.onItemToss(actor, item);
    }

    public static boolean onSwapHands(LivingEntity subject, net.minecraft.world.item.ItemStack toOffhand) {
        return InitialLoadout.onSwapHands(subject, toOffhand);
    }

    public static boolean isInitialWeapon(net.minecraft.world.item.ItemStack stack) {
        return InitialLoadout.isInitialWeapon(stack);
    }

    public static void onPlayerTick(Player subject) {
        PlayerTickSystem.tick(subject);
    }

    public static boolean onEntityInteract(Player subject, net.minecraft.world.entity.Entity target) {
        return com.myriad.combat.PlayerInteractions.onEntityInteract(subject, target);
    }

    public static void onRightClickItem(Player subject, net.minecraft.world.item.ItemStack stack) {
        com.myriad.combat.PlayerInteractions.onRightClickItem(subject, stack);
    }

    public static boolean onRightClickBlock(Player subject, net.minecraft.world.item.ItemStack stack) {
        return com.myriad.combat.PlayerInteractions.onRightClickBlock(subject, stack);
    }

    public static boolean onPlayerAttack(Player subject, net.minecraft.world.entity.Entity target) {
        return com.myriad.combat.PlayerInteractions.onPlayerAttack(subject, target);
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

    // ---- 死亡归因、奖励与复活（已收拢至 DeathEventSystem） ----

    public static void beginHeroLife(UUID player) {
        com.myriad.combat.DeathEventSystem.beginHeroLife(player);
    }

    public static boolean onMatchVoid(ServerPlayer player) {
        return com.myriad.combat.DeathEventSystem.onMatchVoid(player);
    }

    public static boolean onLivingDeath(LivingEntity subject, net.minecraft.world.damagesource.DamageSource source) {
        return com.myriad.combat.DeathEventSystem.onLivingDeath(subject, source);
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
        boolean bought = data != null && com.myriad.game.ModState.isActiveFor(player)
                && com.myriad.player.EquipmentSystem.buy(player, data, equipId);
        com.myriad.network.payload.UiFeedbackPayload.purchase(player, bought);
        if (bought) {
            syncToClient(player);
        }
    }

    /** 商店购买消耗品、陷阱或视野饰品。 */
    public static void buySupply(ServerPlayer player, String supplyId) {
        boolean bought = com.myriad.game.ModState.isActiveFor(player)
                && com.myriad.game.arena.TacticalSupplySystem.buy(player, supplyId);
        com.myriad.network.payload.UiFeedbackPayload.purchase(player, bought);
    }

    /** 出售装备（返还 70% 价格） */
    public static void sellEquipment(ServerPlayer player, int slot) {
        PlayerData data = get(player);
        if (data == null || !com.myriad.game.ModState.isActiveFor(player)) {
            return;
        }
        if (com.myriad.player.EquipmentSystem.sell(player, data, slot)) {
            syncToClient(player);
        }
    }

    /** 合成装备（组件原价抵消） */
    public static void craftEquipment(ServerPlayer player, String equipId) {
        PlayerData data = get(player);
        if (data == null || !com.myriad.game.ModState.isActiveFor(player)) {
            return;
        }
        if (com.myriad.player.EquipmentSystem.buy(player, data, equipId)) {
            syncToClient(player);
        }
    }

    /** 训练模式 GUI 操作（仅训练模式）：升级、金币、阵营与训练开关。 */
    public static void trainAction(ServerPlayer player, String type, boolean value) {
        com.myriad.game.training.TrainingActions.apply(player,type,value);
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
                new NetworkSetup.TeamListPayload(teams, com.myriad.game.arena.MatchArena.active().id,
                        com.myriad.game.arena.MatchArena.available(server, com.myriad.game.arena.MatchArena.Mode.DUEL)));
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
        var error = com.myriad.game.arena.MatchArena.selectError(server, arenaId);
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
