package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.TwinClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Paper actors and the reserve twin share the same articulated opera wardrobe and stage stance as the
 * controlled body. Preserves strict enemy visual symmetry (uses only public {@code TwinPosePayload} +
 * public {@code ActorEntity.look()} flags; never leaks identity or health).
 */
public final class OperaRenderer extends EntityRenderer<ActorEntity, OperaRenderer.State> {
    private final ItemModelResolver resolver;

    public OperaRenderer(EntityRendererProvider.Context context) {
        super(context);
        resolver = context.getItemModelResolver();
    }

    public static final class State extends EntityRenderState {
        final ItemStackRenderState[] pieces = new ItemStackRenderState[8];
        float yaw, age, step, flutter, strike, walkBlend;
        boolean visible, wei, friendly;
        Vec3 ownerEye;

        State() {
            java.util.Arrays.setAll(pieces, i -> new ItemStackRenderState());
        }
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(ActorEntity entity, State s, float partial) {
        super.extractRenderState(entity, s, partial);
        var costume = TwinClient.pose(entity.getId());
        s.visible = costume != null && !FogOfWarClient.hiddenActor(entity)
                && (!s.isInvisible || FogOfWarClient.view().detected(entity.getId()));
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null && entity.ownerId() == mc.player.getId() && mc.options.getCameraType().isFirstPerson()
                && mc.getCameraEntity() == mc.player && entity.distanceToSqr(mc.player) < 1.44) {
            s.visible = false;
        }
        s.ownerEye = mc.player != null && entity.ownerId() == mc.player.getId()
                && mc.getCameraEntity() == mc.player && !mc.options.getCameraType().isFirstPerson()
                ? mc.player.getEyePosition(partial) : null;
        if (!s.visible) return;

        s.wei = costume.wei();
        s.friendly = costume.friendlyPaper();
        if (mc.player != null && entity.ownerId() == mc.player.getId() && !s.friendly) {
            s.outlineColor = s.wei ? 0xFF64F4FF : 0xFFFFB64A;
        }
        s.yaw = entity.getYRot(partial);
        float age = entity.tickCount + partial;
        s.age = age;
        boolean walking = (entity.look() & 8) != 0;
        boolean striking = (entity.look() & 16) != 0;
        boolean reduced = LobbyClient.reducedMotion();

        s.walkBlend = walking ? 1.0f : 0.0f;
        s.step = walking ? (float) Math.sin(age * 0.56f) * 0.54f : 0.0f;
        s.flutter = reduced ? 0.0f : (float) Math.sin(age * 0.16f) * (walking ? 0.22f : 0.13f);
        // Smooth rhythmic strike curve during duet/curtain swings instead of a binary snap.
        s.strike = striking ? (0.55f + 0.45f * (float) Math.sin(age * 0.65f)) : 0.0f;

        String root = s.wei ? "opera_wei_" : "opera_zuo_";
        String[] parts = {"hair", "mask", "coat", "arm", "leg", "ribbon", s.wei ? "opera_long" : "red_thread", "opera_short"};
        for (int i = 0; i < parts.length; i++) {
            var item = ModItems.RED_THREAD.get().getDefaultInstance();
            item.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", (i < 6 ? root : "") + parts[i]));
            resolver.updateForLiving(s.pieces[i], item, ItemDisplayContext.NONE, entity);
        }
    }

    private static void draw(State s, PoseStack pose, SubmitNodeCollector out, int index,
                             float x, float y, float z, float pitch, float yaw, float roll, float scale) {
        pose.pushPose();
        pose.translate(x / 16f, y / 16f, z / 16f);
        if (yaw != 0f) pose.rotate(Axis.YP, yaw);
        if (roll != 0f) pose.rotate(Axis.ZP, roll);
        if (pitch != 0f) pose.rotate(Axis.XP, pitch);
        if (scale != 1f) pose.scale(scale, scale, scale);
        s.pieces[index].submit(pose, out, s.lightCoords, OverlayTexture.NO_OVERLAY, s.outlineColor);
        pose.popPose();
    }

    /** Only the owner's third-person view can look through their own actor. */
    public static boolean blocksOwnerView(Vec3 camera, Vec3 eye, Vec3 feet) {
        // Include the headdress and shoulder pieces outside the mob's collision box.
        AABB costume = new AABB(feet.x - .48, feet.y, feet.z - .48,
                feet.x + .48, feet.y + 2.05, feet.z + .48);
        return costume.contains(camera) || costume.clip(camera, eye).isPresent();
    }

    @Override
    public void submit(State s, PoseStack pose, SubmitNodeCollector out, CameraRenderState camera) {
        if (!s.visible || (s.ownerEye != null && blocksOwnerView(camera.pos, s.ownerEye, new Vec3(s.x, s.y, s.z)))) return;
        float breath = LobbyClient.reducedMotion() ? 0f : (float) Math.sin(s.age * 0.095f);
        float torsoYaw = (s.wei ? 0.20f : 0.15f) - s.strike * 0.48f;
        float torsoPitch = (s.wei ? 0.08f : 0.04f) + s.walkBlend * 0.14f + s.strike * 0.12f;

        pose.pushPose();
        pose.rotate(Axis.YP, (float) Math.toRadians(-s.yaw));

        // Subtle waist-pivoted stage stance for legs + upper body.
        for (int sign : new int[]{-1, 1}) {
            float legIdle = (1f - s.walkBlend) * sign * (s.wei ? 0.16f : 0.10f);
            pose.pushPose();
            pose.translate(sign * 0.131f, 0.75f, 0f);
            pose.rotate(Axis.XP, sign * s.step + legIdle);
            draw(s, pose, out, 4, 0, -6, 0, 0, 0, 0, 1f);
            pose.popPose();
        }

        // Upper torso pivot around hips (y = 0.75 blocks = 12 px).
        pose.pushPose();
        pose.translate(0f, 0.75f, 0f);
        pose.rotate(Axis.YP, torsoYaw);
        pose.rotate(Axis.XP, torsoPitch + breath * 0.015f);
        pose.translate(0f, -0.75f, 0f);

        // Coat, hair, and opera mask (head counter-rotates gently to keep gaze forward).
        draw(s, pose, out, 2, 0, 18, 0, 0, 0, 0, 1f);
        draw(s, pose, out, 0, 0, 28, 0, 0.05f, -torsoYaw * 0.55f, 0, 1f);
        draw(s, pose, out, 1, 0, 27.4f, 4.85f, 0.14f, -torsoYaw * 0.55f, s.wei ? 0f : 0.13f, 1f);

        if (s.friendly) {
            pose.pushPose();
            pose.translate(0, 2.36 + breath * 0.04f, 0);
            pose.scale(0.42f, 0.42f, 0.42f);
            draw(s, pose, out, 1, 0, 0, 0, 0, 0, 0.28f + breath * 0.08f, 1f);
            pose.popPose();
        }

        // Flowing back shoulder ribbons (sweep back on walk/strike, gentle drift at idle).
        float ribBack = 0.24f + s.walkBlend * 0.42f + s.strike * 0.36f;
        float ribOut = (s.wei ? 0.44f : 0.54f) + s.strike * 0.30f;
        for (int sign : new int[]{-1, 1}) {
            float wave = sign > 0 ? s.flutter : -s.flutter * 0.78f;
            draw(s, pose, out, 5, sign * 5.0f, 22.8f, -3.6f,
                    ribBack + wave, sign * 0.14f, sign * (ribOut + wave * 0.65f), 1f);
        }

        // Articulated arms & wrist-mounted weapons mirroring OperaHeldView's aesthetic.
        for (int sign : new int[]{-1, 1}) {
            boolean isMain = sign < 0; // Right arm in actor local coords (-X)
            pose.pushPose();
            pose.translate(sign * 0.393f, 1.38f, 0f);

            float armPitch;
            float armYaw;
            float armRoll;
            if (isMain) {
                armPitch = (s.wei ? 0.30f : 0.34f) + s.strike * 1.08f - sign * s.step * 0.65f + breath * 0.03f;
                armYaw = (s.wei ? -0.22f : -0.20f) + s.strike * 0.58f;
                armRoll = -(s.wei ? 0.24f : 0.20f) - s.strike * 0.16f;
            } else {
                armPitch = (s.wei ? 0.54f : 0.42f) + (s.wei ? s.strike * 0.92f : s.strike * 0.35f) - sign * s.step * 0.65f - breath * 0.025f;
                armYaw = s.wei ? -0.20f + s.strike * 0.48f : -0.14f;
                armRoll = s.wei ? 0.24f : 0.20f;
            }

            pose.rotate(Axis.YP, armYaw);
            pose.rotate(Axis.ZP, armRoll);
            pose.rotate(Axis.XP, -armPitch);
            draw(s, pose, out, 3, 0, -4, 0, 0, 0, 0, 1f);

            if (isMain || s.wei) {
                float wPitch = isMain
                        ? (s.wei ? (-0.98f - s.strike * 0.46f) : (-0.82f - s.strike * 0.55f))
                        : (-1.92f + s.strike * 0.88f);
                float wRoll = sign * (s.wei ? 0.24f : 0.26f);
                draw(s, pose, out, isMain ? 6 : 7, 0, -9.2f, 2.0f, wPitch, 0f, wRoll, 0.86f);
            }
            pose.popPose();
        }

        pose.popPose(); // upper torso
        pose.popPose(); // root yaw
    }
}
