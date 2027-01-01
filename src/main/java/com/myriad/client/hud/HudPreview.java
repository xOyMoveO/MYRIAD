package com.myriad.client.hud;

import com.myriad.client.hud.HudGeometry.BaseRect;
import com.myriad.client.hud.HudGeometry.Box;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import java.util.EnumMap;
import java.util.Map;
import static com.myriad.client.hud.HudLayoutConfig.Element.*;

/** Screen-local geometry. No player, map, party, camera, combat log, or global layout reads. */
public final class HudPreview {
    public enum Scene { NORMAL, LOW, COOLDOWN, STATUS, FIGHT, ANNOUNCEMENT }
    private final Map<Element, State> states;
    private final EnumMap<Element, Box> boxes = new EnumMap<>(Element.class);
    private final int width, height;
    private final Scene scene;

    public HudPreview(Map<Element, State> layout, int width, int height, Scene scene) {
        this.states = layout;
        this.width = width;
        this.height = height;
        this.scene = scene;
    }

    public boolean shown(Element e, Element focus) {
        if (focus == e) return true;
        if (!states.get(e).visible()) return false;
        return switch (e) {
            case TAB -> false;
            case BUFFS -> scene == Scene.STATUS || scene == Scene.FIGHT;
            case KILL_FEED, ANNOUNCEMENTS -> scene == Scene.ANNOUNCEMENT || scene == Scene.FIGHT;
            case PROMPTS -> scene == Scene.COOLDOWN;
            case WORLD_BARS, FLOATERS, FEEDBACK, DPS -> scene == Scene.FIGHT;
            case TARGET -> scene != Scene.ANNOUNCEMENT;
            case OBJECTIVE -> scene == Scene.ANNOUNCEMENT;
            default -> true;
        };
    }

    public boolean overlap(Element first, Element second) {
        if (first == second || !states.get(first).visible() || !states.get(second).visible()) return false;
        var a = box(first);
        var b = box(second);
        return a.x() < b.x() + b.w() && b.x() < a.x() + a.w()
                && a.y() < b.y() + b.h() && b.y() < a.y() + a.h();
    }

    private BaseRect base(Element e) {
        float fit = HudGeometry.viewportScale(width, height);
        return switch (e) {
            case TEAM -> {
                Box info = box(INFO);
                int y = states.get(INFO).visible() && info.x() < 160 && info.y() < 60
                        && info.y() + info.h() + Math.ceil(34 * fit) <= height
                        ? info.y() + info.h() + Math.max(4, Math.round(6 * fit)) : 6;
                yield new BaseRect(6, y, HudGeometry.TEAM_WIDTH, HudGeometry.teamHeightFor(scene == Scene.FIGHT ? 4 : 2));
            }
            case BUFFS -> {
                Box map = box(MINIMAP);
                int y = states.get(MINIMAP).visible() && map.x() + map.w() >= width - 150 && map.y() < 80
                        && map.y() + map.h() + Math.ceil(66 * fit) <= height ? map.y() + map.h() + 6 : 6;
                yield new BaseRect(width - 150, y, 144, 60);
            }
            case COMBAT_STATS -> new BaseRect(width - 162, 88, 154, 87);
            case DPS -> new BaseRect(4, height - 21, 90, 14);
            case TAB -> {
                int rows = scene == Scene.FIGHT ? 5 : 3;
                float raw = 66 + rows * 25;
                float scale = Math.min(1f, Math.min((width - 16) / 480f, (height - 24) / raw));
                yield new BaseRect((width - 480 * scale) / 2, 12 * scale, 480 * scale, raw * scale);
            }
            default -> HudGeometry.base(e, width, height);
        };
    }

    public Box box(Element e) {
        var box = boxes.get(e);
        if (box == null) {
            box = resolve(e);
            boxes.put(e, box);
        }
        return box;
    }

    private final java.util.Set<Element> clamped = java.util.EnumSet.noneOf(Element.class);
    public boolean clamped(Element e) { box(e); return clamped.contains(e); }

    private Box resolve(Element e) {
        var s = states.get(e);
        if (e == COMBAT) {
            var belt = box(BELT);
            var obstacle = states.get(BELT).visible()
                    ? new CombatHudLayout.Bounds(belt.x(), belt.y(), belt.w(), belt.h()) : null;
            var layout = CombatHudLayout.atCentered(width, height, s.x(), s.y(), s.scale(),
                    scene == Scene.STATUS ? 1 : 0, scene == Scene.FIGHT ? 1 : 0, false, obstacle);
            if (layout == null) return new Box(0, 0, 0, 0, 1);
            var b = layout.bounds();
            return new Box(b.x(), b.y(), b.width(), b.height(), layout.scale());
        }
        BaseRect base = base(e);
        boolean pinned = e == MINIMAP || e == BELT;
        int margin = pinned ? CombatHudLayout.GAP : 0;
        float scale = Math.min(s.scale() * HudGeometry.autoScale(e, width, height),
                Math.min((width - 2 * margin) / base.w(), (height - 2 * margin) / base.h()));
        int w = Math.min(width, (int) Math.ceil(base.w() * scale));
        int h = Math.min(height, (int) Math.ceil(base.h() * scale));
        if (pinned) return new Box(margin + Math.round(s.x() * (width - w - 2 * margin)),
                margin + Math.round(s.y() * (height - h - 2 * margin)), w, h, scale);
        int x = Math.round(width * s.x() + (base.x() - e.defaultX() * width) * scale);
        int y = e == BUFFS ? Math.round(base.y() + (s.y() - e.defaultY()) * height)
                : Math.round(height * s.y() + (base.y() - e.defaultY() * height) * scale);
        if (e == DPS && s.x() == e.defaultX() && s.y() == e.defaultY()) {
            int anchor = height;
            for (var obstacle : new Element[]{BELT, COMBAT}) {
                var occupied = box(obstacle);
                if (states.get(obstacle).visible() && occupied.x() < w + 12) {
                    x = occupied.x();
                    anchor = Math.min(anchor, occupied.y());
                }
            }
            if (anchor < height) y = anchor - 6 - h;
        }
        if (x < 0 || y < 0 || x + w > width || y + h > height) clamped.add(e);
        Box b = new Box(Math.clamp(x, 0, width - w), Math.clamp(y, 0, height - h), w, h, scale);
        return e == KILL_FEED && s.x() == 1 && s.y() == 0 && states.get(MINIMAP).visible()
                ? HudGeometry.besideMap(b, box(MINIMAP), width, height) : b;
    }

    /** Inverse of the stored anchor, in the simulated viewport's GUI units. */
    State position(Element e, int x, int y) {
        var s = states.get(e);
        if (e == WORLD_BARS) return s;
        var b = box(e);
        float ax, ay;
        if (e == COMBAT) {
            ax = (x + b.w() / 2f) / width;
            ay = (y + b.h()) / (float) height;
        } else if (e == MINIMAP || e == BELT) {
            ax = (x - 6f) / Math.max(1, width - b.w() - 12);
            ay = (y - 6f) / Math.max(1, height - b.h() - 12);
        } else {
            var base = base(e);
            ax = (x - (base.x() - e.defaultX() * width) * b.scale()) / width;
            ay = e == BUFFS ? (y - base.y()) / height + e.defaultY()
                    : (y - (base.y() - e.defaultY() * height) * b.scale()) / height;
        }
        return new State(x == b.x() ? s.x() : Math.clamp(ax, 0, 1),
                y == b.y() ? s.y() : Math.clamp(ay, 0, 1), s.scale(), s.visible());
    }
}
