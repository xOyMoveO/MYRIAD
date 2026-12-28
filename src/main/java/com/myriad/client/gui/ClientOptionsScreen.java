package com.myriad.client.gui;

import com.myriad.MyriadClient;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.QueueStrip;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.input.TacticalMapKeys;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.ClientPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ClientOptionsScreen extends Screen {
    private final Screen parent;
    private int page, offset, maxOffset;
    private QueueStrip queueStrip;
    private int panelLeft, panelTop, panelW, panelH;

    public ClientOptionsScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    static Component text(String key, Object... args) {
        return Component.translatable("myriad.options." + key, args);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    private Button button(Component label, int x, int y, int w, boolean primary, Runnable action) {
        return addRenderableWidget(primary
                ? LobbyTheme.primaryButton(x, y, w, 20, label, b -> action.run())
                : LobbyTheme.button(x, y, w, 20, label, b -> action.run()));
    }

    private static Component toggle(String key, boolean on) {
        return text(key, Component.translatable(on ? "options.on" : "options.off"));
    }

    private record Item(String key, Option option, Element element) {}

    private List<Item> items() {
        var list = new ArrayList<Item>();
        if (page == 0) {
            if (minecraft.level == null && com.myriad.client.intro.TrialClient.enabled())
                list.add(new Item("intro", null, null));
            list.add(new Item("editor", null, null));
            list.add(new Item("theme", null, null));
            list.add(new Item("hud_reset", null, null));
            list.add(new Item("skill_keys", null, null));
            list.add(new Item("minimap", null, Element.MINIMAP));
            if (TacticalMapInput.enabled()) list.add(new Item("tactical_map", null, null));
            list.add(new Item("team", null, Element.TEAM));
            list.add(new Item("stats", null, Element.COMBAT_STATS));
            list.add(new Item("dps", null, Element.DPS));
            list.add(new Item("map_options", null, null));
        }
        if (page == 1) list.add(new Item("bars", null, Element.WORLD_BARS));
        if (page == 2) list.add(new Item("hit", null, Element.FEEDBACK));
        for (var o : Option.values()) {
            if (o.page == page) list.add(new Item(o.name().toLowerCase(Locale.ROOT), o, null));
        }
        return list;
    }

    @Override protected void init() {
        clearWidgets();
        panelW = Math.min(392, width - 16);
        panelH = Math.min(284, Math.max(150, height - 16));
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;

        int w = panelW - 24;
        int x = panelLeft + 12;
        int third = (w - 8) / 3;
        int half = (w - 4) / 2;

        int tabY = panelTop + 31;
        for (int i = 0; i < 3; i++) {
            int tab = i;
            boolean activeTab = i == page;
            addRenderableWidget(LobbyTheme.tabButton(x + i * (third + 4), tabY, third, 20, text("page" + i),
                    activeTab, b -> {
                        page = tab;
                        offset = 0;
                        init();
                    }));
        }
        var items = items();
        int bodyTop = tabY + 26;
        int bodyBottom = panelTop + panelH - 36;
        int rows = Math.max(1, (bodyBottom - bodyTop) / 24);
        maxOffset = Math.max(0, (items.size() + 1) / 2 - rows);
        offset = Math.clamp(offset, 0, maxOffset);

        for (int i = 0; i < rows * 2 && i + offset * 2 < items.size(); i++) {
            Item item = items.get(i + offset * 2);
            int left = x + (i % 2) * (half + 4);
            int y = bodyTop + (i / 2) * 24;
            String key = item.key();
            var o = item.option();
            var hint = Tooltip.create(text(key + ".hint"));
            if (key.equals("intro")) {
                button(com.myriad.client.intro.TrialClient.entry(), left, y, half, true,
                        () -> com.myriad.client.intro.TrialClient.open(this));
                continue;
            }
            if (key.equals("tactical_map")) {
                var map = MyriadClient.KEY_TACTICAL_MAP;
                var conflict = TacticalMapKeys.warning(minecraft.options);
                if (conflict != null || TacticalMapKeys.legacy()) {
                    button(text(conflict != null ? "map_title" : "map_upgrade"), left, y, half, false,
                            () -> TacticalMapKeys.prompt(this)).setTooltip(conflict != null ? Tooltip.create(conflict) : hint);
                    continue;
                }
                var suggestion = map.isUnbound() ? TacticalMapInput.recommend(minecraft.options) : null;
                var label = suggestion == null ? text(key, map.isUnbound() ? text("manual") : map.getTranslatedKeyMessage())
                        : text("recommend_map", suggestion.getDisplayName());
                button(label, left, y, half, false, () -> {
                    if (suggestion == null) {
                        minecraft.gui.setScreen(new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(
                                this, minecraft.options));
                        return;
                    }
                    if (map.isUnbound() && suggestion.equals(TacticalMapInput.recommend(minecraft.options))) {
                        map.setKey(suggestion);
                        net.minecraft.client.KeyMapping.resetMapping();
                        minecraft.options.save();
                    }
                    init();
                }).setTooltip(hint);
                continue;
            }
            if (o != null && o.max > 3) {
                var slider = new StyledSlider(left, y, half, 20, o, key);
                slider.setTooltip(hint);
                addRenderableWidget(slider);
                continue;
            }
            if (item.element() != null || (o != null && o.max == 1)) {
                boolean on = item.element() != null ? HudLayoutConfig.state(item.element()).visible() : o.on();
                Object animKey = item.element() != null ? (Object) item.element() : o;
                var toggleBtn = new ToggleButton(left, y, half, 20,
                        text(key, Component.empty()).getString().replace("：", "").replace(":", "").replace("·", "").trim(),
                        on, animKey, () -> {
                    if (item.element() != null) HudLayoutConfig.toggle(item.element());
                    else o.toggle();
                    init();
                });
                toggleBtn.setTooltip(hint);
                addRenderableWidget(toggleBtn);
                continue;
            }
            if (o != null && o.max == 3) {
                addRenderableWidget(Dropdown.button(left, y, half, 20, text(key, text("quality" + o.value())),
                        4, o.value(), n -> text("quality" + n), n -> { o.set(n); init(); })).setTooltip(hint);
                continue;
            }
            button(text(key), left, y, half, key.equals("editor"), () -> {
                if (key.equals("theme")) { minecraft.gui.setScreen(parent instanceof com.myriad.client.gui.astral.ThemeScreen ? parent : new com.myriad.client.gui.astral.ThemeScreen(this)); return; }
                if (key.equals("map_options")) { minecraft.gui.setScreen(new MapOptionsScreen(this)); return; }
                if (key.equals("editor")) { minecraft.gui.setScreen(new HudEditorScreen(this)); return; }
                if (key.equals("hud_reset")) { confirm(key, HudLayoutConfig::resetAll); return; }
                if (key.equals("skill_keys")) { SkillKeyGuide.open(this, null); return; }
                if (o != null) o.set((o.value() + 1) % (o.max + 1));
                init();
            }).setTooltip(hint);
        }

        queueStrip = addRenderableWidget(new QueueStrip(panelLeft + panelW - 12, panelTop + 5, Math.min(165, panelW/2), 18));
        int footerY = panelTop + panelH - 27;
        button(text("reset_page"), x, footerY, third, false,
                () -> confirm("reset_page", () -> ClientPreferences.get().resetPage(page)));
        button(text("reset_all"), x + third + 4, footerY, third, false,
                () -> confirm("reset_all", ClientPreferences.get()::resetAll));
        button(Component.translatable("gui.done"), x + 2 * (third + 4), footerY, third, true, this::onClose);
    }

    private void confirm(String key, Runnable action) {
        minecraft.gui.setScreen(new ConfirmScreen(ok -> {
            if (ok) action.run();
            minecraft.gui.setScreen(this);
        }, text(key), text(key + ".confirm")));
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (maxOffset == 0 || dy == 0) return super.mouseScrolled(x, y, dx, dy);
        offset += dy > 0 ? -1 : 1;
        init();
        return true;
    }

    private final long openedAtMs = MenuMotion.nowMs();

    @Override public void tick() { queueStrip.refresh(); }

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mx, int my, float dt) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelLeft, panelTop, panelW, panelH);
        Component badge = ClientPreferences.get().failed() ? text("failed")
                : maxOffset > 0 ? text("scroll", offset + 1, maxOffset + 1) : null;
        int badgeColor = ClientPreferences.get().failed() ? LobbyTheme.CRIMSON : LobbyTheme.MUTED;
        if (queueStrip.visible) {
            Component name = ClientPreferences.get().failed() ? text("unsaved") : title;
            LobbyTheme.header(gui, font, panelLeft, panelTop, panelW - queueStrip.getWidth(), name, null, badgeColor);
        } else LobbyTheme.header(gui, font, panelLeft, panelTop, panelW, title, badge, badgeColor);
        LobbyTheme.divider(gui, panelLeft + 10, panelTop + panelH - 32, panelW - 20);
        if (maxOffset > 0) {
            int bodyTop = panelTop + 57, bodyH = panelH - 93;
            int rows = Math.max(1, bodyH / 24);
            LobbyTheme.scrollbar(gui, panelLeft + panelW - 8, bodyTop, bodyH, offset, maxOffset, rows);
        }
        super.extractRenderState(gui, mx, my, dt);
        LobbyTheme.endFloating(gui);
    }

    private final class ToggleButton extends Button {
        private final boolean on;
        private final Object animKey;
        private float hoverLevel;
        private long lastMs;
        private long clickMs;

        ToggleButton(int x, int y, int w, int h, String label, boolean on, Object animKey, Runnable action) {
            super(x, y, w, h, Component.literal(label), b -> {
                ((ToggleButton) b).clickMs = MenuMotion.nowMs();
                action.run();
            }, DEFAULT_NARRATION);
            this.on = on;
            this.animKey = animKey;
        }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float dt) {
            int sx = getX(), sy = getY(), sw = getWidth(), sh = getHeight();
            boolean hot = active && isHoveredOrFocused();
            long now = MenuMotion.nowMs();
            float step = lastMs == 0L ? 0.016f : Math.clamp((now - lastMs) / 1000f, 0.001f, 0.1f);
            lastMs = now;
            if (MenuMotion.reducedMotion()) hoverLevel = hot ? 1f : 0f;
            else hoverLevel += ((hot ? 1f : 0f) - hoverLevel) * Math.min(1f, step * 14f);

            LobbyTheme.subpanel(g, sx, sy, sw, sh, hot);
            MenuMotion.drawButtonFx(g, sx, sy, sw, sh, active, false, hoverLevel, clickMs);
            LobbyTheme.toggleAnimated(g, sx + sw - 31, sy + (sh - 13) / 2, on, active, animKey);
            String line = font.plainSubstrByWidth(getMessage().getString(), Math.max(1, sw - 40));
            g.text(font, line, sx + 7, sy + (sh - 8) / 2,
                    !active ? LobbyTheme.MUTED : hot ? LobbyTheme.GOLD : on ? LobbyTheme.TEXT : LobbyTheme.MUTED);
        }
    }

    private final class StyledSlider extends AbstractSliderButton {
        private final Option option;
        private final String key;

        StyledSlider(int x, int y, int w, int h, Option option, String key) {
            super(x, y, w, h, text(key, option.value()), (option.value() - option.min) / (double) (option.max - option.min));
            this.option = option;
            this.key = key;
        }

        private int percent() { return option.min + (int) Math.round(value * (option.max - option.min)); }
        @Override protected void updateMessage() { setMessage(text(key, percent())); }
        @Override protected void applyValue() { if (option.value() != percent()) option.set(percent()); }

        @Override public void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
            int sx = getX(), sy = getY(), sw = getWidth(), sh = getHeight();
            boolean hot = active && isHoveredOrFocused();
            LobbyTheme.subpanel(g, sx, sy, sw, sh, hot);
            int trackY = sy + (sh - 10) / 2;
            LobbyTheme.sliderTrack(g, sx + 3, trackY, sw - 6, 10, value);
            int thumbX = sx + 3 + (int) Math.round(value * Math.max(0, sw - 14));
            LobbyTheme.sliderThumb(g, thumbX, sy + (sh - 16) / 2, hot);
            String line = font.plainSubstrByWidth(getMessage().getString(), Math.max(1, sw - 10));
            g.text(font, line, sx + (sw - font.width(line)) / 2, sy + (sh - 8) / 2,
                    hot ? LobbyTheme.GOLD : LobbyTheme.TEXT);
        }
    }
}
