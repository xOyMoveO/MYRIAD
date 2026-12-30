package com.myriad.client.firstperson.hand;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.hand.InkBannerPoseTracker.Action;
import com.myriad.client.firstperson.hand.InkBannerPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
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
 * Third-person exact 3D Z-Y-X 12 px waist-pivoted skeletal rig and fist-centred upright banner
 * renderer for Xuanchen (玄阵·墨尘 / {@code zhenqi}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left, +Y = down, -Z = forward):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right (clear of torso); {@code < 0}: sweeps inward.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: twists right shoulder back; {@code < 0}: drives right shoulder forward.</li>
 *   <li>{@link #bannerArmLocalMatrix} maps model {@code +Y} (staff to finial) upward-forward and model
 *       {@code +Z} (calligraphy paper front face) forward with strictly positive determinant on both main arms.</li>
 * </ul>
 */
public final class InkHeldView {
    public static final float HELD_SCALE = 0.86f;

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
            float bannerSpin) {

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
                    lerpF(wristRoll, to.wristRoll, t),
                    lerpF(bannerSpin, to.bannerSpin, t));
        }

        private static float lerpF(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private InkHeldView() {}

    public static void reset() {
        InkBannerPoseTracker.reset();
    }

    public static void tick() {
        InkBannerPoseTracker.tick();
    }

    public static void receive(AbilityVfxPayload p) {
        InkBannerPoseTracker.receive(p);
    }

    /** Exact 3D Z-Y-X waist pivot compensation: keeps bottom of 12 px torso anchored over pelvis. */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        float h = 12.0f * ageScale;
        Quaternionf rot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f rotatedBottom = rot.transform(new Vector3f(0f, h, 0f));
        return new Vector3f(-rotatedBottom.x, h - rotatedBottom.y, -rotatedBottom.z);
    }

    /**
     * Exact banner arm-local transform matrix shared by {@link #submit} and {@code InkBannerMotionChecks}.
     * Centres the wrapped grip inside the fist on both Wide (4 px) and Slim (3 px) skins, keeps the
     * banner shaft upright/forward-angled and calligraphy face outward, with strictly positive determinant.
     */
    public static Matrix4f bannerArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        return new Matrix4f()
                .translate(armCenterX / 16f, 9.4f / 16f, -0.55f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE)
                .rotateY(rig.bannerSpin() * mirror);
    }

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative MotionChecks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.095f);

        // Scholarly upright formation-banner stance: right arm abducted outward (+0.20) with banner upright (+10 deg forward).
        RigPose idle = new RigPose(
                0.14f + 0.015f * breath,
                0.02f + 0.012f * breath,
                0.01f,
                -0.92f + 0.025f * breath,
                0.20f,
                0.14f,
                -0.34f - 0.02f * breath,
                0.16f,
                -0.10f,
                0.14f,
                1.08f + 0.015f * breath,
                0.08f,
                -0.04f,
                0f);

        // Brisk scholarly sprint: torso leans forward, right arm drops & abducts clear of hip while carrying banner forward-upward.
        float phase = reduced ? 0f : snap.walkPos() * 0.6662f;
        float speed = reduced ? 0f : Math.min(1f, snap.walkSpeed());
        float swing = (float) Math.sin(phase) * speed;
        RigPose sprint = new RigPose(
                0.24f - 0.06f * swing,
                0.105f + 0.012f * Math.abs(swing),
                0.03f,
                -0.14f + 0.10f * swing,
                0.42f,
                0.34f,
                -0.54f - 0.31f * swing,
                -0.10f,
                -0.18f,
                0.34f,
                0.94f + 0.04f * swing,
                0.22f,
                -0.18f,
                0f);

        float sprintBlend = (float) InkBannerPoseTracker.smooth(snap.sprintWeight());
        RigPose base = idle.lerp(sprint, sprintBlend);

        // Gentle walking cadence when strolling below sprint threshold.
        if (speed > 0.02f && sprintBlend < 0.95f && !snap.active() && snap.inspectProgress() < 0.0) {
            float w = speed * (1f - sprintBlend);
            base = new RigPose(
                    base.bodyYaw + 0.05f * swing * w,
                    base.bodyPitch + 0.05f * w,
                    base.bodyRoll,
                    base.mainX + 0.12f * swing * w,
                    base.mainY,
                    base.mainZ + 0.03f * w,
                    base.offX - 0.28f * swing * w,
                    base.offY,
                    base.offZ,
                    base.stride * (1f - 0.60f * w),
                    base.wristPitch + 0.04f * swing * w,
                    base.wristYaw,
                    base.wristRoll,
                    0f);
        }

        RigPose resolved;
        if (snap.active()) {
            RigPose cur = sampleActionRig(base, snap.action(), snap.actionProgress(), snap.channelProgress(), reduced);
            if (snap.blendAlpha() < 0.999) {
                RigPose from = snap.previousAction() != Action.NONE
                        ? sampleActionRig(base, snap.previousAction(), snap.previousProgress(), snap.channelProgress(), reduced)
                        : base;
                cur = from.lerp(cur, (float) snap.blendAlpha());
            }
            resolved = cur;
        } else if (snap.inspectProgress() >= 0.0) {
            resolved = sampleInspectRig(base, snap.inspectProgress());
        } else if (snap.inspectCancelAlpha() < 0.999) {
            resolved = sampleInspectRig(base, snap.inspectCancelFrom()).lerp(base, (float) snap.inspectCancelAlpha());
        } else if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            RigPose from = sampleActionRig(base, snap.previousAction(), snap.previousProgress(), snap.channelProgress(), reduced);
            resolved = from.lerp(base, (float) snap.blendAlpha());
        } else {
            resolved = base;
        }
        return reduced ? base.lerp(resolved, 0.72f) : resolved;
    }

    private static RigPose sampleActionRig(RigPose base, Action action, double p, double channelProg, boolean reduced) {
        double u = Math.clamp(p, 0.0, 1.0);
        return switch (action) {
            // Basic 1: crisp upright lift -> straight talisman send with offhand sword-finger point.
            case BASIC_1 -> threeBeat(base,
                    new RigPose(0.20f, -0.02f, 0.02f, -1.24f, 0.24f, 0.16f, -0.82f, 0.22f, -0.10f, 0.18f, 1.18f, 0.10f, -0.06f, 0f),
                    new RigPose(-0.20f, 0.08f, -0.02f, -1.42f, 0.06f, 0.08f, -1.18f, 0.30f, -0.06f, 0.24f, 1.94f, -0.06f, 0.06f, 0f),
                    u, 0.24, 0.56);

            // Basic 2: diagonal brush flick across outer arc -> sweeping talisman flick.
            case BASIC_2 -> threeBeat(base,
                    new RigPose(0.24f, 0.00f, 0.02f, -1.16f, 0.34f, 0.22f, -0.96f, 0.18f, -0.14f, 0.20f, 1.14f, 0.20f, -0.12f, 0f),
                    new RigPose(-0.26f, 0.06f, -0.03f, -1.28f, -0.02f, 0.18f, -1.04f, 0.42f, -0.04f, 0.26f, 1.74f, -0.22f, 0.18f, 0f),
                    u, 0.24, 0.56);

            // Basic 3: authoritative banner stamp-send with elevated offhand seal push.
            case BASIC_3 -> threeBeat(base,
                    new RigPose(-0.14f, -0.02f, -0.01f, -1.32f, 0.14f, 0.12f, -0.78f, 0.28f, -0.08f, 0.20f, 1.26f, -0.10f, 0.08f, 0f),
                    new RigPose(0.22f, 0.12f, 0.03f, -1.18f, 0.36f, 0.24f, -1.28f, 0.22f, -0.10f, 0.28f, 1.66f, 0.18f, -0.14f, 0f),
                    u, 0.25, 0.58);

            // Q Spirit Bind: poised gather -> forceful forward bind-talisman drive.
            case Q_BIND -> threeBeat(base,
                    new RigPose(0.26f, 0.00f, 0.02f, -1.30f, 0.26f, 0.18f, -0.94f, 0.24f, -0.12f, 0.22f, 1.24f, 0.12f, -0.08f, 0f),
                    new RigPose(-0.26f, 0.12f, -0.03f, -1.52f, 0.04f, 0.08f, -1.36f, 0.22f, -0.06f, 0.34f, 2.06f, -0.08f, 0.08f, 0f),
                    u, 0.22, 0.56);

            // W Paired Portal Aim: upright banner sightline calibration with offhand measuring distance.
            case W_AIM -> {
                RigPose aim = new RigPose(
                        0.16f, 0.02f, 0.01f,
                        -1.12f, 0.24f, 0.16f,
                        -1.10f, 0.20f, -0.10f,
                        0.18f,
                        1.18f, 0.06f, -0.06f, 0f);
                yield base.lerp(aim, (float) InkBannerPoseTracker.smooth(Math.min(1.0, u / 0.24)));
            }

            // W Paired Portal Release: twin-pillar parting sweep opening the linked ink gates.
            case W_GATE -> threeBeat(base,
                    new RigPose(0.06f, 0.04f, 0.00f, -1.24f, 0.06f, 0.10f, -1.18f, 0.26f, -0.04f, 0.20f, 1.22f, -0.06f, 0.04f, 0f),
                    new RigPose(0.14f, -0.04f, 0.02f, -1.32f, 0.44f, 0.30f, -1.28f, -0.36f, -0.28f, 0.30f, 1.36f, 0.22f, -0.18f, 0f),
                    u, 0.20, 0.58);

            // E-A Ink Bolt Volley Windup: compact focused ink gather.
            case EA_WINDUP -> {
                RigPose gather = new RigPose(
                        0.20f, 0.04f, 0.02f,
                        -1.22f, 0.16f, 0.14f,
                        -1.08f, 0.32f, -0.08f,
                        0.20f,
                        1.18f, 0.08f, -0.06f, 0f);
                yield base.lerp(gather, (float) InkBannerPoseTracker.smooth(Math.min(1.0, u / 0.28)));
            }

            // E-A Ink Bolt Volley Release: crisp rapid bolt launch.
            case EA_VOLLEY -> threeBeat(base,
                    new RigPose(0.18f, 0.02f, 0.02f, -1.24f, 0.22f, 0.16f, -1.04f, 0.28f, -0.10f, 0.20f, 1.20f, 0.10f, -0.06f, 0f),
                    new RigPose(-0.22f, 0.08f, -0.02f, -1.44f, 0.08f, 0.10f, -1.26f, 0.26f, -0.08f, 0.26f, 1.96f, -0.10f, 0.08f, 0f),
                    u, 0.20, 0.54);

            // E-A Self Ward: inward offhand shield seal while banner stands guardian upright.
            case EA_SELF -> threeBeat(base,
                    new RigPose(0.14f, 0.02f, 0.01f, -1.16f, 0.22f, 0.16f, -0.92f, 0.24f, -0.08f, 0.16f, 1.16f, 0.06f, -0.04f, 0f),
                    new RigPose(0.06f, 0.04f, 0.01f, -1.04f, 0.24f, 0.18f, -0.98f, 0.50f, 0.04f, 0.18f, 1.12f, 0.04f, -0.06f, 0f),
                    u, 0.22, 0.58);

            // E-B Protection Array Aim: poised protective sighting stance.
            case EB_AIM -> {
                RigPose aim = new RigPose(
                        0.12f, 0.04f, 0.01f,
                        -1.08f, 0.24f, 0.16f,
                        -1.02f, 0.30f, -0.08f,
                        0.20f,
                        1.16f, 0.06f, -0.06f, 0f);
                yield base.lerp(aim, (float) InkBannerPoseTracker.smooth(Math.min(1.0, u / 0.24)));
            }

            // E-B Protection Array Release: grounded downward banner anchor & protective ward sweep.
            case EB_GUARD -> threeBeat(base,
                    new RigPose(0.16f, -0.02f, 0.02f, -1.36f, 0.22f, 0.18f, -1.18f, 0.26f, -0.10f, 0.22f, 1.32f, 0.08f, -0.06f, 0f),
                    new RigPose(-0.08f, 0.12f, -0.01f, -1.02f, 0.36f, 0.24f, -1.08f, -0.24f, -0.20f, 0.32f, 1.18f, 0.16f, -0.12f, 0f),
                    u, 0.24, 0.60);

            // R-A Heaven Cover Array Windup: progressive 16-tick skyward banner raise & seal convergence clear of face.
            case RA_WINDUP -> {
                float cp = (float) InkBannerPoseTracker.smooth(channelProg);
                RigPose start = new RigPose(
                        0.10f, 0.04f, 0.01f,
                        -1.12f, 0.24f, 0.18f,
                        -1.04f, 0.34f, -0.06f,
                        0.22f,
                        1.14f, 0.08f, -0.08f, 0f);
                RigPose peak = new RigPose(
                        0.02f, -0.08f, 0.01f,
                        -1.54f, 0.30f, 0.24f,
                        -1.46f, 0.44f, 0.02f,
                        0.30f,
                        1.48f, 0.12f, -0.10f, 0f);
                RigPose target = start.lerp(peak, cp);
                yield base.lerp(target, (float) InkBannerPoseTracker.smooth(Math.min(1.0, u / 0.20)));
            }

            // R-A Heaven Cover Array Release: majestic wide double-arm unfurling of the grand ink array.
            case RA_OPEN -> {
                RigPose gathered = new RigPose(
                        0.02f, -0.06f, 0.01f,
                        -1.52f, 0.28f, 0.22f,
                        -1.44f, 0.44f, 0.02f,
                        0.28f,
                        1.46f, 0.10f, -0.08f, 0f);
                RigPose grandOpen = new RigPose(
                        0.04f, -0.08f, 0.01f,
                        -1.42f, 0.60f, 0.46f,
                        -1.42f, -0.54f, -0.40f,
                        0.38f,
                        1.56f, 0.28f, -0.28f, reduced ? 0f : 0.32f);
                if (u < 0.26) yield gathered.lerp(grandOpen, easeOutCubic(u / 0.26));
                if (u < 0.62) yield grandOpen;
                yield grandOpen.lerp(base, (float) InkBannerPoseTracker.smooth((u - 0.62) / 0.38));
            }

            // R-B Sealed Boundary Aim: composed boundary appraisal stance.
            case RB_AIM -> {
                RigPose aim = new RigPose(
                        0.16f, 0.06f, 0.01f,
                        -1.14f, 0.22f, 0.16f,
                        -1.08f, 0.28f, -0.10f,
                        0.22f,
                        1.22f, 0.08f, -0.06f, 0f);
                yield base.lerp(aim, (float) InkBannerPoseTracker.smooth(Math.min(1.0, u / 0.24)));
            }

            // R-B Sealed Boundary Release: elevated seal raise -> decisive vertical stamp locking the boundary.
            case RB_LOCK -> threeBeat(base,
                    new RigPose(0.18f, -0.04f, 0.02f, -1.56f, 0.22f, 0.16f, -1.26f, 0.24f, -0.10f, 0.24f, 1.48f, 0.08f, -0.06f, 0f),
                    new RigPose(-0.18f, 0.14f, -0.02f, -1.18f, 0.16f, 0.14f, -0.96f, 0.32f, -0.08f, 0.34f, 1.48f, -0.08f, 0.08f, 0f),
                    u, 0.24, 0.60);

            case NONE -> base;
        };
    }

    /** Third-person F5 inspect 「玄阵 · 展幡点印」: present calligraphy face -> offhand seal tap -> 360° axial twirl -> stamp settle. */
    private static RigPose sampleInspectRig(RigPose base, double u) {
        double p = Math.clamp(u, 0.0, 1.0);
        RigPose present = new RigPose(
                0.20f, 0.02f, 0.01f,
                -1.16f, 0.12f, 0.14f,
                -0.68f, 0.24f, -0.10f,
                0.14f,
                1.18f, -0.10f, 0.06f, 0.34f);
        RigPose inscribe = new RigPose(
                0.12f, 0.04f, 0.01f,
                -1.18f, 0.08f, 0.12f,
                -1.18f, 0.42f, -0.04f,
                0.14f,
                1.20f, -0.14f, 0.08f, -0.22f);
        RigPose twirlEnd = new RigPose(
                0.18f, 0.00f, 0.02f,
                -1.12f, 0.24f, 0.20f,
                -0.48f, 0.14f, -0.14f,
                0.16f,
                1.14f, 0.10f, -0.08f, (float) (Math.PI * 2.0));
        RigPose stamp = new RigPose(
                0.14f, 0.06f, 0.01f,
                -0.84f, 0.22f, 0.16f,
                -0.38f, 0.16f, -0.10f,
                0.18f,
                0.96f, 0.08f, -0.04f, (float) (Math.PI * 2.0));
        RigPose baseWrapped = new RigPose(
                base.bodyYaw, base.bodyPitch, base.bodyRoll,
                base.mainX, base.mainY, base.mainZ,
                base.offX, base.offY, base.offZ,
                base.stride, base.wristPitch, base.wristYaw, base.wristRoll,
                (float) (Math.PI * 2.0));

        if (p < 0.20) return base.lerp(present, (float) InkBannerPoseTracker.smooth(p / 0.20));
        if (p < 0.44) return present.lerp(inscribe, (float) InkBannerPoseTracker.smooth((p - 0.20) / 0.24));
        if (p < 0.72) return inscribe.lerp(twirlEnd, (float) InkBannerPoseTracker.smooth((p - 0.44) / 0.28));
        if (p < 0.86) return twirlEnd.lerp(stamp, easeOutCubic((p - 0.72) / 0.14));
        return stamp.lerp(baseWrapped, (float) InkBannerPoseTracker.smooth((p - 0.86) / 0.14));
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose strike, double u, double tWind, double tHold) {
        if (u <= tWind) {
            return base.lerp(windup, (float) InkBannerPoseTracker.smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHold) {
            return windup.lerp(strike, easeOutCubic((u - tWind) / Math.max(1e-4, tHold - tWind)));
        }
        return strike.lerp(base, (float) InkBannerPoseTracker.smooth((u - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    private static float easeOutCubic(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        double inv = 1.0 - t;
        return (float) (1.0 - inv * inv * inv);
    }

    private static AbstractClientPlayer actor(ArmedEntityRenderState s) {
        var mc = Minecraft.getInstance();
        if (!(s instanceof AvatarRenderState a) || a.isSpectator || a.isInvisible || mc.level == null
                || !ClientDataHolder.modEnabled() || !s.getMainHandItemStack().is(ModItems.ZHENQI.get())
                || !(HeroStage.actor(a) instanceof AbstractClientPlayer p) || !p.isAlive()
                || p.isSwimming() || p.isFallFlying() || p.isUsingItem()
                || !HeroStage.isPreview(a) && !FogOfWarClient.canTrack(p, mc.player)) {
            return null;
        }
        return p;
    }

    /** Legacy overload kept for source compatibility; delegates to {@link #pose(HumanoidModel, HumanoidRenderState, LivingEntity)}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state) {
        var p = actor(state);
        if (p == null) return;
        pose(model, state, p);
    }

    /** Applies Xuanchen's exact 3D Z-Y-X 12 px waist-pivoted skeletal rig in {@code WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = InkBannerPoseTracker.sample(actor, partial);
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

        model.head.x = waist.x;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waist.y;
        model.head.z = waist.z;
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
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * 0.25f;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * 0.30f;
            offArm.zRot = rig.offZ() * mirror;
        }

        // 78% pelvis & hip pivot follow so legs remain flush beneath the torso across all casting twists.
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
                model.rightLeg.xRot += combatBlend * (rig.stride() * 0.34f * mirror + bodyPitch * 0.14f);
                model.leftLeg.xRot += combatBlend * (-rig.stride() * 0.34f * mirror + bodyPitch * 0.14f);
            }
        }
    }

    /** Renders {@code zhenqi} centred inside the main-hand fist via {@link com.myriad.mixin.client.ShuoHeldLightMixin}. */
    public static boolean submit(
            Object parent, ArmedEntityRenderState s, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm != s.mainArm || !item.is(ModItems.ZHENQI.get())) {
            return false;
        }
        var p = actor(s);
        if (p == null) return false;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        Snapshot snap = InkBannerPoseTracker.sample(p, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = arm == HumanoidArm.LEFT;
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        Matrix4f bannerM = bannerArmLocalMatrix(rig, left, slim);

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            stack.mulPose(bannerM);
            ClientItemRenderer.submit(p, item, ItemDisplayContext.NONE, stack, out, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
