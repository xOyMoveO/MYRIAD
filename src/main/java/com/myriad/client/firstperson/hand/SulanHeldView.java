package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person pose, blade rendering, and toggleable Sulan cosmetics (high ponytail, twin celadon ribbons,
 * feather shoulder ornament, short capelet). Preserves player skin, adapts to slim/wide arms, avoids helmets,
 * and computes ponytail-ribbon inertia separately from capelet inertia.
 */
public final class SulanHeldView {
    private SulanHeldView() {}

    private static AbstractClientPlayer actor(ArmedEntityRenderState s) {
        var mc = Minecraft.getInstance();
        if (!(s instanceof AvatarRenderState a) || a.isSpectator || a.isInvisible || mc.level == null
                || !ClientDataHolder.modEnabled() || !s.getMainHandItemStack().is(ModItems.FENGREN.get())
                || !(mc.level.getEntity(a.id) instanceof AbstractClientPlayer p) || !p.isAlive()
                || (p != mc.player && !FogOfWarClient.shouldRenderPlayer(a.id))) {
            return null;
        }
        return p;
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s) {
        var p = actor(s);
        if (p == null) return;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        var f = SulanMotion.frame(p, partial);
        pose(model, s, f, p.getOffhandItem().isEmpty());
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s, SulanMotion.Frame f, boolean offEmpty) {
        int side = s.mainArm == HumanoidArm.RIGHT ? 1 : -1;
        var main = side == 1 ? model.rightArm : model.leftArm;
        var free = side == 1 ? model.leftArm : model.rightArm;
        float w = f.weight();

        // Wind-stepping agile posture: side-turned torso, cross-step stride, crisp sudden-stop toe tap.
        float torsoTwist = side * (0.20f + 0.24f * f.lateral() * side);
        float leanForward = 0.14f * f.speed() + 0.10f * f.stop();
        float armSweep = 0f, armLift = 0f, freeLift = 0f, stepStride = 0f;

        switch (f.cue()) {
            case CUT1 -> {
                torsoTwist += side * (-0.42f * w);
                armLift = -0.95f * w;
                armSweep = -0.65f * w;
                stepStride = 0.28f * w;
            }
            case CUT2 -> {
                torsoTwist += side * (0.48f * w);
                armLift = -1.25f * w;
                armSweep = 0.62f * w;
                stepStride = -0.22f * w;
            }
            case CUT3 -> {
                torsoTwist += side * (-0.58f * w);
                armLift = -0.78f * w;
                armSweep = -0.95f * w;
                freeLift = -0.55f * w;
                stepStride = 0.34f * w;
            }
            case DASH, ULT_DASH -> {
                leanForward += 0.36f * w;
                torsoTwist += side * 0.35f * w;
                armLift = -0.45f * w;
                armSweep = 0.52f * w;
                freeLift = -0.60f * w;
                stepStride = 0.55f * w;
            }
            case DASH2 -> {
                leanForward += 0.30f * w;
                torsoTwist += side * (-0.48f * w);
                armLift = -0.78f * w;
                armSweep = -0.64f * w;
                freeLift = -0.48f * w;
                stepStride = -0.35f * w;
            }
            case DASH3 -> {
                leanForward += 0.24f * w;
                torsoTwist += side * 0.42f * w;
                armLift = -1.12f * w;
                armSweep = 0.78f * w;
                freeLift = -1.08f * w;
                stepStride = 0.48f * w;
            }
            case DASH_FINISH, ULT_FINISH -> {
                torsoTwist += side * (-0.52f * w);
                armLift = -0.88f * w;
                armSweep = -0.70f * w;
                stepStride = 0.30f * w;
            }
            case THROW, BOOMERANG -> {
                torsoTwist += side * (-0.45f * w);
                armLift = -1.10f * w;
                armSweep = -0.45f * w;
            }
            case WALL -> {
                armLift = -1.30f * w;
                armSweep = 0.40f * w;
                freeLift = -1.15f * w;
            }
            case WINDUP -> {
                leanForward += 0.26f * w;
                armLift = -0.35f * w;
                armSweep = 0.55f * w;
                freeLift = -0.72f * w;
            }
            case DOMAIN -> {
                armLift = -1.05f * w;
                armSweep = 0.72f * w;
                freeLift = -1.05f * w;
            }
            case DOMAIN_COLLAPSE -> {
                leanForward += 0.16f * w;
                armLift = -0.92f * w;
                armSweep = -0.68f * w;
                freeLift = -0.88f * w;
            }
            case INSPECT, VICTORY -> {
                armLift = -1.05f * w;
                armSweep = -0.25f * w;
                freeLift = -0.55f * w;
            }
            case IDLE_WIND -> {
                armLift = (-0.55f + 0.14f * (float) Math.sin(f.age() * 0.18f)) * w;
                freeLift = -0.35f * w;
            }
            case SPAWN -> {
                leanForward += 0.18f * (1f - Math.min(1f, f.age() / 12f));
                armLift = -0.72f * w;
                stepStride = 0.25f * w;
            }
            default -> {}
        }

        // Cosmetic-only final-segment air flip (visual torso/limb roll only, never alters camera/hitbox/position)
        float flipRoll = f.flip() > 0f ? (float) (Math.sin(f.flip() * Math.PI) * 0.65f) : 0f;

        model.body.yRot += torsoTwist;
        model.body.xRot += leanForward + flipRoll * 0.55f;
        model.head.yRot -= torsoTwist * 0.38f;
        // Cross-step & sudden-stop toe tap
        float toeTap = f.stop() * 0.42f + f.land() * 0.28f;
        model.leftLeg.xRot += side * (stepStride + toeTap);
        model.rightLeg.xRot -= side * (stepStride - toeTap * 0.5f);
        model.leftLeg.zRot -= 0.08f * f.lateral();
        model.rightLeg.zRot -= 0.08f * f.lateral();

        main.xRot = main.xRot * 0.35f - 0.34f + armLift - 0.16f * f.speed();
        main.yRot += side * (0.18f + armSweep);
        main.zRot += side * (0.12f + 0.15f * f.lateral());
        if (offEmpty) {
            free.xRot = free.xRot * 0.45f - 0.28f + freeLift;
            free.yRot -= side * (0.20f + 0.22f * f.speed());
            free.zRot -= side * (0.18f + 0.12f * f.stop());
        }
    }

    public static Vector3f palm(PlayerModel model, AvatarRenderState s, HumanoidArm arm) {
        var stack = new PoseStack();
        model.translateToHand(s, arm, stack);
        return stack.last().pose().transformPosition(
                new Vector3f(arm == HumanoidArm.RIGHT ? -0.0625f : 0.0625f, 0.56f, 0f));
    }

    public static boolean submit(
            Object parent, ArmedEntityRenderState s, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm != s.mainArm || !item.is(ModItems.FENGREN.get())) {
            return false;
        }
        var p = actor(s);
        if (p == null) return false;
        var a = (AvatarRenderState) s;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        var f = SulanMotion.frame(p, partial);
        boolean left = arm == HumanoidArm.LEFT;

        // Compute held blade matrix aligned to the posed main hand palm
        var handStack = new PoseStack();
        model.translateToHand(a, arm, handStack);
        Matrix4f itemPose = new Matrix4f(handStack.last().pose())
                .translate(left ? 0.0625f : -0.0625f, 0.56f, -0.06f)
                .rotate(new Quaternionf().rotationXYZ(
                        (float) Math.toRadians(-72f),
                        (float) Math.toRadians(left ? -90f : 90f),
                        (float) Math.toRadians(left ? -10f : 10f)))
                .scale(0.86f);

        var mc = Minecraft.getInstance();
        double distance = mc.player == null ? 0.0 : mc.player.distanceTo(p);
        SulanBladeDetails.submit(p, item, stack, out, light, itemPose, null, f,
                f.clock(), false, left, !p.getOffhandItem().isEmpty(), distance);

        // Toggleable third-person cosmetics (ponytail, twin celadon ribbons, feather shoulder, short capelet)
        if (distance <= 32.0 && ClientPreferences.Option.SULAN_COSMETICS.on()) {
            submitCosmetics(model, p, f, stack, out, light, distance);
        }
        return true;
    }

    private static void submitCosmetics(
            PlayerModel model, AbstractClientPlayer p, SulanMotion.Frame f,
            PoseStack stack, SubmitNodeCollector out, int light, double distance) {
        var kit = new GarbKit(p, stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        int quality = LobbyClient.reducedMotion() ? 0 : ClientPreferences.Option.SULAN_QUALITY.value();

        // 1. Ponytail + bow (avoids helmet cleanly when head armor is equipped)
        if (!hasHelmet) {
            float hairPitch = 0.14f + 0.55f * f.speed() + 0.24f * f.land() + 0.16f * f.stop()
                    + 0.05f * (float) Math.sin(f.clock() * 0.22);
            float hairRoll = f.ribbonLag() * 0.42f;
            kit.part(model.head, "bow", 0f, -6.5f, 4.25f, 0f, 0f, 1f);
            kit.part(model.head, "ponytail", 0f, -6.5f, 4.25f, hairPitch, hairRoll, 1f);
            if (distance <= 24.0) {
                submitHeadRibbons(model.head, f, stack, out, quality);
            }
        }

        // 2. Short capelet (independent inertia from ponytail/ribbons!)
        float capePitch = 0.09f + 0.48f * f.speed() + 0.20f * f.stop() + 0.14f * f.land()
                + 0.04f * (float) Math.sin(f.clock() * 0.17 + 1.2);
        float capeRoll = f.capeLag() * 0.28f;
        kit.part(model.body, "cape", 0f, 0.5f, 2.5f, capePitch, capeRoll, 1f);

        // 3. Feather shoulder ornament & bracers (adapts cleanly to slim vs wide arms!)
        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, armWidth);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, armWidth);
    }

    /** Twin long celadon silk ribbons trailing behind the ponytail bow, simplified across 4 quality tiers. */
    private static void submitHeadRibbons(
            ModelPart head, SulanMotion.Frame f, PoseStack stack, SubmitNodeCollector out, int quality) {
        int segs = Math.min(7, 1 + 2 * quality);
        stack.pushPose();
        try {
            head.translateAndRotate(stack);
            var quads = new ArrayList<Quad>();
            for (int side : new int[]{-1, 1}) {
                Vec3 node = new Vec3(side * 0.08, -0.40, 0.29);
                double len = side < 0 ? 0.88 : 0.72;
                for (int i = 1; i <= segs; i++) {
                    double u = (double) i / segs;
                    double wave = (0.16 + 0.36 * f.speed()) * Math.sin(f.clock() * 0.25 - i * 0.55 + side);
                    Vec3 dir = new Vec3(
                            side * (0.18 + 0.22 * u) + f.ribbonLag() * 0.55 + wave * 0.45,
                            0.55 - 0.38 * f.speed() - 0.18 * f.land(),
                            0.68 + 0.75 * f.speed() + 0.25 * f.stop()
                    ).normalize();
                    Vec3 end = node.add(dir.scale(len / segs));
                    Vec3 across = new Vec3(0.036 - 0.015 * u, 0.008 * side, 0);
                    int color = u < 0.35 ? 0x287C77 : (u < 0.75 ? 0x8BDAC5 : 0xF1F5EA);
                    strip(quads, node, end, across, color, (float) (0.92 - 0.14 * u));
                    node = end;
                }
            }
            AttackTrailRenderer.submit(stack, out, quads);
        } finally {
            stack.popPose();
        }
    }

    private static void strip(List<Quad> q, Vec3 a, Vec3 b, Vec3 v, int color, float alpha) {
        q.add(new Quad(a.subtract(v), b.subtract(v), b.add(v), a.add(v), color, alpha, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        q.add(new Quad(a.add(v), b.add(v), b.subtract(v), a.subtract(v), color, alpha, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }

    private record GarbKit(AbstractClientPlayer p, PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z, float pitch, float roll, float width) {
            var mesh = ModItems.FENGREN.get().getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", "sulan_garb_" + name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x / 16f, y / 16f, z / 16f);
                stack.mulPose(new Matrix4f().rotateZ(roll).rotateX(pitch).scale(width, -1f, -1f));
                ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, stack, out, light);
            } finally {
                stack.popPose();
            }
        }
    }
}
