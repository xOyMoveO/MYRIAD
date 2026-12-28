package com.myriad.client.gui.polish;

import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.polish.PageArt.Theme;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Optional;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.PngInfo;

/** No screen, world, preferences, pack installation or asynchronous waits required. */
public final class PageArtChecks {
    private PageArtChecks() {}

    public static void verify(ClientAssertions h) {
        h.assertTrue(Theme.values().length == 11, "Page background catalog");
        var veils = new HashSet<Integer>();
        for (var theme : Theme.values()) {
            h.assertTrue(veils.add(theme.veil) && theme.horizon >>> 24 == 255, "Distinct opaque fallback " + theme);
            h.assertTrue(theme.painting(true, "tianxing") == null, "No extra low-end texture " + theme);
            h.assertTrue(theme.painting(false, null) != PageArt.THUNDER
                    && theme.painting(false, "shuo") != PageArt.THUNDER, "Unrequested painted hero " + theme);
            boolean single = theme == Theme.LOBBY || theme == Theme.HERO || theme == Theme.HONORS;
            h.assertTrue((theme.painting(false, "tianxing") == PageArt.THUNDER) == single, "Portrait scope " + theme);
        }
        for (var theme : new Theme[]{Theme.ARCHIVE, Theme.AI, Theme.TRAINING, Theme.HUB, Theme.SETTINGS, Theme.REPORT})
            h.assertTrue((theme.veil >>> 24) >= 204, "Reading veil less than 80% " + theme);
        h.assertTrue(!PageTexture.usable(16, 16) && !PageTexture.usable(4096, 4096)
                && PageTexture.usable(3840, 2160), "Checker or oversized resource");
        for (var file : new Identifier[]{PageArt.SKY, PageArt.CRYSTAL, PageArt.THUNDER, PageArt.LANE, PageArt.DUSK}) {
            try (var in = PageArtChecks.class.getResourceAsStream("/assets/myriad/" + file.getPath())) {
                h.assertTrue(in != null, "Missing page art " + file);
                var png = PngInfo.fromStream(in);
                h.assertTrue(PageTexture.usable(png.width(), png.height()), "Incompatible page art " + file);
                if (file == PageArt.CRYSTAL) continue;
                for (var viewport : new int[][]{{320,240}, {853,480}, {1680,1050}, {2520,1080},
                        {3840,1080}, {3840,2160}, {5119,1440}}) {
                    int w = viewport[0], height = viewport[1];
                    var crop = PageArt.crop(w, height, png.width(), png.height(), file == PageArt.THUNDER);
                    float aspect = (crop.u1() - crop.u0()) * png.width() / ((crop.v1() - crop.v0()) * png.height());
                    h.assertTrue(Math.abs(aspect - (float)(crop.right() - crop.left()) / height) < .0001f
                            && 0 <= crop.u0() && crop.u0() < crop.u1() && crop.u1() <= 1
                            && 0 <= crop.v0() && crop.v0() < crop.v1() && crop.v1() <= 1
                            && crop.left() >= 0 && crop.right() <= w, "Aspect/bounds " + file + " " + w);
                    if (file == PageArt.THUNDER)
                        h.assertTrue(crop.v0() < .01 && crop.v1() > .99 && crop.u0() < .32 && crop.u1() > .68,
                                "Portrait clipped " + w);
                    else h.assertTrue(crop.left() == 0 && crop.right() == w && crop.v0() <= .72 && crop.v1() >= .72,
                            "Stage outside background " + w);
                }
            } catch (IOException failure) {
                throw new AssertionError(file.toString(), failure);
            }
        }
        cache(h);
    }

    private static void cache(ClientAssertions h) {
        var queue = new ArrayDeque<Runnable>();
        var reads = new ArrayDeque<Identifier>();
        ResourceProvider missing = id -> { reads.add(id); return Optional.empty(); };
        Object first = new Object(), reload = new Object();
        try (var slot = new PageTexture()) {
            h.assertTrue(slot.select(PageArt.THUNDER, first, missing, queue::add) == null && reads.isEmpty(),
                    "Extraction should not block on decode");
            slot.select(PageArt.THUNDER, first, missing, queue::add);
            h.assertTrue(queue.size() == 1, "Repeated frame queued duplicate work");
            slot.select(PageArt.LANE, first, missing, queue::add);
            queue.remove().run();
            h.assertTrue(reads.isEmpty(), "Stale hero read after changing scene");
            queue.remove().run();
            h.assertTrue(reads.remove() == PageArt.LANE && slot.select(PageArt.LANE, first, missing, queue::add) == null
                    && queue.isEmpty(), "Missing painting must fall back without a retry loop");
            slot.select(PageArt.LANE, reload, missing, queue::add);
            h.assertTrue(queue.size() == 1, "Pack reload did not retry missing asset");
            slot.select(null, reload, missing, queue::add);
            queue.remove().run();
            h.assertTrue(reads.isEmpty(), "Switch to lightweight left pending work");
            slot.select(PageArt.DUSK, reload, missing, queue::add);
        }
        queue.remove().run();
        h.assertTrue(reads.isEmpty(), "Read performed after page was removed");
    }
}
