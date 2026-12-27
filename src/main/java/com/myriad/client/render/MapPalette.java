package com.myriad.client.render;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.ClientPreferences.Option;

/** Team identity and intent are separate. Shape remains meaningful for identical custom colors. */
public final class MapPalette {
    private MapPalette() {}

    public static int color(int mode, boolean friendly, int ally, int enemy) {
        int rgb = switch (mode) {
            case 1 -> friendly ? 0xFFFFFF : 0xFFB000;
            case 2 -> friendly ? 0x61C5FF : 0xFF992E;
            case 3 -> friendly ? 0x56F3AE : 0xFF679A;
            case 4 -> friendly ? ally : enemy;
            default -> friendly ? 0x62C7FF : 0xFF7068;
        };
        return 0xFF000000 | rgb;
    }

    public static int side(int side) {
        var data = ClientDataHolder.get();
        int mode = Option.MAP_PALETTE.value();
        boolean friendly = mode == 0 || data == null ? side == 1 : data.factionId() == side;
        return color(mode, friendly, Option.MAP_ALLY.value(), Option.MAP_ENEMY.value());
    }

    public static int intent(int kind, int fallback) {
        if (!Option.MAP_PALETTE.on()) return fallback;
        return switch (kind) {
            case 0, 1, 4, 5, 10 -> color(Option.MAP_PALETTE.value(), false, Option.MAP_ALLY.value(), Option.MAP_ENEMY.value());
            case 6 -> 0xFFFFE1A4;
            default -> color(Option.MAP_PALETTE.value(), true, Option.MAP_ALLY.value(), Option.MAP_ENEMY.value());
        };
    }
}
