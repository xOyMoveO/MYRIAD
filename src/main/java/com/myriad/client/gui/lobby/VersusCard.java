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
