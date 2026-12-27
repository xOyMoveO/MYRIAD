package com.myriad.client;

import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.payload.HitFeedbackPayload;
import com.myriad.network.payload.HitFeedbackPayload.Contact;
import com.myriad.network.payload.HitFeedbackPayload.Strength;
import com.myriad.network.payload.HitFeedbackPayload.Target;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** One read-only HUD state, drawn inside the editor's 28 x 28 feedback box. */
public final class HitFeedback {
    private static HitFeedbackPayload active;
    private static long start;

    private HitFeedback() {}

    public static void reset() {
        active = null;
        start = 0;
    }

    /** Legacy 5/6 still work when the server rolls back the marker sender. */
    public static void hit(boolean critical) {
        receive(new HitFeedbackPayload(Target.GENERIC, Contact.HIT, critical, Strength.DIRECT));
    }

    public static void receive(HitFeedbackPayload hit) {
        if (!ClientDataHolder.isParticipantActive() || !HudLayoutConfig.state(HudLayoutConfig.Element.FEEDBACK).visible()) return;
        show(hit, System.nanoTime());
    }

    static void show(HitFeedbackPayload hit, long now) {
        var previous = current(now);
        if (previous != null && previous.strength() != Strength.WEAK
                && (hit.strength() == Strength.WEAK
                || (previous.critical() || previous.contact() == Contact.BREAK) && hit.priority() < previous.priority())) return;
        active = hit;
        start = now;
    }

    public static HitFeedbackPayload current(long nowNanos) {
        return active != null && nowNanos - start < active.durationMillis() * 1_000_000L ? active : null;
    }

    public static void draw(GuiGraphicsExtractor gui) {
        long now = System.nanoTime();
        var hit = current(now);
        if (hit == null || !ClientDataHolder.isParticipantActive() || Minecraft.getInstance().gui.screen() != null) return;
        int x = gui.guiWidth() / 2, y = gui.guiHeight() / 2;
        boolean weak = hit.strength() == Strength.WEAK;
        boolean motion = Option.ANIMATIONS.on() && !Option.FLASH_LIMIT.on();
        float progress = (now - start) / (hit.durationMillis() * 1_000_000f);
        int alpha = (int) ((weak ? 135 : 255) * (motion ? 1 - progress * progress : 1));
        int tint = hit.contact() == Contact.BREAK ? 0xFFF1BF : hit.contact() == Contact.BLOCK ? 0x88E7FF : 0xE0FCFF;
        int color = (alpha << 24) | tint;
        int offset = motion && !weak ? Math.round(2 * (1 - progress)) : 0;
        if (weak) {
            gui.fill(x - 1, y - 9, x + 1, y - 7, color);
            return;
        }
        if (hit.contact() != Contact.HIT) {
            shield(gui, x, y, color, hit.contact() == Contact.BREAK);
        } else {
            switch (hit.target()) {
                case UNIT -> {
                    gui.fill(x - 10, y - 1, x - 7, y + 1, color);
                    gui.fill(x + 7, y - 1, x + 10, y + 1, color);
                }
                case STRUCTURE, BOSS -> {
                    gui.fill(x - 3, y - 10, x + 3, y - 8, color);
                    gui.fill(x - 3, y + 8, x + 3, y + 10, color);
                    gui.fill(x - 11, y - 1, x - 7, y + 1, color);
                    gui.fill(x + 7, y - 1, x + 11, y + 1, color);
                }
                case HERO, GENERIC -> {
                    int radius = (hit.target() == Target.HERO ? 6 : 5) + offset;
                    for (int d = radius; d < radius + 4; d++) corners(gui, x, y, d, 1, color);
                }
            }
        }
        if (hit.critical()) corners(gui, x, y, 11, 2, (alpha << 24) | 0xFFBB42);
    }

    private static void corners(GuiGraphicsExtractor gui, int x, int y, int d, int size, int color) {
        gui.fill(x - d - size, y - d - size, x - d + size, y - d + size, color);
        gui.fill(x + d - size, y - d - size, x + d + size, y - d + size, color);
        gui.fill(x - d - size, y + d - size, x - d + size, y + d + size, color);
        gui.fill(x + d - size, y + d - size, x + d + size, y + d + size, color);
    }

    private static void shield(GuiGraphicsExtractor gui, int x, int y, int color, boolean broken) {
        // Mirror a stepped rim. The open center and displaced halves stay readable without motion or color.
        int gap = broken ? 3 : 0;
        for (int side = -1; side <= 1; side += 2) {
            int edge = x + side * (9 + gap);
            gui.fill(Math.min(edge, x + side * gap), y - 9, Math.max(edge, x + side * gap), y - 7, color);
            gui.fill(edge - 1, y - 8, edge + 1, y + 3, color);
            for (int i = 0; i < 5; i++) {
                int xx = x + side * (gap + 8 - 2 * i);
                gui.fill(xx - 1, y + 2 + 2 * i, xx + 1, y + 5 + 2 * i, color);
            }
        }
    }
}
