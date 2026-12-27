package com.myriad.client.hud;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.combat.HurtDirection;
import com.myriad.combat.HurtDirection.Octant;
import com.myriad.combat.HurtDirection.Source;
import com.myriad.combat.HurtDirection.Weight;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** At most two server-authorized world bearings, projected against the camera each frame. */
public final class HurtArcs {
    private static final Timeline ACTIVE = new Timeline();

    private HurtArcs() {}

    public record Arc(HurtDirection hit, long started) {
        public int lifetime() { return hit.weight() == Weight.HEAVY ? 450 : 320; }
        public int remaining(long now) { return (int) Math.max(0, lifetime() - (now - started)); }
    }

    public static final class Timeline {
        private final Arc[] slots = new Arc[2];
        private int newest;

        public void clear() { slots[0] = slots[1] = null; }

        public Arc get(int index, long now) {
            var arc = slots[index];
            return arc != null && now >= arc.started() && now - arc.started() < arc.lifetime() ? arc : null;
        }

        public void accept(HurtDirection hit, long now) {
            if (hit.source() == Source.UNKNOWN) return;
            int available = -1;
            for (int i = 0; i < 2; i++) {
                Arc old = get(i, now);
                if (old == null) available = i;
                else if (old.hit().octant() == hit.octant()) {
                    if (now - old.started() <= 120 && old.hit().weight().ordinal() > hit.weight().ordinal()) return;
                    newest = i;
                    slots[i] = new Arc(hit, now);
                    return;
                }
            }
            if (available < 0) {
                int first = slots[0].hit().weight().ordinal(), second = slots[1].hit().weight().ordinal();
                if (hit.weight().ordinal() < Math.min(first, second)) return;
                // A packet burst can share a millisecond. Preserve receipt order as the tie-breaker.
                available = first == second ? 1 - newest : first < second ? 0 : 1;
            }
            newest = available;
            slots[available] = new Arc(hit, now);
        }
    }

    /** Positive angles run clockwise from screen-up. No source entity or position is stored. */
    public record ScreenArc(Octant direction, Source source, Weight weight, double angleDegrees,
                            int x, int y, int remainingMs) {}

    public static void reset() { ACTIVE.clear(); }

    private static boolean allowed(Minecraft mc) {
        return ClientDataHolder.modEnabled() && Option.HURT.on() && Option.HURT_DIRECTION.on()
                && mc.level != null && mc.player != null && mc.getCameraEntity() == mc.player
                && !mc.player.isSpectator() && mc.player.isAlive() && ClientDataHolder.buffTicks("hero_respawn") == 0
                && ClientDataHolder.currentPlayerSnapshot(mc) != null;
    }

    static void receive(HurtDirection hit) {
        if (!allowed(Minecraft.getInstance())) reset();
        else ACTIVE.accept(hit, System.nanoTime() / 1_000_000L);
    }

    public static double angle(Octant direction, double cameraX, double cameraZ) {
        double radians = direction.ordinal() * Math.PI / 4 - Math.atan2(cameraX, -cameraZ);
        return Math.IEEEremainder(Math.toDegrees(radians), 360);
    }

    /** Read-only, also used by the isolated acceptance bridge. */
    public static List<ScreenArc> snapshot() {
        var mc = Minecraft.getInstance();
        long now = System.nanoTime() / 1_000_000L;
        if (!allowed(mc) || mc.gui.hud.isHidden()) return List.of();
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        return project(mc, now, width, height, CombatHudOverlay.activeBounds(width, height));
    }

    private static List<ScreenArc> project(Minecraft mc, long now, int width, int height, CombatHudLayout.Bounds panel) {
        if (ACTIVE.get(0, now) == null && ACTIVE.get(1, now) == null) return List.of();
        var forward = mc.gameRenderer.mainCamera().forwardVector();
        double fx = forward.x(), fz = forward.z();
        if (fx * fx + fz * fz < 1e-8) {
            double yaw = Math.toRadians(mc.player.getYRot());
            fx = -Math.sin(yaw);
            fz = Math.cos(yaw);
        }
        var map = bounds(Element.MINIMAP, width, height);
        var team = bounds(Element.TEAM, width, height);
        var belt = bounds(Element.BELT, width, height);
        var arcs = new ArrayList<ScreenArc>(2);
        for (int i = 0; i < 2; i++) {
            var arc = ACTIVE.get(i, now);
            if (arc == null) continue;
            double angle = angle(arc.hit().octant(), fx, fz);
            var screen = place(arc, now, angle, width, height, panel, map, team, belt);
            if (screen != null) arcs.add(screen);
        }
        return arcs;
    }

    private static CombatHudLayout.Bounds bounds(Element element, int width, int height) {
        var state = HudLayoutConfig.state(element);
        if (!state.visible()) return null;
        var box = HudGeometry.at(element, state, width, height);
        return new CombatHudLayout.Bounds(box.x(), box.y(), box.w(), box.h());
    }

    public static ScreenArc place(Arc arc, long now, double degrees, int width, int height,
                                  CombatHudLayout.Bounds... obstacles) {
        double dx = Math.sin(Math.toRadians(degrees)), dy = -Math.cos(Math.toRadians(degrees));
        double edge = Math.min(width * .5 / Math.max(.0001, Math.abs(dx)), height * .5 / Math.max(.0001, Math.abs(dy)));
        int radius = (int) Math.round(.78 * edge);
        double scale = Math.max(.65, HudGeometry.viewportScale(width, height));
        int w = (int) Math.ceil((24 * Math.abs(dy) + 11 * Math.abs(dx)) * scale);
        int h = (int) Math.ceil((24 * Math.abs(dx) + 11 * Math.abs(dy)) * scale);
        // Preserve the direction when the HUD has been moved. Try closer to center, then farther out.
        int inwardSteps = Math.max(0, (radius - 24) / 4);
        for (int step = 0; step <= inwardSteps + (edge - radius) / 4; step++) {
            int r = step <= inwardSteps ? radius - 4 * step : radius + 4 * (step - inwardSteps);
            if (r < 24) continue;
            int x = (int) Math.round(width * .5 + dx * r), y = (int) Math.round(height * .5 + dy * r);
            if (x < w || y < h || x + w > width || y + h > height) continue;
            boolean clear = true;
            for (var box : obstacles) {
                if (box != null && x + w >= box.x() && y + h >= box.y() && x - w <= box.right() && y - h <= box.bottom()) {
                    clear = false;
                    break;
                }
            }
            var hit = arc.hit();
            if (clear) return new ScreenArc(hit.octant(), hit.source(), hit.weight(), degrees, x, y, arc.remaining(now));
        }
        return null;
    }

    static void draw(GuiGraphicsExtractor gui, CombatHudLayout.Layout layout) {
        long now = System.nanoTime() / 1_000_000L;
        if (ACTIVE.get(0, now) == null && ACTIVE.get(1, now) == null) return;
        var mc = Minecraft.getInstance();
        if (!allowed(mc)) { reset(); return; }
        int width = gui.guiWidth(), height = gui.guiHeight();
        for (var arc : project(mc, now, width, height, layout == null ? null : layout.bounds())) {
            boolean shield = arc.weight() == Weight.SHIELD;
            boolean heavy = arc.weight() == Weight.HEAVY;
            boolean reduced = LobbyClient.reducedMotion() || Option.FLASH_LIMIT.on();
            int alpha = reduced ? 210 : Math.min(245, arc.remainingMs() * 2);
            int rim = (alpha << 24) | (shield ? 0x8CE9FF : heavy ? 0xFF9C63 : 0xFF6454);
            int core = (alpha << 24) | (shield ? 0xE5FAFF : 0xFFF4C7);
            int shadow = (alpha * 3 / 4 << 24) | 0x231829;
            int depth = heavy ? 6 : 4;
            gui.pose().pushMatrix();
            gui.pose().translate(arc.x(), arc.y());
            gui.pose().rotate((float) Math.toRadians(arc.angleDegrees()));
            gui.pose().scale(Math.max(.65f, HudGeometry.viewportScale(width, height)));
            // Short pixel arc, with an open shield rim, a heavy center and two distinct tower ticks.
            for (int i = -5; i <= 5; i++) {
                int x = i * 4 - 2, y = Math.round(i * i * .18f) - 3;
                if (shield) {
                    gui.fill(x, y, x + 4, y + 1, core);
                    gui.fill(x, y + 3, x + 4, y + 4, rim);
                } else {
                    int thickness = depth - Math.abs(i) / 2;
                    gui.fill(x, y - 1, x + 4, y + thickness + 1, shadow);
                    gui.fill(x, y, x + 4, y + thickness, rim);
                    if (Math.abs(i) < 3) gui.fill(x, y, x + 4, y + (heavy ? 2 : 1), core);
                }
            }
            if (arc.source() == Source.TOWER) {
                gui.fill(-6, -10, -4, -4, core);
                gui.fill(4, -10, 6, -4, core);
            }
            gui.pose().popMatrix();
        }
    }
}
