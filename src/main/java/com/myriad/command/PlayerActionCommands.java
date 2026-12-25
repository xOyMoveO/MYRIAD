package com.myriad.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.TutorialHostStore;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

/** 玩家与训练操作类 `/myriad` 子命令：`jiaren`、`char`、`train`、`supply`、`gold`。 */
public final class PlayerActionCommands {
    private PlayerActionCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> buildJiarenCommand() {
        return Commands.literal("jiaren")
                .requires(src -> src.getEntity() instanceof ServerPlayer p && TrainingMode.isEnabled(p))
                .then(com.myriad.character.skills.cendu.TideDrill.command())
                .then(com.myriad.character.skills.sulan.SulanDrill.command())
                .then(Commands.literal("create").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    JiarenManager.create(player);
                    return 1;
                }))
                .then(Commands.literal("friendly").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    JiarenManager.createFriendly(player);
                    return 1;
                }))
                .then(Commands.literal("remove").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    JiarenManager.removeNearby(player);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    JiarenManager.removeOwned(player);
                    return 1;
                }));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildCharCommand() {
        return Commands.literal("char")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            for (String id : CharacterType.ids()) {
                                builder.suggest(id);
                            }
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            CharacterType type = CharacterType.byId(StringArgumentType.getString(ctx, "id"));
                            com.myriad.character.CharacterActions.chooseCharacter(player, type);
                            return 1;
                        }));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildTrainCommand() {
        return Commands.literal("train")
                .then(Commands.literal("enter")
                        .executes(ctx -> TrainingGround.enter(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("leave")
                        .executes(ctx -> TrainingGround.leave(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("on")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> toggleLegacyTraining(ctx.getSource(), true)))
                .then(Commands.literal("off")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> toggleLegacyTraining(ctx.getSource(), false)))
                .executes(ctx -> {
                    var source = ctx.getSource();
                    boolean training = source.getEntity() instanceof ServerPlayer p
                            ? TrainingMode.isEnabled(p) : TrainingMode.isEnabled();
                    source.sendSuccess(() -> Component.translatable("message.myriad.train_status", training), false);
                    return 1;
                });
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildExitCommand() {
        return Commands.literal("exit")
                .executes(ctx -> com.myriad.integration.RealmSession.exitPlayer(
                        ctx.getSource().getPlayerOrException()) ? 1 : 0);
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildTutorialCommand() {
        return Commands.literal("tutorial")
                .executes(ctx -> {
                    TutorialHostStore.openFor(ctx.getSource().getPlayerOrException());
                    return 1;
                })
                .then(Commands.literal("prompt")
                        .executes(ctx -> {
                            TutorialHostStore.promptFor(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))
                .then(Commands.literal("status")
                        .executes(ctx -> reportTutorialStatus(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player())
                                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                                .executes(ctx -> reportTutorialStatus(ctx.getSource(),
                                        EntityArgument.getPlayer(ctx, "player")))))
                .then(Commands.literal("reset")
                        .executes(ctx -> resetTutorialStatus(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player())
                                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                                .executes(ctx -> resetTutorialStatus(ctx.getSource(),
                                        EntityArgument.getPlayer(ctx, "player")))));
    }

    private static int reportTutorialStatus(CommandSourceStack source, ServerPlayer target) {
        boolean isNew = TutorialHostStore.isNewPlayer(target.getUUID());
        String status = TutorialHostStore.statusOf(target.getUUID());
        source.sendSuccess(() -> Component.translatable(
                isNew ? "message.myriad.tutorial_status_new" : "message.myriad.tutorial_status_veteran",
                target.getName().getString(), status), false);
        return 1;
    }

    private static int resetTutorialStatus(CommandSourceStack source, ServerPlayer target) {
        TutorialHostStore.resetPlayer(target.getUUID());
        source.sendSuccess(() -> Component.translatable(
                "message.myriad.tutorial_reset", target.getName().getString()), false);
        return 1;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildSupplyCommand() {
        return Commands.literal("supply")
                .then(Commands.literal("buy")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    for (String id : TacticalSupplySystem.supplyIds()) {
                                        builder.suggest(id);
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> TacticalSupplySystem.buy(
                                        ctx.getSource().getPlayerOrException(),
                                        StringArgumentType.getString(ctx, "id")) ? 1 : 0)));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildGoldCommand() {
        return Commands.literal("gold")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            PlayerData data = PlayerDataProvider.get(player);
                            if (data == null) {
                                return 0;
                            }
                            data.setGold(IntegerArgumentType.getInteger(ctx, "amount"));
                            player.sendSystemMessage(Component.translatable("message.myriad.gold_set",
                                    data.getGold()));
                            PlayerDataProvider.syncToClient(player);
                            return 1;
                        }));
    }

    private static int toggleLegacyTraining(CommandSourceStack source, boolean enabled) {
        var manager = GameManager.get();
        if (!ModState.isEnabled() || manager != null && manager.getPhase() != GameManager.Phase.WAITING
                || source.getEntity() instanceof ServerPlayer p && TrainingGround.isTraining(p)) {
            source.sendFailure(Component.translatable("screen.myriad.train.match_running"));
            return 0;
        }
        TrainingMode.setEnabled(enabled);
        for (var player : source.getServer().getPlayerList().getPlayers()) {
            if (!TrainingGround.isTraining(player)) PlayerDataProvider.syncToClient(player);
        }
        source.sendSuccess(() -> Component.translatable(
                enabled ? "message.myriad.train_on" : "message.myriad.train_off"), false);
        return 1;
    }
}
