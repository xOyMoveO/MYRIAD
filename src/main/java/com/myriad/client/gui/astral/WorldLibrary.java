package com.myriad.client.gui.astral;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelSummary;

/** Instance-local annotations. Never write into a save or follow links when counting files. */
final class WorldLibrary {
    private static WorldLibrary instance;
    private final Path file;
    private final Properties flags = new Properties();
    private boolean readable = true;

    static WorldLibrary get() {
        if (instance == null) instance = new WorldLibrary(Minecraft.getInstance().gameDirectory.toPath().resolve("config"));
        return instance;
    }

    WorldLibrary(Path dir) {
        file = dir.resolve("myriad-worlds.properties");
        if (!Files.exists(file)) return;
        try (var in = Files.newInputStream(file)) {
            flags.load(in);
        } catch (IOException | IllegalArgumentException e) {
            readable = false;
            flags.clear();
            LogUtils.getLogger().warn("Cannot read world annotations", e);
        }
    }

    boolean has(String name) { return "true".equals(flags.getProperty(name)); }
    boolean has(String name, String id) { return has(name + "." + ReturnTargets.key(id)); }

    boolean toggle(String name) {
        boolean before = has(name);
        if (!readable) return false;
        if (before) flags.remove(name); else flags.setProperty(name, "true");
        try {
            Files.createDirectories(file.getParent());
            var temp = Files.createTempFile(file.getParent(), "myriad-worlds", ".tmp");
            try {
                try (var out = Files.newOutputStream(temp)) {
                    flags.store(out, "MYRIAD local world library");
                }
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            if (before) flags.setProperty(name, "true"); else flags.remove(name);
            LogUtils.getLogger().warn("Cannot save world annotations", e);
            return false;
        }
    }

    List<LevelSummary> filter(List<LevelSummary> levels, String query, boolean favorites, boolean names) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        Comparator<LevelSummary> order = Comparator.comparing(s -> !has("pin", s.getLevelId()));
        if (names) order = order.thenComparing(LevelSummary::getLevelName, String.CASE_INSENSITIVE_ORDER);
        return levels.stream()
                .filter(s -> !favorites || has("favorite", s.getLevelId()))
                .filter(s -> s.getLevelName().toLowerCase(Locale.ROOT).contains(needle)
                        || s.getLevelId().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(order.thenComparing(Comparator.naturalOrder())).toList();
    }

    record Grid(int columns, int rows, int w, int h) {
        static Grid of(int width, int available, int unit, int gap, boolean compact) {
            int columns = compact ? 1 : Math.clamp(width / 154, 2, 5);
            int cardW = (width + gap) / columns - gap;
            int rows = compact ? Math.clamp(available / (unit * 2 + gap), 1, 12)
                    : Math.clamp(available / Math.clamp(cardW * 2 / 3, 76, 200), 1, 4);
            return new Grid(columns, rows, cardW, (available + gap) / rows - gap);
        }
    }

    static long size(Path root) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return -1;
        try (var files = Files.find(root, 128, (p, attr) -> attr.isRegularFile())) {
            long bytes = 0;
            for (var it = files.iterator(); it.hasNext();) {
                bytes += Files.readAttributes(it.next(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).size();
            }
            return bytes;
        } catch (IOException | UncheckedIOException failure) {
            return -1;
        }
    }
}
