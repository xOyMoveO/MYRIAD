package com.myriad.client.firstperson.dagger;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.dagger.CenduMotion.Cue;
import com.myriad.client.firstperson.dagger.CenduMotion.Frame;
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
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person exact 3D Z-Y-X 12 px waist-pivoted skeletal rig, dual-palm spear alignment,
 * and smooth mantle/garb renderer for Cendu (渡卫·岑渡 / {@code liangchao_spear}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left, +Y = down, -Z = forward):
 * <ul>
 *   <li>{@code body.yRot > 0}: right shoulder pulls back, left shoulder leads forward (classic spear guard).</li>
 *   <li>{@code rightArm.yRot > 0}, {@code rightArm.zRot > 0}: abducts outward-right clear of hip/torso.</li>
 *   <li>{@code leftArm.yRot > 0}: draws forward-extended arm inward toward chest; kept modest
 *       ({@code <= 0.44 rad}) so the armoured bracer stays cleanly in front of the torso without clipping.</li>
 * </ul>
 */
public final class CenduHeldView {
    private static final float SPEAR_SCALE = 0.94f;
    // Model pixels relative to (8, 8, 8). Keep the whole forward fist below the neck at Y=15.875.
    private static final float FRONT_LIMIT = (11.5f - 8f) / 16f;
    public static final float PELVIS_YAW_FOLLOW = 0.78f;
    public static final float MIN_CLOAK_PITCH = 0.11f;
    public static final float MAX_CORD_PITCH = -0.18f;

    public record RigPose(
            float bodyYaw,
            float bodyPitch,
            float bodyRoll,
            float rearX,
            float rearY,
            float rearZ,
            float frontX,
            float frontY,
            float frontZ,
            float stride,
            float slide,
            float shaftSpin) {

        public RigPose lerp(RigPose to, float w) {
            float t = Math.clamp(w, 0f, 1f);
            return new RigPose(
                    Mth.lerp(t, bodyYaw, to.bodyYaw),
                    Mth.lerp(t, bodyPitch, to.bodyPitch),
                    Mth.lerp(t, bodyRoll, to.bodyRoll),
                    Mth.lerp(t, rearX, to.rearX),
                    Mth.lerp(t, rearY, to.rearY),
                    Mth.lerp(t, rearZ, to.rearZ),
                    Mth.lerp(t, frontX, to.frontX),
                    Mth.lerp(t, frontY, to.frontY),
                    Mth.lerp(t, frontZ, to.frontZ),
                    Mth.lerp(t, stride, to.stride),
                    Mth.lerp(t, slide, to.slide),
                    Mth.lerp(t, shaftSpin, to.shaftSpin));
        }
    }

    public record GarbPose(
            float cloakPitch,
            float cloakRoll,
            float cordPitch,
            float cordRoll,
            float skirtPitch,
            float skirtRoll) {}

    private CenduHeldView() {}

    /** Exact 3D Z-Y-X waist pivot compensation: keeps bottom of 12 px torso anchored over pelvis. */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        float h = 12.0f * (ageScale > 0f ? ageScale : 1.0f);
        Quaternionf rot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f rotatedBottom = rot.transform(new Vector3f(0f, h, 0f));
        return new Vector3f(-rotatedBottom.x, h - rotatedBottom.y, -rotatedBottom.z);
    }

    /** Pure-math third-person skeletal rig sampler shared by rendering and quantitative MotionChecks. */
    public static RigPose sampleRig(Frame f, boolean reduced) {
        float clock = reduced ? 0f : f.clock();
        float breath = reduced ? 0f : (float) Math.sin(clock * 0.11f);
        float walkSway = reduced ? 0f : (float) Math.sin(f.walkPhase()) * f.speed();
        float sprintSway = reduced ? 0f : (float) Math.sin(f.walkPhase()) * f.sprintWeight();
        float w = Math.clamp(f.weight(), 0f, 1f);
        float sw = smooth(f.sprintWeight());

        // Refined spearman standing guard: right hip-side rear grip clear of torso/belt,
        // left front hand extended forward-upward clear of chest & face, spear angled ~45 deg forward-upward.
        RigPose idle = new RigPose(
                0.36f + 0.015f * breath,
                0.04f + 0.012f * breath - 0.10f * f.retreat(),
                0.01f,
                -0.34f + 0.025f * breath + 0.07f * walkSway + 0.22f * f.retreat(),
                0.10f,
                0.18f,
                -1.16f - 0.020f * breath - 0.06f * f.speed() + 0.06f * walkSway,
                0.52f,
                -0.06f,
                0.18f,
                0.0f,
                0.0f);

        // Agile spearman sprint carry: torso leans briskly forward (waist-welded),
        // spear angled forward-low along right flank clear of torso, thighs and ground.
        RigPose sprint = new RigPose(
                0.30f - 0.05f * sprintSway,
                0.125f + 0.013f * Math.abs(sprintSway),
                0.025f,
                -0.14f + 0.10f * sprintSway,
                0.16f,
                0.26f,
                -0.86f - 0.09f * sprintSway,
                0.44f,
                -0.10f,
                0.06f,
                0.04f,
                0.0f);

        RigPose base = idle.lerp(sprint, sw);
        Cue cue = f.cue();
        if (cue == Cue.REST || w <= 1e-4f) {
            return base;
        }

        RigPose target = switch (cue) {
            case POKE -> new RigPose(
                    0.50f, 0.16f, 0.02f,
                    -1.08f, 0.22f, 0.16f,
                    -1.18f, 0.34f, -0.10f,
                    0.34f, -0.14f, 0.0f);
            case LIFT -> new RigPose(
                    0.38f, -0.05f, -0.02f,
                    -0.30f, 0.18f, 0.22f,
                    -1.56f, 0.32f, -0.08f,
                    0.26f, -0.10f, 0.0f);
            case SIDE -> new RigPose(
                    -0.28f, 0.12f, -0.03f,
                    -0.96f, -0.18f, 0.24f,
                    -1.16f, 0.16f, -0.18f,
                    0.30f, -0.12f, 0.0f);
            case HEAVY -> new RigPose(
                    0.60f, 0.26f, 0.03f,
                    -1.26f, 0.24f, 0.14f,
                    -1.14f, 0.32f, -0.10f,
                    0.44f, -0.22f, 0.0f);
            case SHORT -> new RigPose(
                    0.12f, 0.10f, 0.0f,
                    -0.98f, -0.08f, 0.26f,
                    -1.22f, 0.14f, -0.18f,
                    0.26f, 0.22f, 0.0f);
            case CHARGE -> new RigPose(
                    0.66f, 0.14f, 0.02f,
                    0.10f, 0.24f, 0.18f,
                    -1.18f, 0.52f, -0.08f,
                    0.34f, 0.08f, 0.0f);
            case SEND -> new RigPose(
                    0.60f, 0.24f, 0.03f,
                    -1.42f, 0.18f, 0.14f,
                    -1.24f, 0.52f, -0.08f,
                    0.46f, -0.28f, 0.0f);
            case RUSH -> new RigPose(
                    0.42f, 0.28f - 0.16f * f.stop(), 0.03f,
                    -0.28f, 0.20f, 0.26f,
                    -1.06f, 0.42f, -0.10f,
                    0.42f, -0.12f, 0.0f);
            case RETREAT -> new RigPose(
                    0.28f, -0.10f, -0.02f,
                    -0.22f, 0.16f, 0.22f,
                    -1.18f, 0.46f, -0.08f,
                    -0.34f, 0.06f, 0.0f);
            case BRACE -> new RigPose(
                    -0.06f, 0.12f, 0.0f,
                    -1.04f, -0.12f, 0.26f,
                    -1.24f, 0.14f, -0.20f,
                    0.28f, 0.10f, 0.0f);
            case RECOIL -> new RigPose(
                    -0.20f, -0.08f, -0.04f,
                    -0.78f, -0.24f, 0.34f,
                    -1.38f, 0.06f, -0.24f,
                    -0.16f, 0.14f, 0.0f);
            case SWEEP, TURN -> {
                float arc = (float) Math.cos(Math.clamp(f.age() / 7.5f, 0f, 1f) * Math.PI);
                yield new RigPose(
                        0.72f * arc,
                        0.16f,
                        -0.06f * arc,
                        -1.02f - 0.18f * (1f - Math.abs(arc)),
                        0.54f * arc,
                        0.30f,
                        -1.22f,
                        0.26f + 0.30f * arc,
                        -0.20f,
                        0.36f,
                        -0.08f,
                        0.0f);
            }
            case PLANT, WIN -> new RigPose(
                    0.18f, 0.02f, 0.0f,
                    -0.96f, -0.34f, 0.10f,
                    -2.06f, 0.34f, -0.08f,
                    0.18f, 0.24f, 0.0f);
            case WATCH, PICK, KILL -> {
                float sway = (float) Math.sin(f.age() * 0.22f);
                yield new RigPose(
                        0.22f + 0.14f * sway,
                        0.02f,
                        0.02f * sway,
                        -0.88f, -0.10f + 0.14f * sway, 0.22f,
                        -1.26f, 0.18f + 0.10f * sway, -0.18f,
                        0.16f, 0.04f, 0.65f * sway);
            }
            case INSPECT -> sampleInspectRig(f.age(), idle);
            default -> base;
        };

        // Combat cues fully override sprint carry; non-combat cues blend cleanly.
        float combatFactor = cue.ordinal() >= Cue.POKE.ordinal() ? 1f : (1f - 0.85f * sw);
        return base.lerp(target, w * combatFactor);
    }

    /**
     * F5 third-person mechanism-linked weapon inspect (「量潮 · 观锋」):
     * 1) Broad horizontal presentation clear of torso -> 2) shaft-axis 360 deg tide-crest reveal
     * -> 3) upright poise appraisal -> 4) smooth return to guard.
     */
    private static RigPose sampleInspectRig(float age, RigPose guard) {
        float u = Math.clamp(age / (float) CenduSpearPrototype.INSPECT_DURATION, 0f, 1f);
        RigPose present = new RigPose(
                0.08f, 0.02f, 0.0f,
                -0.86f, -0.18f, 0.28f,
                -1.16f, 0.08f, -0.26f,
                0.16f, 0.04f, 0.0f);
        RigPose rollPeak = new RigPose(
                -0.04f, 0.03f, -0.02f,
                -0.98f, -0.22f, 0.30f,
                -1.34f, 0.04f, -0.26f,
                0.16f, 0.02f, (float) (Math.PI * 2.0));
        RigPose upright = new RigPose(
                0.28f, -0.04f, 0.02f,
                -0.44f, 0.16f, 0.20f,
                -1.78f, 0.42f, -0.10f,
                0.20f, 0.08f, (float) (Math.PI * 2.0));

        if (u < 0.20f) {
            return guard.lerp(present, smooth(u / 0.20f));
        }
        if (u < 0.56f) {
            return present.lerp(rollPeak, smooth((u - 0.20f) / 0.36f));
        }
        if (u < 0.80f) {
            return rollPeak.lerp(upright, smooth((u - 0.56f) / 0.24f));
        }
        return upright.lerp(guard, smooth((u - 0.80f) / 0.20f));
    }

    /** Smooth, non-clipping mantle/garb kinematics driven by smoothed speed, sprint & body pitch. */
    public static GarbPose computeGarb(Frame f, float bodyPitch, boolean reduced) {
        float clock = reduced ? 0f : f.clock();
        float breeze = reduced ? 0f : (float) Math.sin(clock * 0.19f) * 0.038f;
        float knotBreeze = reduced ? 0f : (float) Math.sin(clock * 0.31f) * 0.11f;
        float burst = f.cue() == Cue.SWEEP || f.cue() == Cue.RUSH || f.cue() == Cue.SEND
                ? 0.22f * f.weight() : 0f;

        float cloakPitch = Math.clamp(
                0.13f + 0.48f * f.speed() + 0.22f * f.sprintWeight()
                        + 0.14f * Math.max(0f, f.push()) + 0.14f * f.stop() + burst + breeze,
                MIN_CLOAK_PITCH, 0.82f);
        float cloakRoll = Math.clamp(-0.24f * f.turn() - 0.20f * f.lateral() + breeze * 0.6f, -0.34f, 0.34f);

        // Forward-tilt compensation keeps front waist cord cleanly clear of thighs during sprint & lunges.
        float forwardLean = Math.max(0f, bodyPitch);
        float cordPitch = Math.clamp(
                -0.19f - forwardLean * 0.92f - f.sprintWeight() * 0.26f - f.speed() * 0.18f,
                -0.78f, MAX_CORD_PITCH);
        float cordRoll = Math.clamp(knotBreeze + 0.34f * f.turn() + 0.22f * f.lateral(), -0.36f, 0.36f);

        float skirtPitch = -0.06f - 0.10f * f.sprintWeight() - 0.06f * f.speed();
        float skirtRoll = 0.045f + 0.035f * f.sprintWeight();
        return new GarbPose(cloakPitch, cloakRoll, cordPitch, cordRoll, skirtPitch, skirtRoll);
    }

    private static AbstractClientPlayer actor(ArmedEntityRenderState s) {
        var mc = Minecraft.getInstance();
        if (!(s instanceof AvatarRenderState a) || a.isSpectator || a.isInvisible || mc.level == null
                || !ClientDataHolder.modEnabled() || !s.getMainHandItemStack().is(ModItems.LIANGCHAO_SPEAR.get())
                || !(HeroStage.actor(a) instanceof AbstractClientPlayer p) || !p.isAlive()
                || p != mc.player && !HeroStage.isPreview(a) && !FogOfWarClient.shouldRenderPlayer(a.id)) return null;
        return p;
    }

    private static Frame sample(AbstractClientPlayer p, ArmedEntityRenderState s) {
        return CenduMotion.frame(p, s.ageInTicks - (float) Math.floor(s.ageInTicks));
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s) {
        var p = actor(s);
        if (p == null) return;
        var f = sample(p, s);
        pose(model, s, f, p.getOffhandItem().isEmpty());
    }

    static void pose(HumanoidModel<?> model, HumanoidRenderState s, Frame f, boolean support) {
        if (s.swimAmount > 0.05f || s.isFallFlying || s.isPassenger) return;
        int side = s.mainArm == HumanoidArm.RIGHT ? 1 : -1;
        boolean reduced = LobbyClient.reducedMotion();
        RigPose rig = sampleRig(f, reduced);

        float scale = s.ageScale > 0f ? s.ageScale : 1.0f;
        float bodyYaw = side * rig.bodyYaw();
        float bodyPitch = rig.bodyPitch();
        float bodyRoll = side * rig.bodyRoll();

        // 1. Exact 3D Z-Y-X 12 px waist-pivoted torso anchor.
        Vector3f waist = waistOriginOffset(bodyYaw, bodyPitch, bodyRoll, scale);
        model.body.xRot = bodyPitch;
        model.body.yRot = bodyYaw;
        model.body.zRot = bodyRoll;
        model.body.x += waist.x;
        model.body.y += waist.y;
        model.body.z += waist.z;

        // 2. Rigid-body head & neck weld onto rotated torso top.
        model.head.x += waist.x;
        model.head.y += waist.y;
        model.head.z += waist.z;

        // 3. Rigid-body shoulder welds onto rotated torso left/right shoulder sockets (Wide & Slim safe).
        Quaternionf torsoRot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        weldShoulder(model.leftArm, torsoRot, waist);
        weldShoulder(model.rightArm, torsoRot, waist);

        // 4. 78% pelvis yaw & hip-socket follow for both legs, preserving vanilla walk stride while sprinting.
        float pelvisYaw = bodyYaw * PELVIS_YAW_FOLLOW;
        Quaternionf pelvisRot = new Quaternionf().rotateY(pelvisYaw);
        followPelvisLeg(model.leftLeg, pelvisRot, pelvisYaw);
        followPelvisLeg(model.rightLeg, pelvisRot, pelvisYaw);

        float strideDamp = 1.0f - 0.72f * smooth(f.sprintWeight());
        float stride = rig.stride() * strideDamp;
        model.leftLeg.xRot += side * stride;
        model.rightLeg.xRot -= side * stride;

        // 5. Rear (main) & front (support) arm angles.
        ModelPart rear = side == 1 ? model.rightArm : model.leftArm;
        ModelPart front = side == 1 ? model.leftArm : model.rightArm;
        rear.xRot = rig.rearX();
        rear.yRot = side * rig.rearY();
        rear.zRot = side * rig.rearZ();
        if (support) {
            front.xRot = rig.frontX();
            front.yRot = side * rig.frontY();
            front.zRot = side * rig.frontZ();
        }
    }

    private static void weldShoulder(ModelPart arm, Quaternionf torsoRot, Vector3f waist) {
        Vector3f socket = torsoRot.transform(new Vector3f(arm.x, arm.y, arm.z)).add(waist);
        arm.x = socket.x;
        arm.y = socket.y;
        arm.z = socket.z;
    }

    private static void followPelvisLeg(ModelPart leg, Quaternionf pelvisRot, float pelvisYaw) {
        Vector3f hip = pelvisRot.transform(new Vector3f(leg.x, 0f, leg.z));
        leg.x = hip.x;
        leg.z = hip.z;
        leg.yRot += pelvisYaw;
    }

    public static Matrix4f grip(Vector3f rear, Vector3f front, boolean left, float slide) {
        return grip(rear, front, left, slide, 0f);
    }

    public static Matrix4f grip(Vector3f rear, Vector3f front, boolean left, float slide, float spin) {
        var axis = new Vector3f(front).sub(rear);
        float span = axis.length() / SPEAR_SCALE;
        // Center the two hands on the lower shaft. A short grip can slide up, a thrust feeds
        // the spear forward. At wide spreads let the rear palm travel instead of crossing the guard.
        float midpoint = -0.25f + 0.55f * slide;
        float rearY = Math.min(midpoint - span * 0.5f, FRONT_LIMIT - span);
        axis.normalize();
        var rot = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), axis);
        if (left) rot.rotateY((float) Math.PI);
        if (Math.abs(spin) > 1e-4f) rot.rotateY(left ? -spin : spin);
        return new Matrix4f().translation(rear).rotate(rot).scale(SPEAR_SCALE).translate(0, -rearY, 0);
    }

    public static Vector3f palm(PlayerModel model, AvatarRenderState s, HumanoidArm arm) {
        var stack = new PoseStack();
        model.translateToHand(s, arm, stack);
        return stack.last().pose().transformPosition(
                new Vector3f(arm == HumanoidArm.RIGHT ? -0.0625f : 0.0625f, 0.55f, 0));
    }

    public static boolean submit(Object parent, ArmedEntityRenderState s, ItemStack item, HumanoidArm arm,
                                 PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm != s.mainArm || !item.is(ModItems.LIANGCHAO_SPEAR.get()))
            return false;
        var p = actor(s);
        if (p == null) return false;
        var a = (AvatarRenderState) s;
        var f = sample(p, s);
        boolean left = arm == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        RigPose rig = sampleRig(f, reduced);

        var rear = palm(model, a, arm);
        var front = palm(model, a, arm.getOpposite());
        if (!p.getOffhandItem().isEmpty() || rear.distanceSquared(front) < 0.01f) {
            front.set(rear).add(left ? -0.15f : 0.15f, -0.20f, -0.65f);
        }
        var itemPose = grip(rear, front, left, rig.slide(), rig.shaftSpin());
        var mc = Minecraft.getInstance();
        double distance = mc.player == null ? 0 : mc.player.distanceTo(p);
        CenduDetails.submit(p, item, stack, out, light, itemPose, f, false, distance);
        if (distance > 32 || !com.myriad.client.state.ClientPreferences.Option.CENDU_COSMETICS.on()) return true;

        var garb = computeGarb(f, model.body.xRot, reduced);
        var kit = new Kit(p, stack, out, light);
        kit.part(model.body, "belt", 0, 0, 0, 0, 0, 1);
        kit.part(model.body, "cloak", 0, 0, 2.6f, garb.cloakPitch(), garb.cloakRoll(), 1);
        kit.part(model.body, "cord", 2, 10, -3, garb.cordPitch(), garb.cordRoll(), 1);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        float offset = slim ? 0.5f : 1f;
        kit.part(model.leftArm, "arm", offset, 0, 0, 0, 0, slim ? 0.81f : 1f);
        kit.part(model.rightArm, "arm", -offset, 0, 0, 0, 0, slim ? 0.81f : 1f);
        kit.part(model.leftLeg, "skirt", 0.12f, 0, 0, garb.skirtPitch(), garb.skirtRoll(), 1);
        kit.part(model.rightLeg, "skirt", -0.12f, 0, 0, garb.skirtPitch(), -garb.skirtRoll(), 1);
        return true;
    }

    private static float smooth(float u) {
        float t = Math.clamp(u, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private record Kit(AbstractClientPlayer p, PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z, float pitch, float roll, float width) {
            var mesh = ModItems.LIANGCHAO_SPEAR.get().getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", "cendu_mantle_" + name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x / 16f, y / 16f, z / 16f);
                stack.mulPose(new Matrix4f().rotateZ(roll).rotateX(pitch).scale(width, -1, -1));
                ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, stack, out, light);
            } finally {
                stack.popPose();
            }
        }
    }
}
