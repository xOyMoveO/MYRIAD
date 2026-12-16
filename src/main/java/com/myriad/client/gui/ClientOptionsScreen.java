package com.myriad.client.gui;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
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
    private static final int TAB_COUNT = 4;
    private final Screen parent;
    private int page, offset, maxOffset;
    private String selectedHero;
    private int panelLeft, panelTop, panelW, panelH, subDividerY = -1;

    public ClientOptionsScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
        String activeHero = ClientDataHolder.characterId();
        this.selectedHero = ClientPreferences.HERO_OPTION_IDS.contains(activeHero)
                ? activeHero : ClientPreferences.HERO_OPTION_IDS.getFirst();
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
            list.add(new Item("editor", null, null));
            list.add(new Item("hud_reset", null, null));
            list.add(new Item("minimap", null, Element.MINIMAP));
            list.add(new Item("team", null, Element.TEAM));
            list.add(new Item("stats", null, Element.COMBAT_STATS));
            list.add(new Item("dps", null, Element.DPS));
        }
        if (page == 1) list.add(new Item("bars", null, Element.WORLD_BARS));
        if (page == 2) list.add(new Item("hit", null, Element.FEEDBACK));
        for (var o : Option.values()) {
            if (o.page != page) continue;
            if (page == ClientPreferences.HERO_PAGE && !selectedHero.equals(o.hero)) continue;
            list.add(new Item(o.name().toLowerCase(Locale.ROOT), o, null));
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
        int tabGap = 4;
        int tabW = (w - tabGap * (TAB_COUNT - 1)) / TAB_COUNT;

        int tabY = panelTop + 31;
        for (int i = 0; i < TAB_COUNT; i++) {
            int tab = i;
            boolean activeTab = i == page;
            int tx = x + i * (tabW + tabGap);
            int tw = i == TAB_COUNT - 1 ? (x + w - tx) : tabW;
            addRenderableWidget(LobbyTheme.tabButton(tx, tabY, tw, 20, text("page" + i),
                    activeTab, b -> {
                        page = tab;
                        offset = 0;
                        init();
                    }));
        }
        int bodyTop = tabY + 26;
        subDividerY = -1;
        if (page == ClientPreferences.HERO_PAGE) {
            var heroes = ClientPreferences.HERO_OPTION_IDS;
            int subY = tabY + 24;
            int subW = (w - tabGap * (heroes.size() - 1)) / heroes.size();
            String activeHero = ClientDataHolder.characterId();
            for (int i = 0; i < heroes.size(); i++) {
                String hero = heroes.get(i);
                int sx = x + i * (subW + tabGap);
                int sw = i == heroes.size() - 1 ? (x + w - sx) : subW;
                Component heroLabel = hero.equals(activeHero)
                        ? text("hero.active", text("hero." + hero))
                        : text("hero." + hero);
                addRenderableWidget(LobbyTheme.tabButton(sx, subY, sw, 18, heroLabel,
                        hero.equals(selectedHero), b -> {
                            selectedHero = hero;
                            offset = 0;
                            init();
                        }));
            }
            subDividerY = subY + 21;
            bodyTop = subY + 26;
        }
        var items = items();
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
            if (o != null && o.max > 3) {
                var slider = new StyledSlider(left, y, half, 20, o, key);
                slider.setTooltip(hint);
                addRenderableWidget(slider);
                continue;
            }
            Component label = item.element() != null ? toggle(key, HudLayoutConfig.state(item.element()).visible())
                    : o == Option.EFFECTS || o == Option.TIDE_QUALITY || o == Option.SULAN_QUALITY ? text(key, text("quality" + o.value()))
                    : o != null ? toggle(key, o.on()) : text(key);
            button(label, left, y, half, key.equals("editor"), () -> {
                if (key.equals("editor")) { minecraft.gui.setScreen(new HudEditorScreen(this)); return; }
                if (key.equals("hud_reset")) { confirm(key, HudLayoutConfig::resetAll); return; }
                if (item.element() != null) HudLayoutConfig.toggle(item.element());
                else if (o == Option.EFFECTS || o == Option.TIDE_QUALITY || o == Option.SULAN_QUALITY) o.set((o.value() + 1) % (o.max + 1));
                else o.toggle();
                init();
            }).setTooltip(hint);
        }

        int footerY = panelTop + panelH - 27;
        if (page == ClientPreferences.HERO_PAGE) {
            button(text("reset_hero"), x, footerY, third, false,
                    () -> confirm("reset_hero", () -> ClientPreferences.get().resetHero(selectedHero)));
        } else {
            button(text("reset_page"), x, footerY, third, false,
                    () -> confirm("reset_page", () -> ClientPreferences.get().resetPage(page)));
        }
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

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mx, int my, float dt) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelLeft, panelTop, panelW, panelH);
        Component badge = ClientPreferences.get().failed() ? text("failed")
                : maxOffset > 0 ? text("scroll", offset + 1, maxOffset + 1) : null;
        int badgeColor = ClientPreferences.get().failed() ? LobbyTheme.CRIMSON : LobbyTheme.MUTED;
        LobbyTheme.header(gui, font, panelLeft, panelTop, panelW, title, badge, badgeColor);
        if (subDividerY >= 0) LobbyTheme.divider(gui, panelLeft + 10, subDividerY, panelW - 20);
        LobbyTheme.divider(gui, panelLeft + 10, panelTop + panelH - 32, panelW - 20);
        super.extractRenderState(gui, mx, my, dt);
        LobbyTheme.endFloating(gui);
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
