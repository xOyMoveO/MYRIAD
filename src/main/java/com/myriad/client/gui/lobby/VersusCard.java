package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.Faction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** A presentation of locked picks on the existing server clock. Never opens a screen or adds client waiting time. */
public final class VersusCard {
    private VersusCard() {}

    public static boolean sixLocked() {
        var state = LobbyClient.snapshot();
        if (state == null || !state.participant() || !state.queuedMatch() || !"3v3".equals(state.arena())
                || !state.picker().isEmpty() || state.seats().size() != 6
                || state.seats().stream().anyMatch(s -> CharacterType.byId(s.role()) == null)) return false;
        for (var side : Faction.values())
            if (state.seats().stream().filter(s -> side.getName().equals(s.faction())).count() != 3) return false;
        return true;
    }

    public static void lineup(GuiGraphicsExtractor g, int w, int h) {
        var state = LobbyClient.snapshot();
        int gap = Math.max(22, w / 16);
        int card = Math.min((w - gap - 16) / 6, h / 4);
        int top = h * 2 / 5 - card / 2;
        int line = Math.max(12, card / 5);
        float scale = Math.clamp(card / 60f, 1, 3);
        for (var side : Faction.values()) {
            int x = side == Faction.GUARDIAN ? w / 2 - gap / 2 - 3 * card : w / 2 + gap / 2;
            g.fillGradient(x + 1, top - 2 * line, x + 3 * card - 1, top, 0x5004101C, 0xEA04101C);
            Astral.label(g, side.displayName(), x + 3 * card / 2, top - line, 3 * card, scale, side.argb());
            for (var seat : state.seats()) {
                if (!side.getName().equals(seat.faction())) continue;
                var hero = CharacterType.byId(seat.role());
                g.fillGradient(x + 1, top, x + card - 1, top + card + line, 0xEF12253C, 0xF0071120);
                g.fill(x + 1, top, x + card - 1, top + 2, side.argb());
                CharacterPortrait.draw(g, hero, x + 3, top + 4, card - 6, 1);
                Astral.label(g, Component.translatable("myriad.lineup." + hero.getId()), x + card / 2, top + card + line / 2 - 1,
                        card - 4, scale, Astral.WHITE);
                x += card;
            }
        }
        Astral.label(g, Component.literal("VS"), w / 2, top + card / 2, gap - 4, scale, Astral.GOLD);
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
                SeatMarks.name(g,Component.literal(SeatMarks.display(seat.name())),x+w/2,top+h-19,w-4,1,
                        seat.ai()?SeatMarks.BOT:null);
                String role = seat.ai() ? RoomScreen.aiLabel(seat.aiTag()).getString() : Component.translatable("character.myriad." + seat.role()).getString();
                g.centeredText(font, font.plainSubstrByWidth(role, w - 4), x + w / 2, top + h - 12, Astral.GOLD);
                x += w + 2;
            }
        }
        g.centeredText(font, HeroArchiveScreen.label(state.arena()), width / 4, mid - 4, Astral.GOLD);
        g.centeredText(font, state.arena(), width * 3 / 4, mid - 4, Astral.GOLD);
    }
}
