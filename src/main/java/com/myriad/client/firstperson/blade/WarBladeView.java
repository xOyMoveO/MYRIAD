package com.myriad.client.firstperson.blade;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.skills.chixiao.ChixiaoAudio;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Snapshot;
import com.myriad.client.firstperson.hand.WarBladeValorGeometry;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.HitFeedbackPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.HitResult;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * ADR 0009 armless first-person & lifecycle coordinator for Chixiao (破军·赤霄 / {@code chixiao_blade}).
 *
 * <p>Synthesizes a single read-only {@link Snapshot} per frame shared by the heavy war-dao matrix,
 * segmented spine Valor inlay geometry, copper-crimson swept blade light, lock-by-lock inspect
 * foley, and real-time decaying world camera feedback ({@link WarBladeCamera}).
 */
public final class WarBladeView {
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static int inspectLockSound;
    private static double lastBasicSwingStart = Double.NaN;
    private static LocalPlayer equippedOwner;
    private static ClientLevel equippedWorld;
    private static int equippedSlot = -1;
    private static HumanoidArm equippedArm;
    private static double drawStartTick = Double.NEGATIVE_INFINITY;
    private static float drawInitialDrop = 0f;
    private static final double DRAW_SETTLE_TICKS = 5.5;

    private WarBladeView() {}

    public static boolean isChixiaoActor(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || !mc.player.isAlive() || mc.player.isSpectator()
                || RespawnSpectatorView.isActive()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            return false;
        }
        return "chixiao".equalsIgnoreCase(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.CHIXIAO_BLADE.get());
    }

    public static boolean isChixiaoFirstPerson(Minecraft mc) {
        return isChixiaoActor(mc)
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson()
                && mc.gui.screen() == null
                && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    private static void attach(Minecraft mc) {
        if (owner == mc.player && world == mc.level) return;
        if (owner != null && (world != mc.level || owner != mc.player)) {
            WarBladePoseTracker.clearOwner(owner.getId());
        }
        owner = mc.player;
        world = mc.level;
        inspectLockSound = 0;
        lastBasicSwingStart = Double.NaN;
        WarBladeCamera.reset();
    }

    public static void reset() {
        WarBladePoseTracker.reset();
        WarBladeCamera.reset();
        owner = null;
        world = null;
        inspectLockSound = 0;
        lastBasicSwingStart = Double.NaN;
        resetDrawState();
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

    public static void clearOwner(int entityId) {
        WarBladePoseTracker.clearOwner(entityId);
        if (owner != null && owner.getId() == entityId) {
            owner = null;
            world = null;
            inspectLockSound = 0;
            lastBasicSwingStart = Double.NaN;
            resetDrawState();
            WarBladeCamera.reset();
        }
    }

    public static void cancelSkill(AbilityVfxPayload p) {
        if (owner != null && p.owner() == owner.getId()) {
            WarBladePoseTracker.cancelSkill(owner.getId(), p.variant(), owner.tickCount);
        }
    }

    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        WarBladePoseTracker.receivePose(p, actor);
    }

    public static void observeWorldVfx(AbilityVfxPayload p, LivingEntity actor) {
        WarBladePoseTracker.observeWorldVfx(p, actor);
    }

    public static void receiveLegacyCue(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (!isChixiaoActor(mc) || cue.owner() != mc.player.getId()) return;
        attach(mc);
        Action triggered = WarBladePoseTracker.receiveLegacyCue(cue, owner);
        if (triggered != Action.NONE) {
            applyActionCameraKick(triggered, owner.getMainArm() == HumanoidArm.LEFT, LobbyClient.reducedMotion());
        }
    }

    /** Input-layer observer: fires in BOTH first-person and F5 third-person so TP basic swings always animate. */
    public static void onAttack(AttackInput event) {
        var mc = Minecraft.getInstance();
        if (event == null || !event.isAttack() || event.isCanceled() || !event.shouldSwingHand()
                || !isChixiaoActor(mc) || mc.getCameraEntity() != mc.player
                || mc.player.getAttackStrengthScale(0.5f) < 1f) {
            return;
        }
        if (!event.isMeleeAssist() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            return;
        }
        onAttack(mc);
    }

    public static void onAttack(Minecraft mc) {
        if (!isChixiaoActor(mc) || mc.gui.screen() != null || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying())) {
            return;
        }
        attach(mc);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = WarBladePoseTracker.getOrCreate(owner.getId());
        Action combo = track.triggerBasic(now, owner.getCurrentItemAttackStrengthDelay());
        lastBasicSwingStart = now;
        owner.playSound(ModSounds.COMBAT_SWING.get(), ChixiaoAudio.SWING_VOLUME, ChixiaoAudio.SWING_PITCH);
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        boolean warGod = ClientDataHolder.buffTicks(ChixiaoValor.BUFF_UB_FORM) > 0;
        float mult = warGod ? 1.25f : 1.0f;
        switch (combo) {
            case BASIC_1 -> WarBladeCamera.kick(0.20f * mult, -0.10f * mult, -0.18f * mult, left, LobbyClient.reducedMotion());
            case BASIC_2 -> WarBladeCamera.kick(-0.14f * mult, 0.12f * mult, 0.20f * mult, left, LobbyClient.reducedMotion());
            case BASIC_3 -> WarBladeCamera.kick(0.24f * mult, -0.14f * mult, -0.26f * mult, left, LobbyClient.reducedMotion());
            default -> {}
        }
    }

    /** Verified direct melee hit receipt -> triggers single-stroke visual hit-stop & subtle impact kick. */
    public static void onHitFeedback(HitFeedbackPayload hit) {
        var mc = Minecraft.getInstance();
        if (hit == null || !isChixiaoActor(mc) || mc.level == null) return;
        if (hit.strength() != HitFeedbackPayload.Strength.DIRECT) return;
        attach(mc);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = WarBladePoseTracker.getOrCreate(owner.getId());
        if (track.receiveBasicContact(now, mc.level.getGameTime())) {
            boolean left = owner.getMainArm() == HumanoidArm.LEFT;
            boolean heavy = hit.critical() || ClientDataHolder.buffTicks(ChixiaoValor.BUFF_UB_FORM) > 0;
            WarBladeCamera.kick(heavy ? 0.22f : 0.14f, 0f, heavy ? -0.18f : -0.10f,
                    left, LobbyClient.reducedMotion());
        }
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isChixiaoActor(mc)) {
            if (owner != null) clearOwner(owner.getId());
            return;
        }
        attach(mc);
        WarBladePoseTracker.syncLocal(owner);
        var track = WarBladePoseTracker.getOrCreate(owner.getId());
        if (owner.isSprinting()) {
            track.cancelInspect(owner.tickCount);
        }
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.abort(owner.tickCount);
            WarBladeCamera.reset();
        }
    }

    /** Works in both first-person and F5 third-person views (read-only 「点兵 · 逐格燃势」). */
    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isChixiaoActor(mc) || mc.gui.screen() != null || mc.player.isSprinting()
                || mc.player.isUsingItem() || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType() != 0 || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return;
        }
        attach(mc);
        WarBladePoseTracker.syncLocal(owner);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = WarBladePoseTracker.getOrCreate(owner.getId());
        if (track.startInspect(now) && mc.level != null) {
            inspectLockSound = 0;
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    ModSounds.foley("blade"), SoundSource.PLAYERS, 0.32f, 0.82f, false);
        }
    }

    public static void applyImpact(PoseStack stack) {
        WarBladeCamera.applyToWorld(stack);
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!isChixiaoFirstPerson(mc) || event.isCanceled()) return false;
        if (event.getHand() != InteractionHand.MAIN_HAND
                || !event.getItemStack().is(ModItems.CHIXIAO_BLADE.get())) {
            return false;
        }
        attach(mc);
        WarBladePoseTracker.syncLocal(owner);

        double now = owner.tickCount + event.getPartialTick();
        boolean stunned = ClientDataHolder.buffTicks("g1_stun") > 0;
        var track = WarBladePoseTracker.getOrCreate(owner.getId());
        Snapshot snap = track.sample(now, owner.isSprinting(), stunned);
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();

        // ADR 0009: suppress vanilla melee-cooldown re-equip lowering permanently on the held war-dao;
        // only inherit vanilla equip height once on an actual slot/arm/world switch, never after attacks.
        float rawEquip = event.getEquipProgress();
        event.holdEquipped();
        int slot = owner.getInventory().getSelectedSlot();
        HumanoidArm arm = owner.getMainArm();
        if (equippedOwner != owner || equippedWorld != mc.level || equippedSlot != slot || equippedArm != arm) {
            equippedOwner = owner;
            equippedWorld = mc.level;
            equippedSlot = slot;
            equippedArm = arm;
            if (!snap.active() && rawEquip > 0.01f) {
                drawStartTick = now;
                drawInitialDrop = Math.clamp(rawEquip, 0f, 1f);
            } else {
                drawStartTick = Double.NEGATIVE_INFINITY;
                drawInitialDrop = 0f;
            }
        }
        if (snap.active()) {
            drawStartTick = Double.NEGATIVE_INFINITY;
            drawInitialDrop = 0f;
        }
        float equip = computeDrawEquip(now, drawStartTick, drawInitialDrop, snap.active());

        WeaponMicroMotion.apply(event, 0.48 * snap.microWeight(), snap.active());

        Matrix4f item = WarBladeKinematics.modelMatrix(snap, left, equip, reduced);

        PoseStack stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(item);
            ClientItemRenderer.submit(owner, event.getItemStack(), ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }

        // 1. Spine Valor segmented inlays & 「点兵 · 逐格燃势」 lock ignition foley
        int valor = ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR);
        double inspectProg = snap.inspectProgress();
        if (inspectProg >= 0.0) {
            int lockStage = inspectProg >= 0.56 ? 4 : inspectProg >= 0.43 ? 3
                    : inspectProg >= 0.30 ? 2 : inspectProg >= 0.17 ? 1 : 0;
            if (lockStage > inspectLockSound && mc.level != null) {
                inspectLockSound = lockStage;
                mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                        ModSounds.foley("blade"), SoundSource.PLAYERS,
                        lockStage == 4 ? 0.24f : 0.16f, 0.92f + lockStage * 0.14f, false);
            }
            AttackTrailRenderer.submit(event, WarBladeValorGeometry.inspectMesh(item, valor, inspectProg, now, reduced));
        } else {
            inspectLockSound = 0;
            AttackTrailRenderer.submit(event, WarBladeValorGeometry.mesh(item, valor, now, reduced));
        }

        // 2. Copper-crimson swept blade light on basic swings & heavy cleave releases
        if (snap.action().basic && Double.isFinite(lastBasicSwingStart)) {
            double sweepLen = snap.warGod() ? 4.4 : 3.8;
            AttackTrailRenderer.submit(event, MeleeBladeLight.swept(
                    now, lastBasicSwingStart, 0.52, sweepLen,
                    MeleeBladeLight.COPPER,
                    new Vector3f(0f, WarBladeKinematics.BLADE_BASE_Y, 0f),
                    new Vector3f(0f, WarBladeKinematics.BLADE_TIP_Y, 0f),
                    at -> sampleHistoricalMatrix(snap, at - now, left, equip, reduced)));
        }

        event.setCanceled(true);
        return true;
    }

    private static Matrix4f sampleHistoricalMatrix(Snapshot current, double dt,
                                                   boolean left, float equip, boolean reduced) {
        double age = Math.max(0.0, current.actionAge() + dt);
        double dur = Math.max(1.0, current.action().duration);
        double prog = Math.clamp(age / dur, 0.0, 1.0);
        Snapshot historical = new Snapshot(
                current.action(), prog, age,
                current.previousAction(), current.previousProgress(), current.blendAlpha(),
                current.sprintWeight(), current.warGodWeight(), current.valorSegments(), current.leapProgress(),
                0.0, current.microWeight(),
                -1.0, 0.0, 1.0,
                current.walkPos(), current.walkSpeed(),
                current.clockTicks() + dt, current.unscaledTicks() + dt);
        return WarBladeKinematics.modelMatrix(historical, left, equip, reduced);
    }

    private static void applyActionCameraKick(Action action, boolean left, boolean reduced) {
        switch (action) {
            case Q_CLEAVE -> WarBladeCamera.kick(0.46f, -0.14f, -0.34f, left, reduced);
            case W_DASH -> WarBladeCamera.kick(0.26f, 0.08f, -0.18f, left, reduced);
            case W_STOMP -> WarBladeCamera.kick(0.44f, 0f, 0.24f, left, reduced);
            case EA_BRACE -> WarBladeCamera.kick(-0.14f, 0.12f, 0.18f, left, reduced);
            case EA_COUNTER -> WarBladeCamera.kick(0.32f, 0.28f, 0.44f, left, reduced);
            case EB_WAVE -> WarBladeCamera.kick(0.28f, -0.22f, -0.38f, left, reduced);
            case RA_LAND -> WarBladeCamera.kick(0.64f, 0f, -0.36f, left, reduced);
            case RB_ROAR -> WarBladeCamera.kick(-0.46f, 0f, 0.34f, left, reduced);
            default -> {}
        }
    }
}
