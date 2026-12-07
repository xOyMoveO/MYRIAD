package com.myriad.game;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Regression checks for LaneSystem preview display uniqueness and stale-entity cleanup. */
final class LanePreviewChecks {
    private LanePreviewChecks() { }

    static void run(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        var suite = new ArenaFixtureChecks.Suite(helper.getLevel().getServer());
        try {
            suite.install();
            ModState.setEnabled(true);
            MatchArena.select(helper.getLevel().getServer(), "3v3");
            LaneSystem.initialize(helper.getLevel().getServer());

            // 1) Live lane preview must suppress static layout displays so no building stacks two ItemDisplays
            int spawnedLive = LaneSystem.previewShowcase(overworld, true);
            helper.assertTrue(spawnedLive >= 14, "3v3 live preview spawns towers, crystals, and 4 minion types per side");
            assertNoDuplicateDisplays(helper, overworld, "live preview");

            // 2) Tower combat preview must also keep unique building displays and spawn stationary targets
            int spawnedTower = LaneSystem.previewTowerShowcase(overworld);
            helper.assertTrue(spawnedTower >= 10, "3v3 tower preview spawns buildings and mid-lane target dummies");
            assertNoDuplicateDisplays(helper, overworld, "tower preview");

            // 3) clearPreview must remove stale lane entities even if volatile previewActive was reset
            var activeField = LaneSystem.class.getDeclaredField("previewActive");
            activeField.setAccessible(true);
            activeField.setBoolean(null, false);
            Display.ItemDisplay orphan = BuildingVisuals.tower(overworld, new Vec3(336.5, 64.0, 64.5), Faction.GUARDIAN, 1);
            helper.assertTrue(orphan != null, "Orphan lane display created");
            orphan.addTag("myriad_lane_entity");

            int cleared = LaneSystem.clearPreview(overworld);
            helper.assertTrue(cleared > 0, "clearPreview removes stale lane entities even when previewActive=false");
            helper.assertTrue(countTagged(overworld, "myriad_lane_entity") == 0,
                    "No myriad_lane_entity remains after clearPreview");

            // 4) After clearPreview returns to WAITING, static layout displays reconcile cleanly without duplicates
            int layoutDisplays = countTagged(overworld, "myriad_building_layout");
            helper.assertTrue(layoutDisplays > 0, "Static layout displays restore in WAITING after clearPreview");
            helper.succeed();
        } catch (Exception ex) {
            throw new RuntimeException("LanePreviewChecks failed", ex);
        } finally {
            LaneSystem.clearPreview(overworld);
            suite.removePlayers();
            ModState.setEnabled(false);
        }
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
