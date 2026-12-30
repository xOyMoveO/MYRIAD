package com.myriad.client.firstperson.hand;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.hand.FrostStaffPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/**
 * Third-person waist-pivoted skeletal stance and articulated wrist-mounted staff renderer
 * for Hanze (霜部·寒泽, {@code shuangbing}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right; {@code < 0}: sweeps inward across chest.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: twists right shoulder back; {@code < 0}: drives right shoulder forward.</li>
 *   <li>{@code wristPitch = 0}: staff crown (+Y) stands upright along bone -Y; {@code +PI/2}: aims straight forward (-Z).</li>
 * </ul>
 */
public final class FrostStaffHeldView {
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

    private FrostStaffHeldView() {}

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.085f);
        float walkPos = snap.walkPos();
        float walkSpeed = snap.walkSpeed();
        float s = snap.sprintBlend();

        // 1. Regal upright frost-mage stance: forearm extends forward (-1.18 rad) with staff held nearly
        //    perpendicular to the fist (wristPitch = +1.36 rad ~ 78 deg), yielding a poised +10 deg upright staff.
        RigPose ready = new RigPose(
                0.16f + 0.02f * breath,
                0.03f,
                0.01f,
                -1.18f + 0.03f * breath,
                0.14f,
                0.10f,
                -0.34f - 0.02f * breath,
                0.20f,
                -0.14f,
                0.16f,
                1.36f + 0.02f * breath,
                -0.06f,
                0.04f);

        // 2. Brisk mage sprint: lean forward, arm drops & abducts cleanly outward (-0.26) while keeping
        //    wristPitch positive (+1.44 ~ 82 deg to forearm, worldTilt = +1.18 rad) so idle <-> sprint
        //    and sprint <-> cast transitions never cross wristPitch = 0 (which would pierce the forearm/shoulder).
        float runWave = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                0.24f - runWave * 0.08f,
                0.24f,
                -0.02f,
                -0.26f + runWave * 0.14f,
                0.26f,
                0.36f,
                -0.76f - runWave * 0.34f,
                -0.12f,
                -0.20f,
                0.30f,
                1.44f + runWave * 0.06f,
                0.22f,
                -0.20f);

        RigPose base = ready.lerp(sprint, s);

        if (walkSpeed > 0.02f && s < 0.95f && snap.move() == null && snap.inspectProgress() < 0.0) {
            float w = Math.min(1f, walkSpeed) * (1f - s);
            base = new RigPose(
                    base.bodyYaw + runWave * 0.06f * w,
                    base.bodyPitch + 0.06f * w,
                    base.bodyRoll,
                    base.mainX + runWave * 0.14f * w,
                    base.mainY,
                    base.mainZ + 0.04f * w,
                    base.offX - runWave * 0.30f * w,
                    base.offY,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.wristPitch + runWave * 0.06f * w,
                    base.wristYaw,
                    base.wristRoll);
        }

        if (snap.move() != null && snap.actionProgress() >= 0.0 && snap.actionProgress() < 1.0) {
            return sampleCombatMove(base, snap.move(), snap.actionProgress(), snap.chargeProgress(), t, reduced);
        }

        if (snap.inspectProgress() >= 0.0 && snap.inspectProgress() < 1.0) {
            return sampleInspect(base, snap.inspectProgress());
        }

        return base;
    }

    private static RigPose sampleInspect(RigPose base, double u) {
        // 「凝霜 · 倾杖落雪」: draw staff obliquely across chest to admire the frost crown (world tilt +0.62 -> wp = 1.70),
        // offhand cradles drifting snow, crisp 360 twirl, then upright double tap-plant beside right boot.
        RigPose admire = new RigPose(
                -0.18f, 0.06f, 0.04f,
                -1.08f, -0.34f, -0.06f,
                -0.88f, 0.42f, 0.14f,
                0.14f,
                1.70f, -0.34f, 0.42f);
        RigPose twirl = new RigPose(
                -0.10f, 0.04f, 0.02f,
                -1.18f, -0.10f, 0.12f,
                -0.66f, 0.28f, -0.08f,
                0.16f,
                1.62f, 0.24f, 3.14f);
        RigPose tap = new RigPose(
                0.14f, 0.08f, 0.00f,
                -1.12f, 0.10f, 0.08f,
                -0.38f, 0.22f, -0.12f,
                0.18f,
                1.28f, -0.04f, 6.28f);

        if (u < 0.20) return base.lerp(admire, (float) FrostStaffKinematics.smooth(u / 0.20));
        if (u < 0.54) {
            float sway = (float) Math.sin(Math.PI * (u - 0.20) / 0.34);
            RigPose admired = new RigPose(
                    admire.bodyYaw - 0.08f * sway, admire.bodyPitch + 0.03f * sway, admire.bodyRoll,
                    admire.mainX - 0.08f * sway, admire.mainY - 0.06f * sway, admire.mainZ,
                    admire.offX - 0.10f * sway, admire.offY + 0.06f * sway, admire.offZ,
                    admire.stride,
                    admire.wristPitch + 0.16f * sway, admire.wristYaw, admire.wristRoll + 0.85f * sway);
            return admired;
        }
        if (u < 0.72) return admire.lerp(twirl, (float) FrostStaffKinematics.smooth((u - 0.54) / 0.18));
        if (u < 0.86) return twirl.lerp(tap, (float) FrostStaffKinematics.snapOut((u - 0.72) / 0.14));
        return tap.lerp(new RigPose(base.bodyYaw, base.bodyPitch, base.bodyRoll,
                base.mainX, base.mainY, base.mainZ, base.offX, base.offY, base.offZ,
                base.stride, base.wristPitch, base.wristYaw, base.wristRoll + 6.283185f),
                (float) FrostStaffKinematics.smooth((u - 0.86) / 0.14));
    }

    private static RigPose sampleCombatMove(
            RigPose base, Move move, double p, double chargeProg, float clock, boolean reduced) {
        // World vertical tilt = mainX + wristPitch (0 = vertical upright, +PI/2 = horizontal forward thrust).
        return switch (move) {
            // Basic 1: crisp forward frost-point jab (fist angle stays within natural grip range).
            case FIRST -> threeBeat(base,
                    new RigPose(0.24f, 0.02f, 0f, -1.04f, 0.24f, 0.14f, -0.44f, 0.20f, -0.14f, 0.20f, 1.38f, -0.06f, 0.06f),
                    new RigPose(-0.22f, 0.08f, -0.02f, -1.28f, -0.12f, 0.04f, -0.34f, -0.10f, -0.24f, 0.34f, 2.22f, -0.10f, 0.14f),
                    p, 0.16, 0.40);

            // Basic 2: diagonal arc sweep across torso.
            case SECOND -> threeBeat(base,
                    new RigPose(0.38f, 0.04f, 0.04f, -1.10f, 0.44f, 0.26f, -0.58f, 0.26f, -0.12f, 0.24f, 1.72f, 0.22f, -0.30f),
                    new RigPose(-0.36f, 0.10f, -0.04f, -1.16f, -0.44f, -0.12f, -0.28f, -0.22f, -0.28f, 0.36f, 2.20f, -0.34f, 0.36f),
                    p, 0.18, 0.44);

            // Basic 3: high lift (upright) into crisp downward command point.
            case THIRD -> threeBeat(base,
                    new RigPose(0.14f, -0.04f, 0f, -1.86f, 0.16f, 0.14f, -0.82f, 0.28f, -0.08f, 0.22f, 1.96f, 0.04f, 0.10f),
                    new RigPose(-0.26f, 0.14f, -0.02f, -1.06f, -0.18f, 0.02f, -0.46f, 0.10f, -0.22f, 0.38f, 2.18f, -0.12f, 0.22f),
                    p, 0.20, 0.46);

            // Q Shot 1: quick right-flank icicle jab.
            case NEEDLE -> threeBeat(base,
                    new RigPose(0.26f, 0.03f, 0f, -1.06f, 0.26f, 0.14f, -0.68f, 0.24f, -0.12f, 0.24f, 1.62f, 0.06f, 0.04f),
                    new RigPose(-0.20f, 0.08f, -0.02f, -1.26f, 0.04f, 0.08f, -0.86f, 0.34f, -0.06f, 0.32f, 2.32f, -0.06f, 0.12f),
                    p, 0.16, 0.40);

            // Q Shot 2: quick cross-body left-angled volley.
            case BOUNDARY -> threeBeat(base,
                    new RigPose(-0.08f, 0.04f, 0.02f, -1.12f, -0.10f, 0.04f, -0.92f, 0.32f, -0.04f, 0.28f, 1.76f, -0.18f, 0.18f),
                    new RigPose(-0.32f, 0.10f, -0.03f, -1.24f, -0.26f, -0.06f, -0.60f, 0.14f, -0.20f, 0.36f, 2.34f, -0.22f, 0.26f),
                    p, 0.16, 0.40);

            // Q Heavy 3rd Icicle: deep drawback coil -> horizontal piercing spear lunge (+1.52 forward).
            case CLEAVE -> threeBeat(base,
                    new RigPose(0.56f, 0.06f, 0.06f, -0.82f, 0.40f, 0.30f, -0.96f, 0.34f, 0.04f, 0.30f, 2.12f, 0.20f, -0.24f),
                    new RigPose(-0.44f, 0.22f, -0.05f, -0.96f, -0.16f, 0.02f, -0.44f, -0.24f, -0.34f, 0.54f, 2.48f, -0.14f, 0.30f),
                    p, 0.20, 0.46);

            // W Aim: poised upright wall-drawing stance (+0.20 forward) perpendicular to extended forearm.
            case LINE_READY -> {
                float enter = (float) FrostStaffKinematics.smooth(p / 0.22);
                RigPose aim = new RigPose(
                        0.12f, 0.04f, 0f,
                        -1.30f, 0.14f, 0.10f,
                        -1.26f, 0.22f, -0.06f,
                        0.22f,
                        1.50f, -0.08f, 0.10f);
                yield base.lerp(aim, enter);
            }

            // W Wall Raise: dip low then surge vertically skyward raising the 5x3 frost wall!
            case IAI_RISE -> threeBeat(base,
                    new RigPose(0.22f, 0.16f, 0.02f, -0.88f, -0.14f, 0.08f, -0.78f, 0.28f, -0.08f, 0.32f, 1.20f, -0.10f, 0.12f),
                    new RigPose(-0.18f, -0.08f, -0.04f, -2.28f, 0.18f, 0.16f, -1.62f, -0.14f, -0.22f, 0.40f, 2.32f, 0.12f, 0.22f),
                    p, 0.18, 0.48);

            // E-A Aim: cold focused lock perpendicular to forearm with offhand frost seal.
            case MOON_READY -> {
                float enter = (float) FrostStaffKinematics.smooth(p / 0.22);
                RigPose aim = new RigPose(
                        0.20f, 0.08f, 0f,
                        -1.10f, 0.08f, 0.08f,
                        -1.36f, 0.30f, 0.02f,
                        0.26f,
                        1.60f, -0.12f, 0.08f);
                yield base.lerp(aim, enter);
            }

            // E-A Absolute Zero 17t windup: upright staff drawn cleanly in front of chest compressing cold!
            case IAI_GUARD -> {
                float c = (float) FrostStaffKinematics.smooth(chargeProg);
                float vib = reduced ? 0f : (float) Math.sin(clock * 2.2f) * 0.03f * c;
                RigPose start = new RigPose(
                        0.18f, 0.08f, 0f,
                        -1.20f, -0.10f, 0.04f,
                        -1.18f, 0.36f, 0.08f,
                        0.26f,
                        1.38f, -0.16f, 0.16f);
                RigPose compressed = new RigPose(
                        0.32f + vib, 0.22f, 0.04f,
                        -1.48f + vib, -0.44f, -0.14f,
                        -1.44f - vib, 0.52f, 0.18f,
                        0.40f,
                        1.60f, -0.22f, 0.30f);
                yield start.lerp(compressed, c);
            }

            // E-A Absolute Zero release: instant sovereign high raise -> full-body vertical staff slam into earth!
            case FINAL -> threeBeat(base,
                    new RigPose(0.20f, -0.10f, 0.02f, -2.32f, -0.12f, 0.06f, -1.84f, 0.32f, 0.06f, 0.30f, 2.32f, -0.08f, 0.16f),
                    new RigPose(-0.28f, 0.32f, -0.04f, -1.08f, -0.22f, -0.04f, -0.96f, -0.22f, -0.34f, 0.54f, 1.24f, -0.14f, -0.08f),
                    p, 0.11, 0.44);

            // E-B Glacier Lance: deep spearman coil -> full-extension horizontal piercing thrust (+1.54 forward!).
            case PURSUE -> threeBeat(base,
                    new RigPose(0.66f, 0.08f, 0.06f, -0.78f, 0.46f, 0.36f, -1.24f, 0.16f, -0.06f, 0.38f, 2.12f, 0.24f, -0.28f),
                    new RigPose(-0.56f, 0.26f, -0.06f, -0.94f, -0.16f, 0.02f, -0.26f, -0.34f, -0.42f, 0.62f, 2.48f, -0.16f, -0.32f),
                    p, 0.20, 0.46);

            // U-A Aim: elevated blizzard command stance.
            case FOLLOW_READY -> {
                float enter = (float) FrostStaffKinematics.smooth(p / 0.24);
                RigPose aim = new RigPose(
                        0.16f, -0.04f, 0f,
                        -1.82f, 0.24f, 0.18f,
                        -1.38f, 0.16f, -0.10f,
                        0.26f,
                        1.96f, 0.08f, -0.12f);
                yield base.lerp(aim, enter);
            }

            // U-A Frozen Expanse cast: grand wide sweeping arc carving the 7b blizzard!
            case IAI_SWEEP -> threeBeat(base,
                    new RigPose(-0.46f, 0.08f, -0.04f, -1.42f, -0.52f, -0.14f, -1.42f, 0.36f, 0.04f, 0.36f, 2.26f, -0.36f, 0.38f),
                    new RigPose(0.54f, -0.04f, 0.06f, -1.48f, 0.62f, 0.38f, -1.52f, -0.38f, -0.32f, 0.46f, 2.34f, 0.40f, -0.44f),
                    p, 0.18, 0.50);

            // U-A Frozen Expanse recast shatter: sudden clenched upward-inward snap detonating frozen targets!
            case RECAST_LIFT -> threeBeat(base,
                    new RigPose(-0.22f, 0.18f, -0.02f, -1.16f, -0.24f, -0.04f, -1.32f, 0.28f, 0.02f, 0.34f, 1.66f, -0.18f, 0.22f),
                    new RigPose(0.32f, -0.12f, 0.05f, -2.32f, 0.34f, 0.26f, -1.88f, -0.28f, -0.30f, 0.42f, 2.32f, 0.22f, -0.34f),
                    p, 0.16, 0.46);

            // U-B Winter Bastion: sovereign two-hand sky raise -> broad anchored fortress stance!
            case DOME -> threeBeat(base,
                    new RigPose(0.10f, -0.12f, 0f, -2.36f, -0.18f, 0.04f, -2.26f, 0.24f, -0.04f, 0.30f, 2.36f, 0f, 0.14f),
                    new RigPose(0.28f, 0.14f, 0.04f, -1.42f, 0.54f, 0.36f, -1.48f, -0.46f, -0.36f, 0.52f, 1.64f, 0.28f, -0.30f),
                    p, 0.20, 0.52);

            default -> base;
        };
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose strike, double p, double tWind, double tHold) {
        if (p <= tWind) {
            return base.lerp(windup, (float) FrostStaffKinematics.smooth(p / Math.max(1e-4, tWind)));
        }
        if (p <= tHold) {
            return windup.lerp(strike, (float) FrostStaffKinematics.snapOut((p - tWind) / Math.max(1e-4, tHold - tWind)));
        }
        return strike.lerp(base, (float) FrostStaffKinematics.smooth((p - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    /** Applies Hanze's third-person skeletal posture in {@link com.myriad.client.firstperson.WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = FrostStaffPoseTracker.sampleActor(actor, partial);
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

        // Waist-pivoted torso (12 px height) & shoulder welding so the torso never detaches from
        // the legs or shoulders during sprint lean or combat twists.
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

        // Waist-pivoted main arm holding the frost staff.
        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * 0.45f;
        mainArm.zRot = rig.mainZ() * mirror;

        // Offhand weaves frost seals / balances sprint / frames inspect when offhand stack is empty.
        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * 0.30f;
            offArm.zRot = rig.offZ() * mirror;
        }

        // Planted mage stance stride when standing or executing strong combat moves.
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
     * Replaces vanilla horizontal held rendering with articulated wrist-mounted Shuangbing staff
     * via {@link com.myriad.mixin.client.ShuoHeldLightMixin}.
     */
    public static boolean submit(
            ArmedModel<?> parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!item.is(ModItems.SHUANGBING.get())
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
        Snapshot snap = FrostStaffPoseTracker.sampleActor(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        float mainSign = left ? 1f : -1f;

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            stack.translate((mainSign * 0.25f) / 16f, 10.6f / 16f, -1.1f / 16f);
            stack.mulPose(new Matrix4f()
                    .rotateY(rig.wristYaw() * mirror)
                    .rotateZ(rig.wristRoll() * mirror)
                    .rotateX(rig.wristPitch())
                    .scale(0.84f, -0.84f, -0.84f));
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
