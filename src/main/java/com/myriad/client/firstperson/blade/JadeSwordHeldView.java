package com.myriad.client.firstperson.blade;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Action;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Snapshot;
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
 * Third-person waist-pivoted swordmaster skeletal rig and articulated wrist-mounted Returning Jian
 * renderer for Lingyuan (御剑宗师·凌渊, {@code lingyuan_sword}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right; {@code < 0}: sweeps inward across chest.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: twists right shoulder back; {@code < 0}: drives right shoulder forward.</li>
 *   <li>After {@code scale(0.88, -0.88, -0.88)}, {@code wristPitch} stays strictly positive
 *       ({@code [1.15, 2.40] rad}) across idle, sprint, combat, and inspect so blade-to-forearm
 *       interpolation never passes through {@code 0} (which would pierce the forearm or shoulder).</li>
 * </ul>
 */
public final class JadeSwordHeldView {
    public static final float HELD_SCALE = 0.88f;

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

    private JadeSwordHeldView() {}

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.085f);
        float walkPos = snap.walkPos();
        float walkSpeed = snap.walkSpeed();
        float s = (float) Math.clamp(snap.sprintWeight(), 0.0, 1.0);

        // 1. Poised Daoist swordmaster idle: slight right-shoulder angle, right hand relaxed slightly
        //    forward-outward with blade angled crisply forward-downward (mainX + wristPitch = 1.50 rad),
        //    free offhand held near chest in a subtle sword-finger guard (剑诀护势).
        RigPose ready = new RigPose(
                0.20f + 0.02f * breath,
                0.03f,
                0.01f,
                -0.42f + 0.03f * breath,
                0.18f,
                0.18f,
                -0.68f - 0.02f * breath,
                0.38f,
                -0.12f,
                0.18f,
                1.92f + 0.02f * breath,
                -0.08f,
                0.08f);

        // 2. Fleet swordmaster sprint: forward lean (+0.26), sword hand swept cleanly back-outward
        //    (mainX = +0.62, mainZ = +0.36, wristPitch = +2.34, wristYaw = +0.42) trailing the blade
        //    gracefully back-outward without crossing wristPitch = 0; offhand swings briskly in balance.
        float runWave = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                0.30f - runWave * 0.09f,
                0.26f,
                -0.02f,
                0.62f + runWave * 0.14f,
                0.28f,
                0.36f,
                -0.94f - runWave * 0.36f,
                -0.10f,
                -0.18f,
                0.34f,
                2.34f + runWave * 0.05f,
                0.42f,
                -0.22f);

        RigPose base = ready.lerp(sprint, (float) JadeSwordKinematics.smooth(s));

        if (walkSpeed > 0.02f && s < 0.95f && snap.action() == Action.NONE && snap.inspectProgress() < 0.0) {
            float w = Math.min(1f, walkSpeed) * (1f - s);
            base = new RigPose(
                    base.bodyYaw + runWave * 0.07f * w,
                    base.bodyPitch + 0.07f * w,
                    base.bodyRoll,
                    base.mainX + (0.14f + runWave * 0.16f) * w,
                    base.mainY + 0.04f * w,
                    base.mainZ + 0.06f * w,
                    base.offX - runWave * 0.32f * w,
                    base.offY - 0.14f * w,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.wristPitch + runWave * 0.05f * w,
                    base.wristYaw,
                    base.wristRoll);
        }

        if (snap.action() != Action.NONE) {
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

        return base;
    }

    private static RigPose sampleCombat(RigPose base, Action action, double p, float t, boolean reduced) {
        double u = Math.clamp(p, 0.0, 1.0);
        return switch (action) {
            // Basic 1 — 点云刺: coiled right shoulder -> crisp lunging sword thrust, offhand trails back.
            case BASIC_1 -> threeBeat(base,
                    new RigPose(0.44f, 0.08f, 0.02f, -0.52f, 0.34f, 0.24f, -0.82f, 0.44f, -0.10f, 0.26f, 1.98f, 0.12f, -0.06f),
                    new RigPose(-0.34f, 0.16f, -0.04f, -1.52f, -0.12f, 0.06f, 0.36f, -0.24f, -0.32f, 0.42f, 1.56f, -0.10f, 0.14f),
                    u, 0.16, 0.44);

            // Basic 2 — 拂云撩: low-left draw -> diagonal upward flourish across torso!
            case BASIC_2 -> threeBeat(base,
                    new RigPose(-0.36f, 0.12f, -0.04f, -0.88f, -0.44f, -0.10f, -0.42f, -0.18f, -0.24f, 0.32f, 1.92f, -0.34f, 0.32f),
                    new RigPose(0.46f, -0.06f, 0.06f, -1.96f, 0.44f, 0.34f, -0.92f, 0.48f, -0.08f, 0.38f, 1.62f, 0.26f, -0.28f),
                    u, 0.18, 0.48);

            // Basic 3 — 断浪劈: high overhead swordmaster draw -> sweeping diagonal cleave (Sword Heart wave)!
            case BASIC_3 -> threeBeat(base,
                    new RigPose(0.42f, -0.10f, 0.05f, -2.28f, 0.30f, 0.26f, -1.06f, 0.44f, -0.10f, 0.34f, 1.72f, 0.22f, -0.24f),
                    new RigPose(-0.48f, 0.20f, -0.06f, -0.96f, -0.48f, -0.14f, 0.24f, -0.28f, -0.36f, 0.48f, 2.08f, -0.34f, 0.34f),
                    u, 0.20, 0.50);

            // Q — 破云式: deep aerodynamic cloud-piercing dash thrust!
            case Q_DASH -> {
                RigPose dash = new RigPose(
                        -0.38f, 0.32f, -0.06f,
                        -1.56f, -0.10f, 0.08f,
                        0.48f, -0.26f, -0.36f,
                        0.52f,
                        1.58f, -0.08f, 0.10f);
                yield base.lerp(dash, (float) JadeSwordKinematics.snapOut(Math.min(1.0, u * 3.0)));
            }
            case Q_FINISH -> threeBeat(base,
                    new RigPose(-0.32f, 0.24f, -0.04f, -1.42f, -0.08f, 0.08f, 0.30f, -0.20f, -0.28f, 0.44f, 1.62f, -0.06f, 0.08f),
                    new RigPose(0.32f, 0.02f, 0.04f, -0.78f, 0.36f, 0.28f, -0.82f, 0.42f, -0.10f, 0.28f, 1.88f, 0.18f, -0.14f),
                    u, 0.16, 0.48);

            // W — 归剑化甲: vertical sword guard across chest while offhand sword-finger sweeps outward!
            case W_RECALL -> threeBeat(base,
                    new RigPose(-0.14f, 0.04f, 0.02f, -1.24f, -0.36f, -0.08f, -1.12f, 0.46f, 0.04f, 0.28f, 1.46f, -0.22f, 0.24f),
                    new RigPose(0.28f, -0.04f, 0.04f, -1.36f, 0.26f, 0.24f, -1.28f, -0.34f, -0.34f, 0.38f, 1.42f, 0.24f, -0.26f),
                    u, 0.22, 0.54);

            // E-A — 万剑诀: poised side-sword while offhand sword-finger snaps 3 rapid volleys!
            case EA_VOLLEY_0 -> threeBeat(base,
                    new RigPose(0.32f, 0.02f, 0.02f, -0.78f, 0.30f, 0.24f, -1.14f, 0.38f, -0.06f, 0.26f, 1.72f, 0.14f, -0.10f),
                    new RigPose(-0.22f, 0.06f, -0.03f, -1.28f, 0.10f, 0.14f, -1.58f, 0.08f, -0.08f, 0.32f, 1.54f, -0.08f, 0.08f),
                    u, 0.18, 0.48);
            case EA_VOLLEY_1 -> threeBeat(base,
                    new RigPose(0.36f, -0.02f, 0.03f, -0.96f, 0.36f, 0.28f, -1.26f, 0.32f, -0.10f, 0.28f, 1.62f, 0.18f, -0.14f),
                    new RigPose(-0.26f, 0.04f, -0.04f, -1.44f, 0.18f, 0.20f, -1.72f, -0.04f, -0.16f, 0.34f, 1.46f, -0.12f, 0.12f),
                    u, 0.18, 0.48);
            case EA_VOLLEY_2 -> threeBeat(base,
                    new RigPose(0.30f, 0.04f, 0.02f, -0.74f, 0.28f, 0.22f, -1.08f, 0.42f, -0.04f, 0.28f, 1.76f, 0.12f, -0.08f),
                    new RigPose(-0.30f, 0.10f, -0.04f, -1.48f, -0.06f, 0.10f, -1.62f, 0.14f, -0.06f, 0.36f, 1.58f, -0.14f, 0.16f),
                    u, 0.18, 0.50);

            // E-B — 定岳剑阵: measured aiming sword-seal -> decisive downward press anchoring formation!
            case EB_AIM -> {
                float sway = reduced ? 0f : 0.03f * (float) Math.sin(t * 0.20f);
                RigPose aim = new RigPose(
                        0.26f, 0.04f, 0.02f,
                        -1.12f + sway, 0.26f, 0.20f,
                        -1.46f - sway, 0.16f, -0.08f,
                        0.24f,
                        1.48f, 0.06f, -0.06f);
                yield base.lerp(aim, (float) JadeSwordKinematics.smooth(Math.min(1.0, u * 3.5)));
            }
            case EB_CAST -> threeBeat(base,
                    new RigPose(0.28f, -0.04f, 0.03f, -1.68f, 0.22f, 0.22f, -1.72f, 0.12f, -0.12f, 0.28f, 1.44f, 0.10f, -0.10f),
                    new RigPose(-0.18f, 0.14f, -0.03f, -0.84f, -0.12f, 0.08f, -0.96f, 0.24f, -0.06f, 0.38f, 1.98f, -0.12f, 0.14f),
                    u, 0.20, 0.52);

            // R-A — 三千归宗: grand radial sword-domain unfurl, plus crisp inward converge snap on recast!
            case RA_AIM -> {
                float sway = reduced ? 0f : 0.03f * (float) Math.sin(t * 0.22f);
                RigPose aim = new RigPose(
                        0.22f, -0.02f, 0.02f,
                        -1.34f + sway, 0.28f, 0.24f,
                        -1.56f - sway, 0.10f, -0.14f,
                        0.26f,
                        1.42f, 0.12f, -0.08f);
                yield base.lerp(aim, (float) JadeSwordKinematics.smooth(Math.min(1.0, u * 3.5)));
            }
            case RA_OPEN -> threeBeat(base,
                    new RigPose(0.18f, -0.08f, 0.02f, -2.06f, 0.18f, 0.20f, -1.96f, 0.14f, -0.12f, 0.30f, 1.46f, 0.08f, -0.08f),
                    new RigPose(0.32f, 0.06f, 0.04f, -1.32f, 0.52f, 0.44f, -1.38f, -0.46f, -0.42f, 0.46f, 1.56f, 0.26f, -0.24f),
                    u, 0.22, 0.54);
            case RA_CONVERGE -> threeBeat(base,
                    new RigPose(0.24f, 0.04f, 0.02f, -1.42f, 0.46f, 0.38f, -1.44f, -0.42f, -0.36f, 0.36f, 1.54f, 0.20f, -0.18f),
                    new RigPose(-0.24f, 0.14f, -0.03f, -1.14f, -0.38f, -0.06f, -1.18f, 0.46f, 0.06f, 0.44f, 1.72f, -0.26f, 0.26f),
                    u, 0.22, 0.54);

            // R-B — 一剑开天: dramatic skyward gather (arch back, sword raised outward-up to heaven!) -> thunderous chop!
            case RB_GATHER -> {
                float lift = (float) JadeSwordKinematics.smooth(u);
                float vib = reduced ? 0f : (0.015f + 0.025f * lift) * (float) Math.sin(t * 2.2f);
                RigPose low = new RigPose(
                        0.26f, -0.04f, 0.02f,
                        -1.76f, 0.22f, 0.20f,
                        -1.56f, 0.22f, -0.10f,
                        0.32f,
                        1.64f, 0.10f, -0.08f);
                RigPose peak = new RigPose(
                        0.34f, -0.16f, 0.04f,
                        -2.36f + vib, 0.28f, 0.26f,
                        -2.16f - vib, 0.20f, -0.18f,
                        0.42f,
                        1.68f, 0.14f, -0.12f);
                RigPose g = low.lerp(peak, lift);
                yield base.lerp(g, (float) JadeSwordKinematics.smooth(Math.min(1.0, u * 4.5 + 0.35)));
            }
            case RB_CHOP -> {
                float drop = (float) (u * u);
                RigPose peak = new RigPose(
                        0.34f, -0.16f, 0.04f,
                        -2.36f, 0.28f, 0.26f,
                        -2.16f, 0.20f, -0.18f,
                        0.42f,
                        1.68f, 0.14f, -0.12f);
                RigPose cleave = new RigPose(
                        -0.46f, 0.28f, -0.06f,
                        -0.78f, -0.34f, -0.10f,
                        0.32f, -0.26f, -0.34f,
                        0.56f,
                        2.12f, -0.26f, 0.28f);
                yield peak.lerp(cleave, drop);
            }
            case RB_IMPACT -> {
                RigPose cleave = new RigPose(
                        -0.46f, 0.28f, -0.06f,
                        -0.78f, -0.34f, -0.10f,
                        0.32f, -0.26f, -0.34f,
                        0.56f,
                        2.12f, -0.26f, 0.28f);
                RigPose settle = new RigPose(
                        -0.36f, 0.22f, -0.04f,
                        -0.62f, -0.22f, -0.04f,
                        0.18f, -0.16f, -0.24f,
                        0.48f,
                        2.18f, -0.18f, 0.18f);
                if (u < 0.34) {
                    yield cleave.lerp(settle, (float) JadeSwordKinematics.snapOut(u / 0.34));
                }
                yield settle.lerp(base, (float) JadeSwordKinematics.smooth((u - 0.34) / 0.66));
            }
            default -> base;
        };
    }

    private static RigPose sampleInspect(RigPose base, double u) {
        // 「脱手 · 御剑巡游」: raise sword obliquely before chest, offhand sweeps sword-finger guiding qi,
        // flourish roll, scouting point forward, then poised catch-return!
        RigPose admire = new RigPose(
                -0.22f, 0.04f, 0.03f,
                -1.36f, -0.44f, -0.08f,
                -1.26f, 0.56f, 0.08f,
                0.22f,
                1.44f, -0.34f, 0.30f);
        RigPose orbit = new RigPose(
                0.30f, -0.06f, 0.05f,
                -1.76f, 0.38f, 0.30f,
                -1.48f, 0.18f, -0.18f,
                0.26f,
                1.32f, 0.40f, -0.44f);
        RigPose dart = new RigPose(
                -0.26f, 0.10f, -0.03f,
                -1.56f, -0.08f, 0.08f,
                -0.96f, 0.48f, -0.04f,
                0.30f,
                1.52f, -0.12f, 0.12f);

        if (u < 0.18) {
            return base.lerp(admire, (float) JadeSwordKinematics.smooth(u / 0.18));
        }
        if (u < 0.50) {
            float f = (float) JadeSwordKinematics.smooth((u - 0.18) / 0.32);
            RigPose r = admire.lerp(orbit, f);
            float spin = (float) (Math.sin(f * Math.PI) * 0.75);
            return new RigPose(r.bodyYaw, r.bodyPitch, r.bodyRoll,
                    r.mainX, r.mainY, r.mainZ, r.offX, r.offY, r.offZ,
                    r.stride, r.wristPitch, r.wristYaw, r.wristRoll + spin);
        }
        if (u < 0.76) {
            return orbit.lerp(dart, (float) JadeSwordKinematics.smooth((u - 0.50) / 0.26));
        }
        return dart.lerp(base, (float) JadeSwordKinematics.smooth((u - 0.76) / 0.24));
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose strike, double u, double tWind, double tHold) {
        if (u <= tWind) {
            return base.lerp(windup, (float) JadeSwordKinematics.smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHold) {
            return windup.lerp(strike, (float) JadeSwordKinematics.snapOut((u - tWind) / Math.max(1e-4, tHold - tWind)));
        }
        return strike.lerp(base, (float) JadeSwordKinematics.smooth((u - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    /** Applies Lingyuan's third-person waist-pivoted skeletal posture in {@code WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = JadeSwordPoseTracker.sampleActor(actor, partial);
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
        // from legs or arms during sprint lean, skyward R-B gather, or cleave twists.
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
     * Replaces vanilla horizontal held rendering with articulated wrist-mounted Returning Jian
     * via {@link com.myriad.mixin.client.ShuoHeldLightMixin}.
     */
    public static boolean submit(
            ArmedModel<?> parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!item.is(ModItems.LINGYUAN_SWORD.get())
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
        Snapshot snap = JadeSwordPoseTracker.sampleActor(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        float mainSign = left ? 1f : -1f;
        boolean slim = actor instanceof AbstractClientPlayer cp
                && cp.getSkin().model() == PlayerModelType.SLIM;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            // Center the wrapped grip inside the fist (wide arm X center = +/-1.0 px, slim = +/-0.5 px;
            // palm center Y = 8.8 px, Z = -0.35 px) and rotate +90 deg around blade +Y so the cutting edges
            // and cloud crossguard stand vertically across the fist rather than lying flat like a paddle.
            stack.translate(armCenterX / 16f, 8.8f / 16f, -0.35f / 16f);
            stack.mulPose(new Matrix4f()
                    .rotateY(rig.wristYaw() * mirror)
                    .rotateZ(rig.wristRoll() * mirror)
                    .rotateX(rig.wristPitch())
                    .scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE)
                    .rotateY((float) (Math.PI * 0.5)));
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
