package com.myriad.client.firstperson.blade;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Snapshot;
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
 * Third-person 12 px waist-pivoted Thunder-Judge skeletal rig and articulated fist-centred
 * vertical-edge Thunder Sword renderer for Tianxing (雷部·天刑, {@code leitingjian}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right; {@code < 0}: sweeps inward across chest.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: twists right shoulder back; {@code < 0}: drives right shoulder forward.</li>
 *   <li>After {@code scale(s, -s, -s).rotateY(PI/2)}, {@code wristPitch} remains strictly positive
 *       ({@code [1.05, 2.48] rad}) across every pose so interpolation never crosses {@code 0}
 *       (which would drive the blade backward into the forearm or shoulder).</li>
 * </ul>
 */
public final class ThunderBladeHeldView {
    public static final float HELD_SCALE = 0.96f;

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
            float wristRoll) {

        public RigPose lerp(RigPose to, float w) {
            float t = Math.clamp(w, 0f, 1f);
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
                    lerpF(wristYaw, to.wristYaw, t),
                    lerpF(wristRoll, to.wristRoll, t));
        }

        private static float lerpF(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private ThunderBladeHeldView() {}

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.088f);
        float walkPos = snap.walkPos();
        float walkSpeed = snap.walkSpeed();
        float s = (float) Math.clamp(snap.sprintWeight(), 0.0, 1.0);

        // 1. Authoritative Thunder-Judge idle: squared shoulders with slight combat angle,
        //    sword arm relaxed forward-outward with vertical blade angled cleanly forward-downward,
        //    free offhand held near waist-chest in a ready thunder-seal posture.
        RigPose ready = new RigPose(
                0.22f + 0.02f * breath,
                0.04f,
                0.01f,
                -0.46f + 0.03f * breath,
                0.22f,
                0.20f,
                -0.54f - 0.02f * breath,
                0.34f,
                -0.14f,
                0.20f,
                1.86f + 0.02f * breath,
                -0.06f,
                0.06f);

        // 2. Fleet lightning-knight sprint: crisp forward lean (+0.26), sword arm swept cleanly
        //    back-outward (mainX = +0.58, mainZ = +0.42, wristPitch = +2.36) trailing the blade
        //    clear of both thigh and back thunder wheel; offhand pumps naturally with stride.
        float runWave = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                0.32f - runWave * 0.09f,
                0.26f,
                -0.02f,
                0.58f + runWave * 0.14f,
                0.32f,
                0.42f,
                -0.96f - runWave * 0.36f,
                -0.12f,
                -0.20f,
                0.34f,
                2.36f + runWave * 0.05f,
                0.36f,
                -0.18f);

        RigPose base = ready.lerp(sprint, (float) ThunderBladeKinematics.smooth(s));

        // Walk locomotion blend when walking without sprinting/actions
        if (walkSpeed > 0.02f && s < 0.95f && !snap.active() && snap.inspectProgress() < 0.0) {
            float w = Math.min(1f, walkSpeed) * (1f - s);
            base = new RigPose(
                    base.bodyYaw + runWave * 0.07f * w,
                    base.bodyPitch + 0.08f * w,
                    base.bodyRoll,
                    base.mainX + (0.16f + runWave * 0.16f) * w,
                    base.mainY + 0.05f * w,
                    base.mainZ + 0.07f * w,
                    base.offX - runWave * 0.32f * w,
                    base.offY - 0.14f * w,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.wristPitch + runWave * 0.05f * w,
                    base.wristYaw,
                    base.wristRoll);
        }

        if (snap.active()) {
            RigPose current = sampleCombat(base, snap.action(), snap.actionProgress(), t, reduced);
            if (snap.blendAlpha() < 0.999) {
                RigPose from = snap.previousAction() != Action.NONE
                        ? sampleCombat(base, snap.previousAction(), snap.previousProgress(), t, reduced)
                        : base;
                current = from.lerp(current, (float) snap.blendAlpha());
            }
            return current;
        }
        if (snap.inspectProgress() >= 0.0) {
            return sampleInspect(base, snap.inspectProgress());
        }
        if (snap.inspectCancelAlpha() < 0.999) {
            return sampleInspect(base, snap.inspectCancelFromProgress())
                    .lerp(base, (float) snap.inspectCancelAlpha());
        }
        if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            RigPose from = sampleCombat(base, snap.previousAction(), snap.previousProgress(), t, reduced);
            return from.lerp(base, (float) snap.blendAlpha());
        }
        return base;
    }

    private static RigPose sampleCombat(RigPose base, Action action, double u, float t, boolean reduced) {
        return switch (action) {
            case BASIC_1 -> {
                // High right-shoulder windup -> crisp diagonal forehand slash across chest
                RigPose wind = new RigPose(
                        0.44f, -0.06f, 0.05f,
                        -2.08f, 0.48f, 0.44f,
                        -0.68f, 0.42f, -0.18f,
                        0.34f,
                        1.42f, -0.20f, 0.24f);
                RigPose strike = new RigPose(
                        -0.46f, 0.16f, -0.06f,
                        -0.52f, -0.66f, 0.22f,
                        -0.28f, -0.22f, -0.44f,
                        -0.36f,
                        1.98f, 0.28f, -0.34f);
                yield threeBeat(base, wind, strike, u, 0.16, 0.56);
            }
            case BASIC_2 -> {
                // Coiled left-low backhand guard -> sweeping upward-outward return slash
                RigPose wind = new RigPose(
                        -0.42f, 0.12f, -0.05f,
                        -0.78f, -0.64f, 0.24f,
                        -0.44f, -0.18f, -0.38f,
                        -0.32f,
                        1.88f, 0.26f, -0.30f);
                RigPose strike = new RigPose(
                        0.48f, 0.10f, 0.06f,
                        -1.32f, 0.72f, 0.48f,
                        -0.84f, 0.46f, -0.16f,
                        0.38f,
                        1.54f, -0.24f, 0.32f);
                yield threeBeat(base, wind, strike, u, 0.16, 0.56);
            }
            case BASIC_3 -> {
                // Wide thunder-judge horizontal cleave with deep waist twist
                RigPose wind = new RigPose(
                        0.58f, 0.06f, 0.08f,
                        -1.46f, 0.88f, 0.56f,
                        -0.96f, 0.52f, -0.14f,
                        0.46f,
                        1.46f, -0.34f, 0.44f);
                RigPose strike = new RigPose(
                        -0.58f, 0.18f, -0.08f,
                        -1.12f, -0.82f, 0.36f,
                        -0.24f, -0.32f, -0.52f,
                        -0.46f,
                        1.78f, 0.36f, -0.46f);
                yield threeBeat(base, wind, strike, u, 0.18, 0.58);
            }
            case Q_BLINK -> {
                // Lightning plunge stab into ground -> swift upright recovery
                RigPose dive = new RigPose(
                        0.28f, 0.22f, 0.04f,
                        -2.24f, 0.22f, 0.28f,
                        -1.08f, 0.24f, -0.24f,
                        0.36f,
                        1.32f, -0.10f, 0.12f);
                RigPose stab = new RigPose(
                        -0.26f, 0.34f, -0.04f,
                        -0.78f, -0.26f, 0.16f,
                        -0.38f, -0.28f, -0.46f,
                        -0.42f,
                        2.04f, 0.14f, -0.18f);
                yield threeBeat(base, dive, stab, u, 0.18, 0.58);
            }
            case W_READY -> {
                // Conductive coil: right arm draws sword back-right while left hand aims thunder finger
                float trem = reduced ? 0f : 0.03f * (float) Math.sin(t * 2.2f);
                RigPose charge = new RigPose(
                        0.46f, 0.06f, 0.04f,
                        -1.08f + trem, 0.62f, 0.38f,
                        -1.46f, 0.12f, -0.12f,
                        0.38f,
                        1.56f, -0.16f, 0.20f);
                yield base.lerp(charge, (float) ThunderBladeKinematics.smooth(Math.min(1.0, u / 0.55)));
            }
            case W_FIRE -> {
                // Direct charge-to-thrust release (no idle drop flash between W_READY and W_FIRE)
                RigPose wind = new RigPose(
                        0.46f, 0.06f, 0.04f,
                        -1.08f, 0.62f, 0.38f,
                        -1.46f, 0.12f, -0.12f,
                        0.38f,
                        1.56f, -0.16f, 0.20f);
                RigPose thrust = new RigPose(
                        -0.40f, 0.18f, -0.04f,
                        -1.56f, -0.12f, 0.14f,
                        -0.32f, -0.34f, -0.46f,
                        -0.44f,
                        1.48f, 0.08f, -0.14f);
                yield chargeRelease(wind, thrust, base, u, 0.46);
            }
            case EA_GUARD -> {
                // Outer-front vertical shield invocation — keeps blade clear of face while channeling guard
                RigPose invoke = new RigPose(
                        0.22f, 0.06f, 0.0f,
                        -1.36f, 0.16f, 0.30f,
                        -1.32f, 0.38f, -0.18f,
                        0.28f,
                        1.32f, -0.18f, -0.28f);
                RigPose expand = new RigPose(
                        -0.14f, -0.04f, 0.0f,
                        -1.62f, 0.62f, 0.48f,
                        -1.20f, -0.48f, -0.44f,
                        -0.22f,
                        1.48f, 0.14f, -0.16f);
                yield threeBeat(base, invoke, expand, u, 0.24, 0.68);
            }
            case EB_READY -> {
                // High over-shoulder storm slash charge, offhand braced forward
                float trem = reduced ? 0f : 0.035f * (float) Math.sin(t * 2.4f);
                RigPose charge = new RigPose(
                        0.58f, -0.10f, 0.06f,
                        -2.32f + trem, 0.42f, 0.38f,
                        -1.24f, 0.38f, -0.16f,
                        0.44f,
                        1.24f, -0.22f, 0.28f);
                yield base.lerp(charge, (float) ThunderBladeKinematics.smooth(Math.min(1.0, u / 0.55)));
            }
            case EB_FIRE -> {
                // Direct charge-to-cleave release (eliminates 1-frame idle dip after EB_READY)
                RigPose wind = new RigPose(
                        0.58f, -0.10f, 0.06f,
                        -2.32f, 0.42f, 0.38f,
                        -1.24f, 0.38f, -0.16f,
                        0.44f,
                        1.24f, -0.22f, 0.28f);
                RigPose cleave = new RigPose(
                        -0.56f, 0.22f, -0.07f,
                        -0.58f, -0.78f, 0.28f,
                        -0.26f, -0.34f, -0.48f,
                        -0.48f,
                        2.06f, 0.30f, -0.38f);
                yield chargeRelease(wind, cleave, base, u, 0.50);
            }
            case RA_AIM -> {
                // Pointing left hand forward to mark storm zone while sword hovers charged at right
                RigPose aim = new RigPose(
                        0.28f, 0.04f, 0.02f,
                        -1.22f, 0.44f, 0.34f,
                        -1.52f, 0.18f, -0.12f,
                        0.26f,
                        1.44f, -0.12f, 0.14f);
                yield base.lerp(aim, (float) ThunderBladeKinematics.smooth(u));
            }
            case RA_FIRE -> {
                // Skyward decree held clearly outside right shoulder (never crossing face) -> downward snap
                RigPose aim = new RigPose(
                        0.28f, 0.04f, 0.02f,
                        -1.22f, 0.44f, 0.34f,
                        -1.52f, 0.18f, -0.12f,
                        0.26f,
                        1.44f, -0.12f, 0.14f);
                RigPose sky = new RigPose(
                        0.30f, -0.10f, 0.04f,
                        -2.54f, 0.36f, 0.34f,
                        -1.60f, 0.22f, -0.18f,
                        0.32f,
                        1.20f, -0.14f, 0.16f);
                RigPose decree = new RigPose(
                        -0.34f, 0.20f, -0.04f,
                        -0.96f, 0.08f, 0.26f,
                        -0.52f, -0.22f, -0.40f,
                        -0.36f,
                        1.92f, 0.12f, -0.16f);
                if (u <= 0.26) yield aim.lerp(sky, (float) ThunderBladeKinematics.smooth(u / 0.26));
                if (u <= 0.62) {
                    double f = (u - 0.26) / 0.36;
                    double snap = 1.0 - (1.0 - f) * (1.0 - f) * (1.0 - f);
                    yield sky.lerp(decree, (float) snap);
                }
                yield decree.lerp(base, (float) ThunderBladeKinematics.smooth((u - 0.62) / 0.38));
            }
            case RB_READY -> {
                // Ultimate Thunder Judgment windup: dramatic wide draw-back across body, offhand tracing blade
                float trem = reduced ? 0f : 0.04f * (float) Math.sin(t * 2.8f);
                RigPose draw = new RigPose(
                        0.68f, 0.08f, 0.09f,
                        -1.58f + trem, 0.94f, 0.62f,
                        -1.28f, 0.62f, -0.10f,
                        0.52f,
                        1.36f, -0.36f, 0.48f);
                yield base.lerp(draw, (float) ThunderBladeKinematics.smooth(Math.min(1.0, u / 0.62)));
            }
            case RB_FIRE -> {
                // Direct charge-to-120-degree horizontal execution sweep (no idle dip after RB_READY)
                RigPose wind = new RigPose(
                        0.68f, 0.08f, 0.09f,
                        -1.58f, 0.94f, 0.62f,
                        -1.28f, 0.62f, -0.10f,
                        0.52f,
                        1.36f, -0.36f, 0.48f);
                RigPose sweep = new RigPose(
                        -0.68f, 0.22f, -0.09f,
                        -1.26f, -0.94f, 0.40f,
                        -0.22f, -0.42f, -0.58f,
                        -0.54f,
                        1.82f, 0.42f, -0.54f);
                yield chargeRelease(wind, sweep, base, u, 0.54);
            }
            case NONE -> base;
        };
    }

    private static RigPose sampleInspect(RigPose base, double u) {
        // Present crossguard horizontally -> brush lightning along fuller with offhand -> upward discharge flick
        RigPose present = new RigPose(
                0.24f, 0.02f, 0.02f,
                -1.24f, -0.26f, 0.24f,
                -1.12f, 0.50f, -0.14f,
                0.14f,
                1.38f, -0.32f, 0.46f);
        RigPose brush = new RigPose(
                0.10f, -0.02f, -0.02f,
                -1.46f, 0.18f, 0.34f,
                -1.36f, 0.28f, -0.10f,
                0.12f,
                1.26f, 0.12f, -0.18f);
        RigPose flick = new RigPose(
                0.28f, -0.04f, 0.03f,
                -1.88f, 0.34f, 0.36f,
                -0.68f, 0.32f, -0.20f,
                0.18f,
                1.30f, -0.16f, 0.18f);
        if (u < 0.20) return base.lerp(present, (float) ThunderBladeKinematics.smooth(u / 0.20));
        if (u < 0.56) return present.lerp(brush, (float) ThunderBladeKinematics.smooth((u - 0.20) / 0.36));
        if (u < 0.78) return brush.lerp(flick, (float) ThunderBladeKinematics.smooth((u - 0.56) / 0.22));
        return flick.lerp(base, (float) ThunderBladeKinematics.smooth((u - 0.78) / 0.22));
    }

    private static RigPose chargeRelease(RigPose windup, RigPose strike, RigPose base, double u, double tStrike) {
        if (u <= tStrike) {
            double f = Math.clamp(u / Math.max(1e-4, tStrike), 0.0, 1.0);
            double snap = 1.0 - (1.0 - f) * (1.0 - f) * (1.0 - f);
            return windup.lerp(strike, (float) snap);
        }
        return strike.lerp(base, (float) ThunderBladeKinematics.smooth((u - tStrike) / Math.max(1e-4, 1.0 - tStrike)));
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose strike, double u, double tWind, double tHold) {
        if (u <= tWind) {
            return base.lerp(windup, (float) ThunderBladeKinematics.smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHold) {
            double f = Math.clamp((u - tWind) / Math.max(1e-4, tHold - tWind), 0.0, 1.0);
            double snap = 1.0 - (1.0 - f) * (1.0 - f) * (1.0 - f);
            return windup.lerp(strike, (float) snap);
        }
        return strike.lerp(base, (float) ThunderBladeKinematics.smooth((u - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    /** Exact sword arm-local transform matrix shared by submit() and GameTest blade-orientation checks. */
    public static Matrix4f swordArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        return new Matrix4f()
                .translate(armCenterX / 16f, 8.8f / 16f, -0.35f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE)
                .rotateY((float) (Math.PI * 0.5));
    }

    /** Applies Tianxing's third-person 12 px waist-pivoted skeletal posture in {@code WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = ThunderBladePoseTracker.sample(actor, partial);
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

        // Exact 12 px waist-pivoted torso compensation + shoulder welding so torso never detaches
        // from legs or arms during sprint lean, skyward R-A decree, or R-B 120° judgment cleave.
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
        model.head.yRot -= bodyYaw * 0.42f;

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - (float) Math.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + (float) Math.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + (float) Math.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + (float) Math.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - (float) Math.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - (float) Math.sin(bodyRoll) * 5.0f * ageScale;

        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * 0.45f;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * 0.30f;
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
     * Replaces vanilla third-person held item rendering with articulated fist-centred vertical-edge
     * Thunder Sword via {@link com.myriad.mixin.client.ShuoHeldLightMixin}.
     */
    public static boolean submit(
            ArmedModel<?> parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!item.is(ModItems.LEITINGJIAN.get())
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
        Snapshot snap = ThunderBladePoseTracker.sample(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        boolean slim = actor instanceof AbstractClientPlayer cp
                && cp.getSkin().model() == PlayerModelType.SLIM;

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            stack.mulPose(swordArmLocalMatrix(rig, left, slim));
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
