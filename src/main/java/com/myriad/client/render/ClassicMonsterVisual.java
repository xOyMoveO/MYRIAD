package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.Myriad;
import com.myriad.game.arena.MonsterType;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** Kept on the extracted state so deferred draws never retain a live mob. */
public final class ClassicMonsterVisual {
    public interface Holder {
        ClassicMonsterVisual myriad$classicVisual(boolean create);
    }

    private static final Map<String, MonsterType> NAMES = new HashMap<>();
    private static final Map<MonsterType, ItemStack> MODELS = new EnumMap<>(MonsterType.class);
    static {
        for (MonsterType type : MonsterType.values()) {
            if (type.cherryModel() == null) NAMES.put(type.getNameKey(), type);
        }
    }

    private final ItemStackRenderState item = new ItemStackRenderState();
    private float yaw, height, bob, tilt;
    private boolean active;

    public static void extract(LivingEntity mob, Holder holder, ItemModelResolver resolver, float tick) {
        var name = mob.getCustomName();
        MonsterType type = name != null && name.getContents() instanceof TranslatableContents key
                ? NAMES.get(key.getKey()) : null;
        boolean matches = type != null && type.getEntityType() == mob.getType();
        ClassicMonsterVisual visual = holder.myriad$classicVisual(matches);
        if (visual == null) return;
        visual.active = false;
        if (!matches) return;
        var model = MODELS.computeIfAbsent(type, variant -> CherryRiftAnimation.paperModel(
                Identifier.fromNamespaceAndPath(Myriad.MODID, "classic/" + variant.getId())));
        resolver.updateForNonLiving(visual.item, model, ItemDisplayContext.FIXED, mob);
        visual.active = !visual.item.isEmpty();
        visual.yaw = mob.getYRot(tick);
        // Use actual dimensions, which already include the server's large-boss scale.
        visual.height = switch (type) {
            case GALE_ROC_MATRIARCH -> mob.getBbWidth() * .64F;
            case STONE_SHELL_CRAB -> mob.getBbWidth() * .54F;
            case FROST_WEB_MATRIARCH -> mob.getBbWidth() * .58F;
            default -> mob.getBbHeight();
        };
        float step = mob.walkAnimation.position(tick);
        float weight = Math.min(1, mob.walkAnimation.speed(tick) * 3);
        visual.bob = visual.height * .045F * weight * Math.abs(Mth.sin(step));
        visual.tilt = -.18F * Math.max(0, mob.hurtTime - tick) / 10F;
    }

    public boolean active() { return active; }

    public void submit(LivingEntityRenderState state, PoseStack pose, SubmitNodeCollector collector) {
        if (state.isInvisible) return;
        pose.pushPose();
        pose.translate(0, bob, 0);
        pose.rotate(Axis.YP, -yaw * Mth.DEG_TO_RAD);
        pose.rotate(Axis.XP, tilt);
        pose.scale(height, height, height);
        pose.translate(0, .5F, 0);
        item.submit(pose, collector, state.lightCoords, OverlayTexture.pack(0, state.hasRedOverlay), state.outlineColor);
        pose.popPose();
    }
}
