package com.myriad.client.gui;

import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** 训练假人双防设置：右键假人打开，提交后由服务端校验实体、距离和 0~1000 范围。 */
public final class JiarenSettingsScreen extends Screen {
    private final int entityId;
    private final float initialPhysical;
    private final float initialMagic;
    private EditBox physicalBox;
    private EditBox magicBox;
    private int panelLeft, panelTop, panelW, panelH;

    public JiarenSettingsScreen(int entityId, float physicalDefense, float magicDefense) {
        super(Component.translatable("screen.myriad.jiaren_settings.title"));
        this.entityId = entityId;
        this.initialPhysical = physicalDefense;
        this.initialMagic = magicDefense;
    }

    @Override protected void init() {
        panelW = 248;
        panelH = 160;
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;
        int cx = panelLeft + panelW / 2;

        physicalBox = numericBox(cx - 10, panelTop + 36, initialPhysical);
        magicBox = numericBox(cx - 10, panelTop + 60, initialMagic);
        addRenderableWidget(physicalBox);
        addRenderableWidget(magicBox);

        int[] presets = {0, 50, 100, 200};
        for (int i = 0; i < presets.length; i++) {
            int value = presets[i];
            addRenderableWidget(LobbyTheme.button(panelLeft + 16 + i * 55, panelTop + 98, 51, 18,
                    Component.literal(String.valueOf(value)), button -> {
                        physicalBox.setValue(String.valueOf(value));
                        magicBox.setValue(String.valueOf(value));
                    }));
        }
        addRenderableWidget(LobbyTheme.primaryButton(cx - 82, panelTop + panelH - 27, 78, 19,
                Component.translatable("gui.myriad.save"), button -> save()));
        addRenderableWidget(LobbyTheme.button(cx + 4, panelTop + panelH - 27, 78, 19,
                Component.translatable("gui.myriad.cancel"), button -> onClose()));
        setInitialFocus(physicalBox);
    }

    private EditBox numericBox(int x, int y, float value) {
        EditBox box = new EditBox(font, x, y, 110, 18, Component.empty());
        box.setMaxLength(7);
        box.setValue(format(value));
        return box;
    }

    private static String format(float value) {
        return value == Math.rint(value) ? Integer.toString(Math.round(value)) : String.format("%.2f", value);
    }

    private void save() {
        try {
            float physical = Float.parseFloat(physicalBox.getValue());
            float magic = Float.parseFloat(magicBox.getValue());
            Packets.sendToServer(
                    new NetworkSetup.SetJiarenDefensesPayload(entityId, physical, magic));
            onClose();
        } catch (NumberFormatException ignored) {
            physicalBox.setValue("0");
            magicBox.setValue("0");
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    private final long openedAtMs = MenuMotion.nowMs();

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelLeft, panelTop, panelW, panelH);
        LobbyTheme.header(gui, font, panelLeft, panelTop, panelW, getTitle(), null, 0);
        LobbyTheme.subpanel(gui, panelLeft + 12, panelTop + 31, panelW - 24, 52, false);
        LobbyTheme.divider(gui, panelLeft + 10, panelTop + panelH - 32, panelW - 20);

        gui.text(font, Component.translatable("attribute.myriad.physical_defense"),
                panelLeft + 20, panelTop + 41, 0xFFE6C282);
        gui.text(font, Component.translatable("attribute.myriad.magic_resistance"),
                panelLeft + 20, panelTop + 65, 0xFF8CCBFF);
        gui.text(font, Component.translatable("screen.myriad.jiaren_settings.presets"),
                panelLeft + 16, panelTop + 87, LobbyTheme.MUTED);
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        LobbyTheme.endFloating(gui);
    }
}
