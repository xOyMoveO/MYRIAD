package com.myriad;

import com.myriad.character.skills.xuanchen.ChuanSongZhenSkill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.LobbyVisuals;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.TeamSignalClient;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.blade.LingyuanHandView;
import com.myriad.client.firstperson.blade.ShuoView;
import com.myriad.client.firstperson.dagger.CenduSpearView;
import com.myriad.client.firstperson.dagger.NightDaggerView;
import com.myriad.client.firstperson.hand.InkFlagView;
import com.myriad.client.firstperson.hand.StaffHandView;
import com.myriad.client.firstperson.hand.WarSpiritHandView;
import com.myriad.client.firstperson.hand.WindBladeView;
import com.myriad.client.firstperson.heavy.FlameDaoView;
import com.myriad.client.firstperson.heavy.RivetWeaponView;
import com.myriad.client.firstperson.ranged.KehengView;
import com.myriad.client.firstperson.ranged.LuoxiaBowView;
import com.myriad.client.firstperson.ranged.ThunderSwordView;
import com.myriad.client.firstperson.ranged.YikeWeaponView;
import com.myriad.client.gui.HudEditorScreen;
import com.myriad.client.gui.SettingsScreen;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.lobby.TeamSignalWheel;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.input.BasicAttackReadiness;
import com.myriad.client.input.CrescentInput;
import com.myriad.client.input.DashController;
import com.myriad.client.input.DeferredScreenRequest;
import com.myriad.client.input.InputFeedback;
import com.myriad.client.input.LuoxiaInput;
import com.myriad.client.input.MeleeAssistInput;
import com.myriad.client.input.MeleeAttackBuffer;
import com.myriad.client.input.StarPullController;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.overlay.LowHealthVignette;
import com.myriad.client.particle.AbilityMeshParticle;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.platform.KeyInput;
import com.myriad.client.platform.MouseInput;
import com.myriad.client.render.CherryRiftMonsterRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.render.MinionRenderer;
import com.myriad.client.render.SiegeMinionRenderer;
import com.myriad.client.render.TowerRangeRings;
import com.myriad.client.state.DeathRecapStore;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.client.state.YikeClientState;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.CycleSpectatorPayload;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.registry.ModEntities;
import com.myriad.registry.ModItems;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import com.myriad.client.platform.AttackInput;
import com.myriad.network.Packets;

import com.myriad.character.CharacterType;
import com.myriad.client.hud.HudOverlay;
import com.myriad.client.hud.CombatHudState;
import com.myriad.client.particle.SulanBladeArcParticle;
import com.myriad.client.particle.SpiritMoteParticle;
import com.myriad.client.particle.RainbowMoteParticle;
import com.myriad.client.particle.Wind1Particle;
import com.myriad.client.particle.BloodDropParticle;
import com.myriad.client.particle.BloodMistParticle;
import com.myriad.network.NetworkSetup;
import com.myriad.registry.ModParticles;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class MyriadClient implements net.fabricmc.api.ClientModInitializer {
    private static final com.myriad.client.input.DeferredScreenRequest SCREEN_REQUEST=new com.myriad.client.input.DeferredScreenRequest();
    /** 仙凡劫专属按键分类（设置-按键控制中独立一栏） */
    public static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category
            .register(Identifier.fromNamespaceAndPath(Myriad.MODID, "keys"));

    public static final KeyMapping KEY_TACTICAL_MAP =
            new KeyMapping("key.myriad.tactical_map", InputConstants.KEY_M, KEY_CATEGORY);
    public static final KeyMapping KEY_SIGNAL = new KeyMapping("key.myriad.team_signal",
            InputConstants.Type.MOUSE, InputConstants.MOUSE_BUTTON_MIDDLE, KEY_CATEGORY);
    public static final KeyMapping KEY_DEATH_RECAP =
            new KeyMapping("key.myriad.death_recap", InputConstants.KEY_J, KEY_CATEGORY);

    public static final KeyMapping KEY_BATTLEFIELD = new KeyMapping("key.myriad.battlefield", InputConstants.KEY_K, KEY_CATEGORY);
    public static final KeyMapping KEY_INSPECT = new KeyMapping("key.myriad.inspect", InputConstants.KEY_V, KEY_CATEGORY);
    public static final KeyMapping KEY_SKILL_Q =
            new KeyMapping("key.myriad.skill_q", InputConstants.UNKNOWN.getValue(), KEY_CATEGORY);
    public static final KeyMapping KEY_SKILL_W =
            new KeyMapping("key.myriad.skill_w", InputConstants.UNKNOWN.getValue(), KEY_CATEGORY);
    public static final KeyMapping KEY_SKILL_E =
            new KeyMapping("key.myriad.skill_e", InputConstants.UNKNOWN.getValue(), KEY_CATEGORY);
    public static final KeyMapping KEY_SKILL_R =
            new KeyMapping("key.myriad.skill_r", InputConstants.UNKNOWN.getValue(), KEY_CATEGORY);
    public static final KeyMapping KEY_SKILL_F =
            new KeyMapping("key.myriad.skill_f", InputConstants.UNKNOWN.getValue(), KEY_CATEGORY);
    /** 个人信息界面 */
    public static final KeyMapping KEY_PRACTICE=new KeyMapping("key.myriad.practice", InputConstants.UNKNOWN.getValue(), KEY_CATEGORY);
    public static final KeyMapping KEY_AI_JOIN = new KeyMapping("key.myriad.ai_join", InputConstants.KEY_Y, KEY_CATEGORY);
    public static final KeyMapping KEY_AI_DETAIL = new KeyMapping("key.myriad.ai_detail", InputConstants.KEY_U, KEY_CATEGORY);
    public static final KeyMapping KEY_AI_IGNORE = new KeyMapping("key.myriad.ai_ignore", InputConstants.KEY_I, KEY_CATEGORY);
    public static final KeyMapping KEY_AI_FOCUS = new KeyMapping("key.myriad.ai_focus", InputConstants.KEY_N, KEY_CATEGORY);
    public static final KeyMapping KEY_LOBBY =
            new KeyMapping("key.myriad.lobby", InputConstants.KEY_H, KEY_CATEGORY);
    public static final KeyMapping KEY_INFO =
            new KeyMapping("key.myriad.info", InputConstants.KEY_C, KEY_CATEGORY);
    public static final KeyMapping KEY_RECALL =
            new KeyMapping("key.myriad.recall", InputConstants.KEY_B, KEY_CATEGORY);
    /** 装备商店界面 */
    public static final KeyMapping KEY_SHOP =
            new KeyMapping("key.myriad.shop", InputConstants.KEY_P, KEY_CATEGORY);
    /** 战术腰带三格独立快捷键（丹药 / 视野 / 陷阱） */
    public static final KeyMapping KEY_SUPPLY_POTION =
            new KeyMapping("key.myriad.supply_potion", InputConstants.KEY_Z, KEY_CATEGORY);
    public static final KeyMapping KEY_SUPPLY_VISION =
            new KeyMapping("key.myriad.supply_vision", InputConstants.KEY_X, KEY_CATEGORY);
    public static final KeyMapping KEY_SUPPLY_TRAP =
            new KeyMapping("key.myriad.supply_trap", InputConstants.KEY_G, KEY_CATEGORY);

    @Override
    public void onInitializeClient() {
        NetworkSetup.registerClient();
        com.myriad.client.LobbyClient.register();
        onRegisterGuiLayers();
        com.myriad.client.input.TacticalMapKeys.registerDefaults();
        com.myriad.client.render.MinimapOverlay.registerReloadListener();
        onRegisterKeyMappings();
        com.myriad.client.input.BattleControls.register();
        com.myriad.client.audio.InterfaceAudio.register();
        com.myriad.client.gui.astral.ScreenDecorations.register();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> com.myriad.client.gui.astral.ReturnTargets.remember(client));
        onRegisterParticleProviders();
        com.myriad.client.particle.AbilityMeshParticle.registerGroup();
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                com.myriad.registry.ModEntities.ACTOR.get(), com.myriad.client.render.OperaRenderer::new);
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                com.myriad.registry.ModEntities.BASE_CRYSTAL.get(), net.minecraft.client.renderer.entity.NoopRenderer::new);
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                com.myriad.registry.ModEntities.SIEGE_MINION.get(), com.myriad.client.render.SiegeMinionRenderer::new);
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                com.myriad.registry.ModEntities.LANE_MINION.get(), com.myriad.client.render.MinionRenderer::new);
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                com.myriad.registry.ModEntities.DEFENSE_TOWER.get(), net.minecraft.client.renderer.entity.NoopRenderer::new);
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                com.myriad.registry.ModEntities.CHERRY_RIFT_MONSTER.get(), com.myriad.client.render.CherryRiftMonsterRenderer::new);
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.ALLOW_GAME.register(
                com.myriad.client.input.InputFeedback::allowMessage);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK.register(
                com.myriad.client.input.MeleeAttackBuffer::validate);
        net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents.ALLOW_COMMAND.register(
                MyriadClient::allowCommand);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.render.TacticalPlacementPreview::collectSubmits);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.render.TacticalBrushRenderer::collectSubmits);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.render.CloudforgeOverlay::collect);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.render.SkyView::collect);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.duel.DuelStage::collectSubmits);
        com.myriad.game.lane.VisionSystem.bindClientFoliage(com.myriad.client.render.FogOfWarClient::foliage);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.render.ShadowCloneRenderer::collectSubmits);
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                com.myriad.client.render.SulanWorldPreview::collectSubmits);
        com.myriad.character.skills.jie.JieWallPhase.bindClient(
                p -> p == Minecraft.getInstance().player && com.myriad.client.state.JieHearing.active(),
                p -> p == Minecraft.getInstance().player && com.myriad.client.state.JieHearing.active()
                        && ClientDataHolder.buffTicks("jie_return") <= 0);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client->{
            com.myriad.client.state.MatchScene.tick(client);
            com.myriad.client.render.CloudforgeOverlay.tick(client);
            com.myriad.client.render.SkyBattleView.tickClient(client);
            com.myriad.client.gui.choice.HubBinding.tick(client);
            com.myriad.client.input.BattleControls.tick(client);
            com.myriad.client.render.TowerRangeRings.tick(client);
            com.myriad.client.render.CampMotes.tick(client);
            com.myriad.client.render.SulanWorldPreview.tick(client);
            com.myriad.client.render.HeroGarbMotion.tick(client);
            com.myriad.client.input.TacticalBeltInput.tick(client);
            com.myriad.client.gui.lobby.TacticalSupplyWheel.tick(client);
            com.myriad.client.gui.lobby.TeamSignalWheel.tick(client);
            com.myriad.client.input.TacticalMapInput.tick(client);
            com.myriad.client.audio.SignalAudio.tick(client);
            com.myriad.client.input.LuoxiaInput.tick(client);
            com.myriad.client.input.CrescentInput.tick(client);
            com.myriad.client.input.TideInput.tick(client);
            com.myriad.client.state.TwinClient.tick(client);
            com.myriad.client.state.QinuoClient.tick(client);
            com.myriad.client.input.RivetInput.tick(client);
            if (guHeld && !KEY_SKILL_W.isDown()) releaseGu();
            com.myriad.client.firstperson.heavy.RivetClientAudio.tick(client);
            com.myriad.client.firstperson.WeaponBodyPose.tick();
            com.myriad.client.firstperson.JieView.tick();
            com.myriad.client.firstperson.QianyaView.tick();
            com.myriad.client.firstperson.dagger.OperaView.tick();
            com.myriad.client.firstperson.hand.FrostStaffView.tick();
            com.myriad.client.firstperson.blade.JadeSwordView.tick();
            com.myriad.client.firstperson.dagger.ShadowDaggerView.tick();
            com.myriad.client.state.ShuoAmbience.tick(client);
            com.myriad.client.LobbyClient.tick(client);
            com.myriad.client.duel.DuelClient.tick(client);
            com.myriad.client.intro.TrialClient.tick(client);
            com.myriad.client.TutorialClient.tick(client);
            com.myriad.client.MatchBgm.tick(client);
            com.myriad.client.overlay.KillAnnouncementOverlay.tick(client);
            com.myriad.client.LobbyVisuals.tick(client);
            com.myriad.client.render.BuildingAnimations.tick(client);
            var screen=client.gui.screen();
            boolean chat=screen instanceof net.minecraft.client.gui.screens.ChatScreen;
            SCREEN_REQUEST.tick(client.player==null?null:client.getConnection(),client.level,chat,screen!=null&&!chat);
        });
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> {SCREEN_REQUEST.clear();com.myriad.client.LobbyClient.clear();com.myriad.client.duel.DuelClient.reset();com.myriad.client.TutorialClient.clear();com.myriad.client.LobbyVisuals.reset();com.myriad.client.render.BuildingAnimations.reset();com.myriad.client.render.SulanWorldPreview.reset();com.myriad.client.state.ShadowClonesClientState.reset();com.myriad.client.input.TacticalBeltInput.reset();com.myriad.client.gui.lobby.TeamSignalWheel.cancel();com.myriad.client.ClientDataHolder.resetConnection();com.myriad.client.state.TwinClient.reset();com.myriad.client.state.QinuoClient.reset();});
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {SCREEN_REQUEST.clear();com.myriad.client.LobbyClient.clear();com.myriad.client.duel.DuelClient.reset();com.myriad.client.TutorialClient.clear();com.myriad.client.LobbyVisuals.reset();com.myriad.client.render.BuildingAnimations.reset();com.myriad.client.render.SulanWorldPreview.reset();com.myriad.client.state.ShadowClonesClientState.reset();com.myriad.client.input.TacticalBeltInput.reset();com.myriad.client.gui.lobby.TeamSignalWheel.cancel();com.myriad.client.ClientDataHolder.resetConnection();com.myriad.client.state.TwinClient.reset();com.myriad.client.state.QinuoClient.reset();});
    }

    private static int lastHoldRangedTick = Integer.MIN_VALUE;

    /** Called at Minecraft.startAttack, including keyboard or mouse rebound attacks. */
    public static AttackInput attack(boolean allowMeleeAssist) {
        AttackInput event = new AttackInput();
        onInteractionKeyMapping(event, allowMeleeAssist, com.myriad.client.input.MeleeAttackBuffer.consumePress());
        Minecraft mc = Minecraft.getInstance();
        event.setMeleeAssist(allowMeleeAssist && !event.isCanceled()
                && com.myriad.client.input.MeleeAssistInput.shouldAssist(mc));
        if (event.isCanceled()) return event;
        // Resolve assists before treating a ray miss as air. No weapon or vanilla swing may start on air.
        if (!event.isMeleeAssist() && com.myriad.client.input.MeleeAssistInput.consumeCombatAirWhiff(mc)) {
            event.setSwingHand(false);
            event.setCanceled(true);
            return event;
        }
        predictAttack(event);
        if (event.isMeleeAssist()) com.myriad.client.input.MeleeAssistInput.send(mc.player, false);
        return event;
    }

    /** Allow holding attack/use in combat to seamlessly fire basic attacks on full recovery. */
    public static void tickHoldRangedAutoAttack(Minecraft mc) {
        var lp = mc.player;
        if (lp == null || mc.level == null || mc.gui.screen() != null
                || !com.myriad.client.ClientDataHolder.canFight()
                || com.myriad.client.RespawnSpectatorView.isActive()
                || com.myriad.client.ClientDataHolder.placementType() != 0
                || com.myriad.client.ClientDataHolder.isChanneling()
                || com.myriad.client.ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (lp.tickCount - lastHoldRangedTick < 2) return;
        String role = com.myriad.client.ClientDataHolder.characterId();
        if ("yike".equals(role) || "keheng".equals(role)) {
            if (mc.options.keyAttack.isDown() && com.myriad.client.input.BasicAttackReadiness.canAttack(lp)
                    && lp.getMainHandItem().is("keheng".equals(role) ? com.myriad.registry.ModItems.HENGKE.get() : com.myriad.registry.ModItems.HONG_LIE.get())) {
                lastHoldRangedTick = lp.tickCount;
                Packets.sendToServer(new NetworkSetup.BasicAttackPayload(-1));
            }
            return;
        }
        if (mc.options.keyUse.isDown()
                && ("xuanchen".equalsIgnoreCase(role) || "hanze".equalsIgnoreCase(role)
                        || "qingluo".equalsIgnoreCase(role) || "yunsheng".equalsIgnoreCase(role))
                && isInitialWeaponClient(lp.getMainHandItem())
                && com.myriad.client.ClientDataHolder.magicBulletCooldownNow() <= 0
                && !isMageRightClickInteractTarget(mc.hitResult)) {
            lastHoldRangedTick = lp.tickCount;
            com.myriad.client.firstperson.hand.InkFlagView.prepareBasic();
            Packets.sendToServer(new NetworkSetup.MagicBulletFirePayload());
        }
    }

    private static boolean isMageRightClickInteractTarget(net.minecraft.world.phys.HitResult hit) {
        if (hit instanceof net.minecraft.world.phys.EntityHitResult entityHit
                && entityHit.getEntity() instanceof net.minecraft.world.entity.npc.villager.Villager villager
                && villager.hasCustomName()) {
            String dummyName = villager.getName().getString();
            if (dummyName.equals(net.minecraft.network.chat.Component
                            .translatable("entity.myriad.jiaren").getString())
                    || dummyName.equals("友方灵偶")) {
                return true;
            }
        }
        return hit instanceof net.minecraft.world.phys.EntityHitResult entityHit
                && entityHit.getEntity() instanceof net.minecraft.world.entity.decoration.ArmorStand stand
                && stand.getTeam() != null
                && com.myriad.character.skills.xuanchen.ChuanSongZhenSkill.ARRAY_TEAM
                        .equals(stand.getTeam().getName());
    }

    /** The reservation was already validated and consumed after repicking the current crosshair. */
    public static void submitBufferedMelee(Minecraft mc) {
        var event = new AttackInput();
        event.setMeleeAssist(!(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult));
        predictAttack(event);
        com.myriad.client.input.MeleeAssistInput.send(mc.player, true);
    }

    private static void predictAttack(AttackInput event) {
        com.myriad.client.firstperson.dagger.ShadowDaggerView.onAttack(event);
        com.myriad.client.firstperson.dagger.NightDaggerView.onAttack(event);
        com.myriad.client.firstperson.blade.ThunderBladeView.onAttack(event);
        com.myriad.client.firstperson.ranged.ThunderSwordView.onAttack(event);
        com.myriad.client.firstperson.heavy.FlameDaoView.onAttack(event);
        com.myriad.client.firstperson.blade.WarBladeView.onAttack(event);
        com.myriad.client.firstperson.ranged.KehengView.onAttack(event);
        com.myriad.client.firstperson.blade.ShuoView.onAttack(event);
        com.myriad.client.firstperson.hand.WindBladeView.onAttack(event);
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !event.shouldSwingHand() || mc.player == null || mc.level == null
                || !mc.options.getCameraType().isFirstPerson() || mc.getCameraEntity() != mc.player
                || mc.player.getAttackStrengthScale(.5f) < 1 || !event.isMeleeAssist()
                && mc.hitResult != null && mc.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) return;
        com.myriad.client.firstperson.blade.JadeSwordView.attack(mc);
        com.myriad.client.firstperson.heavy.RivetWeaponView.attack(mc);
        com.myriad.client.firstperson.dagger.CenduSpearView.attack(mc);
    }

    /**
     * Preserve native attack input for exact melee selections and route dedicated ranged attacks.
     */
    private static void onInteractionKeyMapping(AttackInput event, boolean nativeReady, boolean physicalPress) {
        if (!com.myriad.client.ClientDataHolder.modEnabled()) return;
        if (!event.isAttack()) return;
        Minecraft mc = Minecraft.getInstance();
        if (com.myriad.client.RespawnSpectatorView.isActive()) {
            event.setSwingHand(false);
            event.setCanceled(true);
            return;
        }
        if (mc.player == null || mc.level == null || mc.gui.screen() != null
                || com.myriad.client.ClientDataHolder.characterId().isEmpty()) return;
        if(com.myriad.combat.VanillaMeleeAttack.usesVanilla(com.myriad.character.CharacterType.byId(
                com.myriad.client.ClientDataHolder.characterId()))){
            if(com.myriad.client.input.MeleeAttackBuffer.intercept(mc, nativeReady, physicalPress)){
                event.setSwingHand(false);event.setCanceled(true);
            }
            return;
        }

        if (com.myriad.client.state.TwinClient.press(5) || com.myriad.client.state.QinuoClient.press(5)) { event.setSwingHand(false); event.setCanceled(true); return; }
        if("luoxia".equals(com.myriad.client.ClientDataHolder.characterId())){
            event.setSwingHand(false);event.setCanceled(true);return;
        }
        if("keheng".equals(com.myriad.client.ClientDataHolder.characterId()) || "yike".equals(com.myriad.client.ClientDataHolder.characterId()) || "jie".equals(com.myriad.client.ClientDataHolder.characterId())){
            lastHoldRangedTick = mc.player.tickCount;
            Packets.sendToServer(new NetworkSetup.BasicAttackPayload(-1));
            event.setSwingHand(false);event.setCanceled(true);return;
        }
        AttackRay ray = findCurrentAttackTarget(mc);
        if (ray.target != null) {
            com.myriad.network.Packets.sendToServer(
                    new NetworkSetup.BasicAttackPayload(ray.target.getId()));
        }
        // 左键仅作为模组普攻媒介；无论命中或挥空都不进入原版攻击/挖掘链。
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    private static AttackRay findCurrentAttackTarget(Minecraft mc) {
        net.minecraft.client.player.LocalPlayer player = mc.player;
        double reach = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ENTITY_INTERACTION_RANGE);
        net.minecraft.world.phys.Vec3 start = player.getEyePosition();
        net.minecraft.world.phys.Vec3 direction = player.getLookAngle();
        if (direction.lengthSqr() < 1.0E-6) return new AttackRay(null, false);
        net.minecraft.world.phys.Vec3 end = start.add(direction.normalize().scale(reach));

        net.minecraft.world.phys.BlockHitResult block = mc.level.clip(
                new net.minecraft.world.level.ClipContext(start, end,
                        net.minecraft.world.level.ClipContext.Block.OUTLINE,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        double allowedDistance = reach;
        if (block.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
            // 方块交给原版处理（挖掘／攻击方块），同时不允许隔墙把实体视为可攻击目标。
            allowedDistance = start.distanceTo(block.getLocation());
        }

        net.minecraft.world.phys.AABB search = player.getBoundingBox()
                .expandTowards(direction.normalize().scale(allowedDistance)).inflate(1.0);
        net.minecraft.world.entity.Entity closest = null;
        double closestDistance = allowedDistance + 1.0E-4;
        for (net.minecraft.world.entity.Entity candidate : mc.level.getEntities(player, search,
                entity -> entity.isAlive() && entity.isPickable() && !entity.isSpectator())) {
            // 不再用至多滞后 5 tick 的客户端迷雾快照阻止攻击提交。
            // 隐藏目标本身不会渲染，最终能否攻击仍由服务端 VisionSystem 权威校验。
            java.util.Optional<net.minecraft.world.phys.Vec3> contact = candidate.getBoundingBox()
                    .inflate(0.10).clip(start, end);
            if (contact.isPresent()) {
                double distance = start.distanceTo(contact.get());
                if (distance <= closestDistance) {
                    closestDistance = distance;
                    closest = candidate;
                }
            }
        }
        return new AttackRay(closest, block.getType() != net.minecraft.world.phys.HitResult.Type.MISS);
    }

    private record AttackRay(net.minecraft.world.entity.Entity target, boolean blockTarget) { }

    private static void onRegisterParticleProviders() {
        var event = net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry.getInstance();
        event.register(ModParticles.ABILITY_MESH.get(), com.myriad.client.particle.AbilityMeshParticle.Provider::new);

        event.register(ModParticles.SULAN_BLADE_ARC.get(), SulanBladeArcParticle.Provider::new);
        event.register(ModParticles.SPIRIT_MOTE.get(), SpiritMoteParticle.Provider::new);

        event.register(ModParticles.RAINBOW_MOTE.get(), RainbowMoteParticle.Provider::new);
        event.register(ModParticles.WIND1_LARGE.get(), sprites ->
                new Wind1Particle.Provider(sprites, true));
        event.register(ModParticles.WIND1_SMALL.get(), sprites ->
                new Wind1Particle.Provider(sprites, false));
        event.register(ModParticles.BLOOD_DROP.get(), BloodDropParticle.Provider::new);
        event.register(ModParticles.BLOOD_MIST.get(), BloodMistParticle.Provider::new);
    }

    /** 鼠标拦截：
     *  布阵阶段：左键 = 确认布阵，右键 = 取消布阵；
     *  法师手持初始武器：右键 = 发射魔法弹（拦截原版点击，不被实体/方块交互吞掉） */
    public static void onMouseButton(com.myriad.client.platform.MouseInput event) {
        if (Minecraft.getInstance().gui.screen() != null) {
            return;
        }
        var mouseKey = new com.myriad.client.platform.KeyInput(event.getAction(), event.getButton());
        if (event.getAction() == InputConstants.RELEASE) {
            if (com.myriad.client.gui.lobby.TeamSignalWheel.isOpen() && mouseKey.matches(KEY_SIGNAL)) {
                com.myriad.client.gui.lobby.TeamSignalWheel.confirmAndClose();
                event.setCanceled(true);
                return;
            }
            if (com.myriad.client.gui.lobby.TacticalSupplyWheel.isOpen() && mouseKey.matches(KEY_SUPPLY_POTION)) {
                com.myriad.client.gui.lobby.TacticalSupplyWheel.confirmAndClose();
                event.setCanceled(true);
                return;
            }
            return;
        }
        if (event.getAction() != InputConstants.PRESS) {
            return;
        }
        if (com.myriad.client.gui.lobby.TwinWheel.isOpen()
                && event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT && !mouseKey.matches(KEY_SKILL_F)) {
            com.myriad.client.state.TwinClient.cancel();
            event.setCanceled(true);
            return;
        }
        if (com.myriad.client.gui.lobby.TacticalSupplyWheel.isOpen()) {
            if (event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
                com.myriad.client.gui.lobby.TacticalSupplyWheel.cancel();
                event.setCanceled(true);
                return;
            }
            if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                com.myriad.client.gui.lobby.TacticalSupplyWheel.confirmAndClose();
                event.setCanceled(true);
                return;
            }
        }
        if (com.myriad.client.gui.lobby.TeamSignalWheel.isOpen()) {
            if (event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
                com.myriad.client.gui.lobby.TeamSignalWheel.cancel();
                event.setCanceled(true);
                return;
            }
            if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                com.myriad.client.gui.lobby.TeamSignalWheel.confirmAndClose();
                event.setCanceled(true);
                return;
            }
        }
        if (com.myriad.client.input.TacticalBeltInput.onMouseButton(event)) {
            event.setCanceled(true);
            return;
        }
        if (mouseKey.matches(KEY_SIGNAL)
                && com.myriad.client.TeamSignalClient.available()) {
            event.setCanceled(true);
            com.myriad.client.gui.lobby.TeamSignalWheel.open();
            return;
        }
        if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT
                && com.myriad.client.RespawnSpectatorView.isActive()) {
            event.setCanceled(true);
            Packets.sendToServer(new com.myriad.network.payload.CycleSpectatorPayload());
            return;
        }
        if (event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT
                && (com.myriad.client.input.TideInput.end(true)
                || com.myriad.client.input.RivetInput.onRightClick(Minecraft.getInstance()))) {
            event.setCanceled(true);
            return;
        }
        if (event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT
                && com.myriad.client.ClientDataHolder.modEnabled()
                && "sulan".equals(com.myriad.client.ClientDataHolder.characterId())) {
            var lp = Minecraft.getInstance().player;
            var latest = lp == null ? null : com.myriad.client.state.SulanClientState.latest(lp.getId());
            boolean qWindowOpen = com.myriad.client.ClientDataHolder.buffTicks("g1_sulan_n1_recast") > 0
                    || (latest != null && latest.ownerView() && latest.qWindowTicks() > 0);
            if (qWindowOpen) {
                event.setCanceled(true);
                Packets.sendToServer(new NetworkSetup.CancelPlacementPayload());
                return;
            }
        }
        int placementType = com.myriad.client.ClientDataHolder.placementType();
        if (placementType != 0) {
            if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                event.setCanceled(true);
                Packets.sendToServer(new NetworkSetup.ConfirmPlacementPayload());
            } else if (event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
                event.setCanceled(true);
                Packets.sendToServer(new NetworkSetup.CancelPlacementPayload());
            }
            return;
        }

        // 法师（墨尘、寒泽、青萝）手持初始武器：右键发射魔法弹（墨尘指向传送阵时保留交互）
        if (event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
            net.minecraft.client.player.LocalPlayer lp = Minecraft.getInstance().player;
            if (lp != null && !com.myriad.client.ClientDataHolder.characterId().isEmpty()
                    && ("xuanchen".equalsIgnoreCase(com.myriad.client.ClientDataHolder.characterId())
                            || "hanze".equalsIgnoreCase(com.myriad.client.ClientDataHolder.characterId())
                            || "qingluo".equalsIgnoreCase(com.myriad.client.ClientDataHolder.characterId())
                            || "yunsheng".equalsIgnoreCase(com.myriad.client.ClientDataHolder.characterId()))
                    && isInitialWeaponClient(lp.getMainHandItem())) {
                if (isMageRightClickInteractTarget(Minecraft.getInstance().hitResult)) {
                    return;
                }
                event.setCanceled(true);
                lastHoldRangedTick = lp.tickCount;
                com.myriad.client.firstperson.hand.InkFlagView.prepareBasic();
                Packets.sendToServer(new NetworkSetup.MagicBulletFirePayload());
            }
        }
    }

    /** 完全隐身：隐身状态玩家取消渲染；轮回之息复活期间自身半透明虚化 */
    public static boolean hideLiving(
            net.minecraft.client.renderer.entity.state.LivingEntityRenderState state) {
        if (!com.myriad.client.ClientDataHolder.modEnabled()) return false;
        // Preview avatars have no world visibility record. Never infer this from an id or an open menu.
        if (com.myriad.client.gui.lobby.HeroStage.isPreview(state)) return false;
        var viewer = Minecraft.getInstance().player;
        if (viewer != null && viewer.isSpectator()
                && com.myriad.client.ClientDataHolder.syncedCounter("hero_respawn") <= 0) return false;
        if (com.myriad.client.ClientDataHolder.buffs().getOrDefault("hero_respawn", 0) > 0) {
            var mc = Minecraft.getInstance();
            // A dead player may watch allies, never scout enemies with the spectator camera.
            if (state instanceof net.minecraft.client.renderer.entity.state.AvatarRenderState deadViewAvatar
                    && mc.level != null && mc.player != null) {
                var target = mc.level.getEntity(deadViewAvatar.id);
                if (target != mc.player && (mc.player.getTeam() == null || target == null
                        || target.getTeam() != mc.player.getTeam())) {
                    return true;
                }
            } else {
                return true;
            }
        }
        if (state instanceof net.minecraft.client.renderer.entity.state.AvatarRenderState avatar
                && state.entityType == net.minecraft.world.entity.EntityTypes.PLAYER
                && Minecraft.getInstance().player != null
                && avatar.id != Minecraft.getInstance().player.getId()
                && !com.myriad.client.render.FogOfWarClient.shouldRenderPlayer(avatar.id)) {
            return true;
        }
        if (state.isInvisible && state.entityType == net.minecraft.world.entity.EntityTypes.PLAYER) {
            // Keep the legacy ward outline. The vanilla renderer still owns invisibility and the body remains hidden.
            return !(state instanceof net.minecraft.client.renderer.entity.state.AvatarRenderState avatar
                    && viewer != null && viewer.getId() != avatar.id
                    && com.myriad.client.render.FogOfWarClient.view().legacyOutline(avatar.id, state.appearsGlowing()));
        }
        return false;
    }

    /** 远程恢复期间隐藏第一人称专属武器；原版近战不隐藏。 */
    public static void onRenderHand(com.myriad.client.platform.HandRenderContext event) {
        var mc = Minecraft.getInstance();
        float prep = event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                ? com.myriad.client.input.MeleeAttackBuffer.preparation(mc, event.getPartialTick()) : 0;
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            if (prep != 0 && mc.player != null) {
                double side = mc.player.getMainArm() == net.minecraft.world.entity.HumanoidArm.LEFT ? -1 : 1;
                stack.translate(side * .025 * prep, .065 * prep, .055 * prep);
            }
            renderWeaponHand(event);
        } finally {
            stack.popPose();
        }
    }

    private static void renderWeaponHand(com.myriad.client.platform.HandRenderContext event) {
        if (com.myriad.client.firstperson.QianyaView.render(event)) return;
        if (com.myriad.client.firstperson.dagger.OperaView.render(event)) return;
        if (com.myriad.client.firstperson.ranged.OrbitRifleView.render(event)) return;
        if (com.myriad.client.firstperson.JieView.render(event)) return;
        if (com.myriad.client.firstperson.hand.SupplyHandView.render(event)) return;
        if (com.myriad.client.firstperson.ranged.LuoxiaBowView.first(event)) return;
        if (com.myriad.client.firstperson.heavy.RivetWeaponView.render(event)) return;
        if (com.myriad.client.firstperson.dagger.CenduSpearView.render(event)) return;
        if (com.myriad.client.firstperson.ranged.YikeWeaponView.render(event)) return;
        if (com.myriad.client.firstperson.blade.ShuoView.render(event)) return;
        if (com.myriad.client.firstperson.dagger.ShadowDaggerView.render(event)) return;
        if (com.myriad.client.firstperson.dagger.NightDaggerView.render(event)) return;
        if (com.myriad.client.firstperson.ranged.KehengView.render(event)) return;
        if (com.myriad.client.firstperson.blade.ThunderBladeView.render(event)) return;
        if (com.myriad.client.firstperson.ranged.ThunderSwordView.render(event)) return;
        if (com.myriad.client.firstperson.heavy.FlameDaoView.render(event)) return;
        if (com.myriad.client.firstperson.hand.WindBladeView.render(event)) return;
        if (com.myriad.client.firstperson.hand.InkFlagView.render(event)) return;
        if (com.myriad.client.firstperson.hand.HerbStaffView.render(event)) return;
        if (com.myriad.client.firstperson.hand.FrostStaffView.render(event)) return;
        if (com.myriad.client.firstperson.hand.StaffHandView.render(event)) return;
        if (com.myriad.client.firstperson.blade.JadeSwordView.render(event)) return;
        if (com.myriad.client.firstperson.blade.LingyuanHandView.render(event)) return;
        if (com.myriad.client.firstperson.hand.WarSpiritHandView.render(event)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !com.myriad.client.ClientDataHolder.modEnabled()
                || !isInitialWeaponClient(event.getItemStack())) return;
        // Vanilla melee weapons remain visible during their ordinary recovery animation.
        if(com.myriad.combat.VanillaMeleeAttack.usesVanilla(com.myriad.character.CharacterType.byId(
                com.myriad.client.ClientDataHolder.characterId())))return;

        if (!com.myriad.client.input.BasicAttackReadiness.canAttack(mc.player)) event.setCanceled(true);
    }

    /**
     * 战争迷雾只控制“是否知道目标存在”，名称仍需满足真实视线。
     * 因此队友共享到的玩家、发光显形的玩家都可以被渲染，但隔墙时只保留实体轮廓，不渲染名字。
     */
    public static boolean hideNameTag(
            net.minecraft.world.entity.Entity target) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return false;
        if (!com.myriad.client.ClientDataHolder.modEnabled()) return false;
        if (com.myriad.client.render.FogOfWarClient.hiddenActor(target)) return true;
        if (com.myriad.client.render.EnemyHealthBars.managed(target)
                || target instanceof net.minecraft.world.entity.player.Player
                && com.myriad.client.render.EnemyHealthBars.visible(target) != null) return true;
        if (!(target instanceof net.minecraft.world.entity.player.Player)
                && target instanceof net.minecraft.world.entity.LivingEntity && target.hasCustomName()
                && target.getCustomName().getString().matches(".*[0-9]+\\s*/\\s*[0-9]+.*")
                && !com.myriad.network.payload.EnemyHealthPayload.inRange(mc.player.distanceToSqr(target))) {
            return true;
        }
        if (target instanceof net.minecraft.world.entity.player.Player other && other != mc.player
                && (mc.player.getTeam() == null || mc.player.getTeam() != other.getTeam())) {
            return true;
        }
        if (!(target instanceof net.minecraft.world.entity.player.Player)
                || target == mc.player || target.level() != mc.level) return false;
        net.minecraft.world.phys.Vec3 start = mc.player.getEyePosition();
        net.minecraft.world.phys.Vec3 end = target.position().add(0, target.getBbHeight() * .85 + .25, 0);
        net.minecraft.world.phys.BlockHitResult hit = mc.level.clip(new net.minecraft.world.level.ClipContext(
                start, end, net.minecraft.world.level.ClipContext.Block.VISUAL,
                net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
        if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS
                && hit.getLocation().distanceToSqr(start) + .01 < start.distanceToSqr(end)) {
            return true;
        }
        return false;
    }

    /** Resolves an AI player's synced display name (e.g. "[AI] 赤霄") instead of internal profile IDs. */
    public static net.minecraft.network.chat.Component playerCustomDisplayName(
            net.minecraft.world.entity.player.Player player) {
        if (player == null) return null;
        if (player.hasCustomName() && player.getCustomName() != null) {
            return player.getCustomName();
        }
        String raw = player.getName().getString();
        if (raw.startsWith("myriad_ai_")) {
            for (var entry : com.myriad.client.overlay.MatchTabOverlay.players()) {
                if (player.getUUID().equals(entry.id()) && entry.name() != null && !entry.name().isBlank()) {
                    return net.minecraft.network.chat.Component.literal(entry.name());
                }
            }
        }
        return null;
    }

    /** Display name for HUD/overhead health bars, mapping clientless AI RemotePlayers to "[AI] 角色名". */
    public static String entityDisplayName(net.minecraft.world.entity.Entity entity) {
        if (entity == null) return "";
        if (entity instanceof net.minecraft.world.entity.player.Player player) {
            var custom = playerCustomDisplayName(player);
            if (custom != null) return custom.getString();
        }
        return entity.getName().getString();
    }

    public static void beforePlayerTick(net.minecraft.client.player.LocalPlayer local) {
            com.myriad.client.firstperson.WeaponMicroMotion.tick(local);
            com.myriad.client.firstperson.dagger.ShadowDaggerView.tick();
            com.myriad.client.firstperson.dagger.NightDaggerView.tick();
            com.myriad.client.firstperson.blade.ThunderBladeView.tick();
            com.myriad.client.firstperson.ranged.ThunderSwordView.tick();
            com.myriad.client.firstperson.heavy.FlameDaoView.tick();
            com.myriad.client.firstperson.blade.ShuoView.tick();
            com.myriad.client.firstperson.ranged.KehengView.tick();
            com.myriad.client.firstperson.ranged.YikeWeaponView.tick();
            com.myriad.client.firstperson.ranged.LuoxiaBowView.tick();
            com.myriad.client.firstperson.hand.WindBladeView.tick();
            com.myriad.client.firstperson.hand.InkFlagView.tick();
            com.myriad.client.firstperson.hand.HerbStaffView.tick();
            com.myriad.client.firstperson.hand.StaffHandView.tick();
            com.myriad.client.firstperson.blade.JadeSwordView.tick();
            com.myriad.client.firstperson.dagger.ShadowDaggerView.tick();
            com.myriad.client.firstperson.blade.LingyuanHandView.tick();
            com.myriad.client.firstperson.hand.WarSpiritHandView.tick();
            com.myriad.client.firstperson.dagger.CenduSpearView.tick();
            com.myriad.client.state.YikeClientState.tick();
            com.myriad.client.input.StarPullController.tick();
            com.myriad.client.RespawnSpectatorView.enforceFirstPerson();
            lockWeaponSlot(local);
    }

    public static void afterPlayerTick(net.minecraft.client.player.LocalPlayer local) {
            com.myriad.client.input.DashController.tick();
            // 模组战斗禁用原版受击镜头摇晃；仅清除本地渲染计时，不干预服务端受伤与无敌帧。
            if (com.myriad.client.ClientDataHolder.modEnabled()) local.hurtTime = 0;
    }

    /**
     * 帧级兜底：受伤动画包可能在 PlayerTick.Post 之后、当前帧相机状态提取之前抵达。
     * 在 RenderFrame.Pre 清除本地 hurtTime，保证原版 bobHurt 从第一帧起就不会产生倾斜。
     */
    /** Optional frame interval sampler installed by the integrated benchmark only. */
    public static Runnable frameSampler;
    public static void beforeRenderFrame() {
        if (frameSampler != null) frameSampler.run();
        if (!com.myriad.client.ClientDataHolder.modEnabled()) return;
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) player.hurtTime = 0;
    }

    /** 客户端本地武器锁：物品栏第一格每 tick 强制为初始武器（视觉上无法移动/丢弃） */
    private static void lockWeaponSlot(net.minecraft.client.player.LocalPlayer p) {
        if (!com.myriad.client.ClientDataHolder.modEnabled()) return;
        if (com.myriad.client.ClientDataHolder.characterId().isEmpty()) {
            return;
        }
        // 拖拽中/鼠标上的初始武器：放回第一格
        net.minecraft.world.inventory.AbstractContainerMenu menu = p.containerMenu;
        if (menu != null) {
            net.minecraft.world.item.ItemStack carried = menu.getCarried();
            if (!carried.isEmpty() && isInitialWeaponClient(carried)) {
                if (p.getInventory().getItem(0).isEmpty()) {
                    p.getInventory().setItem(0, carried);
                    menu.setCarried(net.minecraft.world.item.ItemStack.EMPTY);
                }
            }
        }
        net.minecraft.world.item.ItemStack slot0 = p.getInventory().getItem(0);
        if (!isInitialWeaponClient(slot0)) {
            if (!slot0.isEmpty()) {
                p.getInventory().add(slot0);
            }
            String charId = com.myriad.client.ClientDataHolder.characterId();
            net.minecraft.world.item.ItemStack weapon = new net.minecraft.world.item.ItemStack(
                    com.myriad.registry.ModItems.initialWeaponItem(charId));
            weapon.set(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                    net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY);
            weapon.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, clientWeaponName());
            weapon.set(net.minecraft.core.component.DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
            p.getInventory().setItem(0, weapon);
        }
        if (com.myriad.client.state.TacticalBeltClient.locksHotbar() && p.getInventory().getSelectedSlot() != 0) {
            p.getInventory().setSelectedSlot(0);
        }
    }

    /** 客户端专属初始武器判定。 */
    private static boolean isInitialWeaponClient(net.minecraft.world.item.ItemStack stack) {
        return com.myriad.registry.ModItems.isInitialWeaponItem(stack)
                && stack.has(net.minecraft.core.component.DataComponents.UNBREAKABLE);
    }

    /** 客户端初始武器名字与颜色（按角色区分：墨尘=墨杖黑色，夜影=影刺金色，天刑=雷霆剑蓝色） */
    private static net.minecraft.network.chat.Component clientWeaponName() {
        String charId = com.myriad.client.ClientDataHolder.characterId();

        if ("xuanchen".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.zhenqi")
                    .withStyle(net.minecraft.ChatFormatting.BLACK)
                    .withStyle(net.minecraft.ChatFormatting.BOLD);
        }
        if ("hanze".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.shuangbing")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF8FE8FF));
        }
        if ("tianxing".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.leitingjian")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF55AAFF));
        }
        if ("fenjue".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.lieyanjian")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFF7F27));
        }
        if ("sulan".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.fengren")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF55F0B0));
        }
        if ("lingyuan".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.durandal")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFBFE8FF));
        }
        if ("qingluo".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.qingluo_staff")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF7FE6A1));
        }
        if ("chixiao".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.chixiao_blade")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFF5A38));
        }
        if ("yunsheng".equalsIgnoreCase(charId)) {
            return net.minecraft.network.chat.Component.translatable("item.myriad.yunsheng_bell")
                    .withStyle(net.minecraft.ChatFormatting.BOLD)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFF9EFFF2));
        }

        return net.minecraft.network.chat.Component.translatable("item.myriad.yingci")
                .withStyle(net.minecraft.ChatFormatting.GOLD)
                .withStyle(net.minecraft.ChatFormatting.BOLD);
    }

    /** 冲刺 FOV 目标（平滑过渡，仅冲刺状态触发） */
    private static boolean fovFast = false;
    private static float fovCurrent = 1.0f;

    /** 冲刺时 FOV 平滑放大（镜头前冲动感）；疾跑不触发 */
    public static float computeFov(float fov) {
        var mc = Minecraft.getInstance();
        if (!com.myriad.client.ClientDataHolder.modEnabled() || mc.player == null) {
            fovCurrent = 1.0f;
            return fov;
        }
        fovFast = com.myriad.client.input.DashController.isDashing();
        float jieBoost = com.myriad.client.firstperson.JieView.fovBoost();
        // 平滑过渡（每帧逼近 25%）
        float target = Math.max(fovFast ? 1.08f : 1.0f, 1.0f + jieBoost);
        fovCurrent += (target - fovCurrent) * 0.25f;
        if (Math.abs(fovCurrent - target) < .001f) fovCurrent = target;
        return fov * (1 + (fovCurrent - 1) * com.myriad.client.state.ClientPreferences.Option.FOV.value() / 100f);
    }

    private static void onRegisterGuiLayers() {
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.attachElementBefore(
                net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath(Myriad.MODID, "low_health"), (g,d) -> {
                    if (!com.myriad.client.state.MatchScene.cinematic()) com.myriad.client.overlay.LowHealthVignette.render(g,d);
                });
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(Myriad.MODID, "hud"), (g,d) -> {
                    if (!com.myriad.client.state.MatchScene.cinematic()) HudOverlay.INSTANCE.extractRenderState(g,d);
                });
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(Myriad.MODID, "key_hints"), (g,d) -> {
                    if (com.myriad.game.intro.Trial.view() != null) com.myriad.client.intro.TrialClient.draw(g);
                    else if (!com.myriad.client.state.MatchScene.cinematic() && !com.myriad.client.duel.DuelClient.active())
                        com.myriad.client.overlay.KeyHintOverlay.render(g,d);
                    com.myriad.client.duel.DuelHud.draw(g);
                    com.myriad.client.render.CloudforgeOverlay.hud(g);
                    com.myriad.client.render.SkyView.hud(g);
                });
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.replaceElement(
                net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.OVERLAY_MESSAGE, original -> (gui, delta) -> {
                    int offset = com.myriad.client.input.InputFeedback.actionOffset(gui.guiWidth(), gui.guiHeight());
                    if (offset == 0) original.extractRenderState(gui, delta);
                    else {
                        gui.pose().pushMatrix().translate(0, offset);
                        original.extractRenderState(gui, delta);
                        gui.pose().popMatrix();
                    }
                });
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.ARMOR_BAR,
                com.myriad.client.state.LobbyHudPolicy::suppressesVanillaArmorBar);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.HEALTH_BAR);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.FOOD_BAR);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.EXPERIENCE_LEVEL);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.INFO_BAR);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.INFO_BAR_FOREGROUND);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.HOTBAR,
                com.myriad.client.state.TacticalBeltClient::replacesVanillaHotbar);
        suppressStatusLayer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.HELD_ITEM_TOOLTIP,
                com.myriad.client.state.TacticalBeltClient::replacesVanillaHotbar);
    }

    private static void suppressStatusLayer(Identifier id) {
        suppressStatusLayer(id, com.myriad.client.state.LobbyHudPolicy::suppressesVanillaStatus);
    }

    private static void suppressStatusLayer(Identifier id, java.util.function.BooleanSupplier condition) {
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.replaceElement(id, original -> (gui, delta) -> {
            if (!condition.getAsBoolean()) original.extractRenderState(gui, delta);
        });
    }

    private static void onRegisterKeyMappings() {
        for (KeyMapping key : new KeyMapping[]{KEY_SKILL_Q, KEY_SKILL_W, KEY_SKILL_E, KEY_SKILL_R,
                KEY_SKILL_F, KEY_INSPECT, KEY_BATTLEFIELD, KEY_PRACTICE, KEY_AI_JOIN, KEY_AI_DETAIL, KEY_AI_IGNORE, KEY_AI_FOCUS, KEY_LOBBY, KEY_INFO, KEY_SHOP, KEY_RECALL, KEY_SIGNAL, KEY_TACTICAL_MAP, KEY_DEATH_RECAP,
                KEY_SUPPLY_POTION, KEY_SUPPLY_VISION, KEY_SUPPLY_TRAP})
            net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(key);
    }

    /** Exact GUI aliases leave the shared /myriad server command tree available. */
    private static boolean allowCommand(String command) {
        Minecraft mc=Minecraft.getInstance();
        if(mc.player==null)return true;
        Runnable open=switch(command.strip()) {
            case "myriad choose" -> com.myriad.client.ClientDataHolder.modEnabled()
                    ? ()->mc.setScreenAndShow(new com.myriad.client.gui.choice.CharacterSelectScreen()) : null;
            case "myriad lobby panel" -> (com.myriad.client.ClientDataHolder.modEnabled()
                    || com.myriad.client.LobbyClient.snapshot() != null) ? com.myriad.client.LobbyClient::open : null;
            case "myriad settings" -> ()->mc.setScreenAndShow(new com.myriad.client.gui.SettingsScreen());
            case "myriad results" -> com.myriad.client.integration.RealmClientParticipation.showOptions()
                    ? com.myriad.client.state.MatchResultsStore::open : null;
            case "myriad recap" -> com.myriad.client.state.DeathRecapStore::open;
            case "myriad shop" -> com.myriad.client.ClientDataHolder.modEnabled()
                    && com.myriad.character.FirstGroupSkills.active(com.myriad.client.ClientDataHolder.characterId())
                    ? ()->mc.setScreenAndShow(new com.myriad.client.gui.choice.FirstGroupScreen(true)) : null;
            case "myriad train" -> com.myriad.client.ClientDataHolder.modEnabled()
                    ? ()->mc.setScreenAndShow(new com.myriad.client.gui.lobby.TrainScreen()) : null;
            default -> null;
        };
        if(open==null){if(command.strip().equals("myriad wind_test")){playWind1Test();return false;}return true;}
        // Vanilla clears ChatScreen after ALLOW_COMMAND returns. Defer until a later client tick.
        SCREEN_REQUEST.submit(mc.getConnection(),mc.level,open);
        return false;
    }

    /** 客户端预览 Wind1.efkproj 的近似效果，不发送服务器包。 */
    private static void playWind1Test() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        net.minecraft.client.multiplayer.ClientLevel level = mc.level;
        net.minecraft.world.phys.Vec3 center = mc.player.position().add(0.0, 0.9, 0.0);
        net.minecraft.util.RandomSource random = net.minecraft.util.RandomSource.create();
        for (int i = 0; i < 20; i++) {
            double radius = 1.5 * Math.sqrt(random.nextDouble());
            double angle = random.nextDouble() * Math.PI * 2.0;
            double x = center.x + Math.cos(angle) * radius;
            double y = center.y + (random.nextDouble() - 0.5) * 3.0;
            double z = center.z + Math.sin(angle) * radius;
            level.addParticle(ModParticles.WIND1_LARGE.get(), x, y, z,
                    1.15 + random.nextDouble() * 0.45,
                    random.nextDouble() * 6.2831855,
                    (random.nextDouble() - 0.5) * 0.18);
        }
        for (int i = 0; i < 50; i++) {
            double x = center.x + (random.nextDouble() - 0.5) * 2.0;
            double y = center.y + (random.nextDouble() - 0.5) * 2.0;
            double z = center.z + (random.nextDouble() - 0.5) * 2.0;
            level.addParticle(ModParticles.WIND1_SMALL.get(), x, y, z,
                    0.50 + random.nextDouble() * 0.35,
                    random.nextDouble() * 6.2831855,
                    (random.nextDouble() - 0.5) * 0.28);
        }
    }

    private static boolean guHeld;
    private static void releaseGu() {
        if (!guHeld) return;
        guHeld=false;
        if ("yinzhe".equals(ClientDataHolder.characterId()) && Minecraft.getInstance().getConnection()!=null)
            Packets.sendToServer(new com.myriad.network.payload.GuReleasePayload());
    }

    public static void onKeyInput(com.myriad.client.platform.KeyInput event) {
        if (event.getAction()!=InputConstants.RELEASE && com.myriad.client.state.MatchScene.cinematic()) return;
        com.myriad.client.input.MeleeAttackBuffer.binding(Minecraft.getInstance(), event);
        com.myriad.client.input.LuoxiaInput.binding(Minecraft.getInstance(), event);
        if (event.getAction()==InputConstants.RELEASE && event.matches(KEY_SKILL_E))
            com.myriad.client.input.TideInput.end(false);
        if (event.getAction() == InputConstants.RELEASE && event.matches(KEY_SKILL_R))
            com.myriad.client.input.CrescentInput.release();
        if (event.getAction()==InputConstants.RELEASE && event.matches(KEY_SKILL_F) && com.myriad.client.state.TwinClient.release()) return;
        if (event.getAction()==InputConstants.RELEASE && event.matches(KEY_SKILL_W)) {
            releaseGu();
            if (com.myriad.client.state.QinuoClient.press(6)) return;
        }
        if (event.getAction() == InputConstants.RELEASE && event.matches(KEY_SKILL_W))
            com.myriad.client.input.RivetInput.releaseW(Minecraft.getInstance());
        if (event.getAction() == InputConstants.RELEASE && event.matches(KEY_SKILL_Q))
            com.myriad.client.input.RivetInput.releaseQ(Minecraft.getInstance());
        if (event.getAction() == InputConstants.RELEASE && event.matches(KEY_SIGNAL)
                && com.myriad.client.gui.lobby.TeamSignalWheel.isOpen()) {
            com.myriad.client.gui.lobby.TeamSignalWheel.confirmAndClose();
            return;
        }
        if (com.myriad.client.input.TacticalBeltInput.onKeyInput(Minecraft.getInstance(), event)) {
            return;
        }
        if (event.getAction() != InputConstants.PRESS) {
            return;
        }
        if (com.myriad.client.duel.DuelClient.active() && Minecraft.getInstance().gui.screen() == null) {
            if (event.matches(KEY_LOBBY) || com.myriad.client.duel.DuelClient.phase("PREPARE")
                    && (event.matches(KEY_INFO) || event.matches(KEY_SHOP))) {
                KEY_INFO.consumeClick();
                KEY_SHOP.consumeClick();
                com.myriad.client.duel.DuelClient.open();
                return;
            }
        }
        if (event.matches(KEY_LOBBY) && Minecraft.getInstance().gui.screen() == null) {
            if (com.myriad.game.intro.Trial.active(Minecraft.getInstance().getSingleplayerServer())) return;
            if (com.myriad.client.ClientDataHolder.modEnabled()
                    || com.myriad.client.LobbyClient.snapshot() != null) {
                com.myriad.client.LobbyClient.open();
                return;
            }
        }
        // 初始武器锁定：选中槽 0 时抢先消费丢弃键（无法丢弃影刺）
        net.minecraft.client.player.LocalPlayer lp = Minecraft.getInstance().player;
        if (lp != null && !com.myriad.client.ClientDataHolder.characterId().isEmpty()
                && lp.getInventory().getSelectedSlot() == 0
                && event.matches(Minecraft.getInstance().options.keyDrop)) {
            Minecraft.getInstance().options.keyDrop.consumeClick();
            return;
        }
        // mod 未开启时：模组按键全部不生效
        if (!com.myriad.client.ClientDataHolder.modEnabled()) {
            return;
        }
        if (Minecraft.getInstance().gui.screen() == null) {
            if (event.matches(KEY_PRACTICE) && com.myriad.client.gui.lobby.TrainingConsole.available()) {
                Minecraft.getInstance().gui.setScreen(new com.myriad.client.gui.lobby.TrainingConsole(null,true));
                return;
            }
            if (event.matches(KEY_SIGNAL) && com.myriad.client.TeamSignalClient.available()) {
                com.myriad.client.gui.lobby.TeamSignalWheel.open();
                return;
            }
            if (event.matches(KEY_DEATH_RECAP)) {
                com.myriad.client.state.DeathRecapStore.open();
                return;
            }
        }
        if (event.matches(KEY_INFO) && KEY_INFO.consumeClick()) {
            var mc = Minecraft.getInstance();
            if (mc.gui.screen() == null && mc.player != null
                    && com.myriad.character.FirstGroupSkills.active(ClientDataHolder.characterId())) {
                com.myriad.client.gui.choice.HubBinding.press(mc);
            }
            return;
        }
        if (KEY_SHOP.consumeClick()) {
            if (Minecraft.getInstance().gui.screen() == null && Minecraft.getInstance().player != null
                    && com.myriad.character.FirstGroupSkills.active(com.myriad.client.ClientDataHolder.characterId())) {
                Minecraft.getInstance().setScreenAndShow(
                        new com.myriad.client.gui.choice.FirstGroupScreen(true));
            }
            return;
        }
        if (Minecraft.getInstance().gui.screen() != null) {
            return;
        }
        int slot = -1;
        String inspectRole = ClientDataHolder.characterId();
        if (inspectRole != null && KEY_INSPECT.consumeClick()) {
            switch (inspectRole) {
                case "shuo" -> com.myriad.client.firstperson.blade.ShuoView.inspect();
                case "rivet" -> com.myriad.client.firstperson.heavy.RivetWeaponView.inspect();
                case "sulan" -> com.myriad.client.firstperson.hand.WindBladeView.inspect();
                case "fenjue" -> com.myriad.client.firstperson.heavy.FlameDaoView.inspect();
                case "chixiao" -> com.myriad.client.firstperson.hand.WarSpiritHandView.inspect();
                case "tianxing" -> com.myriad.client.firstperson.blade.ThunderBladeView.inspect();
                case "lingyuan" -> com.myriad.client.firstperson.blade.JadeSwordView.inspect();
                case "hanze" -> com.myriad.client.firstperson.hand.FrostStaffView.inspect();
                case "qingluo" -> com.myriad.client.firstperson.hand.HerbStaffView.inspect();
                case "xuanchen" -> com.myriad.client.firstperson.hand.InkFlagView.inspect();
                case "yike" -> com.myriad.client.firstperson.ranged.YikeWeaponView.inspect();
                case "luoxia" -> com.myriad.client.firstperson.ranged.LuoxiaBowView.inspect();
                case "keheng" -> com.myriad.client.firstperson.ranged.KehengView.inspect();
                case "yunsheng" -> com.myriad.client.firstperson.hand.WarSpiritHandView.inspect();
                case "yinzhe" -> com.myriad.client.firstperson.QianyaView.inspect();
                case "huzuo" -> com.myriad.client.firstperson.dagger.OperaView.inspect();
                case "qinuo" -> com.myriad.client.firstperson.ranged.OrbitRifleView.inspect();
                case "jie" -> com.myriad.client.firstperson.JieView.inspect();
                case "cendu" -> com.myriad.client.firstperson.dagger.CenduSpearView.inspect();
                case "yingxiao" -> com.myriad.client.firstperson.dagger.ShadowDaggerView.inspect();
                default -> {}
            }
            return;
        }
        if (KEY_RECALL.consumeClick()) {
            if (com.myriad.client.duel.DuelClient.active()) return;
            Packets.sendToServer(new NetworkSetup.RecallPayload());
            return;
        }
        // This is a PRESS event, not a client tick: consumeClick can consume a stale
        // queued press on an unrelated later key (e.g. moving after reaching 30 energy).
        for (KeyMapping key : new KeyMapping[]{KEY_SKILL_Q, KEY_SKILL_W, KEY_SKILL_E, KEY_SKILL_R, KEY_SKILL_F}) {
            while (key.consumeClick()) { }
        }
        if (event.matches(KEY_SKILL_Q)) {
            slot = CharacterType.SLOT_Q;
        } else if (event.matches(KEY_SKILL_W)) {
            slot = CharacterType.SLOT_W;
        } else if (event.matches(KEY_SKILL_E)) {
            slot = CharacterType.SLOT_E;
        } else if (event.matches(KEY_SKILL_R)) {
            slot = CharacterType.SLOT_R;
        } else if (event.matches(KEY_SKILL_F)) {
            slot = CharacterType.SLOT_F;
        }
        if (slot >= 0) {
            if (com.myriad.client.input.BattleControls.tryUpgrade(slot)) return;
            Minecraft mc = Minecraft.getInstance();
            if (com.myriad.client.state.TwinClient.press(slot) || com.myriad.client.state.QinuoClient.press(slot)) return;
            if (com.myriad.client.input.CrescentInput.press(mc, slot)) return;
            if (com.myriad.client.input.TideInput.press(mc, slot)) return;
            if (com.myriad.client.input.RivetInput.press(mc, slot)) return;
            // 回风步默认也绑定 W；若技能键与前进键相同，不能把这次施法按键误当成移动输入。
            boolean castKeyIsForward = slot == CharacterType.SLOT_W
                    && net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(KEY_SKILL_W)
                            .equals(net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mc.options.keyUp));
            float forward = (!castKeyIsForward && mc.options.keyUp.isDown() ? 1.0F : 0.0F)
                    - (mc.options.keyDown.isDown() ? 1.0F : 0.0F);
            float left = (mc.options.keyLeft.isDown() ? 1.0F : 0.0F)
                    - (mc.options.keyRight.isDown() ? 1.0F : 0.0F);
            float moveX = 0.0F;
            float moveZ = 0.0F;
            if (mc.player != null && (forward != 0.0F || left != 0.0F)) {
                net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
                net.minecraft.world.phys.Vec3 facing = new net.minecraft.world.phys.Vec3(look.x, 0, look.z);
                if (facing.lengthSqr() > 1.0E-6) {
                    facing = facing.normalize();
                    // 面朝南方(+Z)时，屏幕左侧是东方(+X)。
                    net.minecraft.world.phys.Vec3 leftward = new net.minecraft.world.phys.Vec3(
                            facing.z, 0, -facing.x);
                    net.minecraft.world.phys.Vec3 movement = facing.scale(forward).add(leftward.scale(left));
                    if (movement.lengthSqr() > 1.0E-6) {
                        movement = movement.normalize();
                        moveX = (float)movement.x;
                        moveZ = (float)movement.z;
                    }
                }
            }
            com.myriad.client.firstperson.hand.WindBladeView.prepare(slot);
            com.myriad.client.firstperson.hand.InkFlagView.prepareSkill(slot);
            Packets.sendToServer(new NetworkSetup.CastSkillPayload(slot, moveX, moveZ));
            if (slot==CharacterType.SLOT_W && "yinzhe".equals(ClientDataHolder.characterId())) guHeld=true;
        }
    }
}
