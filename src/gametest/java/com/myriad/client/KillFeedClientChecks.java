package com.myriad.client;

import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.overlay.KillAnnouncementOverlay;
import com.myriad.client.state.KillFeed;
import com.myriad.game.signal.MatchMessages;
import com.myriad.network.payload.KillAnnouncementPayload;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.network.chat.Component;

final class KillFeedClientChecks {
    private static final UUID ROUND = UUID.randomUUID(), A = UUID.randomUUID(), B = UUID.randomUUID(), C = UUID.randomUUID();

    private static KillAnnouncementPayload kill(int seq, UUID killer, UUID victim, int count) {
        return new KillAnnouncementPayload(ROUND, seq, seq == 1 ? KillAnnouncementPayload.FIRST : 0, killer, "Aster", 1, victim, "Echo", count);
    }

    static void verify(ClientAssertions h) {
        var feed = new KillFeed();
        var callbacks = new ArrayList<KillAnnouncementPayload>();
        var first = kill(1, A, B, 1);
        feed.begin(ROUND, 0);
        feed.receive(first, A, 0, 3, true, callbacks::add);
        feed.receive(first, A, 1, 3, true, callbacks::add);
        h.assertTrue(callbacks.size() == 1 && feed.size() == 1 && feed.focus().kill().equals(first),
                "Same tick duplicate is ignored before the shared Cendu and Rivet callback");
        feed.interrupt(10);
        h.assertTrue(feed.poll(100, true) == null && feed.size() == 1, "Tower interrupts first blood but leaves the row");
        feed.receive(kill(2, B, A, 1), A, 12, 3, true, callbacks::add);
        h.assertTrue(feed.size() == 2 && feed.row(0).involved() && feed.focus().kill().equals(first)
                && feed.poll(1100, true) == null, "No deferred sound from a counterkill during a warning");
        feed.receive(kill(3, B, A, 2), A, 1700, 3, true, callbacks::add);
        feed.receive(kill(4, C, A, 1), A, 1720, 3, true, callbacks::add);
        var triple = kill(5, B, A, 3);
        feed.receive(triple, A, 1760, 3, true, callbacks::add);
        h.assertTrue(feed.size() == 3 && feed.row(1).upgrade() && feed.row(1).kill().equals(triple),
                "Upgrade the same killer in place");
        feed.receive(kill(6, A, B, 1), A, 1780, 3, true, callbacks::add);
        h.assertTrue(feed.size() == 3 && feed.row(2).kill().equals(triple) && feed.focus().kill().equals(triple),
                "Retain the triple across a trade");
        h.assertTrue(feed.poll(1799, true) == null && feed.poll(1800, true).kill().equals(triple),
                "The best event plays at the first 100ms deadline");
        feed.receive(kill(7, A, C, 3), A, 1810, 3, true, callbacks::add);
        h.assertTrue(feed.poll(1910, true) == null, "Even an own equal-tier kill cannot stack during cooldown");
        feed.receive(kill(8, A, C, 4), A, 1930, 3, true, callbacks::add);
        h.assertTrue(feed.poll(2030, true).kill().multiKill() == 4, "A higher tier replaces the playing sound");
        feed.receive(kill(9, B, C, 2), A, 2780, 3, true, callbacks::add);
        feed.receive(kill(10, A, C, 2), A, 2800, 3, true, callbacks::add);
        h.assertTrue(feed.poll(2880, true).ownKill(), "A tie prefers the viewer once the 750ms interval ends");
        feed.receive(kill(11, A, C, 5), A, 2920, 3, true, callbacks::add);
        h.assertTrue(feed.poll(3921, true) == null, "Drop unplayed sounds older than a second");
        feed.expire(4520, 2);
        h.assertTrue(feed.focus() == null && feed.size() == 2, "1.6s highlight and compact capacity");
        feed.expire(6920, 2);
        h.assertTrue(feed.size() == 0, "Each row expires four seconds after the last upgrade");
        feed.receive(kill(12, A, C, 1), A, 7000, 0, false, callbacks::add);
        h.assertTrue(callbacks.size() == 12 && feed.size() == 0 && feed.poll(7100, true) == null,
                "Disabling both preferences still forwards the character action once");
        feed.receive(kill(13, B, C, 1), A, 7200, 0, true, callbacks::add);
        h.assertTrue(feed.size() == 0 && feed.poll(7300, true) != null, "Audio-only mode");
        feed.receive(kill(14, B, C, 2), A, 7400, 1, false, callbacks::add);
        h.assertTrue(feed.size() == 1 && feed.focus() == null && feed.poll(7500, true) == null, "Muted single notice");
        feed.expire(9400, 1);
        h.assertTrue(feed.size() == 0, "Single notice uses the original two-second duration");
        feed.receive(kill(15, B, C, 2), A, 9500, 3, true, callbacks::add);
        feed.clearPresentation();
        feed.receive(kill(15, B, C, 2), A, 9510, 3, true, callbacks::add);
        h.assertTrue(feed.size() == 0 && feed.poll(9700, true) == null, "A world switch clears output but keeps the cursor");
        feed.clear();
        feed.begin(ROUND, 16);
        feed.receive(kill(16, A, B, 1), A, 9800, 3, true, callbacks::add);
        feed.begin(UUID.randomUUID(), 0);
        feed.receive(kill(17, B, A, 3), A, 9900, 3, true, callbacks::add);
        h.assertTrue(callbacks.size() == 15 && feed.size() == 0, "Reconnect and remake reject stale messages");
        feed.begin(ROUND, 17);
        var shutdown = new KillAnnouncementPayload(ROUND, 18, KillAnnouncementPayload.SHUTDOWN, A, "A", 1, B, "B", 1);
        var wipe = new KillAnnouncementPayload(ROUND, 19, KillAnnouncementPayload.WIPE, C, "C", 2, A, "A", 1);
        feed.receive(shutdown, A, 10000, 3, true, callbacks::add);
        h.assertTrue(feed.focus().kill().equals(shutdown), "Preserve the authoritative shutdown flag");
        feed.receive(wipe, A, 10001, 3, true, callbacks::add);
        feed.receive(wipe, A, 10002, 3, true, callbacks::add);
        h.assertTrue(feed.focus().kill().equals(wipe) && feed.size() == 2 && callbacks.size() == 17,
                "Wipe flag takes one highlight without duplicate actions");
        h.assertTrue(feed.poll(10100, true).kill().equals(wipe) && feed.poll(10101, true) == null,
                "A wipe wins the merge window without a second sound");
        feed.receive(kill(20, A, B, 1), A, 10200, 3, true, callbacks::add);
        h.assertTrue(feed.poll(10849, true) == null && feed.poll(10850, true).kill().sequence() == 20
                && feed.poll(10851, true) == null, "a distinct follow-up plays once after cooldown");
        feed.receive(kill(21, B, C, 1), A, 10900, 3, true, callbacks::add);
        h.assertTrue(feed.poll(11000, false) == null && feed.poll(11700, true) == null,
                "muting discards the delayed announcement");
        for (String key : new String[]{"crystal_under_attack", "tower_under_attack"}) {
            var warning = MatchMessages.style(MatchMessages.Tone.WARNING, Component.translatable("message.myriad." + key));
            h.assertTrue(KillAnnouncementOverlay.buildingWarning(warning), "Styled building warning " + key);
        }
        h.assertTrue(!KillAnnouncementOverlay.buildingWarning(Component.literal("message.myriad.crystal_under_attack")),
                "A literal chat message cannot trigger priority");
        for (int[] dim : new int[][]{{320,180}, {427,240}, {640,360}, {760,430}, {960,540}, {1920,1080}}) {
            int w = dim[0], ht = dim[1];
            var map = HudGeometry.at(Element.MINIMAP, HudLayoutConfig.defaults(Element.MINIMAP), w, ht);
            var box = HudGeometry.at(Element.KILL_FEED, HudLayoutConfig.defaults(Element.KILL_FEED), w, ht);
            var team = HudGeometry.at(Element.TEAM, HudLayoutConfig.defaults(Element.TEAM), w, ht);
            var info = HudGeometry.at(Element.INFO, HudLayoutConfig.defaults(Element.INFO), w, ht);
            h.assertTrue(map.x()+map.w() == w-6 && map.y()==6 && team.x() < w/4 && info.x() < w/4
                    && team.y() >= info.y()+info.h(), "Classic team and map positions at " + w + "x" + ht);
            var placed = HudGeometry.besideMap(box, map, w, ht);
            h.assertTrue(placed.x() + placed.w() < map.x() && placed.y() + placed.h() <= ht
                    && (placed.y() + placed.h() < ht / 2 - 7 || placed.x() > w / 2 + 7),
                    "Default right map clears the feed and reticle at " + w + "x" + ht);
        }
    }
}
