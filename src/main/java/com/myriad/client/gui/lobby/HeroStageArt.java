package com.myriad.client.gui.lobby;

import static com.myriad.client.gui.lobby.HeroStage.ease;

import com.myriad.character.CharacterType;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.EnumMap;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Portrait accents, drawn behind the preview, never in a level. Each pose specifies the turn and nod
 * in degrees, the fraction of the native arm arc (negative for the free hand) and the beat at which
 * shoulder, hand and emblem arrive together. Strokes are local to one side of the portrait.
 */
enum HeroStageArt {
    LIGHTNING(CharacterType.TIANXING, 0x57CFFF, 0xEFFAFF, 23, 8, .058f, .27f,
            ink(5,-15,-5,0), ink(-5,0,4,-2), ink(4,-2,-4,15),
            fine(5,-15,0,-3), fine(4,-2,-4,15), fine(-1,-7,-8,-9)),
    FROST(CharacterType.HANZE, 0x79C5FF, 0xDAF8FF, -12, -5, -.06f, .48f,
            ink(0,-13,0,13), ink(-10,-6,10,6), ink(-10,6,10,-6),
            fine(-4,-10,0,-6), fine(4,-10,0,-6), fine(-4,10,0,6), fine(4,10,0,6)),
    VINE(CharacterType.QINGLUO, 0x83DFA0, 0xFFF3A9, 12, 12, -.052f, .46f,
            fine(1,14,-3,4), fine(-3,4,2,-6), ink(-3,4,-9,0), ink(-9,0,-9,-5),
            ink(0,-1,7,-4), ink(7,-4,9,-9), ink(2,-6,0,-12), fine(0,-12,3,-15)),
    BRUSH(CharacterType.XUANCHEN, 0xCFDBD8, 0xDB6752, -19, 15, .038f, .43f,
            ink(-9,-6,7,-9), ink(3,-13,-2,2), ink(-2,2,-8,8),
            ink(-1,0,3,4), ink(3,4,10,5), fine(0,10,5,10), fine(0,13,5,13)),
    EMBERS(CharacterType.FENJUE, 0xFF7346, 0xFFE090, 16, 11, -.068f, .39f,
            ink(0,13,-7,6), ink(-7,6,-6,-3), ink(0,13,7,5), ink(7,5,5,-6),
            ink(5,-6,0,-14), fine(0,8,-2,2), fine(-2,2,1,-5)),
    DAGGERS(CharacterType.YINGXIAO, 0xAA80FA, 0xE4D5FF, -25, 13, .049f, .23f,
            ink(-9,-9,6,7), ink(-4,-13,9,2), fine(-9,-9,-3,2),
            fine(-3,2,6,7), fine(-1,6,5,0), fine(5,7,8,12)),
    FEATHER(CharacterType.SULAN, 0x74E7D1, 0xFCF4CC, -23, -8, .054f, .35f,
            fine(-7,14,7,-14), ink(7,-14,0,-10), ink(0,-10,-4,-5),
            ink(6,-7,1,2), ink(-7,0,-4,6), ink(-4,6,3,3)),
    JADE_BLADE(CharacterType.LINGYUAN, 0x7EE9CD, 0xE7FFF9, 18, -9, -.074f, .37f,
            ink(-2,4,-2,-8), ink(2,4,2,-8), fine(-2,-8,0,-14),
            fine(2,-8,0,-14), fine(-6,5,6,5), ink(0,5,0,13)),
    PENNANT(CharacterType.CHIXIAO, 0xFC6753, 0xFBC761, -15, 9, -.08f, .42f,
            ink(-5,14,-5,-14), ink(-5,-9,8,-11), ink(-5,2,7,0),
            fine(-5,-6,4,-7), fine(-5,-2,2,-3), fine(8,-11,5,-6)),
    BELL(CharacterType.YUNSHENG, 0x9DECD4, 0xFFDE93, 10, 8, .062f, .4f,
            ink(-6,-6,0,-10), ink(0,-10,6,-6), ink(-6,-6,-8,4), ink(6,-6,8,4),
            fine(-9,5,9,5), fine(0,5,0,11), ink(-2,11,2,11)),
    CLOCK(CharacterType.KEHENG, 0x58E3C8, 0xFAD276, -14, -6, .044f, .31f,
            ink(-7,-11,7,-11), ink(-7,11,7,11), fine(-6,-10,6,10),
            fine(6,-10,-6,10), ink(-4,7,4,7), fine(-2,-7,2,-7)),
    ECLIPSE(CharacterType.SHUO, 0x7EBFFF, 0xFFE5A3, -27, 17, -.042f, .51f,
            ink(5,-11,-4,-7), ink(-4,-7,-7,0), ink(-7,0,-4,7), ink(-4,7,5,11),
            fine(1,-8,-2,0), fine(-2,0,2,8), fine(2,3,10,-4)),
    PISTON(CharacterType.RIVET, 0x63E6EF, 0xFFB65A, 14, 14, -.063f, .49f,
            ink(-6,-12,6,-12), ink(0,-11,0,-4), fine(-6,-4,6,-4),
            fine(-6,-4,-6,8), fine(6,-4,6,8), ink(-6,9,6,9), ink(-3,2,3,2)),
    FLETCHING(CharacterType.LUOXIA, 0xFF836A, 0xFFDA86, 21, -6, -.056f, .41f,
            fine(-5,14,5,-14), fine(5,-14,-1,-10), fine(5,-14,7,-7),
            ink(-2,6,-5,0), ink(-2,6,5,3), ink(-4,11,-7,5), ink(-4,11,3,8)),
    TIDE(CharacterType.CENDU, 0x64D6EC, 0xF2E2B8, -20, 7, -.065f, .45f,
            ink(-11,6,-4,1), ink(-4,1,0,-7), ink(0,-7,7,-8), ink(7,-8,10,-3),
            fine(10,-3,6,-1), fine(-6,10,1,6), fine(1,6,9,7)),
    RIFT(CharacterType.JIE, 0xB596FF, 0xF1CCFF, 25, 5, -.049f, .32f,
            ink(0,-14,-8,0), ink(-8,0,-2,9), ink(0,14,8,0), ink(8,0,2,-9),
            fine(3,-8,-3,8), fine(-1,-2,1,2)),
    ORBIT(CharacterType.QINUO, 0x68DFFF, 0xFDC064, 13, -9, -.072f, .29f,
            ink(-10,-6,0,-11), ink(0,-11,10,-6), ink(-10,6,0,11), ink(0,11,10,6),
            fine(-10,-6,-10,-1), fine(10,6,10,1), fine(-4,0,4,0), fine(0,-4,0,4)),
    PRISM(CharacterType.YIKE, 0x62DEFF, 0xFF83C3, -17, 6, -.064f, .34f,
            ink(-9,8,0,-11), ink(0,-11,9,8), ink(-9,8,9,8),
            fine(-11,2,-1,-2), fine(-1,-2,11,-2), fine(-1,-2,11,4)),
    WINGS(CharacterType.YINZHE, 0xC77BF4, 0x5CE5A7, 19, 9, -.058f, .44f,
            ink(0,1,-8,-8), ink(-8,-8,-9,0), ink(-9,0,0,6),
            ink(0,1,8,-8), ink(8,-8,9,0), ink(9,0,0,6), fine(0,-5,0,10)),
    THREADS(CharacterType.HUZUO, 0xFA686A, 0xFFE3A2, -22, -11, .071f, .3f,
            ink(-8,-9,8,6), ink(-8,6,8,-9), fine(-8,-9,-8,6), fine(8,-9,8,6),
            fine(0,-3,-4,13), fine(0,-3,5,11));

    private static final EnumMap<CharacterType, HeroStageArt> BY_ROLE = new EnumMap<>(CharacterType.class);
    static {
        for (var art : values()) BY_ROLE.put(art.hero, art);
    }

    static HeroStageArt forHero(CharacterType role) { return BY_ROLE.get(role); }

    final float turn, nod, lift, beat;
    private final CharacterType hero;
    private final int primary, accent;
    private final Stroke[] strokes;

    HeroStageArt(CharacterType hero, int primary, int accent, float turn, float nod, float lift, float beat,
                 Stroke... strokes) {
        this.hero = hero;
        this.primary = primary;
        this.accent = accent;
        this.turn = turn;
        this.nod = nod;
        this.lift = lift;
        this.beat = beat;
        this.strokes = strokes;
    }

    private static Stroke ink(int x, int y, int u, int v) { return stroke(x, y, u, v, false); }
    private static Stroke fine(int x, int y, int u, int v) { return stroke(x, y, u, v, true); }
    private static Stroke stroke(int x, int y, int u, int v, boolean fine) {
        return new Stroke((x + u) * .5f, (y + v) * .5f, (float) Math.atan2(v - y, u - x),
                (float) Math.hypot(u - x, v - y) * .5f + .45f, fine);
    }

    private record Stroke(float x, float y, float angle, float halfLength, boolean fine) {
        void draw(GuiGraphicsExtractor g, int side, int primary, int accent) {
            var pose = g.pose();
            pose.pushMatrix().translate(side * x, y).rotate(side == 1 ? angle : (float) Math.PI - angle)
                    .scale(halfLength, fine ? .75f : 1.42f);
            g.fill(-1, -1, 1, 1, fine ? accent : primary);
            pose.popMatrix();
        }
    }

    void draw(GuiGraphicsExtractor g, int x, int y, int w, int h, float p, boolean photo, boolean mvp) {
        int density = Option.UI_PARTICLES.value();
        if (density == 0 || w < 48 || h < 46) return;
        boolean limit = Option.FLASH_LIMIT.on();
        float rise = ease(p, 0, beat), fade = ease(p, .61f, 1);
        int alpha = Math.round((limit ? 96 : 195) * rise * (1 - fade));
        if (alpha < 4) return;
        int base = alpha << 24 | primary, light = alpha << 24 | accent;
        float unit = Math.min(w / 164f, h / 135f);
        int sparks = photo || limit ? 0 : (1 + Option.UI_QUALITY.value()) * density / 100;
        g.enableScissor(x, y, x + w, y + h);
        var pose = g.pose();
        for (int side = -1; side <= 1; side += 2) {
            float dx = side * (44 + 10 * rise + 5 * fade);
            float dy = side * 6 + 10 * (1 - rise) - 6 * fade;
            pose.pushMatrix().translate(x + w * .5f + dx * unit, y + h * .5f + dy * unit).scale(unit, unit);
            if (photo) {
                // Five seats can be visible together. Two small glints per seat are enough.
                pose.rotate((float) Math.PI / 4);
                g.fill(-3, -3, 3, 3, base);
                g.fill(-1, -1, 1, 1, light);
            } else {
                pose.rotate(side * .48f * (1 - rise));
                for (var stroke : strokes) stroke.draw(g, side, base, light);
                if (mvp) {
                    int gold = alpha << 24 | 0xF5CD81;
                    g.fill(-1, -28, 1, -19, gold);
                    g.fill(-1, 19, 1, 28, gold);
                }
                for (int i = 0; i < sparks; i++) {
                    int sx = side * (14 + i % 2 * 5);
                    int sy = Math.round(17 - 27 * p - i * 6);
                    g.fill(sx - 1, sy - 1, sx + 1, sy + 1, i % 2 == 0 ? light : base);
                }
            }
            pose.popMatrix();
        }
        g.disableScissor();
    }
}
