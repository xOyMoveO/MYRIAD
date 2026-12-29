package com.myriad.client.audio;

import com.myriad.client.gui.MatchResultsScreen;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.DraftScreen;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Shape at the current GUI scale. Captions remain readable when any sound channel is muted. */
final class AudioCaption {
    private AudioCaption() {}

    static void draw(GuiGraphicsExtractor gui, String key, boolean warning) {
        if (key == null || !Astral.enabled() || !Option.AUDIO_CAPTIONS.on() && !(warning && Option.SOUND_HINTS.on())) return;
        Minecraft client = Minecraft.getInstance();
        var font = client.font;
        var screen = client.gui.screen();
        int maxWidth = Math.min(330, screen instanceof DraftScreen draft
                ? draft.captionWidth() : gui.guiWidth() - 32);
        if (maxWidth < 24 || gui.guiHeight() < 56) return;
        String bounded = AudioPolicy.caption(Component.translatable(key).getString());
        var lines = font.split(Component.literal(bounded), maxWidth);
        int count = Math.min(2, lines.size());
        if (count == 0) return;
        int width = 0;
        for (int i = 0; i < count; i++) width = Math.max(width, font.width(lines.get(i)));
        int center = gui.guiWidth() / 2;
        int left = center - width / 2 - 9;
        int right = center + (width + 1) / 2 + 9;
        int line = font.lineHeight + 2;
        int y = switch (screen) {
            case DraftScreen draft -> draft.captionBottom();
            case MatchResultsScreen results -> results.captionBottom();
            case null -> gui.guiHeight() * 2 / 3;
            default -> gui.guiHeight() - 32;
        };
        int top = y - line * count - 5;
        gui.nextStratum();
        gui.fill(left, top, right, y + 3, 0xe2091527);
        gui.fill(left, top, left + 2, y + 3, warning ? Astral.RED : Astral.JADE);
        for (int i = 0; i < count; i++) {
            var text = lines.get(i);
            gui.text(font, text, center - font.width(text) / 2, top + 5 + i * line, Astral.WHITE);
        }
    }
}
