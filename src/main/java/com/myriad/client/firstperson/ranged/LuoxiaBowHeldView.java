package com.myriad.client.firstperson.ranged;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.ranged.LuoxiaBowPoseTracker.Snapshot;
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
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person 12 px waist-pivoted archer skeletal rig and fist-centred Guixia Bow renderer
 * for Luoxia (落霞).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm holds the bow, +X = player left,
 * -Z = forward, +Y = down):
 * <ul>
 *   <li>{@code body.yRot < 0} drives the right (bow) shoulder forward toward the target and opens
 *       the left (string-drawing) shoulder backward into a genuine side-stance archery draw.</li>
 *   <li>Idle, walk, sprint, and inspect mount the bow directly onto the main-arm fist with positive
 *       forward/outward {@code wristPitch} and {@code wristRoll} so the upper limb clears the elbow,
 *       torso, and cloak completely.</li>
 *   <li>Aiming smoothly quaternion-slerps the bow orientation at the palm from the fist carry frame
 *       to the exact world-aligned aim ray, preventing any 1-frame snap on draw entry or release settle.</li>
 * </ul>
 */
public final class LuoxiaBowHeldView {
    public static final float HELD_SCALE = 0.82f;
    private static final float DEG = (float) (Math.PI / 180.0);

    @FunctionalInterface
    public interface BowMeshSubmitter {
        void submit(LivingEntity actor, Snapshot snap, PoseStack stack, SubmitNodeCollector collector, int light);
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

    private LuoxiaBowHeldView() {}

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative checks. */
    public static RigPose sampleRig(Snapshot snap, float aimYawRad, float aimPitchRad, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.084f);
        float walkPos = snap.walkPos();
        float walkSpeed = snap.walkSpeed();
        float s = smooth(snap.sprintWeight());

        // 1. Poised archer idle: slight side stance, bow arm extended slightly forward-outward with
        //    bow canted cleanly forward-downward (wristPitch=1.22) so the upper limb clears the wrist,
        //    forearm, and shoulder with generous daylight; offhand poised near waist/quiver.
        RigPose ready = new RigPose(
                -0.18f + 0.015f * breath,
                0.03f,
                0.01f,
                -0.44f + 0.025f * breath,
                0.22f,
                0.24f,
                -0.38f - 0.02f * breath,
                0.22f,
                -0.14f,
                0.16f,
                1.22f + 0.02f * breath,
                -0.18f,
                0.30f);

        // 2. Fleet ranger sprint: crisp forward lean (+0.26), bow arm swept back-outward trailing
        //    the bow smoothly along the wind clear of legs and quiver/cloak; offhand pumps naturally.
        float runWave = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                -0.24f - runWave * 0.08f,
                0.26f,
                -0.02f,
                0.42f + runWave * 0.14f,
                0.28f,
                0.38f,
                -0.88f - runWave * 0.36f,
                -0.10f,
                -0.22f,
                0.30f,
                1.36f + runWave * 0.05f,
                -0.12f,
                0.42f);

        RigPose base = ready.lerp(sprint, s);

        // Natural walk modulation when walking without sprinting/aiming/inspecting
        if (walkSpeed > 0.02f && s < 0.95f && snap.aimWeight() < 0.85f && snap.inspectProgress() <= 0f) {
            float w = Math.min(1f, walkSpeed) * (1f - s) * (1f - snap.aimWeight());
            base = new RigPose(
                    base.bodyYaw + runWave * 0.06f * w,
                    base.bodyPitch + 0.07f * w,
                    base.bodyRoll,
                    base.mainX + (0.14f + runWave * 0.18f) * w,
                    base.mainY + 0.04f * w,
                    base.mainZ + 0.06f * w,
                    base.offX - runWave * 0.34f * w,
                    base.offY - 0.10f * w,
                    base.offZ,
                    base.stride * (1f - 0.65f * w),
                    base.wristPitch + (0.12f + runWave * 0.06f) * w,
                    base.wristYaw,
                    base.wristRoll + 0.04f * w);
        }

        RigPose pose = base;

        // 3. Mechanism-linked third-person inspect (「落霞 · 拨弦听羽」)
        if (snap.inspectProgress() > 0f && snap.aimWeight() < 0.15f) {
            pose = sampleInspect(base, snap.inspectProgress());
        }

        // 4. Archery side-stance aiming, full draw, volley & heavy skills (smoothly blended by aimWeight)
        if (snap.aimWeight() > 0.001f) {
            RigPose aim = sampleArchery(snap, aimYawRad, aimPitchRad, t, reduced);
            pose = pose.lerp(aim, smooth(snap.aimWeight()));
        }

        // 5. Directional Slant Step (W: 斜照撤步) — keeps bow steady while banking torso & legs
        if (snap.stepWeight() > 0.001f) {
            float sw = smooth(snap.stepWeight());
            double rad = Math.toRadians(snap.stepDirDeg());
            float sinD = (float) Math.sin(rad);
            float cosD = (float) Math.cos(rad);
            pose = new RigPose(
                    pose.bodyYaw - sinD * 0.16f * sw,
                    pose.bodyPitch + (0.14f + 0.10f * cosD) * sw,
                    pose.bodyRoll - sinD * 0.24f * sw,
                    pose.mainX,
                    pose.mainY,
                    pose.mainZ,
                    pose.offX,
                    pose.offY,
                    pose.offZ,
                    pose.stride + 0.34f * sw,
                    pose.wristPitch,
                    pose.wristYaw,
                    pose.wristRoll);
        }
        return pose;
    }

    private static RigPose sampleArchery(
            Snapshot snap, float aimYawRad, float aimPitchRad, float t, boolean reduced) {
        int skill = snap.skill();
        float draw = snap.drawLevel();
        float recoil = snap.recoilWeight();
        boolean heavy = skill == 1 || skill == 5 || skill == 7;
        boolean volley = skill == 4 || skill == 6;

        // Side-stance torso turn: moderate yaw paired with pelvis/leg follow keeps the archer
        // side-stance silhouette crisp while preventing blocky waist-over-legs corner overhang.
        float stanceYaw = heavy ? -0.44f : (volley ? -0.34f : -0.38f);
        float bodyYaw = stanceYaw - draw * (heavy ? 0.06f : 0.04f) + recoil * 0.08f;
        float bracePitch = switch (skill) {
            case 7 -> 0.12f + draw * 0.04f; // R-B: grounded sniper brace
            case 5 -> 0.09f + draw * 0.04f; // E-B: weighted draw
            case 1 -> 0.07f + draw * 0.03f; // P-B: steady full draw
            case 6 -> 0.06f;                // R-A: wide volley stance
            default -> 0.04f;
        };
        float bodyPitch = bracePitch - recoil * (heavy ? 0.08f : 0.05f);
        float bodyRoll = (skill == 2 ? 0.05f : (skill == 6 ? 0.04f : -0.02f)) * (0.4f + 0.6f * draw);

        // Front (bow) arm: extended firmly forward along aim ray, slight upward kick on recoil.
        float tremor = (!reduced && heavy && draw > 0.92f) ? 0.015f * (float) Math.sin(t * 2.4f) : 0f;
        float mainX = -1.52f + aimPitchRad - recoil * (heavy ? 0.16f : 0.09f) + tremor;
        float mainY = aimYawRad + 0.04f - recoil * 0.05f;
        float mainZ = snap.cantDeg() * DEG * 0.24f + 0.06f;

        // Rear (string-drawing) arm: MC leftArm.yRot > 0 reaches inward toward bowstring;
        // decreasing yRot & lifting elbow (zRot < 0) pulls the string cleanly back toward cheek/jaw
        // without clipping into the torso, then whips open on release follow-through.
        float offX = -1.48f + aimPitchRad + draw * (heavy ? 0.14f : 0.10f) + recoil * (heavy ? 0.32f : 0.20f);
        float offY = aimYawRad + 0.44f - draw * (heavy ? 0.66f : 0.54f) - recoil * (heavy ? 0.50f : 0.34f);
        float offZ = -0.14f - draw * (heavy ? 0.44f : 0.34f) - recoil * 0.32f;

        float stride = heavy ? (0.30f + draw * 0.12f) : (volley ? 0.26f : 0.22f);

        return new RigPose(
                bodyYaw,
                bodyPitch,
                bodyRoll,
                mainX,
                mainY,
                mainZ,
                offX,
                offY,
                offZ,
                stride,
                0.28f,
                0.0f,
                0.06f);
    }

    private static RigPose sampleInspect(RigPose base, float u) {
        // Lift Guixia Bow cleanly across front of chest -> pluck bowstring twice with offhand -> settle
        RigPose present = new RigPose(
                -0.22f, 0.02f, 0.02f,
                -1.18f, -0.26f, 0.22f,
                -1.12f, 0.46f, -0.16f,
                0.14f,
                0.76f, -0.32f, 0.52f);
        RigPose pluck1 = new RigPose(
                -0.14f, 0.00f, -0.02f,
                -1.26f, -0.18f, 0.24f,
                -1.28f, 0.24f, -0.26f,
                0.12f,
                0.68f, -0.18f, 0.38f);
        RigPose pluck2 = new RigPose(
                -0.24f, 0.01f, 0.02f,
                -1.28f, -0.12f, 0.20f,
                -1.18f, 0.14f, -0.34f,
                0.12f,
                0.66f, -0.08f, 0.22f);
        if (u < 0.22f) return base.lerp(present, smooth(u / 0.22f));
        if (u < 0.44f) return present.lerp(pluck1, smooth((u - 0.22f) / 0.22f));
        if (u < 0.68f) return pluck1.lerp(pluck2, smooth((u - 0.44f) / 0.24f));
        return pluck2.lerp(base, smooth((u - 0.68f) / 0.32f));
    }

    /** Exact arm-local bow carry transform (used in idle/walk/sprint/inspect and GameTest checks). */
    public static Matrix4f bowArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        return new Matrix4f()
                .translate(armCenterX / 16f, 9.2f / 16f, -1.25f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .rotateY((float) (-Math.PI * 0.5))
                .rotateX((float) Math.PI)
                .scale(HELD_SCALE, HELD_SCALE, HELD_SCALE);
    }

    private static LivingEntity resolveActor(ArmedEntityRenderState state) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !ClientDataHolder.modEnabled() || !(state instanceof AvatarRenderState a)
                || state.isInvisible || a.isSpectator
                || !state.getMainHandItemStack().is(ModItems.GUIXIA_BOW.get())
                || !(HeroStage.actor(a) instanceof LivingEntity p) || !p.isAlive()) {
            return null;
        }
        if (p == mc.player && (mc.gui.screen() != null || !"luoxia".equals(ClientDataHolder.characterId()))) {
            return null;
        }
        return p;
    }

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

    /** Applies Luoxia's 12 px waist-pivoted archer skeletal rig in {@code LuoxiaBowView.pose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state) {
        LivingEntity actor = resolveActor(state);
        if (actor == null || actor.isSwimming() || actor.isFallFlying()) return;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = LuoxiaBowPoseTracker.sample(actor, partial);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        float aimYawRad = snap.lockedAim()
                ? Mth.wrapDegrees(snap.lockedYaw() - state.bodyRot) * DEG
                : model.head.yRot;
        float aimPitchRad = snap.lockedAim() ? snap.lockedPitch() * DEG : model.head.xRot;
        // Convert aimYaw into right-handed canonical frame before sampling, then mirror back.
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

        // Exact 3D Z-Y-X waist-pivoted torso compensation + rigid-body shoulder/head welding so
        // the torso bottom stays locked to the pelvis under simultaneous yaw + pitch + roll.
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
        model.head.yRot -= bodyYaw * (snap.aimWeight() > 0.25f ? 0.12f : 0.42f);

        Vector3f rShoulder = new Vector3f(-5.0f * ageScale, 2.0f * ageScale, 0f).rotate(torsoRot);
        Vector3f lShoulder = new Vector3f(5.0f * ageScale, 2.0f * ageScale, 0f).rotate(torsoRot);
        model.rightArm.x = waist.x + rShoulder.x;
        model.rightArm.y = crouchY + waist.y + rShoulder.y;
        model.rightArm.z = waist.z + rShoulder.z;
        model.leftArm.x = waist.x + lShoulder.x;
        model.leftArm.y = crouchY + waist.y + lShoulder.y;
        model.leftArm.z = waist.z + lShoulder.z;

        // When aiming, mainY/offY already include world aimYaw; otherwise blend with bodyYaw.
        float bodyCoupling = (1f - smooth(snap.aimWeight())) * 0.42f;
        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * bodyCoupling;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * (bodyCoupling * 0.72f);
            offArm.zRot = rig.offZ() * mirror;
        }

        if (!state.isPassenger) {
            float combatBlend = (snap.aimWeight() > 0.15f || snap.stepWeight() > 0.15f)
                    ? Math.max(snap.aimWeight(), snap.stepWeight())
                    : Math.clamp(1.0f - snap.walkSpeed() * 1.4f, 0f, 1f);
            // Rotate the pelvis/leg pivots along with the torso (80%) so the rectangular waist
            // and leg tops remain seamlessly aligned without exposing a disconnected step ledge.
            float pelvisYaw = bodyYaw * (0.78f * combatBlend + 0.45f * (1f - combatBlend));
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

            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (rig.stride() * 0.34f * mirror + bodyPitch * 0.12f);
                model.leftLeg.xRot += combatBlend * (-rig.stride() * 0.34f * mirror + bodyPitch * 0.12f);
            }
        }
    }

    /**
     * Replaces vanilla third-person held bow rendering with fist-centred Guixia Bow that smoothly
     * transitions between natural carry (idle/walk/sprint/inspect) and world-aligned archery aim.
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
            BowMeshSubmitter meshSubmitter) {
        LivingEntity actor = resolveActor(state);
        if (actor == null || arm != state.mainArm || !item.is(ModItems.GUIXIA_BOW.get())) return false;
        var mc = Minecraft.getInstance();
        if (actor != mc.player && !HeroStage.isPreview(state) && !FogOfWarClient.shouldRenderPlayer(actor.getId())) return true;

        var avatar = (AvatarRenderState) state;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = LuoxiaBowPoseTracker.sample(actor, partial);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        boolean slim = actor instanceof AbstractClientPlayer cp
                && cp.getSkin().model() == PlayerModelType.SLIM;

        float aimYawDeg = snap.lockedAim()
                ? Mth.wrapDegrees(snap.lockedYaw() - avatar.bodyRot)
                : Mth.wrapDegrees(actor.getYRot() - avatar.bodyRot);
        float aimPitchDeg = snap.lockedAim() ? snap.lockedPitch() : actor.getXRot();
        RigPose rig = sampleRig(snap, aimYawDeg * DEG * mirror, aimPitchDeg * DEG, LobbyClient.reducedMotion());

        // Compute the arm-local carry transform in model space (gives exact fist origin + carry rotation).
        PoseStack carryStack = new PoseStack();
        if (parent instanceof PlayerModel pm) {
            ModelPart mainBone = left ? pm.leftArm : pm.rightArm;
            mainBone.translateAndRotate(carryStack);
            carryStack.mulPose(bowArmLocalMatrix(rig, left, slim));
        } else {
            ((ArmedModel<ArmedEntityRenderState>) parent).translateToHand(state, arm, carryStack);
            carryStack.translate(left ? 0.04f : -0.04f, 0.56f, -0.02f);
            carryStack.rotate(Axis.YP.rotationDegrees(-90f));
            carryStack.rotate(Axis.XP.rotationDegrees(180f));
            carryStack.scale(HELD_SCALE, HELD_SCALE, HELD_SCALE);
        }

        Matrix4f carryPose = carryStack.last().pose();
        Vector3f gripPos = carryPose.getTranslation(new Vector3f());
        Quaternionf carryRot = carryPose.getNormalizedRotation(new Quaternionf());

        // Compute the exact world-aligned archery aim rotation at the same fist origin.
        float aimBlend = smooth(snap.aimWeight());
        Quaternionf finalRot;
        if (aimBlend <= 0.001f) {
            finalRot = carryRot;
        } else {
            Quaternionf aimRot = new Quaternionf()
                    .rotateY(aimYawDeg * DEG)
                    .rotateX(aimPitchDeg * DEG)
                    .rotateZ((left ? -1f : 1f) * snap.cantDeg() * DEG)
                    .rotateY((float) (-Math.PI * 0.5))
                    .rotateX((float) Math.PI);
            finalRot = aimBlend >= 0.999f ? aimRot : new Quaternionf(carryRot).slerp(aimRot, aimBlend);
        }

        // Subtle forward push during heavy aiming so the string clears the arm cleanly.
        Vector3f push = new Vector3f(-1f, 0f, 0f).rotate(finalRot).mul(0.05f * aimBlend);

        stack.pushPose();
        try {
            stack.translate(gripPos.x + push.x, gripPos.y + push.y, gripPos.z + push.z);
            stack.rotate(finalRot);
            stack.scale(HELD_SCALE, HELD_SCALE, HELD_SCALE);
            meshSubmitter.submit(actor, snap, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }

    static float smooth(float u) {
        float t = Math.clamp(u, 0f, 1f);
        return t * t * (3f - 2f * t);
    }
}
