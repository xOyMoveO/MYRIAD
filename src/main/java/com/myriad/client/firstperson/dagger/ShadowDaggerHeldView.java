package com.myriad.client.firstperson.dagger;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Action;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/**
 * Third-person waist-pivoted assassin skeletal rig and articulated fist-centred shadow dagger
 * renderer for Yingxiao (影刹·夜影, {@code yingxiao_shadow_dagger}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, {@code +X} = player left):
 * <ul>
 *   <li>Exact {@code 12 px} waist-pivoted torso compensation + left/right shoulder welding prevents
 *       any torso-leg or shoulder gap across sprint lean, crouching lunge, or spin twists.</li>
 *   <li>Dagger local {@code +Y} is blade shaft, {@code +X} is curved edge plane. Applying
 *       {@code scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE).rotateY(-PI/2 * mirror)} stands the
 *       blade vertically across the fist (never flat like a paddle).</li>
 *   <li>{@code wristPitch < 0} ({@code [-2.10, -1.35] rad}) is reverse assassin grip (tip trailing
 *       cleanly back-outward clear of arm and hip); {@code wristPitch > 0} ({@code [1.35, 2.05] rad})
 *       is forward grip (tip thrusting cleanly forward). Palm flips swing slightly outward via
 *       {@code wristYaw} so the blade never pierces the forearm.</li>
 * </ul>
 */
public final class ShadowDaggerHeldView {
    public static final float HELD_SCALE = 1.28f;

    public record RigPose(
            float bodyYaw,
            float bodyPitch,
            float bodyRoll,
            float mainX,
            float mainY,
            float mainZ,
            float offX,
            float offY,
            float offZ,
            float stride,
            float wristPitch,
            float wristYaw,
            float wristRoll,
            boolean showDagger) {

        public RigPose lerp(RigPose to, float w) {
            float t = Math.clamp(w, 0f, 1f);
            // When flipping between reverse (wristPitch < 0) and forward (wristPitch > 0),
            // bow wristYaw gently outward so the curved blade arcs outside the forearm.
            float flipArc = (wristPitch * to.wristPitch < 0f) ? (float) Math.sin(t * Math.PI) * -0.42f : 0f;
            return new RigPose(
                    lerpF(bodyYaw, to.bodyYaw, t),
                    lerpF(bodyPitch, to.bodyPitch, t),
                    lerpF(bodyRoll, to.bodyRoll, t),
                    lerpF(mainX, to.mainX, t),
                    lerpF(mainY, to.mainY, t),
                    lerpF(mainZ, to.mainZ, t),
                    lerpF(offX, to.offX, t),
                    lerpF(offY, to.offY, t),
                    lerpF(offZ, to.offZ, t),
                    lerpF(stride, to.stride, t),
                    lerpF(wristPitch, to.wristPitch, t),
                    lerpF(wristYaw, to.wristYaw, t) + flipArc,
                    lerpF(wristRoll, to.wristRoll, t),
                    t < 0.5f ? showDagger : to.showDagger);
        }

        private static float lerpF(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private ShadowDaggerHeldView() {}

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        if (snap == null) return readyPose(0f);
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.10f);
        float s = (float) ShadowDaggerKinematics.smooth(Math.clamp(snap.sprintWeight(), 0.0, 1.0));

        RigPose ready = readyPose(breath);
        RigPose sprint = sprintPose(snap, reduced);
        RigPose base = ready.lerp(sprint, s);

        if (!snap.active()) {
            if (snap.prevAction() != Action.IDLE && snap.blendAlpha() < 0.999) {
                RigPose from = sampleAction(snap.prevAction(), snap.prevProgress(), ready, reduced);
                return from.lerp(base, (float) snap.blendAlpha());
            }
            return base;
        }
        RigPose active = sampleAction(snap.action(), snap.progress(), base, reduced);
        if (snap.blendAlpha() < 0.999) {
            RigPose from = snap.prevAction() == Action.IDLE
                    ? ready.lerp(sprint, (float) ShadowDaggerKinematics.smooth(snap.sprintEntry()))
                    : sampleAction(snap.prevAction(), snap.prevProgress(), ready, reduced);
            return from.lerp(active, (float) snap.blendAlpha());
        }
        return active;
    }

    private static RigPose readyPose(float breath) {
        // Coiled assassin stance: slight forward lean, right hip angled back,
        // main arm abducted cleanly outward-forward with reverse-grip curved dagger swept
        // clearly outside the hip and swallowtail cloak for unmistakable silhouette.
        return new RigPose(
                0.28f + 0.02f * breath,
                0.10f + 0.01f * breath,
                0.02f,
                -0.18f + 0.02f * breath,
                0.20f,
                0.34f,
                -0.56f - 0.02f * breath,
                0.28f,
                -0.18f,
                0.22f,
                -1.92f,
                -0.32f,
                0.18f,
                true);
    }

    private static RigPose sprintPose(Snapshot snap, boolean reduced) {
        // Low-slung shadow-assassin sprint: slight forward lean, main arm swept cleanly back-outward
        // (mainZ = +0.46) with reverse-grip curved blade trailing cleanly outside the cloak & leg.
        float runWave = reduced ? 0f : (float) Math.sin(snap.walkPos() * 0.6662f) * Math.min(1f, snap.walkSpeed());
        return new RigPose(
                0.22f - runWave * 0.08f,
                0.18f,
                -0.02f,
                0.60f + runWave * 0.12f,
                0.26f,
                0.46f,
                -0.32f - runWave * 0.36f,
                -0.12f,
                -0.24f,
                0.48f,
                -2.02f,
                -0.34f,
                0.18f,
                true);
    }

    private static RigPose sampleAction(Action action, double p, RigPose base, boolean reduced) {
        return switch (action) {
            case BASIC_1 -> {
                RigPose wind = new RigPose(0.56f, 0.16f, 0.04f,  0.34f, 0.34f, 0.34f, -0.72f, 0.36f, -0.22f, 0.28f, -1.68f, -0.26f, 0.12f, true);
                RigPose cut  = new RigPose(-0.46f, 0.22f, -0.05f, -1.24f, -0.62f, 0.16f, 0.32f, -0.24f, -0.32f, 0.42f, -1.56f, -0.18f, 0.24f, true);
                yield threePhase(base, wind, cut, p, 0.20, 0.56);
            }
            case BASIC_2 -> {
                RigPose lift = new RigPose(0.42f, -0.04f, 0.05f, -2.18f, 0.22f, 0.30f, -0.44f, 0.30f, -0.24f, 0.24f, -1.58f, -0.22f, 0.10f, true);
                RigPose slam = new RigPose(-0.34f, 0.28f, -0.04f, -0.64f, -0.34f, 0.18f, 0.42f, -0.20f, -0.30f, 0.46f, -1.64f, -0.16f, 0.18f, true);
                yield threePhase(base, lift, slam, p, 0.26, 0.62);
            }
            case BASIC_3 -> {
                RigPose flipCoil = new RigPose(-0.44f, 0.18f, -0.04f, -0.96f, -0.62f, 0.22f, -0.64f, 0.34f, -0.18f, 0.36f, 1.66f, -0.18f, -0.16f, true);
                RigPose sweepOut = new RigPose(0.54f, 0.20f, 0.05f, -0.82f, 0.64f, 0.46f, 0.28f, -0.22f, -0.34f, 0.44f, 1.72f, -0.22f, -0.12f, true);
                yield threePhase(base, flipCoil, sweepOut, p, 0.26, 0.66);
            }
            case Q_THROW -> {
                RigPose cock  = new RigPose(0.64f, 0.12f, 0.05f, -1.78f, 0.42f, 0.38f, -0.82f, 0.26f, -0.20f, 0.30f, 1.62f, -0.20f, -0.10f, true);
                RigPose throwEnd = new RigPose(-0.48f, 0.24f, -0.05f, -0.96f, -0.46f, 0.18f, 0.40f, -0.18f, -0.28f, 0.46f, 1.68f, -0.18f, -0.10f, false);
                if (p < 0.22) yield base.lerp(cock, (float) ShadowDaggerKinematics.smooth(p / 0.22));
                if (p < 0.36) yield cock.lerp(throwEnd, (float) ShadowDaggerKinematics.snapOut((p - 0.22) / 0.14));
                if (p < 0.66) yield throwEnd;
                yield throwEnd.lerp(base, (float) ShadowDaggerKinematics.smooth((p - 0.66) / 0.34));
            }
            case W_VANISH -> {
                RigPose seal = new RigPose(0.10f, 0.22f, 0.0f, -0.98f, -0.58f, 0.14f, -0.98f, 0.58f, -0.14f, 0.18f, -1.60f, -0.18f, 0.12f, true);
                yield threePhase(base, seal, seal, p, 0.24, 0.68);
            }
            case EA_DASH -> {
                RigPose lunge = new RigPose(-0.32f, 0.44f, -0.04f, -1.36f, -0.16f, 0.22f, 0.68f, -0.24f, -0.34f, 0.64f, 1.70f, -0.16f, -0.12f, true);
                yield threePhase(base, lunge, lunge, p, 0.16, 0.66);
            }
            case EB_DASH -> {
                RigPose skim = new RigPose(0.42f, 0.38f, 0.06f, 0.72f, 0.30f, 0.42f, -0.64f, 0.28f, -0.26f, 0.58f, -1.74f, -0.26f, 0.16f, true);
                yield threePhase(base, skim, skim, p, 0.18, 0.66);
            }
            case EB_RECAST -> {
                RigPose flick = new RigPose(-0.36f, 0.18f, -0.05f, -0.84f, -0.44f, 0.24f, -0.62f, 0.34f, -0.24f, 0.32f, -1.62f, -0.22f, 0.18f, true);
                yield threePhase(base, flick, flick, p, 0.20, 0.60);
            }
            case RA_READY -> {
                RigPose stalk = new RigPose(0.48f, 0.36f, 0.04f, -0.78f, 0.28f, 0.30f, -0.88f, 0.34f, -0.20f, 0.54f, 1.68f, -0.22f, -0.12f, true);
                yield base.lerp(stalk, (float) ShadowDaggerKinematics.smooth(Math.min(1.0, p * 3.0)));
            }
            case RA_STRIKE -> {
                RigPose pierce = new RigPose(-0.56f, 0.36f, -0.06f, -1.52f, -0.34f, 0.20f, 0.54f, -0.28f, -0.36f, 0.66f, 1.72f, -0.14f, -0.14f, true);
                RigPose rip    = new RigPose(0.46f, 0.24f, 0.04f, 0.42f, 0.32f, 0.38f, -0.52f, 0.26f, -0.24f, 0.40f, -1.68f, -0.26f, 0.16f, true);
                yield threePhase(base, pierce, rip, p, 0.18, 0.58);
            }
            case RB_SPIN -> {
                RigPose spinA = new RigPose(-0.68f, 0.24f, -0.06f, -1.24f, -0.72f, 0.26f, -0.96f, 0.52f, -0.28f, 0.50f, -1.58f, -0.20f, 0.20f, true);
                RigPose spinB = new RigPose(0.68f, 0.22f, 0.06f, -1.08f, 0.78f, 0.46f, 0.52f, -0.34f, -0.36f, 0.52f, 1.66f, -0.24f, -0.14f, true);
                yield threePhase(base, spinA, spinB, p, 0.26, 0.68);
            }
            case INSPECT -> {
                RigPose raise = new RigPose(0.16f, 0.06f, 0.02f, -0.96f, -0.22f, 0.26f, -0.58f, 0.32f, -0.16f, 0.16f, -1.62f, -0.24f, 0.18f, true);
                RigPose admire = new RigPose(0.10f, 0.05f, 0.01f, -1.04f, -0.24f, 0.26f, -0.64f, 0.36f, -0.14f, 0.14f, 1.64f, -0.26f, -0.12f, true);
                if (p < 0.20) yield base.lerp(raise, (float) ShadowDaggerKinematics.smooth(p / 0.20));
                if (p < 0.38) yield raise.lerp(admire, (float) ShadowDaggerKinematics.smooth((p - 0.20) / 0.18));
                if (p < 0.66) yield admire;
                if (p < 0.82) yield admire.lerp(raise, (float) ShadowDaggerKinematics.smooth((p - 0.66) / 0.16));
                yield raise.lerp(base, (float) ShadowDaggerKinematics.smooth((p - 0.82) / 0.18));
            }
            case IDLE -> base;
        };
    }

    private static RigPose threePhase(RigPose base, RigPose peakA, RigPose peakB, double p, double tA, double tB) {
        if (p < tA) return base.lerp(peakA, (float) ShadowDaggerKinematics.smooth(p / Math.max(1e-4, tA)));
        if (p < tB) return peakA.lerp(peakB, (float) ShadowDaggerKinematics.snapOut((p - tA) / Math.max(1e-4, tB - tA)));
        return peakB.lerp(base, (float) ShadowDaggerKinematics.smooth((p - tB) / Math.max(1e-4, 1.0 - tB)));
    }

    /**
     * Pure-math fist-local transform of {@code yingxiao_shadow_dagger} in the main-arm bone frame,
     * shared by {@link #submit} and quantitative 3D grip/clearance checks.
     */
    public static Matrix4f daggerArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        return new Matrix4f()
                .translate(armCenterX / 16f, 8.8f / 16f, -0.35f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE)
                .rotateY((float) (-Math.PI * 0.5) * mirror);
    }

    /** Applies Yingxiao's third-person waist-pivoted skeletal posture in {@code WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = ShadowDaggerPoseTracker.sampleActor(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart mainArm = left ? model.leftArm : model.rightArm;
        ModelPart offArm = left ? model.rightArm : model.leftArm;

        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = rig.bodyYaw() * mirror;
        float bodyPitch = rig.bodyPitch() * leanScale;
        float bodyRoll = rig.bodyRoll() * mirror;

        model.body.yRot = bodyYaw;
        model.body.xRot = (state.isCrouching ? 0.5f : 0f) + bodyPitch;
        model.body.zRot = bodyRoll;

        // Exact 12 px waist-pivoted torso compensation + left/right shoulder welding
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;
        float waistDz = -12.0f * (float) Math.sin(bodyPitch) * ageScale;
        float waistDy = 12.0f * (1.0f - (float) Math.cos(bodyPitch)) * ageScale;
        float waistDx = 12.0f * (float) Math.sin(bodyRoll) * ageScale;

        model.body.x = waistDx;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;

        model.head.x = waistDx;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;
        model.head.yRot -= bodyYaw * 0.45f;

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - (float) Math.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + (float) Math.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + (float) Math.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + (float) Math.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - (float) Math.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - (float) Math.sin(bodyRoll) * 5.0f * ageScale;

        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * 0.42f;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * 0.28f;
            offArm.zRot = rig.offZ() * mirror;
        }

        if (!state.isPassenger) {
            float combatBlend = snap.active() ? 1.0f : Math.clamp(1.0f - snap.walkSpeed() * 1.4f, 0f, 1f);
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (rig.stride() * 0.36f * mirror + bodyPitch * 0.14f);
                model.leftLeg.xRot += combatBlend * (-rig.stride() * 0.36f * mirror + bodyPitch * 0.14f);
                model.rightLeg.yRot += combatBlend * bodyYaw * 0.28f;
                model.leftLeg.yRot += combatBlend * bodyYaw * 0.28f;
            }
        }
    }

    /**
     * Replaces vanilla held item rendering with fist-centred articulated reverse/forward-grip
     * shadow dagger rendering via {@link com.myriad.mixin.client.ShuoHeldLightMixin}.
     */
    public static boolean submit(
            ArmedModel<?> parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!item.is(ModItems.YINGCI.get())
                || !(parent instanceof PlayerModel model)
                || !(state instanceof AvatarRenderState avatar)
                || avatar.isInvisible || avatar.isSpectator
                || !ClientDataHolder.modEnabled()) {
            return false;
        }
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(HeroStage.actor(avatar) instanceof LivingEntity actor) || !actor.isAlive()) {
            return false;
        }
        if (actor != mc.player && !HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return false;
        if (arm != state.mainArm) return false;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = ShadowDaggerPoseTracker.sampleActor(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());
        if (!rig.showDagger()) {
            return true; // Suppress held dagger cleanly mid-flight during Q throw
        }

        boolean left = state.mainArm == HumanoidArm.LEFT;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        boolean slim = actor instanceof AbstractClientPlayer cp
                && cp.getSkin().model() == PlayerModelType.SLIM;

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            stack.mulPose(daggerArmLocalMatrix(rig, left, slim));
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
