package com.myriad.client.gui.astral;

import com.google.gson.JsonParser;
import com.myriad.client.ClientAssertions;
import com.myriad.game.arena.MatchArena;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelStorageException;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.apache.commons.io.FileUtils;

/** File and menu checks only. No user saves, game server or world join. */
public final class BundledWorldChecks {
    private BundledWorldChecks() {}

    public static void verify(ClientAssertions h) {
        var presets = new WorldPresets(null);
        presets.init(320, 240);
        try {
            h.assertTrue(button(presets, "configure").active, "Standard uses vanilla settings");
            press(presets, "myriad");
            h.assertTrue(button(presets, "create_map").active, "Map has its own creation action");
            field(presets).setValue("星穹");
            press(presets, "custom");
            h.assertTrue(field(presets).getValue().isEmpty(), "Map name does not become a seed");
            field(presets).setValue("123");
            press(presets, "myriad");
            h.assertTrue(field(presets).getValue().equals("星穹"), "Map name survives preset changes");
            press(presets, "custom");
            h.assertTrue(field(presets).getValue().equals("123") && button(presets, "configure").active,
                    "Custom keeps its seed and settings");
        } finally {
            presets.removed();
        }
        try {
            Path temp = Files.createTempDirectory("myriad-template-");
            try {
                Path saves = temp.resolve("saves");
                String id = BundledWorld.create(saves, "星穹");
                var storage = LevelStorageSource.createDefault(saves);
                Path world = saves.resolve(id);
                var selection = JsonParser.parseString(Files.readString(world.resolve("myriad_arena_selection.json")));
                h.assertTrue(selection.getAsJsonObject().get("mode").getAsString().equals("3v3"), "Default arena");
                h.assertTrue(MatchArena.singleLaneReady(world), "Installed 3v3 profile is playable");
                h.assertTrue(Files.isRegularFile(world.resolve("myriad_arenas/duel/arena.json")), "Duel profile");
                h.assertTrue(Files.isRegularFile(world.resolve("resourcepacks/resources.zip")), "World pack");
                h.assertTrue(Files.isRegularFile(world.resolve("dimensions/myriad/arena_3v3/region/r.0.0.mca"))
                        && MatchArena.cloudforgeReady(world), "Separate Cloudforge terrain and six matching configs");
                Path overworld = world.resolve("dimensions/minecraft/overworld");
                h.assertTrue(Files.size(overworld.resolve("data/minecraft/chunk_tickets.dat")) > 0, "Spawn tickets");
                try (var regions = Files.list(overworld.resolve("region"))) {
                    h.assertTrue(regions.count() == 12, "Both maps in the overworld");
                }
                var levels = storage.loadLevelSummaries(storage.findLevelCandidates()).join();
                h.assertTrue(levels.size() == 1 && levels.getFirst().primaryActionActive(), "Native list can open the save");
                var level = levels.getFirst();
                h.assertTrue(level.getLevelId().equals(id) && level.getLevelName().equals("星穹"), "Saved name");
                h.assertTrue(level.hasCommands() && level.getGameMode() == GameType.ADVENTURE, "Release settings");
                Path marker = Files.writeString(world.resolve("marker"), "keep");
                String next = BundledWorld.create(saves, "星穹");
                h.assertTrue(!next.equals(id) && Files.readString(marker).equals("keep")
                        && !Files.exists(saves.resolve(next).resolve("marker")), "Names cannot overwrite another world");
                reject(h, saves, "world/level.dat", "Incomplete");
                reject(h, saves, "world/../../../escape", "Unexpected");
                h.assertTrue(!Files.exists(temp.resolve("escape")), "Archive cannot escape the staging directory");
                try (var entries = Files.list(saves)) {
                    h.assertTrue(entries.count() == 2, "No incomplete saves or staging directories");
                }
            } finally {
                FileUtils.deleteDirectory(temp.toFile());
            }
        } catch (IOException | LevelStorageException error) {
            throw new AssertionError(error);
        }
    }

    private static void reject(ClientAssertions h, Path saves, String entry, String reason) throws IOException {
        var release = JsonParser.parseString("""
                {"world":"world","duel":{"regions":{}},"frontline":{"regions":[]}}
                """).getAsJsonObject();
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(1);
        }
        try {
            BundledWorld.install(saves, "unsafe", bytes.toByteArray(), release);
            throw new AssertionError("Accepted invalid archive");
        } catch (IOException expected) {
            h.assertTrue(expected.getMessage().startsWith(reason), "Invalid archive rejected for " + reason);
        }
    }

    private static AstralButton button(WorldPresets screen, String key) {
        return screen.children().stream().filter(AstralButton.class::isInstance).map(AstralButton.class::cast)
                .filter(b -> b.getMessage().equals(WorldBrowser.tr(key))).findFirst().orElseThrow();
    }

    private static EditBox field(WorldPresets screen) {
        return screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
    }

    private static void press(WorldPresets screen, String key) {
        button(screen, key).onPress(new KeyEvent(257, 0, 0));
    }
}
