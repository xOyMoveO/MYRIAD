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
import com.myriad.game.lobby.QueueLobby;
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
                    try {
                        FullGameReset.execute(ctx.getSource().getServer());
                    } catch (IOException error) {
                        Myriad.LOGGER.error("Cannot persist full reset generation", error);
                        ctx.getSource().sendFailure(Component.translatable("message.myriad.reset_failed"));
                        return 0;
                    }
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
                    for (ServerPlayer participant : server.getPlayerList().getPlayers()) {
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
                    for (ServerPlayer participant : server.getPlayerList().getPlayers()) {
                        com.myriad.game.TutorialHostStore.offerIfNew(participant);
                    }
                    return 1;
                }))
                .then(Commands.literal("off").executes(ctx -> {
                    if (!ModState.isEnabled()) {
                        ctx.getSource().sendSuccess(() -> Component.translatable("message.myriad.mod_off"), false);
                        return 1;
                    }
                    var server = ctx.getSource().getServer();
                    if (com.myriad.integration.RealmSession.isManaged()) {
                        com.myriad.integration.RealmSession.closeAllByAdmin(server);
                        server.getPlayerList().broadcastSystemMessage(
                                Component.translatable("message.myriad.mod_disabled_broadcast"), false);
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
                .then(Commands.literal("spectate")
                        .executes(ctx -> startSixAiSpectate(ctx.getSource(), "hard"))
                        .then(Commands.argument("difficulty", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(List.of("easy", "normal", "hard"), builder))
                                .executes(ctx -> startSixAiSpectate(ctx.getSource(), StringArgumentType.getString(ctx, "difficulty")))))
                .then(Commands.literal("report")
                        .executes(ctx -> reportAiTelemetry(ctx.getSource())));
    }

    private static int startSixAiSpectate(CommandSourceStack source, String difficultyId) {
        var server = source.getServer();
        com.myriad.game.ai.AiDifficulty diff = com.myriad.game.ai.AiDifficulty.byId(difficultyId);
        if (!ModState.isEnabled()) {
            ModState.setEnabled(true, server);
            PlayerDataProvider.broadcastModState(server);
        }
        if (MatchArena.active() != MatchArena.Mode.DUEL) {
            var err = MatchArena.selectError(server, "3v3");
            if (err != null) {
                source.sendFailure(err);
                return 0;
            }
        }
        GameManager gm = GameManager.get();
        if (gm == null) {
            source.sendFailure(Component.translatable("message.myriad.no_game"));
            return 0;
        }
        if (gm.getPhase() != GameManager.Phase.WAITING) {
            gm.resetToLobby(server, false);
        }
        QueueLobby.reset(server);

        com.myriad.game.ai.AiMatchTelemetry.setFileExportEnabled(true);
        List<com.myriad.game.ai.MatchSeat.Spec> specs = List.of(
                com.myriad.game.ai.MatchSeat.Spec.ai(Faction.GUARDIAN, diff, com.myriad.game.ai.AiStatAssist.NONE, "chixiao"),
                com.myriad.game.ai.MatchSeat.Spec.ai(Faction.GUARDIAN, diff, com.myriad.game.ai.AiStatAssist.NONE, "hanze"),
                com.myriad.game.ai.MatchSeat.Spec.ai(Faction.GUARDIAN, diff, com.myriad.game.ai.AiStatAssist.NONE, "qingluo"),
                com.myriad.game.ai.MatchSeat.Spec.ai(Faction.DESTRUCTION, diff, com.myriad.game.ai.AiStatAssist.NONE, "fenjue"),
                com.myriad.game.ai.MatchSeat.Spec.ai(Faction.DESTRUCTION, diff, com.myriad.game.ai.AiStatAssist.NONE, "luoxia"),
                com.myriad.game.ai.MatchSeat.Spec.ai(Faction.DESTRUCTION, diff, com.myriad.game.ai.AiStatAssist.NONE, "tianxing"));

        if (!gm.startSeatedMatch(server, List.of(), specs)) {
            source.sendFailure(Component.literal("无法开启 6-AI 3v3 对局（请确认 3v3 场地与模组状态就绪）"));
            return 0;
        }

        // Place human spectator(s) into myriad:arena_3v3 overlooking mid lane without interfering with the match.
        ServerLevel arena = MatchArena.arenaLevel(server);
        if (arena != null) {
            var gCrystal = LaneSystem.crystalPoint(Faction.GUARDIAN);
            var dCrystal = LaneSystem.crystalPoint(Faction.DESTRUCTION);
            double cx = 0.0, cy = 76.0, cz = 0.0;
            if (gCrystal != null && dCrystal != null) {
                cx = (gCrystal.getX() + dCrystal.getX()) * 0.5;
                cy = Math.max(gCrystal.getY(), dCrystal.getY()) + 12.0;
                cz = (gCrystal.getZ() + dCrystal.getZ()) * 0.5;
            }
            List<ServerPlayer> spectators = new java.util.ArrayList<>();
            if (source.getEntity() instanceof ServerPlayer sp && !(sp instanceof com.myriad.game.ai.AiHeroPlayer)) {
                spectators.add(sp);
            } else {
                for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                    if (!(sp instanceof com.myriad.game.ai.AiHeroPlayer)) spectators.add(sp);
                }
            }
            for (ServerPlayer viewer : spectators) {
                viewer.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                viewer.teleportTo(arena, cx, cy, cz, java.util.Set.of(), 0.0f, 35.0f, false);
                com.myriad.game.ai.AiMatchRuntime.syncProfilesToViewer(viewer);
            }
        }

        Path dir = com.myriad.game.ai.AiMatchTelemetry.resolveTelemetryDir(server);
        source.sendSuccess(() -> Component.literal(
                "已开启 6-AI 3v3 旁观对局（难度=" + diff.id()
                        + "，守护：赤霄/寒泽/青萝 vs 毁灭：焚诀/落霞/天刑），全局详细数据将自动记录至 " + dir), true);
        return 1;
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
