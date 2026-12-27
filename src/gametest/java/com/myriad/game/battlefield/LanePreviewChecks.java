package com.myriad.game.battlefield;

import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.ModState;
import com.myriad.game.match.ArenaFixtureChecks;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;

/** Regression checks for LaneSystem preview display uniqueness and stale-entity cleanup. */
public final class LanePreviewChecks {
    private LanePreviewChecks() { }

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ServerLevel overworld = server.overworld();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            ModState.setEnabled(true);
            MatchArena.select(server, "3v3");
            LaneSystem.initialize(server);

            // 1) Repeated preview openings must suppress static layout displays and avoid duplicate ItemDisplays
            int spawnedLive = LaneSystem.previewShowcase(overworld, true);
            helper.assertTrue(spawnedLive >= 14, "3v3 live preview spawns towers, crystals, and 4 minion types per side");
            for (String kind : List.of("MELEE", "RANGED", "MAGIC", "SIEGE")) {
                var pair = suite.units(kind, null);
                helper.assertTrue(pair.size() == 2 && pair.stream().allMatch(m -> m.getPosition(0).equals(m.position())),
                        "Both " + kind + " previews start at the displayed position without a cross-map move");
            }
            assertNoDuplicateDisplays(helper, overworld, "live preview");

            int retriggeredLive = LaneSystem.previewShowcase(overworld, true);
            helper.assertTrue(retriggeredLive >= 14, "Repeating live preview keeps spawning full showcase cleanly");
            assertNoDuplicateDisplays(helper, overworld, "repeated live preview");

            // 2) Tower combat preview must also keep unique building displays and spawn stationary targets
            int spawnedTower = LaneSystem.previewTowerShowcase(overworld);
            helper.assertTrue(spawnedTower >= 10, "3v3 tower preview spawns buildings and mid-lane target dummies");
            assertNoDuplicateDisplays(helper, overworld, "tower preview");

            int clearedNormal = LaneSystem.clearPreview(overworld);
            helper.assertTrue(clearedNormal > 0, "Normal clearPreview removes active preview entities");
            helper.assertTrue(countTagged(overworld, "myriad_lane_entity") == 0,
                    "No myriad_lane_entity remains after normal clearPreview");
            helper.assertTrue(countTagged(overworld, "myriad_building_layout") > 0,
                    "Static layout displays restore in WAITING after normal clearPreview");

            // 3) Simulate lost in-memory preview state via shutdown + initialize, then verify stale-entity cleanup
            int previewed = LaneSystem.previewShowcase(overworld, true);
            helper.assertTrue(previewed >= 14, "Preview before lifecycle reset spawns lane entities");
            List<UUID> staleIds = collectTaggedIds(overworld, "myriad_lane_entity");
            helper.assertTrue(!staleIds.isEmpty(), "Preview must leave tagged lane entities to track across reset");

            LaneSystem.shutdown();
            LaneSystem.initialize(server);

            for (UUID id : staleIds) {
                Entity remaining = overworld.getEntity(id);
                helper.assertTrue(remaining != null && !remaining.isRemoved(),
                        "Stale lane entity " + id + " must still exist in world before clearPreview");
            }

            int clearedStale = LaneSystem.clearPreview(overworld);
            helper.assertTrue(clearedStale >= staleIds.size(),
                    "clearPreview removes stale lane entities after lifecycle reset");
            for (UUID id : staleIds) {
                Entity after = overworld.getEntity(id);
                helper.assertTrue(after == null || after.isRemoved(),
                        "Stale lane entity UUID " + id + " must be removed after clearPreview");
            }
            helper.assertTrue(countTagged(overworld, "myriad_lane_entity") == 0,
                    "No myriad_lane_entity remains after stale cleanup");

            // 4) After cleanup returns to WAITING, static layout restores and preview can be opened again cleanly
            int layoutDisplays = countTagged(overworld, "myriad_building_layout");
            helper.assertTrue(layoutDisplays > 0, "Static layout displays restore in WAITING after clearPreview");

            int reopened = LaneSystem.previewShowcase(overworld, false);
            helper.assertTrue(reopened >= 14, "Preview can be reopened cleanly after stale cleanup");
            assertNoDuplicateDisplays(helper, overworld, "reopened preview");
            helper.succeed();
        } catch (Exception ex) {
            throw new RuntimeException("LanePreviewChecks failed", ex);
        } finally {
            LaneSystem.clearPreview(overworld);
            LaneSystem.initialize(server);
            suite.removePlayers();
            ModState.setEnabled(false);
        }
    }

    private static List<UUID> collectTaggedIds(ServerLevel level, String tag) {
        List<UUID> ids = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity != null && !entity.isRemoved() && entity.entityTags().contains(tag)) {
                ids.add(entity.getUUID());
            }
        }
        return ids;
    }

    private static void assertNoDuplicateDisplays(GameTestHelper helper, ServerLevel level, String label) {
        helper.assertTrue(countTagged(level, "myriad_building_layout") == 0,
                label + " must clear static myriad_building_layout displays to avoid double-stacked towers");
        Map<BlockPos, Integer> displaysPerPos = new HashMap<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Display.ItemDisplay && !entity.isRemoved()
                    && entity.entityTags().contains("myriad_lane_entity")) {
                displaysPerPos.merge(entity.blockPosition(), 1, Integer::sum);
            }
        }
        helper.assertTrue(!displaysPerPos.isEmpty(), label + " must spawn building ItemDisplays");
        for (var entry : displaysPerPos.entrySet()) {
            helper.assertTrue(entry.getValue() == 1,
                    label + " must keep exactly 1 ItemDisplay at " + entry.getKey() + ", found " + entry.getValue());
        }
    }

    private static int countTagged(ServerLevel level, String tag) {
        int count = 0;
        for (Entity entity : level.getAllEntities()) {
            if (entity != null && !entity.isRemoved() && entity.entityTags().contains(tag)) {
                count++;
            }
        }
        return count;
    }
}
