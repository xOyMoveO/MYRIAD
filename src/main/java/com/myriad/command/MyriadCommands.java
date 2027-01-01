package com.myriad.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/** `/myriad` 服务端根命令注册入口，按配置、对局管理、玩家操作三组挂载子命令。 */
public final class MyriadCommands {
    private MyriadCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        if (Boolean.getBoolean("myriad.introDev")) {
            var root = Commands.literal("trial").requires(source -> com.myriad.game.intro.Trial.active(source.getServer()));
            for (String action : java.util.List.of("skip","reset","restart","anchor","validate")) {
                root.then(Commands.literal(action).executes(ctx -> {
                    var source = ctx.getSource();
                    if ("validate".equals(action)) com.myriad.game.intro.Course.load();
                    com.myriad.game.intro.Trial.action(source.getServer(),action);
                    source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                            source.getPosition() + " " + com.myriad.game.intro.Trial.view()),false);
                    return 1;
                }));
            }
            dispatcher.register(root);
        }
        dispatcher.register(Commands.literal("myriad").requires(source -> !com.myriad.game.intro.Trial.active(source.getServer()))
                // The local GUI intercepts this exact alias. The server tree provides completion.
                .then(Commands.literal("settings").executes(ctx -> 1))
                .then(Commands.literal("duel").requires(src -> src.permissions().hasPermission(
                        net.minecraft.server.permissions.Permissions.COMMANDS_MODERATOR))
                    .then(Commands.literal("create").executes(ctx -> {
                        var server = ctx.getSource().getServer();
                        boolean placed = com.myriad.game.duel.DuelArena.create(server);
                        if (placed) ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component
                                .translatable("message.myriad.duel.created"), true);
                        else ctx.getSource().sendFailure(net.minecraft.network.chat.Component
                                .translatable("message.myriad.duel.cannot_create"));
                        return placed ? 1 : 0;
                    })))
                // 配置类
                .then(MapConfigCommands.buildMobCommand())
                .then(MapConfigCommands.buildObjectiveCommand())
                .then(MapConfigCommands.buildLaneCommand())
                .then(MapConfigCommands.buildBrushCommand())
                // 对局与大厅管理类
                .then(MatchAdminCommands.buildArenaCommand())
                .then(MatchAdminCommands.buildResetCommand())
                .then(MatchAdminCommands.buildModCommand())
                .then(MatchAdminCommands.buildStatusCommand())
                .then(MatchAdminCommands.buildTeamCommand())
                .then(MatchAdminCommands.buildLobbyCommand())
                .then(MatchAdminCommands.buildAiCommand())
                .then(MatchAdminCommands.buildRoomCommand())
                // 玩家与训练操作类
                .then(PlayerActionCommands.buildJiarenCommand())
                .then(PlayerActionCommands.buildCharCommand())
                .then(PlayerActionCommands.buildTrainCommand())
                .then(PlayerActionCommands.buildTutorialCommand())
                .then(PlayerActionCommands.buildExitCommand())
                .then(PlayerActionCommands.buildSupplyCommand())
                .then(PlayerActionCommands.buildGoldCommand())
                // 实机测试与视觉预览类
                .then(PreviewCommands.buildPreviewCommand()));
    }
}
