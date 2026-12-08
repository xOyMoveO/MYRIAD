package com.myriad.game.match;

import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbyStructureExporter;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.Vec3;

/** Dedicated server fixture checks for full scenic lobby.nbt load and >48^3 /myriad lobby export round-trip. */
public final class LobbyStructureChecks {
    private LobbyStructureChecks() {}

    public static void run(MinecraftServer server, BiConsumer<Boolean, String> check) throws Exception {
        ServerLevel lobby = server.getLevel(LobbyMap.KEY);
        check.accept(lobby != null, "myriad:lobby dimension is available for structure checks");
        if (lobby == null) return;

        Path defaultExport = LobbyStructureExporter.resolveExportPath(server, null);
        Path customExport = LobbyStructureExporter.resolveExportPath(server, "roundtrip_check");
        try {
            // 1. Place bundled full scenic structure (version 2) and verify walkable anchors + 3 distant rifts
            check.accept(LobbyMap.rebuild(lobby) && LobbyMap.placedVersion(lobby) == LobbyMap.STRUCTURE_VERSION,
                    "Full scenic lobby.nbt places cleanly and records STRUCTURE_VERSION=" + LobbyMap.STRUCTURE_VERSION);

            BlockPos spawnFloor = BlockPos.containing(LobbyMap.SPAWN_POS).below();
            check.accept(isDrySolid(lobby, spawnFloor) && hasAirHeadroom(lobby, spawnFloor, 3),
                    "Spawn point has dry solid floor and >=3 blocks air headroom");
            check.accept(!lobby.getBlockState(LobbyMap.ASTROLABE_BASE).isAir(),
                    "Astrolabe base block is present beneath hovering visual core");

            List<Vec3> anchors = List.of(
                    LobbyMap.TRAINING_ANCHOR,
                    LobbyMap.COMPENDIUM_ANCHOR,
                    LobbyMap.NW_PLATFORM_ANCHOR,
                    LobbyMap.NE_PLATFORM_ANCHOR);
            for (Vec3 anchor : anchors) {
                BlockPos floor = BlockPos.containing(anchor).below();
                check.accept(isDrySolid(lobby, floor) && hasAirHeadroom(lobby, floor, 3),
                        "Diagonal anchor " + floor + " has dry solid floor and >=3 blocks air headroom");
            }

            int waterCount = countWaterOnCentralDeck(lobby);
            check.accept(waterCount >= 80,
                    "Central platform contains shallow cardinal water pools (found " + waterCount + " water blocks)");

            check.accept(countNonAirNear(lobby, LobbyMap.RIFT_XIANXIA_CENTER, 12) >= 40,
                    "West Xianxia rift diorama blocks are placed around RIFT_XIANXIA_CENTER");
            check.accept(countNonAirNear(lobby, LobbyMap.RIFT_STEAMPUNK_CENTER, 12) >= 40,
                    "NE Steampunk rift diorama blocks are placed around RIFT_STEAMPUNK_CENTER");
            check.accept(countNonAirNear(lobby, LobbyMap.RIFT_SCIFI_CENTER, 12) >= 40,
                    "East Sci-Fi rift diorama blocks are placed around RIFT_SCIFI_CENTER");

            // 2. Permission & path-traversal safety checks on /myriad lobby export
            var dispatcher = server.getCommands().getDispatcher();
            var noPerm = server.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS);
            boolean nonAdminDenied = false;
            try {
                dispatcher.execute("myriad lobby export", noPerm);
            } catch (CommandSyntaxException expected) {
                nonAdminDenied = true;
            }
            check.accept(nonAdminDenied, "Non-moderator is denied /myriad lobby export");

            var adminSource = server.createCommandSourceStack();
            check.accept(dispatcher.execute("myriad lobby export \"../escape\"", adminSource) == 0,
                    "/myriad lobby export rejects parent-directory traversal slug");
            check.accept(dispatcher.execute("myriad lobby export \"/tmp/escape\"", adminSource) == 0,
                    "/myriad lobby export rejects absolute path slug");

            // 3. Modify distinct oriented blocks spanning >48 blocks apart, export via command, clear & reload
            BlockPos centerEditPos = new BlockPos(2, LobbyMap.DECK_Y + 2, 2);
            BlockState centerEditState = Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, Direction.WEST)
                    .setValue(StairBlock.HALF, Half.TOP);

            BlockPos westFarPos = new BlockPos(-45, 86, 12);
            BlockState westFarState = Blocks.DARK_OAK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, Direction.EAST)
                    .setValue(StairBlock.HALF, Half.TOP);

            BlockPos eastFarPos = new BlockPos(45, 86, -12);
            BlockState eastFarState = Blocks.END_ROD.defaultBlockState()
                    .setValue(EndRodBlock.FACING, Direction.SOUTH);

            lobby.setBlock(centerEditPos, centerEditState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            lobby.setBlock(westFarPos, westFarState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            lobby.setBlock(eastFarPos, eastFarState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);

            Files.deleteIfExists(defaultExport);
            Files.deleteIfExists(customExport);

            int defaultCode = dispatcher.execute("myriad lobby export", adminSource);
            check.accept(defaultCode == 1 && Files.isRegularFile(defaultExport) && Files.size(defaultExport) > 0,
                    "/myriad lobby export succeeds and writes world/generated/myriad/structures/lobby.nbt");

            int customCode = dispatcher.execute("myriad lobby export roundtrip_check", adminSource);
            check.accept(customCode == 1 && Files.isRegularFile(customExport) && Files.size(customExport) > 0,
                    "/myriad lobby export <slug> writes custom named .nbt inside structure directory");

            // Load exported >48^3 template via NbtIo.readCompressed + StructureTemplate.load
            StructureTemplate exported = LobbyStructureExporter.readTemplate(lobby, defaultExport);
            check.accept(exported.getSize().equals(LobbyMap.SIZE),
                    "Exported structure preserves full >48^3 bounding box " + LobbyMap.SIZE);

            // Clear lobby completely and place exported template back into myriad:lobby
            LobbyMap.clearStructureArea(lobby);
            check.accept(lobby.getBlockState(centerEditPos).isAir()
                            && lobby.getBlockState(westFarPos).isAir()
                            && lobby.getBlockState(eastFarPos).isAir(),
                    "Clearing lobby area removes modified blocks prior to reload check");

            var placeSettings = new StructurePlaceSettings().setIgnoreEntities(true).setKnownShape(true);
            boolean placed = exported.placeInWorld(
                    lobby,
                    LobbyMap.ORIGIN,
                    LobbyMap.ORIGIN,
                    placeSettings,
                    lobby.getRandom(),
                    Block.UPDATE_CLIENTS);
            check.accept(placed, "Exported >48^3 lobby.nbt reloads cleanly into myriad:lobby");

            check.accept(lobby.getBlockState(centerEditPos).equals(centerEditState)
                            && lobby.getBlockState(westFarPos).equals(westFarState)
                            && lobby.getBlockState(eastFarPos).equals(eastFarState),
                    "Export/reload round-trip preserves exact modified blocks and oriented blockstates across 90-block span (>48^3)");
            check.accept(isDrySolid(lobby, spawnFloor)
                            && countNonAirNear(lobby, LobbyMap.RIFT_XIANXIA_CENTER, 12) >= 40
                            && countNonAirNear(lobby, LobbyMap.RIFT_STEAMPUNK_CENTER, 12) >= 40
                            && countNonAirNear(lobby, LobbyMap.RIFT_SCIFI_CENTER, 12) >= 40,
                    "Reloaded exported structure retains intact spawn deck and all three distant rifts");
        } finally {
            Files.deleteIfExists(defaultExport);
            Files.deleteIfExists(customExport);
            LobbyMap.rebuild(lobby);
        }
    }

    private static boolean isDrySolid(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !state.isAir() && !state.is(Blocks.WATER);
    }

    private static boolean hasAirHeadroom(ServerLevel level, BlockPos floor, int height) {
        for (int dy = 1; dy <= height; dy++) {
            if (!level.getBlockState(floor.above(dy)).isAir()) {
                return false;
            }
        }
        return true;
    }

    private static int countWaterOnCentralDeck(ServerLevel level) {
        int count = 0;
        var cursor = new BlockPos.MutableBlockPos();
        for (int x = -LobbyMap.PLATFORM_RADIUS; x <= LobbyMap.PLATFORM_RADIUS; x++) {
            for (int z = -LobbyMap.PLATFORM_RADIUS; z <= LobbyMap.PLATFORM_RADIUS; z++) {
                cursor.set(x, LobbyMap.DECK_Y, z);
                if (level.getBlockState(cursor).is(Blocks.WATER)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countNonAirNear(ServerLevel level, Vec3 center, int radius) {
        int cx = (int) Math.floor(center.x);
        int cy = (int) Math.floor(center.y);
        int cz = (int) Math.floor(center.z);
        int r2 = radius * radius;
        int count = 0;
        var cursor = new BlockPos.MutableBlockPos();
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int y = cy - radius; y <= cy + radius; y++) {
                for (int z = cz - radius; z <= cz + radius; z++) {
                    int dx = x - cx;
                    int dy = y - cy;
                    int dz = z - cz;
                    if (dx * dx + dy * dy + dz * dz <= r2) {
                        cursor.set(x, y, z);
                        if (!level.getBlockState(cursor).isAir()) {
                            count++;
                        }
                    }
                }
            }
        }
        return count;
    }
}
