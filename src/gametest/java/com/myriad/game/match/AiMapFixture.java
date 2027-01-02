package com.myriad.game.match;

import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.LaneSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;

/** Checks the actual running world before allocating any seats. Never installs synthetic terrain. */
final class AiMapFixture {
    private AiMapFixture() {}

    static MatchTempo verify(ArenaFixtureChecks.Suite suite, String run, String scenario) throws IOException {
        Path directory = Path.of("").toAbsolutePath().normalize();
        suite.check(Boolean.getBoolean("myriad.combatTests") && Boolean.getBoolean("fabric-api.gametest")
                && run.matches("[0-9a-f]{12}") && directory.endsWith(Path.of("run-fabric-gametest", "map-" + run))
                && Files.isRegularFile(directory.resolve(".started"))
                && suite.world.toRealPath().equals(directory.resolve("world")), "isolated AI map run");
        return verifyTerrain(suite,run,scenario,directory);
    }

    static MatchTempo verifyDuo(ArenaFixtureChecks.Suite suite,String run,String scenario) throws IOException {
        Path directory=Path.of("").toRealPath();
        suite.check(suite.server.isDedicatedServer() && Boolean.getBoolean("myriad.combatTests")
                && run.equals(System.getProperty("myriad.realmDuo")) && run.matches("[0-9a-f]{12}")
                && directory.endsWith("run-fabric-server")
                && suite.world.toRealPath().equals(directory.resolve("world")),"isolated duo only");
        return verifyTerrain(suite,run,scenario,directory);
    }

    private static MatchTempo verifyTerrain(ArenaFixtureChecks.Suite suite,String run,String scenario,Path directory) throws IOException {
        var manifest = JsonParser.parseString(Files.readString(directory.resolve("arena-map.json"))).getAsJsonObject();
        String hash = manifest.get("mapSha256").getAsString();
        suite.check("myriad-ai-terrain-v1".equals(manifest.get("kind").getAsString())
                && run.equals(manifest.get("runId").getAsString()) && hash.matches("[0-9a-f]{64}")
                && scenario.equals(manifest.get("scenarioId").getAsString())
                && scenario.equals("imported-3v3-" + hash.substring(0, 16)), "AI terrain identity");
        var level = suite.server.overworld();
        var tempo = MatchTempo.valueOf(manifest.get("tempo").getAsString());
        suite.check(MatchArena.active() == MatchArena.Mode.DUEL && MatchArena.arenaLevel(suite.server) == level
                && MatchArena.selectedTempo() == tempo && (tempo == MatchTempo.CHERRY_V3 || tempo == MatchTempo.CHERRY_V4 || tempo == MatchTempo.CLOUDFORGE_V1)
                && LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN).size() >= 2,
                "active imported overworld layout and tempo " + tempo);
        // Sample the original supports below each fountain, crystal, tower, waypoint and camp.
        // This catches a fresh flat world, wrong dimension, replaced chunks or incompatible block codec.
        var probes = manifest.getAsJsonArray("probes");
        suite.check(probes.size() >= 10, "imported arena has terrain probes");
        for (var element : probes) {
            var sample = element.getAsJsonObject();
            var pos = new BlockPos(sample.get("x").getAsInt(), sample.get("y").getAsInt(), sample.get("z").getAsInt());
            var expected = sample.get("block").getAsString();
            var actual = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
            suite.check(expected.equals(String.valueOf(actual)), "terrain at " + pos + " expected " + expected + " got " + actual);
        }
        Myriad.LOGGER.info("[ai-map] scenario={} tempo={} mapSha256={} chunks={} probes={}", scenario, tempo,
                hash, manifest.get("chunkCount").getAsInt(), probes.size());
        return tempo;
    }
}
