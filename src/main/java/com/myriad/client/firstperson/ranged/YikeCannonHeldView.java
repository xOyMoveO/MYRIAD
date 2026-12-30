package com.myriad.client.firstperson.ranged;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.skills.yike.YikeWeaponAnimation;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.ranged.YikeCannonPoseTracker.Snapshot;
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
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person 12 px waist-pivoted rail-cannon skeletal rig and fist-centred Hong Lie renderer
 * for Yike (虹轨·伊珂).
 *
 * <p>MC 26.3 {@link PlayerModel} conventions (+X = player left, -X = player right, +Y = down,
 * -Z = forward):
 * <ul>
 *   <li>Hong Lie's grip is at model origin {@code (0,0,0)}, barrel extends along {@code +Y}
 *       ({@code 14.68 px}), and breech extends along {@code -Y} ({@code 6.10 px}).</li>
 *   <li>Idle, walk, sprint, and inspect mount the grip on the front-outer knuckle of the main fist
 *       with {@code wristPitch ≈ -1.28..-1.46 rad} so the barrel always projects forward/outward
 *       and never flips 180 deg back through the forearm or shoulder.</li>
 *   <li>Aiming, stances (E-A Fixed Artillery, E-B Mobile Array), R-A high-elevation bombardment,
 *       and R-B Prismatic Beam smoothly quaternion-slerp the barrel onto the world-aligned target
 *       sight while the offhand braces the forward shroud and the pelvis/legs rotate 78% with the
 *       torso over an exact 3D Z-Y-X 12 px waist weld.</li>
 * </ul>
 */
public final class YikeCannonHeldView {
    public static final float HELD_SCALE = 1.0f;
    private static final float DEG = (float) (Math.PI / 180.0);

    @FunctionalInterface
    public interface CannonMeshSubmitter {
        void submit(LivingEntity actor, YikeWeaponAnimation.Pose pose, double time,
                    PoseStack stack, SubmitNodeCollector collector, int light);
    }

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

    private YikeCannonHeldView() {}

    /**
     * Exact Z-Y-X waist-pivoted torso origin offset matching {@code ModelPart.translateAndRotate}
     * so the bottom of the 12 px torso remains welded to the hip centre {@code (0, 12, 0)} under
     * combined yaw, pitch, and roll.
     */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        Quaternionf rot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f hip = new Vector3f(0f, 12.0f * ageScale, 0f).rotate(rot);
        return new Vector3f(-hip.x, 12.0f * ageScale - hip.y, -hip.z);
    }

    /**
     * Pure-math arm-local carry transform placing Hong Lie's grip cleanly on the forward knuckle
     * when carried low (idle/walk/sprint) and centred smoothly inside the fist palm when raised
     * to aim, keeping the barrel clear of forearm, shoulder, and torso on both Wide & Slim skins.
     */
    public static Matrix4f cannonArmLocalMatrix(RigPose rig, float aimWeight, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float aim = smooth(aimWeight);
        // Arm origin at shoulder; fist centre at y = 10.2/16. In low-carry (-Z = forward), push to
        // front knuckles (-1.55/16); when raised to aim (-Z = up), centre inside palm (-0.20/16).
        float gripX = (slim ? -0.55f : -1.05f) / 16.0f * mirror;
        float gripY = lerpF(10.25f, 10.10f, aim) / 16.0f;
        float gripZ = lerpF(-1.55f, -0.20f, aim) / 16.0f;
        return new Matrix4f()
                .translate(gripX, gripY, gripZ)
                .rotateY(rig.wristYaw() * mirror)
                .rotateX(rig.wristPitch())
                .rotateZ(rig.wristRoll() * mirror);
    }

    /** Convenience overload defaulting to low-carry ({@code aimWeight = 0}). */
    public static Matrix4f cannonArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        return cannonArmLocalMatrix(rig, 0f, left, slim);
    }

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, float aimYawRad, float aimPitchRad, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.088f);
        float walkPos = snap.walkPos();
        float walkSpeed = snap.walkSpeed();
        float s = smooth(snap.sprintWeight());

        // 1. Poised gunner ready idle: subtle tactical stance, main arm slightly forward & out,
        //    barrel angled cleanly forward-downward (wristPitch = -1.08, arm xRot = -0.34 =>
        //    barrel pitches ~81 deg forward from vertical, well clear of forearm, wrist, and thigh).
        RigPose ready = new RigPose(
                -0.14f + 0.014f * breath,
                0.03f,
                0.01f,
                -0.34f + 0.020f * breath,
                0.10f,
                0.18f,
                -0.22f - 0.018f * breath,
                0.14f,
                -0.12f,
                0.14f,
                -1.08f + 0.018f * breath,
                0.16f,
                0.10f);

        // 2. Fleet gunner sprint: crisp athletic lean (+0.24), main arm holds Hong Lie low-forward
        //    outside the right hip with barrel canted outward-forward clear of leg, arm, and shoulder;
        //    offhand pumps dynamically.
        float runWave = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                -0.16f - runWave * 0.06f,
                0.24f,
                -0.02f,
                -0.46f + runWave * 0.14f,
                0.18f,
                0.28f,
                -0.84f - runWave * 0.36f,
                -0.08f,
                -0.20f,
                0.28f,
                -0.96f + runWave * 0.04f,
                0.28f,
                0.22f);

        RigPose base = ready.lerp(sprint, s);

        // Natural walk modulation when moving without sprinting/aiming/inspecting.
        if (walkSpeed > 0.02f && s < 0.95f && snap.aimWeight() < 0.85f && snap.inspectProgress() <= 0f) {
            float w = Math.min(1f, walkSpeed) * (1f - s) * (1f - snap.aimWeight());
            base = new RigPose(
                    base.bodyYaw + runWave * 0.05f * w,
                    base.bodyPitch + 0.06f * w,
                    base.bodyRoll,
                    base.mainX + (-0.06f + runWave * 0.16f) * w,
                    base.mainY + 0.04f * w,
                    base.mainZ + 0.04f * w,
                    base.offX - runWave * 0.34f * w,
                    base.offY - 0.08f * w,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.wristPitch + runWave * 0.04f * w,
                    base.wristYaw + 0.04f * w,
                    base.wristRoll + 0.03f * w);
        }

        RigPose pose = base;

        // 3. Third-person mechanism-linked inspect (「虹轨 · 三瓣校谱」)
        if (snap.inspectProgress() > 0f && snap.aimWeight() < 0.15f) {
            pose = sampleInspect(base, snap.inspectProgress());
        }

        // 4. Combat aiming, stances, heavy bombardment & prismatic beam
        if (snap.aimWeight() > 0.001f) {
            RigPose combat = sampleCombat(snap, aimYawRad, aimPitchRad, t, reduced);
            pose = pose.lerp(combat, smooth(snap.aimWeight()));
        }

        // 5. W: Refraction Denial (折光棱镜) crisp offhand deployment flourish
        if (snap.denialWeight() > 0.001f) {
            float dw = snap.denialWeight();
            float sweep = (float) Math.sin(Math.PI * snap.denialProgress());
            pose = new RigPose(
                    pose.bodyYaw + 0.18f * dw,
                    pose.bodyPitch + 0.06f * dw,
                    pose.bodyRoll - 0.05f * dw,
                    pose.mainX + 0.16f * dw,
                    pose.mainY + 0.24f * dw,
                    pose.mainZ + 0.12f * dw,
                    lerpF(pose.offX, -1.52f + 0.22f * sweep, dw),
                    lerpF(pose.offY, -0.28f + 0.42f * sweep, dw),
                    lerpF(pose.offZ, -0.34f, dw),
                    pose.stride + 0.14f * dw,
                    pose.wristPitch,
                    pose.wristYaw + 0.14f * dw,
                    pose.wristRoll);
        }

        // 6. P-B Steady Barrier / Calibration micro-pulse
        if (snap.barrierWeight() > 0.001f) {
            float bw = snap.barrierWeight();
            pose = new RigPose(
                    pose.bodyYaw,
                    pose.bodyPitch - 0.03f * bw,
                    pose.bodyRoll,
                    pose.mainX - 0.06f * bw,
                    pose.mainY,
                    pose.mainZ,
                    pose.offX - 0.18f * bw,
                    pose.offY + 0.16f * bw,
                    pose.offZ,
                    pose.stride,
                    pose.wristPitch,
                    pose.wristYaw,
                    pose.wristRoll);
        }

        return pose;
    }

    private static RigPose sampleInspect(RigPose base, float p) {
        float lift = smooth(p / 0.16f) * (1f - smooth((p - 0.80f) / 0.20f));
        float cant = (float) (0.34 * smooth((p - 0.12f) / 0.20f)
                - 0.62 * smooth((p - 0.34f) / 0.22f)
                + 0.38 * smooth((p - 0.56f) / 0.18f)
                - 0.10 * smooth((p - 0.74f) / 0.22f));
        float probe = smooth((p - 0.20f) / 0.14f) * (1f - smooth((p - 0.72f) / 0.14f));
        RigPose inspect = new RigPose(
                -0.18f,
                0.02f,
                0.02f,
                -1.12f,
                -0.28f,
                0.16f,
                -1.08f - 0.10f * probe,
                0.48f + 0.08f * (float) Math.sin(p * Math.PI * 3.0) * probe,
                -0.10f,
                0.16f,
                -0.78f,
                -0.42f + cant * 0.45f,
                cant);
        return base.lerp(inspect, lift);
    }

    private static RigPose sampleCombat(Snapshot snap, float aimYawRad, float aimPitchRad, float t, boolean reduced) {
        float clampedYaw = Math.clamp(aimYawRad, -1.15f, 1.15f);
        float clampedPitch = Math.clamp(aimPitchRad, -1.05f, 1.05f);

        float fixed = smooth(snap.fixedWeight());
        float mobile = smooth(snap.mobileWeight());
        float beam = smooth(snap.beamWeight());
        float beamCharge = smooth(snap.beamChargeWeight());
        float heavyCharge = smooth(snap.heavyChargeWeight());
        float qCharge = smooth(snap.qChargeWeight());

        // Basic recoil kick & graded skill recoil
        double basicRecoil = YikeWeaponAnimation.basicMotion(snap.basicAge()).recoil();
        float recoil = Math.max((float) basicRecoil * 0.55f, snap.recoilWeight() * snap.recoilPower());

        // R-A Distant Bombardment elevates the barrel high during 12t windup to read as heavy mortar fire.
        float highElev = heavyCharge * 0.34f;
        float effPitch = Math.clamp(clampedPitch - highElev, -1.25f, 0.95f);

        // Two-hand support weight: light for basic, firm for Q/Mobile, full braced grip for Fixed/Heavy/Beam.
        float twoHand = Math.clamp(
                0.28f * snap.basicWeight()
                        + 0.72f * qCharge
                        + 0.85f * mobile
                        + 1.00f * fixed
                        + 1.00f * heavyCharge
                        + 1.00f * Math.max(beam, beamCharge)
                        + 0.45f * snap.recoilWeight(),
                0f, 1f);

        float beamVib = (!reduced && beam > 0.2f)
                ? (float) Math.sin(t * 2.4f) * 0.025f * beam : 0f;

        // Torso stance: moderate tactical side-turn (keeps waist clean under 78% pelvis follow).
        float bodyYaw = -0.22f
                - 0.14f * fixed
                - 0.08f * mobile
                - 0.12f * Math.max(beam, beamCharge)
                - 0.10f * heavyCharge
                + clampedYaw * 0.22f;

        // Grounded forward lean for Fixed/Mobile; backward recoil/beam brace resistance.
        float bodyPitch = 0.06f
                + 0.10f * fixed
                + 0.12f * mobile
                + 0.08f * beamCharge
                - 0.08f * heavyCharge
                - 0.10f * beam
                - 0.11f * recoil;

        float bodyRoll = 0.02f * fixed - 0.04f * mobile + 0.03f * recoil;

        // Main (trigger) arm points cleanly along effPitch/clampedYaw with crisp recoil pitch-up.
        float mainX = -1.52f + effPitch - 0.18f * recoil + beamVib;
        float mainY = clampedYaw + 0.08f - 0.12f * twoHand;
        float mainZ = 0.06f + 0.06f * fixed - 0.04f * mobile;

        // Offhand: relaxed counter-balance during light basic shots, sweeping across chest to cradle
        // the forward shroud under the barrel for Q / E-A / E-B / R-A / R-B.
        float lightOffX = -0.58f + effPitch * 0.35f;
        float lightOffY = 0.26f + clampedYaw * 0.25f;
        float lightOffZ = -0.18f;

        float braceOffX = -1.36f + effPitch * 0.98f - 0.14f * recoil - beamVib;
        float braceOffY = 0.58f + clampedYaw * 0.65f + 0.08f * fixed + 0.10f * heavyCharge;
        float braceOffZ = -0.10f - 0.06f * fixed;

        float offX = lerpF(lightOffX, braceOffX, twoHand);
        float offY = lerpF(lightOffY, braceOffY, twoHand);
        float offZ = lerpF(lightOffZ, braceOffZ, twoHand);

        // Wide planted stride for Fixed Artillery, R-A Heavy, and R-B Beam.
        float stride = 0.22f
                + 0.36f * fixed
                + 0.18f * mobile
                + 0.38f * Math.max(beam, beamCharge)
                + 0.32f * heavyCharge
                + 0.14f * recoil;

        return new RigPose(
                bodyYaw, bodyPitch, bodyRoll,
                mainX, mainY, mainZ,
                offX, offY, offZ,
                stride,
                -0.08f, 0.0f, 0.0f);
    }

    private static LivingEntity resolveActor(ArmedEntityRenderState state) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !ClientDataHolder.modEnabled() || !(state instanceof AvatarRenderState a)
                || state.isInvisible || a.isSpectator
                || !state.getMainHandItemStack().is(ModItems.HONG_LIE.get())
                || !(HeroStage.actor(a) instanceof LivingEntity p) || !p.isAlive()) {
            return null;
        }
        if (p == mc.player && (mc.gui.screen() != null || !"yike".equals(ClientDataHolder.characterId()))) {
            return null;
        }
        return p;
    }

    /** Applies Yike's 12 px waist-pivoted rail-cannon skeletal rig in {@code YikeWeaponView.pose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state) {
        LivingEntity actor = resolveActor(state);
        if (actor == null || actor.isSwimming() || actor.isFallFlying()) return;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = YikeCannonPoseTracker.sample(actor, partial);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        Vec3 aim = snap.aimDir();
        float worldAimYaw = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
        float worldAimPitch = (float) Math.toDegrees(-Math.asin(Math.clamp(aim.y, -1.0, 1.0)));
        float aimYawRad = Mth.wrapDegrees(worldAimYaw - state.bodyRot) * DEG;
        float aimPitchRad = worldAimPitch * DEG;

        RigPose rig = sampleRig(snap, aimYawRad * mirror, aimPitchRad, LobbyClient.reducedMotion());

        ModelPart mainArm = left ? model.leftArm : model.rightArm;
        ModelPart offArm = left ? model.rightArm : model.leftArm;

        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = rig.bodyYaw() * mirror;
        float bodyPitch = rig.bodyPitch() * leanScale;
        float bodyRoll = rig.bodyRoll() * mirror;
        float totalBodyPitch = (state.isCrouching ? 0.5f : 0f) + bodyPitch;

        model.body.yRot = bodyYaw;
        model.body.xRot = totalBodyPitch;
        model.body.zRot = bodyRoll;

        // Exact 3D Z-Y-X waist-pivoted torso compensation + rigid-body shoulder/head welding.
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
        model.head.yRot -= bodyYaw * (snap.aimWeight() > 0.25f ? 0.14f : 0.40f);

        Vector3f rShoulder = new Vector3f(-5.0f * ageScale, 2.0f * ageScale, 0f).rotate(torsoRot);
        Vector3f lShoulder = new Vector3f(5.0f * ageScale, 2.0f * ageScale, 0f).rotate(torsoRot);
        model.rightArm.x = waist.x + rShoulder.x;
        model.rightArm.y = crouchY + waist.y + rShoulder.y;
        model.rightArm.z = waist.z + rShoulder.z;
        model.leftArm.x = waist.x + lShoulder.x;
        model.leftArm.y = crouchY + waist.y + lShoulder.y;
        model.leftArm.z = waist.z + lShoulder.z;

        float bodyCoupling = (1f - smooth(snap.aimWeight())) * 0.36f;
        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * bodyCoupling;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * (bodyCoupling * 0.65f);
            offArm.zRot = rig.offZ() * mirror;
        }

        if (!state.isPassenger) {
            boolean groundedStance = snap.fixedWeight() > 0.15f || snap.beamWeight() > 0.15f
                    || snap.beamChargeWeight() > 0.15f || snap.heavyChargeWeight() > 0.15f;
            float stanceBlend = groundedStance
                    ? Math.max(Math.max(snap.fixedWeight(), snap.heavyChargeWeight()),
                    Math.max(snap.beamWeight(), snap.beamChargeWeight()))
                    : Math.clamp(1.0f - snap.walkSpeed() * 1.4f, 0f, 1f);

            // Rotate pelvis/leg pivots 78% with torso so waist & legs remain seamlessly aligned.
            float pelvisYaw = bodyYaw * (0.78f * stanceBlend + 0.48f * (1f - stanceBlend));
            float hipBaseZ = state.isCrouching ? 4.0f * ageScale : 0f;
            float hipBaseY = (state.isCrouching ? 12.2f : 12.0f) * ageScale;
            model.rightLeg.x = -1.9f * (float) Math.cos(pelvisYaw) * ageScale;
            model.rightLeg.z = hipBaseZ + 1.9f * (float) Math.sin(pelvisYaw) * ageScale;
            model.rightLeg.y = hipBaseY;
            model.leftLeg.x = 1.9f * (float) Math.cos(pelvisYaw) * ageScale;
            model.leftLeg.z = hipBaseZ - 1.9f * (float) Math.sin(pelvisYaw) * ageScale;
            model.leftLeg.y = hipBaseY;
            model.rightLeg.yRot += pelvisYaw;
            model.leftLeg.yRot += pelvisYaw;

            if (stanceBlend > 0.01f) {
                float legSpread = rig.stride() * 0.34f * stanceBlend;
                model.rightLeg.xRot += legSpread * mirror + bodyPitch * 0.10f * stanceBlend;
                model.leftLeg.xRot += -legSpread * mirror + bodyPitch * 0.10f * stanceBlend;
                if (groundedStance) {
                    model.rightLeg.zRot += 0.08f * stanceBlend;
                    model.leftLeg.zRot -= 0.08f * stanceBlend;
                }
            }
        }
    }

    /**
     * Replaces vanilla third-person held cannon rendering with fist-centred Hong Lie that smoothly
     * quaternion-slerps between natural forward carry (idle/walk/sprint/inspect) and exact
     * world-aligned cannon aim—completely eliminating the 180-deg forearm-clipping flip.
     */
    @SuppressWarnings("unchecked")
    public static boolean submit(
            ArmedModel<?> parent,
            ArmedEntityRenderState state,
            ItemStack item,
            HumanoidArm arm,
            PoseStack stack,
            SubmitNodeCollector collector,
            int light,
            CannonMeshSubmitter meshSubmitter) {
        LivingEntity actor = resolveActor(state);
        if (actor == null || arm != state.mainArm || !item.is(ModItems.HONG_LIE.get())) return false;
        var mc = Minecraft.getInstance();
        if (actor != mc.player && !HeroStage.isPreview(state) && !FogOfWarClient.shouldRenderPlayer(actor.getId())) return true;

        var avatar = (AvatarRenderState) state;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = YikeCannonPoseTracker.sample(actor, partial);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        boolean slim = actor instanceof AbstractClientPlayer cp
                && cp.getSkin().model() == PlayerModelType.SLIM;

        Vec3 aim = snap.aimDir();
        float worldAimYaw = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
        float worldAimPitch = (float) Math.toDegrees(-Math.asin(Math.clamp(aim.y, -1.0, 1.0)));
        float aimYawDeg = Mth.wrapDegrees(worldAimYaw - avatar.bodyRot);
        float aimPitchDeg = worldAimPitch;

        RigPose rig = sampleRig(snap, aimYawDeg * DEG * mirror, aimPitchDeg * DEG, LobbyClient.reducedMotion());

        // 1. Arm-local carry frame (gives exact fist origin + forward-cant carry rotation).
        PoseStack carryStack = new PoseStack();
        if (parent instanceof PlayerModel pm) {
            ModelPart mainBone = left ? pm.leftArm : pm.rightArm;
            mainBone.translateAndRotate(carryStack);
            carryStack.mulPose(cannonArmLocalMatrix(rig, snap.aimWeight(), left, slim));
        } else {
            ((ArmedModel<ArmedEntityRenderState>) parent).translateToHand(state, arm, carryStack);
            carryStack.translate(left ? 1f / 16f : -1f / 16f, 10f / 16f, -1.5f / 16f);
            carryStack.rotate(new Quaternionf().rotateX((float) (-Math.PI * 0.5)));
        }

        Matrix4f carryPose = carryStack.last().pose();
        Vector3f gripPos = carryPose.getTranslation(new Vector3f());
        Quaternionf carryRot = carryPose.getNormalizedRotation(new Quaternionf());

        // 2. World-aligned cannon aim orientation at the same fist origin (R-A elevates barrel high).
        float aimBlend = smooth(snap.aimWeight());
        float highElevRad = smooth(snap.heavyChargeWeight()) * 0.34f;
        float effPitchRad = Math.clamp(aimPitchDeg * DEG - highElevRad, -1.25f, 0.95f);
        Quaternionf finalRot;
        if (aimBlend <= 0.001f) {
            finalRot = carryRot;
        } else {
            // rotateX(-PI/2) aligns model +Y (barrel) with model -Z (forward) and +Z (belly) down.
            Quaternionf aimRot = new Quaternionf()
                    .rotateY(aimYawDeg * DEG)
                    .rotateX(effPitchRad)
                    .rotateX((float) (-Math.PI * 0.5));
            finalRot = aimBlend >= 0.999f ? aimRot : new Quaternionf(carryRot).slerp(aimRot, aimBlend);
        }

        // 3. Axial recoil along the barrel (-Y in weapon local) + inspect weapon pose articulation.
        YikeWeaponAnimation.Pose meshPose = snap.weaponPose();
        if (snap.inspectProgress() > 0f && snap.aimWeight() < 0.15f) {
            meshPose = YikeWeaponAnimation.inspectSample(snap.inspectProgress(), left).weaponPose();
        }
        double basicRecoil = YikeWeaponAnimation.basicMotion(snap.basicAge()).recoil();
        float axialRecoil = (float) ((meshPose.recoil() - 0.36 * basicRecoil - 0.85 * snap.recoilWeight() * snap.recoilPower()) / 16.0);
        Vector3f alongBarrel = new Vector3f(0f, 1f, 0f).rotate(finalRot).mul(axialRecoil);

        stack.pushPose();
        try {
            stack.translate(gripPos.x + alongBarrel.x, gripPos.y + alongBarrel.y, gripPos.z + alongBarrel.z);
            stack.rotate(finalRot);
            stack.scale(HELD_SCALE, HELD_SCALE, HELD_SCALE);
            double time = mc.level != null ? mc.level.getGameTime() + partial : snap.clockTicks();
            meshSubmitter.submit(actor, meshPose, time, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }

    static float smooth(float u) {
        float t = Math.clamp(u, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static float lerpF(float a, float b, float t) {
        return a + (b - a) * Math.clamp(t, 0f, 1f);
    }
}
