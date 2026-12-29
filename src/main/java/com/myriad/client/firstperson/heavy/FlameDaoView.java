package com.myriad.client.firstperson.heavy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.fenjue.FurnaceFeedback;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.MeleeStrokeTiming;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.NightDaggerArmModel;
import com.myriad.client.firstperson.heavy.FlameDaoMotion.Pose;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Action;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Snapshot;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.FlameSkillViewPayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.HitResult;
import org.joml.Matrix4f;

/**
 * Fenjue-only first-person & pose lifecycle coordinator ({@code lieyanjian}).
 *
 * <p>Preserves all legacy {@link FlameDaoMotion}/{@link FlameDaoRig}/{@link FlameDaoContact}
 * contracts while adding ADR 0009 sprint low-carry & sprint-to-action blend-in, draw-equip
 * suppression (preventing post-attack sinking), real-time decaying world camera feedback
 * ({@link FlameDaoCamera}), and full-kit F5 third-person + remote observer pose synchronization
 * via {@link FlameDaoPoseTracker}.
 */
public final class FlameDaoView {
    // Distinct low-drag battle sprint carry kept cleanly on the right-outer flank, wide clear of crosshair.
    public static final Pose SPRINT_POSE = new Pose(0.92, -0.66, -1.06, -34.0, -18.0, 40.0);
    private static final double DRAW_SETTLE_TICKS = 5.5;

    private static final FlameDaoContact CONTACT = new FlameDaoContact();
    private static final FlameDaoMotion MOTION = new FlameDaoMotion();
    private static final FlameSlashMotion SLASH = new FlameSlashMotion();
    private static final FlameStepMotion STEP = new FlameStepMotion();
    private static final FlameSkillMotion SKILL = new FlameSkillMotion();

    private static LocalPlayer owner;
    private static ClientLevel world;
    private static LocalPlayer equippedOwner;
    private static ClientLevel equippedWorld;
    private static int equippedSlot = -1;
    private static HumanoidArm equippedArm;
    private static double drawStartTick = Double.NEGATIVE_INFINITY;
    private static float drawInitialDrop = 0f;
    private static boolean inspectFlickPlayed;
    private static final ModelPart[] ARMS = new ModelPart[2];

    private FlameDaoView() {}

    /** True whenever local player is alive Fenjue holding Lieyanjian (both FP and F5 TP). */
    public static boolean isFenjueActor(Minecraft mc) {
        return mc != null && mc.player != null && mc.level != null
                && ClientDataHolder.modEnabled()
                && "fenjue".equals(ClientDataHolder.characterId())
                && mc.player.isAlive() && !mc.player.isSpectator()
                && !RespawnSpectatorView.isActive()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.player.getMainHandItem().is(ModItems.LIEYANJIAN.get());
    }

    private static boolean enabled(Minecraft mc) {
        return mc != null && mc.player != null && mc.level != null
                && FlameDaoRig.allowed(ClientDataHolder.modEnabled(),
                ClientDataHolder.characterId(),
                mc.player.isAlive() && !mc.player.isSpectator()
                        && !RespawnSpectatorView.isActive()
                        && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                        && mc.getCameraEntity() == mc.player
                        && mc.options.getCameraType().isFirstPerson(),
                mc.player.getMainHandItem().is(ModItems.LIEYANJIAN.get()));
    }

    private static boolean busy(Minecraft mc) {
        return mc.gui.screen() != null || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying())
                || ClientDataHolder.placementType() != 0
                || ClientDataHolder.isChanneling()
                || ClientDataHolder.buffTicks("g1_stun") > 0;
    }

    private static boolean hardBusy(Minecraft mc) {
        return mc.gui.screen() != null || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying());
    }

    private static void resetDrawState() {
        equippedOwner = null;
        equippedWorld = null;
        equippedSlot = -1;
        equippedArm = null;
        drawStartTick = Double.NEGATIVE_INFINITY;
        drawInitialDrop = 0f;
    }

    public static float computeDrawEquip(double now, double startTick, float initialDrop, boolean active) {
        if (active || !Double.isFinite(startTick) || initialDrop <= 1e-4f) return 0f;
        double u = Math.clamp((now - startTick) / DRAW_SETTLE_TICKS, 0.0, 1.0);
        if (u >= 1.0) return 0f;
        double ease = 1.0 - Math.pow(1.0 - u, 3.0);
        return (float) (initialDrop * (1.0 - ease));
    }

    private static void playInspectBeats(Minecraft mc, double progress) {
        if (progress <= 0) {
            inspectFlickPlayed = false;
            return;
        }
        if (progress >= 0.64 && !inspectFlickPlayed && mc.level != null && mc.player != null) {
            inspectFlickPlayed = true;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    ModSounds.FENJUE_SLASH_BLADE.get(), SoundSource.PLAYERS, .22f, .96f, false);
        }
    }

    public static void reset() {
        MOTION.reset();
        CONTACT.reset();
        SLASH.reset();
        STEP.reset();
        SKILL.reset();
        FlameDaoPoseTracker.reset();
        FlameDaoCamera.reset();
        resetDrawState();
        inspectFlickPlayed = false;
        owner = null;
        world = null;
    }

    public static void observeWorldVfx(AbilityVfxPayload p, LivingEntity actor) {
        FlameDaoPoseTracker.observeWorldVfx(p, actor);
    }

    public static void applyImpact(PoseStack stack) {
        FlameDaoCamera.applyToWorld(stack);
    }

    /** Works in both first-person and F5 third-person views (「试炉 · 刮锋引焰」). */
    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isFenjueActor(mc) || busy(mc) || mc.player.isSprinting()) return;
        checkOwner(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (SKILL.presenting(now) || SLASH.active(now) || STEP.active(now)) return;
        boolean startedFp = MOTION.inspect(now);
        boolean startedTp = FlameDaoPoseTracker.getOrCreate(mc.player.getId()).startInspect(now);
        if ((startedFp || startedTp) && mc.level != null) {
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    ModSounds.foley("fire"), SoundSource.PLAYERS, .30f, .92f, false);
        }
    }

    public static void receive(FlameSkillViewPayload cue) {
        var mc = Minecraft.getInstance();
        if (!isFenjueActor(mc) || hardBusy(mc)) return;
        checkOwner(mc);
        Action tracked = FlameDaoPoseTracker.receiveSkillPayload(cue, mc.player);
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        applyActionCameraKick(tracked, left, reduced);

        double now = mc.player.tickCount;
        double elapsed = Math.max(0, mc.level.getGameTime() - cue.started());
        var fallback = STEP.active(now) ? STEP.frame(now).pose()
                : SLASH.active(now) ? SLASH.frame(now).pose()
                : MOTION.sample(CONTACT.sample(now));
        if (SKILL.accept(cue, now, elapsed, fallback, ClientDataHolder.placementType() == 104)) {
            MOTION.reset();
            CONTACT.cancel();
            SLASH.interrupt();
            STEP.interrupt();
        }
    }

    public static void receive(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (!isFenjueActor(mc) || cue.owner() != mc.player.getId()) return;
        checkOwner(mc);
        double now = mc.player.tickCount;
        double elapsed = Math.max(0, mc.level.getGameTime() - cue.started());
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();

        if (FurnaceFeedback.contact(cue)) {
            if (cue.valid() && ClientPreferences.Option.FENJUE_HIT_STOP.on()) {
                boolean molten = cue.radius() > 1;
                CONTACT.confirm(cue.started(), mc.level.getGameTime(), now, molten);
                FlameDaoCamera.kick(molten ? 0.24f : 0.14f, molten ? -0.10f : -0.05f,
                        molten ? -0.22f : -0.12f, left, reduced);
            }
            return;
        }
        if (busy(mc)) return;

        Action tracked = FlameDaoPoseTracker.receiveOwnerVfx(cue, mc.player);
        applyActionCameraKick(tracked, left, reduced);

        var fallback = STEP.active(now) ? STEP.frame(now)
                : SLASH.active(now) ? SLASH.frame(now)
                : MOTION.frame(CONTACT.sample(now));
        if (STEP.accept(cue, now, elapsed, fallback)) {
            MOTION.reset();
            CONTACT.cancel();
            if (cue.kind() == AbilityVfxGeometry.CANCEL) SLASH.accept(cue, now, elapsed, fallback);
            else {
                SLASH.interrupt();
                SKILL.finishRecovery();
            }
            return;
        }
        if (SLASH.accept(cue, now, elapsed, fallback)) {
            MOTION.reset();
            CONTACT.cancel();
            STEP.interrupt();
            SKILL.finishRecovery();
        }
    }

    private static void checkOwner(Minecraft mc) {
        if (owner != mc.player || world != mc.level) {
            if (owner != null) {
                FlameDaoPoseTracker.clearOwner(owner.getId());
            }
            MOTION.reset();
            CONTACT.reset();
            SLASH.reset();
            STEP.reset();
            SKILL.reset();
            FlameDaoCamera.reset();
            resetDrawState();
            inspectFlickPlayed = false;
            owner = mc.player;
            world = mc.level;
        }
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isFenjueActor(mc) || hardBusy(mc)) {
            if (owner != null) reset();
            return;
        }
        checkOwner(mc);
        FlameDaoPoseTracker.syncLocal(mc.player);
        var track = FlameDaoPoseTracker.getOrCreate(mc.player.getId());
        CONTACT.rate(mc.player.tickCount, actionRate());
        updateGesture(mc.player.tickCount);
        SKILL.vertical(mc.player.tickCount, mc.player.getDeltaMovement().y);
        if (mc.player.isSprinting()) {
            MOTION.cancelInspect(mc.player.tickCount);
            track.cancelInspect(mc.player.tickCount);
        }
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.abort(mc.player.tickCount);
            FlameDaoCamera.reset();
        }
        if (busy(mc)) {
            MOTION.reset();
            CONTACT.cancel();
            SLASH.interrupt();
            STEP.interrupt();
        }
    }

    private static void updateGesture(double now) {
        if (ClientDataHolder.buffTicks("g1_stun") > 0 || ClientDataHolder.buffTicks("g1_silence") > 0) {
            SKILL.interrupt(now);
        } else {
            SKILL.aiming(ClientDataHolder.placementType() == 104, now);
        }
    }

    /**
     * Lowest-priority observer: fires in BOTH first-person and F5 third-person so basic combos
     * always animate in F5 while keeping consumed clicks/weak swings/mining ignored.
     */
    public static void onAttack(AttackInput event) {
        var mc = Minecraft.getInstance();
        if (!event.isAttack() || event.isCanceled() || !event.shouldSwingHand()
                || !isFenjueActor(mc) || busy(mc)
                || mc.player.getAttackStrengthScale(.5f) < 1) {
            return;
        }
        if (!event.isMeleeAssist() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            return;
        }
        checkOwner(mc);
        if (SKILL.active(mc.player.tickCount) || SLASH.active(mc.player.tickCount) || STEP.active(mc.player.tickCount)) {
            return;
        }
        double now = mc.player.tickCount;
        updateGesture(now);
        if (MOTION.started() == now) return;

        double delay = mc.player.getCurrentItemAttackStrengthDelay();
        if (SKILL.recovering(now)) {
            MOTION.attack(now, delay, SKILL.frame(now));
            SKILL.finishRecovery();
        } else {
            double prior = CONTACT.sample(now - MeleeStrokeTiming.ENTRY_SAMPLE);
            MOTION.attack(now, delay, CONTACT.sample(now), prior);
        }
        CONTACT.begin(now, mc.level.getGameTime());
        CONTACT.rate(now, actionRate());

        Action combo = FlameDaoPoseTracker.getOrCreate(mc.player.getId()).triggerBasic(now, delay);
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        int heat = ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY);
        float mult = heat == FurnaceHeat.STATE_OVERHEAT ? 1.25f
                : (heat != FurnaceHeat.STATE_NORMAL ? 1.10f : 1.0f);
        switch (combo) {
            case BASIC_1 -> FlameDaoCamera.kick(0.18f * mult, -0.09f * mult, -0.16f * mult, left, reduced);
            case BASIC_2 -> FlameDaoCamera.kick(-0.14f * mult, 0.10f * mult, 0.18f * mult, left, reduced);
            case BASIC_3 -> FlameDaoCamera.kick(0.22f * mult, -0.08f * mult, -0.22f * mult, left, reduced);
            default -> {}
        }
    }

    private static double actionRate() {
        int percent = ClientDataHolder.syncedCounter("g1_keheng_rate");
        return percent > 0 ? Math.min(1, percent / 100d) : 1;
    }

    public static boolean currentCutConfirmed() {
        return CONTACT.confirmed();
    }

    /** Applies smooth sprint low-carry (idle sprint) or sprint-to-action blend-in residual in FP Pose space. */
    public static Pose applySprintCarry(Pose base, Snapshot snap, boolean active, boolean reduced) {
        if (snap == null) return base;
        double w = active ? snap.sprintEntryResidual() : FlameDaoPoseTracker.smooth(snap.sprintWeight());
        if (w <= 1e-4) return base;
        double phase = reduced ? 0.0 : snap.walkPos() * 0.6662;
        double speed = reduced ? 0.0 : Math.min(1.0, snap.walkSpeed());
        double bobX = Math.sin(phase) * 0.045 * speed;
        double bobY = -Math.abs(Math.cos(phase)) * 0.055 * speed;
        double bobZ = Math.cos(phase) * 0.024 * speed;
        double bobRoll = Math.sin(phase) * 3.8 * speed;
        Pose target = new Pose(
                SPRINT_POSE.x() + bobX,
                SPRINT_POSE.y() + bobY,
                SPRINT_POSE.z() + bobZ,
                SPRINT_POSE.pitch() + Math.cos(phase * 2.0) * 1.6 * speed,
                SPRINT_POSE.yaw() + Math.sin(phase) * 2.4 * speed,
                SPRINT_POSE.roll() + bobRoll);
        return mixPose(base, target, w);
    }

    private static Pose applyHeatBreath(Pose base, Snapshot snap, boolean active, boolean reduced) {
        if (active || reduced || snap == null) return base;
        double heat = snap.overheatWeight();
        double breath = Math.sin(snap.clockTicks() * 0.105);
        double amp = 1.0 + 0.55 * heat;
        return new Pose(
                base.x() + 0.008 * breath * amp + 0.014 * heat,
                base.y() + 0.016 * breath * amp - 0.022 * heat,
                base.z() - 0.012 * heat,
                base.pitch() - 1.2 * heat + 0.5 * breath,
                base.yaw() + 0.4 * breath,
                base.roll() + 1.4 * heat + 0.7 * breath);
    }

    private static Pose mixPose(Pose a, Pose b, double u) {
        double t = Math.clamp(u, 0.0, 1.0);
        return new Pose(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t,
                a.pitch() + (b.pitch() - a.pitch()) * t,
                a.yaw() + (b.yaw() - a.yaw()) * t,
                a.roll() + (b.roll() - a.roll()) * t);
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!enabled(mc)) {
            if (!isFenjueActor(mc) && owner != null) reset();
            return false;
        }
        if (event.isCanceled()) return false;
        if (hardBusy(mc)) {
            reset();
            return false;
        }
        checkOwner(mc);
        double now = mc.player.tickCount + event.getPartialTick();
        updateGesture(now);

        Snapshot snap = FlameDaoPoseTracker.sample(mc.player, event.getPartialTick());
        boolean reduced = LobbyClient.reducedMotion();

        if (SKILL.presenting(now)) {
            if (event.getHand() == InteractionHand.OFF_HAND) {
                if (!mc.player.getOffhandItem().isEmpty()) return false;
                event.setCanceled(true);
                return true;
            }
            if (!event.getItemStack().is(ModItems.LIEYANJIAN.get())) return false;
            event.holdEquipped();
            WeaponMicroMotion.apply(event, .45, true);
            var frame = SKILL.frame(now);
            renderSkill(event, frame, snap, now, reduced);
            event.setCanceled(true);
            return true;
        }
        if (busy(mc) && ClientDataHolder.buffTicks("g1_stun") <= 0) return false;
        // Real offhand maps/items retain their own renderer; never duplicate or hide that hand.
        if (event.getHand() != InteractionHand.MAIN_HAND || !event.getItemStack().is(ModItems.LIEYANJIAN.get())) {
            return false;
        }

        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean slim = mc.player.getSkin().model() == PlayerModelType.SLIM;
        boolean slash = SLASH.active(now);
        boolean step = STEP.active(now);
        double weaponTime = CONTACT.sample(now);
        var frame = step ? STEP.frame(now) : slash ? SLASH.frame(now) : MOTION.frame(weaponTime);
        boolean inspecting = !step && !slash && MOTION.inspecting(weaponTime);
        boolean active = step || slash || frame.cut() >= 0 || inspecting;

        // Permanently suppress vanilla melee-cooldown re-equip drop; only ease on real slot/arm/world switch.
        float rawEquip = event.getEquipProgress();
        event.holdEquipped();
        int slot = mc.player.getInventory().getSelectedSlot();
        HumanoidArm arm = mc.player.getMainArm();
        if (equippedOwner != mc.player || equippedWorld != mc.level || equippedSlot != slot || equippedArm != arm) {
            equippedOwner = mc.player;
            equippedWorld = mc.level;
            equippedSlot = slot;
            equippedArm = arm;
            if (!active && rawEquip > 0.01f) {
                drawStartTick = now;
                drawInitialDrop = Math.clamp(rawEquip, 0f, 1f);
            } else {
                drawStartTick = Double.NEGATIVE_INFINITY;
                drawInitialDrop = 0f;
            }
        }
        if (active) {
            drawStartTick = Double.NEGATIVE_INFINITY;
            drawInitialDrop = 0f;
        }
        float equip = computeDrawEquip(now, drawStartTick, drawInitialDrop, active);

        WeaponMicroMotion.apply(event, active ? 0.22 : 0.48, active);

        Pose renderedPose = applyHeatBreath(frame.pose(), snap, active || snap.sprintWeight() > 0.05, reduced);
        renderedPose = applySprintCarry(renderedPose, snap, active, reduced);
        var renderedFrame = renderedPose.equals(frame.pose())
                ? frame
                : new FlameDaoMotion.Frame(renderedPose, frame.before(), frame.after(),
                        frame.progress(), frame.cut(),
                        frame.entryRight(), frame.entryLeft(), frame.anchorRight(), frame.anchorLeft());

        arm(event, FlameDaoRig.hand(renderedPose, equip, left), slim, left);
        double extraRoll = inspecting ? MOTION.inspectRoll(weaponTime) : 0;
        double inspectProg = inspecting ? MOTION.inspectProgress(weaponTime) : 0;
        playInspectBeats(mc, inspectProg);
        var bladeTransform = FlameDaoRig.wrist(renderedPose, equip, left)
                .mul(FlameDaoRig.blade(renderedFrame, left, extraRoll));
        blade(event, bladeTransform, now, inspectProg);
        if (step) {
            AttackTrailRenderer.submit(event, FlameStepTrail.mesh(STEP, now, left, equip));
        } else if (!slash && ClientPreferences.Option.FENJUE_TRAIL.on()) {
            AttackTrailRenderer.submit(event, FlameBasicTrail.mesh(MOTION, weaponTime, left, equip));
        }
        event.setCanceled(true);
        return true;
    }

    private static void blade(HandRenderContext event, Matrix4f transform, double now) {
        blade(event, transform, now, 0);
    }

    private static void blade(HandRenderContext event, Matrix4f transform, double now, double inspectProgress) {
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(transform);
            ClientItemRenderer.submit(Minecraft.getInstance().player, event.getItemStack(),
                    ItemDisplayContext.NONE, stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
        int state = ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY);
        AttackTrailRenderer.submit(event, FlameDaoHeat.mesh(transform, state, now));
        if (inspectProgress > 0) {
            AttackTrailRenderer.submit(event, FlameDaoHeat.inspectMesh(transform, state, inspectProgress, now,
                    LobbyClient.reducedMotion()));
        }
    }

    private static void renderSkill(HandRenderContext event, FlameSkillMotion.Frame f,
                                    Snapshot snap, double now, boolean reduced) {
        var mc = Minecraft.getInstance();
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean slim = mc.player.getSkin().model() == PlayerModelType.SLIM;
        Pose blendedMain = applySprintCarry(f.main(), snap, true, reduced);
        FlameSkillMotion.Frame blended = blendedMain.equals(f.main())
                ? f
                : new FlameSkillMotion.Frame(blendedMain, f.off(), f.showOff(), f.showBlade(),
                        f.action(), f.progress(), f.bladeGesture(), f.supportGrip());
        arm(event, FlameDaoRig.hand(blended.main(), 0, left), slim, left);
        if (blended.showBlade()) {
            blade(event, FlameSkillRig.main(blended, left).mul(FlameSkillRig.blade(blended, left)), now);
        }
        if (blended.showOff() && mc.player.getOffhandItem().isEmpty()) {
            arm(event, FlameSkillRig.off(blended, left), slim, !left);
        }
        AttackTrailRenderer.submit(event, FlameSkillHandVfx.build(blended, now, left));
    }

    private static void arm(HandRenderContext event, Matrix4f hand, boolean slim, boolean left) {
        if (FirstPersonArmVisibility.hidePlayerArms()) return;
        var mc = Minecraft.getInstance();
        int index = slim ? 1 : 0;
        if (ARMS[index] == null) ARMS[index] = NightDaggerArmModel.bake(slim);
        var model = ARMS[index].getChild(left ? "left_arm" : "right_arm");
        model.resetPose();
        model.setPos(0, 0, 0);
        model.setRotation(0, 0, 0);
        model.visible = true;
        model.getChild(left ? "left_sleeve" : "right_sleeve").visible = mc.player.isModelPartShown(
                left ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(new Matrix4f(hand).mul(FlameDaoRig.arm(slim, left)));
            event.getSubmitNodeCollector().submitModelPart(model, stack,
                    RenderTypes.entityTranslucent(mc.player.getSkin().body().texturePath()),
                    event.getPackedLight(), OverlayTexture.NO_OVERLAY, null);
        } finally {
            stack.popPose();
        }
    }

    private static void applyActionCameraKick(Action action, boolean left, boolean reduced) {
        switch (action) {
            case Q_SLASH -> FlameDaoCamera.kick(0.32f, -0.14f, -0.28f, left, reduced);
            case W_DASH -> FlameDaoCamera.kick(0.24f, 0.08f, -0.18f, left, reduced);
            case W_SLASH -> FlameDaoCamera.kick(-0.34f, -0.12f, 0.30f, left, reduced);
            case EA_CAST -> FlameDaoCamera.kick(0.20f, 0.24f, -0.14f, left, reduced);
            case EB_CHARGE -> FlameDaoCamera.kick(-0.10f, 0.08f, 0.08f, left, reduced);
            case EB_ERUPT -> FlameDaoCamera.kick(0.42f, -0.26f, -0.32f, left, reduced);
            case RA_LEAP -> FlameDaoCamera.kick(-0.18f, -0.28f, 0.14f, left, reduced);
            case RA_LAND -> FlameDaoCamera.kick(0.58f, 0.32f, -0.24f, left, reduced);
            case RB_ARMOR -> FlameDaoCamera.kick(-0.34f, -0.24f, 0.28f, left, reduced);
            default -> {}
        }
    }
}
