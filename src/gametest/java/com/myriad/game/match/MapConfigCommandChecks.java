package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.lane.VisionSystem;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** 通过真实 Brigadier 分派验证 /myriad objective、lane、brush 的权限、参数、写入、反馈与拒绝保持原状。 */
public final class MapConfigCommandChecks {
    private static final String TEST_BRUSH = "cmd_refactor_177_brush";

    private MapConfigCommandChecks() {}

    public static void run(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var dispatcher = server.getCommands().getDispatcher();
        var level = server.overworld();
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        var prevManager = GameManager.get();

        var player = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        BlockPos origin = h.absolutePos(new BlockPos(4, 2, 4));
        player.setPos(Vec3.atBottomCenterOf(origin));

        var messages = new ArrayList<Component>();
        CommandSource recorder = new CommandSource() {
            @Override
            public void sendSystemMessage(Component component) {
                messages.add(component);
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };

        CommandSourceStack admin = new CommandSourceStack(
                recorder, player.position(), player.getRotationVector(), level,
                server.createCommandSourceStack().permissions(), server, player);
        CommandSourceStack noPerm = new CommandSourceStack(
                recorder, player.position(), player.getRotationVector(), level,
                PermissionSet.NO_PERMISSIONS, server, player);

        boolean createdManager = false;
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            if (GameManager.get() == null) {
                GameManager.create();
                createdManager = true;
            }
            var manager = GameManager.get();
            manager.setServer(server);
            LaneSystem.initialize(server);
            VisionSystem.initialize(server);

            // ---- 1. /myriad objective ----
            var beforeAttrVeins = manager.spiritVeinSpawnSnapshot(false);
            var beforeLargeVeins = manager.spiritVeinSpawnSnapshot(true);

            assertRejected(h, () -> dispatcher.execute("myriad objective set moon", noPerm),
                    "Non-moderator must be rejected for /myriad objective");
            assertRejected(h, () -> dispatcher.execute("myriad objective set large 99", admin),
                    "Out-of-range large vein slot must be rejected");
            h.assertTrue(manager.spiritVeinSpawnSnapshot(false).equals(beforeAttrVeins)
                            && manager.spiritVeinSpawnSnapshot(true).equals(beforeLargeVeins),
                    "Rejected objective commands must leave vein config unchanged");

            messages.clear();
            int setMoon = dispatcher.execute("myriad objective set moon", admin);
            h.assertTrue(setMoon == 1 && origin.equals(manager.spiritVeinSpawnSnapshot(false).get(GameManager.SpiritAffinity.MOON.slot())),
                    "Valid objective set moon writes player position");
            h.assertTrue(hasKey(messages, "message.myriad.vein_spawn_set"),
                    "Valid objective set sends vein_spawn_set feedback");

            messages.clear();
            int setLarge = dispatcher.execute("myriad objective set large 1", admin);
            h.assertTrue(setLarge == 1 && origin.equals(manager.spiritVeinSpawnSnapshot(true).get(1)),
                    "Valid objective set large 1 writes player position");
            h.assertTrue(hasKey(messages, "message.myriad.vein_spawn_set"),
                    "Valid objective set large sends vein_spawn_set feedback");

            messages.clear();
            int clearMoon = dispatcher.execute("myriad objective clear moon", admin);
            int clearLarge = dispatcher.execute("myriad objective clear large 1", admin);
            h.assertTrue(clearMoon == 1 && clearLarge == 1
                            && !manager.spiritVeinSpawnSnapshot(false).containsKey(GameManager.SpiritAffinity.MOON.slot())
                            && !manager.spiritVeinSpawnSnapshot(true).containsKey(1),
                    "Valid objective clear removes configured spawn points");
            h.assertTrue(hasKey(messages, "message.myriad.vein_spawn_cleared"),
                    "Valid objective clear sends vein_spawn_cleared feedback");

            // ---- 2. /myriad lane ----
            var beforeLaneLines = LaneSystem.layoutLines().stream().map(LaneSystem.LayoutLine::text).toList();

            assertRejected(h, () -> dispatcher.execute("myriad lane list", noPerm),
                    "Non-moderator must be rejected for /myriad lane");

            messages.clear();
            int badLanePath = dispatcher.execute("myriad lane set path invalid_lane 1", admin);
            h.assertTrue(badLanePath == 0 && hasKey(messages, "message.myriad.lane_invalid"),
                    "Invalid lane id returns 0 with lane_invalid feedback");

            messages.clear();
            int badCrystalFaction = dispatcher.execute("myriad lane set crystal invalid_faction", admin);
            h.assertTrue(badCrystalFaction == 0 && hasKey(messages, "message.myriad.lane_invalid"),
                    "Invalid crystal faction returns 0 with lane_invalid feedback");

            var afterInvalidLaneLines = LaneSystem.layoutLines().stream().map(LaneSystem.LayoutLine::text).toList();
            h.assertTrue(beforeLaneLines.equals(afterInvalidLaneLines),
                    "Failed lane commands must leave lane layout unchanged");

            messages.clear();
            int setPath = dispatcher.execute("myriad lane set path mid 1", admin);
            h.assertTrue(setPath == 1 && hasKey(messages, "message.myriad.lane_path_set"),
                    "Valid lane set path returns 1 with lane_path_set feedback");

            messages.clear();
            int setTower = dispatcher.execute("myriad lane set tower guardian mid 1", admin);
            h.assertTrue(setTower == 1 && hasKey(messages, "message.myriad.lane_tower_set"),
                    "Valid lane set tower returns 1 with lane_tower_set feedback");

            messages.clear();
            int setCrystal = dispatcher.execute("myriad lane set crystal guardian", admin);
            h.assertTrue(setCrystal == 1 && hasKey(messages, "message.myriad.crystal_set") && LaneSystem.hasCrystals(),
                    "Valid lane set crystal returns 1 with crystal_set feedback");

            messages.clear();
            int listLane = dispatcher.execute("myriad lane list", admin);
            h.assertTrue(listLane >= 1 && hasKey(messages, "message.myriad.lane_layout_list"),
                    "Valid lane list returns >= 1 with lane_layout_list feedback");

            messages.clear();
            int clearPath = dispatcher.execute("myriad lane clear path mid 1", admin);
            int clearTower = dispatcher.execute("myriad lane clear tower guardian mid 1", admin);
            int clearCrystal = dispatcher.execute("myriad lane clear crystal guardian", admin);
            h.assertTrue(clearPath == 1 && clearTower == 1 && clearCrystal == 1
                            && hasKey(messages, "message.myriad.lane_path_cleared")
                            && hasKey(messages, "message.myriad.lane_tower_cleared")
                            && hasKey(messages, "message.myriad.crystal_cleared"),
                    "Valid lane clear commands return 1 and send cleared feedback");

            // ---- 3. /myriad brush ----
            var beforeBrushes = VisionSystem.brushInfos();

            assertRejected(h, () -> dispatcher.execute("myriad brush list", noPerm),
                    "Non-moderator must be rejected for /myriad brush");

            messages.clear();
            int badCorner = dispatcher.execute("myriad brush set " + TEST_BRUSH + " pos3", admin);
            h.assertTrue(badCorner == 0 && hasKey(messages, "message.myriad.brush_set_failed"),
                    "Invalid brush corner returns 0 with brush_set_failed feedback");

            messages.clear();
            int badRemove = dispatcher.execute("myriad brush remove " + TEST_BRUSH, admin);
            h.assertTrue(badRemove == 0 && hasKey(messages, "message.myriad.brush_remove_failed"),
                    "Removing unknown brush returns 0 with brush_remove_failed feedback");
            h.assertTrue(VisionSystem.brushInfos().equals(beforeBrushes),
                    "Failed brush commands must leave brush registry unchanged");

            messages.clear();
            int setPos1 = dispatcher.execute("myriad brush set " + TEST_BRUSH + " pos1", admin);
            BlockPos second = origin.offset(2, 1, 2);
            player.setPos(Vec3.atBottomCenterOf(second));
            int setPos2 = dispatcher.execute("myriad brush set " + TEST_BRUSH + " pos2", admin);
            h.assertTrue(setPos1 == 1 && setPos2 == 1 && hasKey(messages, "message.myriad.brush_corner_set"),
                    "Valid brush set pos1/pos2 return 1 with brush_corner_set feedback");
            h.assertTrue(VisionSystem.brushInfos().stream().anyMatch(b -> b.id().equals(TEST_BRUSH)
                            && b.min().equals(origin) && b.max().equals(second)),
                    "Brush set pos1/pos2 persists expected bounds");

            messages.clear();
            int listBrush = dispatcher.execute("myriad brush list", admin);
            h.assertTrue(listBrush >= 1 && hasKey(messages, "message.myriad.brush_list"),
                    "Valid brush list returns >= 1 with brush_list feedback");

            messages.clear();
            int removeBrush = dispatcher.execute("myriad brush remove " + TEST_BRUSH, admin);
            h.assertTrue(removeBrush == 1 && hasKey(messages, "message.myriad.brush_removed")
                            && VisionSystem.brushInfos().stream().noneMatch(b -> b.id().equals(TEST_BRUSH)),
                    "Valid brush remove returns 1, sends brush_removed feedback, and removes brush");

            System.out.println("[MYRIAD-MAP-CONFIG-COMMANDS] PASS: objective, lane, and brush dispatch, permissions, validation, feedback, and cleanup");
            h.succeed();
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Unexpected Brigadier syntax failure in MapConfigCommandChecks", e);
        } finally {
            VisionSystem.removeBrush(TEST_BRUSH);
            LaneSystem.clearPathPoint(LaneSystem.Lane.MID, 1);
            LaneSystem.clearTowerPoint(Faction.GUARDIAN, LaneSystem.Lane.MID, 1);
            LaneSystem.clearCrystalPoint(Faction.GUARDIAN);
            if (GameManager.get() != null) {
                GameManager.get().setSpiritVeinSpawn(false, GameManager.SpiritAffinity.MOON.slot(), null);
                GameManager.get().setSpiritVeinSpawn(true, 1, null);
            }
            if (createdManager && prevManager == null) {
                // Keep server clean if manager was created solely for this test.
            }
            player.remove(Entity.RemovalReason.DISCARDED);
            ModState.setEnabled(prevMod);
            TrainingMode.setEnabled(prevTraining);
        }
    }

    @FunctionalInterface
    private interface CommandAction {
        int run() throws CommandSyntaxException;
    }

    private static void assertRejected(GameTestHelper h, CommandAction action, String message) {
        try {
            int result = action.run();
            h.assertTrue(result == 0, message + " (got return=" + result + ")");
        } catch (CommandSyntaxException expected) {
            // Expected Brigadier permission or range rejection.
        }
    }

    private static boolean hasKey(List<Component> messages, String key) {
        return messages.stream().anyMatch(c -> containsKey(c, key));
    }

    private static boolean containsKey(Component component, String key) {
        if (component.getContents() instanceof TranslatableContents t && key.equals(t.getKey())) {
            return true;
        }
        for (Component sibling : component.getSiblings()) {
            if (containsKey(sibling, key)) {
                return true;
            }
        }
        return false;
    }
}
