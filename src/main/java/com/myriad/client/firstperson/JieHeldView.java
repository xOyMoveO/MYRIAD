package com.myriad.client.firstperson;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.JieScythePrototype.Action;
import com.myriad.client.firstperson.JieThirdPersonPose.KeyPose;
import com.myriad.client.firstperson.JieThirdPersonPose.Track;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Third-person two-handed scythe skeleton rig, torso-shoulder coupling, and dynamic split-shard rendering for Jie.
 * Driven from the same weapon-pose events as {@link JieView} so first- and third-person swings, skills, and
 * inspects stay synchronized across local and remote players.
 */
public final class JieHeldView {
    private static final WeakHashMap<LivingEntity, Track> TRACKS = new WeakHashMap<>();

    private JieHeldView() {}

    static void trigger(LivingEntity actor, Action action, double now, int durationTicks, double rate) {
        if (actor == null || action == null) return;
        TRACKS.computeIfAbsent(actor, ignored -> new Track()).trigger(action, now, durationTicks, rate);
    }

    static void startInspect(LivingEntity actor, double now) {
        if (actor == null) return;
        TRACKS.computeIfAbsent(actor, ignored -> new Track()).startInspect(now);
    }

    static void cancelActor(LivingEntity actor) {
        if (actor == null) return;
        var t = TRACKS.get(actor);
        if (t != null) t.cancel();
    }

    static void clearActor(LivingEntity actor) {
        if (actor != null) TRACKS.remove(actor);
    }

    static void reset() {
        TRACKS.clear();
    }

    static void prune(Minecraft mc) {
        if (mc.level == null) {
            TRACKS.clear();
            return;
        }
        TRACKS.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !p.isAlive()
                || !p.getMainHandItem().is(ModItems.QUEYUE.get()));
    }

    public static boolean isActionActive(LivingEntity actor) {
        var t = TRACKS.get(actor);
        return t != null && t.active(actor.tickCount);
    }

    public static Action currentAction(LivingEntity actor) {
        var t = TRACKS.get(actor);
        return t != null && t.active(actor.tickCount) ? t.action() : null;
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor == null || !actor.isAlive() || actor.isSpectator()
                || !actor.getMainHandItem().is(ModItems.QUEYUE.get())) {
            clearActor(actor);
            return;
        }
        if (actor == Minecraft.getInstance().player && ClientDataHolder.buffTicks("g1_stun") > 0) {
            cancelActor(actor);
        }
        if (state.isFallFlying || state.swimAmount > 0.1f) return;

        var track = TRACKS.computeIfAbsent(actor, ignored -> new Track());
        double now = state.ageInTicks;
        boolean local = actor == Minecraft.getInstance().player;
        boolean primed = local
                ? (ClientDataHolder.buffTicks("jie_crescent") > 0 || ClientDataHolder.buffTicks("jie_barrier_wave") > 0)
                : JieView.inDuel(actor);

        boolean sameSample = Double.isFinite(track.lastAge) && Math.abs(now - track.lastAge) < 1e-4;
        KeyPose raw = sameSample
                ? track.lastEvaluated
                : track.sampleAt(now, actor.isSprinting(), state.walkAnimationPos, state.walkAnimationSpeed, primed);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        KeyPose pose = left ? raw.mirror() : raw;

        float crouchXRot = state.isCrouching ? 0.48f : 0f;
        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = pose.bodyYaw();
        float bodyPitch = pose.bodyPitch() * leanScale;
        float bodyRoll = pose.bodyRoll() * leanScale;

        model.body.yRot = bodyYaw;
        model.body.xRot = crouchXRot + bodyPitch;
        model.body.zRot = bodyRoll;

        // Waist-pivoted torso shift keeping hip seam closed and shoulders welded to torso.
        float waistDz = -10.0f * Mth.sin(bodyPitch);
        float waistDy = 10.0f * (1.0f - Mth.cos(bodyPitch));
        float waistDx = 10.0f * Mth.sin(bodyRoll);
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;

        model.body.x = waistDx;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;
        model.head.x = waistDx;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;
        model.head.yRot -= bodyYaw * 0.45f;

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + Mth.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - Mth.sin(bodyRoll) * 5.0f * ageScale;

        if (!state.isPassenger) {
            float stand = Math.clamp(1f - state.walkAnimationSpeed * 1.4f, 0f, 1f);
            float combatBlend = track.active(now) ? Math.max(stand, 0.72f) : stand;
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (pose.stride() * 0.30f - bodyPitch * 0.20f);
                model.leftLeg.xRot += combatBlend * (-pose.stride() * 0.30f + bodyPitch * 0.16f);
                model.rightLeg.yRot += combatBlend * bodyYaw * 0.28f;
                model.leftLeg.yRot += combatBlend * bodyYaw * 0.28f;
            }
        }

        boolean slim = state instanceof AvatarRenderState avatar && avatar.skin.model() == PlayerModelType.SLIM;
        ModelPart mainPart = left ? model.leftArm : model.rightArm;
        ModelPart suppPart = left ? model.rightArm : model.leftArm;

        Vector3f mainShoulder = JieThirdPersonPose.shoulderWorld(mainPart.x, mainPart.y, mainPart.z, !left, slim);
        Vector3f mainTarget = new Vector3f(pose.grip())
                .add(waistDx / 16f, (state.isCrouching ? 3.2f : 0f) / 16f + waistDy / 16f, waistDz / 16f);
        applyAim(mainPart, mainShoulder, mainTarget, !left, bodyYaw);

        if (actor.getOffhandItem().isEmpty()) {
            Vector3f suppShoulder = JieThirdPersonPose.shoulderWorld(suppPart.x, suppPart.y, suppPart.z, left, slim);
            Vector3f supportTarget;
            if (pose.twoHanded() || pose.freeHandTarget() == null) {
                Vector3f mainDir = JieThirdPersonPose.dir(new Vector3f(mainTarget).sub(mainShoulder));
                Vector3f mainPalm = new Vector3f(mainShoulder).fma(JieThirdPersonPose.ARM_LEN, mainDir);
                supportTarget = new Vector3f(mainPalm).fma(JieThirdPersonPose.SUPPORT_OFFSET, pose.shaft());
            } else {
                supportTarget = new Vector3f(pose.freeHandTarget())
                        .add(waistDx / 16f, (state.isCrouching ? 3.2f : 0f) / 16f + waistDy / 16f, waistDz / 16f);
            }
            applyAim(suppPart, suppShoulder, supportTarget, left, bodyYaw);
        }
    }

    private static void applyAim(ModelPart arm, Vector3f shoulder, Vector3f target, boolean isRight, float bodyYaw) {
        Vector3f angles = JieThirdPersonPose.aimArmAngles(shoulder, target, isRight, bodyYaw);
        arm.xRot = angles.x;
        arm.yRot = angles.y;
        arm.zRot = angles.z;
    }

    private static Vector3f palm(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state, HumanoidArm arm) {
        var local = new PoseStack();
        model.translateToHand(state, arm, local);
        return local.last().pose().transformPosition(
                new Vector3f(arm == HumanoidArm.RIGHT ? -0.0625f : 0.0625f, 0.625f, 0f));
    }

    private static ItemStack modelPart(ItemStack base, String name) {
        var copy = base.copy();
        copy.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", name));
        return copy;
    }

    /**
     * Submits Jie's third-person crescent scythe welded to the main palm with split-shard animation
     * and crescent edge sheen. Returns true when handled to replace vanilla's static single-hand mount.
     */
    public static boolean submit(
            ArmedModel<ArmedEntityRenderState> model,
            ArmedEntityRenderState state,
            ItemStack item,
            HumanoidArm arm,
            PoseStack stack,
            SubmitNodeCollector collector,
            int light) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || arm != state.mainArm || !item.is(ModItems.QUEYUE.get())
                || !(state instanceof AvatarRenderState avatar)
                || !(HeroStage.actor(avatar) instanceof LivingEntity actor)) {
            return false;
        }
        if (state.isInvisible || avatar.isSpectator
                || (actor != mc.player && !HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id))) {
            return true;
        }

        var track = TRACKS.get(actor);
        KeyPose raw = track != null ? track.lastEvaluated : JieThirdPersonPose.REST;
        KeyPose pose = arm == HumanoidArm.LEFT ? raw.mirror() : raw;
        Vector3f mainPalm = palm(model, state, arm);
        Matrix4f basis = JieThirdPersonPose.scytheMatrix(mainPalm, pose);

        double distSqr = mc.player.distanceToSqr(actor);
        boolean reduced = LobbyClient.reducedMotion();
        float time = state.ageInTicks;
        float spread = track != null ? track.lastShardSpread : 0f;
        float glow = track != null ? track.lastShardGlow : 0f;
        int chain = JieView.chainTier(actor);
        boolean duel = JieView.inDuel(actor);
        float hover = reduced ? 0f : (float) ((0.022 + 0.008 * chain + (duel ? 0.022 : 0.0))
                * Math.sin(time * (0.15 + 0.03 * chain)));

        stack.pushPose();
        try {
            stack.mulPose(basis);
            if (distSqr > 28.0 * 28.0) {
                // Distant LOD: single combined model.
                ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
            } else {
                ClientItemRenderer.submit(actor, modelPart(item, "queyue_haft"),
                        ItemDisplayContext.NONE, stack, collector, light);
                stack.pushPose();
                try {
                    stack.translate(-spread * 0.55f, hover + spread * 0.85f, 0f);
                    ClientItemRenderer.submit(actor, modelPart(item, "queyue_shards"),
                            ItemDisplayContext.NONE, stack, collector, light);
                } finally {
                    stack.popPose();
                }

                // Subtle crescent lunar sheen along the scythe edge during primed states, skills, duel, or inspect.
                float aura = Math.max(glow, duel ? 0.62f : (chain >= 2 ? 0.14f * chain : 0f));
                if (!reduced && aura > 0.08f && ClientPreferences.Option.EFFECTS.value() > 0) {
                    submitEdgeAura(stack, collector, aura, duel, time);
                }
            }
        } finally {
            stack.popPose();
        }
        return true;
    }

    private static void submitEdgeAura(
            PoseStack stack, SubmitNodeCollector collector, float strength, boolean duel, float time) {
        float pulse = (float) (strength * (0.68 + 0.32 * Math.sin(time * 0.34)));
        int outerColor = duel ? 0xFFF2FF : 0xD8A8FF;
        int innerColor = duel ? 0xC88CFF : 0x8F52FF;
        List<Quad> quads = new ArrayList<>(8);
        // Two-segment curved blade gleam following queyue's real crescent blade profile.
        addDoubleQuad(quads,
                new Vec3(-0.22, 1.28, 0.015), new Vec3(-0.98, 1.22, 0.015),
                new Vec3(-0.74, 0.98, 0.015), new Vec3(-0.20, 1.06, 0.015),
                outerColor, pulse * 0.82f);
        addDoubleQuad(quads,
                new Vec3(-0.98, 1.22, 0.015), new Vec3(-1.46, 0.54, 0.015),
                new Vec3(-1.10, 0.60, 0.015), new Vec3(-0.74, 0.98, 0.015),
                innerColor, pulse * 0.90f);
        AttackTrailRenderer.submit(stack, collector, quads);
    }

    private static void addDoubleQuad(List<Quad> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color, float alpha) {
        if (alpha <= 0.01f) return;
        out.add(new Quad(a, b, c, d, color, alpha, AbilityVfxMaterials.JIE_ARC, false, 0f, 1f));
        out.add(new Quad(d, c, b, a, color, alpha, AbilityVfxMaterials.JIE_ARC, true, 0f, 1f));
    }
}
