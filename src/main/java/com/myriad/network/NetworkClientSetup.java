package com.myriad.network;

import com.myriad.game.duel.DuelView;
import com.myriad.client.render.SkyBattleView;
import com.myriad.network.payload.RealmFramePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import com.myriad.client.render.AiHeroSkins;
import com.myriad.network.payload.HeroSkinPayload;
import com.myriad.network.payload.DuelActionPayload;
import com.myriad.network.payload.DuelReportPayload;
import com.myriad.network.payload.AbilityMotionPayload;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.ControlStatusPayload;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.network.payload.HealthPreviewPayload;
import com.myriad.network.payload.HitBloodPayload;
import com.myriad.network.payload.FlameSkillViewPayload;
import com.myriad.network.payload.KillAnnouncementPayload;
import com.myriad.network.payload.LeapStepPayload;
import com.myriad.network.payload.TwinInputPayload;
import com.myriad.network.payload.TwinPosePayload;
import com.myriad.network.payload.TwinViewPayload;
import com.myriad.network.payload.QinuoInputPayload;
import com.myriad.network.payload.QinuoViewPayload;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.MatchTabPayload;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.network.payload.NightWindupPayload;
import com.myriad.network.payload.RewardFloatPayload;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.network.payload.SkillChargePayload;
import com.myriad.network.payload.SpectatorTargetPayload;
import com.myriad.network.payload.ShadowClonesPayload;
import com.myriad.network.payload.SulanEyesPayload;
import com.myriad.network.payload.TeamSignalsPayload;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.payload.TowerAlertPayload;
import com.myriad.network.payload.TowerLockPayload;
import com.myriad.network.payload.SupplyUsePayload;
import com.myriad.network.payload.TrainingCastPayload;
import com.myriad.network.payload.TutorialPromptPayload;
import com.myriad.network.payload.HitFeedbackPayload;
import com.myriad.network.payload.UiFeedbackPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.YikeStatePayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import com.myriad.Myriad;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.NetworkSetup.*;

/** Client receivers are kept separate so common registration is safe on a dedicated server. */
@Environment(EnvType.CLIENT)
final class NetworkClientSetup {
    private static final Set<ClientConfigurationPacketListenerImpl> MATCHED = ConcurrentHashMap.newKeySet();

    private NetworkClientSetup() {}

    static void register() {
        com.myriad.client.state.MatchResultsStore.register();
        ClientPlayNetworking.registerGlobalReceiver(DuelView.TYPE, (view, context) ->
                com.myriad.client.duel.DuelClient.accept(view));
        ClientPlayNetworking.registerGlobalReceiver(DuelReportPayload.TYPE, (payload, context) ->
                com.myriad.client.duel.DuelResults.receive(payload.report()));
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.network.payload.MatchScenePayload.TYPE,
                (payload, context) -> com.myriad.client.state.MatchScene.receive(payload));
        ClientConfigurationNetworking.registerGlobalReceiver(NetworkProtocol.VersionPayload.TYPE, (payload, context) -> {
            if (payload.version() != NetworkProtocol.VERSION) {
                context.responseSender().disconnect(NetworkProtocol.mismatch());
                return;
            }
            MATCHED.add(context.packetListener());
            context.responseSender().sendPacket(new NetworkProtocol.VersionPayload(NetworkProtocol.VERSION));
        });
        ClientConfigurationConnectionEvents.COMPLETE.register((listener, client) -> {
            // Ordinary servers never advertise our protocol. An advertised protocol still requires a matching challenge.
            if (!MATCHED.remove(listener) && ClientConfigurationNetworking.canSend(NetworkProtocol.VersionPayload.TYPE))
                ClientConfigurationNetworking.getSender().disconnect(NetworkProtocol.mismatch());
        });
        ClientConfigurationConnectionEvents.DISCONNECT.register((listener, client) -> MATCHED.remove(listener));

        ClientPlayNetworking.registerGlobalReceiver(HeroSkinPayload.TYPE, (packet, context) -> AiHeroSkins.receive(packet));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(AiHeroSkins::sync);
        ClientPlayNetworking.registerGlobalReceiver(WeaponPosePayload.TYPE,
                (p,ctx) -> com.myriad.client.firstperson.WeaponBodyPose.receive(p));
        ClientPlayNetworking.registerGlobalReceiver(YikeStatePayload.TYPE,
                (payload,context)->com.myriad.client.state.YikeClientState.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(SulanEyesPayload.TYPE,
                (payload, context) -> {
                    var level = net.minecraft.client.Minecraft.getInstance().level;
                    com.myriad.client.state.SulanClientState.receive(payload,
                            level == null ? 0L : level.getGameTime());
                });
        ClientPlayNetworking.registerGlobalReceiver(ShadowClonesPayload.TYPE,
                (payload, context) -> {
                    var level = net.minecraft.client.Minecraft.getInstance().level;
                    com.myriad.client.state.ShadowClonesClientState.receive(payload,
                            level == null ? 0L : level.getGameTime());
                });
        ClientPlayNetworking.registerGlobalReceiver(TwinPosePayload.TYPE,
                (payload,ctx)->com.myriad.client.state.TwinClient.costume(payload));
        ClientPlayNetworking.registerGlobalReceiver(TwinViewPayload.TYPE,
                (payload,ctx)->com.myriad.client.state.TwinClient.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(QinuoViewPayload.TYPE,
                (payload,ctx) -> com.myriad.client.state.QinuoClient.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(LuoxiaBowPosePayload.TYPE,
                (payload,context) -> com.myriad.client.state.LuoxiaPoseClient.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShuoViewPayload.TYPE,
                (payload,context)->com.myriad.client.firstperson.blade.ShuoView.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(FlameSkillViewPayload.TYPE,
                (payload,context)->com.myriad.client.firstperson.heavy.FlameDaoView.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(ThunderSkillViewPayload.TYPE,
                (payload,context)->com.myriad.client.firstperson.blade.ThunderBladeView.receiveSkillCue(payload));
        ClientPlayNetworking.registerGlobalReceiver(NightWindupPayload.TYPE,
                (payload, context) -> com.myriad.client.NightWindupSound.receive(payload));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    AiHeroSkins.reset();
                    com.myriad.client.NightWindupSound.reset();
                    com.myriad.client.state.SulanClientState.reset();
                    com.myriad.client.state.ShadowClonesClientState.reset();
                });
        ClientPlayNetworking.registerGlobalReceiver(NightSkillViewPayload.TYPE,
                (payload,context)->com.myriad.client.firstperson.dagger.ShadowDaggerView.receiveSkillCue(payload));
        ClientPlayNetworking.registerGlobalReceiver(SkillChargePayload.TYPE,
                (payload, context) -> com.myriad.client.state.SkillChargeClient.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(SpectatorTargetPayload.TYPE,
                (payload, context) -> {
                    com.myriad.client.RespawnSpectatorView.update(payload);
                    com.myriad.client.state.DeathRecapStore.spectating(payload.active());
                });
        ClientPlayNetworking.registerGlobalReceiver(KillAnnouncementPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.KillAnnouncementOverlay.show(payload));
        ClientPlayNetworking.registerGlobalReceiver(MatchTabPayload.TYPE,
                (payload, context) -> {
            com.myriad.client.overlay.MatchTabOverlay.update(payload);
        });
        ClientPlayNetworking.registerGlobalReceiver(TeamStatusPayload.TYPE,
                (payload, context) -> com.myriad.client.hud.TeamHudOverlay.update(payload));
        ClientPlayNetworking.registerGlobalReceiver(HitBloodPayload.TYPE,
                (payload, context) -> com.myriad.client.particle.HitBloodEffect.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(TeamSignalsPayload.TYPE,
                (payload, context) -> com.myriad.client.TeamSignalClient.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(DeathRecapPayload.TYPE,
                (payload, context) -> com.myriad.client.state.DeathRecapStore.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(ControlStatusPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.ControlStatusOverlay.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(HealthPreviewPayload.TYPE, (payload, context) ->
                net.minecraft.client.Minecraft.getInstance().setScreenAndShow(new com.myriad.client.render.HealthPreviewScreen()));
        ClientPlayNetworking.registerGlobalReceiver(EnemyHealthPayload.TYPE,
                (payload, context) -> com.myriad.client.render.EnemyHealthBars.update(payload));
        ClientPlayNetworking.registerGlobalReceiver(RewardFloatPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.RewardFloater.add(payload));
        ClientPlayNetworking.registerGlobalReceiver(TowerLockPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.ControlStatusOverlay.towerLock(payload));
        ClientPlayNetworking.registerGlobalReceiver(TowerAlertPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.TowerAlertOverlay.show(
                payload.laneId(), payload.tier()));
        ClientPlayNetworking.registerGlobalReceiver(PlayerDataPayload.TYPE,
                (payload, context) -> {
            ClientDataHolder.update(payload);
            Myriad.LOGGER.debug("[sync] client received: lv={} char={} faction={} phase={}",
                    payload.level(), payload.characterId(), payload.factionId(), payload.phaseId());
        });
        ClientPlayNetworking.registerGlobalReceiver(VeinStatusPayload.TYPE,
                (payload, context) -> com.myriad.client.hud.HudOverlay.setVeinStatus(payload));
        ClientPlayNetworking.registerGlobalReceiver(FogVisibilityPayload.TYPE,
                (payload, context) -> com.myriad.client.render.FogOfWarClient.update(payload));
        ClientPlayNetworking.registerGlobalReceiver(DamageFloatPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.DamageFloater.add(
                payload.dmgType(), payload.amount(), payload.crit(),
                payload.x(), payload.y(), payload.z()));
        ClientPlayNetworking.registerGlobalReceiver(HurtFeedbackPayload.TYPE,
                (payload, context) -> com.myriad.client.hud.HudOverlay.showHurtFeedback(payload));
        ClientPlayNetworking.registerGlobalReceiver(TargetHealthPayload.TYPE,
                (payload, context) -> com.myriad.client.hud.HudOverlay.setTarget(
                payload.entityId(), payload.physicalDefense(), payload.magicDefense()));
        ClientPlayNetworking.registerGlobalReceiver(JiarenHpPayload.TYPE,
                (payload, context) -> com.myriad.client.hud.HudOverlay.setJiarenHp(
                payload.entityId(), payload.hp(), payload.maxHp()));
        ClientPlayNetworking.registerGlobalReceiver(MatchStartedPayload.TYPE,
                (payload, context) -> {
            com.myriad.client.overlay.KillAnnouncementOverlay.begin(payload);
            if (payload.resume()) return;
            com.myriad.client.overlay.CombatStatsPanel.reset();
            com.myriad.client.state.MatchResultsStore.clear();
            com.myriad.client.state.DeathRecapStore.clear();
            com.myriad.client.RespawnSpectatorView.reset();
            com.myriad.client.MatchBgm.onMatchStarted();
        });
        ClientPlayNetworking.registerGlobalReceiver(CombatTelemetryPayload.TYPE,
                (payload, context) -> {
                    if(payload.kind()!=com.myriad.combat.CombatTelemetry.HEAL)com.myriad.client.gui.choice.HubOrder.hit();
                    com.myriad.client.overlay.CombatStatsPanel.record(payload.kind(),payload.amount(),payload.source());
                });
        ClientPlayNetworking.registerGlobalReceiver(MatchResultsPayload.TYPE,
                (payload, context) -> {
                    com.myriad.client.overlay.KillAnnouncementOverlay.clear();
                    com.myriad.client.state.MatchResultsStore.receive(payload);
                });
        ClientPlayNetworking.registerGlobalReceiver(OpenPickScreenPayload.TYPE,
                (payload, context) -> {
            if (net.minecraft.client.Minecraft.getInstance().player != null) {
                net.minecraft.client.Minecraft.getInstance().setScreenAndShow(
                        new com.myriad.client.gui.lobby.PickScreen());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(DummyReply.TYPE, (payload, context) -> {
            if (payload.edit()) {
                if (context.client().gui.screen() instanceof com.myriad.client.gui.JiarenSettingsScreen screen)
                    screen.reply(payload.request(), payload.ok());
            } else com.myriad.client.gui.lobby.TrainingConsole.reply(payload.request(), payload.count());
        });
        ClientPlayNetworking.registerGlobalReceiver(OpenJiarenSettingsPayload.TYPE,
                (payload, context) -> net.minecraft.client.Minecraft.getInstance().setScreenAndShow(
                new com.myriad.client.gui.JiarenSettingsScreen(payload.entityId(),
                        payload.physicalDefense(), payload.magicDefense())));
        ClientPlayNetworking.registerGlobalReceiver(PickStatePayload.TYPE,
                (payload, context) -> {
            ClientDataHolder.updatePickState(payload);
            Myriad.LOGGER.info("[pick-state] recv st={} myF={} cur={} curF={} dl={} cd={} taken={}",
                    payload.state(), payload.myFaction(), payload.currentName(),
                    payload.currentFaction(), payload.deadlineTick(),
                    payload.countdownTick(), payload.taken().keySet());
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (payload.state() == 1 && mc.gui.screen() instanceof com.myriad.client.gui.lobby.PickScreen) {
                mc.setScreenAndShow(null);
            }
            if (payload.state() == 0 && mc.player != null && mc.gui.screen() == null) {
                mc.setScreenAndShow(new com.myriad.client.gui.lobby.PickScreen());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(HealFloatPayload.TYPE,
                (payload, context) -> com.myriad.client.overlay.HealFloater.add(payload.amount()));
        ClientPlayNetworking.registerGlobalReceiver(DashPayload.TYPE,
                (payload, context) -> com.myriad.client.input.DashController.start(
                payload.dirX(), payload.dirY(), payload.dirZ(), payload.ticks()));
        ClientPlayNetworking.registerGlobalReceiver(AbilityVfxPayload.TYPE,
                (payload, context) -> {
            if (com.myriad.client.firstperson.QianyaView.receive(payload)) return;
            if (payload.kind() == com.myriad.character.ability.AbilityVfxGeometry.CANCEL && payload.angle() == 0)
                com.myriad.client.state.SulanClientState.clearOwner(payload.owner());
            com.myriad.client.firstperson.heavy.FlameDaoView.receive(payload);
            if (!com.myriad.character.skills.fenjue.FurnaceFeedback.contact(payload))
                com.myriad.client.particle.AbilityMeshParticle.receive(payload);
        });
        ClientPlayNetworking.registerGlobalReceiver(LeapStepPayload.TYPE,
                (payload, context) -> com.myriad.client.input.LeapMotionClient.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(AbilityMotionPayload.TYPE,
                (payload, context) -> com.myriad.client.input.DashController.startBounded(payload));
        ClientPlayNetworking.registerGlobalReceiver(ParabolicMotionPayload.TYPE,
                (payload, context) -> com.myriad.client.input.DashController.startParabola(
                payload.deltaX(), payload.deltaY(), payload.deltaZ(), payload.arcHeight(), payload.ticks()));
        ClientPlayNetworking.registerGlobalReceiver(StarPullMotionPayload.TYPE,
                (payload, context) -> com.myriad.client.input.StarPullController.start(
                payload.centerX(), payload.centerZ(), payload.strength(),
                payload.velocityBlend(), payload.ticks()));
        ClientPlayNetworking.registerGlobalReceiver(MagicBulletCooldownPayload.TYPE,
                (payload, context) -> com.myriad.client.ClientDataHolder.startMagicBulletCooldown(
                payload.cooldownTicks(), payload.totalTicks()));
        ClientPlayNetworking.registerGlobalReceiver(ZhouTianChannelPayload.TYPE,
                (payload, context) -> com.myriad.client.state.ZhoutianChannelView.start(
                payload.durationTicks()));
        ClientPlayNetworking.registerGlobalReceiver(FrostViewPayload.TYPE,
                (payload, context) -> com.myriad.client.state.HanzeFrostView.start(
                payload.durationTicks()));
        ClientPlayNetworking.registerGlobalReceiver(ProgressAction.Receipt.TYPE, (receipt, context) -> {
            var gate = com.myriad.client.gui.choice.FirstGroupScreen.progressGate();
            if (!gate.receive(receipt.sequence())) return;
            com.myriad.client.gui.choice.FirstGroupScreen.onReceipt(receipt.applied());
            com.myriad.client.gui.choice.HubOrder.receipt(receipt.sequence(),receipt.applied());
            if (receipt.applied()) com.myriad.client.UiFeedback.receive(1);
        });
        ClientPlayNetworking.registerGlobalReceiver(HitFeedbackPayload.TYPE,
                (payload, context) -> {
                    com.myriad.client.HitFeedback.receive(payload);
                    com.myriad.client.firstperson.blade.WarBladeView.onHitFeedback(payload);
                });
        ClientPlayNetworking.registerGlobalReceiver(UiFeedbackPayload.TYPE,
                (payload, context) -> com.myriad.client.UiFeedback.receive(payload.kind()));
        ClientPlayNetworking.registerGlobalReceiver(SupplyUsePayload.TYPE,
                (payload, context) -> com.myriad.client.firstperson.hand.SupplyHandView.onUse(payload));
        ClientPlayNetworking.registerGlobalReceiver(TeamListPayload.TYPE,
                (payload, context) -> com.myriad.client.gui.lobby.TeamManageScreen.receiveTeamList(payload.teams(), payload.arenaId(), payload.duelAvailable()));
        ClientPlayNetworking.registerGlobalReceiver(GameSettingsPayload.TYPE,
                (payload, context) -> com.myriad.client.gui.SettingsScreen.receiveSettings(payload.settings()));
        ClientPlayNetworking.registerGlobalReceiver(MapFacilitySnapshotPayload.TYPE,
                (payload, context) -> com.myriad.client.gui.lobby.MapFacilityEditorScreen.receive(
                payload.entries()));
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.network.payload.CloudforgePayload.TYPE,
                (payload, context) -> com.myriad.client.render.CloudforgeOverlay.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(RealmFramePayload.TYPE,
                (payload, context) -> SkyBattleView.receive(payload));
        ClientPlayConnectionEvents.JOIN.register((listener,sender,client) -> SkyBattleView.disconnect());
        ClientPlayConnectionEvents.DISCONNECT.register((listener,client) -> SkyBattleView.disconnect());
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.network.payload.MapIntelPayload.TYPE,
                (payload, context) -> com.myriad.client.state.MinimapClientState.receive(payload));
        ClientPlayNetworking.registerGlobalReceiver(MinimapSnapshotPayload.TYPE,
                (payload, context) -> com.myriad.client.state.MinimapClientState.update(payload));
        ClientPlayNetworking.registerGlobalReceiver(MinimapBackdropPayload.TYPE,
                (payload, context) -> com.myriad.client.state.MinimapClientState.updateBackdrop(payload.texture()));
        ClientPlayNetworking.registerGlobalReceiver(TrainingCastPayload.TYPE,
                (payload, context) -> com.myriad.client.input.SkillKeyGuide.confirm(context.client(), payload.skillId()));
        ClientPlayNetworking.registerGlobalReceiver(TutorialPromptPayload.TYPE,
                (payload, context) -> com.myriad.client.TutorialClient.receive(payload));
    }
}
