package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.DpsTracker;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Cue;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudEditSession;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudGeometry.Box;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.hud.HudPreview.Scene;
import com.myriad.client.hud.HudProfiles;
import com.myriad.client.state.ClientPreferences;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

public final class HudEditorScreen extends PanelScreen {
    private static final List<CharacterType> HEROES = Arrays.stream(CharacterType.values())
            .filter(hero -> FirstGroupSkills.active(hero.getId())).toList();
    private static final int[][] RATIOS = {{0,0}, {4,3}, {16,10}, {16,9}, {21,9}, {32,9}};
    private static final Element[] ELEMENTS = Element.values();
    private final Screen parent;
    private final HudEditSession session;
    private final EditBox[] fields = new EditBox[3];
    private HudSamples samples;
    private Scene scene = Scene.NORMAL;
    private int hero = Math.max(0, HEROES.indexOf(CharacterType.TIANXING)), ratio, first, rows;
    private int side, body, edge, row, cx, cy, cw, ch, viewportWidth, viewportHeight;
    private boolean grid = true, snap = true, multi, expanded, extendClick;
    private double dx, dy;
    private float zoom;
    private Component failure;
    private long entered = MenuMotion.nowMs();

    public HudEditorScreen(Screen parent) {
        super(Component.translatable("screen.myriad.hud_editor.title"), null);
        this.parent = parent;
        session = new HudEditSession(ClientPreferences.get().snapshot());
    }

    static Component label(Element e) { return Component.translatable("screen.myriad.hud_editor.element." + e.id()); }
    static Component t(String name, Object... args) { return Component.translatable("myriad.hud_edit." + name, args); }
    private static Component option(String name) { return ClientOptionsScreen.text(name); }

    private PolishButton button(String id, Component name, int x, int y, int w, int h, Runnable action) {
        return place(id, ui.button(x, y, w, h, name, Kind.SECONDARY, action));
    }

    @Override protected void buildPanel() {
        body = 31;
        edge = height - 47;
        side = expanded ? 0 : Math.clamp(width / 5, 76, 172);
        row = Math.clamp((edge - body - 22) / 8, 14, 25);
        viewportHeight = height;
        viewportWidth = ratio == 0 ? width : Math.round(height * RATIOS[ratio][0] / (float) RATIOS[ratio][1]);
        session.viewport(viewportWidth, viewportHeight, scene);
        samples = new HudSamples(HEROES.get(hero));
        int inner = width - 2 * side - 20, available = edge - body - 29;
        zoom = Math.min(inner / (float) viewportWidth, available / (float) viewportHeight);
        cw = Math.round(viewportWidth * zoom);
        ch = Math.round(viewportHeight * zoom);
        cx = (width - cw) / 2;
        cy = body + 23 + (available - ch) / 2;
        int selector = Math.min(160, (width - 72) / 3);
        int x = width - 5 - 3 * selector;
        place("scene", ui.dropdown(x, 5, selector - 3, 19, Arrays.stream(Scene.values())
                .map(s -> t(s.name().toLowerCase(Locale.ROOT))).toList(), scene.ordinal(), i -> {
            scene = Scene.values()[i]; refresh();
        }));
        place("hero", ui.dropdown(x + selector, 5, selector - 3, 19, HEROES.stream()
                .map(h -> Component.translatable(h.nameKey())).toList(), hero, i -> { hero = i; refresh(); }));
        place("ratio", ui.dropdown(x + 2 * selector, 5, selector, 19, Arrays.stream(RATIOS)
                .map(r -> r[0] == 0 ? t("window") : Component.literal(r[0] + ":" + r[1])).toList(),
                ratio, i -> { ratio = i; refresh(); }));
        if (!expanded) {
            tree();
            properties();
        }
        int w = (inner + 3) / 3, left = side + 10;
        button("grid", t("grid"), left, body + 4, w - 2, 16, () -> { grid = !grid; refresh(); }).selected(grid);
        button("snap", t("snap"), left + w, body + 4, w - 2, 16, () -> { snap = !snap; refresh(); }).selected(snap);
        button("expand", t(expanded ? "reduce" : "expand"), left + 2 * w, body + 4, w - 2, 16,
                () -> { expanded = !expanded; refresh(); });
        int unit = Math.min(125, (width - 8) / 6), y = height - 24, right = width - 5;
        button("profiles", option("layouts.profiles"), 5, y, unit - 3, 19,
                () -> minecraft.gui.setScreen(new HudProfilesScreen(this)));
        button("undo", option("undo"), 5 + unit, y, unit - 3, 19, () -> step(false)).active = session.available(false);
        button("redo", option("redo"), 5 + unit * 2, y, unit - 3, 19, () -> step(true)).active = session.available(true);
        button("resetAll", t("reset"), right - unit * 3, y, unit - 3, 19,
                () -> restoreLayout(HudProfiles.preset(HudProfiles.Preset.CLASSIC))).setTooltip(Tooltip.create(t("reset_hint")));
        button("cancel", Component.translatable("gui.cancel"), right - unit * 2, y, unit - 3, 19, this::onClose);
        place("apply", ui.button(right - unit, y, unit, 19, t("apply"), Kind.PRIMARY, this::save));
        primary(expanded ? "expand" : "item." + session.focus().id());
    }

    private void tree() {
        int w = side - 9;
        rows = Math.clamp((edge - body - 45) / row, 1, ELEMENTS.length);
        first = Math.clamp(first, 0, ELEMENTS.length - rows);
        for (int i = 0; i < rows; i++) {
            Element e = ELEMENTS[i + first];
            String mark = session.locked(e) ? "× " : session.state(e).visible() ? "" : "○ ";
            var b = place("item." + e.id(), ui.button(9, body + 20 + row * i, w, row - 1,
                    Component.literal(mark).append(label(e)), Kind.ROW, () -> {
                        session.select(e, multi || extendClick);
                        refresh();
                    }).selected(session.selected(e)));
            b.setTooltip(Tooltip.create(label(e).copy().append("\n").append(
                    t(session.locked(e) ? "locked" : session.state(e).visible() ? "visible" : "hidden"))));
        }
        int y = edge - 21;
        button("prev", Component.literal("‹"), 9, y, w / 2 - 1, 16, () -> scrollTree(-rows)).active = first > 0;
        button("next", Component.literal("›"), 10 + w / 2, y, w / 2 - 1, 16, () -> scrollTree(rows))
                .active = first + rows < ELEMENTS.length;
    }

    private void properties() {
        Element e = session.focus();
        var bounds = session.preview().box(e);
        int x = width - side, w = side - 9, y = body + 20, h = row - 1;
        int[] values = {bounds.x(), bounds.y(), Math.round(session.state(e).scale() * 100)};
        for (int i = 0; i < 3; i++) {
            var field = place("coordinate" + i, new EditBox(font, x + 15, y + i * row, w - 15, h,
                    Component.literal("XY%".substring(i, i + 1))));
            field.setMaxLength(6);
            field.setValue(Integer.toString(values[i]));
            field.active = session.movable(e);
            fields[i] = field;
        }
        button("precise", t("exact"), x, y + row * 3, w, h, this::exact).active = session.movable(e);
        button("multi", t("multi", session.count()), x, y + row * 4, w, h,
                () -> { multi = !multi; if (!multi) session.select(e, false); refresh(); }).selected(multi);
        button("lock", t(session.locked(e) ? "unlock" : "lock"), x, y + row * 5, w, h,
                () -> { session.lock(); refresh(); }).selected(session.locked(e));
        button("toggle", option(session.state(e).visible() ? "hide" : "show"), x, y + row * 6, w, h,
                () -> { session.toggle(); refresh(); }).active = !session.locked(e);
        button("reset", option("reset_one"), x, y + row * 7, w, h,
                () -> { session.reset(); refresh(); }).active = !session.locked(e);
    }

    private void exact() {
        try {
            if (session.exact(Integer.parseInt(fields[0].getValue()), Integer.parseInt(fields[1].getValue()),
                    Integer.parseInt(fields[2].getValue()))) { refresh(); return; }
        } catch (NumberFormatException ignored) { }
        failure = t("range", viewportWidth - 1, viewportHeight - 1);
        sound(Cue.FAILURE);
    }

    private void refresh() {
        failure = null;
        entered = MenuMotion.nowMs();
        rebuildWidgets();
    }
    private void scrollTree(int amount) { first += amount; refresh(); }
    private void step(boolean forward) { session.step(forward); refresh(); }
    private void follow() {
        int index = session.focus().ordinal();
        if (index < first || index >= first + rows) first = Math.max(0, index - rows / 2);
    }

    Map<Element, State> draft() { return session.snapshot(); }
    Path backup() { return minecraft.gameDirectory.toPath().resolve("config/myriad-hud-previous.json"); }
    void restoreLayout(Map<Element,State> layout) { session.restore(layout); refresh(); }

    private Component warning() {
        var preview = session.preview();
        for (var e : ELEMENTS) {
            if (!session.state(e).visible() || session.state(e).equals(HudLayoutConfig.state(e))) continue;
            var b = preview.box(e);
            if (preview.clamped(e) || b.w() == 0 || b.h() == 0) return Component.translatable("myriad.ui.edge", label(e));
            if (!preview.shown(e, session.focus())) continue;
            for (var other : ELEMENTS) {
                if (preview.shown(other, session.focus()) && preview.overlap(e, other))
                    return Component.translatable("myriad.ui.hud_overlap", label(e), label(other));
            }
        }
        return null;
    }

    private void save() {
        var warning = warning();
        if (warning != null) minecraft.gui.setScreen(new com.myriad.client.gui.polish.ActionReview(
                this, title, warning, t("apply"), this::applyDraft));
        else applyDraft();
    }

    private void applyDraft() {
        if (!session.apply(ClientPreferences.get(), backup())) {
            failure = t("failed");
            sound(Cue.FAILURE);
            return;
        }
        sound(Cue.SUCCESS);
        onClose();
    }
    @Override public void removed() { session.finishDrag(); super.removed(); }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    /** Actual player layout in GUI coordinates, also used for the small theme preview. */
    public static Box previewBounds(Element e,int width,int height) {
        var s=HudLayoutConfig.state(e);
        if (e!=Element.COMBAT && e!=Element.DPS) return HudGeometry.at(e,s,width,height);
        var panel=CombatHudOverlay.preview(width,height);
        if (e==Element.COMBAT) {
            if (panel==null) return new Box(0,0,0,0,1);
            var b=panel.bounds();
            return new Box(b.x(),b.y(),b.width(),b.height(),panel.scale());
        }
        var b=DpsTracker.position(width,height,90,HudLayoutConfig.state(Element.COMBAT).visible()?panel:null,s);
        if (b==null) b=DpsTracker.position(width,height,90,null,s);
        return new Box(b.x(),b.y(),b.width(),b.height(),DpsTracker.effectiveScale(width,height,s.scale()));
    }
    private static boolean contains(Box b,double x,double y) {
        return x>=b.x() && x<b.x()+b.w() && y>=b.y() && y<b.y()+b.h();
    }
    private Element hit(double x, double y) {
        if (x < cx || y < cy || x >= cx + cw || y >= cy + ch) return null;
        x = (x - cx) / zoom;
        y = (y - cy) / zoom;
        var preview = session.preview();
        if (contains(preview.box(session.focus()), x, y)) return session.focus();
        for (int i = ELEMENTS.length - 1; i >= 0; i--) {
            Element e = ELEMENTS[i];
            if ((session.selected(e) || preview.shown(e, session.focus())) && contains(preview.box(e), x, y)) return e;
        }
        return null;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        extendClick = event.hasControlDown() || event.hasControlDownWithQuirk();
        try {
            if (super.mouseClicked(event, twice)) return true;
            var e = hit(event.x(), event.y());
            if (e == null) return false;
            if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
                if (!session.selected(e)) session.select(e, false);
                if (!session.locked(e)) session.toggle();
                follow(); refresh();
                return true;
            }
            if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
            if (extendClick || multi && !session.selected(e)) {
                session.select(e, true);
                follow(); refresh();
                return true;
            }
            dx = event.x();
            dy = event.y();
            session.beginDrag(e);
            follow();
            if (!session.dragging()) refresh();
            else setDragging(true);
            return true;
        } finally { extendClick = false; }
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (!session.dragging()) return super.mouseDragged(event, deltaX, deltaY);
        session.drag((int) Math.round((event.x() - dx) / zoom), (int) Math.round((event.y() - dy) / zoom),
                snap && !event.hasShiftDown(), grid);
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (!session.dragging()) return super.mouseReleased(event);
        session.finishDrag();
        setDragging(false);
        refresh();
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (sy == 0 || session.dragging()) return false;
        if (!expanded && x <= side + 5) { scrollTree(sy > 0 ? -1 : 1); return true; }
        var e = hit(x, y);
        if (e != null && !session.selected(e)) session.select(e, false);
        if (x < cx || x >= cx + cw || y < cy || y >= cy + ch) return false;
        session.scale(sy > 0 ? .05f : -.05f);
        follow(); refresh();
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        boolean ctrl = event.hasControlDownWithQuirk() || event.hasControlDown();
        if (ctrl && (event.key() == InputConstants.KEY_Z || event.key() == InputConstants.KEY_Y)) {
            step(event.key() == InputConstants.KEY_Y || event.hasShiftDown());
            return true;
        }
        if (getFocused() instanceof EditBox) {
            if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
                exact(); return true;
            }
            return super.keyPressed(event);
        }
        int x = event.isLeft() ? -1 : event.isRight() ? 1 : 0, y = event.isUp() ? -1 : event.isDown() ? 1 : 0;
        if (!session.dragging() && (x != 0 || y != 0)) {
            session.beginDrag(session.focus());
            session.drag(x, y, false, false);
            session.finishDrag();
            refresh();
            return true;
        }
        return super.keyPressed(event);
    }

    private void drawPreview(GuiGraphicsExtractor g) {
        g.enableScissor(cx, cy, cx + cw, cy + ch);
        g.fillGradient(cx, cy, cx + cw, cy + ch, 0xff0a192b, 0xff113346);
        if (grid) {
            int stride = HudEditSession.GRID;
            while (stride * zoom < 6) stride *= 2;
            for (int i = stride; i < viewportWidth; i += stride) {
                int x = cx + Math.round(i * zoom);
                g.fill(x, cy, x + 1, cy + ch, 0x2758748e);
            }
            for (int i = stride; i < viewportHeight; i += stride) {
                int y = cy + Math.round(i * zoom);
                g.fill(cx, y, cx + cw, y + 1, 0x2758748e);
            }
        }
        g.fill(cx + cw / 2, cy, cx + cw / 2 + 1, cy + ch, RULE);
        g.fill(cx, cy + ch / 2, cx + cw, cy + ch / 2 + 1, RULE);
        for (var e : ELEMENTS) {
            if (e != session.focus() && (session.selected(e) || session.preview().shown(e, session.focus()))) draw(g, e);
        }
        draw(g, session.focus());
        int guideX = cx + Math.round(zoom * session.guideX()), guideY = cy + Math.round(zoom * session.guideY());
        if (session.guideX() >= 0) g.fill(guideX, cy, guideX + 1, cy + ch, JADE);
        if (session.guideY() >= 0) g.fill(cx, guideY, cx + cw, guideY + 1, JADE);
        g.disableScissor();
        g.outline(cx - 1, cy - 1, cw + 2, ch + 2, EDGE);
    }

    private void draw(GuiGraphicsExtractor g, Element e) {
        var b = session.preview().box(e);
        g.pose().pushMatrix().translate(cx, cy).scale(zoom);
        samples.draw(g, font, e, b, scene);
        g.pose().popMatrix();
        int x = cx + Math.round(b.x() * zoom), y = cy + Math.round(b.y() * zoom);
        int w = Math.round(b.w() * zoom), h = Math.round(b.h() * zoom);
        if (!session.state(e).visible()) g.fill(x, y, x + w, y + h, 0xa3091521);
        g.outline(x, y, w, h, session.selected(e) ? e == session.focus() ? GOLD : JADE : RULE);
        if (e == session.focus()) {
            int mark = Math.round(w * PolishMotion.TAB.progress(entered));
            g.fill(x, y, x + mark, y + 1, JADE);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        art.draw(g, width, height, PageArt.Theme.SETTINGS);
        int head = width - 3 * Math.min(160, (width - 72) / 3) - 15;
        text(g, head >= 190 ? title.copy().append("  ·  ").append(t("sample")) : t("sample"), 7, 10, head, GOLD);
        panel(g, side + 5, body, width - 2 * side - 10, edge - body);
        if (!expanded) {
            panel(g, 4, body, side, edge - body);
            panel(g, width - side - 4, body, side, edge - body);
            text(g, t("components", first + 1, ELEMENTS.length), 9, body + 7, side - 10, GOLD);
            text(g, label(session.focus()), width - side, body + 7, side - 8, GOLD);
            for (int i = 0; i < 3; i++) {
                g.text(font, "XY%".substring(i, i + 1), width - side + 3, body + 20 + i * row + (row - 9) / 2, JADE);
            }
        }
        drawPreview(g);
        var focus = session.focus();
        Element overlap = null;
        for (var e : ELEMENTS) {
            if ((session.selected(e) || session.preview().shown(e, focus)) && session.preview().overlap(focus, e)) {
                overlap = e;
                break;
            }
        }
        var b = session.preview().box(focus);
        var status = label(focus).copy().append("  " + b.x() + ", " + b.y() + "   " + Math.round(session.state(focus).scale() * 100) + "%");
        text(g, status, 6, edge + 3, width / 2 - 9, JADE);
        text(g, overlap == null ? Component.literal(viewportWidth + " × " + viewportHeight) : t("overlap", label(overlap)),
                width / 2, edge + 3, width / 2 - 6, overlap == null ? GOLD : DANGER);
        text(g, failure != null ? failure : t(session.locked(focus) ? "locked" : focus == Element.WORLD_BARS
                ? "world" : width < 530 ? "short_hint" : "hint"), 6, edge + 14, width - 12, failure == null ? MUTED : DANGER);
        super.extractRenderState(g, mx, my, dt);
    }
}
