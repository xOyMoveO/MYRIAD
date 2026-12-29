package com.myriad.client.hud;

import com.myriad.client.hud.CombatHudState.Snapshot;
import com.myriad.client.overlay.CharacterPortrait;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.myriad.mixin.client.GuiGraphicsExtractorAccessor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import static com.myriad.client.hud.CombatHudOverlay.WHITE;
import static com.myriad.client.hud.CombatHudOverlay.border;
import static com.myriad.client.hud.CombatHudOverlay.centered;

/** Classic portrait medallion, XP arc and skill socket details, in unscaled panel coordinates. */
final class CombatHudTrim {
    private CombatHudTrim() {}

    static void drawMedallion(GuiGraphicsExtractor gui, Font font, Snapshot state, int x, int y, int size) {
        float cx = x + size * (66.0F / 128.0F);
        float cy = y + size * (62.0F / 128.0F);
        // 1. Portrait centered inside circular aperture (size = 58.6% fills hole while corners hide under rim)
        int portSize = Math.round(size * 0.586F);
        int portX = Math.round(cx - portSize * 0.5F);
        int portY = Math.round(cy - portSize * 0.5F);
        gui.fill(portX, portY, portX + portSize, portY + portSize, 0xFF0E1A20);
        if (!CharacterPortrait.draw(gui, state.character(), portX, portY, portSize, 1.0F)) {
            String name = Component.translatable("character.myriad." + state.character().getId()).getString();
            centered(gui, font, name.isEmpty() ? "?" : name.substring(0, 1), portX, portY + portSize / 2 - 4, portSize, WHITE);
        }

        // 2. High-res circular gold medallion frame + left 3-segment wing + bottom-right level socket
        if (SkillIcon.hasResource(CombatHudSkin.MEDALLION_PATH)) {
            CombatHudSkin.drawMedallion(gui, x, y, size);
        } else {
            border(gui, portX - 2, portY - 2, portSize + 4, portSize + 4, 0xFFD8B76E);
        }

        // 3. Dynamic glowing XP arc nested along the right recessed channel (+50 deg -> -64 deg)
        float xpFrac = state.maxLevel() ? 1.0F : Math.clamp(state.xp() / (float) Math.max(1, state.xpToNext()), 0.0F, 1.0F);
        drawXpArc(gui, cx, cy, size * (43.25F / 128.0F), xpFrac, state.maxLevel());

        // 4. Crisp hero level number centered in bottom-right circular level badge
        int lvCx = Math.round(x + size * (95.0F / 128.0F));
        int lvCy = Math.round(y + size * (96.0F / 128.0F));
        String lvText = Integer.toString(state.level());
        float lvScale = lvText.length() > 1 ? 0.78F : 0.90F;
        gui.pose().pushMatrix();
        gui.pose().translate(lvCx, lvCy);
        gui.pose().scale(lvScale);
        gui.text(font, lvText, -font.width(lvText) / 2, -4, WHITE);
        gui.pose().popMatrix();

        // 5. Unspent skill points gold badge on upper-right edge of medallion
        if (state.skillPoints() > 0) {
            drawSkillPoints(gui, font, state.skillPoints(), x + size - 1, y + 2);
        }
    }

    private static void drawXpArc(GuiGraphicsExtractor gui, float cx, float cy, float radius, float fraction, boolean maxLevel) {
        if (fraction <= 0.005F) return;
        double startDeg = 50.0;   // bottom-right, just above the level badge
        double sweepDeg = -114.0 * fraction; // sweeps upward along right curve toward top clasp
        int steps = Math.max(8, (int) Math.ceil(Math.abs(sweepDeg) * 0.75));
        int glow = maxLevel ? 0x90E6B44C : 0x90803CC8;
        int core = maxLevel ? 0xFFFFE494 : 0xFFCE88FF;
        var pose = new Matrix3x2f(gui.pose());
        int edge = (int) Math.ceil(radius) + 3;
        var bounds = new ScreenRectangle(Math.round(cx) - edge, Math.round(cy) - edge,
                2 * edge, 2 * edge).transformMaxBounds(pose);
        // Keep vanilla clipping when the arc crosses a scissor (e.g. the HUD layout preview).
        if (gui.containsPointInScissor(bounds.left(), bounds.top())
                && gui.containsPointInScissor(bounds.right(), bounds.bottom())) {
            ((GuiGraphicsExtractorAccessor) gui).myriad$renderState().addGuiElement(
                    new XpArc(pose, bounds, cx, cy, radius, sweepDeg, steps, glow, core));
            return;
        }
        for (int i = 0; i <= steps; i++) {
            double rad = Math.toRadians(startDeg + sweepDeg * (i / (double) steps));
            int px = Math.round(cx + (float) Math.cos(rad) * radius);
            int py = Math.round(cy + (float) Math.sin(rad) * radius);
            gui.fill(px - 1, py - 1, px + 2, py + 2, glow);
            gui.fill(px, py, px + 1, py + 1, core);
        }
    }

    /** One GUI state instead of up to 174 overlapping layers. Preserve every glow and core in order. */
    private record XpArc(Matrix3x2fc pose, ScreenRectangle bounds, float cx, float cy, float radius,
                         double sweep, int steps, int glow, int core) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public ScreenRectangle scissorArea() { return null; }

        @Override public void buildVertices(VertexConsumer out) {
            for (int i = 0; i <= steps; i++) {
                double rad = Math.toRadians(50.0 + sweep * (i / (double) steps));
                int x = Math.round(cx + (float) Math.cos(rad) * radius);
                int y = Math.round(cy + (float) Math.sin(rad) * radius);
                quad(out, x - 1, y - 1, x + 2, y + 2, glow);
                quad(out, x, y, x + 1, y + 1, core);
            }
        }

        private void quad(VertexConsumer out, int l, int t, int r, int b, int color) {
            out.addVertexWith2DPose(pose, r, b).setColor(color);
            out.addVertexWith2DPose(pose, r, t).setColor(color);
            out.addVertexWith2DPose(pose, l, t).setColor(color);
            out.addVertexWith2DPose(pose, l, b).setColor(color);
        }
    }

    static void drawSkillPoints(GuiGraphicsExtractor gui, Font font, int points, int right, int y) {
        if (points <= 0) return;
        String text = "+" + points;
        int w = font.width(text) + 4;
        int left = right - w;
        gui.fill(left, y, right, y + 10, 0xF0152D33);
        border(gui, left, y, w, 10, 0xFFEAD088);
        gui.text(font, text, left + 2, y + 1, 0xFFFFF4CC, false);
    }

    static void drawCornerKeyTag(GuiGraphicsExtractor gui, Font font, int slotLeft, int slotBottom,
                                         String keyLabel, boolean active) {
        if (keyLabel == null || keyLabel.isEmpty()) return;
        float ts = keyLabel.length() > 1 ? 0.65F : 0.78F;
        int tw = Math.round(font.width(keyLabel) * ts);
        int tagW = Math.max(8, tw + 3);
        int tagH = 8;
        int tx = slotLeft - 1;
        int ty = slotBottom - tagH + 1;
        gui.fill(tx, ty, tx + tagW, ty + tagH, 0xEB071015);
        border(gui, tx, ty, tagW, tagH, active ? 0xFFC8A662 : 0xFF4A5C60);
        gui.pose().pushMatrix();
        gui.pose().translate(tx + tagW * 0.5F, ty + tagH * 0.5F);
        gui.pose().scale(ts);
        gui.text(font, keyLabel, -font.width(keyLabel) / 2, -4, active ? 0xFFFFF4CC : WHITE, false);
        gui.pose().popMatrix();
    }

    static void drawRankPips(GuiGraphicsExtractor gui, int slotX, int y, int slotSize, int rank, int maxRank) {
        boolean large = slotSize >= 26 && maxRank <= 5;
        int pipW = large ? 3 : 2;
        int pipH = large ? 3 : 2;
        int gap = large ? 2 : 1;
        int totalW = maxRank * pipW + (maxRank - 1) * gap;
        int startX = slotX + (slotSize - totalW) / 2;
        for (int i = 0; i < maxRank; i++) {
            int px = startX + i * (pipW + gap);
            boolean lit = i < rank;
            gui.fill(px, y, px + pipW, y + pipH, lit ? 0xFFF2CC72 : 0xFF1A2A30);
            if (lit && pipW >= 2) {
                gui.fill(px, y, px + 1, y + 1, 0xFFFFFCE2);
            }
        }
    }

    static void learn(GuiGraphicsExtractor g, int x, int y, boolean learned) {
        g.fill(x - 1, y - 1, x + 6, y + 6, 0xFA081427);
        if (learned) {
            g.fill(x + 2, y, x + 3, y + 5, 0xFFFFD167);
            g.fill(x + 1, y + 1, x + 4, y + 2, 0xFFFFD167);
            g.fill(x, y + 2, x + 5, y + 3, 0xFFFFD167);
        } else {
            g.fill(x + 2, y, x + 3, y + 5, 0xFF82FFCB);
            g.fill(x, y + 2, x + 5, y + 3, 0xFF82FFCB);
        }
    }

    static int badgeTop(int size) {
        return size / 2 - (size < 23 ? 3 : 4);
    }

    /** Keep the centre readable between a charge count and the key cap even at 21 GUI units. */
    static void badge(GuiGraphicsExtractor g, Font font, String text, int x, int y, int size, int color) {
        int width = font.width(text);
        float scale = Math.min(size < 23 ? .75F : 1F, (size - 4F) / Math.max(1, width));
        int cy = y + size / 2, top = badgeTop(size);
        g.fill(x + 1, y + top, x + size - 1, y + size - top, 0xDF041022);
        g.pose().pushMatrix().translate(x + size * .5F, cy).scale(scale);
        g.text(font, text, -width / 2, -4, color, false);
        g.pose().popMatrix();
    }
}
