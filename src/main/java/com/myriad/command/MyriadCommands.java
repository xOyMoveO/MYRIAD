package com.myriad.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/** `/myriad` 服务端根命令注册入口，按配置、对局管理、玩家操作三组挂载子命令。 */
public final class MyriadCommands {
    private MyriadCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("myriad")
                // The local GUI intercepts this exact alias. The server tree provides completion.
                .then(Commands.literal("settings").executes(ctx -> 1))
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
