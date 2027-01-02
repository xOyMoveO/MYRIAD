package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.Myriad;
import com.myriad.game.arena.CherryRiftMonsterEntity;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.realm.SkyCamps;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

public final class CherryRiftMonsterRenderer
        extends EntityRenderer<CherryRiftMonsterEntity, CherryRiftMonsterRenderer.State> {
    private final ItemModelResolver resolver;
    private final Map<SkyCamps.Form,CherryRiftAnimation> skyRigs=new EnumMap<>(SkyCamps.Form.class);
    private final Map<String, ItemStack> models = new java.util.HashMap<>();
    private final Map<MonsterType, CherryRiftAnimation> rigs = new EnumMap<>(MonsterType.class);

    public CherryRiftMonsterRenderer(EntityRendererProvider.Context context) {
        super(context);
        resolver = context.getItemModelResolver();
        CloudforgeOverlay.reload(context.getResourceManager());
        for (var form:SkyCamps.Form.values()) {
            var rig=CherryRiftAnimation.load(context.getResourceManager(),form.model);
            if (rig!=null) skyRigs.put(form,rig);
        }
        for (MonsterType type : MonsterType.values()) {
            if (type.cherryModel() == null) continue;
            CherryRiftAnimation rig = CherryRiftAnimation.load(context.getResourceManager(), modelName(type));
            if (rig != null) rigs.put(type, rig);
        }
    }

    private static String modelName(MonsterType type) {
        return type.getId().startsWith("cloudforge_") ? type.getId() : type.getId().substring("cherry_".length());
    }

    public static final class State extends EntityRenderState {
        final ItemStackRenderState item = new ItemStackRenderState();
        ItemStackRenderState[] parts = new ItemStackRenderState[0];
        CherryRiftAnimation rig;
        CherryRiftAnimation.Clip clip;
        float clipTick;
        MonsterType.CherryModel model;
        float yaw;
        boolean hurt;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(CherryRiftMonsterEntity entity, State state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        MonsterType type = entity.variant();
        var sky=entity.skyForm();
        state.model = sky==null ? type.cherryModel() : sky.body();
        // Ground guardians keep the original authoritative type, dimensions, timing and payout.
        if (sky==null && type.guardian() && CloudforgeOverlay.skyActive())
            sky=type==MonsterType.CLOUDFORGE_SPRING ? SkyCamps.Form.SENTINEL : SkyCamps.Form.COLOSSUS;
        state.yaw = entity.getYRot(partialTick);
        state.hurt = entity.hurtTime > 0 || entity.deathTime > 0;
        state.rig = sky == null ? rigs.get(type) : skyRigs.get(sky);
        state.clip = null;
        if (state.rig != null && entity.isAlive()) {
            float attackProgress = entity.attackAnimationProgress(partialTick);
            if (attackProgress >= 0F) {
                state.clip = state.rig.attack;
                state.clipTick = attackProgress * state.clip.duration();
            } else if (entity.walkAnimation.speed(partialTick) > .02F) {
                state.clip = state.rig.move;
                // Vanilla's walk clock integrates the actual displacement, including slowed movement.
                float reference = (float)Math.min(1, type.getMoveSpeed() / 3);
                state.clipTick = (entity.walkAnimation.position(partialTick) / reference) % state.clip.duration();
            } else if (state.rig.idle!=null) {
                state.clip = state.rig.idle;
                state.clipTick = (entity.tickCount+partialTick) % state.clip.duration();
            }
        }
        if (state.clip == null) {
            // Renderer construction runs during reload, before item components are bound.
            // Death and missing clips must retain the visible form as well as its hitbox.
            ItemStack stack = models.computeIfAbsent(sky == null ? modelName(type) : sky.model,
                    name -> CherryRiftAnimation.paperModel(Identifier.fromNamespaceAndPath(Myriad.MODID, "cherry_rift/" + name)));
            resolver.updateForNonLiving(state.item, stack, ItemDisplayContext.FIXED, entity);
        } else {
            state.parts = state.rig.prepare(resolver, entity, state.parts);
        }
    }

    @Override
    protected float getShadowRadius(State state) {
        return state.boundingBoxWidth * .33F;
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.isInvisible) return;
        super.submit(state, pose, collector, camera);
        pose.pushPose();
        pose.translate(0F, state.model.lift(), 0F);
        // The exported item already faces +Z. Entity yaw zero also faces +Z.
        pose.rotate(Axis.YP, -state.yaw * Mth.DEG_TO_RAD);
        float scale = state.model.scale();
        pose.scale(scale, scale, scale);
        int overlay = OverlayTexture.pack(0, state.hurt);
        if (state.clip == null) {
            state.item.submit(pose, collector, state.lightCoords, overlay, state.outlineColor);
        } else {
            state.rig.submit(state.clip, state.clipTick, state.parts, pose, collector,
                    state.lightCoords, overlay, state.outlineColor);
        }
        pose.popPose();
    }
}
