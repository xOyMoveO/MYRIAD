package com.myriad.mixin.common;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.myriad.game.ModState;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.training.TrainingGroundMap;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Keep chunk ticking and scripted spawns intact. Skip empty ambient rolls only in our flat utility worlds. */
@Mixin(ServerChunkCache.class)
abstract class EmptySpawnMixin {
    // The palette can still contain an unused plains entry after flat generation. Check
    // actual samples once per container. 26.3 replaces the container on biome edits.
    @Unique private final WeakHashMap<LevelChunk, Object[]> myriad$voidSections = new WeakHashMap<>();

    @Unique
    private boolean myriad$allVoid(LevelChunk chunk) {
        var sections = chunk.getSections();
        Object[] verified = myriad$voidSections.computeIfAbsent(chunk, c -> new Object[c.getSections().length]);
        for (int i = 0; i < sections.length; i++) {
            var cells = sections[i].getBiomes();
            if (verified[i] == cells) continue;
            for (int j = 0; j < 64; j++) {
                if (!cells.get(j & 3, j >> 4, j >> 2 & 3).is(Biomes.THE_VOID)) return false;
            }
            verified[i] = cells;
        }
        return true;
    }

    @Unique private int myriad$sampleTick = -1;
    @Unique private boolean myriad$hasCandidates;

    @WrapWithCondition(method = "tickSpawningChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/NaturalSpawner;spawnForChunk(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/NaturalSpawner$SpawnState;Ljava/util/List;)V"))
    private boolean myriad$hasNaturalSpawns(ServerLevel level, LevelChunk chunk, NaturalSpawner.SpawnState state,
                                            List<MobCategory> categories) {
        if (!level.dimension().equals(TrainingGroundMap.KEY) && !level.dimension().equals(LobbyMap.KEY)) return true;
        if (!ModState.isEnabled() || !(level.getChunkSource().getGenerator() instanceof FlatLevelSource flat)
                || !flat.settings().getBiome().is(Biomes.THE_VOID)
                || flat.settings().structureOverrides().isEmpty()
                || flat.settings().structureOverrides().get().size() != 0
                || !chunk.getAllReferences().isEmpty()) return true;
        // Custom terrain, structure overrides and data packs with actual spawn entries retain vanilla behavior.
        if (!myriad$allVoid(chunk)) return true;
        // All eligible sections have the same biome and level. A positional lookup also
        // resolves the chunk, so sample its effective spawn table just once per tick.
        int tick = level.getServer().getTickCount();
        if (tick != myriad$sampleTick) {
            var spawns = level.environmentAttributes().getValue(EnvironmentAttributes.NATURAL_MOB_SPAWNS,
                    chunk.getPos().getMiddleBlockPosition(64));
            myriad$hasCandidates = false;
            for (var category : MobCategory.values()) {
                if (!spawns.getMobsToSpawn(category).isEmpty()) {
                    myriad$hasCandidates = true;
                    break;
                }
            }
            myriad$sampleTick = tick;
        }
        return myriad$hasCandidates;
    }
}
