package com.myriad.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.myriad.character.CharacterType;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.item.ItemStack;

/** 实机测试与视觉预览统一入口：`/myriad preview <lane|mobs|supplies|health>`。 */
public final class PreviewCommands {
    private PreviewCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> buildPreviewCommand() {
        return Commands.literal("preview")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .then(Commands.literal("health").executes(ctx -> {
                    com.myriad.network.Packets.sendToPlayer(ctx.getSource().getPlayerOrException(),
                            new com.myriad.network.payload.HealthPreviewPayload());
                    return 1;
                }))
                .then(Commands.literal("lane")
                        .executes(ctx -> previewLaneShowcase(ctx.getSource(), true))
                        .then(Commands.literal("live").executes(ctx -> previewLaneShowcase(ctx.getSource(), true)))
                        .then(Commands.literal("static").executes(ctx -> previewLaneShowcase(ctx.getSource(), false)))
                        .then(Commands.literal("tower").executes(ctx -> previewTowerShowcase(ctx.getSource())))
                        .then(Commands.literal("clear").executes(ctx -> {
                            var arena = com.myriad.game.arena.MatchArena.arenaLevel(ctx.getSource().getServer());
                            int removed = arena == null ? 0 : LaneSystem.clearPreview(arena);
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "message.myriad.lane_preview_cleared", removed), false);
                            return removed;
                        })))
                .then(Commands.literal("mobs")
                        .executes(ctx -> {
                            int spawned = MonsterManager.previewFixedSpawnPoints(ctx.getSource().getLevel());
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "message.myriad.mob_preview", spawned), false);
                            return spawned;
                        }))
                .then(Commands.literal("supplies")
                        .executes(ctx -> grantSupplyPreview(ctx.getSource().getPlayerOrException())));
    }

    private static int previewTowerShowcase(CommandSourceStack source) {
        int spawned = LaneSystem.previewTowerShowcase(source.getLevel());
        if (spawned == 0) {
            source.sendFailure(Component.translatable("message.myriad.lane_preview_unavailable"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.lane_preview_tower", spawned), false);
        return spawned;
    }

    private static int previewLaneShowcase(CommandSourceStack source, boolean live) {
        int spawned = LaneSystem.previewShowcase(source.getLevel(), live);
        if (spawned == 0) {
            source.sendFailure(Component.translatable("message.myriad.lane_preview_unavailable"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable(
                live ? "message.myriad.lane_preview_live" : "message.myriad.lane_preview_static", spawned), false);
        return spawned;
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
            if (s.is(ModItems.BLOOD_PILL.get())
                    || s.is(ModItems.MANA_PILL.get())
                    || s.is(ModItems.SPIRIT_SNARE.get())
                    || s.is(ModItems.SCOUT_TOTEM.get())
                    || s.is(ModItems.TRUE_SIGHT_CHARM.get())) {
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        inv.setItem(1, new ItemStack(ModItems.BLOOD_PILL.get(), 3));
        inv.setItem(2, new ItemStack(ModItems.MANA_PILL.get(), 2));
        inv.setItem(3, new ItemStack(ModItems.SPIRIT_SNARE.get(), 5));
        inv.setItem(4, new ItemStack(ModItems.SCOUT_TOTEM.get(), 1));
        inv.setItem(5, new ItemStack(ModItems.TRUE_SIGHT_CHARM.get(), 1));
        inv.setSelectedSlot(1);
        player.setHealth(Math.max(1f, player.getMaxHealth() * 0.65f));
        if (data != null) {
            float maxMana = (float) player.getAttributeValue(ModAttributes.MAX_MANA);
            data.setMana(maxMana * 0.5f);
            PlayerDataProvider.syncToClient(player);
        }
        player.inventoryMenu.broadcastChanges();
        return 1;
    }
}
