package com.myriad.client.firstperson.dagger;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.OperaKinematics.FramePose;
import com.myriad.client.firstperson.dagger.OperaKinematics.Pose6;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.TwinClient;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Armless 6-DOF first-person renderer for Huzuo & Huwei (诡戏双生·胡作、胡为), aligned with ADR 0009:
 * single-pass read-only frame sampling ({@link OperaKinematics}), exact positive-scale sagittal left-hand
 * mirroring, stale-fenced contact hit-stop, subtle real-time camera feedback, blade/thread slash ribbons,
 * and synchronized third-person hooks ({@link OperaHeldView}).
 */
public final class OperaView {
    private OperaView() {}

    private static final float CAMERA_STRENGTH = readCameraStrength();
    private static long cameraPulseMs = 0L;
    private static float cameraRollTarget = 0f;
    private static float cameraPitchTarget = 0f;

    private static float readCameraStrength() {
        try {
            float v = Float.parseFloat(System.getProperty("myriad.huzuoCameraStrength", "1"));
            return Float.isFinite(v) ? Math.clamp(v, 0f, 1f) : 0f;
        } catch (NumberFormatException ignored) {
            return 0f;
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) OperaPoseTracker.startInspect(mc.player);
    }

    public static void interrupt() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) OperaPoseTracker.interrupt(mc.player);
    }

    public static void reset() {
        OperaPoseTracker.reset();
        cameraRollTarget = 0f;
        cameraPitchTarget = 0f;
    }

    public static void tick() {
        OperaPoseTracker.tick(Minecraft.getInstance());
    }

    public static void receivePose(WeaponPosePayload packet, LivingEntity actor) {
        OperaPoseTracker.receive(packet, actor);
        var mc = Minecraft.getInstance();
        if (actor == mc.player && !LobbyClient.reducedMotion() && CAMERA_STRENGTH > 0f) {
            var act = OperaPoseTracker.mapMove(packet.move());
            if (act != null) {
                cameraPulseMs = System.currentTimeMillis();
                cameraRollTarget = switch (act) {
                    case BASIC_1, R1_PHASE_1 -> -0.32f;
                    case BASIC_2, R1_PHASE_2 -> 0.30f;
                    case BASIC_3, R1_FINALE -> -0.48f;
                    case Q_CAST, Q_RECAST -> 0.36f;
                    case E1_DASH, SOLO_HUNT -> -0.44f;
                    case E2_MASK -> 0.32f;
                    default -> 0.18f;
                };
                cameraPitchTarget = switch (act) {
                    case BASIC_3, R1_FINALE, Q_CAST -> -0.28f;
                    case Q_RECAST -> 0.28f;
                    case W_LAND -> -0.34f;
                    case R1_PHASE_1 -> -0.23f;
                    default -> 0f;
                };
            }
        }
    }

    /** World-only real-time decaying impact roll/pitch (strictly <= 0.55 deg). */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getCameraEntity() != mc.player
                || !mc.options.getCameraType().isFirstPerson() || mc.gui.screen() != null
                || !ClientDataHolder.modEnabled() || !"huzuo".equals(ClientDataHolder.characterId())
                || LobbyClient.reducedMotion() || CAMERA_STRENGTH <= 0f) {
            return;
        }
        long elapsed = System.currentTimeMillis() - cameraPulseMs;
        if (elapsed <= 0L || elapsed >= 170L) return;
        double u = elapsed / 170.0;
        double env = u < 0.24 ? OperaKinematics.smooth(u / 0.24) : Math.pow(1.0 - (u - 0.24) / 0.76, 1.8);
        float scale = (float) (CAMERA_STRENGTH * env * ClientPreferences.Option.CAMERA.value() / 100.0);
        float handSign = mc.player.getMainArm() == HumanoidArm.LEFT ? -1f : 1f;
        float roll = Math.clamp(cameraRollTarget * scale * handSign, -0.55f, 0.55f);
        float pitch = Math.clamp(cameraPitchTarget * scale, -0.45f, 0.45f);
        if (Math.abs(roll) > 1e-4f) stack.rotateDegrees(Axis.ZP, roll);
        if (Math.abs(pitch) > 1e-4f) stack.rotateDegrees(Axis.XP, pitch);
    }

    private static void submitPart(HandRenderContext e, Pose6 pose, String modelId) {
        if (!pose.visible() || pose.scale() <= 1e-4f) return;
        var stack = e.getPoseStack();
        var item = e.getItemStack().copy();
        item.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", modelId));
        stack.pushPose();
        try {
            stack.translate(pose.pos().x, pose.pos().y, pose.pos().z);
            stack.mulPose(new Matrix4f().rotate(pose.rot()));
            stack.scale(pose.scale(), pose.scale(), pose.scale());
            ClientItemRenderer.submit(Minecraft.getInstance().player, item, ItemDisplayContext.NONE,
                    stack, e.getSubmitNodeCollector(), e.getPackedLight());
        } finally {
            stack.popPose();
        }
    }

    /** Crisp 2-layer silk/blade ribbon in camera space anchored to active swing or red-thread tension. */
    private static void submitAccentRibbon(HandRenderContext e, FramePose frame, boolean wei, boolean leftHand) {
        float strength = Math.max(frame.slashIntensity(), frame.threadTension() * 0.65f);
        if (strength < 0.08f || LobbyClient.reducedMotion() || ClientPreferences.Option.EFFECTS.value() <= 0) {
            return;
        }
        var quads = new ArrayList<Quad>(12);
        int coreColor = wei ? 0x9BE8FF : 0xFF4252;
        int edgeColor = wei ? 0x2E8EB8 : 0xFFCC66;
        float handSign = leftHand ? -1f : 1f;

        Vector3f base = new Vector3f(frame.mainWeapon().pos());
        Vector3f tipDir = new Vector3f(0f, 0.42f, -0.18f).rotate(frame.mainWeapon().rot());
        Vector3f mid = new Vector3f(base).add(tipDir.x * 0.45f, tipDir.y * 0.45f, tipDir.z * 0.45f);
        Vector3f tip = new Vector3f(base).add(tipDir);

        int segs = 6;
        float arcSpan = (wei ? 0.34f : 0.28f) * (0.4f + 0.6f * strength);
        for (int i = 0; i < segs; i++) {
            float u0 = i / (float) segs;
            float u1 = (i + 1) / (float) segs;
            float a0 = (u0 - 0.5f) * arcSpan + frame.slashArc() * 0.18f;
            float a1 = (u1 - 0.5f) * arcSpan + frame.slashArc() * 0.18f;
            float w0 = (float) Math.sin(Math.PI * u0) * (wei ? 0.042f : 0.024f) * strength;
            float w1 = (float) Math.sin(Math.PI * u1) * (wei ? 0.042f : 0.024f) * strength;
            Vec3 p0 = new Vec3(
                    tip.x - handSign * a0 * 0.9f,
                    tip.y - Math.abs(a0) * 0.22f,
                    Math.min(-0.38f, tip.z - 0.04f));
            Vec3 p1 = new Vec3(
                    tip.x - handSign * a1 * 0.9f,
                    tip.y - Math.abs(a1) * 0.22f,
                    Math.min(-0.38f, tip.z - 0.04f));
            Vec3 q0 = new Vec3(mid.x - handSign * a0 * 0.5f, mid.y - w0, Math.min(-0.38f, mid.z));
            Vec3 q1 = new Vec3(mid.x - handSign * a1 * 0.5f, mid.y - w1, Math.min(-0.38f, mid.z));
            float alpha = Math.min(0.75f, strength * 0.68f * (float) Math.sin(Math.PI * (u0 + u1) * 0.5f));
            if (alpha > 0.03f) {
                quads.add(new Quad(p0, p1, q1, q0, edgeColor, alpha * 0.65f));
                Vec3 c0 = p0.lerp(q0, 0.38);
                Vec3 c1 = p1.lerp(q1, 0.38);
                quads.add(new Quad(p0, p1, c1, c0, coreColor, alpha));
            }
        }
        if (!quads.isEmpty()) {
            AttackTrailRenderer.submit(e.getPoseStack(), e.getSubmitNodeCollector(), quads);
        }
    }

    public static boolean render(HandRenderContext e) {
        var v = TwinClient.view();
        if (v == null || e.isCanceled() || e.getHand() != InteractionHand.MAIN_HAND
                || !e.getItemStack().is(ModItems.RED_THREAD.get())) {
            return false;
        }
        e.setCanceled(true);

        var player = Minecraft.getInstance().player;
        if (player == null) return true;
        boolean reduced = LobbyClient.reducedMotion();
        boolean leftHand = player.getMainArm() == HumanoidArm.LEFT;

        Snapshot snap = OperaPoseTracker.sampleActor(player, e.getPartialTick());
        // Lock equip dip during active combat, inspect, or form swap so swapping forms never jitters downward.
        if (snap.isCombatActive() || snap.isInspecting() || snap.swapWeight() > 0.02) {
            e.holdEquipped();
        }

        FramePose frame = OperaKinematics.sample(snap, leftHand, reduced, e.getEquipProgress());
        boolean wei = snap.wei();

        var stack = e.getPoseStack();
        stack.pushPose();
        try {
            double microAmp = (reduced ? 0.05 : 0.28) * frame.microWeight();
            WeaponMicroMotion.apply(e, microAmp, snap.isCombatActive() || snap.isInspecting() || snap.swapWeight() > 0.05);

            // Render main-hand weapon (Hu Zuo: red_thread; Hu Wei: opera_long).
            submitPart(e, frame.mainWeapon(), wei ? "opera_long" : "red_thread");

            // Render Hu Wei's reverse-guard off-hand short blade (opera_short).
            if (wei && frame.offWeapon().visible()) {
                submitPart(e, frame.offWeapon(), "opera_short");
            }

            // Render companion twin mask (inspect / swap / E2 disguise / R2 toss).
            if (frame.mask().visible()) {
                submitPart(e, frame.mask(), wei ? "opera_zuo_mask" : "opera_wei_mask");
            }

            // Subtle silk-thread / opera-blade accent ribbon during swings & pulls.
            submitAccentRibbon(e, frame, wei, leftHand);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
