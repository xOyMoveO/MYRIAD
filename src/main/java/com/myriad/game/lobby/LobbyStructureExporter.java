package com.myriad.game.lobby;

import com.myriad.Myriad;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;

/** Exports the full myriad:lobby bounding box (>48^3) directly to a standard compressed .nbt structure file. */
public final class LobbyStructureExporter {
    public static final String DEFAULT_SLUG = "lobby";
    private static final Pattern SAFE_SLUG = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,63}$");

    public record ExportResult(Path outputPath, Vec3i size, int blockCount) {}

    private LobbyStructureExporter() {}

    public static Path exportDirectory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT)
                .resolve("generated")
                .resolve(Myriad.MODID)
                .resolve("structures")
                .toAbsolutePath()
                .normalize();
    }

    public static Path resolveExportPath(MinecraftServer server, String rawSlug) {
        String slug = (rawSlug == null || rawSlug.isBlank()) ? DEFAULT_SLUG : rawSlug.trim();
        if (!SAFE_SLUG.matcher(slug).matches()) {
            throw new IllegalArgumentException("Invalid lobby export slug: " + rawSlug);
        }
        Path root = exportDirectory(server);
        Path target = root.resolve(slug + ".nbt").normalize();
        if (!target.startsWith(root) || !root.equals(target.getParent())) {
            throw new IllegalArgumentException("Export path escapes structure directory: " + rawSlug);
        }
        return target;
    }

    public static ExportResult export(ServerLevel lobby, String rawSlug) throws IOException {
        if (!LobbyMap.isLobby(lobby)) {
            throw new IllegalArgumentException("Lobby export requires the myriad:lobby dimension");
        }
        Path outPath = resolveExportPath(lobby.getServer(), rawSlug);
        Files.createDirectories(outPath.getParent());

        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(
                lobby,
                LobbyMap.ORIGIN,
                LobbyMap.SIZE,
                false,
                List.of(Blocks.AIR, Blocks.CAVE_AIR, Blocks.VOID_AIR));

        CompoundTag tag = template.save(new CompoundTag());
        int blockCount = tag.getListOrEmpty("blocks").size();

        Path tmpPath = Files.createTempFile(outPath.getParent(), ".lobby-export-", ".nbt.tmp");
        try {
            NbtIo.writeCompressed(tag, tmpPath);
            Files.move(tmpPath, outPath, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmpPath);
        }

        return new ExportResult(outPath, template.getSize(), blockCount);
    }

    public static StructureTemplate readTemplate(ServerLevel level, Path nbtPath) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(nbtPath, NbtAccounter.unlimitedHeap());
        StructureTemplate template = new StructureTemplate();
        template.load(level.holderLookup(Registries.BLOCK), tag);
        return template;
    }
}
