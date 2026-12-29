package com.myriad.client.firstperson.blade;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.blade.JadeSwordKinematics.CameraFeedback;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Action;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * ADR 0009 armless first-person renderer for Lingyuan (御剑宗师·凌渊) wielding {@code lingyuan_sword}.
 *
 * <p>Synthesizes one read-only {@link Snapshot} per frame shared by the weapon transform,
 * silver-jade swept blade light, cloud-guard jade core resonance glow, mechanism-linked inspect
 * audio cues, and real-time decaying world camera feedback (capped {@code <= 0.70 deg},
 * tunable via {@code -Dmyriad.lingyuanCameraStrength=0..1}).
 */
public final class JadeSwordView {
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static int inspectSoundStage;

    // One-shot weapon-equip lift tracking (only on genuine slot/arm/world switch, never on melee cooldown reset).
    private static Object equippedOwner, equippedWorld;
    private static int equippedSlot = -1;
    private static HumanoidArm equippedArm;
    private static double drawStartTick = Double.NEGATIVE_INFINITY;
    private static float drawInitialDrop;
    public static final double DRAW_LIFT_TICKS = 4.5;

    // Real-time decaying camera feedback (independent of hit-stop time warp).
    private static float camPitch, camYaw, camRoll;
    private static long lastCamNanos;

    private JadeSwordView() {}

    /** Camera-type-agnostic actor eligibility so toggling third-person never clears the tracker. */
    public static boolean isLingyuanActor(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || !mc.player.isAlive() || mc.player.isSpectator()
                || RespawnSpectatorView.isActive()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            return false;
        }
        return "lingyuan".equalsIgnoreCase(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.LINGYUAN_SWORD.get());
    }

    /** First-person render eligibility (extends actor check with first-person camera and UI checks). */
    public static boolean isLingyuanLocal(Minecraft mc) {
        return isLingyuanActor(mc)
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson()
                && mc.gui.screen() == null
                && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    private static void attach(Minecraft mc) {
        if (owner == mc.player && world == mc.level) return;
        if (owner != null && (world != mc.level || owner != mc.player)) {
            JadeSwordPoseTracker.clearOwner(owner.getId());
        }
        owner = mc.player;
        world = mc.level;
        inspectSoundStage = 0;
        camPitch = camYaw = camRoll = 0f;
        lastCamNanos = 0L;
    }

    public static void reset() {
        JadeSwordPoseTracker.reset();
        owner = null;
        world = null;
        equippedOwner = null;
        equippedWorld = null;
        equippedSlot = -1;
        equippedArm = null;
        drawStartTick = Double.NEGATIVE_INFINITY;
        drawInitialDrop = 0f;
        inspectSoundStage = 0;
        camPitch = camYaw = camRoll = 0f;
        lastCamNanos = 0L;
    }

    public static void clearOwner(int entityId) {
        JadeSwordPoseTracker.clearOwner(entityId);
        if (owner != null && owner.getId() == entityId) {
            owner = null;
            world = null;
            equippedOwner = null;
            equippedWorld = null;
            equippedSlot = -1;
            equippedArm = null;
            drawStartTick = Double.NEGATIVE_INFINITY;
            drawInitialDrop = 0f;
            inspectSoundStage = 0;
            camPitch = camYaw = camRoll = 0f;
        }
    }

    public static void cancelSkill(AbilityVfxPayload p) {
        if (owner != null && p.owner() == owner.getId()) {
            JadeSwordPoseTracker.cancelSkill(owner.getId(), p.variant(), owner.tickCount);
        }
    }

    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        JadeSwordPoseTracker.receivePose(p, actor);
    }

    public static void receiveLegacyCue(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || cue.owner() != mc.player.getId()) return;
        if (!mc.player.getMainHandItem().is(ModItems.LINGYUAN_SWORD.get())) return;
        JadeSwordPoseTracker.receiveLegacyCue(cue, mc.player);
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isLingyuanActor(mc)) {
            if (owner != null) {
                clearOwner(owner.getId());
            }
            return;
        }
        attach(mc);
        JadeSwordPoseTracker.syncLocal(owner);
        var track = JadeSwordPoseTracker.getOrCreate(owner.getId());
        if (owner.isSprinting()) {
            track.cancelInspect(owner.tickCount);
        }
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.clear();
            camPitch = camYaw = camRoll = 0f;
        }
    }

    public static void attack(Minecraft mc) {
        if (!isLingyuanActor(mc)) return;
        attach(mc);
        JadeSwordPoseTracker.syncLocal(owner);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = JadeSwordPoseTracker.getOrCreate(owner.getId());
        track.triggerLocalBasic(now, owner.getCurrentItemAttackStrengthDelay());
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isLingyuanLocal(mc) || mc.player.isSprinting() || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType() != 0 || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return;
        }
        attach(mc);
        JadeSwordPoseTracker.syncLocal(owner);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = JadeSwordPoseTracker.getOrCreate(owner.getId());
        if (track.startInspect(now) && mc.level != null) {
            inspectSoundStage = 0;
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    ModSounds.foley("blade"), SoundSource.PLAYERS, 0.28f, 1.24f, false);
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !isLingyuanLocal(mc)) return false;
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (mc.player.getOffhandItem().isEmpty()) {
                event.setCanceled(true);
                return true;
            }
            return false;
        }
        if (!event.getItemStack().is(ModItems.LINGYUAN_SWORD.get())) return false;

        attach(mc);
        float partial = event.getPartialTick();
        double now = owner.tickCount + partial;
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();

        Snapshot snap = JadeSwordPoseTracker.sampleActor(owner, partial);
        var track = JadeSwordPoseTracker.getOrCreate(owner.getId());

        // ADR 0009: suppress vanilla melee-cooldown re-equip lowering permanently on the held sword;
        // only inherit vanilla equip height once on an actual slot/arm/world switch, never on attack cooldown reset.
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
        float drawEquip = computeDrawEquip(now, drawStartTick, drawInitialDrop, snap.active());

        // ADR 0009 stage 4: attenuated micro-motion.
        WeaponMicroMotion.apply(event, 0.68 * snap.microWeight(), snap.active());

        JadeSwordKinematics.Pose pose = JadeSwordKinematics.samplePose(snap, now, reduced);
        Matrix4f sword = JadeSwordKinematics.modelMatrix(pose, left, drawEquip, snap.active());

        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(sword);
            ClientItemRenderer.submit(owner, event.getItemStack(), ItemDisplayContext.NONE, stack,
                    event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }

        // Update real-time decaying world camera feedback.
        updateCameraFeedback(JadeSwordKinematics.cameraFeedback(snap, left, reduced));

        // Swept blade trail during combat slashes / Q / R-B chop / inspect orbit.
        submitTrails(event, track, snap, now, left, drawEquip, reduced);

        // Mechanism-linked cloud-guard jade core & blade spine luminescence.
        submitResonanceLight(event, snap, sword, now, reduced);

        // Multi-stage inspect audio cues (orbit shimmer + scouting flick + snap catch).
        tickInspectAudio(mc, snap);

        event.setCanceled(true);
        return true;
    }

    private static void submitTrails(HandRenderContext event, JadeSwordPoseTracker.Track track,
                                     Snapshot snap, double now, boolean left, float equip, boolean reduced) {
        if (reduced) return;

        // Basic combo & R-B chop / Q dash swept blade ribbon.
        if (snap.action() != Action.NONE && Double.isFinite(snap.actionStart())) {
            boolean showTrail = snap.action().basic
                    || snap.action() == Action.RB_CHOP
                    || snap.action() == Action.Q_DASH
                    || snap.action() == Action.RA_CONVERGE;
            if (showTrail) {
                double trailLen = snap.action() == Action.RB_CHOP ? 3.2
                        : snap.action() == Action.BASIC_3 ? 2.8 : 2.35;
                AttackTrailRenderer.submit(event, MeleeBladeLight.swept(
                        now, snap.actionStart(), 0.30, trailLen,
                        MeleeBladeLight.SILVER,
                        new Vector3f(0f, 0.28f, 0f),
                        new Vector3f(0f, 1.20625f, 0f),
                        at -> {
                            Snapshot sAt = track.snapshot(at, snap.walkPos(), snap.walkSpeed());
                            return JadeSwordKinematics.modelMatrix(
                                    JadeSwordKinematics.samplePose(sAt, at, false), left, equip, sAt.active());
                        }));
            }
        }

        // Telekinetic inspect orbit ribbon.
        if (snap.inspectProgress() >= 0.14 && snap.inspectProgress() <= 0.90 && Double.isFinite(snap.inspectStart())) {
            double anchorStart = snap.inspectStart() + 10.0;
            double trailAge = Math.max(0.0, now - anchorStart);
            AttackTrailRenderer.submit(event, MeleeBladeLight.swept(
                    now, anchorStart, 0.26,
                    Math.max(3.5, Math.min(trailAge + 0.5, 16.0)),
                    MeleeBladeLight.SILVER,
                    new Vector3f(0f, 0.42f, 0f),
                    new Vector3f(0f, 1.20625f, 0f),
                    at -> {
                        Snapshot sAt = track.snapshot(at, snap.walkPos(), snap.walkSpeed());
                        return JadeSwordKinematics.modelMatrix(
                                JadeSwordKinematics.samplePose(sAt, at, false), left, equip, sAt.active());
                    }));
        }
    }

    private static void submitResonanceLight(HandRenderContext event, Snapshot snap, Matrix4f sword,
                                             double now, boolean reduced) {
        // Active skill cast lance along the blade spine.
        if (snap.action() != Action.NONE && !snap.action().basic && snap.actionAge() >= 0.0) {
            int castColor = snap.pbReady() ? 0xF5D587
                    : (snap.action() == Action.RB_GATHER || snap.action() == Action.RB_CHOP || snap.action() == Action.RB_IMPACT
                    ? 0xC6F7FF : 0x7CE6F2);
            double len = (snap.action() == Action.RB_CHOP || snap.action() == Action.RB_IMPACT) ? 0.14 : 0.085;
            WeaponCastLight.submit(event, sword, JadeSwordKinematics.GUARD_JADE_LOCAL,
                    new Vector3f(0f, 1f, 0f), snap.actionAge(), 4.2, len, 0.044, castColor);
        }

        // Cloud-guard jade core glow linked to Lingyuan's sword count, Sword Heart stacks, P-B ready, and U-A domain.
        float coreEnergy = 0.08f * Math.min(6, snap.fieldSwords())
                + (snap.swordQi() >= 2 ? 0.38f : snap.swordQi() == 1 ? 0.16f : 0f)
                + (snap.pbReady() ? 0.55f : 0f)
                + (snap.uaCap() ? 0.42f : 0f);

        if (snap.inspectProgress() >= 0.12 && snap.inspectProgress() <= 0.88) {
            float env = (float) Math.sin(((snap.inspectProgress() - 0.12) / 0.76) * Math.PI);
            coreEnergy = Math.max(coreEnergy, 0.52f * env + 0.06f * snap.fieldSwords() * env);
        }

        if (snap.action() != Action.NONE) {
            double p = snap.actionProgress();
            switch (snap.action()) {
                case BASIC_3 -> coreEnergy = Math.max(coreEnergy, (float) JadeSwordKinematics.pulse(p, 0.12, 0.58));
                case W_RECALL -> coreEnergy = Math.max(coreEnergy, 0.85f * (float) JadeSwordKinematics.pulse(p, 0.10, 0.78));
                case EA_VOLLEY_0, EA_VOLLEY_1, EA_VOLLEY_2 ->
                        coreEnergy = Math.max(coreEnergy, 0.65f * (float) JadeSwordKinematics.pulse(p, 0.10, 0.56));
                case EB_CAST, RA_OPEN, RA_CONVERGE ->
                        coreEnergy = Math.max(coreEnergy, 0.90f * (float) JadeSwordKinematics.pulse(p, 0.10, 0.68));
                case RB_GATHER -> coreEnergy = Math.max(coreEnergy, (float) (0.35 + 0.75 * p));
                case RB_CHOP -> coreEnergy = 1.0f;
                case RB_IMPACT -> coreEnergy = Math.max(coreEnergy, (float) (1.0 - p));
                default -> {}
            }
        }

        if (snap.contactPulse() > 0.02) {
            coreEnergy = Math.max(coreEnergy, 0.72f * (float) snap.contactPulse());
        }

        coreEnergy = Math.clamp(coreEnergy, 0f, 1.0f);
        if (coreEnergy > 0.08f) {
            int color = snap.pbReady() ? 0xF5D587 : (snap.uaCap() || snap.action() == Action.RB_GATHER
                    || snap.action() == Action.RB_CHOP ? 0xB8FAFC : 0x6BE0F0);
            AttackTrailRenderer.submit(event, jadeCoreRing(sword, coreEnergy, color, now, reduced));
        }
    }

    /** Pure-math jade-core resonance ring framing the cloud guard (safe for headless/unit checks). */
    public static List<Quad> jadeCoreRing(Matrix4f sword, float energy, int color, double now, boolean reduced) {
        if (energy <= 0.04f) return List.of();
        Vector3f c = sword.transformPosition(new Vector3f(JadeSwordKinematics.GUARD_JADE_LOCAL));
        if (c.z > -0.14f) return List.of();
        Vec3 center = new Vec3(c.x, c.y, c.z);
        int segs = reduced ? 8 : 14;
        double r = 0.078 + 0.055 * energy;
        double hw = 0.0085 * energy;
        float alpha = Math.clamp(0.76f * energy, 0f, 0.85f);
        var quads = new ArrayList<Quad>(segs * 2);
        for (int i = 0; i < segs; i++) {
            double a0 = now * 0.14 + i * (Math.PI * 2.0 / segs);
            double a1 = now * 0.14 + (i + 1) * (Math.PI * 2.0 / segs);
            Vec3 p0 = center.add(Math.cos(a0) * r, Math.sin(a0) * r * 0.42, Math.sin(a0) * r * 0.22);
            Vec3 p1 = center.add(Math.cos(a1) * r, Math.sin(a1) * r * 0.42, Math.sin(a1) * r * 0.22);
            Vec3 up = new Vec3(0, hw, 0);
            int col = (i % 4 == 0) ? 0xFFF2C8 : color;
            quads.add(new Quad(p0.subtract(up), p1.subtract(up), p1.add(up), p0.add(up),
                    col, alpha, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
            quads.add(new Quad(p0.add(up), p1.add(up), p1.subtract(up), p0.subtract(up),
                    col, alpha, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
        }
        return quads;
    }

    private static void tickInspectAudio(Minecraft mc, Snapshot snap) {
        double p = snap.inspectProgress();
        if (p < 0.0) {
            inspectSoundStage = 0;
            return;
        }
        if (mc.level == null || owner == null) return;
        if (p >= 0.34 && inspectSoundStage < 1) {
            inspectSoundStage = 1;
            float pitch = 1.32f + 0.05f * Math.min(6, snap.fieldSwords());
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.24f, pitch, false);
        } else if (p >= 0.76 && inspectSoundStage < 2) {
            inspectSoundStage = 2;
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    ModSounds.foley("blade"), SoundSource.PLAYERS, 0.22f, 1.46f, false);
        }
    }

    private static void updateCameraFeedback(CameraFeedback target) {
        long now = System.nanoTime();
        float dt = lastCamNanos == 0L ? (1f / 60f) : Math.clamp((now - lastCamNanos) * 1e-9f, 0f, 0.08f);
        lastCamNanos = now;
        float k = 1f - (float) Math.exp(-dt * 24.0);
        camPitch += (target.pitchDeg() - camPitch) * k;
        camYaw += (target.yawDeg() - camYaw) * k;
        camRoll += (target.rollDeg() - camRoll) * k;
        if (Math.abs(camPitch) < 1e-4f) camPitch = 0f;
        if (Math.abs(camYaw) < 1e-4f) camYaw = 0f;
        if (Math.abs(camRoll) < 1e-4f) camRoll = 0f;
    }

    /** Applies real-time decaying world camera feedback in {@code RivetWorldRollMixin}. */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (!isLingyuanLocal(mc) || LobbyClient.reducedMotion()) return;
        float strength = cameraStrength();
        if (strength <= 0f) return;
        if (Math.abs(camPitch) < 1e-4f && Math.abs(camYaw) < 1e-4f && Math.abs(camRoll) < 1e-4f) return;
        stack.rotate(Axis.ZP.rotationDegrees(camRoll * strength));
        stack.rotate(Axis.XP.rotationDegrees(camPitch * strength));
        stack.rotate(Axis.YP.rotationDegrees(camYaw * strength));
    }

    /** Computes smooth one-shot weapon-draw lowering (0 once finished or during any active move). */
    public static float computeDrawEquip(double now, double startTick, float initialDrop, boolean active) {
        if (active || !Double.isFinite(startTick) || initialDrop <= 1e-4f || !Double.isFinite(now)) {
            return 0f;
        }
        double age = now - startTick;
        if (age <= 0.0) return Math.clamp(initialDrop, 0f, 1f);
        if (age >= DRAW_LIFT_TICKS) return 0f;
        return (float) (Math.clamp(initialDrop, 0f, 1f) * (1.0 - JadeSwordKinematics.smooth(age / DRAW_LIFT_TICKS)));
    }

    private static float cameraStrength() {
        String raw = System.getProperty("myriad.lingyuanCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            return Math.clamp(Float.parseFloat(raw.trim()), 0f, 1f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }
}
