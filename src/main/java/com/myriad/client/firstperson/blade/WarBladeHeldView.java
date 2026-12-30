package com.myriad.client.firstperson.blade;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Snapshot;
import com.myriad.client.firstperson.hand.WarBladeValorGeometry;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.EnemyHealthBars;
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
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person exact 3D Z-Y-X 12 px waist-pivoted vanguard skeletal rig and articulated
 * fist-centred heavy war-dao renderer for Chixiao (破军·赤霄 / {@code chixiao_blade}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right (clear of torso); {@code < 0}: sweeps inward across chest.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: twists right shoulder back; {@code < 0}: drives right shoulder forward.</li>
 *   <li>After {@code scale(s, -s, -s).rotateY(-PI/2)}, model {@code +X} (silver cutting edge) faces
 *       arm-local {@code -Z} (knuckle/forward side), model {@code -X} (valor spine locks) faces {@code +Z},
 *       and {@code wristPitch} remains strictly positive ({@code [0.95, 2.52] rad}) so the broad blade
 *       never swings backward into the forearm or shoulder during any transition.</li>
 * </ul>
 */
public final class WarBladeHeldView {
    public static final float HELD_SCALE_X = 0.94f;
    public static final float HELD_SCALE_Y = 1.0996226f;
    public static final float HELD_SCALE_Z = 0.94f;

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

    private WarBladeHeldView() {}

    /**
     * Exact 3D Z-Y-X waist pivot offset: keeps the torso's hip anchor {@code (0, 12, 0)} welded
     * strictly onto {@code (0, 12, 0)} for arbitrary combined yaw/pitch/roll rotations.
     */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        Quaternionf q = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f hip = new Vector3f(0f, 12.0f * ageScale, 0f);
        q.transform(hip);
        return new Vector3f(-hip.x, 12.0f * ageScale - hip.y, -hip.z);
    }

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.085f);
        float walkPos = snap.walkPos();
        float walkSpeed = snap.walkSpeed();
        float s = (float) Math.clamp(snap.sprintWeight(), 0.0, 1.0);
        float wg = (float) Math.clamp(snap.warGodWeight(), 0.0, 1.0);

        // 1. Commanding vanguard idle: squared martial stance with slight right-shoulder angle,
        //    heavy war-dao held cleanly outward-right (mainY > 0 & wristYaw > 0 clear torso/belly completely),
        //    free left arm bent in grounded vanguard guard.
        RigPose ready = new RigPose(
                0.22f + 0.06f * wg + 0.018f * breath,
                0.04f + 0.03f * wg,
                0.01f,
                -0.34f - 0.12f * wg + 0.024f * breath,
                0.34f + 0.06f * wg,
                0.26f + 0.05f * wg,
                -0.44f - 0.14f * wg - 0.02f * breath,
                0.24f,
                -0.20f - 0.04f * wg,
                0.22f + 0.08f * wg,
                1.64f - 0.08f * wg + 0.018f * breath,
                0.24f,
                0.08f);

        // 2. Heavy vanguard charge sprint: crisp forward lean (+0.30), heavy dao swept cleanly
        //    back-outward (mainX = +0.54, mainY = +0.36, mainZ = +0.46, wristPitch = +2.02)
        //    trailing clear of ground, thigh, tassets and dorsal war banner; offhand drives with stride.
        float runWave = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                0.28f - runWave * 0.08f,
                0.30f,
                -0.02f,
                0.54f + runWave * 0.10f,
                0.36f,
                0.46f,
                -0.96f - runWave * 0.38f,
                -0.14f,
                -0.24f,
                0.34f,
                2.02f + runWave * 0.04f,
                0.24f,
                -0.14f);

        RigPose base = ready.lerp(sprint, (float) WarBladeKinematics.smooth(s));

        // Walk locomotion blend when walking without sprinting/active skill
        if (walkSpeed > 0.02f && s < 0.95f && !snap.active() && snap.inspectProgress() < 0.0) {
            float w = Math.min(1f, walkSpeed) * (1f - s);
            base = new RigPose(
                    base.bodyYaw + runWave * 0.06f * w,
                    base.bodyPitch + 0.08f * w,
                    base.bodyRoll,
                    base.mainX + (0.16f + runWave * 0.14f) * w,
                    base.mainY + 0.05f * w,
                    base.mainZ + 0.08f * w,
                    base.offX - runWave * 0.30f * w,
                    base.offY - 0.12f * w,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.wristPitch + runWave * 0.04f * w,
                    base.wristYaw,
                    base.wristRoll);
        }

        if (snap.active()) {
            RigPose current = sampleCombat(base, snap.action(), snap.actionProgress(),
                    (float) snap.leapProgress(), wg, t, reduced);
            if (snap.blendAlpha() < 0.999) {
                RigPose from = snap.previousAction() != Action.NONE
                        ? sampleCombat(base, snap.previousAction(), snap.previousProgress(),
                                (float) snap.leapProgress(), wg, t, reduced)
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
            RigPose from = sampleCombat(base, snap.previousAction(), snap.previousProgress(),
                    (float) snap.leapProgress(), wg, t, reduced);
            return from.lerp(base, (float) snap.blendAlpha());
        }
        return base;
    }

    private static RigPose sampleCombat(RigPose base, Action action, double u, float leapProg,
                                        float wg, float t, boolean reduced) {
        float amp = 1.0f + 0.12f * wg;
        return switch (action) {
            case BASIC_1 -> {
                // High-right shoulder windup (mainY > 0 outward) -> weighty diagonal chop across torso (mainY < 0 inward)
                RigPose wind = new RigPose(
                        0.46f * amp, -0.06f, 0.05f,
                        -2.10f, 0.44f, 0.42f,
                        -0.66f, 0.40f, -0.18f,
                        0.36f,
                        1.32f, 0.18f, 0.20f);
                RigPose strike = new RigPose(
                        -0.46f * amp, 0.18f, -0.06f,
                        -0.48f, -0.58f, 0.22f,
                        -0.28f, -0.22f, -0.44f,
                        -0.38f,
                        2.04f, -0.24f, -0.32f);
                yield threeBeat(base, wind, strike, u, 0.17, 0.56);
            }
            case BASIC_2 -> {
                // Low-left coiled backhand (mainY < 0 inward) -> forceful rising outward cleave (mainY > 0 outward)
                RigPose wind = new RigPose(
                        -0.42f * amp, 0.14f, -0.05f,
                        -0.76f, -0.54f, 0.22f,
                        -0.44f, -0.18f, -0.38f,
                        -0.34f,
                        1.94f, -0.22f, -0.28f);
                RigPose strike = new RigPose(
                        0.48f * amp, 0.08f, 0.06f,
                        -1.36f, 0.68f, 0.46f,
                        -0.84f, 0.44f, -0.16f,
                        0.40f,
                        1.48f, 0.26f, 0.30f);
                yield threeBeat(base, wind, strike, u, 0.17, 0.56);
            }
            case BASIC_3 -> {
                // Broad horizontal war cleave: deep right-outward wind -> powerful cross-body sweep
                RigPose wind = new RigPose(
                        0.58f * amp, 0.06f, 0.08f,
                        -1.44f, 0.82f, 0.54f,
                        -1.08f, 0.58f, -0.12f,
                        0.46f,
                        1.44f, 0.32f, 0.42f);
                RigPose strike = new RigPose(
                        -0.58f * amp, 0.20f, -0.08f,
                        -1.06f, -0.72f, 0.32f,
                        -0.24f, -0.34f, -0.52f,
                        -0.48f,
                        1.84f, -0.34f, -0.44f);
                yield threeBeat(base, wind, strike, u, 0.19, 0.58);
            }
            case Q_WINDUP -> {
                // Mountain Cleave windup: two hands raising the heavy dao high overhead on right
                float trem = reduced ? 0f : 0.025f * (float) Math.sin(t * 2.2f);
                RigPose lift = new RigPose(
                        0.50f, -0.12f, 0.06f,
                        -2.46f + trem, 0.34f, 0.34f,
                        -2.08f + trem, 0.52f, -0.18f,
                        0.42f,
                        1.18f, 0.14f, 0.22f);
                yield base.lerp(lift, (float) WarBladeKinematics.smooth(Math.min(1.0, u / 0.45)));
            }
            case Q_CLEAVE -> {
                // Mountain Cleave strike: thunderous overhead-to-horizontal cleave
                RigPose high = new RigPose(
                        0.50f, -0.12f, 0.06f,
                        -2.46f, 0.34f, 0.34f,
                        -2.08f, 0.52f, -0.18f,
                        0.42f,
                        1.18f, 0.14f, 0.22f);
                RigPose cleave = new RigPose(
                        -0.54f, 0.26f, -0.07f,
                        -0.54f, -0.64f, 0.24f,
                        -0.36f, -0.30f, -0.48f,
                        -0.48f,
                        2.12f, -0.28f, -0.36f);
                yield chargeRelease(high, cleave, base, u, 0.54);
            }
            case W_DASH -> {
                // Soul Pursuit vanguard dash: aggressive low shoulder-barge lean with blade angled forward-right
                RigPose dash = new RigPose(
                        0.36f, 0.36f, -0.04f,
                        -0.32f, 0.44f, 0.42f,
                        -1.18f, 0.32f, -0.22f,
                        0.52f,
                        1.98f, 0.24f, -0.22f);
                yield base.lerp(dash, (float) WarBladeKinematics.smooth(Math.min(1.0, u / 0.30)));
            }
            case W_STOMP -> {
                // Soul Pursuit stomp shock: heavy planted knee-drop & outward blade sweep
                RigPose dash = new RigPose(
                        0.36f, 0.36f, -0.04f,
                        -0.32f, 0.44f, 0.42f,
                        -1.18f, 0.32f, -0.22f,
                        0.52f,
                        1.98f, 0.24f, -0.22f);
                RigPose stomp = new RigPose(
                        -0.26f, 0.24f, 0.04f,
                        -0.96f, 0.54f, 0.38f,
                        -0.82f, -0.36f, -0.44f,
                        -0.42f,
                        1.82f, 0.22f, 0.18f);
                yield chargeRelease(dash, stomp, base, u, 0.52);
            }
            case EA_BRACE -> {
                // Crimson Parry 16t iron-wall horizontal guard: planted stance, right arm draws inward across chest (mainY < 0),
                // left forearm reaches inward (offY > 0) to brace spine/crossguard (true two-hand horizontal parry).
                float trem = reduced ? 0f : 0.018f * (float) Math.sin(t * 2.0f);
                RigPose guard = new RigPose(
                        0.32f, 0.14f, 0.03f,
                        -1.24f + trem, -0.44f, 0.24f,
                        -1.24f - trem, 0.66f, -0.14f,
                        0.46f,
                        1.48f, -0.34f, 0.86f);
                yield base.lerp(guard, (float) WarBladeKinematics.smooth(Math.min(1.0, u / 0.20)));
            }
            case EA_COUNTER -> {
                // Crimson Parry explosive counterwave: bursts out of horizontal guard into wide left-to-right horizontal sweep
                RigPose guard = new RigPose(
                        0.32f, 0.14f, 0.03f,
                        -1.24f, -0.44f, 0.24f,
                        -1.24f, 0.66f, -0.14f,
                        0.46f,
                        1.48f, -0.34f, 0.86f);
                RigPose burst = new RigPose(
                        -0.56f, 0.18f, -0.07f,
                        -1.22f, 0.84f, 0.54f,
                        -0.36f, -0.44f, -0.54f,
                        -0.50f,
                        1.72f, 0.34f, -0.46f);
                yield chargeRelease(guard, burst, base, u, 0.54);
            }
            case EB_WAVE -> {
                // Rending Wave: deep right-outward draw -> whipping crescent horizontal slash launching blade wave
                RigPose draw = new RigPose(
                        0.58f, 0.10f, 0.06f,
                        -0.88f, 0.82f, 0.48f,
                        -0.96f, 0.54f, -0.16f,
                        0.44f,
                        1.52f, 0.30f, 0.38f);
                RigPose release = new RigPose(
                        -0.52f, 0.18f, -0.07f,
                        -1.22f, -0.74f, 0.32f,
                        -0.30f, -0.34f, -0.52f,
                        -0.46f,
                        1.78f, -0.32f, -0.42f);
                yield threeBeat(base, draw, release, u, 0.18, 0.56);
            }
            case RA_AIM -> {
                // Unreturning Leap selection: coiled low-crouch spring readiness
                RigPose coil = new RigPose(
                        0.32f, 0.22f, 0.02f,
                        -0.78f, 0.42f, 0.34f,
                        -0.88f, 0.34f, -0.24f,
                        0.42f,
                        1.68f, 0.18f, 0.16f);
                yield base.lerp(coil, (float) WarBladeKinematics.smooth(Math.min(1.0, u / 0.30)));
            }
            case RA_LEAP -> {
                // Unreturning Leap airborne: heroic two-hand overhead raise on ascent -> fierce diving overhead cock
                RigPose ascend = new RigPose(
                        0.18f, -0.16f, 0.02f,
                        -2.64f, 0.20f, 0.24f,
                        -2.38f, 0.42f, -0.18f,
                        0.48f,
                        1.10f, 0.08f, 0.12f);
                RigPose dive = new RigPose(
                        0.10f, 0.26f, 0.01f,
                        -2.42f, 0.16f, 0.22f,
                        -2.16f, 0.38f, -0.16f,
                        -0.34f,
                        1.26f, 0.06f, 0.08f);
                RigPose air = ascend.lerp(dive, (float) WarBladeKinematics.smooth((leapProg - 0.20) / 0.70));
                yield base.lerp(air, (float) WarBladeKinematics.smooth(Math.min(1.0, u / 0.25)));
            }
            case RA_LAND -> {
                // Unreturning Leap earthbreaker landing: crushing overhead slam into the ground -> heavy heave up
                RigPose dive = new RigPose(
                        0.10f, 0.26f, 0.01f,
                        -2.42f, 0.16f, 0.22f,
                        -2.16f, 0.38f, -0.16f,
                        -0.34f,
                        1.26f, 0.06f, 0.08f);
                RigPose slam = new RigPose(
                        -0.28f, 0.38f, -0.04f,
                        -0.46f, -0.32f, 0.22f,
                        -0.56f, 0.34f, -0.26f,
                        0.52f,
                        2.18f, -0.14f, -0.16f);
                yield chargeRelease(dive, slam, base, u, 0.56);
            }
            case RB_ROAR -> {
                // War Blade (横刀镇岳): brace cross-chest -> proud chest-out martial roar raising dao outward-high
                RigPose brace = new RigPose(
                        0.26f, 0.14f, 0.02f,
                        -1.26f, -0.34f, 0.24f,
                        -1.22f, 0.56f, -0.16f,
                        0.38f,
                        1.42f, -0.28f, 0.56f);
                RigPose roar = new RigPose(
                        -0.22f, -0.14f, -0.04f,
                        -2.14f, 0.62f, 0.48f,
                        -1.18f, -0.46f, -0.52f,
                        0.46f,
                        1.34f, 0.22f, 0.20f);
                yield threeBeat(base, brace, roar, u, 0.24, 0.62);
            }
            case NONE -> base;
        };
    }

    private static RigPose sampleInspect(RigPose base, double u) {
        // 「点兵 · 逐格燃势」TP: present broad dao diagonally across torso -> inspect 4 copper locks -> heavy heft dip -> crisp settle
        RigPose present = new RigPose(
                0.20f, 0.02f, 0.02f,
                -1.28f, -0.24f, 0.24f,
                -1.18f, 0.52f, -0.16f,
                0.18f,
                1.34f, -0.30f, 0.44f);
        RigPose examine = new RigPose(
                0.08f, -0.02f, -0.02f,
                -1.44f, 0.10f, 0.30f,
                -1.34f, 0.34f, -0.12f,
                0.16f,
                1.24f, 0.14f, -0.20f);
        RigPose heft = new RigPose(
                0.28f, 0.08f, 0.03f,
                -0.86f, 0.36f, 0.34f,
                -0.66f, 0.28f, -0.22f,
                0.24f,
                1.92f, -0.10f, 0.12f);
        if (u < 0.22) return base.lerp(present, (float) WarBladeKinematics.smooth(u / 0.22));
        if (u < 0.58) return present.lerp(examine, (float) WarBladeKinematics.smooth((u - 0.22) / 0.36));
        if (u < 0.78) return examine.lerp(heft, (float) WarBladeKinematics.smooth((u - 0.58) / 0.20));
        return heft.lerp(base, (float) WarBladeKinematics.smooth((u - 0.78) / 0.22));
    }

    private static RigPose chargeRelease(RigPose windup, RigPose strike, RigPose base, double u, double tStrike) {
        if (u <= tStrike) {
            double f = Math.clamp(u / Math.max(1e-4, tStrike), 0.0, 1.0);
            double snap = 1.0 - (1.0 - f) * (1.0 - f) * (1.0 - f);
            return windup.lerp(strike, (float) snap);
        }
        return strike.lerp(base, (float) WarBladeKinematics.smooth((u - tStrike) / Math.max(1e-4, 1.0 - tStrike)));
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose strike, double u, double tWind, double tHold) {
        if (u <= tWind) {
            return base.lerp(windup, (float) WarBladeKinematics.smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHold) {
            double f = Math.clamp((u - tWind) / Math.max(1e-4, tHold - tWind), 0.0, 1.0);
            double snap = 1.0 - (1.0 - f) * (1.0 - f) * (1.0 - f);
            return windup.lerp(strike, (float) snap);
        }
        return strike.lerp(base, (float) WarBladeKinematics.smooth((u - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    /**
     * Exact war-dao arm-local transform matrix shared by {@link #submit} and {@code WarBladeMotionChecks}.
     * Centres {@code wrapped_grip} cleanly in the fist across both Wide (4 px) and Slim (3 px) skins,
     * with the silver cutting edge ({@code +X}) facing knuckle-forward ({@code -Z}) and spine locks ({@code -X})
     * facing cleanly upward/rearward.
     */
    public static Matrix4f bladeArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        return new Matrix4f()
                .translate(armCenterX / 16f, 9.0f / 16f, -0.45f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE_X, -HELD_SCALE_Y, -HELD_SCALE_Z)
                .rotateY((float) (-Math.PI * 0.5));
    }

    /** Applies Chixiao's exact 3D Z-Y-X 12 px waist-pivoted vanguard skeletal rig in {@code WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = WarBladePoseTracker.sample(actor, partial);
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

        // Exact 3D Z-Y-X 12 px waist-pivoted torso compensation + rigid-body shoulder/head welding.
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;
        Quaternionf torsoRot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f waist = waistOriginOffset(bodyYaw, bodyPitch, bodyRoll, ageScale);
        float crouchY = state.isCrouching ? 3.2f : 0f;

        model.body.x = waist.x;
        model.body.y = crouchY + waist.y;
        model.body.z = waist.z;

        Vector3f headOffset = torsoRot.transform(new Vector3f(0f, 0f, 0f));
        model.head.x = waist.x + headOffset.x;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waist.y + headOffset.y;
        model.head.z = waist.z + headOffset.z;
        model.head.yRot -= bodyYaw * 0.42f;

        Vector3f rightShoulder = torsoRot.transform(new Vector3f(-5.0f * ageScale, 2.0f * ageScale, 0f));
        Vector3f leftShoulder = torsoRot.transform(new Vector3f(5.0f * ageScale, 2.0f * ageScale, 0f));
        model.rightArm.x = waist.x + rightShoulder.x;
        model.rightArm.y = crouchY + waist.y + rightShoulder.y;
        model.rightArm.z = waist.z + rightShoulder.z;
        model.leftArm.x = waist.x + leftShoulder.x;
        model.leftArm.y = crouchY + waist.y + leftShoulder.y;
        model.leftArm.z = waist.z + leftShoulder.z;

        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * 0.22f;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * 0.30f;
            offArm.zRot = rig.offZ() * mirror;
        }

        // 78% pelvis & hip pivot follow so thighs stay flush beneath torso on deep martial twists.
        if (!state.isPassenger) {
            float pelvisYaw = bodyYaw * 0.78f;
            float cosP = (float) Math.cos(pelvisYaw);
            float sinP = (float) Math.sin(pelvisYaw);
            float hipX = 1.9f * ageScale;
            float hipY = (state.isCrouching ? 12.2f : 12.0f) * ageScale;
            model.rightLeg.x = -hipX * cosP;
            model.rightLeg.z = hipX * sinP;
            model.rightLeg.y = hipY;
            model.leftLeg.x = hipX * cosP;
            model.leftLeg.z = -hipX * sinP;
            model.leftLeg.y = hipY;
            model.rightLeg.yRot += pelvisYaw;
            model.leftLeg.yRot += pelvisYaw;

            float combatBlend = snap.active() ? 1.0f : Math.clamp(1.0f - snap.walkSpeed() * 1.4f, 0f, 1f);
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (rig.stride() * 0.36f * mirror + bodyPitch * 0.14f);
                model.leftLeg.xRot += combatBlend * (-rig.stride() * 0.36f * mirror + bodyPitch * 0.14f);
            }
        }
    }

    /**
     * Replaces vanilla third-person held item rendering for {@code chixiao_blade} via
     * {@link com.myriad.mixin.client.ShuoHeldLightMixin}, rendering both the weapon and its
     * spine Valor inlay geometry in the exact same articulated blade transform.
     */
    public static boolean submit(
            ArmedModel<?> parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!item.is(ModItems.CHIXIAO_BLADE.get())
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
        Snapshot snap = WarBladePoseTracker.sample(actor, partial);
        boolean reduced = LobbyClient.reducedMotion();
        RigPose rig = sampleRig(snap, reduced);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        boolean slim = actor instanceof AbstractClientPlayer cp
                && cp.getSkin().model() == PlayerModelType.SLIM;

        Matrix4f bladeM = bladeArmLocalMatrix(rig, left, slim);

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            stack.mulPose(bladeM);
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);

            // Render blade spine Valor inlays in the exact same blade-local space (zero drift).
            int valor = 0;
            int segments = 0;
            if (actor == mc.player) {
                if ("chixiao".equalsIgnoreCase(ClientDataHolder.characterId())) {
                    valor = ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR);
                    segments = ChixiaoValor.inlaySegments(valor);
                }
            } else {
                var sample = EnemyHealthBars.visible(actor);
                if (sample != null) {
                    segments = sample.inlays();
                    valor = segments == 4 ? 100 : segments == 3 ? 80 : segments == 2 ? 55 : segments == 1 ? 25 : 0;
                }
            }
            Matrix4f identity = new Matrix4f();
            if (snap.inspectProgress() >= 0.0) {
                AttackTrailRenderer.submit(stack, collector,
                        WarBladeValorGeometry.inspectMesh(identity, valor, snap.inspectProgress(), state.ageInTicks, reduced));
            } else if (segments > 0) {
                AttackTrailRenderer.submit(stack, collector,
                        WarBladeValorGeometry.segments(identity, segments, state.ageInTicks, reduced));
            }
        } finally {
            stack.popPose();
        }
        return true;
    }
}
