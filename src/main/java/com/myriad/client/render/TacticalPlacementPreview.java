package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myriad.MyriadClient;
import com.myriad.client.gui.choice.SkillChoiceTheme;
import com.myriad.client.hud.TacticalBeltOverlay;
import com.myriad.client.input.TacticalBeltInput;
import com.myriad.client.input.TacticalBeltInput.PreviewKind;
import com.myriad.client.input.TacticalBeltInput.TriggerSource;
import com.myriad.client.platform.ClientItemRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

/**
 * 3D world-space holographic placement preview for placeable tactical supplies (Scout Totem & Spirit Snare).
 * Renders:
 * 1. Ghosted tactical item silhouette + glowing wireframe outline box at the aimed ground position.
 * 2. Ground-hugging effective area ring + translucent highlight band (20 blocks for Totem, 2.5 blocks for Snare).
 * 3. Cast range ring around the player (6 blocks) so the player can move the camera freely to pick a spot.
 */
public final class TacticalPlacementPreview {
    private static final int FULL_BRIGHT = 0x00F000F0;

    private static final int TOTEM_LINE_VALID = 0xEE5EEAD4;
    private static final int TOTEM_FILL_VALID = 0x365EEAD4;
    private static final int TOTEM_BAND_VALID = 0x2648D4BE;
    private static final int TOTEM_CAST_RING = 0x8899E6D8;

    private static final int TRAP_LINE_VALID = 0xEEF5C976;
    private static final int TRAP_FILL_VALID = 0x38F5C976;
    private static final int TRAP_BAND_VALID = 0x2EE8B960;
    private static final int TRAP_CAST_RING = 0x88E4C782;

    private static final int INVALID_LINE = 0xEEF87171;
    private static final int INVALID_FILL = 0x30F87171;

    private TacticalPlacementPreview() {}

    public static void collectSubmits(LevelRenderContext context) {
        PreviewKind kind = TacticalBeltInput.previewKind();
        if (kind == PreviewKind.NONE) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.gui.screen() != null) return;

        Vec3 cameraPos = context.levelState().cameraRenderState.pos;
        if (cameraPos == null) return;

        PoseStack poseStack = context.poseStack();
        SubmitNodeCollector collector = context.submitNodeCollector();
        Vec3 target = TacticalBeltInput.currentTarget(mc);
        boolean valid = target != null;
        double timeSec = (level.getGameTime() + context.levelState().worldPartialTicks) / 20.0;
        float pulse = 0.5f + 0.5f * Mth.sin((float) (timeSec * 5.0));

        // 1. Cast-range ring around player feet
        double castRadius = kind.castRadius();
        int castColor = kind == PreviewKind.SCOUT_TOTEM ? TOTEM_CAST_RING : TRAP_CAST_RING;
        Vec3[] castRing = sampleGroundRing(level, player.position(), castRadius, 64, 0.06);
        submitGroundRingLines(poseStack, collector, cameraPos, castRing, castColor, 1.8f);

        // 2. Placement target (or max-range aim indicator when out of range)
        Vec3 displayPos = valid
                ? target
                : player.getEyePosition().add(player.getLookAngle().scale(castRadius));

        double halfW = kind == PreviewKind.SCOUT_TOTEM ? 0.34 : 0.42;
        double height = kind == PreviewKind.SCOUT_TOTEM ? 1.02 : 0.46;
        int lineColor = !valid ? INVALID_LINE : (kind == PreviewKind.SCOUT_TOTEM ? TOTEM_LINE_VALID : TRAP_LINE_VALID);
        int fillColor = !valid ? INVALID_FILL : (kind == PreviewKind.SCOUT_TOTEM ? TOTEM_FILL_VALID : TRAP_FILL_VALID);
        int bandColor = kind == PreviewKind.SCOUT_TOTEM ? TOTEM_BAND_VALID : TRAP_BAND_VALID;

        // 2a. Ghosted item model inside the outline frame (rendered slightly lifted & gently breathing)
        if (valid) {
            poseStack.pushPose();
            try {
                float bob = 0.03f * Mth.sin((float) (timeSec * 4.2));
                double itemY = displayPos.y + (kind == PreviewKind.SCOUT_TOTEM ? 0.50 : 0.44) + bob;
                poseStack.translate(displayPos.x - cameraPos.x, itemY - cameraPos.y, displayPos.z - cameraPos.z);
                poseStack.rotate(Axis.YP, (float) Math.toRadians(-player.getYRot()));
                float s = 0.96f + 0.03f * pulse;
                poseStack.scale(s, s, s);
                ClientItemRenderer.submit(player, new ItemStack(kind.item()), ItemDisplayContext.FIXED,
                        poseStack, collector, FULL_BRIGHT);
            } finally {
                poseStack.popPose();
            }
        }

        // 2b. Translucent holographic prism & wireframe outline box of the tactical item
        double bx = displayPos.x - cameraPos.x;
        double by = displayPos.y - cameraPos.y + 0.02;
        double bz = displayPos.z - cameraPos.z;
        submitTranslucentBox(poseStack, collector, bx, by, bz, halfW, height, fillColor);
        submitWireframeBox(poseStack, collector, bx, by, bz, halfW, height, lineColor, valid ? 2.6f : 2.2f);

        // 2c. Effective area ring & translucent ground band around valid target
        if (valid) {
            double effectRadius = kind.effectRadius();
            int segments = kind == PreviewKind.SCOUT_TOTEM ? 96 : 48;
            Vec3[] effectRing = sampleGroundRing(level, displayPos, effectRadius, segments, 0.08);
            submitGroundRingLines(poseStack, collector, cameraPos, effectRing, lineColor, 2.8f);

            // Translucent ground band / disk for clear area-of-effect readability
            double innerBandRadius = kind == PreviewKind.SCOUT_TOTEM ? Math.max(0.5, effectRadius - 0.85) : 0.12;
            Vec3[] innerRing = sampleGroundRing(level, displayPos, innerBandRadius, segments, 0.06);
            submitGroundRingBand(poseStack, collector, cameraPos, innerRing, effectRing, bandColor);

            // Small pulsing anchor ring right beneath the tactical item
            Vec3[] footRing = sampleGroundRing(level, displayPos, halfW + 0.16 + 0.04 * pulse, 24, 0.05);
            submitGroundRingLines(poseStack, collector, cameraPos, footRing, lineColor, 2.0f);
        }
    }

    /** Renders a compact crosshair hint while holding a placeable tactical item key. */
    public static void renderHudHint(GuiGraphicsExtractor gui, Font font) {
        PreviewKind kind = TacticalBeltInput.previewKind();
        if (kind == PreviewKind.NONE) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.gui.screen() != null || mc.gui.hud.isHidden()) return;

        Vec3 target = TacticalBeltInput.currentTarget(mc);
        boolean valid = target != null;
        String keyLabel = triggerKeyLabel(mc, TacticalBeltInput.triggerSource());
        String cancelLabel = TacticalBeltInput.triggerSource() == TriggerSource.HELD_USE
                ? Component.translatable("hud.myriad.placement_preview.cancel_left").getString()
                : Component.translatable("hud.myriad.placement_preview.cancel_right").getString();

        Component text;
        if (valid) {
            String itemName = Component.translatable(
                    kind == PreviewKind.SCOUT_TOTEM ? "item.myriad.scout_totem" : "item.myriad.spirit_snare").getString();
            String radiusText = kind == PreviewKind.SCOUT_TOTEM ? "20" : "2.5";
            text = Component.translatable("hud.myriad.placement_preview.ready", keyLabel, itemName, radiusText, cancelLabel);
        } else {
            text = Component.translatable("hud.myriad.placement_preview.invalid", cancelLabel);
        }

        int cx = gui.guiWidth() / 2;
        int cy = gui.guiHeight() / 2 + 24;
        int tw = font.width(text);
        int padX = 8;
        int x0 = cx - tw / 2 - padX;
        int y0 = cy - 2;
        int w = tw + padX * 2;
        int h = 14;
        int border = !valid ? 0xCCEF4444
                : (kind == PreviewKind.SCOUT_TOTEM ? 0xCC5EEAD4 : 0xCCF5C976);
        int textColor = !valid ? 0xFFFFB4B4
                : (kind == PreviewKind.SCOUT_TOTEM ? SkillChoiceTheme.JADE : SkillChoiceTheme.GOLD_BRIGHT);

        gui.fill(x0, y0, x0 + w, y0 + h, 0xCC09161D);
        gui.outline(x0, y0, w, h, border);
        gui.centeredText(font, text, cx, y0 + 3, textColor);
    }

    private static String triggerKeyLabel(Minecraft mc, TriggerSource source) {
        return switch (source) {
            case BELT_VISION -> {
                String k = TacticalBeltOverlay.keyCap(MyriadClient.KEY_SUPPLY_VISION);
                yield k.isEmpty() ? "X" : k;
            }
            case BELT_TRAP -> {
                String k = TacticalBeltOverlay.keyCap(MyriadClient.KEY_SUPPLY_TRAP);
                yield k.isEmpty() ? "G" : k;
            }
            case HELD_USE -> mc.options.keyUse.getTranslatedKeyMessage().getString();
            case NONE -> "";
        };
    }

    private static void submitWireframeBox(
            PoseStack poseStack, SubmitNodeCollector collector,
            double cx, double baseY, double cz, double halfW, double height, int argb, float lineWidth) {
        float x0 = (float) (cx - halfW);
        float x1 = (float) (cx + halfW);
        float y0 = (float) baseY;
        float y1 = (float) (baseY + height);
        float z0 = (float) (cz - halfW);
        float z1 = (float) (cz + halfW);

        collector.submitCustomGeometry(poseStack, RenderTypes.linesTranslucentNoDepthWrite(), (pose, buf) -> {
            // Bottom rectangle
            line(buf, pose, x0, y0, z0, x1, y0, z0, argb, lineWidth);
            line(buf, pose, x1, y0, z0, x1, y0, z1, argb, lineWidth);
            line(buf, pose, x1, y0, z1, x0, y0, z1, argb, lineWidth);
            line(buf, pose, x0, y0, z1, x0, y0, z0, argb, lineWidth);
            // Top rectangle
            line(buf, pose, x0, y1, z0, x1, y1, z0, argb, lineWidth);
            line(buf, pose, x1, y1, z0, x1, y1, z1, argb, lineWidth);
            line(buf, pose, x1, y1, z1, x0, y1, z1, argb, lineWidth);
            line(buf, pose, x0, y1, z1, x0, y1, z0, argb, lineWidth);
            // Vertical edges
            line(buf, pose, x0, y0, z0, x0, y1, z0, argb, lineWidth);
            line(buf, pose, x1, y0, z0, x1, y1, z0, argb, lineWidth);
            line(buf, pose, x1, y0, z1, x1, y1, z1, argb, lineWidth);
            line(buf, pose, x0, y0, z1, x0, y1, z1, argb, lineWidth);
            // Subtle crosshairs on base footprint
            line(buf, pose, x0, y0, z0, x1, y0, z1, (argb & 0x00FFFFFF) | 0x77000000, lineWidth * 0.7f);
            line(buf, pose, x1, y0, z0, x0, y0, z1, (argb & 0x00FFFFFF) | 0x77000000, lineWidth * 0.7f);
        });
    }

    private static void submitTranslucentBox(
            PoseStack poseStack, SubmitNodeCollector collector,
            double cx, double baseY, double cz, double halfW, double height, int argb) {
        float x0 = (float) (cx - halfW);
        float x1 = (float) (cx + halfW);
        float y0 = (float) baseY;
        float y1 = (float) (baseY + height);
        float z0 = (float) (cz - halfW);
        float z1 = (float) (cz + halfW);

        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buf) -> {
            // 4 vertical side faces + top + bottom (debugQuads disables cull)
            quad(buf, pose, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, argb);
            quad(buf, pose, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, argb);
            quad(buf, pose, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, argb);
            quad(buf, pose, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, argb);
            quad(buf, pose, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, argb);
            quad(buf, pose, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, argb);
        });
    }

    private static void submitGroundRingLines(
            PoseStack poseStack, SubmitNodeCollector collector,
            Vec3 cameraPos, Vec3[] points, int argb, float lineWidth) {
        int n = points.length;
        float[] rx = new float[n];
        float[] ry = new float[n];
        float[] rz = new float[n];
        boolean[] ok = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (points[i] != null) {
                ok[i] = true;
                rx[i] = (float) (points[i].x - cameraPos.x);
                ry[i] = (float) (points[i].y - cameraPos.y);
                rz[i] = (float) (points[i].z - cameraPos.z);
            }
        }
        collector.submitCustomGeometry(poseStack, RenderTypes.linesTranslucentNoDepthWrite(), (pose, buf) -> {
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                if (!ok[i] || !ok[j]) continue;
                line(buf, pose, rx[i], ry[i], rz[i], rx[j], ry[j], rz[j], argb, lineWidth);
            }
        });
    }

    private static void submitGroundRingBand(
            PoseStack poseStack, SubmitNodeCollector collector,
            Vec3 cameraPos, Vec3[] inner, Vec3[] outer, int argb) {
        int n = Math.min(inner.length, outer.length);
        float[] ix = new float[n], iy = new float[n], iz = new float[n];
        float[] ox = new float[n], oy = new float[n], oz = new float[n];
        boolean[] ok = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (inner[i] != null && outer[i] != null) {
                ok[i] = true;
                ix[i] = (float) (inner[i].x - cameraPos.x);
                iy[i] = (float) (inner[i].y - cameraPos.y);
                iz[i] = (float) (inner[i].z - cameraPos.z);
                ox[i] = (float) (outer[i].x - cameraPos.x);
                oy[i] = (float) (outer[i].y - cameraPos.y);
                oz[i] = (float) (outer[i].z - cameraPos.z);
            }
        }
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buf) -> {
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                if (!ok[i] || !ok[j]) continue;
                quad(buf, pose,
                        ix[i], iy[i], iz[i],
                        ox[i], oy[i], oz[i],
                        ox[j], oy[j], oz[j],
                        ix[j], iy[j], iz[j],
                        argb);
            }
        });
    }

    private static Vec3[] sampleGroundRing(ClientLevel level, Vec3 center, double radius, int segments, double lift) {
        Vec3[] pts = new Vec3[segments];
        for (int i = 0; i < segments; i++) {
            double angle = Math.TAU * i / segments;
            double x = center.x + Math.cos(angle) * radius;
            double z = center.z + Math.sin(angle) * radius;
            double y = sampleSurfaceY(level, x, z, center.y);
            pts[i] = new Vec3(x, y + lift, z);
        }
        return pts;
    }

    private static double sampleSurfaceY(ClientLevel level, double x, double z, double referenceY) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        if (level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false) == null) {
            return referenceY;
        }
        int baseY = Mth.floor(referenceY);
        double bestY = referenceY;
        double bestDelta = Double.POSITIVE_INFINITY;
        for (int by = baseY - 3; by <= baseY + 3; by++) {
            BlockPos pos = new BlockPos(bx, by, bz);
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (shape.isEmpty()) continue;
            var abovePos = pos.above();
            if (!level.getBlockState(abovePos).getCollisionShape(level, abovePos).isEmpty()) continue;
            double top = by + shape.max(net.minecraft.core.Direction.Axis.Y);
            double delta = Math.abs(top - referenceY);
            if (delta < bestDelta) {
                bestDelta = delta;
                bestY = top;
            }
        }
        return bestY;
    }

    private static void line(
            VertexConsumer buf, PoseStack.Pose pose,
            float x1, float y1, float z1, float x2, float y2, float z2, int argb, float width) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = Mth.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-5f) return;
        float nx = dx / len;
        float ny = dy / len;
        float nz = dz / len;
        buf.addVertex(pose, x1, y1, z1).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
        buf.addVertex(pose, x2, y2, z2).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
    }

    private static void quad(
            VertexConsumer buf, PoseStack.Pose pose,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float x4, float y4, float z4,
            int argb) {
        buf.addVertex(pose, x1, y1, z1).setColor(argb);
        buf.addVertex(pose, x2, y2, z2).setColor(argb);
        buf.addVertex(pose, x3, y3, z3).setColor(argb);
        buf.addVertex(pose, x4, y4, z4).setColor(argb);
    }
}
