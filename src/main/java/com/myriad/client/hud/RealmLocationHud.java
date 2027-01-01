package com.myriad.client.hud;

import com.myriad.client.hud.HudGeometry.Box;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.integration.RealmClientParticipation;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Zero Realm location card. All coordinates are GUI pixels, independent of combat HUD scaling. */
public final class RealmLocationHud {
    private static final int X = 9, Y = 8, WIDTH = 106, HEIGHT = 33;
    private static final int MARGIN = 7; // Two-pixel shadow and five-pixel gap.
    static final int RIGHT = X + WIDTH + MARGIN;
    static final int BELOW = Y + HEIGHT + MARGIN;
    private static final Identifier CARD = Identifier.parse("zero_realm:textures/gui/wanxiang.png");

    // Zero Realm 1.0.37 already injects the badge and layout into Myriad 0.1.0.
    // Resolve the optional host once, not on each HUD pass.
    private static final boolean NATIVE = FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT
            && FabricLoader.getInstance().getModContainer("zero_realm")
            .map(host -> host.findPath("realm/mixin/MyriadLocationHudMixin.class").isEmpty())
            .orElse(false);

    private RealmLocationHud() {}

    static boolean enabled() {
        return NATIVE && RealmClientParticipation.inRealmGame();
    }

    static boolean visible() {
        if (!enabled() || com.myriad.client.render.CloudforgeOverlay.interacting()) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc.gui.screen() == null && !mc.gui.hud.isHidden();
    }

    static void draw(GuiGraphicsExtractor gui) {
        if (!visible()) return;
        var font = Minecraft.getInstance().font;
        int r = X + WIDTH, b = Y + HEIGHT;
        gui.fill(r, Y + 3, r + 2, b + 2, 0xA0111621);
        gui.fill(X + 2, b, r, b + 2, 0xA0111621);
        gui.fill(X, Y, r, Y + 1, 0xFFA9DCAC);
        gui.fill(X, b - 1, r, b, 0xFFA9DCAC);
        gui.fill(X, Y + 1, X + 1, b - 1, 0xFFA9DCAC);
        gui.fill(r - 1, Y + 1, r, b - 1, 0xFFA9DCAC);
        gui.fill(X + 1, Y + 1, r - 1, Y + 2, 0xFF3C7657);
        gui.fill(X + 1, Y + 2, r - 1, b - 1, 0xE2202934);
        gui.fill(X + 29, Y + 6, X + 30, Y + 27, 0x807F8E9A);
        // Read the emblem from the host's portal card without duplicating its asset.
        gui.blit(RenderPipelines.GUI_TEXTURED, CARD, X + 3, Y + 4, 15F, 7F, 26, 26, 104, 104, 134, 184);
        gui.text(font, "次元之界", X + 35, Y + 6, 0xFFAEC8D0, false);
        gui.pose().pushMatrix();
        gui.pose().translate(X + 35, Y + 17);
        gui.pose().scale(1.15F);
        gui.text(font, "万象", 0, 0, 0xFFF5F6ED, false);
        gui.pose().popMatrix();
    }

    /** A pure layout operation. Keep the player's saved anchors and scale unchanged. */
    public static Box reserve(Element element, Box box, Box info, int gap, int height) {
        if (box.x() >= RIGHT) return box;
        int top = BELOW;
        switch (element) {
            case INFO, TAB -> { }
            case TEAM -> {
                if (info != null && info.y() == BELOW && info.x() < box.x() + box.w()
                        && box.x() < info.x() + info.w()) {
                    top = info.y() + info.h() + gap;
                }
            }
            case TARGET, OBJECTIVE, ANNOUNCEMENTS -> {
                if (box.y() >= top) return box;
                // Keep the right edge away from the minimap on narrow viewports.
                int span = box.x() + box.w() - RIGHT;
                if (span > 0 && span * 2 >= box.w()) {
                    float ratio = (float) span / box.w();
                    return new Box(RIGHT, box.y(), span, (int) Math.ceil(box.h() * ratio), box.scale() * ratio);
                }
            }
            default -> { return box; }
        }
        if (box.y() >= top || top >= height) return box;
        int available = height - top;
        if (box.h() <= available) return new Box(box.x(), top, box.w(), box.h(), box.scale());
        float ratio = (float) available / box.h();
        return new Box(box.x(), top, (int) Math.ceil(box.w() * ratio), available, box.scale() * ratio);
    }
}
