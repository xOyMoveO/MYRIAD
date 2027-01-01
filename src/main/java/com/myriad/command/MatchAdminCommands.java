package com.myriad.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.FullGameReset;
import com.myriad.game.GameManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbyStructureExporter;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.ModState;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.integration.RealmSession;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.VanillaSession;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerLifecycleSystem;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;

/** 对局与大厅管理类 `/myriad` 子命令：`arena`、`reset`、`mod`、`status`、`team`、`lobby`。 */
public final class MatchAdminCommands {
    private MatchAdminCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> buildArenaCommand() {
        return Commands.literal("arena")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.translatable("message.myriad.arena_selected",
                            MatchArena.active().displayName()), false);
                    return 1;
                })
                .then(Commands.argument("mode", StringArgumentType.word())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(List.of("5v5", "3v3"), builder))
                        .executes(ctx -> {
                            var error = MatchArena.selectError(ctx.getSource().getServer(),
                                    StringArgumentType.getString(ctx, "mode"));
                            if (error != null) {
                                ctx.getSource().sendFailure(error);
                                return 0;
                            }
                            ctx.getSource().sendSuccess(() -> Component.translatable("message.myriad.arena_selected",
                                    MatchArena.active().displayName()), true);
                            PlayerDataProvider.broadcastArenaTeams(ctx.getSource().getServer());
                            return 1;
                        }));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildResetCommand() {
        return Commands.literal("reset")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .executes(ctx -> {
                    if (!ModState.isEnabled() || GameManager.get() == null) {
                        ctx.getSource().sendFailure(Component.translatable("message.myriad.reset_requires_mod"));
                        return 0;
                    }
                    var active=GameManager.get();
                    var interrupted=ctx.getSource().getServer().getPlayerList().getPlayers().stream()
                            .filter(player->active.isParticipant(player.getUUID()) && active.getPhase()!=GameManager.Phase.ENDED)
                            .toList();
                    try {
                        FullGameReset.execute(ctx.getSource().getServer());
                    } catch (IOException error) {
                        Myriad.LOGGER.error("Cannot persist full reset generation", error);
                        ctx.getSource().sendFailure(Component.translatable("message.myriad.reset_failed"));
                        return 0;
                    }
                    for(var player:interrupted)player.sendSystemMessage(Component.translatable("message.myriad.admin_interrupted"));
                    ctx.getSource().sendSuccess(() -> Component.translatable("message.myriad.reset_complete"), true);
                    return 1;
                });
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildModCommand() {
        return Commands.literal("mod")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .then(Commands.literal("on").executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    ModState.setEnabled(true, server);
                    PlayerLifecycleSystem.enforceDedicatedServerDistanceCap(server);
                    for (ServerPlayer participant : RealmSession.onlineParticipants(server)) {
                        if (!TrainingGround.isTraining(participant)
                                && !participant.isCreative()
                                && !participant.isSpectator()
                                && (GameManager.get() == null
                                        || !GameManager.get().isParticipant(participant.getUUID()))) {
                            LobbySystem.teleportToLobby(participant);
                        }
                    }
                    PlayerDataProvider.broadcastModState(server);
                    MatchProgress.save(server);
                    return 1;
                }))
                .then(Commands.literal("off").executes(ctx -> {
                    if (!ModState.isEnabled()) {
                        ctx.getSource().sendSuccess(() -> Component.translatable("message.myriad.mod_off"), false);
                        return 1;
                    }
                    var server = ctx.getSource().getServer();
                    if (RealmSession.isManaged()) {
                        var members = RealmSession.onlineMembers(server);
                        RealmSession.closeAllByAdmin(server);
                        members.forEach(p -> p.sendSystemMessage(Component.translatable("message.myriad.mod_disabled_broadcast")));
                        return 1;
                    }
                    TrainingGround.closeAll(server);
                    ModState.setEnabled(false);
                    PlayerLifecycleSystem.restoreDedicatedServerDistances(server);
                    var arena = MatchArena.arenaLevel(server);
                    if (arena != null) LaneSystem.clearPreview(arena);
                    if (GameManager.get() != null) GameManager.get().resetToLobby(server, false);
                    QueueLobby.reset(server);
                    TrainingMode.setEnabled(false);
                    TrainingMode.setNoCooldown(false);
                    TrainingMode.setNoGoldCost(false);
                    TrainingMode.setNoMana(false);
                    PlayerDataProvider.broadcastModState(server);
                    for (var p : server.getPlayerList().getPlayers()) VanillaSession.restore(p);
                    return 1;
                }))
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.translatable(
                            "message.myriad.mod_status",
                            ModState.isEnabled()
                                    ? Component.translatable("message.myriad.mod_on")
                                    : Component.translatable("message.myriad.mod_off")), false);
                    return 1;
                });
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildStatusCommand() {
        return Commands.literal("status").executes(ctx -> {
            GameManager manager = GameManager.get();
            if (manager == null) {
                ctx.getSource().sendFailure(Component.translatable("message.myriad.no_game"));
                return 0;
            }
            ctx.getSource().sendSuccess(() -> LaneSystem.hasCrystals()
                    ? Component.translatable("message.myriad.status_crystal", manager.getPhase().name())
                    : Component.translatable("message.myriad.status", manager.getPhase().name(),
                            manager.getGuardianScore(), manager.getDestructionScore()),
                    false);
            return 1;
        });
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildTeamCommand() {
        return Commands.literal("team")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .then(Commands.argument("faction", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            builder.suggest("guardian");
                            builder.suggest("destruction");
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            ServerPlayer target = ctx.getSource().getPlayerOrException();
                            return assignTeamById(ctx.getSource(), target,
                                    StringArgumentType.getString(ctx, "faction"));
                        })
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
                                    return assignTeamById(ctx.getSource(), target,
                                            StringArgumentType.getString(ctx, "faction"));
                                })));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildLobbyCommand() {
        return Commands.literal("lobby")
                .executes(ctx -> enterLobbyCommand(ctx.getSource()))
                .then(Commands.literal("leave")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> leaveLobbyCommand(ctx.getSource())))
                .then(Commands.literal("rebuild")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> rebuildLobbyCommand(ctx.getSource())))
                .then(Commands.literal("export")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> exportLobbyCommand(ctx.getSource(), null))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> exportLobbyCommand(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))));
    }

    private static int enterLobbyCommand(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!ModState.isEnabled() && !source.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)) {
            source.sendFailure(Component.translatable("message.myriad.lobby_requires_mod"));
            return 0;
        }
        GameManager manager = GameManager.get();
        if (manager != null && manager.isParticipant(player.getUUID())
                && manager.getPhase() != GameManager.Phase.WAITING) {
            source.sendFailure(Component.translatable("message.myriad.lobby_participant"));
            return 0;
        }
        if (TrainingGround.isTraining(player)) {
            return TrainingGround.leave(player) ? 1 : 0;
        }
        if (!LobbySystem.teleportToLobby(player)) {
            source.sendFailure(Component.translatable("message.myriad.lobby_unavailable"));
            return 0;
        }
        return 1;
    }

    private static int leaveLobbyCommand(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!LobbySystem.isInBuiltinLobby(player)) {
            source.sendFailure(Component.translatable("message.myriad.lobby_not_in_builtin"));
            return 0;
        }
        VanillaSession.teleportToSavedOriginOrSpawn(player);
        source.sendSuccess(() -> Component.translatable("message.myriad.lobby_left"), false);
        return 1;
    }

    private static int rebuildLobbyCommand(CommandSourceStack source) {
        ServerLevel lobby = source.getServer().getLevel(LobbyMap.KEY);
        if (lobby == null || !LobbyMap.rebuild(lobby)) {
            source.sendFailure(Component.translatable("message.myriad.lobby_unavailable"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.lobby_rebuilt"), true);
        return 1;
    }

    private static int exportLobbyCommand(CommandSourceStack source, String slug) {
        ServerLevel lobby = source.getServer().getLevel(LobbyMap.KEY);
        if (lobby == null) {
            source.sendFailure(Component.translatable("message.myriad.lobby_unavailable"));
            return 0;
        }
        try {
            LobbyStructureExporter.ExportResult result = LobbyStructureExporter.export(lobby, slug);
            Path worldRoot = source.getServer()
                    .getWorldPath(LevelResource.ROOT)
                    .toAbsolutePath()
                    .normalize();
            String displayPath = result.outputPath().startsWith(worldRoot)
                    ? worldRoot.relativize(result.outputPath()).toString().replace('\\', '/')
                    : result.outputPath().toString();
            source.sendSuccess(() -> Component.translatable(
                    "message.myriad.lobby_exported",
                    result.size().getX(),
                    result.size().getY(),
                    result.size().getZ(),
                    result.blockCount(),
                    displayPath), true);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.translatable("message.myriad.lobby_export_invalid_name",
                    slug == null ? "" : slug));
            return 0;
        } catch (IOException e) {
            Myriad.LOGGER.error("Failed to export lobby structure", e);
            source.sendFailure(Component.translatable("message.myriad.lobby_export_failed",
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            return 0;
        }
    }

    private static int assignTeamById(CommandSourceStack source, ServerPlayer player, String factionId) {
        if (GameManager.get() == null || GameManager.get().getPhase() != GameManager.Phase.WAITING) {
            source.sendFailure(Component.translatable("message.myriad.settings_only_before"));
            return 0;
        }
        Faction faction = Faction.byId(factionId);
        if (faction == null) {
            source.sendFailure(Component.translatable("message.myriad.invalid_faction"));
            return 0;
        }
        PlayerDataProvider.assignTeam(player, faction);
        return 1;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildAiCommand() {
        return Commands.literal("ai")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .then(Commands.literal("report")
                        .executes(ctx -> reportAiTelemetry(ctx.getSource())));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildRoomCommand() {
        return Commands.literal("room")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)
                        || com.myriad.game.lobby.MatchRooms.admin(src.getPlayer()))
                .then(Commands.argument("action", StringArgumentType.greedyString())
                        .suggests((ctx,b) -> SharedSuggestionProvider.suggest(List.of("status","open","restrict",
                                "allow","deny","grant","revoke","appoint","kick","end","close"),b))
                        .executes(ctx -> {
                            var src=ctx.getSource();
                            String result=com.myriad.game.lobby.MatchRooms.manage(src.getServer(),src.getTextName(),
                                    StringArgumentType.getString(ctx,"action"));
                            src.sendSuccess(()->Component.literal(result.isEmpty()?"OK":result),true);
                            return result.isEmpty()?1:0;
                        }));
    }

    private static int reportAiTelemetry(CommandSourceStack source) {
        var server = source.getServer();
        GameManager gm = GameManager.get();
        if (gm == null) {
            source.sendFailure(Component.translatable("message.myriad.no_game"));
            return 0;
        }
        long now = server.overworld().getGameTime();
        Path file = com.myriad.game.ai.AiMatchTelemetry.writeLiveReport(server, gm, now);
        for (String line : com.myriad.game.ai.AiMatchTelemetry.formatChatSummary(server, gm, now)) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        if (file != null) {
            source.sendSuccess(() -> Component.literal("Report saved: " + file), false);
        }
        return 1;
    }
}
