package com.myriad.client.hud;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.VersusCard;
import com.myriad.client.state.MatchScene;
import com.myriad.network.payload.MatchScenePayload.Stage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Full-screen matte, star rail and crystal fragments. All tracks use the same server sample. */
public final class MatchSceneOverlay {
    private MatchSceneOverlay() {}

    public static void signal(GuiGraphicsExtractor g, float partial) {
        if (MatchScene.stage() != Stage.LIVE) return;
        int w = g.guiWidth(), h = g.guiHeight();
        float a = Math.clamp((36 - MatchScene.elapsed(partial)) / 12, 0, 1);
        if (a <= .05f) return;
        int x = w / 2, y = h / 4, half = Math.min(w / 3, Math.max(58, h / 4));
        g.fillGradient(x - half, y - 15, x + half, y + 15, tint(0x29193852, a), tint(0xd407172d, a));
        g.fill(x - half, y + 15, x + half, y + 16, tint(Astral.JADE, a));
        Astral.label(g, Astral.heading(Astral.text("scene.live")), x, y, half * 2 - 6, 1.8f, tint(Astral.WHITE, a));
    }

    public static void cinematic(GuiGraphicsExtractor g, float partial) {
        int w = g.guiWidth(), h = g.guiHeight();
        float t = MatchScene.elapsed(partial) / 20f;
        boolean opening = MatchScene.stage() == Stage.OPENING;
        boolean lineup = opening && "3v3".equals(MatchScene.arena()) && VersusCard.sixLocked();
        if (!lineup && opening && t < 1 && com.myriad.client.LobbyClient.snapshot() != null
                && !com.myriad.client.LobbyClient.snapshot().seats().isEmpty()) {
            VersusCard.draw(g, w, h);
            return;
        }
        if (lineup || MatchScene.needsBackdrop()) Astral.scene(g, "starfield", w, h);
        int band = Math.max(18, h / 13);
        g.fillGradient(0, 0, w, band * 3, 0xd4040b1b, 0x00040b1b);
        g.fillGradient(0, h - band * 3, w, h, 0x00040b1b, 0xe5040b1b);
        int accent = MatchScene.stage() == Stage.DEFEAT ? 0xffbec8d7 : Astral.GOLD;
        if (opening) {
            var map = Component.translatable("arena.myriad." + MatchScene.arena());
            if (lineup || MatchScene.needsBackdrop()) {
                if (lineup) VersusCard.lineup(g, w, h);
                else {
                    int size = Math.min(w, h) / 3;
                    Astral.image(g, "sigil", (w - size) / 2, h * 2 / 5 - size / 2, size, size);
                }
                Astral.label(g, Astral.heading(map), w / 2, h * 2 / 3, w - 16,
                        Math.clamp(h / 150f, 1.5f, 3.2f), accent);
                Astral.label(g, Astral.body(Component.literal(com.myriad.client.ClientDataHolder.factionName())),
                        w / 2, h * 2 / 3 + Math.max(17, h / 13), w - 16, Math.clamp(h / 250f, 1, 2), Astral.JADE);
            } else {
                Astral.label(g, Astral.heading(map), w / 2, band / 2, w - 16,
                        Math.clamp(band / 15f, 1, 2.5f), accent);
            }
        } else {
            ending(g, w, h, t);
        }
        int half = Math.min(w / 3, Math.max(60, h / 4)), y = h - band;
        g.fill(w / 2 - half, y, w / 2 + half, y + 1, 0x884a5b72);
        g.fill(w / 2 - half, y, w / 2 - half + Math.round(2 * half * (t / 5)), y + 1, accent);
        var hint = Astral.text(opening ? "scene.prepare" : "scene.lobby", Math.max(1, Math.ceilDiv(MatchScene.remainingTicks(), 20)));
        Astral.label(g, Astral.body(hint), w / 2, h - band / 2, w - 10, Math.clamp(band / 20f, 1, 1.7f), Astral.WHITE);
    }

    private static void ending(GuiGraphicsExtractor g, int w, int h, float t) {
        int x = w / 2, y = h / 2;
        boolean victory = MatchScene.stage() == Stage.VICTORY;
        boolean draw = MatchScene.stage() == Stage.DRAW;
        boolean motion = Astral.motion();
        int accent = draw ? 0xffd3e6fa : victory ? Astral.GOLD : 0xffc4ccde;
        int light = victory ? Astral.JADE : 0xff96adcf;
        float release = motion ? Math.clamp(t - 3, 0, 1) : 1;
        int r = Math.min(w, h) / 4;
        g.fill(0, 0, w, h, tint(0xc2041025, .16f + .67f * release));
        if (motion && release < 1) {
            int size = Math.round(r * (1.17f - .74f * release));
            Astral.image(g, "sigil", x - size / 2, y - size / 2, size, size);
        }
        if (motion && !draw && MatchScene.hasCrystal()) {
            // Initial pressure wave, branching cracks and the final outward break.
            if (t < .5f) ring(g, x, y, r * (.25f + 1.5f * t), tint(light, 1 - 2 * t), 0);
            float crack = Math.clamp((t - .45f) / 1.55f, 0, 1);
            for (int i = 0; i < 9 && t > .45f && t < 4; i++) {
                float angle = i * .698132f + (i % 3) * .12f;
                float scale = r * (.65f + (i % 4) * .13f) * crack;
                var pose = g.pose();
                pose.pushMatrix().translate(x, y).rotate(angle).translate(0, -r * release);
                int ink = tint(light, (.36f + .46f * Math.clamp(t - 2, 0, 1)) * (1 - release));
                for (int part = 0; part < 4; part++) {
                    int span = Math.round(scale / 4);
                    pose.rotate(((part + i) % 2 == 0 ? 1 : -1) * (.22f + part * .08f));
                    g.fill(0, -span, t > 2 ? 2 : 1, 0, ink);
                    pose.translate(0, -span);
                }
                pose.popMatrix();
            }
        }
        if (motion) {
            for (int i = 0; i < 36; i++) {
                float life = (t * .55f + i * .618034f) % 1;
                double a = i * 2.39996 + .18 * t;
                float d = r * (.35f + (victory ? 1 - life : life) * 1.85f);
                int px = x + (int) (Math.cos(a) * d * 1.4);
                int py = y + (int) (Math.sin(a) * d + (draw ? 0 : victory ? -1 : 1) * life * r * .47);
                int size = 1 + i % 3;
                g.pose().pushMatrix().translate(px, py).rotate((float)a);
                g.fill(-1, -size, 1, size, tint(i % 3 == 0 ? accent : light, (float)Math.sin(Math.PI * life)));
                g.pose().popMatrix();
            }
        }
        if (release <= 0) return;
        ring(g, x, y, r * (.78f + release * .12f), tint(accent, .72f * release), motion ? .08f * t : 0);
        ring(g, x, y, r * .96f, tint(light, .40f * release), motion ? -.16f * t : 0);
        float alpha = Math.clamp((release - .38f) / .62f, 0, 1);
        if (alpha < .08f) return;
        int span = Math.min(w / 3, r * 2);
        g.fill(x - span, y + r / 3, x + span, y + r / 3 + 1, tint(accent, alpha));
        Component result = Astral.text(draw ? "scene.draw" : victory ? "scene.victory" : "scene.defeat");
        Astral.label(g, Astral.heading(result), x, y - 2, span * 2 - 12, Math.max(2, r / 20f), tint(accent, alpha));
    }

    private static void ring(GuiGraphicsExtractor g, int x, int y, float r, int color, float angle) {
        var pose = g.pose();
        for (int i = 0; i < 48; i++) {
            int size = i % 6 == 0 ? 6 : i % 2 == 0 ? 3 : 1;
            pose.pushMatrix().translate(x, y).rotate(angle + i * .1308997f).translate(0, -r);
            g.fill(-1, -size, 1, size, color);
            pose.popMatrix();
        }
    }

    private static int tint(int color, float alpha) {
        return (Math.round((color >>> 24) * alpha) << 24) | (color & 0xffffff);
    }
}
