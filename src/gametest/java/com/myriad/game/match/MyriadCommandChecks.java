package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.training.TrainingMode;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.myriad.player.PlayerDataProvider;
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

/** 通过真实 Brigadier 分派验证迁出的 mob、对局管理与玩家操作命令权限、参数、反馈及状态副作用。 */
public final class MyriadCommandChecks {
    private static final String TEST_SPAWNPOINT = "cmd_refactor_178_sp";

    private MyriadCommandChecks() {}

    public static void run(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var dispatcher = server.getCommands().getDispatcher();
        var level = server.overworld();
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();

        var player = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(server,
                new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND), player,
                net.minecraft.server.network.CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override
            public void send(net.minecraft.network.protocol.Packet<?> packet) {}
        };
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

        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            if (GameManager.get() == null) {
                GameManager.create();
            }
            GameManager.get().setServer(server);
            MonsterManager.initialize(server);

            // ---- 1. 配置类：/myriad mob ----
            var beforeSpawns = MonsterManager.spawnPointInfos();
            assertRejected(h, () -> dispatcher.execute("myriad mob spawnpoint list", noPerm),
                    "Non-moderator must be rejected for /myriad mob spawnpoint");

            messages.clear();
            int badMob = dispatcher.execute("myriad mob spawnpoint set " + TEST_SPAWNPOINT + " invalid_mob", admin);
            h.assertTrue(badMob == 0 && hasKey(messages, "message.myriad.invalid_monster")
                            && MonsterManager.spawnPointInfos().equals(beforeSpawns),
                    "Invalid mob type returns 0 with invalid_monster feedback and leaves spawnpoints unchanged");

            messages.clear();
            int setLarge = dispatcher.execute("myriad mob spawnpoint setlarge " + TEST_SPAWNPOINT, admin);
            h.assertTrue(setLarge == 1 && hasKey(messages, "message.myriad.mob_spawnpoint_set")
                            && MonsterManager.spawnPointInfos().stream().anyMatch(p -> p.id().equals(TEST_SPAWNPOINT)),
                    "Valid mob spawnpoint setlarge writes spawnpoint and sends feedback");

            messages.clear();
            int listSpawns = dispatcher.execute("myriad mob spawnpoint list", admin);
            h.assertTrue(listSpawns >= 1 && hasKey(messages, "message.myriad.mob_spawnpoint_list"),
                    "Valid mob spawnpoint list returns >= 1 with list feedback");

            messages.clear();
            int removeSpawn = dispatcher.execute("myriad mob spawnpoint remove " + TEST_SPAWNPOINT, admin);
            h.assertTrue(removeSpawn == 1 && hasKey(messages, "message.myriad.mob_spawnpoint_removed")
                            && MonsterManager.spawnPointInfos().stream().noneMatch(p -> p.id().equals(TEST_SPAWNPOINT)),
                    "Valid mob spawnpoint remove deletes entry and sends feedback");

            // ---- 2. 对局管理类：status / team / arena / mod / reset ----
            messages.clear();
            int statusRes = dispatcher.execute("myriad status", noPerm);
            h.assertTrue(statusRes == 1
                            && (hasKey(messages, "message.myriad.status") || hasKey(messages, "message.myriad.status_crystal")),
                    "Non-moderator can query /myriad status");

            assertRejected(h, () -> dispatcher.execute("myriad arena", noPerm),
                    "Non-moderator must be rejected for /myriad arena");
            messages.clear();
            int arenaRes = dispatcher.execute("myriad arena", admin);
            h.assertTrue(arenaRes == 1 && hasKey(messages, "message.myriad.arena_selected"),
                    "Moderator /myriad arena reports active arena");

            assertRejected(h, () -> dispatcher.execute("myriad mod", noPerm),
                    "Non-moderator must be rejected for /myriad mod");
            messages.clear();
            int modRes = dispatcher.execute("myriad mod", admin);
            h.assertTrue(modRes == 1 && hasKey(messages, "message.myriad.mod_status"),
                    "Moderator /myriad mod reports status");

            assertRejected(h, () -> dispatcher.execute("myriad reset", noPerm),
                    "Non-moderator must be rejected for /myriad reset");

            assertRejected(h, () -> dispatcher.execute("myriad team guardian", noPerm),
                    "Non-moderator must be rejected for /myriad team");
            var prevFaction = PlayerDataProvider.get(player).getFaction();
            messages.clear();
            int badFaction = dispatcher.execute("myriad team invalid_faction", admin);
            h.assertTrue(badFaction == 0 && hasKey(messages, "message.myriad.invalid_faction")
                            && PlayerDataProvider.get(player).getFaction() == prevFaction,
                    "Invalid faction returns 0 with invalid_faction feedback and leaves team unchanged");
            int setTeam = dispatcher.execute("myriad team guardian", admin);
            h.assertTrue(setTeam == 1 && PlayerDataProvider.get(player).getFaction() == Faction.GUARDIAN,
                    "Valid /myriad team guardian assigns player faction");

            // ---- 3. 玩家与训练操作类：gold / train / jiaren / supply ----
            int initialGold = PlayerDataProvider.get(player).getGold();
            assertRejected(h, () -> dispatcher.execute("myriad gold 777", noPerm),
                    "Non-moderator must be rejected for /myriad gold");
            h.assertTrue(PlayerDataProvider.get(player).getGold() == initialGold,
                    "Rejected gold command must not change gold");
            int setGold = dispatcher.execute("myriad gold 777", admin);
            h.assertTrue(setGold == 1 && PlayerDataProvider.get(player).getGold() == 777,
                    "Valid /myriad gold 777 updates player gold");

            assertRejected(h, () -> dispatcher.execute("myriad train on", noPerm),
                    "Non-moderator must be rejected for /myriad train on");
            assertRejected(h, () -> dispatcher.execute("myriad jiaren create", admin),
                    "Jiaren create must be rejected when training mode is disabled");

            messages.clear();
            int trainQuery = dispatcher.execute("myriad train", noPerm);
            h.assertTrue(trainQuery == 1 && hasKey(messages, "message.myriad.train_status"),
                    "Player can query /myriad train status");

            messages.clear();
            int trainOn = dispatcher.execute("myriad train on", admin);
            h.assertTrue(trainOn == 1 && TrainingMode.isEnabled() && hasKey(messages, "message.myriad.train_on"),
                    "Moderator /myriad train on enables training mode");

            int jiarenCreate = dispatcher.execute("myriad jiaren create", admin);
            int jiarenRemove = dispatcher.execute("myriad jiaren remove", admin);
            h.assertTrue(jiarenCreate == 1 && jiarenRemove == 1,
                    "Training mode enables /myriad jiaren create and remove");

            messages.clear();
            int trainOff = dispatcher.execute("myriad train off", admin);
            h.assertTrue(trainOff == 1 && !TrainingMode.isEnabled() && hasKey(messages, "message.myriad.train_off"),
                    "Moderator /myriad train off disables training mode");

            int badSupply = dispatcher.execute("myriad supply buy invalid_supply_id", noPerm);
            h.assertTrue(badSupply == 0, "Invalid supply buy returns 0");

            System.out.println("[MYRIAD-COMMANDS] PASS: mob, match-admin, and player-action Brigadier dispatch, permissions, feedback, and state side effects");
            h.succeed();
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Unexpected Brigadier syntax failure in MyriadCommandChecks", e);
        } finally {
            MonsterManager.removeSpawnPoint(TEST_SPAWNPOINT);
            JiarenManager.removeNearby(player);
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
            // Expected Brigadier permission or syntax rejection.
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
