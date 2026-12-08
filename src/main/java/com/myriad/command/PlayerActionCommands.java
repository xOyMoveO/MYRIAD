package com.myriad.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

/** 玩家与训练操作类 `/myriad` 子命令：`jiaren`、`char`、`train`、`supply`、`gold`。 */
public final class PlayerActionCommands {
    private PlayerActionCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> buildJiarenCommand() {
        return Commands.literal("jiaren")
                .requires(src -> src.getEntity() instanceof ServerPlayer p && TrainingMode.isEnabled(p))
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
                                        StringArgumentType.getString(ctx, "id")) ? 1 : 0)))
                .then(Commands.literal("preview")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> grantSupplyPreview(ctx.getSource().getPlayerOrException())));
    }

    /** 实机验收快捷场景：确保可战斗态与已选角色、将 5 种战术补给放入快捷栏 2-6 格（丹药合计 5 瓶不超限），并预设非满血/非满蓝以便直接右键使用。 */
    private static int grantSupplyPreview(ServerPlayer player) {
        if (!TrainingGround.canFight(player)) {
            if (!TrainingGround.enter(player)) {
                TrainingMode.setEnabled(true);
            }
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null && (data.getCharacterId() == null || data.getCharacterId().isBlank())) {
            com.myriad.character.CharacterActions.chooseCharacter(player, CharacterType.byId("shuo"));
            data = PlayerDataProvider.get(player);
        }
        TacticalSupplySystem.clearRegeneration(player);
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var s = inv.getItem(i);
            if (s.is(com.myriad.registry.ModItems.BLOOD_PILL.get())
                    || s.is(com.myriad.registry.ModItems.MANA_PILL.get())
                    || s.is(com.myriad.registry.ModItems.SPIRIT_SNARE.get())
                    || s.is(com.myriad.registry.ModItems.SCOUT_TOTEM.get())
                    || s.is(com.myriad.registry.ModItems.TRUE_SIGHT_CHARM.get())) {
                inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
            }
        }
        inv.setItem(1, new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.BLOOD_PILL.get(), 3));
        inv.setItem(2, new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.MANA_PILL.get(), 2));
        inv.setItem(3, new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.SPIRIT_SNARE.get(), 5));
        inv.setItem(4, new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.SCOUT_TOTEM.get(), 1));
        inv.setItem(5, new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.TRUE_SIGHT_CHARM.get(), 1));
        inv.setSelectedSlot(1);
        player.setHealth(Math.max(1f, player.getMaxHealth() * 0.65f));
        if (data != null) {
            float maxMana = (float) player.getAttributeValue(com.myriad.registry.ModAttributes.MAX_MANA);
            data.setMana(maxMana * 0.5f);
            PlayerDataProvider.syncToClient(player);
        }
        player.inventoryMenu.broadcastChanges();
        return 1;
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
