package com.myriad.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.VisionSystem;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

/** 地图与野怪配置类 `/myriad` 子命令：`mob`、`objective`、`lane`、`brush`。 */
public final class MapConfigCommands {
    private MapConfigCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> buildMobCommand() {
        return Commands.literal("mob")
                .then(Commands.literal("preview")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .executes(ctx -> {
                            int spawned = MonsterManager.previewFixedSpawnPoints(ctx.getSource().getLevel());
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "message.myriad.mob_preview", spawned), false);
                            return spawned;
                        }))
                .then(Commands.literal("spawnpoint")
                        .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                        .then(Commands.literal("set")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("type", StringArgumentType.word())
                                                .suggests((ctx, builder) -> {
                                                    for (MonsterType t : MonsterType.values()) {
                                                        if (t.canUseFixedSpawn()) builder.suggest(t.getId());
                                                    }
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> configureMonsterSpawnPoint(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "type"), false)))))
                        .then(Commands.literal("setlarge")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> configureMonsterSpawnPoint(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), null, true))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            for (var point : MonsterManager.spawnPointInfos()) {
                                                builder.suggest(point.id());
                                            }
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> removeMonsterSpawnPoint(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("list")
                                .executes(ctx -> listMonsterSpawnPoints(ctx.getSource()))))
                .then(Commands.argument("type", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            for (MonsterType t : MonsterType.values()) {
                                builder.suggest(t.getId());
                            }
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            MonsterType type = MonsterType.byId(StringArgumentType.getString(ctx, "type"));
                            if (type == null) {
                                ctx.getSource().sendFailure(Component.translatable("message.myriad.invalid_monster"));
                                return 0;
                            }
                            MonsterManager.spawn((ServerLevel) player.level(), player.blockPosition(), type);
                            return 1;
                        }));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildObjectiveCommand() {
        var command = Commands.literal("objective")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR));
        for (boolean clear : new boolean[] {false, true}) {
            var operation = Commands.literal(clear ? "clear" : "set");
            for (GameManager.SpiritAffinity affinity : GameManager.SpiritAffinity.values()) {
                operation.then(Commands.literal(affinity.id()).executes(ctx -> configureVeinSpawn(
                        ctx.getSource(), false, clear, affinity.slot())));
            }
            operation.then(Commands.literal("large")
                    .then(Commands.argument("slot", IntegerArgumentType.integer(1,
                                    GameManager.LARGE_VEIN_CANDIDATE_COUNT))
                            .executes(ctx -> configureVeinSpawn(ctx.getSource(), true, clear,
                                    IntegerArgumentType.getInteger(ctx, "slot")))));
            command.then(operation);
        }
        return command;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildLaneCommand() {
        var command = Commands.literal("lane")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR));
        for (boolean clear : new boolean[] {false, true}) {
            var operation = Commands.literal(clear ? "clear" : "set");
            operation.then(Commands.literal("crystal")
                    .then(Commands.argument("faction", StringArgumentType.word())
                            .suggests((ctx, builder) -> {
                                builder.suggest("guardian");
                                builder.suggest("destruction");
                                return builder.buildFuture();
                            })
                            .executes(ctx -> configureLaneCrystal(ctx.getSource(), clear,
                                    StringArgumentType.getString(ctx, "faction")))));
            operation.then(Commands.literal("path")
                    .then(Commands.argument("lane", StringArgumentType.word())
                            .suggests((ctx, builder) -> {
                                builder.suggest("top");
                                builder.suggest("mid");
                                builder.suggest("bottom");
                                return builder.buildFuture();
                            })
                            .then(Commands.argument("slot", IntegerArgumentType.integer(1,
                                            LaneSystem.MAX_PATH_POINTS))
                                    .executes(ctx -> configureLanePath(ctx.getSource(), clear,
                                            StringArgumentType.getString(ctx, "lane"),
                                            IntegerArgumentType.getInteger(ctx, "slot"))))));
            operation.then(Commands.literal("tower")
                    .then(Commands.argument("faction", StringArgumentType.word())
                            .suggests((ctx, builder) -> {
                                builder.suggest("guardian");
                                builder.suggest("destruction");
                                return builder.buildFuture();
                            })
                            .then(Commands.argument("lane", StringArgumentType.word())
                                    .suggests((ctx, builder) -> {
                                        builder.suggest("top");
                                        builder.suggest("mid");
                                        builder.suggest("bottom");
                                        return builder.buildFuture();
                                    })
                                    .then(Commands.argument("tier", IntegerArgumentType.integer(1,
                                                    LaneSystem.TOWERS_PER_LANE))
                                            .executes(ctx -> configureLaneTower(ctx.getSource(), clear,
                                                    StringArgumentType.getString(ctx, "faction"),
                                                    StringArgumentType.getString(ctx, "lane"),
                                                    IntegerArgumentType.getInteger(ctx, "tier")))))));
            command.then(operation);
        }
        command.then(Commands.literal("list").executes(ctx -> listLaneLayout(ctx.getSource())));
        command.then(Commands.literal("preview")
                .executes(ctx -> previewLaneShowcase(ctx.getSource(), true))
                .then(Commands.literal("live").executes(ctx -> previewLaneShowcase(ctx.getSource(), true)))
                .then(Commands.literal("static").executes(ctx -> previewLaneShowcase(ctx.getSource(), false)))
                .then(Commands.literal("tower").executes(ctx -> previewTowerShowcase(ctx.getSource())))
                .then(Commands.literal("clear").executes(ctx -> {
                    int removed = LaneSystem.clearPreview(ctx.getSource().getServer().overworld());
                    ctx.getSource().sendSuccess(() -> Component.translatable(
                            "message.myriad.lane_preview_cleared", removed), false);
                    return removed;
                })));
        return command;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildBrushCommand() {
        return Commands.literal("brush")
                .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                .then(Commands.literal("set")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .then(Commands.argument("corner", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            builder.suggest("pos1");
                                            builder.suggest("pos2");
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> configureBrushCorner(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "corner"))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    for (var brush : VisionSystem.brushInfos()) {
                                        builder.suggest(brush.id());
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> removeBrush(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("list").executes(ctx -> listBrushes(ctx.getSource())));
    }

    private static int configureVeinSpawn(CommandSourceStack source, boolean large, boolean clear, int slot)
            throws CommandSyntaxException {
        GameManager manager = GameManager.get();
        if (manager == null) return 0;
        ServerPlayer player = source.getPlayerOrException();
        if (!manager.setSpiritVeinSpawn(large, slot, clear ? null : player.blockPosition())) {
            source.sendFailure(Component.translatable("message.myriad.settings_only_before"));
            return 0;
        }
        Component veinName = large ? Component.translatable("message.myriad.vein_large")
                : Component.translatable("message.myriad.vein_"
                        + GameManager.SpiritAffinity.bySlot(slot).id());
        if (clear) {
            source.sendSuccess(() -> Component.translatable("message.myriad.vein_spawn_cleared",
                    veinName), false);
        } else {
            source.sendSuccess(() -> Component.translatable("message.myriad.vein_spawn_set",
                    veinName, player.getBlockX(), player.getBlockY(), player.getBlockZ()), false);
        }
        return 1;
    }

    private static int previewTowerShowcase(CommandSourceStack source) {
        int spawned = LaneSystem.previewTowerShowcase(source.getLevel());
        if (spawned <= 0) {
            source.sendFailure(Component.translatable("message.myriad.lane_preview_unavailable"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.lane_preview_tower", spawned), false);
        return spawned;
    }

    private static int previewLaneShowcase(CommandSourceStack source, boolean live) {
        int spawned = LaneSystem.previewShowcase(source.getLevel(), live);
        if (spawned <= 0) {
            source.sendFailure(Component.translatable("message.myriad.lane_preview_unavailable"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable(
                live ? "message.myriad.lane_preview_live" : "message.myriad.lane_preview_static", spawned), false);
        return spawned;
    }

    private static int configureBrushCorner(CommandSourceStack source, String name, String cornerId)
            throws CommandSyntaxException {
        int corner = "pos1".equalsIgnoreCase(cornerId) ? 1 : "pos2".equalsIgnoreCase(cornerId) ? 2 : 0;
        ServerPlayer player = source.getPlayerOrException();
        if (corner == 0 || !VisionSystem.setBrushCorner(name, corner, player.blockPosition())) {
            source.sendFailure(Component.translatable("message.myriad.brush_set_failed"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.brush_corner_set",
                name, corner, player.getBlockX(), player.getBlockY(), player.getBlockZ()), false);
        return 1;
    }

    private static int removeBrush(CommandSourceStack source, String name) {
        if (!VisionSystem.removeBrush(name)) {
            source.sendFailure(Component.translatable("message.myriad.brush_remove_failed", name));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.brush_removed", name), false);
        return 1;
    }

    private static int listBrushes(CommandSourceStack source) {
        var brushes = VisionSystem.brushInfos();
        source.sendSuccess(() -> Component.translatable("message.myriad.brush_list", brushes.size()), false);
        for (var brush : brushes) {
            source.sendSuccess(() -> Component.literal("- " + brush.id() + ": "
                    + brush.min().getX() + " " + brush.min().getY() + " " + brush.min().getZ()
                    + " -> " + brush.max().getX() + " " + brush.max().getY() + " " + brush.max().getZ()), false);
        }
        return Math.max(1, brushes.size());
    }

    private static int configureLanePath(CommandSourceStack source, boolean clear, String laneId, int slot)
            throws CommandSyntaxException {
        LaneSystem.Lane lane = LaneSystem.Lane.byId(laneId);
        if (lane == null) {
            source.sendFailure(Component.translatable("message.myriad.lane_invalid"));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();
        boolean success = clear
                ? LaneSystem.clearPathPoint(lane, slot)
                : LaneSystem.setPathPoint(lane, slot, player.blockPosition());
        if (!success) {
            source.sendFailure(Component.translatable("message.myriad.settings_only_before"));
            return 0;
        }
        if (clear) {
            source.sendSuccess(() -> Component.translatable("message.myriad.lane_path_cleared",
                    Component.translatable("lane.myriad." + lane.id()), slot), false);
        } else {
            source.sendSuccess(() -> Component.translatable("message.myriad.lane_path_set",
                    Component.translatable("lane.myriad." + lane.id()), slot,
                    player.getBlockX(), player.getBlockY(), player.getBlockZ()), false);
        }
        return 1;
    }

    private static int configureLaneTower(CommandSourceStack source, boolean clear,
            String factionId, String laneId, int tier) throws CommandSyntaxException {
        Faction faction = LaneSystem.parseFaction(factionId);
        LaneSystem.Lane lane = LaneSystem.Lane.byId(laneId);
        if (faction == null || lane == null) {
            source.sendFailure(Component.translatable("message.myriad.lane_invalid"));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();
        boolean success = clear
                ? LaneSystem.clearTowerPoint(faction, lane, tier)
                : LaneSystem.setTowerPoint(faction, lane, tier, player.blockPosition());
        if (!success) {
            source.sendFailure(Component.translatable("message.myriad.settings_only_before"));
            return 0;
        }
        if (clear) {
            source.sendSuccess(() -> Component.translatable("message.myriad.lane_tower_cleared",
                    faction.displayName(), Component.translatable("lane.myriad." + lane.id()), tier), false);
        } else {
            source.sendSuccess(() -> Component.translatable("message.myriad.lane_tower_set",
                    faction.displayName(), Component.translatable("lane.myriad." + lane.id()), tier,
                    player.getBlockX(), player.getBlockY(), player.getBlockZ()), false);
        }
        return 1;
    }

    private static int configureLaneCrystal(CommandSourceStack source, boolean clear, String factionId)
            throws CommandSyntaxException {
        Faction faction = Faction.byId(factionId);
        if (faction == null) {
            source.sendFailure(Component.translatable("message.myriad.lane_invalid"));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();
        if (player.level() != source.getServer().overworld()) {
            source.sendFailure(Component.translatable("message.myriad.building_overworld_only"));
            return 0;
        }
        boolean success = clear ? LaneSystem.clearCrystalPoint(faction)
                : LaneSystem.setCrystalPoint(faction, player.blockPosition());
        if (!success) {
            source.sendFailure(Component.translatable("message.myriad.settings_only_before"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable(clear ? "message.myriad.crystal_cleared"
                : "message.myriad.crystal_set", faction.displayName(),
                player.getBlockX(), player.getBlockY(), player.getBlockZ()), false);
        return 1;
    }

    private static int configureMonsterSpawnPoint(CommandSourceStack source, String name, String typeId,
            boolean largeRandom) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (player.level() != source.getServer().overworld()) {
            source.sendFailure(Component.translatable("message.myriad.mob_spawnpoint_overworld"));
            return 0;
        }
        MonsterType type = largeRandom ? null : MonsterType.byId(typeId);
        if (!largeRandom && (type == null || !type.canUseFixedSpawn())) {
            source.sendFailure(Component.translatable("message.myriad.invalid_monster"));
            return 0;
        }
        if (!MonsterManager.setSpawnPoint(name, player.blockPosition(), type, largeRandom)) {
            source.sendFailure(Component.translatable("message.myriad.mob_spawnpoint_invalid_name"));
            return 0;
        }
        String shownType = largeRandom ? "large_random" : type.getId();
        source.sendSuccess(() -> Component.translatable("message.myriad.mob_spawnpoint_set",
                name, shownType, player.getBlockX(), player.getBlockY(), player.getBlockZ()), false);
        return 1;
    }

    private static int removeMonsterSpawnPoint(CommandSourceStack source, String name) {
        if (!MonsterManager.removeSpawnPoint(name)) {
            source.sendFailure(Component.translatable("message.myriad.mob_spawnpoint_missing", name));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.mob_spawnpoint_removed", name), false);
        return 1;
    }

    private static int listMonsterSpawnPoints(CommandSourceStack source) {
        var points = MonsterManager.spawnPointInfos();
        if (points.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("message.myriad.mob_spawnpoint_empty"), false);
            return 1;
        }
        source.sendSuccess(() -> Component.translatable("message.myriad.mob_spawnpoint_list", points.size()), false);
        for (var point : points) {
            source.sendSuccess(() -> Component.literal("- " + point.id() + " [" + point.typeId() + "] "
                    + point.pos().getX() + " " + point.pos().getY() + " " + point.pos().getZ()), false);
        }
        return points.size();
    }

    private static int listLaneLayout(CommandSourceStack source) {
        var lines = LaneSystem.layoutLines();
        source.sendSuccess(() -> Component.translatable("message.myriad.lane_layout_list", lines.size()), false);
        for (var line : lines) {
            source.sendSuccess(() -> Component.literal("- " + line.text()), false);
        }
        return Math.max(1, lines.size());
    }
}
