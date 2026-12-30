package com.myriad.client;

import com.myriad.client.firstperson.blade.ShuoView;
import com.myriad.client.firstperson.dagger.NightDaggerView;
import com.myriad.client.firstperson.heavy.FlameDaoView;
import com.myriad.client.firstperson.ranged.KehengView;
import com.myriad.client.gui.choice.CharacterGuideScreen;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.input.DashController;
import com.myriad.client.input.InputFeedback;
import com.myriad.client.input.LeapMotionClient;
import com.myriad.client.input.MeleeAttackBuffer;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudOverlay;
import com.myriad.client.hud.TeamHudOverlay;
import com.myriad.client.overlay.CombatStatsPanel;
import com.myriad.client.overlay.ControlStatusOverlay;
import com.myriad.client.overlay.KillAnnouncementOverlay;
import com.myriad.client.overlay.LowHealthVignette;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.particle.AbilityMeshParticle;
import com.myriad.client.particle.HitBloodEffect;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.DeathRecapStore;
import com.myriad.client.state.HanzeFrostView;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.client.state.MinimapClientState;
import com.myriad.client.state.SkillChargeClient;
import com.myriad.client.state.ZhoutianChannelView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.client.duel.DuelClient;

/**
 * 客户端持有的最新同步数据（由网络包更新，HUD 读取）。
 */
public final class ClientDataHolder {
    private ClientDataHolder() {}

    private static volatile PlayerDataPayload data = null;
    private static ClientLevel snapshotLevel;
    private static LocalPlayer snapshotPlayer;
    /** buff 快照到达时的客户端游戏刻（本地递减显示用） */
    private static int buffSnapshotTick = 0;
    /** 技能冷却快照到达时的客户端游戏刻；所有技能栏数字均逐 tick 推算。 */
    private static int skillCdSnapshotTick = 0;

    /** 普攻冷却快照到达时的客户端游戏刻；HUD 据此逐 tick 平滑刷新。 */
    private static int basicAttackSnapshotTick = 0;
    private static int magicBulletCooldown = 0;
    private static int magicBulletCooldownMax = 1;
    private static int magicBulletSnapshotTick = 0;
    /** 开局选人阶段最新状态（null = 无选人阶段） */
    private static volatile com.myriad.network.NetworkSetup.PickStatePayload pickState = null;

    public static void update(PlayerDataPayload payload) {
        if(data!=null&&(data.modEnabled()!=payload.modEnabled()||data.phaseId()!=payload.phaseId()
                ||!java.util.Objects.equals(data.characterId(),payload.characterId())))
            {com.myriad.client.particle.AbilityMeshParticle.reset();SkillChargeClient.reset();
                com.myriad.client.state.SulanClientState.reset();
                com.myriad.client.render.HeroGarbMotion.reset();}
        if (data != null && (data.modEnabled() != payload.modEnabled() || data.training() != payload.training()
                || !data.dimension().equals(payload.dimension()) || data.ownerEntityId() != payload.ownerEntityId()
                || data.phaseId() != payload.phaseId() || data.factionId() != payload.factionId()
                || !java.util.Objects.equals(data.characterId(), payload.characterId()))) {
            TeamSignalClient.reset(); ControlStatusOverlay.reset(); EnemyHealthBars.reset(); DeathRecapStore.clear();
            com.myriad.client.input.MeleeAssistInput.reset();
            TeamHudOverlay.clear();
            CombatHudOverlay.resetMotion();
            HudOverlay.resetTargetMotion();
            HudOverlay.resetHurtFeedback();
            HitFeedback.reset();
            HitBloodEffect.reset();
            LeapMotionClient.clear();
            LowHealthVignette.reset();
        }
        if (phase() == GameManager.Phase.PLAYING && (payload.phaseId() != 1 || payload.training()
                || payload.factionId() != data.factionId())) KillAnnouncementOverlay.clear();
        if(payload.combatActive()&&(data==null||!data.combatActive()))com.myriad.client.state.MatchResultsStore.resetBuild();
        com.myriad.client.state.MatchResultsStore.rememberBuild(payload);
        data = payload;
        if (!payload.modEnabled()) {
            if (DuelClient.view()!=null) {
                DuelClient.reset();
                var client=Minecraft.getInstance();
                if (DuelClient.owns(client.gui.screen())) client.setScreenAndShow(null);
            }
            com.myriad.client.state.MatchScene.clear();
            com.myriad.client.state.SulanClientState.reset();
            MatchBgm.onModDisabled();
            MatchTabOverlay.clear();
            TeamHudOverlay.clear();
            CombatHudOverlay.resetMotion();
            HudOverlay.resetTargetMotion();
            HudOverlay.resetHurtFeedback();
            HitFeedback.reset();
            HitBloodEffect.reset();
            pickState = null;
            RespawnSpectatorView.reset();
            ZhoutianChannelView.start(0);
            HanzeFrostView.start(0);
            KillAnnouncementOverlay.clear();
            DashController.start(0, 0, 0, 0);
            FogOfWarClient.reset();
            var mc = Minecraft.getInstance();
            boolean allowLobbyPreview = LobbyClient.snapshot() != null;
            if (mc.gui.screen() != null
                    && !(allowLobbyPreview && mc.gui.screen() instanceof com.myriad.client.gui.lobby.LobbyScreen)
                    && !(allowLobbyPreview && mc.gui.screen() instanceof com.myriad.client.gui.lobby.TrainScreen)
                    && !(mc.gui.screen() instanceof com.myriad.client.gui.choice.CharacterSelectScreen)
                    && !(mc.gui.screen() instanceof com.myriad.client.gui.choice.CharacterGuideScreen guide && guide.isChoosePreview())
                    && mc.gui.screen().getClass().getPackageName().startsWith("com.myriad.client.gui"))
                mc.setScreenAndShow(null);
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        snapshotLevel = mc.level;
        snapshotPlayer = p;
        buffSnapshotTick = p == null ? 0 : p.tickCount;
        skillCdSnapshotTick = buffSnapshotTick;
        basicAttackSnapshotTick = buffSnapshotTick;
    }

    /** Connection-local snapshots must never carry rendering rules into another world/server. */
    public static void resetConnection() {
        com.myriad.client.state.MatchScene.clear();
        MatchBgm.reset();
        UiFeedback.resetShopAccess();
        HudOverlay.resetHurtFeedback();
        HitFeedback.reset();
        MatchTabOverlay.clear();
        TeamHudOverlay.clear();
        CombatHudOverlay.resetMotion();
        HudOverlay.resetTargetMotion();
        HitBloodEffect.reset();
        LeapMotionClient.clear();
        LowHealthVignette.reset();
        MinimapClientState.update(null);
        LuoxiaPoseClient.reset();
        MeleeAttackBuffer.reset();
        InputFeedback.clear();
        TeamSignalClient.reset(); ControlStatusOverlay.reset(); EnemyHealthBars.resetConnection(); DeathRecapStore.clear();
        com.myriad.client.firstperson.dagger.NightDaggerView.reset();
        com.myriad.client.firstperson.dagger.ShadowDaggerView.reset();
        com.myriad.client.firstperson.blade.ThunderBladeView.reset();
        com.myriad.client.firstperson.ranged.KehengView.reset();
        com.myriad.client.firstperson.ranged.KehengHeldView.reset();
        com.myriad.client.firstperson.ranged.YikeWeaponView.reset();
        com.myriad.client.firstperson.ranged.LuoxiaBowView.reset();
        com.myriad.client.firstperson.heavy.FlameDaoView.reset();
        com.myriad.client.firstperson.blade.ShuoView.reset();
        com.myriad.client.firstperson.QianyaView.reset();
        com.myriad.client.firstperson.dagger.OperaView.reset();
        com.myriad.client.firstperson.hand.HerbStaffView.reset();
        com.myriad.client.firstperson.hand.FrostStaffView.reset();
        com.myriad.client.firstperson.hand.SpiritBellView.reset();
        SkillChargeClient.reset();
        com.myriad.client.state.SulanClientState.reset();
        com.myriad.client.render.HeroGarbMotion.reset();
        ZhoutianChannelView.start(0);
        HanzeFrostView.start(0);
        com.myriad.client.particle.AbilityMeshParticle.reset();
        data = null;
        snapshotLevel = null;
        snapshotPlayer = null;
        pickState = null;
        CombatStatsPanel.reset();
        MatchResultsStore.clear();
        FogOfWarClient.reset();
        com.myriad.client.input.MeleeAssistInput.reset();
        DashController.start(0, 0, 0, 0);
        RespawnSpectatorView.reset();
        KillAnnouncementOverlay.clear();
        magicBulletCooldown = 0;
    }

    public static void updatePickState(com.myriad.network.NetworkSetup.PickStatePayload payload) {
        pickState = payload;
    }

    public static com.myriad.network.NetworkSetup.PickStatePayload pickState() {
        return pickState;
    }

    /** 是否处于开局选人阶段（选人界面需保持打开） */
    public static boolean pickActive() {
        return pickState != null && pickState.state() == 0;
    }

    public static PlayerDataPayload get() {
        var panel = RespawnSpectatorView.panel();
        return panel == null ? data : panel.hud();
    }

    /** Reject snapshots held across dimension changes, respawns or a stalled update stream. */
    public static PlayerDataPayload currentPlayerSnapshot(Minecraft mc) {
        PlayerDataPayload snapshot = appearanceSnapshot(mc);
        if (snapshot == null) return null;
        int age = mc.player.tickCount - buffSnapshotTick;
        return age >= 0 && age <= 12 ? snapshot : null;
    }

    /** Cosmetic identity survives heartbeat jitter. Never authorize gameplay from this view. */
    public static PlayerDataPayload appearanceSnapshot(Minecraft mc) {
        PlayerDataPayload snapshot = data;
        if (snapshot == null || mc.level == null || mc.player == null || mc.player != snapshotPlayer
                || mc.level != snapshotLevel || mc.player.getId() != snapshot.ownerEntityId()
                || !mc.level.dimension().identifier().equals(snapshot.dimension())) {
            return null;
        }
        return snapshot;
    }

    public static boolean canFight() {
        PlayerDataPayload snapshot = currentPlayerSnapshot(Minecraft.getInstance());
        return snapshot != null && snapshot.modEnabled() && snapshot.combatActive()
                && (!DuelClient.active() || DuelClient.phase("FIGHT") && !DuelClient.view().spectating());
    }

    public static boolean inGame() {
        return data != null && Minecraft.getInstance().player != null;
    }

    /** True only when the local player is actively owned by Myriad in the current world/session. */
    public static boolean isParticipantActive() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.player != null && mc.level != null && modEnabled();
    }

    public static String factionName() {
        if (data == null) {
            return "-";
        }
        return switch (data.factionId()) {
            case 1 -> net.minecraft.network.chat.Component.translatable(
                    "faction.myriad.guardian").getString();
            case 2 -> net.minecraft.network.chat.Component.translatable(
                    "faction.myriad.destruction").getString();
            default -> "-";
        };
    }

    public static Faction faction() {
        if (data == null) {
            return null;
        }
        return switch (data.factionId()) {
            case 1 -> Faction.GUARDIAN;
            case 2 -> Faction.DESTRUCTION;
            default -> null;
        };
    }

    public static GameManager.Phase phase() {
        if (data == null) {
            return GameManager.Phase.WAITING;
        }
        return switch (data.phaseId()) {
            case 1 -> GameManager.Phase.PLAYING;
            case 2 -> GameManager.Phase.ENDED;
            default -> GameManager.Phase.WAITING;
        };
    }

    /** 角色 id（未选择为空串） */
    public static String characterId() {
        var data = get();
        return data == null || data.characterId() == null ? "" : data.characterId();
    }

    /** 技能槽位剩余冷却（刻），0 表示就绪 */
    public static int cooldownTicks(int slot) {
        var data = get();
        if (data == null) {
            return 0;
        }
        int snapshot = switch (slot) {
            case 0 -> data.cdQ();
            case 1 -> data.cdW();
            case 2 -> data.cdE();
            case 3 -> data.cdR();
            default -> data.cdF();
        };
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        int elapsed = p == null || DuelClient.paused() ? 0 : Math.max(0, p.tickCount - RespawnSpectatorView.snapshotTick(skillCdSnapshotTick));
        return Math.max(0, snapshot - elapsed);
    }

    /** 训练模式（无限法力/金币/无冷却） */
    public static boolean isTraining() {
        var data = get();
        return data != null && data.training();
    }

    public static boolean noCooldown() {
        var data = get();
        return data != null && data.noCooldown();
    }

    public static boolean noGoldCost() {
        return data != null && data.noGoldCost();
    }

    public static boolean noMana() {
        var data = get();
        return data != null && data.noMana();
    }

    /** 技能附加效果剩余时长（技能 id -> 剩余刻），本地按流逝 tick 递减，显示连续变化 */
    public static java.util.Map<String, Integer> buffs() {
        var data = get();
        if (data == null) {
            return java.util.Map.of();
        }
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        int elapsed = p == null || DuelClient.paused() ? 0 : p.tickCount - RespawnSpectatorView.snapshotTick(buffSnapshotTick);
        java.util.Map<String, Integer> result = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, Integer> e : data.buffs().entrySet()) {
            // 多充能同步计数只供技能栏使用，不属于右上角的持续 Buff。
            if (e.getKey().startsWith("skill_charge_")
                    || e.getKey().equals(com.myriad.game.lobby.RecallSystem.DURATION_KEY)) {
                continue;
            }

            int remain = e.getValue() - elapsed;
            if (remain > 0) {
                result.put(e.getKey(), remain);
            }
        }
        return result;
    }

    /** 单个持续状态的逐 tick 剩余时间；同步计数器请使用 {@link #syncedCounter(String)}。 */
    public static int buffTicks(String key) {
        var data = get();
        if (data == null || key.startsWith("skill_charge_")) return 0;
        int ticks = data.buffs().getOrDefault(key, 0);
        if (key.equals("g1_root")) {
            for (var entry : data.buffs().entrySet()) {
                if (entry.getKey().startsWith("g1_root/")) ticks = Math.max(ticks, entry.getValue());
            }
        }
        return syncedRemainingTicks(ticks);
    }

    public static int syncedRemainingTicks(int ticks) {
        LocalPlayer player = Minecraft.getInstance().player;
        int elapsed = player == null || DuelClient.paused() ? 0 : Math.max(0, player.tickCount - RespawnSpectatorView.snapshotTick(buffSnapshotTick));
        return Math.max(0, ticks - elapsed);
    }

    /** 不随客户端时间递减的同步计数器，例如技能充能层数。 */
    public static int syncedCounter(String key) {
        var data = get();
        return data == null ? 0 : data.buffs().getOrDefault(key, 0);
    }

    /** 各角色是否已被其他玩家选择（职业选择界面展示） */
    public static java.util.Map<String, Boolean> takenCharacters() {
        return data == null ? java.util.Map.of() : data.taken();
    }

    /** 是否正在汲取灵源 */
    public static boolean isChanneling() {
        var data = get();
        return data != null && data.channeling();
    }

    /** 汲取进度（刻数） */
    public static int channelTicks() {
        var data = get();
        return data == null ? 0 : data.channelTicks();
    }

    /** 模组总开关（/myriad mod off 关闭；新连接未同步时默认关闭） */
    public static boolean modEnabled() {
        return data != null && data.modEnabled();
    }

    /** 对局剩余刻数（-1 = 无对局） */
    public static int remainTicks() {
        return data == null ? -1 : data.remainTicks();
    }

    /** 服务端属性快照值（descriptionId -> 值；未同步返回 NaN 表示用本地读） */
    public static double attrValue(String descriptionId) {
        var data = get();
        if (data == null) {
            return Double.NaN;
        }
        Double v = data.attrs().get(descriptionId);
        return v == null ? Double.NaN : v;
    }

    /** 墨尘布阵阶段类型（0=无，1=墨灵护阵，2=传送阵；预览圆跟随准星，左键确认/右键取消） */
    public static int placementType() {
        var data = get();
        return data == null ? 0 : data.placementType();
    }

    /** 普攻剩余冷却（刻）。服务端仅在开始冷却时同步一次，客户端每 tick 自行递减显示。 */
    public static int basicAttackCooldownNow() {
        var data = get();
        if (data == null) {
            return 0;
        }
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        if (DuelClient.paused()) return data.basicAttackCooldown();
        if(RespawnSpectatorView.panel()==null&&p!=null&&modEnabled()&&com.myriad.combat.VanillaMeleeAttack.usesVanilla(
                com.myriad.character.CharacterType.byId(data.characterId())))
            return Math.max(0,(int)Math.ceil((1-p.getAttackStrengthScale(0))*p.getCurrentItemAttackStrengthDelay()));
        int elapsed = p == null ? 0 : Math.max(0, p.tickCount - RespawnSpectatorView.snapshotTick(basicAttackSnapshotTick));
        return Math.max(0, data.basicAttackCooldown() - elapsed);
    }

    public static void startMagicBulletCooldown(int cooldown, int total) {
        magicBulletCooldown = Math.max(0, cooldown);
        magicBulletCooldownMax = Math.max(1, total);
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        magicBulletSnapshotTick = p == null ? 0 : p.tickCount;
    }

    public static int magicBulletCooldownNow() {
        net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
        int elapsed = p == null ? 0 : Math.max(0, p.tickCount - magicBulletSnapshotTick);
        return Math.max(0, magicBulletCooldown - elapsed);
    }

    public static int magicBulletCooldownMax() { return magicBulletCooldownMax; }
}
