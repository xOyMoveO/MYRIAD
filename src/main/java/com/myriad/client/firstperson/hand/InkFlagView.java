package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.xuanchen.InkCastAnimation;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.HandedView;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.NightDaggerArmModel;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;

/**
 * First-person banner view and F5-compatible action/inspect coordinator for Xuanchen (玄阵·墨尘 / {@code zhenqi}).
 *
 * <p>Upgraded with permanent {@code event.holdEquipped()} + true-switch {@link #computeDrawEquip}
 * easing (eliminating post-cast drop/float-up), smooth sprint low-carry &amp; sprint-to-cast residual
 * blending, restrained real-time decaying world camera feedback ({@link InkBannerCamera}), and full
 * F5 third-person inspect &amp; pose synchronization via {@link InkBannerPoseTracker}.
 */
public final class InkFlagView {
    private static final InkHandMotion MOTION = new InkHandMotion();
    private static final double DRAW_DURATION = 4.6;
    private static final double SPRINT_IN_TICKS = 3.5;
    private static final double SPRINT_OUT_TICKS = 4.5;
    private static final double SPRINT_RESIDUAL_TICKS = 4.5;

    private static Object owner, world;
    private static int lastSlot = -1;
    private static HumanoidArm lastMainArm;
    private static double drawStartTick = Double.NEGATIVE_INFINITY;
    private static float drawInitialDrop = 0f;

    private static double sprintWeight = 0.0;
    private static double lastSprintClock = Double.NEGATIVE_INFINITY;
    private static double sprintResidualStart = Double.NEGATIVE_INFINITY;
    private static double sprintResidualPeak = 0.0;

    private static ModelPart wideArms, slimArms;
    private static long newest = Long.MIN_VALUE;
    private static int inspectStage;

    private InkFlagView() {}

    /** True for the local Xuanchen actor in both first-person and F5 third-person views. */
    private static boolean isXuanchenActor(Minecraft mc) {
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled()
                && "xuanchen".equals(ClientDataHolder.characterId()) && mc.player.isAlive() && !mc.player.isSpectator()
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.getCameraEntity() == mc.player
                && mc.player.getMainHandItem().is(ModItems.ZHENQI.get());
    }

    /** True only when first-person hand rendering should take over. */
    private static boolean isFirstPersonRender(Minecraft mc) {
        return isXuanchenActor(mc) && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean vanillaPose(Minecraft mc) {
        return mc.gui.screen() != null || mc.player.isUsingItem() || mc.gameMode != null && mc.gameMode.isDestroying();
    }

    private static boolean busy(Minecraft mc) {
        return vanillaPose(mc) || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0;
    }

    private static void checkOwner(Minecraft mc) {
        int slot = mc.player.getInventory().getSelectedSlot();
        HumanoidArm arm = mc.player.getMainArm();
        if (owner == mc.player && world == mc.level) {
            if (slot != lastSlot || arm != lastMainArm) {
                lastSlot = slot;
                lastMainArm = arm;
                drawStartTick = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
                drawInitialDrop = 0.72f;
            }
            return;
        }
        reset();
        owner = mc.player;
        world = mc.level;
        lastSlot = slot;
        lastMainArm = arm;
        drawStartTick = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        drawInitialDrop = 0.65f;
    }

    public static void reset() {
        MOTION.reset();
        InkBannerCamera.reset();
        newest = Long.MIN_VALUE;
        inspectStage = 0;
        owner = null;
        world = null;
        lastSlot = -1;
        lastMainArm = null;
        drawStartTick = Double.NEGATIVE_INFINITY;
        drawInitialDrop = 0f;
        sprintWeight = 0.0;
        lastSprintClock = Double.NEGATIVE_INFINITY;
        sprintResidualStart = Double.NEGATIVE_INFINITY;
        sprintResidualPeak = 0.0;
    }

    public static void clearOwner(int entity) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.getId() == entity) reset();
        InkBannerPoseTracker.clearEntity(entity);
    }

    public static void applyImpact(PoseStack stack) {
        InkBannerCamera.applyToWorld(stack);
    }

    /**
     * Pure-math equip raise envelope: only eases on an actual slot/arm/owner/world switch,
     * never on vanilla attack/use cooldown recovery (preventing post-cast sinking &amp; float-up).
     */
    public static float computeDrawEquip(double now, double startTick, float initialDrop, boolean active) {
        if (active || !Double.isFinite(startTick) || initialDrop <= 1e-4f) return 0f;
        double age = now - startTick;
        if (age < 0.0) return Math.clamp(initialDrop, 0f, 1f);
        if (age >= DRAW_DURATION) return 0f;
        double u = age / DRAW_DURATION;
        double eased = u * u * (3.0 - 2.0 * u);
        return (float) (Math.clamp(initialDrop, 0f, 1f) * (1.0 - eased));
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isXuanchenActor(mc) || vanillaPose(mc)) {
            if (owner != null) reset();
            return;
        }
        checkOwner(mc);
        double now = mc.player.tickCount;
        if (mc.player.isSprinting()) {
            if (MOTION.inspecting(now)) {
                MOTION.cancelInspect(now);
                InkBannerPoseTracker.cancelLocalInspect(mc.player.getId(), mc.level.getGameTime());
            }
        }
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            MOTION.abort(now);
            InkBannerPoseTracker.abortLocal(mc.player.getId(), mc.level.getGameTime());
        }
        // Advance inspect audio stages even in F5 third-person so inspect feels alive in both views.
        double inspectProg = MOTION.inspectProgress(now);
        if (inspectProg > 0.0) {
            advanceInspectAudio(mc, inspectProg);
        } else {
            inspectStage = 0;
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isXuanchenActor(mc) || busy(mc) || mc.player.isSprinting()) return;
        checkOwner(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (MOTION.inspect(now) && mc.level != null) {
            inspectStage = 0;
            double worldNow = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            InkBannerPoseTracker.startLocalInspect(mc.player.getId(), worldNow);
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("wood"),
                    net.minecraft.sounds.SoundSource.PLAYERS, .26f, 1.08f, false);
        }
    }

    public static void prepareBasic() {
        var mc = Minecraft.getInstance();
        if (!isXuanchenActor(mc) || busy(mc) || ClientDataHolder.magicBulletCooldownNow() > 0) return;
        checkOwner(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        captureSprintEntry(now);
        InkBannerPoseTracker.cancelLocalInspect(mc.player.getId(), mc.level.getGameTime());
        MOTION.prepare(0, mc.player.tickCount, ClientDataHolder.magicBulletCooldownMax());
    }

    public static void prepareSkill(int slot) {
        var mc = Minecraft.getInstance();
        var data = ClientDataHolder.get();
        if (data == null || !isXuanchenActor(mc) || busy(mc) || ClientDataHolder.cooldownTicks(slot) > 0) return;
        var resolved = FirstGroupSkills.resolve(CharacterType.XUANCHEN, slot, data.skillLevels());
        if (!(resolved instanceof AbilitySkill skill) || skill.index() > 3 || skill.index() < 2
                || !data.noMana() && data.mana() < skill.manaCost(data.skillLevels().getOrDefault(skill.getId(), 0))
                || data.skillLevels().getOrDefault(skill.getId(), 0) <= 0) return;
        checkOwner(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        captureSprintEntry(now);
        InkBannerPoseTracker.cancelLocalInspect(mc.player.getId(), mc.level.getGameTime());
        MOTION.prepare(skill.index(), mc.player.tickCount, ClientDataHolder.magicBulletCooldownMax());
    }

    public static void receive(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (!isXuanchenActor(mc) || cue.owner() != mc.player.getId() || vanillaPose(mc)) return;
        checkOwner(mc);
        if (cue.started() < newest) return;
        newest = cue.started();
        int signal = (int) cue.angle();
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (signal != InkCastAnimation.STOP && signal != InkCastAnimation.ACTIVATE) {
            captureSprintEntry(now);
        }
        MOTION.cue(cue.variant(), signal, mc.player.tickCount, cue.life(),
                cue.radius() / 16, ClientDataHolder.magicBulletCooldownMax());
        emitCameraKick(mc, cue.variant(), signal);
    }

    private static void emitCameraKick(Minecraft mc, int variant, int signal) {
        if (!mc.options.getCameraType().isFirstPerson() || mc.player == null) return;
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        if (signal == InkCastAnimation.BASIC) {
            int step = Math.floorMod(MOTION.combo(), 3);
            switch (step) {
                case 0 -> InkBannerCamera.kick(-0.12f, 0.08f, -0.10f, left, reduced);
                case 1 -> InkBannerCamera.kick(-0.11f, -0.10f, 0.12f, left, reduced);
                default -> InkBannerCamera.kick(-0.15f, 0.10f, -0.14f, left, reduced);
            }
            return;
        }
        if (signal == InkCastAnimation.ACTIVATE) {
            if (variant == 5) InkBannerCamera.kick(0.16f, 0.06f, -0.12f, left, reduced);
            else if (variant == 7) InkBannerCamera.kick(0.22f, -0.08f, 0.16f, left, reduced);
            return;
        }
        if (signal == InkCastAnimation.RELEASE || signal == InkCastAnimation.SELF) {
            switch (variant) {
                case 2 -> InkBannerCamera.kick(-0.22f, 0.10f, -0.16f, left, reduced);
                case 3 -> InkBannerCamera.kick(0.24f, 0.14f, -0.18f, left, reduced);
                case 4 -> InkBannerCamera.kick(-0.16f, signal == InkCastAnimation.SELF ? -0.12f : 0.10f, -0.12f, left, reduced);
                case 5 -> InkBannerCamera.kick(0.24f, -0.08f, 0.14f, left, reduced);
                case 6 -> InkBannerCamera.kick(-0.38f, 0.16f, -0.24f, left, reduced);
                case 7 -> InkBannerCamera.kick(0.32f, -0.12f, 0.22f, left, reduced);
                default -> {}
            }
        }
    }

    private static void captureSprintEntry(double now) {
        if (sprintWeight > 0.05) {
            sprintResidualPeak = Math.max(sprintResidualPeak, sprintWeight);
            sprintResidualStart = now;
        }
    }

    private static void updateSprintState(Minecraft mc, double now, boolean active) {
        boolean sprinting = !active && mc.player.isSprinting() && !mc.player.isCrouching() && !mc.player.isPassenger();
        if (!Double.isFinite(lastSprintClock)) {
            lastSprintClock = now;
            sprintWeight = sprinting ? 1.0 : 0.0;
            return;
        }
        double dt = Math.clamp(now - lastSprintClock, 0.0, 4.0);
        if (dt <= 1e-6) return;
        lastSprintClock = now;
        double rate = sprinting ? (1.0 / SPRINT_IN_TICKS) : (1.0 / SPRINT_OUT_TICKS);
        double target = sprinting ? 1.0 : 0.0;
        double step = rate * dt;
        if (sprintWeight < target) sprintWeight = Math.min(target, sprintWeight + step);
        else sprintWeight = Math.max(target, sprintWeight - step);
    }

    private static double sprintResidual(double now) {
        if (!Double.isFinite(sprintResidualStart) || sprintResidualPeak <= 1e-4) return 0.0;
        double age = now - sprintResidualStart;
        if (age < 0.0) return sprintResidualPeak;
        if (age >= SPRINT_RESIDUAL_TICKS) {
            sprintResidualStart = Double.NEGATIVE_INFINITY;
            sprintResidualPeak = 0.0;
            return 0.0;
        }
        double u = age / SPRINT_RESIDUAL_TICKS;
        double ease = 1.0 - u * u * (3.0 - 2.0 * u);
        return sprintResidualPeak * ease;
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !isFirstPersonRender(mc) || vanillaPose(mc)) return false;
        checkOwner(mc);
        float partial = event.getPartialTick();
        double now = mc.player.tickCount + partial;
        boolean active = MOTION.active(now);
        updateSprintState(mc, now, active);

        InkHandMotion.Pose rawPose = MOTION.pose(now);
        double effectiveSprint = active ? 0.0 : sprintWeight;
        double residual = active ? sprintResidual(now) : 0.0;
        InkHandMotion.Pose pose = InkHandMotion.applySprintOverlay(
                rawPose, effectiveSprint, residual,
                mc.player.walkAnimation.position(partial) * 0.6662,
                mc.player.walkAnimation.speed(partial),
                LobbyClient.reducedMotion());

        boolean mainLeft = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean showSupport = pose.palm().y > -1.14 && mc.player.getOffhandItem().isEmpty();
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (showSupport) event.setCanceled(true);
            return showSupport;
        }
        if (!event.getItemStack().is(ModItems.ZHENQI.get())) return false;

        WeaponMicroMotion.apply(event, .69, active || sprintWeight > 0.35);
        // Permanently hold vanilla equip so post-cast cooldown recovery never sinks/floats the banner up.
        event.holdEquipped();
        float equip = computeDrawEquip(now, drawStartTick, drawInitialDrop, active);

        PoseStack stack = event.getPoseStack();
        drawArm(event, mc, pose, false, mainLeft, equip);
        stack.pushPose();
        try {
            stack.mulPose(HandedView.weapon(InkHandRig.flag(pose, equip), mainLeft));
            ClientItemRenderer.submit(mc.player, event.getItemStack(), ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
        if (showSupport) drawArm(event, mc, pose, true, mainLeft, equip);

        double inspectProg = MOTION.inspectProgress(now);
        if (inspectProg > 0) {
            advanceInspectAudio(mc, inspectProg);
            boolean portalActive = ClientDataHolder.buffTicks(InkPortals.BUFF_PORTAL) > 0;
            boolean refractReady = ClientDataHolder.syncedCounter(InkPortals.BUFF_REFRACT_READY) > 0
                    || ClientDataHolder.buffTicks(InkPortals.BUFF_REFRACT_READY) > 0;
            AttackTrailRenderer.submit(event, HandedView.effects(
                    InkHandEffects.inspectGeometry(MOTION, now, equip, portalActive, refractReady,
                            LobbyClient.reducedMotion()), mainLeft));
        } else {
            inspectStage = 0;
            AttackTrailRenderer.submit(event, HandedView.effects(InkHandEffects.geometry(MOTION, now, equip), mainLeft));
        }
        event.setCanceled(true);
        return true;
    }

    private static void advanceInspectAudio(Minecraft mc, double inspectProg) {
        if (mc.level == null || mc.player == null) return;
        if (inspectProg >= 0.74 && inspectStage < 3) {
            inspectStage = 3;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("wood"),
                    net.minecraft.sounds.SoundSource.PLAYERS, .24f, 0.88f, false);
        } else if (inspectProg >= 0.50 && inspectStage < 2) {
            inspectStage = 2;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("wind"),
                    net.minecraft.sounds.SoundSource.PLAYERS, .22f, 1.22f, false);
        } else if (inspectProg >= 0.25 && inspectStage < 1) {
            inspectStage = 1;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    net.minecraft.sounds.SoundEvents.BOOK_PAGE_TURN,
                    net.minecraft.sounds.SoundSource.PLAYERS, .34f, 1.12f, false);
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("stone"),
                    net.minecraft.sounds.SoundSource.PLAYERS, .14f, 1.52f, false);
        }
    }

    private static void drawArm(HandRenderContext event, Minecraft mc, InkHandMotion.Pose pose,
                                boolean off, boolean mainLeft, float equip) {
        if (FirstPersonArmVisibility.hidePlayerArms()) return;
        boolean left = mainLeft != off;
        boolean slim = mc.player.getSkin().model() == PlayerModelType.SLIM;
        if (slim && slimArms == null) slimArms = NightDaggerArmModel.bake(true);
        if (!slim && wideArms == null) wideArms = NightDaggerArmModel.bake(false);
        String name = left ? "left" : "right";
        ModelPart arm = (slim ? slimArms : wideArms).getChild(name + "_arm");
        arm.getChild(name + "_sleeve").visible = mc.player.isModelPartShown(
                left ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
        PoseStack stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(HandedView.arm(InkHandRig.arm(pose, off, slim, equip), mainLeft));
            var texture = RenderTypes.entityTranslucent(mc.player.getSkin().body().texturePath());
            event.getSubmitNodeCollector().submitModelPart(arm, stack, texture,
                    event.getPackedLight(), OverlayTexture.NO_OVERLAY, null);
        } finally {
            stack.popPose();
        }
    }
}
