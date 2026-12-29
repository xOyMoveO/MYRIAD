package com.myriad.client.gui.polish;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.state.ClientPreferences.Option;

/** Presentation only. The hit box and the current value never depend on the animation. */
public enum PolishMotion {
    PRESS(80), HOVER(125), TAB(175), CONFIRM(220), DIALOG(210), PAGE(240), CARD(300),
    HERO(1400), MATCH(1500), MVP(4000), BADGE(400);

    public final int durationMs;

    PolishMotion(int durationMs) {
        this.durationMs = durationMs;
    }

    public static boolean reduced() {
        var screen = net.minecraft.client.Minecraft.getInstance().gui.screen();
        if (screen instanceof com.myriad.client.gui.ClientOptionsScreen options && options.reduceEffects()) return true;
        return PageArt.lightweight() || MenuMotion.reducedMotion() || !Astral.motion() || Option.FLASH_LIMIT.on();
    }

    public float progress(long startedAtMs) {
        return progress(startedAtMs, MenuMotion.nowMs(), reduced());
    }

    float progress(long start, long now, boolean reduced) {
        return reduced || start == 0 ? 1 : MenuMotion.easeOutCubic((now - start) / (float) durationMs);
    }

    /** A reversal starts at the current level, even when several events arrive in one frame. */
    static final class Transition {
        private final PolishMotion timing;
        private boolean target;
        private float from;
        private long changedAt;

        Transition(PolishMotion timing) {
            this.timing = timing;
        }

        float sample(boolean on, long now, boolean reduced) {
            if (reduced) {
                changedAt = 0;
                target = on;
            } else if (on != target) {
                from = level(now);
                changedAt = now;
                target = on;
            }
            return level(now);
        }

        private float level(long now) {
            return from + ((target ? 1 : 0) - from) * timing.progress(changedAt, now, false);
        }
    }
}
