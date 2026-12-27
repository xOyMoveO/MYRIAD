package com.myriad.client.gui.astral;

import com.myriad.client.ClientAssertions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.world.level.storage.LevelSummary;

/** No access to actual save data or instance preferences. */
public final class WorldLibraryChecks {
    private WorldLibraryChecks() {}

    public static void verify(ClientAssertions h) {
        try {
            Path dir = Files.createTempDirectory("myriad-world-check");
            var library = new WorldLibrary(dir);
            h.assertTrue(library.filter(List.of(), "", false, false).isEmpty(), "empty directory");
            h.assertTrue(!library.has("auto"), "cover capture must be opt-in");
            Path missing = dir.resolve("missing.png");
            var first = new LevelSummary.CorruptedLevelSummary("Archive", missing, 4);
            var last = new LevelSummary.CorruptedLevelSummary("Last", missing, 12);
            List<LevelSummary> levels = List.of(first, last);
            h.assertTrue(library.filter(levels, "", false, false).getFirst() == last, "recent first");
            h.assertTrue(library.filter(levels, " arCH ", false, false).equals(List.of(first)), "case-insensitive search");
            h.assertTrue(library.filter(levels, "", false, true).getFirst() == first, "name sort");
            h.assertTrue(library.filter(levels, "", true, false).isEmpty(), "favorites only");
            h.assertTrue(library.toggle("pin." + ReturnTargets.key("Archive")), "save pinned");
            h.assertTrue(library.toggle("favorite." + ReturnTargets.key("Last")), "save favorite");
            var loaded = new WorldLibrary(dir);
            h.assertTrue(loaded.filter(levels, "", false, false).getFirst() == first, "pin persistence");
            h.assertTrue(loaded.filter(levels, "", true, false).equals(List.of(last)), "favorite persistence");
            Path prefs = dir.resolve("myriad-worlds.properties");
            h.assertTrue(WorldLibrary.size(dir) == Files.size(prefs), "folder size");
            h.assertTrue(!WorldCovers.importPng(prefs, missing) && !Files.exists(missing), "ignore invalid PNG");
            Files.delete(prefs);
            Files.delete(dir);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        for (int[] size : new int[][]{{300, 180}, {320, 240}, {640, 360}, {960, 600}, {1280, 360}, {3840, 2160}}) {
            int unit = Math.clamp(size[1] / 15, 16, 44), gap = Math.clamp(size[1] / 64, 4, 16);
            int available = size[1] - 3 * unit - 7 * gap;
            int width = size[0] - 2 * Math.max(gap * 2, (size[0] - 2 * size[1]) / 2);
            for (boolean compact : List.of(false, true)) {
                var grid = WorldLibrary.Grid.of(width, available, unit, gap, compact);
                h.assertTrue(compact ? grid.columns() == 1 : grid.columns() >= 2 && grid.columns() <= 5, "columns");
                h.assertTrue((grid.w() + gap) * grid.columns() <= width + gap && grid.w() > 100, "card width");
                h.assertTrue((grid.h() + gap) * grid.rows() <= available + gap && grid.h() > 25, "card height");
            }
        }
    }
}
