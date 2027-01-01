package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.Action;
import com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.Snapshot;
import com.myriad.client.gui.lobby.HeroStage;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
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
 * Third-person exact 3D Z-Y-X 12 px waist-pivoted skeletal rig and fist-centred fencer rapier
 * renderer for Keheng (时律·刻衡 / {@code hengke}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left, +Y = down, -Z = forward):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right (clear of torso); {@code < 0}: sweeps inward.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: turns right shoulder back (classic fencer en-garde profile).</li>
 *   <li>{@link #rapierArmLocalMatrix} centres the leather grip ({@code GRIP_Y}) inside the fist on
 *       both Wide (4 px) and Slim (3 px) skins with strictly positive determinant on both main arms.</li>
 * </ul>
 */
public final class KehengHeldView {
    public static final float HELD_SCALE = 0.80f;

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
            float bladeSpin) {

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
                    lerpF(bladeSpin, to.bladeSpin, t));
        }

        private static float lerpF(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private KehengHeldView() {}

    public static void reset() {
        KehengRapierPoseTracker.reset();
    }

    public static void tick() {
        KehengRapierPoseTracker.tick();
    }

    /** Exact 3D Z-Y-X waist pivot compensation: keeps bottom of 12 px torso anchored over pelvis. */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        float h = 12.0f * ageScale;
        Quaternionf rot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f rotatedBottom = rot.transform(new Vector3f(0f, h, 0f));
        return new Vector3f(-rotatedBottom.x, h - rotatedBottom.y, -rotatedBottom.z);
    }

    /**
     * Exact rapier arm-local transform matrix shared by {@link #submit} and {@code KehengRapierMotionChecks}.
     * Maps model {@code +Y} (silver needle tip) along the fencer's wrist line, centres {@code GRIP_Y}
     * inside the fist on both Wide (4 px) and Slim (3 px) skins, and guarantees strictly positive
     * determinant on both right and left main arms.
     *
     * <p>Note on orientation: with {@code scale(s, -s, -s)}, model {@code +Y} starts pointing along
     * arm {@code -Y} (up toward shoulder), so {@code rotateX(wristPitch)} pitches the blade forward
     * into arm {@code -Z} (at {@code wristPitch = PI/2} the blade points straight forward perpendicular
     * to a hanging arm; when the arm is raised {@code mainX = -PI/2} horizontal, {@code wristPitch = PI}
     * points the blade straight ahead along the arm axis like a fencer's lunge!).
     */
    public static Matrix4f rapierArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        // Align the brass escapement bow (+X in model space) toward the outer-lower finger guard side
        // (right hand: ~135 deg -> (-0.71, 0, +0.71); left hand mirrors symmetrically via PI - angle).
        float spinAngle = left ? ((float) Math.PI - rig.bladeSpin()) : rig.bladeSpin();
        return new Matrix4f()
                .translate(armCenterX / 16f, 9.4f / 16f, -0.55f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE)
                .rotateY(spinAngle)
                .translate(0f, -KehengRapierPose.GRIP_Y, 0f);
    }

    /** The dial sits against the knuckles. Rotate about the off-hand grip, never about the torso. */
    public static Matrix4f watchArmLocalMatrix(RigPose rig, boolean leftMain, boolean slim) {
        float side=leftMain?-1f:1f;
        return new Matrix4f().translation(side*(slim?.5f:1f)/16f, 9f/16f, 0f)
                .rotateX(-.87f*rig.offX()).rotateY(-side*.16f)
                .translate(0,0,-.155f).rotateX((float)Math.PI).scale(.24f);
    }

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative MotionChecks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.105f);
        float followLift = snap.followField() ? 0.14f : 0f;

        // Refined fencer en-garde idle: subtle side profile, right arm abducted outward (+0.28)
        // with rapier angled smoothly forward-upward clear of thigh & torso; escapement guard shields outer fingers.
        RigPose idle = new RigPose(
                0.24f + 0.015f * breath,
                0.02f + 0.012f * breath,
                0.01f,
                -0.64f - followLift + 0.022f * breath,
                0.28f,
                0.18f,
                0.14f - 0.02f * breath,
                -0.18f,
                -0.22f,
                0.18f,
                1.82f + 0.018f * breath,
                0.06f,
                -0.06f,
                2.32f);

        // Agile fencer sprint: torso leans briskly forward, right arm abducts well clear of legs
        // carrying rapier sleekly forward & ~10 deg upward (clear of legs & ground, fast sprint-to-lunge entry).
        float phase = reduced ? 0f : snap.walkPos() * 0.6662f;
        float speed = reduced ? 0f : Math.min(1f, snap.walkSpeed());
        float swing = (float) Math.sin(phase) * speed;
        RigPose sprint = new RigPose(
                0.24f - 0.05f * swing,
                0.12f + 0.012f * Math.abs(swing),
                0.03f,
                -0.18f + 0.09f * swing,
                0.44f,
                0.36f,
                -0.52f - 0.33f * swing,
                -0.10f,
                -0.18f,
                0.32f,
                1.58f + 0.04f * swing,
                0.24f,
                -0.20f,
                2.32f);

        float sprintBlend = (float) KehengRapierPoseTracker.smooth(snap.sprintWeight());
        RigPose base = idle.lerp(sprint, sprintBlend);

        // Gentle walking cadence when strolling below sprint threshold.
        if (speed > 0.02f && sprintBlend < 0.95f && !snap.active() && snap.inspectProgress() < 0.0) {
            float w = speed * (1f - sprintBlend);
            base = new RigPose(
                    base.bodyYaw + 0.04f * swing * w,
                    base.bodyPitch + 0.05f * w,
                    base.bodyRoll,
                    base.mainX + 0.14f * swing * w,
                    base.mainY + 0.04f * w,
                    base.mainZ + 0.04f * w,
                    base.offX - 0.34f * swing * w,
                    base.offY,
                    base.offZ,
                    base.stride * (1f - 0.55f * w),
                    base.wristPitch + 0.04f * swing * w,
                    base.wristYaw,
                    base.wristRoll,
                    base.bladeSpin);
        }

        RigPose resolved;
        if (snap.active()) {
            RigPose cur = sampleActionRig(base, snap.action(), snap.actionProgress(), snap.aimTurnRad(), snap.stepRelYawRad());
            if (snap.blendAlpha() < 0.999) {
                RigPose from = snap.previousAction() != Action.NONE
                        ? sampleActionRig(base, snap.previousAction(), snap.previousProgress(), snap.aimTurnRad(), snap.stepRelYawRad())
                        : base;
                cur = from.lerp(cur, (float) snap.blendAlpha());
            }
            resolved = cur;
        } else if (snap.inspectProgress() >= 0.0) {
            resolved = sampleInspectRig(base, snap.inspectProgress());
        } else if (snap.inspectCancelAlpha() < 0.999) {
            resolved = sampleInspectRig(base, snap.inspectCancelFrom()).lerp(base, (float) snap.inspectCancelAlpha());
        } else if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            RigPose from = sampleActionRig(base, snap.previousAction(), snap.previousProgress(), snap.aimTurnRad(), snap.stepRelYawRad());
            resolved = from.lerp(base, (float) snap.blendAlpha());
        } else {
            resolved = base;
        }
        return reduced ? base.lerp(resolved, 0.75f) : resolved;
    }

    private static RigPose sampleActionRig(RigPose base, Action action, double p, float aimTurnRad, float stepRelYawRad) {
        double u = Math.clamp(p, 0.0, 1.0);
        return switch (action) {
            // Basic: crisp fencer en-garde gather -> full-extension horizontal lunge -> blade-tip pause -> wrist-roll recover.
            case BASIC_THRUST -> {
                RigPose gather = new RigPose(
                        0.42f, 0.04f, 0.03f,
                        -0.46f, 0.34f, 0.24f,
                        -0.36f, -0.14f, -0.24f,
                        0.26f,
                        1.76f, 0.14f, -0.10f, 2.32f);
                RigPose lunge = new RigPose(
                        -0.32f, 0.14f, -0.02f,
                        -1.54f, 0.04f, 0.06f,
                        0.52f, -0.34f, -0.44f,
                        0.46f,
                        3.02f, -0.04f, 0.04f, 2.15f);
                RigPose wristRoll = new RigPose(
                        0.18f, 0.04f, 0.02f,
                        -0.52f, 0.38f, 0.28f,
                        0.08f, -0.16f, -0.20f,
                        0.20f,
                        1.60f, 0.20f, -0.32f, 2.75f);
                if (u < 0.16) {
                    yield base.lerp(gather, (float) KehengRapierPoseTracker.smooth(u / 0.16));
                } else if (u < 0.34) {
                    yield gather.lerp(lunge, (float) KehengRapierPoseTracker.smooth((u - 0.16) / 0.18));
                } else if (u < 0.56) {
                    yield lunge;
                } else if (u < 0.78) {
                    yield lunge.lerp(wristRoll, (float) KehengRapierPoseTracker.smooth((u - 0.56) / 0.22));
                } else {
                    yield wristRoll.lerp(base, (float) KehengRapierPoseTracker.smooth((u - 0.78) / 0.22));
                }
            }

            // Q Time Peel windup: taut coiled fencer gather pointing needle forward-right.
            case Q_WINDUP -> {
                RigPose coil = new RigPose(
                        0.48f, 0.08f, 0.04f,
                        -0.84f, 0.38f, 0.26f,
                        -0.82f, 0.16f, -0.18f,
                        0.34f,
                        2.36f, 0.16f, -0.16f, 0.25f);
                yield base.lerp(coil, (float) KehengRapierPoseTracker.smooth(u / 0.55));
            }

            // Time Peel sweeps across the locked horizontal sector.
            case Q_THRUST -> threeBeat(base,
                    new RigPose(.48f,.08f,.04f,-1.07f,.58f,.23f,-.87f,.11f,-.18f,.34f,2.57f,.40f,-.2f,1.95f),
                    new RigPose(-.42f,.13f,-.03f,-1.34f,-.22f,.10f,-.68f,-.38f,-.34f,.45f,2.80f,-.56f,.23f,2.68f),
                    u,.10,.52);

            // Q Calibrate: crisp escapement flick upward-outward.
            case Q_CALIBRATE -> threeBeat(base,
                    new RigPose(0.24f, 0.00f, 0.02f, -1.04f, 0.30f, 0.22f, -0.44f, 0.18f, -0.16f, 0.22f, 1.88f, 0.18f, -0.18f, 0.60f),
                    new RigPose(0.16f, -0.03f, 0.01f, -1.24f, 0.34f, 0.24f, -0.26f, 0.08f, -0.18f, 0.20f, 1.56f, 0.22f, -0.16f, 0.95f),
                    u, 0.22, 0.58);

            // W Offbeat Step: fluid directional slide with rapier swept cleanly outward-upward clear of legs.
            case W_STEP -> {
                float sinDir = (float) Math.sin(stepRelYawRad);
                float cosDir = (float) Math.cos(stepRelYawRad);
                RigPose glide = new RigPose(
                        0.36f - 0.18f * sinDir,
                        0.18f + 0.10f * cosDir,
                        0.16f * sinDir,
                        -0.30f,
                        0.52f,
                        0.42f,
                        -0.96f,
                        -0.22f,
                        -0.32f,
                        0.48f,
                        1.28f,
                        0.28f,
                        -0.24f,
                        0.35f);
                float w = (float) (KehengRapierPoseTracker.smooth(u / 0.20)
                        * (1.0 - KehengRapierPoseTracker.smooth((u - 0.72) / 0.28)));
                yield base.lerp(glide, w);
            }

            case W_RELAX -> base.lerp(new RigPose(
                    0.28f, 0.06f, 0.02f,
                    -0.52f, 0.34f, 0.24f,
                    -0.28f, -0.10f, -0.20f,
                    0.22f,
                    1.86f, 0.12f, -0.10f, 0.35f), (float) (1.0 - KehengRapierPoseTracker.smooth(u)));

            // Ground aim for rift placement.
            case EA_AIM -> {
                RigPose aim = new RigPose(
                        0.16f, 0.06f, 0.01f,
                        -1.02f, 0.28f, 0.20f,
                        -0.94f, 0.18f, -0.14f,
                        0.20f,
                        2.04f, 0.10f, -0.10f, 0.35f);
                yield base.lerp(aim, (float) KehengRapierPoseTracker.smooth(Math.min(1.0, u / 0.20)));
            }

            case EA_BOUNDARY -> {
                var k=KehengRapierPose.cuts(u);
                float cross=k.sweep();
                var flurry=new RigPose(.14f+.14f*cross,.09f,.028f*cross,
                        -1.23f-.16f*cross,.19f+.24f*cross,.18f+.08f*cross,
                        -1.06f,-.08f,-.18f,.32f,2.70f+.09f*cross,.38f*cross,-.23f*cross,2.32f+.32f*cross);
                var lift=new RigPose(.45f,.01f,.04f,-1.71f,.46f,.28f,-1.35f,.11f,-.21f,.26f,2.1f,.12f,.15f,2.03f);
                var plunge=new RigPose(-.38f,.20f,-.06f,-1.17f,.03f,.06f,-.48f,-.25f,-.29f,.49f,3.03f,-.16f,.09f,2.56f);
                yield base.lerp(flurry,k.reach()).lerp(lift,k.gather()).lerp(plunge,k.finish());
            }

            // E-B Following Second Windup: upright blade raise calling the trailing chrono field (abducted clear of cheek).
            case EB_WINDUP -> {
                RigPose raise = new RigPose(
                        0.20f, -0.03f, 0.02f,
                        -1.32f, 0.42f, 0.30f,
                        -1.06f, 0.20f, -0.16f,
                        0.24f,
                        1.48f, 0.16f, -0.16f, 2.38f);
                yield base.lerp(raise, (float) KehengRapierPoseTracker.smooth(u / 0.55));
            }

            // E-B: diagonal cut sets the rifts in place.
            case EB_CLOSE -> threeBeat(base,
                    new RigPose(0.26f, 0.02f, 0.02f, -1.24f, 0.38f, 0.26f, -0.92f, 0.22f, -0.16f, 0.24f, 1.72f, 0.18f, -0.18f, 0.45f),
                    new RigPose(-0.26f, 0.10f, -0.02f, -0.92f, 0.06f, 0.22f, -0.74f, -0.24f, -0.24f, 0.30f, 2.28f, -0.14f, 0.18f, 0.85f),
                    u, 0.22, 0.58);

            // R-A Aim: elevated horological anchor sightline.
            case RA_AIM -> {
                RigPose aim = new RigPose(
                        0.18f, 0.02f, 0.01f,
                        -1.26f, 0.32f, 0.22f,
                        -1.02f, 0.14f, -0.18f,
                        0.22f,
                        1.54f, 0.12f, -0.10f, 0.35f);
                yield base.lerp(aim, (float) KehengRapierPoseTracker.smooth(Math.min(1.0, u / 0.20)));
            }

            // R-A: raise the blade away from the head while the watch reverses.
            case RA_DOME -> threeBeat(base,
                    new RigPose(0.24f, 0.04f, 0.02f, -1.10f, 0.38f, 0.26f, -0.84f, 0.20f, -0.14f, 0.24f, 1.62f, 0.16f, -0.14f, 2.32f),
                    new RigPose(0.14f, -0.10f, 0.02f, -2.42f, 0.44f, 0.34f, -1.36f, -0.34f, -0.34f, 0.36f, 2.54f, 0.20f, -0.18f, 2.45f),
                    u, 0.24, 0.64);

            // R-B Independent Time: raise the watch as the field locks in place, sword arm
            // clear of chest (NO arm-crossing clip!), left hand sighting underneath, needle locked straight along aimYaw.
            case RB_WINDUP -> {
                float lock = (float) KehengRapierPoseTracker.smooth(u / 0.30);
                float tension = (float) KehengRapierPoseTracker.smooth(u);
                RigPose aim = new RigPose(
                        0.44f + 0.08f * tension,
                        0.06f + 0.04f * tension,
                        0.03f,
                        -1.36f - 0.10f * tension,
                        0.24f + aimTurnRad * 0.55f,
                        0.20f,
                        -1.12f - .33f * tension,
                        0.08f,
                        -0.22f,
                        0.38f + 0.08f * tension,
                        2.88f + 0.12f * tension,
                        0.04f,
                        -0.06f,
                        2.20f);
                yield base.lerp(aim, lock);
            }

            // The field stays open for 40 ticks. Free the hand early for the next input.
            case RB_LINE -> base.lerp(new RigPose(.52f,.10f,.03f,-1.46f,.24f+aimTurnRad*.55f,.20f,
                    -1.45f,.08f,-.22f,.46f,3f,.04f,-.06f,2.20f),
                    1-(float)KehengRapierPoseTracker.smooth(u/.3));

            // Passive accents: subtle horological snap without disrupting stance.
            case ACCENT_ECHO -> threeBeat(base,
                    base,
                    new RigPose(0.18f, 0.02f, 0.01f, -0.96f, 0.30f, 0.20f, -0.46f, 0.10f, -0.18f, 0.20f, 1.98f, 0.12f, -0.14f, 0.65f),
                    u, 0.20, 0.52);

            case ACCENT_SHIELD -> threeBeat(base,
                    base,
                    new RigPose(0.28f, 0.04f, 0.02f, -0.82f, 0.34f, 0.22f, -1.02f, 0.22f, -0.16f, 0.24f, 1.72f, 0.14f, -0.16f, 0.35f),
                    u, 0.20, 0.55);

            case NONE -> base;
        };
    }

    /**
     * Third-person F5 inspect synced with first-person 「时律·擒纵校针」:
     * raises Hengke clearly in front-right view, steps the escapement guard in 4 crisp horological
     * ratchets via {@link KehengView#escapementStep(double)}, then performs a 360° blade salute back to guard.
     */
    private static RigPose sampleInspectRig(RigPose base, double progress) {
        double u = Math.clamp(progress, 0.0, 1.0);
        float show = (float) (KehengRapierPoseTracker.smooth(u / 0.15)
                * (1.0 - KehengRapierPoseTracker.smooth((u - 0.78) / 0.22)));
        float salute = (float) (KehengRapierPoseTracker.smooth((u - 0.54) / 0.12)
                * (1.0 - KehengRapierPoseTracker.smooth((u - 0.76) / 0.20)));
        double step = KehengView.escapementStep(u);
        // 4 escapement ratchet clicks (+14 deg each = +56 deg), then finish the remaining +304 deg
        // cleanly to base.bladeSpin + 2*PI (congruent to base mod 2*PI, so zero rewind on settle!).
        double spinDeg = 14.0 * step + (360.0 - 56.0) * KehengRapierPoseTracker.smooth((u - 0.55) / 0.23);
        float spin = base.bladeSpin() + (float) Math.toRadians(spinDeg);

        RigPose inspect = new RigPose(
                0.28f - 0.10f * salute,
                -0.02f - 0.04f * salute,
                0.02f,
                -1.14f - 0.20f * salute,
                0.42f + 0.08f * salute,
                0.28f + 0.06f * salute,
                -0.84f,
                0.22f,
                -0.12f,
                0.18f,
                1.52f + 0.26f * salute,
                0.16f,
                -0.16f,
                base.bladeSpin());
        RigPose blended = base.lerp(inspect, show);
        return new RigPose(
                blended.bodyYaw(), blended.bodyPitch(), blended.bodyRoll(),
                blended.mainX(), blended.mainY(), blended.mainZ(),
                blended.offX(), blended.offY(), blended.offZ(),
                blended.stride(), blended.wristPitch(), blended.wristYaw(), blended.wristRoll(),
                spin);
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose peak, double u, double tWind, double tPeak) {
        if (u < tWind) {
            return base.lerp(windup, (float) KehengRapierPoseTracker.smooth(u / tWind));
        }
        if (u < tPeak) {
            return windup.lerp(peak, (float) KehengRapierPoseTracker.smooth((u - tWind) / (tPeak - tWind)));
        }
        return peak.lerp(base, (float) KehengRapierPoseTracker.smooth((u - tPeak) / (1.0 - tPeak)));
    }

    /** Applies the exact 12 px waist-pivoted skeletal rig to the third-person {@link HumanoidModel}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor == null || state == null || !actor.getMainHandItem().is(ModItems.HENGKE.get())) return;
        if (actor.isSwimming() || actor.isFallFlying() || actor.isSleeping() || actor.isPassenger()) return;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = KehengRapierPoseTracker.sample(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart mainArm = left ? model.leftArm : model.rightArm;
        ModelPart offArm = left ? model.rightArm : model.leftArm;

        float bodyYaw = rig.bodyYaw() * mirror;
        float bodyPitch = rig.bodyPitch();
        float bodyRoll = rig.bodyRoll() * mirror;

        model.body.yRot = bodyYaw;
        model.body.xRot = bodyPitch;
        model.body.zRot = bodyRoll;

        // Exact 12 px waist pivot compensation: torso bottom stays welded over pelvis.
        float ageScale = state.ageScale;
        Vector3f waist = waistOriginOffset(bodyYaw, bodyPitch, bodyRoll, ageScale);
        model.body.x += waist.x;
        model.body.y += waist.y;
        model.body.z += waist.z;

        // Rigid-body shoulder & head weld to rotated torso frame.
        Quaternionf bodyQ = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        float shX = 5.0f * ageScale;
        float shY = 2.0f * ageScale;
        Vector3f lSh = bodyQ.transform(new Vector3f(shX, shY, 0f)).add(waist);
        Vector3f rSh = bodyQ.transform(new Vector3f(-shX, shY, 0f)).add(waist);
        model.leftArm.x = lSh.x;
        model.leftArm.y = lSh.y;
        model.leftArm.z = lSh.z;
        model.rightArm.x = rSh.x;
        model.rightArm.y = rSh.y;
        model.rightArm.z = rSh.z;

        model.head.x += waist.x;
        model.head.y += waist.y;
        model.head.z += waist.z;
        model.head.yRot -= bodyYaw * 0.25f;

        // 78% pelvis/leg yaw follow & fencer stride brace when stationary or lunging.
        float speed = Math.min(1f, snap.walkSpeed());
        float pelvisYaw = bodyYaw * 0.78f;
        model.leftLeg.yRot += pelvisYaw;
        model.rightLeg.yRot += pelvisYaw;
        float hipX = 1.9f * ageScale;
        float cosP = (float) Math.cos(pelvisYaw);
        float sinP = (float) Math.sin(pelvisYaw);
        model.leftLeg.x = hipX * cosP;
        model.leftLeg.z = -hipX * sinP;
        model.rightLeg.x = -hipX * cosP;
        model.rightLeg.z = hipX * sinP;

        float braceWeight = Math.max(1f - speed * 1.15f, snap.active() ? 0.65f : 0f);
        if (braceWeight > 0.01f) {
            float s = rig.stride() * braceWeight;
            if (left) {
                model.leftLeg.xRot -= s;
                model.rightLeg.xRot += s * 0.85f;
                model.leftLeg.zRot -= s * 0.18f;
                model.rightLeg.zRot += s * 0.18f;
            } else {
                model.rightLeg.xRot -= s;
                model.leftLeg.xRot += s * 0.85f;
                model.rightLeg.zRot += s * 0.18f;
                model.leftLeg.zRot -= s * 0.18f;
            }
        }

        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror;
            offArm.zRot = rig.offZ() * mirror;
        }
    }

    /** Custom fist-centred third-person rapier submission replacing vanilla ItemInHandLayer. */
    public static boolean submit(
            Object parent, ArmedEntityRenderState state, ItemStack item,
            HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!(parent instanceof PlayerModel model) || item.isEmpty()
                || !item.is(ModItems.HENGKE.get()) || !ClientDataHolder.modEnabled()) return false;
        if (!(state instanceof AvatarRenderState avatar) || avatar.isSpectator || state.isInvisible) return false;
        if (!(HeroStage.actor(avatar) instanceof LivingEntity actor)) return false;
        if (arm != state.mainArm || !actor.getMainHandItem().is(ModItems.HENGKE.get())) return false;
        var mc = Minecraft.getInstance();
        if (!HeroStage.isPreview(state) && (mc.player == null || !FogOfWarClient.canTrack(actor, mc.player))) {
            return false;
        }

        boolean left = arm == HumanoidArm.LEFT;
        boolean slim = actor instanceof AbstractClientPlayer player
                && player.getSkin().model() == PlayerModelType.SLIM;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = KehengRapierPoseTracker.sample(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        if (actor.getOffhandItem().isEmpty()) {
            stack.pushPose();
            try {
                ModelPart offBone = left ? model.rightArm : model.leftArm;
                offBone.translateAndRotate(stack);
                stack.mulPose(watchArmLocalMatrix(rig,left,slim));
                KehengWatch.draw(actor,stack,collector,light,snap,actor==mc.player,LobbyClient.reducedMotion());
            } finally {stack.popPose();}
        }

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            var weapon=rapierArmLocalMatrix(rig,left,slim);
            if(snap.action()==Action.BASIC_THRUST&&snap.active())
                KehengWatch.swing(weapon,actor,snap,left?-1:1,LobbyClient.reducedMotion());
            stack.mulPose(weapon);
            if(!KehengWatch.reconstruct(actor,stack,collector,light,snap.inspectProgress(),LobbyClient.reducedMotion()))
                ClientItemRenderer.submit(actor,item,ItemDisplayContext.NONE,stack,collector,light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
