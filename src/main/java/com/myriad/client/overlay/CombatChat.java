package com.myriad.client.overlay;

import com.myriad.client.hud.CombatHudLayout;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.TeamHudOverlay;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.state.MinimapClientState;
import com.myriad.client.state.MinimapConfig;
import com.myriad.client.hud.CombatHudLayout.Bounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

public final class CombatChat {
    private static final String SKIN_PATH = "textures/gui/combat_chat.png";
    private static final Identifier SKIN = Identifier.fromNamespaceAndPath("myriad", SKIN_PATH);

    private CombatChat() {}

    public static CombatChatLayout current(Minecraft mc) {
        if (!com.myriad.client.gui.astral.Astral.enabled() || !com.myriad.client.state.ClientPreferences.Option.UI_CHAT.on()) return null;
        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        Bounds hud = CombatHudOverlay.activeBounds(width, height);
        if (hud == null) return null;
        boolean focused = mc.gui.screen() instanceof ChatScreen;
        var options = mc.options;
        int lineHeight = (int)(9.0 * (options.chatLineSpacing().get() + 1.0));
        int vanillaHeight = ChatComponent.getHeight((focused ? options.chatHeightFocused() : options.chatHeightUnfocused()).get());
        int vanillaWidth = ChatComponent.getWidth(options.chatWidth().get());
        var alert = com.myriad.client.RespawnSpectatorView.occupied(width, height);
        if (alert == null && ControlStatusOverlay.current().active()) {
            var strip = ControlStatusOverlay.footprint();
            if (strip != null) alert = new Bounds(strip.x(), strip.y(), strip.w(), strip.h());
        }
        return CombatChatLayout.create(width, height, hud, CombatHudOverlay.hotbar(width, height),
                minimap(width, height), TeamHudOverlay.activeBounds(width, height), alert,
                focused, mc.gui.chatListener().queueSize() > 0L,
                focused && mc.player.chatAbilities().hasAnyRestrictions(), vanillaWidth,
                vanillaHeight / lineHeight, options.chatScale().get().floatValue(), lineHeight);
    }

    private static Bounds minimap(int width, int height) {
        var data = MinimapClientState.snapshot();
        var element = HudLayoutConfig.Element.MINIMAP;
        var config = HudLayoutConfig.state(element);
        if (data == null || !data.configured() || !config.visible()) return null;
        var map = MinimapConfig.bounds(width,height);
        return new Bounds(map.x(),map.y(),map.w(),map.h());
    }

    public static void drawInput(GuiGraphicsExtractor gui, CombatChatLayout layout, boolean focused) {
        int x = layout.x();
        int y = layout.inputTop();
        int width = layout.width();
        int height = CombatChatLayout.INPUT_HEIGHT;
        if (!SkillIcon.hasResource(SKIN_PATH)) {
            gui.fill(x, y, x + width, y + height, 0xF0121D20);
            gui.outline(x, y, width, height, focused ? 0xFF729E92 : 0xFF506D65);
            return;
        }
        int v = focused ? 40 : 0;
        slice(gui, x, y, 6, height, 0, v, 6);
        slice(gui, x + 6, y, width - 12, height, 6, v, 180);
        slice(gui, x + width - 6, y, 6, height, 186, v, 6);
    }

    private static void slice(GuiGraphicsExtractor gui, int x, int y, int width, int height,
                              int u, int v, int sourceWidth) {
        gui.blit(RenderPipelines.GUI_TEXTURED, SKIN, x, y, u, v, width, height,
                sourceWidth, 32, 192, 72, 0xFFFFFFFF);
    }
}
