package com.myriad.client.gui;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.hud.HudGeometry.Box;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudPreview.Scene;
import com.myriad.client.overlay.CharacterPortrait;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Synthetic examples only. Never invoke a live HUD renderer, combat snapshot, statistic or network operation. */
final class HudSamples {
    private final CharacterType hero;
    private final Identifier[] icons = new Identifier[5];

    HudSamples(CharacterType hero) {
        this.hero = hero;
        int[] nodes = {0, 2, 3, 4, 6};
        for (int i = 0; i < nodes.length; i++) {
            var ability = FirstGroupSkills.node(hero.getId(), nodes[i]);
            if (ability == null) continue;
            var sprite = Identifier.fromNamespaceAndPath("myriad", "skill_icons/generated/" + hero.getId() + "/" + ability.getId());
            if (Minecraft.getInstance().getResourceManager().getResource(sprite.withPath(
                    "textures/gui/sprites/" + sprite.getPath() + ".png")).isPresent()) icons[i] = sprite;
        }
    }

    private static void bar(GuiGraphicsExtractor g, int x, int y, int w, double amount, int color) {
        progress(g, x, y, w, 5, amount, color);
    }

    void draw(GuiGraphicsExtractor g, Font f, Element e, Box b, Scene scene) {
        if (b.w() <= 0 || b.h() <= 0) return;
        g.pose().pushMatrix().translate(b.x(), b.y()).scale(b.scale());
        int w = Math.round(b.w() / b.scale()), h = Math.round(b.h() / b.scale());
        int cx = w / 2, cy = h / 2;
        boolean fight = scene == Scene.FIGHT;
        boolean low = scene == Scene.LOW;
        var name = Component.translatable(hero.nameKey());
        if (e != Element.FEEDBACK && e != Element.FLOATERS && e != Element.PROMPTS)
            g.fillGradient(0, 0, w, h, 0xf116354b, 0xf208172b);
        switch (e) {
            case COMBAT -> {
                int y = h - 54;
                CharacterPortrait.draw(g, hero, 3, y + 2, 44, 1);
                int start = 51, step = (w - start - 3) / 5;
                for (int i = 0; i < 5; i++) {
                    int size = Math.min(step - 2, 29), x = start + step * i + (step - size) / 2;
                    if (icons[i] == null) g.centeredText(f, skillCap(i - 1), x + size / 2, y + 7, GOLD);
                    else g.blitSprite(RenderPipelines.GUI_TEXTURED, icons[i], x, y, size, size);
                    g.outline(x, y, size, size, i == 4 ? GOLD : EDGE);
                    if ((scene == Scene.COOLDOWN || fight) && i % 2 == 1) {
                        g.fill(x, y, x + size, y + size, 0xb8081423);
                        g.centeredText(f, i == 1 ? "4.5" : "9", x + size / 2, y + size / 2 - 4, TEXT);
                    }
                }
                bar(g, start, y + 33, w - start - 5, low ? .13 : .8, low ? DANGER : JADE);
                bar(g, start, y + 40, w - start - 5, .56, 0xff89c9ff);
                if (low) g.text(f, "! 13%", 6, y + 35, DANGER);
                if (scene == Scene.STATUS || fight) g.centeredText(f, HudEditorScreen.t("changes"), cx, 1, GOLD);
            }
            case TEAM -> {
                for (int i = 0; i < (fight ? 4 : 2); i++) {
                    int y = i * 31;
                    g.outline(1, y + 1, 25, 25, EDGE);
                    g.centeredText(f, "0" + (1 + i), 13, y + 9, GOLD);
                    bar(g, 31, y + 6, w - 38, .84 - .2 * i, JADE);
                    bar(g, 31, y + 15, w - 38, .45 + .08 * i, 0xff89c9ff);
                }
            }
            case BELT -> {
                for (int i = 0; i < 3; i++) {
                    int x = 2 + i * w / 3;
                    g.outline(x, 2, w / 3 - 4, h - 4, EDGE);
                    g.centeredText(f, String.valueOf(i + 1), x + w / 6 - 2, cy - 4, GOLD);
                }
            }
            case MINIMAP -> {
                for (int i = 5; i < w - 6; i++) g.fill(i, h - i - 1, i + 1, h - i + 2, RULE);
                for (int i = 1; i <= 5; i++) {
                    int x = w * i / 6;
                    g.fill(x - 3, h - x - 3, x + 3, h - x + 3, i < 3 ? JADE : i > 3 ? DANGER : GOLD);
                }
                g.outline(4, 4, w - 8, h - 8, RULE);
            }
            case TAB -> {
                int n = fight ? 5 : 3;
                for (int i = 0; i < n; i++) {
                    int y = 12 + i * (h - 20) / n;
                    g.fill(6, y, cx - 3, y + 14, 0xb0216972);
                    g.fill(cx + 3, y, w - 6, y + 14, 0xb0794451);
                    g.centeredText(f, "0" + (i + 1) + "     2 / 1 / 3", cx / 2, y + 3, TEXT);
                    g.centeredText(f, "0" + (i + 1) + "     1 / 2 / 3", cx + cx / 2, y + 3, TEXT);
                }
            }
            case PROMPTS -> {
                g.centeredText(f, ClientOptionsScreen.text("recall"), cx, cy + 6, TEXT);
                bar(g, 12, cy + 18, w - 24, .64, JADE);
            }
            case INFO -> g.centeredText(f, "03   /   02     06:12", cx, cy - 4, GOLD);
            case DPS -> g.text(f, Component.translatable("hud.myriad.dps", 328), 5, 3, GOLD);
            case FEEDBACK -> {
                for (int i = 3; i < 9; i++) for (int sign : new int[]{-1, 1}) {
                    int x = cx + i * sign;
                    g.fill(x, cy + i, x + 1, cy + i + 1, TEXT);
                    g.fill(x, cy - i, x + 1, cy - i + 1, TEXT);
                }
            }
            case FLOATERS -> {
                g.text(f, "−186", cx - 32, cy - 10, DANGER);
                g.text(f, "+75", cx + 4, cy + 3, JADE);
            }
            case WORLD_BARS, TARGET, OBJECTIVE -> {
                text(g, e == Element.OBJECTIVE ? ClientOptionsScreen.text("objective") : name, 6, 4, w - 12, TEXT);
                bar(g, 6, 17, w - 12, low ? .13 : .78, e == Element.OBJECTIVE ? JADE : DANGER);
            }
            case BUFFS, COMBAT_STATS -> {
                text(g, HudEditorScreen.label(e), 5, 4, w - 10, GOLD);
                g.text(f, e == Element.BUFFS ? "+15%   00:08" : "+68     +220", 6, 20, JADE);
                g.text(f, e == Element.BUFFS ? "−20%   00:03" : "−342   −120", 6, 36, DANGER);
            }
            case KILL_FEED -> {
                for (int i = 0; i < (h > 64 ? 3 : 2); i++) {
                    int y = 3 + 23 * i;
                    CharacterPortrait.draw(g, hero, 4, y, 19, 1);
                    g.text(f, "0" + (i + 1) + "   >   0" + (i + 4), 29, y + 4, i == 1 ? DANGER : JADE);
                }
            }
            case ANNOUNCEMENTS -> g.centeredText(f, Component.translatable("hud.myriad.tower_warning"), cx, cy - 4, GOLD);
        }
        g.pose().popMatrix();
    }
}
