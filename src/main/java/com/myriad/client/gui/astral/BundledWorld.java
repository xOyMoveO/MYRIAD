package com.myriad.client.gui.astral;

import com.google.common.hash.Hashing;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.FileUtil;
import org.apache.commons.io.FileUtils;

/** Creates a new local save from the release shipped with this build, outside the resource pack stack. */
final class BundledWorld {
    private BundledWorld() {}

    static String create(Path saves, String name) throws IOException {
        var release = JsonParser.parseString(new String(resource("release.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        byte[] archive = resource("star-dome-3v3-1v1.zip");
        if (!Hashing.sha256().hashBytes(archive).toString().equals(release.get("zipSha256").getAsString())) {
            throw new IOException("Bundled world checksum mismatch");
        }
        return install(saves, name, archive, release);
    }

    private static byte[] resource(String file) throws IOException {
        try (var stream = BundledWorld.class.getResourceAsStream("/myriad/worlds/" + file)) {
            if (stream == null) throw new IOException("Missing bundled world resource " + file);
            return stream.readAllBytes();
        }
    }

    private static void installCloudforge(Path world) throws IOException {
        var manifest = JsonParser.parseString(new String(resource("cloudforge.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        byte[] archive = resource("arena.zip");
        if (!Hashing.sha256().hashBytes(archive).toString().equals(manifest.get("addon").getAsString()))
            throw new IOException("Cloudforge archive checksum mismatch");
        Set<String> missing = new HashSet<>();
        for (String id : List.of("brush_zones", "lane_layout", "match_tempo", "minimap", "monster_spawns", "vein_spawns"))
            missing.add("myriad_arenas/cloudforge/myriad_" + id + ".json");
        for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++)
            missing.add("dimensions/myriad/arena_3v3/region/r." + x + "." + z + ".mca");
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (!missing.remove(entry.getName())) throw new IOException("Unexpected Cloudforge file");
                var target = world.resolve(entry.getName());
                Files.createDirectories(target.getParent());
                Files.copy(zip, target);
            }
        }
        if (!missing.isEmpty()) throw new IOException("Incomplete Cloudforge map");
    }

    // Allow only world assets. Player data, running game state and arbitrary archive paths cannot be installed.
    private static Set<String> inventory(JsonObject release) throws IOException {
        var files = new HashSet<>(List.of("level.dat", "icon.png", "resourcepacks/resources.zip",
                "data/minecraft/game_rules.dat", "data/minecraft/world_gen_settings.dat",
                "dimensions/minecraft/overworld/data/minecraft/chunk_tickets.dat",
                "myriad_arena_selection.json", "myriad_arenas/duel/arena.json"));
        for (String config : List.of("brush_zones", "lane_layout", "match_tempo", "minimap", "monster_spawns", "vein_spawns")) {
            files.add("myriad_arenas/3v3/myriad_" + config + ".json");
        }
        var regions = new HashSet<>(release.getAsJsonObject("duel").getAsJsonObject("regions").keySet());
        release.getAsJsonObject("frontline").getAsJsonArray("regions").forEach(r -> regions.add(r.getAsString()));
        for (String path : regions) {
            if (!path.matches("dimensions/minecraft/overworld/region/r[.]-?[0-9]+[.]-?[0-9]+[.]mca")) {
                throw new IOException("Invalid bundled region " + path);
            }
            files.add(path);
        }
        return files;
    }

    static String install(Path saves, String name, byte[] archive, JsonObject release) throws IOException {
        String prefix = release.get("world").getAsString() + "/";
        Set<String> missing = inventory(release);
        Files.createDirectories(saves);
        // Minecraft scans saves/<id>/level.dat. Keep the template one level deeper until it is complete.
        Path staging = Files.createTempDirectory(saves, ".myriad-");
        try {
            Path world = Files.createDirectory(staging.resolve("world"));
            try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
                for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                    String path = entry.getName();
                    if (!path.startsWith(prefix) || !missing.remove(path.substring(prefix.length()))) {
                        throw new IOException("Unexpected or duplicate bundled world entry " + path);
                    }
                    Path target = world.resolve(path.substring(prefix.length()));
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target);
                }
            }
            if (!missing.isEmpty()) throw new IOException("Incomplete bundled world: " + missing);

            installCloudforge(world);
            String id = FileUtil.findAvailableName(saves, name, "");
            Path level = world.resolve("level.dat");
            var root = NbtIo.readCompressed(level, NbtAccounter.defaultQuota());
            var data = root.getCompound("Data").orElseThrow(() -> new IOException("Invalid level.dat"));
            data.putString("LevelName", name);
            data.putLong("LastPlayed", System.currentTimeMillis());
            NbtIo.writeCompressed(root, level);
            Files.move(world, saves.resolve(id));
            return id;
        } finally {
            FileUtils.deleteDirectory(staging.toFile());
        }
    }
}
