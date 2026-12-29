package com.myriad.client.hud;

import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.hud.HudPreview.Scene;
import com.myriad.client.state.ClientPreferences;
import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.function.BiFunction;

/** A single draft and gesture history. Only apply writes through to the instance preferences. */
public final class HudEditSession {
    public static final int GRID = 10;
    private final Map<Element, State> original;
    private final EnumMap<Element, State> current = new EnumMap<>(Element.class);
    private final EnumSet<Element> selection = EnumSet.of(Element.COMBAT);
    private final EnumSet<Element> locks = EnumSet.noneOf(Element.class);
    private final HudHistory history = new HudHistory();
    private Element focus = Element.COMBAT;
    private Map<Element, State> before;
    private HudPreview preview, dragOrigin;
    private Scene scene = Scene.NORMAL;
    private int width = 640, height = 360, guideX = -1, guideY = -1;

    public HudEditSession(Map<Element, State> original) {
        for (var e : Element.values()) current.put(e, original.getOrDefault(e, HudLayoutConfig.defaults(e)));
        this.original = snapshot();
        refresh();
    }

    public void viewport(int w, int h, Scene next) {
        finishDrag();
        width = Math.max(160, w);
        height = Math.max(120, h);
        scene = next;
        refresh();
    }

    private void refresh() { preview = new HudPreview(snapshot(), width, height, scene); }
    public HudPreview preview() { return preview; }
    public Map<Element, State> snapshot() { return Map.copyOf(current); }
    public State state(Element e) { return current.get(e); }
    public boolean changed() { return !original.equals(current); }
    public boolean selected(Element e) { return selection.contains(e); }
    public int count() { return selection.size(); }
    public Element focus() { return focus; }
    public boolean locked(Element e) { return locks.contains(e); }
    public boolean movable(Element e) { return !locked(e) && e != Element.WORLD_BARS; }
    public int guideX() { return guideX; }
    public int guideY() { return guideY; }
    public boolean dragging() { return before != null; }

    public void select(Element e, boolean extend) {
        finishDrag();
        if (!extend) selection.clear();
        if (selection.contains(e) && selection.size() > 1) {
            selection.remove(e);
            focus = selection.iterator().next();
        } else {
            selection.add(e);
            focus = e;
        }
    }

    public void lock() {
        finishDrag();
        if (locked(focus)) locks.removeAll(selection);
        else locks.addAll(selection);
    }

    private void change(boolean all, BiFunction<Element,State,State> operation) {
        finishDrag();
        var previous = snapshot();
        current.replaceAll((e, s) -> !locked(e) && (all || selected(e)) ? operation.apply(e, s) : s);
        history.record(previous, snapshot());
        refresh();
    }

    public void restore(Map<Element,State> values) {
        change(true, (e, s) -> values.getOrDefault(e, s));
    }
    public void reset() { change(false, (e, s) -> HudLayoutConfig.defaults(e)); }
    public void toggle() {
        boolean visible = !state(focus).visible();
        change(false, (e, s) -> new State(s.x(), s.y(), s.scale(), visible));
    }
    public void scale(float delta) {
        change(false, (e, s) -> movable(e) ? new State(s.x(), s.y(), Math.clamp(s.scale() + delta, .5f, 2f), s.visible()) : s);
    }

    public boolean exact(int x, int y, int percent) {
        if (!movable(focus) || x < 0 || x >= width || y < 0 || y >= height || percent < 50 || percent > 200) return false;
        change(false, (e, s) -> {
            if (e != focus) return s;
            var scaled = new EnumMap<>(current);
            scaled.put(e, new State(s.x(), s.y(), percent / 100f, s.visible()));
            return new HudPreview(scaled, width, height, scene).position(e, x, y);
        });
        return true;
    }

    public boolean available(boolean forward) { return history.available(forward); }
    public void step(boolean forward) {
        finishDrag();
        current.putAll(history.step(snapshot(), forward));
        refresh();
    }

    public void beginDrag(Element e) {
        finishDrag();
        if (!selected(e)) select(e, false);
        focus = e;
        if (!movable(e)) return;
        before = snapshot();
        dragOrigin = preview;
    }

    public void finishDrag() {
        if (before == null) return;
        history.record(before, snapshot());
        before = null;
        dragOrigin = null;
        guideX = guideY = -1;
    }

    /** Always apply cumulative deltas to the press-time snapshot. Zoom and snapping cannot compound. */
    public void drag(int dx, int dy, boolean snap, boolean grid) {
        if (!dragging()) return;
        guideX = guideY = -1;
        var anchor = dragOrigin.box(focus);
        if (snap) {
            dx = align(anchor.x() + dx, anchor.w(), true, grid) - anchor.x();
            dy = align(anchor.y() + dy, anchor.h(), false, grid) - anchor.y();
        }
        int left = 0, top = 0, right = 0, bottom = 0;
        boolean initial = true;
        for (var element : selection) if (movable(element)) {
            var b = dragOrigin.box(element);
            int pad = element == Element.MINIMAP || element == Element.BELT || element == Element.COMBAT ? 6 : 0;
            left = initial ? pad - b.x() : Math.max(left, pad - b.x());
            top = initial ? pad - b.y() : Math.max(top, pad - b.y());
            right = initial ? width - pad - b.x() - b.w() : Math.min(right, width - pad - b.x() - b.w());
            bottom = initial ? height - pad - b.y() - b.h() : Math.min(bottom, height - pad - b.y() - b.h());
            initial = false;
        }
        dx = Math.clamp(dx, left, Math.max(left, right));
        dy = Math.clamp(dy, top, Math.max(top, bottom));
        current.putAll(before);
        for (var element : selection) if (movable(element)) {
            var b = dragOrigin.box(element);
            // Team and buff baselines already follow their selected parent. Invert only the remaining delta.
            boolean relative = element == Element.TEAM && selected(Element.INFO)
                    || element == Element.BUFFS && selected(Element.MINIMAP);
            var origin = relative ? new HudPreview(current, width, height, scene) : dragOrigin;
            current.put(element, origin.position(element, b.x() + dx, b.y() + dy));
        }
        refresh();
    }

    private int align(int start, int size, boolean horizontal, boolean grid) {
        int limit = horizontal ? width : height;
        int best = 5, result = start, guide = -1;
        var elements = Element.values();
        for (int i = -1; i < elements.length; i++) {
            int a = 0, b = limit;
            if (i >= 0) {
                Element e = elements[i];
                if (selected(e) || !dragOrigin.shown(e, focus)) continue;
                var box = dragOrigin.box(e);
                a = horizontal ? box.x() : box.y();
                b = a + (horizontal ? box.w() : box.h());
            }
            for (int edge : new int[]{a, (a + b) / 2, b}) {
                for (int offset : new int[]{0, size / 2, size}) {
                    int gap = Math.abs(edge - offset - start);
                    if (gap < best) { best = gap; result = edge - offset; guide = edge; }
                }
            }
        }
        int closest = Math.round(start / (float) GRID) * GRID;
        if (grid && Math.abs(closest - start) < best) guide = result = closest;
        if (horizontal) guideX = guide;
        else guideY = guide;
        return result;
    }

    public boolean apply(ClientPreferences prefs, Path rollback) {
        finishDrag();
        if (!original.equals(prefs.snapshot())) return false;
        if (!changed()) return true;
        byte[] previous;
        var backup = HudProfiles.encode(original);
        try {
            previous = HudProfiles.previous(rollback);
            HudProfiles.replaceBackup(rollback, previous, backup);
        } catch (IOException error) { return false; }
        prefs.restore(snapshot());
        if (!prefs.failed()) return true;
        // The preferences writer may have rejected a stale file. Restore memory only, never rewrite it.
        original.forEach(prefs::put);
        try { HudProfiles.replaceBackup(rollback, backup, previous); }
        catch (IOException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not restore the previous HUD backup", error);
        }
        return false;
    }
}
