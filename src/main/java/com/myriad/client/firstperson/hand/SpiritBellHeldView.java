package com.myriad.client.firstperson.hand;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Action;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * Third-person waist-pivoted full-body skeletal rig and articulated suspended-bail bell renderer
 * for Yunsheng (灵契·云笙) holding {@code yunsheng_bell}.
 *
 * <p>The bell is suspended by its top jade bail ring directly through the clenched fist center,
 * with gravity-compensated pendulum physics so the flared celadon-gold bell hangs cleanly clear
 * of the ground in idle, trails aerodynamically during sprint/dash, and swings expressively
 * across every basic, Q/W/E-A/E-B/R-A/R-B skill, and third-person inspect.
 */
public final class SpiritBellHeldView {
    // Scaled cleanly so the full bell (~1.73b raw -> 0.90b rendered) clears the ground with margin.
    public static final float TP_BELL_SCALE = 0.52f;
    // Top jade ring center in yunsheng_bell.json (16 units = 1 block, origin 8,8,8).
    private static final float RING_X = SpiritBellKinematics.RING_PIVOT_X;
    private static final float RING_Y = SpiritBellKinematics.RING_PIVOT_Y;

    public record RigPose(
            float bodyYaw, float bodyPitch, float bodyRoll,
            float mainX, float mainY, float mainZ,
            float offX, float offY, float offZ,
            float stride,
            float bellSwingPitch, float bellSwingRoll, float bellYaw) {

        // Graceful raised-lantern ready stance: right arm lifted ~52 deg forward & abducted cleanly outward
        // so the jade bail hangs well clear of both thigh and ground.
        public static final RigPose IDLE = new RigPose(
                0.14f, 0.03f, -0.02f,
                -0.90f, 0.08f, 0.36f,
                -0.34f, 0.18f, -0.22f,
                0.14f,
                0.05f, 0.06f, 0.36f);

        public RigPose lerp(RigPose o, float k) {
            float t = Math.clamp(k, 0f, 1f);
            return new RigPose(
                    Mth.lerp(t, bodyYaw, o.bodyYaw),
                    Mth.lerp(t, bodyPitch, o.bodyPitch),
                    Mth.lerp(t, bodyRoll, o.bodyRoll),
                    Mth.lerp(t, mainX, o.mainX),
                    Mth.lerp(t, mainY, o.mainY),
                    Mth.lerp(t, mainZ, o.mainZ),
                    Mth.lerp(t, offX, o.offX),
                    Mth.lerp(t, offY, o.offY),
                    Mth.lerp(t, offZ, o.offZ),
                    Mth.lerp(t, stride, o.stride),
                    Mth.lerp(t, bellSwingPitch, o.bellSwingPitch),
                    Mth.lerp(t, bellSwingRoll, o.bellSwingRoll),
                    Mth.lerp(t, bellYaw, o.bellYaw));
        }
    }

    private SpiritBellHeldView() {}

    /** Pure deterministic right-hand-authored third-person rig sampler. */
    public static RigPose sampleRig(Snapshot snap, float walkPos, float walkSpeed, float time, boolean reduced) {
        float breath = reduced ? 0f : (float) Math.sin(time * 0.105f);
        float pend = reduced ? 0f : (float) Math.sin(time * 0.105f - 0.55f);
        float s = (float) Math.clamp(snap.sprintWeight(), 0.0, 1.0);

        RigPose ready = new RigPose(
                0.14f,
                0.03f + breath * 0.015f,
                -0.02f,
                -0.90f + breath * 0.035f,
                0.08f,
                0.36f + breath * 0.02f,
                -0.34f - breath * 0.03f,
                0.18f,
                -0.22f - breath * 0.015f,
                0.14f,
                0.05f + pend * 0.05f,
                0.06f + pend * 0.04f,
                0.36f);

        float runWave = (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        // Aerodynamic glide sprint: torso leans forward, bell arm swept cleanly back & outward with trailing pendulum.
        RigPose sprint = new RigPose(
                0.12f - runWave * 0.08f,
                0.12f,
                -0.03f,
                0.22f + runWave * 0.12f,
                0.16f,
                0.56f,
                -0.54f - runWave * 0.30f,
                -0.20f,
                -0.36f,
                0.24f,
                0.68f + runWave * 0.10f,
                0.16f,
                0.24f);

        RigPose base = ready.lerp(sprint, s);

        if (walkSpeed > 0.02f && s < 0.95f && snap.action() == Action.NONE && snap.inspectProgress() < 0.0) {
            float w = Math.min(1f, walkSpeed) * (1f - s);
            base = new RigPose(
                    base.bodyYaw + runWave * 0.07f * w,
                    base.bodyPitch + 0.05f * w,
                    base.bodyRoll,
                    base.mainX + runWave * 0.14f * w,
                    base.mainY,
                    base.mainZ + 0.05f * w,
                    base.offX - runWave * 0.34f * w,
                    base.offY,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.bellSwingPitch + (0.14f + runWave * 0.16f) * w,
                    base.bellSwingRoll,
                    base.bellYaw);
        }

        if (snap.inspectProgress() >= 0.0) {
            return sampleInspect(base, snap.inspectProgress(), reduced);
        }
        if (snap.action() != Action.NONE) {
            RigPose cur = sampleAction(base, snap.action(), snap.actionProgress(), time, reduced);
            if (snap.blendAlpha() < 0.999) {
                RigPose prev = snap.previousAction() == Action.NONE
                        ? base
                        : sampleAction(base, snap.previousAction(), snap.previousProgress(), time, reduced);
                return prev.lerp(cur, (float) SpiritBellKinematics.smoother(snap.blendAlpha()));
            }
            return cur;
        }
        if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            RigPose prev = sampleAction(base, snap.previousAction(), snap.previousProgress(), time, reduced);
            return prev.lerp(base, (float) SpiritBellKinematics.smoother(snap.blendAlpha()));
        }
        return base;
    }

    private static RigPose sampleInspect(RigPose base, double u, boolean reduced) {
        float env = (float) (SpiritBellKinematics.smoother(Math.min(1.0, u / 0.16))
                * (1.0 - SpiritBellKinematics.smoother((u - 0.82) / 0.18)));
        float sway = reduced ? 0f : (float) Math.sin(u * Math.PI * 3.0);
        // Lift bell elegantly in front-right so ribs and tassel are clearly readable; offhand frames below.
        RigPose pose = new RigPose(
                -0.16f + 0.06f * sway,
                0.05f,
                0.04f,
                -1.36f - 0.08f * Math.abs(sway),
                -0.28f + 0.14f * sway,
                0.28f,
                -1.08f,
                0.42f,
                0.06f,
                0.10f,
                -0.14f + 0.16f * sway,
                0.24f * sway,
                0.55f + 0.85f * (float) Math.sin(Math.PI * Math.clamp((u - 0.14) / 0.72, 0.0, 1.0)));
        return base.lerp(pose, env);
    }

    private static RigPose sampleAction(RigPose base, Action action, double u, float time, boolean reduced) {
        float t = (float) Math.clamp(u, 0.0, 1.0);
        return switch (action) {
            case BASIC_1 -> threeBeat(base,
                    new RigPose(0.28f, 0.04f, -0.04f, -1.24f, 0.18f, 0.68f, -0.52f, 0.20f, -0.32f, 0.18f, 0.36f, 0.24f, 0.28f),
                    new RigPose(-0.24f, 0.08f, 0.04f, -1.48f, -0.22f, 0.48f, -0.88f, -0.18f, -0.44f, 0.28f, -0.68f, -0.28f, -0.35f),
                    new RigPose(0.08f, 0.04f, 0.00f, -1.04f, 0.04f, 0.42f, -0.44f, 0.14f, -0.26f, 0.18f, 0.28f, 0.12f, 0.26f),
                    t, 0.18f, 0.44f, 0.72f);

            case BASIC_2 -> threeBeat(base,
                    new RigPose(-0.26f, 0.05f, 0.04f, -1.16f, -0.28f, 0.26f, -0.82f, 0.28f, -0.24f, 0.18f, -0.26f, -0.28f, -0.32f),
                    new RigPose(0.38f, 0.06f, -0.05f, -1.36f, 0.32f, 0.84f, -0.96f, -0.28f, -0.56f, 0.30f, 0.54f, 0.42f, 0.56f),
                    new RigPose(0.18f, 0.03f, -0.02f, -1.02f, 0.12f, 0.48f, -0.46f, 0.16f, -0.28f, 0.16f, -0.16f, -0.08f, 0.30f),
                    t, 0.18f, 0.44f, 0.72f);

            case BASIC_3 -> threeBeat(base,
                    new RigPose(0.32f, -0.04f, -0.05f, -1.72f, 0.16f, 0.92f, -1.18f, 0.18f, -0.56f, 0.22f, 0.38f, 0.28f, 0.42f),
                    new RigPose(-0.34f, 0.14f, 0.05f, -1.32f, -0.20f, 0.58f, -1.02f, -0.30f, -0.62f, 0.34f, -0.78f, -0.36f, -0.45f),
                    new RigPose(0.08f, 0.04f, 0.00f, -1.02f, 0.08f, 0.44f, -0.48f, 0.14f, -0.28f, 0.18f, 0.30f, 0.14f, 0.28f),
                    t, 0.20f, 0.46f, 0.74f);

            case Q_ENEMY -> threeBeat(base,
                    new RigPose(0.38f, 0.04f, -0.05f, -1.38f, 0.26f, 0.78f, -1.08f, 0.16f, -0.46f, 0.24f, 0.44f, 0.28f, 0.28f),
                    new RigPose(-0.34f, 0.16f, 0.04f, -1.62f, -0.14f, 0.54f, -1.56f, 0.12f, -0.38f, 0.36f, -0.82f, -0.24f, -0.38f),
                    new RigPose(0.06f, 0.05f, 0.00f, -1.12f, 0.04f, 0.42f, -0.70f, 0.14f, -0.26f, 0.20f, 0.24f, 0.08f, 0.24f),
                    t, 0.18f, 0.46f, 0.74f);

            case Q_ALLY -> threeBeat(base,
                    new RigPose(-0.16f, 0.04f, 0.03f, -1.12f, -0.26f, 0.24f, -1.16f, 0.52f, 0.12f, 0.14f, -0.14f, -0.18f, 0.46f),
                    new RigPose(0.20f, -0.06f, -0.04f, -1.74f, 0.12f, 0.84f, -1.14f, 0.56f, -0.18f, 0.20f, -0.26f, 0.34f, 0.68f),
                    new RigPose(0.12f, 0.00f, -0.02f, -1.24f, 0.08f, 0.46f, -0.78f, 0.24f, -0.26f, 0.14f, 0.12f, 0.08f, 0.34f),
                    t, 0.18f, 0.48f, 0.76f);

            case W_CAST -> threeBeat(base,
                    new RigPose(0.24f, 0.06f, -0.03f, -1.24f, 0.16f, 0.62f, -1.22f, 0.22f, -0.34f, 0.20f, 0.28f, 0.20f, 0.20f),
                    new RigPose(-0.30f, 0.14f, 0.04f, -1.62f, -0.18f, 0.50f, -1.62f, 0.16f, -0.30f, 0.32f, -0.72f, -0.22f, -0.30f),
                    new RigPose(-0.06f, 0.06f, 0.01f, -1.24f, -0.06f, 0.42f, -1.04f, 0.16f, -0.24f, 0.20f, -0.12f, -0.06f, 0.18f),
                    t, 0.18f, 0.46f, 0.74f);

            case W_TUG -> threeBeat(base,
                    new RigPose(-0.24f, 0.10f, 0.03f, -1.56f, -0.14f, 0.44f, -1.48f, 0.18f, -0.28f, 0.26f, -0.46f, -0.16f, -0.22f),
                    new RigPose(0.46f, -0.10f, -0.06f, -0.94f, 0.28f, 0.88f, -0.82f, -0.34f, -0.66f, 0.36f, 0.78f, 0.44f, 0.52f),
                    new RigPose(0.20f, 0.00f, -0.02f, -1.00f, 0.10f, 0.46f, -0.54f, 0.10f, -0.28f, 0.18f, -0.16f, -0.08f, 0.28f),
                    t, 0.16f, 0.44f, 0.72f);

            case EA_AIM -> {
                float bob = reduced ? 0f : (float) Math.sin(time * 0.18f) * 0.04f;
                yield new RigPose(0.10f, 0.04f, -0.02f,
                        -1.52f + bob, 0.06f, 0.58f,
                        -1.26f - bob, 0.22f, -0.40f,
                        0.16f, -0.12f, 0.10f, 0.34f);
            }

            case EA_CAST -> threeBeat(base,
                    new RigPose(0.18f, -0.04f, -0.03f, -1.78f, 0.12f, 0.84f, -1.56f, 0.18f, -0.54f, 0.18f, 0.26f, 0.22f, 0.42f),
                    new RigPose(-0.18f, 0.18f, 0.03f, -1.10f, -0.08f, 0.58f, -1.32f, 0.14f, -0.42f, 0.28f, -0.68f, -0.18f, -0.22f),
                    new RigPose(0.08f, 0.06f, 0.00f, -1.08f, 0.04f, 0.42f, -0.76f, 0.14f, -0.28f, 0.18f, 0.18f, 0.08f, 0.26f),
                    t, 0.18f, 0.48f, 0.74f);

            case EB_AIM -> {
                float bob = reduced ? 0f : (float) Math.sin(time * 0.20f) * 0.04f;
                yield new RigPose(0.22f, 0.12f, -0.03f,
                        -1.20f + bob, 0.14f, 0.62f,
                        -1.10f, 0.22f, -0.44f,
                        0.26f, 0.14f, 0.14f, 0.28f);
            }

            case EB_DASH -> {
                float flutter = reduced ? 0f : (float) Math.sin(time * 0.55f) * 0.06f;
                // Wide soaring crane-wing cloud glide: torso pitched forward, both arms swept back & wide, bell trailing.
                yield new RigPose(0.14f, 0.36f, -0.05f,
                        0.58f + flutter, 0.24f, 0.82f,
                        0.42f - flutter, -0.28f, -0.82f,
                        0.40f, 0.82f + flutter, 0.28f, 0.30f);
            }

            case EB_LAND -> twoBeat(
                    new RigPose(0.14f, 0.30f, -0.04f, 0.20f, 0.24f, 0.76f, 0.10f, -0.28f, -0.74f, 0.32f, 0.62f, 0.22f, 0.26f),
                    new RigPose(-0.14f, 0.06f, 0.02f, -1.68f, 0.16f, 0.88f, -1.58f, -0.22f, -0.84f, 0.24f, -0.42f, -0.26f, 0.52f),
                    new RigPose(0.10f, 0.04f, -0.01f, -1.08f, 0.08f, 0.46f, -0.64f, 0.10f, -0.32f, 0.16f, 0.18f, 0.10f, 0.30f),
                    base, t, 0.28f, 0.64f);

            case RA_AIM -> {
                float bob = reduced ? 0f : (float) Math.sin(time * 0.18f) * 0.04f;
                yield new RigPose(0.12f, 0.00f, -0.02f,
                        -1.56f + bob, 0.10f, 0.66f,
                        -1.36f - bob, 0.18f, -0.48f,
                        0.16f, -0.10f, 0.12f, 0.36f);
            }

            case RA_CHORUS -> {
                // High lateral ritual ringing: right arm raised high & wide outside the right shoulder so the
                // suspended bell rings in open space beside the head (never crossing the face!).
                float lift = (float) SpiritBellKinematics.smoother(t);
                float osc = reduced ? 0f : (float) Math.sin(t * Math.PI * 5.0);
                float amp = 0.24f * (0.45f + 0.55f * lift);
                yield new RigPose(
                        0.16f + osc * 0.12f,
                        -0.06f * lift,
                        -0.05f + osc * 0.05f,
                        -1.64f - 0.14f * lift + osc * 0.10f,
                        -0.24f + osc * 0.18f,
                        0.96f + 0.14f * lift + osc * 0.14f,
                        -1.46f - 0.16f * lift,
                        -0.28f,
                        -0.78f - 0.12f * lift,
                        0.20f,
                        -0.14f + osc * amp * 1.4f,
                        osc * amp * 2.4f,
                        0.48f + osc * 0.52f);
            }

            case RA_BURST -> threeBeat(base,
                    new RigPose(0.24f, -0.08f, -0.05f, -1.82f, -0.22f, 1.08f, -1.72f, -0.28f, -0.88f, 0.24f, -0.22f, 0.30f, 0.64f),
                    new RigPose(-0.32f, 0.12f, 0.05f, -1.54f, 0.22f, 1.04f, -1.48f, -0.36f, -0.92f, 0.34f, -0.66f, -0.48f, -0.52f),
                    new RigPose(0.14f, 0.02f, -0.02f, -1.16f, 0.12f, 0.56f, -0.80f, -0.10f, -0.42f, 0.18f, 0.22f, 0.16f, 0.34f),
                    t, 0.16f, 0.46f, 0.74f);

            case RB_CAST -> threeBeat(base,
                    new RigPose(-0.14f, 0.04f, 0.02f, -1.28f, -0.18f, 0.42f, -1.28f, 0.28f, -0.24f, 0.16f, -0.14f, -0.12f, 0.42f),
                    new RigPose(0.18f, -0.08f, -0.04f, -1.78f, -0.18f, 0.98f, -1.66f, -0.30f, -0.88f, 0.22f, -0.24f, 0.34f, 0.72f),
                    new RigPose(0.12f, 0.00f, -0.02f, -1.24f, 0.10f, 0.52f, -0.96f, -0.10f, -0.46f, 0.16f, 0.14f, 0.08f, 0.34f),
                    t, 0.18f, 0.48f, 0.76f);

            case RB_RECAST -> threeBeat(base,
                    new RigPose(-0.24f, 0.10f, 0.04f, -1.56f, -0.14f, 0.50f, -1.52f, 0.20f, -0.36f, 0.26f, -0.46f, -0.20f, -0.26f),
                    new RigPose(0.42f, -0.08f, -0.06f, -1.62f, 0.24f, 0.96f, -1.42f, -0.34f, -0.82f, 0.34f, 0.66f, 0.42f, 0.58f),
                    new RigPose(0.16f, 0.02f, -0.02f, -1.10f, 0.08f, 0.48f, -0.72f, 0.06f, -0.34f, 0.18f, -0.14f, -0.06f, 0.30f),
                    t, 0.16f, 0.46f, 0.74f);

            case NONE -> base;
        };
    }

    private static RigPose threeBeat(RigPose start, RigPose prep, RigPose peak, RigPose follow,
                                     float t, float tPrep, float tPeak, float tFollow) {
        if (t < tPrep) return start.lerp(prep, (float) SpiritBellKinematics.smoother(t / tPrep));
        if (t < tPeak) return prep.lerp(peak, (float) SpiritBellKinematics.easeOutQuad((t - tPrep) / (tPeak - tPrep)));
        if (t < tFollow) return peak.lerp(follow, (float) SpiritBellKinematics.smoother((t - tPeak) / (tFollow - tPeak)));
        return follow.lerp(start, (float) SpiritBellKinematics.smoother((t - tFollow) / (1f - tFollow)));
    }

    private static RigPose twoBeat(RigPose start, RigPose peak, RigPose follow, RigPose end,
                                   float t, float tPeak, float tFollow) {
        if (t < tPeak) return start.lerp(peak, (float) SpiritBellKinematics.easeOutQuad(t / tPeak));
        if (t < tFollow) return peak.lerp(follow, (float) SpiritBellKinematics.smoother((t - tPeak) / (tFollow - tPeak)));
        return follow.lerp(end, (float) SpiritBellKinematics.smoother((t - tFollow) / (1f - tFollow)));
    }

    /** Waist-pivoted full-body third-person pose with shoulder welding. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        var track = SpiritBellPoseTracker.getOrCreate(actor.getId());
        boolean local = actor == Minecraft.getInstance().player;
        if (local) SpiritBellPoseTracker.syncLocal(actor);
        boolean stunned = local && ClientDataHolder.buffTicks("g1_stun") > 0;
        double now = state.ageInTicks;
        Snapshot snap = track.sample(now, actor.isSprinting(), stunned);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float sign = left ? -1f : 1f;
        RigPose raw = sampleRig(snap, state.walkAnimationPos, state.walkAnimationSpeed,
                state.ageInTicks, LobbyClient.reducedMotion());

        float bodyYaw = raw.bodyYaw * sign;
        float bodyPitch = raw.bodyPitch;
        float bodyRoll = raw.bodyRoll * sign;

        model.body.yRot = bodyYaw;
        model.body.xRot = bodyPitch;
        model.body.zRot = bodyRoll;

        // Waist-pivot torso (12 px height) & shoulder welding (prevents torso/shoulder detachment on lean/twist).
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;
        float waistDz = -12.0f * Mth.sin(bodyPitch) * ageScale;
        float waistDy = 12.0f * (1.0f - Mth.cos(bodyPitch)) * ageScale;
        float waistDx = 12.0f * Mth.sin(bodyRoll) * ageScale;

        model.body.x = waistDx;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;

        model.head.x = waistDx;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;
        model.head.yRot -= bodyYaw * 0.45f;
        if (snap.inspectProgress() >= 0.0) {
            float env = (float) Math.sin(Math.PI * snap.inspectProgress());
            model.head.xRot += 0.22f * env;
            model.head.yRot -= sign * 0.16f * env;
        }

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + Mth.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - Mth.sin(bodyRoll) * 5.0f * ageScale;

        var main = left ? model.leftArm : model.rightArm;
        var off = left ? model.rightArm : model.leftArm;

        main.xRot = raw.mainX;
        main.yRot = raw.mainY * sign;
        main.zRot = raw.mainZ * sign;

        if (actor.getOffhandItem().isEmpty()) {
            off.xRot = raw.offX;
            off.yRot = raw.offY * sign;
            off.zRot = raw.offZ * sign;
        }

        if (!state.isPassenger) {
            float stand = Math.clamp(1f - state.walkAnimationSpeed * 1.4f, 0f, 1f);
            float combatBlend = snap.action() != Action.NONE ? Math.max(stand, 0.72f) : stand;
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (sign * raw.stride * 0.30f - bodyPitch * 0.16f);
                model.leftLeg.xRot += combatBlend * (-sign * raw.stride * 0.30f + bodyPitch * 0.14f);
                model.rightLeg.yRot += combatBlend * bodyYaw * 0.24f;
                model.leftLeg.yRot += combatBlend * bodyYaw * 0.24f;
            }
        }
    }

    /**
     * Custom third-person suspended-bail {@code yunsheng_bell} submission replacing static
     * {@code ItemInHandLayer}: seats the top jade ring centered through the clenched fist
     * and applies gravity-compensated pendulum orientation + dynamic swing angles.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean submit(
            ArmedModel<?> model,
            ArmedEntityRenderState state,
            ItemStack item,
            HumanoidArm arm,
            PoseStack stack,
            SubmitNodeCollector collector,
            int light) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || arm != state.mainArm || !item.is(ModItems.YUNSHENG_BELL.get())
                || !(state instanceof AvatarRenderState avatar)
                || !(HeroStage.actor(avatar) instanceof LivingEntity actor)) {
            return false;
        }
        if (state.isInvisible || avatar.isSpectator
                || (actor != mc.player && !HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id))) {
            return true;
        }

        var track = SpiritBellPoseTracker.getOrCreate(actor.getId());
        boolean local = actor == mc.player;
        if (local) SpiritBellPoseTracker.syncLocal(actor);
        boolean stunned = local && ClientDataHolder.buffTicks("g1_stun") > 0;
        Snapshot snap = track.sample(state.ageInTicks, actor.isSprinting(), stunned);

        boolean left = arm == HumanoidArm.LEFT;
        float sign = left ? -1f : 1f;
        RigPose rig = sampleRig(snap, state.walkAnimationPos, state.walkAnimationSpeed,
                state.ageInTicks, LobbyClient.reducedMotion());

        stack.pushPose();
        try {
            ((ArmedModel) model).translateToHand(state, arm, stack);
            // Seat the top jade ring pivot centered firmly inside the clenched fist.
            stack.translate(sign * 0.016f, 0.625f, -0.052f);

            // Gravity-compensated suspended bail orientation:
            // translateToHand frame has +Y pointing down along the forearm, -Z forward.
            // Undoing arm rotations brings +Y vertical down; rotating PI around X flips model +Y
            // (top jade ring) upward so the bell hangs naturally downward from the fist.
            stack.rotate(Axis.ZP.rotation((-rig.mainZ + rig.bellSwingRoll) * sign));
            stack.rotate(Axis.XP.rotation(-rig.mainX + Mth.PI + rig.bellSwingPitch));
            stack.rotate(Axis.YP.rotation(rig.bellYaw * sign));

            stack.scale(TP_BELL_SCALE, TP_BELL_SCALE, TP_BELL_SCALE);
            stack.translate(-RING_X, -RING_Y, 0.0f);

            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
