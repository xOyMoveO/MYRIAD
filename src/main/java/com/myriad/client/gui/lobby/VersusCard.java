package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.Faction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** First second of the existing server clock. Never opens a screen or adds client waiting time. */
public final class VersusCard {
    private VersusCard() {}

    /** Keep the real chunk map and progress below the locked lineup. */
    public static boolean terrain(GuiGraphicsExtractor g, int w, int h) {
        var state = LobbyClient.snapshot();
        int shop = com.myriad.network.payload.MatchScenePayload.shopTicks(6) / 20;
        if (state == null || !state.participant() || !state.queuedMatch() || !"3v3".equals(state.arena())
                || !state.picker().isEmpty() || state.preparationSeconds() <= shop || state.seats().size() != 6
                || state.seats().stream().anyMatch(s -> CharacterType.byId(s.role()) == null)) return false;
        for (var side : Faction.values())
            if (state.seats().stream().filter(s -> side.getName().equals(s.faction())).count() != 3) return false;
        int gap = Math.max(16, w / 24);
        int card = Math.min((w - gap - 16) / 6, h / 5);
        int top = h / 4 - card / 2;
        for (var side : Faction.values()) {
            int x = side == Faction.GUARDIAN ? w / 2 - gap / 2 - 3 * card : w / 2 + gap / 2;
            for (var seat : state.seats()) {
                if (!side.getName().equals(seat.faction())) continue;
                var hero = CharacterType.byId(seat.role());
                g.fillGradient(x + 1, top, x + card - 1, top + card + 12, 0xEF12253C, 0xF0071120);
                g.fill(x + 1, top, x + card - 1, top + 2, side.argb());
                CharacterPortrait.draw(g, hero, x + 3, top + 4, card - 6, 1);
                Astral.label(g, Component.translatable(hero.nameKey()), x + card / 2, top + card + 5,
                        card - 3, 1, Astral.WHITE);
                x += card;
            }
        }
        g.centeredText(Minecraft.getInstance().font, "VS", w / 2, h / 4 - 4, Astral.GOLD);
        return true;
    }

    public static void draw(GuiGraphicsExtractor g, int width, int height) {
        var state = LobbyClient.snapshot();
        if (state == null || state.seats().isEmpty()) return;
        var font = Minecraft.getInstance().font;
        int mid = height / 2;
        HeroStage.background(g, "starfield", width, height);
        Astral.icon(g, "gem", width / 2 - 11, mid - 11, 22);
        for (var side : Faction.values()) {
            var team = state.seats().stream().filter(s -> side.getName().equals(s.faction())).toList();
            if (team.isEmpty()) continue;
            int w = Math.min(width / team.size() - 4, height / 3), h = Math.min(mid - 22, w + 24);
            int top = side == Faction.GUARDIAN ? mid - h - 17 : mid + 17;
            int x = (width - (w + 2) * team.size()) / 2;
            for (var seat : team) {
                g.fill(x, top, x + w, top + h, side.argb());
                g.fill(x + 1, top + 1, x + w - 1, top + h - 1, 0xFF081629);
                int size = Math.min(w - 6, h - 27);
                CharacterPortrait.draw(g, CharacterType.byId(seat.role()), x + (w - size) / 2, top + 3, size, 1);
                g.centeredText(font, font.plainSubstrByWidth(seat.name(), w - 4), x + w / 2, top + h - 23, Astral.WHITE);
                String role = seat.ai() ? seat.aiTag() : Component.translatable("character.myriad." + seat.role()).getString();
                g.centeredText(font, font.plainSubstrByWidth(role, w - 4), x + w / 2, top + h - 12, Astral.GOLD);
                x += w + 2;
            }
        }
        g.centeredText(font, HeroArchiveScreen.label(state.arena()), width / 4, mid - 4, Astral.GOLD);
        g.centeredText(font, state.arena(), width * 3 / 4, mid - 4, Astral.GOLD);
    }
}
