package com.myriad.client.firstperson.blade;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.blade.ShuoBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.ShuoBladePoseTracker.Snapshot;
import com.myriad.client.gui.lobby.HeroStage;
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
import net.minecraft.client.resources.model.cuboid.ItemTransforms;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person exact 3D Z-Y-X 12 px waist-pivoted skeletal rig, body-welded hip scabbard mount,
 * and anatomical fist-centred katana renderer for Shuo (居合·朔 / {@code shuo_sword} + {@code shuo_scabbard}).
 *
 * <p>Preserves legacy {@link #mount} and {@link #grip} contracts required by {@code ShuoSheathedGripChecks}
 * while upgrading live third-person rendering so the scabbard rides rigidly with {@code model.body},
 * the torso stays seamlessly anchored over the pelvis during sprint and iai lunges, and drawn katana
 * grips centre anatomically inside both Wide (4 px) and Slim (3 px) fists with strictly positive determinant.
 */
public final class ShuoHeldView {
    public static final float HELD_SCALE = 0.96f;
    /** Model-space Y of upper tsuka grip right beneath the tsuba guard (matches shuo_sword.json). */
    public static final float GRIP_Y = -0.055f;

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
            float bladeSpin,
            float sheathPitchAdj,
            float sheathYawAdj) {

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
                    lerpF(bladeSpin, to.bladeSpin, t),
                    lerpF(sheathPitchAdj, to.sheathPitchAdj, t),
                    lerpF(sheathYawAdj, to.sheathYawAdj, t));
        }

        private static float lerpF(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private ShuoHeldView() {}

    /** Exact 3D Z-Y-X waist pivot compensation: keeps bottom of 12 px torso anchored over pelvis. */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        float h = 12.0f * ageScale;
        Quaternionf rot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f rotatedBottom = rot.transform(new Vector3f(0f, h, 0f));
        return new Vector3f(-rotatedBottom.x, h - rotatedBottom.y, -rotatedBottom.z);
    }

    /**
     * Legacy hip scabbard matrix contract preserved verbatim for {@code ShuoSheathedGripChecks}.
     */
    public static Matrix4f mount(HumanoidArm arm, float age, boolean sprint, boolean grounded) {
        float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
        float bounce = (float) Math.sin(age * 0.42f) * (sprint ? 6f : 1.4f);
        return new Matrix4f().translation(0.315f * side, 0.74f, -0.18f)
                .rotateX((float) Math.toRadians(69f + bounce + (grounded ? 0f : 7f)))
                .rotateZ((float) Math.toRadians(side * 9f));
    }

    /**
     * Legacy closed/extracting grip matrix contract preserved verbatim for {@code ShuoSheathedGripChecks}.
     */
    public static Matrix4f grip(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state,
                                HumanoidArm arm, Matrix4f hip, float pull, ItemTransforms transforms) {
        float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
        var blade = new Matrix4f(hip).translate(0, -ShuoWeaponState.GRIP_TO_MOUTH - Math.min(0.96f, pull * 1.4f), 0);
        if (pull > 0.68f) {
            var hand = new PoseStack();
            model.translateToHand(state, arm, hand);
            hand.rotate(Axis.XP.rotationDegrees(-90));
            hand.rotate(Axis.YP.rotationDegrees(180));
            hand.translate(side / 16f, 2f / 16f, -10f / 16f);
            var context = side > 0 ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            transforms.getTransform(context).apply(side < 0, hand.last());
            hand.translate(0.5, 0.5, 0.5);
            var goal = hand.last().pose();
            float blend = ShuoRig.ease((pull - 0.68f) / 0.32f);
            var position = blade.getTranslation(new Vector3f()).lerp(goal.getTranslation(new Vector3f()), blend);
            var rotation = blade.getNormalizedRotation(new Quaternionf())
                    .slerp(goal.getUnnormalizedRotation(new Quaternionf()), blend);
            blade.translationRotateScale(position, rotation, new Vector3f(1).lerp(goal.getScale(new Vector3f()), blend));
        }
        return blade;
    }

    /**
     * Body-local hip scabbard transform (applied right after {@code model.body.translateAndRotate})
     * so the scabbard stays rigidly welded to the waist during sprint lean, iai crouch, and slash twists.
     */
    public static Matrix4f bodyLocalScabbardMatrix(HumanoidArm arm, Snapshot snap, RigPose rig, boolean reduced) {
        float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
        float t = reduced ? 0f : (float) snap.clockTicks();
        float bounce = reduced ? 0f
                : (float) Math.sin(t * 0.38f) * (1.2f + 3.2f * snap.sprintWeight());
        float pitchDeg = 69f + bounce + (snap.onGround() ? 0f : 5.5f)
                + (float) Math.toDegrees(rig.sheathPitchAdj());
        float yawDeg = side * (float) Math.toDegrees(rig.sheathYawAdj());
        float zShift = -0.175f;
        float yShift = 0.725f;
        if (snap.action() == Action.GUARD && !snap.drawn()) {
            // Raise scabbard horizontally clear in front of chest during sheathed QiaoFan guard.
            float g = (float) (ShuoBladePoseTracker.smooth(snap.progress() / 0.20)
                    * (1.0 - ShuoBladePoseTracker.smooth((snap.progress() - 0.78) / 0.22)));
            return new Matrix4f()
                    .translation(lerpF(0.315f * side, 0.08f * side, g),
                            lerpF(yShift, 0.34f, g),
                            lerpF(zShift, -0.40f, g))
                    .rotateY(side * g * 0.25f)
                    .rotateZ((float) Math.toRadians(side * lerpF(9f, 78f, g)))
                    .rotateX((float) Math.toRadians(lerpF(pitchDeg, 12f, g)));
        }
        if (snap.action() == Action.INSPECT && !snap.drawn()) {
            // Present hip scabbard slightly forward & outward for F5 koi-guchi-kiri inspection.
            float show = (float) (ShuoBladePoseTracker.smooth(snap.progress() / 0.24)
                    * (1.0 - ShuoBladePoseTracker.smooth((snap.progress() - 0.74) / 0.26)));
            return new Matrix4f()
                    .translation(lerpF(0.315f * side, 0.25f * side, show),
                            lerpF(yShift, 0.58f, show),
                            lerpF(zShift, -0.32f, show))
                    .rotateY((float) Math.toRadians(side * lerpF(0f, -28f, show)))
                    .rotateX((float) Math.toRadians(lerpF(pitchDeg, 46f, show)))
                    .rotateZ((float) Math.toRadians(side * lerpF(9f, 22f, show)));
        }
        return new Matrix4f()
                .translation(0.315f * side, yShift, zShift)
                .rotateY((float) Math.toRadians(yawDeg))
                .rotateX((float) Math.toRadians(pitchDeg))
                .rotateZ((float) Math.toRadians(side * 9f));
    }

    /**
     * Exact drawn-katana arm-local transform shared by {@link #submit} and {@code ShuoBladeMotionChecks}.
     * Centres the upper tsuka grip ({@link #GRIP_Y}) inside the fist on both Wide (4 px) and Slim (3 px)
     * skins and guarantees strictly positive determinant on both right and left main arms.
     */
    public static Matrix4f drawnBladeArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        float spinAngle = left ? ((float) Math.PI - rig.bladeSpin()) : rig.bladeSpin();
        return new Matrix4f()
                .translate(armCenterX / 16f, 9.5f / 16f, -0.55f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE, -HELD_SCALE, -HELD_SCALE)
                .rotateY(spinAngle)
                .translate(0f, -GRIP_Y, 0f);
    }

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative MotionChecks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.11f);
        float phase = reduced ? 0f : snap.walkPos() * 0.6662f;
        float speed = reduced ? 0f : Math.min(1f, snap.walkSpeed());
        float swing = (float) Math.sin(phase) * speed;

        // 1. Sheathed idle: composed iaido half-profile; offhand rests at left-hip scabbard throat,
        //    main hand poised lightly across belly near the hilt.
        RigPose sheathedIdle = new RigPose(
                0.24f + 0.015f * breath,
                0.03f + 0.010f * breath,
                0.01f,
                -0.48f + 0.020f * breath,
                -0.52f,
                0.10f,
                -0.28f - 0.015f * breath,
                -0.14f,
                -0.12f,
                0.14f,
                1.78f, 0f, 0f, (float) (Math.PI * 0.5),
                0f, 0f);

        // 2. Sheathed sprint: balanced forward lean (0.25 rad), offhand stabilizes scabbard mouth,
        //    main arm swings naturally ready to snap into draw.
        RigPose sheathedSprint = new RigPose(
                0.16f - 0.05f * swing,
                0.25f + 0.022f * Math.abs(swing),
                0.02f,
                0.24f + 0.34f * swing,
                0.18f,
                0.22f,
                -0.42f - 0.10f * swing,
                -0.18f,
                -0.14f,
                0.26f,
                1.75f, 0f, 0f, (float) (Math.PI * 0.5),
                0.08f, -0.06f);

        // 3. Drawn idle: crisp samurai chudan/waki stance; right arm abducted clear of thigh (+0.26),
        //    blade angled forward-upward with curved edge facing forward-outward.
        RigPose drawnIdle = new RigPose(
                0.20f + 0.014f * breath,
                0.03f + 0.010f * breath,
                0.01f,
                -0.56f + 0.022f * breath,
                0.26f,
                0.18f,
                -0.24f - 0.018f * breath,
                -0.18f,
                -0.18f,
                0.16f,
                1.92f + 0.016f * breath,
                0.08f,
                -0.08f,
                1.48f,
                0.04f, 0f);

        // 4. Drawn sprint: agile low samurai dash; main arm swept outward-back carrying katana
        //    cleanly angled clear of legs & ground; offhand drives forward counterbalance.
        RigPose drawnSprint = new RigPose(
                0.22f - 0.06f * swing,
                0.26f + 0.024f * Math.abs(swing),
                0.03f,
                0.28f + 0.14f * swing,
                0.44f,
                0.36f,
                -0.66f - 0.38f * swing,
                -0.12f,
                -0.18f,
                0.28f,
                1.72f + 0.04f * swing,
                0.24f,
                -0.18f,
                1.44f,
                0.12f, -0.08f);

        float sprintBlend = (float) ShuoBladePoseTracker.smooth(snap.sprintWeight());
        float drawnBlend = (float) ShuoBladePoseTracker.smooth(snap.drawnWeight());
        RigPose sheathedBase = sheathedIdle.lerp(sheathedSprint, sprintBlend);
        RigPose drawnBase = drawnIdle.lerp(drawnSprint, sprintBlend);
        RigPose base = sheathedBase.lerp(drawnBase, drawnBlend);

        if (snap.action() == Action.NONE) {
            return base;
        }
        RigPose current = sampleAction(snap.action(), snap.progress(), base, snap.drawn(), snap.fromDrawn());
        if (snap.actionBlend() < 0.999f) {
            RigPose prev = snap.prevAction() == Action.NONE
                    ? base
                    : sampleAction(snap.prevAction(), snap.prevProgress(), base, snap.drawn(), snap.fromDrawn());
            return prev.lerp(current, snap.actionBlend());
        }
        return current;
    }

    private static RigPose sampleAction(Action act, double p, RigPose base, boolean drawn, boolean fromDrawn) {
        double u = Math.clamp(p, 0.0, 1.0);
        return switch (act) {
            case CHARGE -> {
                // Low coiled iaido crouch: torso sinks & turns right shoulder back, offhand locks scabbard,
                // main hand grips hilt taut across waist ready to explode.
                float c = (float) ShuoBladePoseTracker.smooth(u / 0.32);
                RigPose coiled = new RigPose(
                        0.42f, 0.24f, 0.05f,
                        -0.58f, -0.56f, 0.14f,
                        -0.46f, -0.22f, -0.14f,
                        0.32f,
                        1.82f, -0.12f, 0.10f, 1.52f,
                        0.12f, -0.10f);
                yield base.lerp(coiled, c);
            }
            case DRAW_CUT -> {
                // Explosive iai flash draw: coil -> horizontal snap sweep across front -> zanshin settle.
                if (u < 0.22) {
                    float w = (float) ShuoBladePoseTracker.smooth(u / 0.22);
                    RigPose wind = new RigPose(
                            0.46f, 0.20f, 0.05f,
                            -0.64f, -0.58f, 0.12f,
                            -0.44f, -0.20f, -0.16f,
                            0.28f,
                            1.90f, -0.25f, 0.18f, 1.42f,
                            0.10f, -0.12f);
                    yield base.lerp(wind, w);
                } else if (u < 0.60) {
                    float s = (float) ShuoBladePoseTracker.smooth((u - 0.22) / 0.38);
                    RigPose wind = new RigPose(
                            0.46f, 0.20f, 0.05f,
                            -0.64f, -0.58f, 0.12f,
                            -0.44f, -0.20f, -0.16f,
                            0.28f,
                            1.90f, -0.25f, 0.18f, 1.42f,
                            0.10f, -0.12f);
                    RigPose cut = new RigPose(
                            -0.36f, 0.14f, -0.06f,
                            -1.12f, 0.64f, 0.42f,
                            0.26f, -0.34f, -0.38f,
                            0.38f,
                            2.48f, 0.48f, -0.68f, 0.72f,
                            0.14f, 0.12f);
                    yield wind.lerp(cut, s);
                } else {
                    float r = (float) ShuoBladePoseTracker.smooth((u - 0.60) / 0.40);
                    RigPose cut = new RigPose(
                            -0.36f, 0.14f, -0.06f,
                            -1.12f, 0.64f, 0.42f,
                            0.26f, -0.34f, -0.38f,
                            0.38f,
                            2.48f, 0.48f, -0.68f, 0.72f,
                            0.14f, 0.12f);
                    yield cut.lerp(base, r);
                }
            }
            case BASIC_RISE -> {
                // Upward diagonal rising cut: low-right pocket -> crisp rising slash across upper-left.
                RigPose wind = new RigPose(
                        0.32f, 0.10f, 0.04f,
                        -0.24f, 0.42f, 0.34f,
                        -0.34f, -0.20f, -0.22f,
                        0.22f,
                        1.72f, 0.18f, -0.36f, 1.25f,
                        0.06f, 0f);
                RigPose apex = new RigPose(
                        -0.28f, 0.06f, -0.04f,
                        -1.58f, -0.26f, 0.16f,
                        0.18f, -0.28f, -0.30f,
                        0.30f,
                        2.36f, -0.22f, 0.34f, 1.72f,
                        0.08f, 0.06f);
                if (u < 0.22) yield base.lerp(wind, (float) ShuoBladePoseTracker.smooth(u / 0.22));
                if (u < 0.62) yield wind.lerp(apex, (float) ShuoBladePoseTracker.smooth((u - 0.22) / 0.40));
                yield apex.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.62) / 0.38));
            }
            case BASIC_SWEEP -> {
                // Wide horizontal kesa sweep: upper-left windup -> sweeping right-outward follow-through.
                RigPose wind = new RigPose(
                        -0.26f, 0.08f, -0.03f,
                        -1.36f, -0.34f, 0.14f,
                        -0.28f, -0.18f, -0.20f,
                        0.24f,
                        2.18f, -0.28f, 0.48f, 2.05f,
                        0.06f, 0.04f);
                RigPose end = new RigPose(
                        0.34f, 0.12f, 0.05f,
                        -0.88f, 0.68f, 0.44f,
                        0.28f, -0.34f, -0.36f,
                        0.32f,
                        2.42f, 0.44f, -0.62f, 0.85f,
                        0.10f, -0.06f);
                if (u < 0.20) yield base.lerp(wind, (float) ShuoBladePoseTracker.smooth(u / 0.20));
                if (u < 0.60) yield wind.lerp(end, (float) ShuoBladePoseTracker.smooth((u - 0.20) / 0.40));
                yield end.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.60) / 0.40));
            }
            case BASIC_RETURN -> {
                // Crisp backhand reverse cut: right-side recoil -> cutting back cleanly across centre.
                RigPose wind = new RigPose(
                        0.36f, 0.12f, 0.05f,
                        -0.76f, 0.62f, 0.38f,
                        0.12f, -0.26f, -0.28f,
                        0.24f,
                        2.12f, 0.36f, -0.52f, 0.92f,
                        0.08f, -0.06f);
                RigPose end = new RigPose(
                        -0.30f, 0.10f, -0.05f,
                        -1.18f, -0.36f, 0.18f,
                        0.22f, -0.30f, -0.32f,
                        0.32f,
                        2.38f, -0.32f, 0.56f, 2.25f,
                        0.08f, 0.08f);
                if (u < 0.20) yield base.lerp(wind, (float) ShuoBladePoseTracker.smooth(u / 0.20));
                if (u < 0.60) yield wind.lerp(end, (float) ShuoBladePoseTracker.smooth((u - 0.20) / 0.40));
                yield end.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.60) / 0.40));
            }
            case SHEATHE -> {
                // Chiburi flick -> align blade tip to hip throat -> push cleanly home into scabbard.
                RigPose flick = new RigPose(
                        0.16f, 0.04f, 0.02f,
                        -0.96f, 0.46f, 0.34f,
                        -0.38f, -0.18f, -0.14f,
                        0.14f,
                        2.02f, 0.22f, -0.36f, 1.38f,
                        0.04f, 0f);
                RigPose seat = new RigPose(
                        0.26f, 0.08f, 0.02f,
                        -0.46f, -0.48f, 0.12f,
                        -0.34f, -0.16f, -0.12f,
                        0.16f,
                        1.78f, -0.16f, 0.14f, 1.50f,
                        0.02f, 0f);
                if (u < 0.30) yield base.lerp(flick, (float) ShuoBladePoseTracker.smooth(u / 0.30));
                if (u < 0.78) yield flick.lerp(seat, (float) ShuoBladePoseTracker.smooth((u - 0.30) / 0.48));
                yield seat.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.78) / 0.22));
            }
            case GUARD -> {
                // Disciplined QiaoFan guard: compact two-handed high-chest brace (replaces old T-pose).
                float g = (float) (ShuoBladePoseTracker.smooth(u / 0.18)
                        * (1.0 - ShuoBladePoseTracker.smooth((u - 0.80) / 0.20)));
                RigPose brace = new RigPose(
                        0.18f, 0.12f, 0.03f,
                        -1.12f, -0.22f, 0.16f,
                        -1.08f, 0.36f, -0.18f,
                        0.26f,
                        1.48f, -0.44f, 0.52f, 1.57f,
                        -0.15f, 0.10f);
                yield base.lerp(brace, g);
            }
            case RIPOSTE -> {
                // Guard -> explosive counter cleave -> crisp return to hip.
                RigPose brace = new RigPose(
                        0.18f, 0.12f, 0.03f,
                        -1.12f, -0.22f, 0.16f,
                        -1.08f, 0.36f, -0.18f,
                        0.26f,
                        1.48f, -0.44f, 0.52f, 1.57f,
                        0f, 0f);
                RigPose cleave = new RigPose(
                        -0.44f, 0.18f, -0.07f,
                        -1.26f, 0.74f, 0.48f,
                        0.34f, -0.36f, -0.42f,
                        0.40f,
                        2.56f, 0.54f, -0.74f, 0.68f,
                        0.16f, 0.12f);
                if (u < 0.16) yield base.lerp(brace, (float) ShuoBladePoseTracker.smooth(u / 0.16));
                if (u < 0.52) yield brace.lerp(cleave, (float) ShuoBladePoseTracker.smooth((u - 0.16) / 0.36));
                yield cleave.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.52) / 0.48));
            }
            case DASH, PURSUE -> {
                // Low-slung flashing dash (YiShan / TaYueBu / WuSheng surge): waist-welded aerodynamic tuck.
                float d = (float) (ShuoBladePoseTracker.smooth(u / 0.20)
                        * (1.0 - ShuoBladePoseTracker.smooth((u - 0.62) / 0.38)));
                RigPose surge = new RigPose(
                        0.30f, 0.34f, 0.04f,
                        0.42f, 0.48f, 0.40f,
                        -0.78f, -0.18f, -0.24f,
                        0.40f,
                        2.28f, 0.32f, -0.36f, 1.24f,
                        0.22f, -0.12f);
                yield base.lerp(surge, d);
            }
            case MOON_FIRST -> {
                // Crescent Cut 1: explosive right-to-left crescent arc with wide waist torque.
                RigPose wind = new RigPose(
                        0.48f, 0.18f, 0.05f,
                        -0.62f, -0.52f, 0.14f,
                        -0.46f, -0.22f, -0.16f,
                        0.32f,
                        1.88f, -0.24f, 0.22f, 1.48f,
                        0.12f, -0.10f);
                RigPose cut = new RigPose(
                        -0.46f, 0.16f, -0.06f,
                        -1.26f, -0.48f, 0.22f,
                        0.30f, -0.36f, -0.38f,
                        0.40f,
                        2.52f, -0.40f, 0.66f, 2.34f,
                        0.14f, 0.12f);
                if (u < 0.18) yield base.lerp(wind, (float) ShuoBladePoseTracker.smooth(u / 0.18));
                if (u < 0.56) yield wind.lerp(cut, (float) ShuoBladePoseTracker.smooth((u - 0.18) / 0.38));
                yield cut.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.56) / 0.44));
            }
            case MOON_SECOND -> {
                // Crescent Cut 2: sweeping left-to-right counter-crescent.
                RigPose wind = new RigPose(
                        -0.42f, 0.14f, -0.05f,
                        -1.30f, -0.44f, 0.20f,
                        -0.24f, -0.22f, -0.22f,
                        0.32f,
                        2.30f, -0.36f, 0.56f, 2.24f,
                        0.10f, 0.08f);
                RigPose cut = new RigPose(
                        0.48f, 0.16f, 0.06f,
                        -1.08f, 0.78f, 0.48f,
                        0.34f, -0.38f, -0.42f,
                        0.40f,
                        2.54f, 0.52f, -0.74f, 0.72f,
                        0.14f, -0.10f);
                if (u < 0.16) yield base.lerp(wind, (float) ShuoBladePoseTracker.smooth(u / 0.16));
                if (u < 0.56) yield wind.lerp(cut, (float) ShuoBladePoseTracker.smooth((u - 0.16) / 0.40));
                yield cut.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.56) / 0.44));
            }
            case MOON_THIRD, RETURNING_MOON -> {
                // Crescent Cut 3 / Returning Moon: high overhead chamber -> decisive downward cleave.
                RigPose high = new RigPose(
                        0.16f, -0.10f, 0.02f,
                        -2.32f, 0.28f, 0.24f,
                        -1.52f, 0.24f, -0.18f,
                        0.28f,
                        1.72f, 0.12f, -0.18f, 1.57f,
                        0.04f, 0f);
                RigPose slam = new RigPose(
                        -0.38f, 0.28f, -0.05f,
                        -0.28f, 0.48f, 0.36f,
                        0.36f, -0.38f, -0.42f,
                        0.46f,
                        2.52f, 0.32f, -0.40f, 1.28f,
                        0.20f, 0.10f);
                if (u < 0.24) yield base.lerp(high, (float) ShuoBladePoseTracker.smooth(u / 0.24));
                if (u < 0.58) yield high.lerp(slam, (float) ShuoBladePoseTracker.smooth((u - 0.24) / 0.34));
                yield slam.lerp(base, (float) ShuoBladePoseTracker.smooth((u - 0.58) / 0.42));
            }
            case SPAWN -> {
                // Grounded sheathed settle on entry (blade remains safely locked inside scabbard).
                float s = (float) Math.sin(Math.PI * u);
                RigPose settle = new RigPose(
                        0.30f, 0.08f, 0.02f,
                        -0.54f, -0.56f, 0.12f,
                        -0.36f, -0.18f, -0.14f,
                        0.20f,
                        1.78f, 0f, 0f, 1.57f,
                        0.04f, -0.04f);
                yield base.lerp(settle, s * 0.75f);
            }
            case SHOWCASE -> {
                float s = (float) (ShuoBladePoseTracker.smooth(u / 0.26)
                        * (1.0 - ShuoBladePoseTracker.smooth((u - 0.68) / 0.32)));
                RigPose pose = new RigPose(
                        0.22f, 0.04f, 0.02f,
                        -1.26f, 0.42f, 0.32f,
                        -0.46f, -0.20f, -0.18f,
                        0.20f,
                        2.12f, 0.18f, -0.28f, 1.52f,
                        0.06f, 0f);
                yield base.lerp(pose, s);
            }
            case INSPECT -> {
                if (!drawn) {
                    // F5 Sheathed Inspect ("Koi-guchi-kiri"): offhand presents scabbard slightly forward,
                    // main hand thumbs tsuba open 38% to inspect the bright edge, pauses, then clicks home.
                    float show = (float) (ShuoBladePoseTracker.smooth(u / 0.24)
                            * (1.0 - ShuoBladePoseTracker.smooth((u - 0.74) / 0.26)));
                    float push = (float) (ShuoBladePoseTracker.smooth((u - 0.08) / 0.22)
                            * (1.0 - ShuoBladePoseTracker.smooth((u - 0.68) / 0.24)));
                    RigPose koi = new RigPose(
                            0.18f, 0.11f, 0.02f,
                            -0.66f - 0.12f * push, -0.46f + 0.22f * push, 0.16f,
                            -0.58f, -0.04f, -0.10f,
                            0.10f,
                            1.78f, 0f, 0f, 1.57f,
                            -0.18f, -0.16f);
                    yield base.lerp(koi, show);
                }
                // F5 Drawn Inspect ("Blade Appraisal"): present katana clearly outside shoulder & head,
                // smoothly rotate wrist to admire curved silver edge, then settle back cleanly (zero rewind).
                float show = (float) (ShuoBladePoseTracker.smooth(u / 0.22)
                        * (1.0 - ShuoBladePoseTracker.smooth((u - 0.76) / 0.24)));
                float appraise = (float) ShuoBladePoseTracker.smooth((u - 0.22) / 0.54);
                RigPose present = new RigPose(
                        0.12f, 0.02f, 0.01f,
                        -1.12f, 0.56f, 0.42f,
                        -0.36f, -0.22f, -0.18f,
                        0.10f,
                        1.48f, 0.30f, -0.24f, base.bladeSpin(),
                        0.04f, 0f);
                RigPose blended = base.lerp(present, show);
                // Full 2*PI smooth wrist appreciation ending congruent to base.bladeSpin() — zero rewind.
                float spin = base.bladeSpin() + (float) (Math.PI * 2.0 * appraise);
                yield new RigPose(
                        blended.bodyYaw(), blended.bodyPitch(), blended.bodyRoll(),
                        blended.mainX(), blended.mainY(), blended.mainZ(),
                        blended.offX(), blended.offY(), blended.offZ(),
                        blended.stride(), blended.wristPitch(), blended.wristYaw(), blended.wristRoll(),
                        spin, blended.sheathPitchAdj(), blended.sheathYawAdj());
            }
            case NONE -> base;
        };
    }

    /**
     * Exact 3D Z-Y-X 12 px waist-pivoted skeletal pose routed from {@code WeaponBodyPose.pose}.
     */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isSleeping() || actor.isVisuallyCrawling()) {
            return;
        }
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = ShuoBladePoseTracker.sample(actor, partial, state.walkAnimationPos, state.walkAnimationSpeed);
        boolean reduced = LobbyClient.reducedMotion();
        RigPose rig = sampleRig(snap, reduced);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart main = left ? model.leftArm : model.rightArm;
        ModelPart off = left ? model.rightArm : model.leftArm;

        float bodyYaw = rig.bodyYaw() * mirror;
        float bodyPitch = rig.bodyPitch();
        float bodyRoll = rig.bodyRoll() * mirror;

        // 1. Apply exact 3D Z-Y-X 12 px waist-pivoted torso transform.
        float ageScale = state.ageScale;
        Vector3f waistOff = waistOriginOffset(bodyYaw, bodyPitch, bodyRoll, ageScale);
        model.body.yRot = bodyYaw;
        model.body.xRot = bodyPitch;
        model.body.zRot = bodyRoll;
        model.body.x += waistOff.x;
        model.body.y += waistOff.y;
        model.body.z += waistOff.z;

        // 2. Rigid-body shoulder and head welding onto the rotated torso.
        Quaternionf torsoRot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f headPos = torsoRot.transform(new Vector3f(0f, 0f, 0f)).add(waistOff);
        model.head.x += headPos.x;
        model.head.y += headPos.y;
        model.head.z += headPos.z;
        model.head.yRot -= bodyYaw * 0.22f;
        if (snap.action() == Action.INSPECT) {
            float look = (float) Math.sin(Math.PI * Math.clamp(snap.progress(), 0.0, 1.0));
            model.head.xRot += (snap.drawn() ? 0.14f : 0.28f) * look;
            model.head.yRot += mirror * (snap.drawn() ? -0.16f : 0.18f) * look;
        }

        boolean slim = state instanceof AvatarRenderState av && av.skin.model() == PlayerModelType.SLIM;
        float shoulderX = (slim ? 4.5f : 5.0f) * ageScale;
        float shoulderY = (slim ? 2.5f : 2.0f) * ageScale;
        Vector3f rShoulder = torsoRot.transform(new Vector3f(-shoulderX, shoulderY, 0f)).add(waistOff);
        Vector3f lShoulder = torsoRot.transform(new Vector3f(shoulderX, shoulderY, 0f)).add(waistOff);
        model.rightArm.x = rShoulder.x;
        model.rightArm.y = rShoulder.y;
        model.rightArm.z = rShoulder.z;
        model.leftArm.x = lShoulder.x;
        model.leftArm.y = lShoulder.y;
        model.leftArm.z = lShoulder.z;

        // 3. Arms: preserve vanilla offhand pose when carrying a real offhand item.
        main.xRot = rig.mainX();
        main.yRot = rig.mainY() * mirror;
        main.zRot = rig.mainZ() * mirror;
        if (actor.getOffhandItem().isEmpty()) {
            off.xRot = rig.offX();
            off.yRot = rig.offY() * mirror;
            off.zRot = rig.offZ() * mirror;
        }

        // 4. 78% pelvis/leg pivot & yaw follow; blend athletic stride smoothly when moving vs grounded stance.
        float legYaw = bodyYaw * 0.78f;
        float hipX = 1.9f * ageScale;
        float hipY = 12.0f * ageScale;
        Quaternionf pelvisRot = new Quaternionf().rotateY(legYaw);
        Vector3f rHip = pelvisRot.transform(new Vector3f(-hipX, hipY, 0f));
        Vector3f lHip = pelvisRot.transform(new Vector3f(hipX, hipY, 0f));
        model.rightLeg.x = rHip.x;
        model.rightLeg.y = rHip.y;
        model.rightLeg.z = rHip.z;
        model.leftLeg.x = lHip.x;
        model.leftLeg.y = lHip.y;
        model.leftLeg.z = lHip.z;
        model.rightLeg.yRot += legYaw;
        model.leftLeg.yRot += legYaw;

        float stillFactor = 1f - Math.clamp(state.walkAnimationSpeed * 1.4f, 0f, 1f);
        float stance = rig.stride() * (0.28f + 0.72f * stillFactor);
        model.leftLeg.xRot += mirror * stance;
        model.rightLeg.xRot -= mirror * stance;
        model.leftLeg.zRot -= stance * 0.22f * stillFactor;
        model.rightLeg.zRot += stance * 0.22f * stillFactor;
    }

    /** Third-person weapon & body-welded scabbard renderer hooked in {@code ShuoHeldLightMixin}. */
    public static boolean submit(Object model, ArmedEntityRenderState state,
                                 ItemStack item, HumanoidArm arm, PoseStack stack,
                                 SubmitNodeCollector collector, int light) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !ClientDataHolder.modEnabled()
                || !(state instanceof AvatarRenderState avatar)
                || state.isInvisible || avatar.isSpectator) {
            return false;
        }
        ItemStack main = state.getMainHandItemStack();
        if (!main.is(ModItems.SHUO_SWORD.get())) return false;
        if (!(HeroStage.actor(avatar) instanceof LivingEntity entity)) return false;
        if (!HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id)
                && (mc.player == null || mc.player.getId() != avatar.id)) {
            return true;
        }
        if (arm != state.mainArm) return false; // real offhand stays in its original hand
        if (!(model instanceof PlayerModel playerModel)) return false;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = ShuoBladePoseTracker.sample(entity, partial, avatar.walkAnimationPos, avatar.walkAnimationSpeed);
        boolean reduced = LobbyClient.reducedMotion();
        RigPose rig = sampleRig(snap, reduced);
        boolean left = arm == HumanoidArm.LEFT;
        boolean slim = entity instanceof AbstractClientPlayer cp
                ? cp.getSkin().model() == PlayerModelType.SLIM
                : avatar.skin.model() == PlayerModelType.SLIM;

        // 1. Compute pure entity-local hip scabbard and fist-centred blade matrices (never invert outer camera stack).
        Matrix4f bodyScabbardLocal = bodyLocalScabbardMatrix(arm, snap, rig, reduced);
        PoseStack localBody = new PoseStack();
        playerModel.body.translateAndRotate(localBody);
        localBody.mulPose(bodyScabbardLocal);
        Matrix4f hipLocal = new Matrix4f(localBody.last().pose());

        stack.pushPose();
        try {
            stack.mulPose(hipLocal);
            ClientItemRenderer.submit(entity, ModItems.SHUO_SCABBARD.get().getDefaultInstance(),
                    ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }

        // 2. Compute pure entity-local fist-centred blade matrix.
        ModelPart mainBone = left ? playerModel.leftArm : playerModel.rightArm;
        Matrix4f armBladeLocal = drawnBladeArmLocalMatrix(rig, left, slim);
        PoseStack localArm = new PoseStack();
        mainBone.translateAndRotate(localArm);
        localArm.mulPose(armBladeLocal);
        Matrix4f handLocal = new Matrix4f(localArm.last().pose());

        // 3. Smoothly interpolate in pure positive-determinant entity-local space between scabbard slide and fist carry.
        float pull = Math.clamp(snap.unsheathed(), 0f, 1f);
        Matrix4f bladeLocal = interpolateEntityLocalBlade(hipLocal, handLocal, pull);

        stack.pushPose();
        try {
            stack.mulPose(bladeLocal);
            ClientItemRenderer.submit(entity, item, ItemDisplayContext.NONE, stack, collector, light);
            if (pull > 0.35f) {
                ShuoHeldLight.submitAtCurrentBlade(avatar, item, arm, stack, collector);
            }
        } finally {
            stack.popPose();
        }
        return true;
    }

    /** Pure-math entity-local transition between hip-sheathed slide and drawn fist grip. */
    public static Matrix4f interpolateEntityLocalBlade(Matrix4f hipLocal, Matrix4f handLocal, float pull) {
        float clamped = Math.clamp(pull, 0f, 1f);
        if (clamped >= 0.995f) {
            return new Matrix4f(handLocal);
        }
        Matrix4f seated = new Matrix4f(hipLocal)
                .translate(0f, -ShuoWeaponState.GRIP_TO_MOUTH - Math.min(0.96f, clamped * 1.4f), 0f);
        if (clamped <= 0.68f) {
            return seated;
        }
        float blend = ShuoRig.ease((clamped - 0.68f) / 0.32f);
        Vector3f pos = seated.getTranslation(new Vector3f())
                .lerp(handLocal.getTranslation(new Vector3f()), blend);
        Quaternionf rot = seated.getNormalizedRotation(new Quaternionf())
                .slerp(handLocal.getNormalizedRotation(new Quaternionf()), blend);
        Vector3f scl = seated.getScale(new Vector3f())
                .lerp(handLocal.getScale(new Vector3f()), blend);
        return new Matrix4f().translationRotateScale(pos, rot, scl);
    }

    private static float lerpF(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
