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
    private static long sequence;
    private long pending, sentAt;
    private Component problem;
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
        panelH = 174;
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;
        int cx = panelLeft + panelW / 2;

        String previousPhysical = physicalBox == null ? format(initialPhysical) : physicalBox.getValue();
        String previousMagic = magicBox == null ? format(initialMagic) : magicBox.getValue();
        physicalBox = numericBox(cx - 10, panelTop + 36, initialPhysical);
        magicBox = numericBox(cx - 10, panelTop + 60, initialMagic);
        physicalBox.setValue(previousPhysical);
        magicBox.setValue(previousMagic);
        physicalBox.setResponder(value -> problem = null);
        magicBox.setResponder(value -> problem = null);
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
        controls();
    }

    private EditBox numericBox(int x, int y, float value) {
        EditBox box = new EditBox(font, x, y, 110, 18, Component.empty());
        box.setMaxLength(7);
        box.setValue(format(value));
        return box;
    }

    private static String format(float value) {
        return value == Math.rint(value) ? Integer.toString(Math.round(value)) : String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    static float defense(String raw) {
        if (!raw.matches("(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)")) return -1;
        float value = Float.parseFloat(raw);
        return value <= 1000 ? value : -1;
    }

    private void controls() {
        for (var child : children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget) widget.active = pending == 0;
        }
    }

    private void save() {
        if (pending != 0) return;
        float physical = defense(physicalBox.getValue()), magic = defense(magicBox.getValue());
        if (physical < 0 || magic < 0) {
            problem = Component.translatable(physical < 0 ? "myriad.ui.physical" : "myriad.ui.magic");
            setFocused(physical < 0 ? physicalBox : magicBox);
            return;
        }
        pending = ++sequence;
        sentAt = MenuMotion.nowMs();
        controls();
        Packets.sendToServer(new NetworkSetup.SetJiarenDefensesPayload(entityId, physical, magic, pending));
    }

    @Override public void tick() {
        if (pending != 0 && MenuMotion.nowMs() - sentAt > 5000) reply(pending, false);
    }

    public void reply(long request, boolean ok) {
        if (request != pending || pending == 0) return;
        pending = 0;
        if (ok) onClose();
        else {
            controls();
            problem = Component.translatable("myriad.ui.dummy_failed");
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
        var feedback = pending != 0 ? Component.translatable("screen.myriad.g1.wait_server") : problem;
        if (feedback != null) com.myriad.client.gui.astral.Astral.label(gui, feedback, width / 2, panelTop + 129,
                panelW - 20, 1, pending != 0 ? LobbyTheme.JADE : 0xFFFF9683);
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        LobbyTheme.endFloating(gui);
    }
}
