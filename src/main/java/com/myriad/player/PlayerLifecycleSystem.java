package com.myriad.player;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.chixiao.ChiXiaoSkills;
import com.myriad.character.skills.fenjue.FenJueBaoFaSkill;
import com.myriad.character.skills.fenjue.FenJuePassiveSkill;
import com.myriad.character.skills.fenjue.FenTianHuoHaiSkill;
import com.myriad.character.skills.fenjue.LieYanZhanSkill;
import com.myriad.character.skills.fenjue.RongYanLaoLongSkill;
import com.myriad.character.skills.hanze.HanzeSkills;
import com.myriad.character.skills.lingyuan.LingYuanSkills;
import com.myriad.character.skills.qingluo.QingLuoSkills;
import com.myriad.character.skills.sulan.JiFengTuCiSkill;
import com.myriad.character.skills.sulan.LingFengBiaoJiSkill;
import com.myriad.character.skills.sulan.SuLanPassiveSkill;
import com.myriad.character.skills.sulan.YuFengQianLiSkill;
import com.myriad.character.skills.tianxing.LeiJieZhanSkill;
import com.myriad.character.skills.xuanchen.ChuanSongZhenSkill;
import com.myriad.character.skills.xuanchen.LingFuSkill;
import com.myriad.character.skills.xuanchen.MoYangHuZhenSkill;
import com.myriad.character.skills.xuanchen.ZhouTianFuZhenSkill;
import com.myriad.character.skills.yingxiao.YingShaSkill;
import com.myriad.character.skills.yunsheng.YunShengSkills;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageEventSystem;
import com.myriad.combat.DeathEventSystem;
import com.myriad.combat.effect.FrozenControlSystem;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.FullGameReset;
import com.myriad.game.GameManager;
import com.myriad.game.duel.Duels;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.LobbyEntities;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.integration.RealmSession;
import net.minecraft.server.level.ServerLevel;
import com.myriad.game.lobby.MatchTeams;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.VanillaSession;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.payload.MatchTabPayload;
import com.myriad.network.payload.TeamStatusPayload;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * 集中编排服务端起停、逐刻调度以及玩家登录、退出、重生克隆与会话/对局重置规则。
 */
public final class PlayerLifecycleSystem {
    public static final int MAX_VIEW_DISTANCE = 10;
    public static final int MAX_SIMULATION_DISTANCE = 8;

    private static final Set<UUID> SESSION_PLAYERS = new HashSet<>();
    private static Integer savedDedicatedViewDistance;
    private static Integer savedDedicatedSimulationDistance;

    private PlayerLifecycleSystem() { }

    public static boolean shouldCapServerDistances() {
        return !RealmSession.isManaged() && ModState.isEnabled();
    }

    /** 独立服启用模组时仅收紧上限（不抬高原本更低的设置），并记录原值以便关闭时恢复。 */
    public static void enforceDedicatedServerDistanceCap(MinecraftServer server) {
        if (!server.isDedicatedServer() || !shouldCapServerDistances()) return;
        var distances = server.getPlayerList();
        int view = distances.getViewDistance();
        if (view > MAX_VIEW_DISTANCE) {
            if (savedDedicatedViewDistance == null) savedDedicatedViewDistance = view;
            distances.setViewDistance(MAX_VIEW_DISTANCE);
        }
        int sim = distances.getSimulationDistance();
        if (sim > MAX_SIMULATION_DISTANCE) {
            if (savedDedicatedSimulationDistance == null) savedDedicatedSimulationDistance = sim;
            distances.setSimulationDistance(MAX_SIMULATION_DISTANCE);
        }
    }

    /** 独立服关闭模组时恢复先前记录的视距与模拟距离。 */
    public static void restoreDedicatedServerDistances(MinecraftServer server) {
        if (!server.isDedicatedServer()) return;
        var distances = server.getPlayerList();
        if (savedDedicatedViewDistance != null) {
            distances.setViewDistance(savedDedicatedViewDistance);
            savedDedicatedViewDistance = null;
        }
        if (savedDedicatedSimulationDistance != null) {
            distances.setSimulationDistance(savedDedicatedSimulationDistance);
            savedDedicatedSimulationDistance = null;
        }
    }

    public static void onServerStarting(MinecraftServer server) {
        SESSION_PLAYERS.clear();
        savedDedicatedViewDistance = null;
        savedDedicatedSimulationDistance = null;
        GameManager.create();
        MatchArena.initialize(server);
    }

    /** Fabric STARTING precedes levels and the player list; map/runtime binding needs both. */
    public static void onServerStarted(MinecraftServer server) {
        GameManager.get().setServer(server);
        if (!com.myriad.game.intro.Trial.active(server)) RealmSession.load(server);
        MonsterManager.initialize(server);
        LaneSystem.initialize(server);
        VisionSystem.initialize(server);
        MapSystem.initialize(server);
        if (com.myriad.game.intro.Trial.active(server)) return;
        com.myriad.game.realm.SkyLiveSession.recoverOrphaned(server);
        MatchProgress.load(server);
        RealmSession.reconcileAfterCheckpoint(server);
    }

    public static void onServerStopping(MinecraftServer server) {
        if (com.myriad.game.intro.Trial.active(server)) { com.myriad.game.intro.Trial.close(); return; }
        Duels.abort(server);
        TrainingGround.closeAll(server);
        if (GameManager.get() != null) GameManager.get().closeLiveRealmfall(server);
        MatchProgress.onServerStopping(server);
    }

    public static void onServerStopped(MinecraftServer server) {
        com.myriad.game.duel.DuelLobby.clear();
        BattleSnapshots.clearRosterCache();
        com.myriad.game.ai.AiMatchRuntime.cleanup(server);
        AbilityRuntime.clearAll();
        BaseRules.clear();
        SESSION_PLAYERS.clear();
        savedDedicatedViewDistance = null;
        savedDedicatedSimulationDistance = null;
        RealmSession.clearRuntime();
        DamageEventSystem.clearAll();
        DeathEventSystem.clearAll();
        KnockbackBuffer.clearAll();
        MapSystem.shutdown();
        VisionSystem.shutdown();
        LaneSystem.shutdown();
        MonsterManager.shutdown();
        MatchArena.shutdown();
        GameManager.destroy();
        HeroRespawnSystem.clear();
        LobbyEntities.clear();
        ModState.setEnabled(false);
        TrainingMode.setEnabled(false);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoGoldCost(false);
        TrainingMode.setNoMana(false);
    }

    /** 服务端每 tick：对局状态、选人轮次与野怪重生。 */
    public static void onServerTick(MinecraftServer server) {
        AbilityRuntime.cleanup();
        if (com.myriad.game.intro.Trial.active(server)) {
            com.myriad.game.intro.Trial.tick();
            VisionSystem.tick(server.overworld());
            TacticalSupplySystem.tick(server.overworld());
            return;
        }
        boolean managedRealm = RealmSession.isManaged();
        if (server.overworld().getGameTime() % 20 == 0) MatchTeams.sync(server);
        enforceDedicatedServerDistanceCap(server);
        if (ModState.isEnabled()) TrainingGround.tick(server);
        LobbyEntities.tick(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!managedRealm || ModState.isActiveFor(player)) {
                // Vanilla spectator teleports can target players in other dimensions.
                if (player.isSpectator() && MatchSpectators.watching(player)
                        && (com.myriad.game.duel.Duels.spectator(player.getUUID())
                                ? player.level() != com.myriad.game.duel.DuelArena.level(server)
                                : !MatchArena.isArenaLevel(player.level()))) {
                    MatchSpectators.leave(player);
                }
                BaseRules.tick(player);
            }
        }
        GameManager manager = GameManager.get();
        ServerLevel arena = MatchArena.arenaLevel(server);
        if (Duels.active()) {
            arena = com.myriad.game.duel.DuelArena.level(server);
            if (arena != null && !Duels.paused()) TacticalSupplySystem.tick(arena);
        } else if (manager != null && ModState.isEnabled() && arena != null) {
            if (com.myriad.game.ai.MatchControl.waitForPlayers(server)) return;
            MatchTabPayload.sync(server);
            TeamStatusPayload.sync(server);
            manager.tick(server, server.overworld().getGameTime());
            com.myriad.game.ai.AiMatchRuntime.tickServer(server, server.overworld().getGameTime());
            manager.checkTimeout(server.overworld().getGameTime());
            if (manager.getPhase() != GameManager.Phase.ENDED) {
                MonsterManager.tick(arena);
                LaneSystem.tick(arena);
                manager.settleCloudforge(arena);
                MapSystem.tick(arena);
                TacticalSupplySystem.tick(arena);
            }
        }
        // 即使模组刚被关闭也要继续发送一次“关闭迷雾”，避免客户端保留旧可见列表。
        if (manager != null && arena != null && (!managedRealm || ModState.isEnabled())) {
            VisionSystem.tick(arena);
        }
        if (server.overworld().getGameTime() % 200 == 0) MatchProgress.save(server);
    }

    /** Reset every participant once per hosted world session, including late joiners. */
    public static void resetForHostSession(ServerPlayer player) {
        var tag = EntityState.data(player);
        tag.remove("myriad_deaths_without_kill");
        tag.remove("myriad_last_hero");
        tag.remove("myriad_last_hero_at");
        tag.remove("myriad_hawk_ready");
        tag.remove("myriad_chill_until");
        tag.remove("myriad_corrode_until");
        tag.remove("myriad_fear_until");
        PlayerDataProvider.set(player, new PlayerData());
        player.getInventory().clearContent();
        player.containerMenu.setCarried(ItemStack.EMPTY);
        player.removeAllEffects();
        player.setAbsorptionAmount(0);
        player.clearFire();
        player.resetFallDistance();
        player.setDeltaMovement(Vec3.ZERO);
        player.experienceLevel = 0;
        player.totalExperience = 0;
        player.experienceProgress = 0;
        CharacterType.applyVanillaAttributes(player);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5);
        PlayerNames.refresh(player);
    }

    public static void onPlayerLoggedIn(Player subject) {
        Myriad.LOGGER.info("[login] PlayerLoggedInEvent fired for {}",
                subject.getName().getString());
        if (!(subject instanceof ServerPlayer player)) return;
        MinecraftServer server = player.level().getServer();
        DeathEventSystem.beginHeroLife(player.getUUID());
        RetiredRuneCleanup.clean(player);
        if (com.myriad.game.intro.Trial.active(server)) {
            com.myriad.game.intro.Trial.login(player);
            return;
        }

        if (RealmSession.isRealmHost(server)) {
            if (!ModState.isEnabled() || !RealmSession.isMember(player.getUUID())) {
                if (RealmSession.consumePendingRestore(server, player.getUUID())
                        || VanillaSession.hasSnapshot(player)
                        || TrainingGround.hasSnapshot(player)
                        || RealmSession.isInMyriadDimension(player)) {
                    RealmSession.completePendingExit(player);
                } else {
                    FullGameReset.markSynced(player);
                    BattleSnapshots.syncPlayerHud(player, true);
                }
                return;
            }
        }

        if (ModState.isActiveFor(player) && Duels.reconnect(player)) return;
        if (ModState.isActiveFor(player)) com.myriad.game.ai.MatchControl.reconnect(player);
        MatchSpectators.leave(player);
        TrainingGround.onLogin(player);
        if (!ModState.isEnabled()) {
            VanillaSession.restore(player);
            FullGameReset.onLogin(player);
            if (GameManager.get() != null) GameManager.get().onPlayerJoin(player);
            BattleSnapshots.syncPlayerHud(player, true);
            return;
        }
        VanillaSession.capture(player);
        FullGameReset.onLogin(player);
        Duels.deliver(player,false);
        com.myriad.game.ReportOutbox.deliver(player);
        if (!RealmSession.isManaged() && !server.isDedicatedServer() && SESSION_PLAYERS.add(player.getUUID())
                && (GameManager.get() == null || GameManager.get().getPhase() == GameManager.Phase.WAITING)) {
            resetForHostSession(player);
        }
        GameManager manager = GameManager.get();
        if (manager != null) {
            manager.onPlayerJoin(player);
        }
        com.myriad.game.ai.AiMatchRuntime.syncProfilesToViewer(player);
        if (HeroRespawnSystem.isWaiting(player)) {
            HeroRespawnSystem.onReconnect(player);
        } else if (shouldAutoRouteToLobbyOnLogin(player, manager)) {
            LobbySystem.teleportToLobby(player);
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null) {
            data.ensureLevelRewards(data.getLevel());
        }
        if (ModState.isActiveFor(player)) {
            CharacterType.applyInitialAttributes(player,
                    CharacterType.byId(data == null ? null : data.getCharacterId()));
        } else {
            // 模组关闭：重置为原版基础属性
            CharacterType.applyVanillaAttributes(player);
        }
        // 先重置基础属性（会清 modifier），再应用角色成长加成
        if (data != null) {
            LevelSystem.applyLevelAttributes(player, data.getLevel());
            FirstGroupGrowth.apply(player, data);
            RetiredRuneCleanup.clean(player);
            if (!HeroRespawnSystem.isWaiting(player)) {
                InitialLoadout.applyWeaponLock(player, data);
                com.myriad.character.skills.huzuo.TwinReconnect.login(player);
            }
        }
        BattleSnapshots.syncPlayerHud(player, true);
    }

    private static boolean shouldAutoRouteToLobbyOnLogin(ServerPlayer player, GameManager manager) {
        if (RealmSession.isManaged() && !RealmSession.isMember(player.getUUID())) {
            return false;
        }
        if (TrainingGround.isTraining(player) || player.isCreative() || player.isSpectator()) {
            return false;
        }
        if (manager != null && manager.isParticipant(player.getUUID())
                && manager.getPhase() != GameManager.Phase.WAITING) {
            return false;
        }
        return true;
    }

    public static void onPlayerLoggedOut(Player subject) {
        if (!(subject instanceof ServerPlayer player)) return;
        com.myriad.game.arena.CloudforgeEvents.disconnect(player);
        if (Duels.disconnect(player)) return;
        if (com.myriad.game.ai.MatchControl.disconnect(player)) {
            GameManager.get().onPlayerQuit(player);
            RealmSession.onPlayerDisconnect(player);
            return;
        }
        com.myriad.character.skills.huzuo.TwinReconnect.logout(player);
        TrainingGround.onLogout(player);
        AbilityRuntime.clear(player);
        DeathEventSystem.beginHeroLife(player.getUUID());
        BaseRules.logout(player);
        KnockbackBuffer.clear(player.getUUID());
        TacticalSupplySystem.clearRegeneration(player);
        clearSkillStates(player);
        ModShieldSystem.clearFor(player.getUUID());
        if (GameManager.get() != null) {
            GameManager.get().onPlayerQuit(player);
        }
        RealmSession.onPlayerDisconnect(player);
    }

    /** 模组重新开启前清除在线玩家的临时技能状态；实体本身由 ModEntityTracker 统一回收。 */
    public static void clearModGeneratedState(MinecraftServer server) {
        AbilityRuntime.clearAll();
        RecallSystem.clear();
        DamageEventSystem.clearAll();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!RealmSession.isManaged() || RealmSession.isMember(player.getUUID())) {
                clearMatchPlayerState(player);
            }
        }
        com.myriad.game.ai.AiMatchRuntime.cleanup(server);
        ModShieldSystem.clearAll();
        MonsterManager.clearGenerated(server);
        JiarenManager.clearGenerated(server);
        TacticalSupplySystem.clear();
    }

    /** Clear one participant without touching other matches or training players. */
    public static void clearMatchPlayerState(ServerPlayer player) {
        AbilityRuntime.clear(player);
        RecallSystem.cancel(player);
        DamageEventSystem.clearFor(player.getUUID());
        clearSkillStates(player);
        ModShieldSystem.clearFor(player);
    }

    private static void clearSkillStates(ServerPlayer player) {
        UUID id = player.getUUID();
        YingShaSkill.clearFor(id);
        LeiJieZhanSkill.clearFor(id);
        LingFuSkill.clearFor(id);
        ChuanSongZhenSkill.clearFor(id);
        MagicBullet.clearFor(id);
        BasicAttackSystem.clearFor(id);
        MoYangHuZhenSkill.clearFor(player);
        ZhouTianFuZhenSkill.clearFor(player);
        LieYanZhanSkill.clearFor(id);
        RongYanLaoLongSkill.clearFor(player);
        FenTianHuoHaiSkill.clearFor(id);
        FenJueBaoFaSkill.clearFor(id);
        FenJuePassiveSkill.clearFor(id);
        SuLanPassiveSkill.clearFor(id);
        JiFengTuCiSkill.clearFor(id);
        LingFengBiaoJiSkill.clearFor(id);
        WindWallSystem.clearFor(id);
        SilenceSystem.clearFor(id);
        FrozenControlSystem.clearFor(id);
        YuFengQianLiSkill.clearFor(id);
        HanzeSkills.clearFor(id);
        LingYuanSkills.clearFor(id);
        QingLuoSkills.clearFor(id);
        ChiXiaoSkills.clearFor(id);
        YunShengSkills.clearFor(player);
    }

    /** 玩家重生（实体克隆）时复制全部数据（技能等级/冷却/属性购点等），并重建属性加成 */
    public static void onPlayerClone(Player original, Player newPlayer) {
        PlayerData oldData = PlayerDataProvider.get(original);
        PlayerData newData = PlayerDataProvider.get(newPlayer);
        if (oldData == null || newData == null) {
            return;
        }
        newData.copyStateFrom(oldData);
        Myriad.LOGGER.info("[clone] {} data copied (faction={}, char={})",
                newPlayer.getName().getString(), oldData.getFaction(), oldData.getCharacterId());
        if (newPlayer instanceof ServerPlayer serverPlayer) {
            if (ModState.isActiveFor(serverPlayer) && newData.getCharacterId() != null) {
                CharacterType.applyInitialAttributes(serverPlayer,
                        CharacterType.byId(newData.getCharacterId()));
                LevelSystem.applyLevelAttributes(serverPlayer, newData.getLevel());
                FirstGroupGrowth.apply(serverPlayer, newData);
                RetiredRuneCleanup.clean(serverPlayer);
                PlayerHealthSystem.fill(serverPlayer);
                InitialLoadout.applyWeaponLock(serverPlayer, newData);
            } else {
                CharacterType.applyVanillaAttributes(serverPlayer);
            }
            BattleSnapshots.syncPlayerHud(serverPlayer, true);
            PlayerNames.refresh(serverPlayer);
        }
    }
}
