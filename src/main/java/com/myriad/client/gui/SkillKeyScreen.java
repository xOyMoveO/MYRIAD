package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.input.SkillKeyDraft;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.state.ClientPreferences;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.input.SkillKeyGuide.label;

/** The continuation lives only on this screen. Replacing it for a draft or disconnect discards the action. */
public final class SkillKeyScreen extends Screen {
    private final Screen parent;
    private Runnable next;
    private final boolean settings;
    private final long entryToken;
    private final long opened = MenuMotion.nowMs();
    private SkillKeyDraft draft;
    private final Button[] rows = new Button[KeyHintOverlay.skills().size()];
    private final Component[] conflicts = new Component[rows.length];
    private Button apply;
    private Component message;
    private int listening = -1, left, top, w, h, step, keyX, keyW;

    public SkillKeyScreen(Screen parent, Runnable next) {
        super(label("title"));
        this.parent = parent;
        this.next = next;
        settings = parent instanceof ClientOptionsScreen || parent instanceof com.myriad.client.intro.TrialScreen;
        var lobby = LobbyClient.snapshot();
        entryToken = lobby == null ? 0 : lobby.queueToken();
    }

    @Override public boolean isPauseScreen() { return parent instanceof com.myriad.client.intro.TrialScreen; }

    @Override protected void init() {
        if (draft == null) draft = new SkillKeyDraft(minecraft.options);
        w = Math.min(440, width - 16);
        h = Math.min(263, height - 12);
        left = (width - w) / 2;
        top = (height - h) / 2;
        step = (h - 117) / 4;
        int x = left + 12, inner = w - 24;
        keyX = x + inner * 40 / 100;
        keyW = inner * 26 / 100;
        for (int i = 0; i < rows.length; i++) {
            int index = i;
            var button = LobbyTheme.button(keyX, rowY(i), keyW, Math.min(21, step - 2), Component.empty(),
                    b -> { listening = index; message = null; refresh(); });
            rows[i] = addRenderableWidget(button);
            button.active = draft.editable(i) && SkillKeyGuide.enabled();
        }
        int third = (inner - 8) / 3;
        int y = top + h - 52;
        var undo = addRenderableWidget(LobbyTheme.button(x, y, third, 18, label("undo"), b -> {
            if (draft.undo(ClientPreferences.get(), SkillKeyGuide.profile())) reload("undone");
            else message = label("failed");
        }));
        undo.active = !SkillKeyGuide.state().assigned().isEmpty();
        undo.setTooltip(Tooltip.create(label("undo_hint")));
        var retry = addRenderableWidget(LobbyTheme.button(x + third + 4, y, third, 18, label("retry"), b -> {
            if (SkillKeyGuide.retry()) reload("retried");
            else message = label("failed");
        }));
        retry.active = SkillKeyGuide.enabled() && SkillKeyGuide.state().completed();
        var manual = addRenderableWidget(LobbyTheme.button(x + 2 * (third + 4), y, third, 18,
                Component.translatable("controls.keybinds.title"), b -> {
                    draft = null;
                    message = null;
                    minecraft.gui.setScreen(new KeyBindsScreen(this, minecraft.options));
                }));
        manual.setTooltip(Tooltip.create(label("manual_hint")));
        int half = (inner - 4) / 2;
        addRenderableWidget(LobbyTheme.button(x, y + 23, half, 19,
                next == null ? Component.translatable("gui.back") : label("later"), b -> finish()));
        apply = addRenderableWidget(LobbyTheme.primaryButton(x + half + 4, y + 23, half, 19,
                label(next == null ? "apply" : "continue"), b -> {
                    if (!activeSession()) return;
                    if (draft.apply(ClientPreferences.get(), SkillKeyGuide.profile())) finish();
                    else { refresh(); message = label("failed"); }
                }));
        refresh();
    }

    private void reload(String status) {
        draft = null;
        message = label(status);
        rebuildWidgets();
    }

    private int rowY(int i) { return top + 44 + i * step; }

    private void refresh() {
        boolean changed = false;
        for (int i = 0; i < rows.length; i++) {
            var key = draft.proposed(i);
            changed |= !key.equals(draft.current(i));
            conflicts[i] = draft.conflict(i);
            rows[i].setMessage(listening == i ? label("listen") : !rows[i].active ? label("keep")
                    : key.equals(InputConstants.UNKNOWN) ? label("empty") : key.getDisplayName());
            rows[i].setTooltip(Tooltip.create(conflicts[i] == null ? label("edit_hint")
                    : label("conflict", conflicts[i])));
        }
        apply.active = SkillKeyGuide.enabled() && listening < 0 && changed && draft.valid();
    }

    private void choose(InputConstants.Key key) {
        if (key != null) draft.choose(listening, key);
        listening = -1;
        refresh();
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (listening < 0) return super.mouseClicked(event, twice);
        choose(InputConstants.Type.MOUSE.getOrCreate(event.button()));
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (listening < 0) return super.keyPressed(event);
        switch (event.key()) {
            case InputConstants.KEY_ESCAPE -> choose(null);
            case InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> choose(InputConstants.UNKNOWN);
            default -> choose(InputConstants.getKey(event));
        }
        return true;
    }

    private boolean activeSession() {
        if (minecraft.gui.screen() != this) return false;
        if (SkillKeyGuide.locked()) {
            next = null;
            LobbyClient.open();
            return false;
        }
        var lobby = LobbyClient.snapshot();
        if (!settings && (lobby == null || !ClientDataHolder.modEnabled() || lobby.participant())) {
            next = null;
            minecraft.gui.setScreen(null);
            return false;
        }
        if (next != null && (lobby == null || lobby.position() > 0 || lobby.queueToken() != entryToken
                || LobbyClient.party().offer() != 0 || "disabled".equals(lobby.reason()))) {
            onClose();
            return false;
        }
        return true;
    }

    /** An offer takes priority. A retained screen may resume editing, never a stale join or a key capture. */
    public void suspendForOffer() {
        next = null;
        listening = -1;
    }

    @Override public void tick() { activeSession(); }

    private void finish() {
        if (!activeSession()) return;
        Runnable action = next;
        onClose();
        if (action != null) action.run();
    }

    @Override public void onClose() {
        next = null;
        minecraft.gui.setScreen(parent);
    }

    private void text(GuiGraphicsExtractor g, Component c, int x, int y, int width, int color) {
        g.text(font, font.plainSubstrByWidth(c.getString(), Math.max(1, width)), x, y, color);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        LobbyTheme.beginFloating(g, opened, width, height);
        LobbyTheme.panel(g, false, left, top, w, h);
        LobbyTheme.header(g, font, left, top, w, title, label("only_empty"), LobbyTheme.JADE);
        int x = left + 12, currentX = x + (w - 24) / 5, noteX = keyX + keyW + 7;
        for (int i = 0; i < 4; i++) {
            int start = new int[]{x, currentX, keyX, noteX}[i];
            text(g, label("column" + i), start, top + 30, w / 5, LobbyTheme.MUTED);
        }
        for (int i = 0; i < rows.length; i++) {
            int ry = rowY(i);
            int rh = rows[i].getHeight();
            boolean rowHot = listening == i || (mx >= x - 2 && mx < left + w - 10 && my >= ry - 1 && my < ry + rh + 1);
            LobbyTheme.subpanel(g, x - 3, ry - 1, w - 18, rh + 2, rowHot);
            int y = ry + (rh - 8) / 2;
            text(g, label("slot" + i), x + 2, y, currentX - x - 5, LobbyTheme.GOLD);
            text(g, KeyHintOverlay.keyName(KeyHintOverlay.skills().get(i).binding()), currentX, y, keyX - currentX - 3, LobbyTheme.TEXT);
            var note = conflicts[i] != null ? label("conflict", conflicts[i])
                    : !rows[i].active ? label("keep") : draft.proposed(i).equals(InputConstants.UNKNOWN) ? label("empty") : label("ready");
            text(g, note, noteX, y, left + w - noteX - 10, conflicts[i] != null ? LobbyTheme.CRIMSON : listening == i ? LobbyTheme.GOLD : LobbyTheme.JADE);
        }
        LobbyTheme.divider(g, left + 10, top + h - 57, w - 20);
        Component help = listening >= 0 ? label("listen_hint") : message != null ? message
                : label(SkillKeyGuide.enabled() ? "edit_hint" : "disabled");
        text(g, help, x, top + h - 71, w - 24, listening >= 0 || message != null ? LobbyTheme.GOLD : LobbyTheme.MUTED);
        super.extractRenderState(g, mx, my, delta);
        LobbyTheme.endFloating(g);
    }
}
