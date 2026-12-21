package com.myriad.game.lobby;

import com.myriad.game.ModEntityTracker;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.myriad.Myriad;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

/** Canonical coordinates and versioned structure lifecycle for the built-in myriad:lobby dimension. */
public final class LobbyMap {
    public static final Identifier ID = Identifier.fromNamespaceAndPath(Myriad.MODID, "lobby");
    public static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION, ID);
    private static final Identifier DATA_ID = Identifier.withDefaultNamespace("myriad");
    public static final ResourceKey<DimensionType> DIMENSION_TYPE = ResourceKey.create(
            Registries.DIMENSION_TYPE, Identifier.fromNamespaceAndPath(Myriad.MODID, "lobby"));
    public static final Identifier STRUCTURE_ID = Identifier.fromNamespaceAndPath(Myriad.MODID, "lobby");
    public static final int STRUCTURE_VERSION = 2;

    public static final BlockPos ORIGIN = new BlockPos(-55, 32, -55);
    public static final Vec3i SIZE = new Vec3i(110, 64, 110);
    public static final int DECK_Y = 64;
    public static final int PLATFORM_RADIUS = 17;

    public static final Vec3 SPAWN_POS = new Vec3(0.5, 65.0, 13.5);
    public static final float SPAWN_YAW = 180.0F;
    public static final float SPAWN_PITCH = 0.0F;
    public static final double VOID_FALL_Y = 48.0;
    public static final Vec3 REALM_EXIT_ANCHOR = new Vec3(0.5, 65.0, 16.5);

    public static final BlockPos ASTROLABE_BASE = new BlockPos(0, 65, 0);
    public static final Vec3 ASTROLABE_VISUAL_POS = new Vec3(0.5, 68.5, 0.5);
    public static final Vec3 ASTROLABE_INTERACTION_POS = new Vec3(0.5, 65.0, 0.5);
    public static final Vec3 ASTROLABE_HOLOGRAM_POS = new Vec3(0.5, 71.5, 0.5);

    public static final Vec3 TRAINING_ANCHOR = new Vec3(-20.5, 65.0, 21.5);
    public static final Vec3 COMPENDIUM_ANCHOR = new Vec3(21.5, 65.0, 21.5);
    public static final Vec3 NW_PLATFORM_ANCHOR = new Vec3(-20.5, 65.0, -20.5);
    public static final Vec3 NE_PLATFORM_ANCHOR = new Vec3(21.5, 65.0, -20.5);

    public static final Vec3 RIFT_XIANXIA_CENTER = new Vec3(-42.5, 73.0, 0.5);
    public static final Vec3 RIFT_STEAMPUNK_CENTER = new Vec3(32.5, 74.0, -31.5);
    public static final Vec3 RIFT_SCIFI_CENTER = new Vec3(43.5, 75.0, 0.5);

    private static final List<Consumer<ServerLevel>> REBUILD_HOOKS = new CopyOnWriteArrayList<>();

    private static final class LobbyWorldData extends SavedData {
        private static final Codec<LobbyWorldData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.optionalFieldOf("structure_version", 0).forGetter(d -> d.structureVersion)
        ).apply(instance, LobbyWorldData::new));

        private int structureVersion;

        private LobbyWorldData() {
            this(0);
        }

        private LobbyWorldData(int structureVersion) {
            this.structureVersion = structureVersion;
        }
    }

    private static final SavedDataType<LobbyWorldData> DATA_TYPE = new SavedDataType<>(
            DATA_ID,
            LobbyWorldData::new,
            LobbyWorldData.CODEC,
            DataFixTypes.SAVED_DATA_STRUCTURE_FEATURE_INDICES);

    private LobbyMap() {}

    public static boolean isLobby(Level level) {
        return level != null && level.dimension().equals(KEY);
    }

    public static void onRebuild(Consumer<ServerLevel> hook) {
        if (hook != null) REBUILD_HOOKS.add(hook);
    }

    public static int placedVersion(ServerLevel level) {
        if (!isLobby(level)) return 0;
        var data = level.getDataStorage().get(DATA_TYPE);
        return data == null ? 0 : data.structureVersion;
    }

    public static boolean prepare(ServerLevel level) {
        if (!isLobby(level)) return false;
        LobbyWorldData data = level.getDataStorage().computeIfAbsent(DATA_TYPE);
        if (data.structureVersion >= STRUCTURE_VERSION) return true;
        return placeTemplate(level, data, data.structureVersion > 0);
    }

    public static boolean rebuild(ServerLevel level) {
        if (!isLobby(level)) return false;
        LobbyWorldData data = level.getDataStorage().computeIfAbsent(DATA_TYPE);
        return placeTemplate(level, data, true);
    }

    private static boolean placeTemplate(ServerLevel level, LobbyWorldData data, boolean clearExisting) {
        var template = level.getServer().getStructureTemplateManager().get(STRUCTURE_ID);
        if (template.isEmpty()) {
            Myriad.LOGGER.error("Missing lobby structure {}", STRUCTURE_ID);
            return false;
        }
        if (clearExisting) {
            clearStructureArea(level);
            ModEntityTracker.clearGenerated(level);
        }
        var settings = new StructurePlaceSettings().setIgnoreEntities(true).setKnownShape(true);
        if (!template.get().placeInWorld(level, ORIGIN, ORIGIN, settings, level.getRandom(), Block.UPDATE_CLIENTS)) {
            Myriad.LOGGER.error("Could not place lobby structure {}", STRUCTURE_ID);
            return false;
        }
        data.structureVersion = STRUCTURE_VERSION;
        data.setDirty();
        for (var hook : REBUILD_HOOKS) {
            hook.accept(level);
        }
        return true;
    }

    public static void clearStructureArea(ServerLevel level) {
        var air = Blocks.AIR.defaultBlockState();
        var cursor = new BlockPos.MutableBlockPos();
        int maxX = ORIGIN.getX() + SIZE.getX();
        int maxY = ORIGIN.getY() + SIZE.getY();
        int maxZ = ORIGIN.getZ() + SIZE.getZ();
        for (int x = ORIGIN.getX(); x < maxX; x++) {
            for (int z = ORIGIN.getZ(); z < maxZ; z++) {
                for (int y = ORIGIN.getY(); y < maxY; y++) {
                    cursor.set(x, y, z);
                    if (!level.getBlockState(cursor).isAir()) {
                        level.setBlock(cursor, air, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    }
                }
            }
        }
    }
}
