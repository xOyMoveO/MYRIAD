package com.myriad.client.gui.astral;

import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;

/** Four scripted skirmishes on a new copy of the bundled dual arena. Never opens an existing save. */
public final class AiEncounterCapture {
    private AiEncounterCapture() {}

    private static final List<List<String>> GROUPS = List.of(
            List.of("luoxia", "cendu", "yingxiao", "keheng", "qinuo"),
            List.of("qingluo", "chixiao", "yike", "fenjue", "jie"),
            List.of("yunsheng", "rivet", "sulan", "shuo", "yinzhe"),
            List.of("xuanchen", "tianxing", "hanze", "lingyuan", "huzuo"));

    private static void execute(ClientGameTestContext client, MinecraftServer server, Runnable action) {
        var future = server.submit(action);
        client.waitFor(mc -> future.isDone(), 200);
        future.join();
    }

    public static void record(ClientGameTestContext client) {
        client.waitForScreen(TitleScreen.class);
        client.getInput().resizeWindow(1280, 800);
        var saves = client.computeOnClient(mc -> mc.getLevelSource().getBaseDir());
        String world;
        try {
            world = BundledWorld.create(saves, "AI encounter");
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
        client.runOnClient(mc -> mc.createWorldOpenFlows().openWorld(world, () -> mc.gui.setScreen(new TitleScreen())));
        client.waitFor(mc -> mc.player != null && mc.level != null && mc.getSingleplayerServer() != null, 1400);
        var host = client.computeOnClient(mc -> mc.player.getUUID());
        var server = client.computeOnClient(mc -> mc.getSingleplayerServer());
        client.waitTicks(30);
        try {
            execute(client, server, () -> {
                var player = server.getPlayerList().getPlayer(host);
                ModState.setEnabled(true, server);
                if (GameManager.get() == null) {
                    GameManager.create();
                    GameManager.get().setServer(server);
                }
                player.setGameMode(GameType.ADVENTURE);
                if (!MatchArena.select(server, "3v3") || MatchArena.selectedTempo() != MatchTempo.CHERRY_V3
                        || VisionSystem.brushInfos().size() != 6) throw new AssertionError("Expected dual bridge arena");
                if (!LobbySystem.teleportToLobby(player)) throw new AssertionError("Lobby unavailable");
                PlayerDataProvider.broadcastModState(server);
                QueueLobby.sync(player);
                var source = server.createCommandSourceStack().withSuppressedOutput();
                for (var command : List.of("time set noon", "weather clear")) server.getCommands().performPrefixedCommand(source, command);
            });
            var roster = new HashSet<String>();
            for (var group : GROUPS) {
                client.waitTicks(15);
                execute(client, server, () -> draft(server, host, group));
                client.waitFor(mc -> ClientDataHolder.phase() == GameManager.Phase.PLAYING
                        && MatchTabOverlay.players().stream().filter(s -> s.ai()).count() == 5, 780);
                client.runOnClient(mc -> mc.gui.setScreen(null));
                execute(client, server, () -> {
                    // Let the normal progression policy spend the earned points before contact.
                    for (var seat : AiMatchRuntime.seats()) {
                        var p = AiMatchRuntime.resolveHero(server, seat.playerId());
                        var data = PlayerDataProvider.get(p);
                        int amount = 0;
                        for (int level = data.getLevel(); level < 8; level++)
                            amount += com.myriad.player.LevelSystem.xpToNext(level);
                        com.myriad.player.LevelSystem.addXp(p, data, amount);
                        p.setHealth(p.getMaxHealth());
                    }
                });
                client.waitTicks(25);
                var before = new HashMap<UUID, AiMatchTelemetry.Actions>();
                execute(client, server, () -> {
                    stage(server);
                    for (var bot : AiMatchRuntime.aiPlayers())
                        before.put(bot.getUUID(), AiMatchTelemetry.actions(bot.getUUID()));
                });
                client.waitTicks(18);
                int row = GROUPS.indexOf(group) + 1;
                System.out.println("[ai-encounter] " + client.takeScreenshot("ai-encounter-" + row + "-a"));
                client.waitTicks(40);
                System.out.println("[ai-encounter] " + client.takeScreenshot("ai-encounter-" + row + "-b"));
                client.waitTicks(40);
                execute(client, server, () -> {
                    int accepted = 0;
                    for (var bot : AiMatchRuntime.aiPlayers()) {
                        var seat = AiMatchRuntime.seat(bot.getUUID());
                        var start = before.get(bot.getUUID());
                        var end = AiMatchTelemetry.actions(bot.getUUID());
                        var actions = new AiMatchTelemetry.Actions(end.skillsLearned() - start.skillsLearned(),
                                end.attributesBought() - start.attributesBought(), end.basics() - start.basics(),
                                end.skills() - start.skills());
                        accepted += actions.basics() + actions.skills();
                        roster.add(seat.lockedCharacterId());
                        System.out.println("[ai-encounter] group=" + row + " hero=" + seat.lockedCharacterId()
                                + " team=" + seat.faction() + " tier=" + seat.difficulty() + " pos=" + bot.position()
                                + " level=" + PlayerDataProvider.get(bot).getLevel() + " hp=" + bot.getHealth() + " inputs=" + actions);
                    }
                    if (accepted == 0) throw new AssertionError("No real combat inputs in group " + row);
                    GameManager.get().resetToLobby(server, false);
                });
                client.waitFor(mc -> ClientDataHolder.phase() == GameManager.Phase.WAITING, 240);
            }
            if (roster.size() != 20) throw new AssertionError("Roster " + roster);
            System.out.println("[ai-encounter] verified 20 AI seats, four scripted skirmishes");
        } finally {
            client.runOnClient(mc -> mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
            client.waitFor(mc -> mc.getSingleplayerServer() == null && mc.level == null && server.isStopped(), 1200);
            client.waitTicks(2);
            client.setScreen(TitleScreen::new);
        }
    }

    private static void draft(MinecraftServer server, UUID host, List<String> group) {
        var player = server.getPlayerList().getPlayer(host);
        var gm = GameManager.get();
        var seats = new ArrayList<MatchSeat.Spec>();
        seats.add(MatchSeat.Spec.human(host, player.getGameProfile().name(), Faction.GUARDIAN));
        for (int i = 0; i < group.size(); i++) {
            seats.add(MatchSeat.Spec.ai(i < 2 ? Faction.GUARDIAN : Faction.DESTRUCTION,
                    AiDifficulty.values()[(i + 1) % 3], AiStatAssist.NONE, group.get(i)));
        }
        if (!gm.startSeatedMatch(server, List.of(player), seats)) throw new AssertionError("Start " + group);
        for (int i = 0; i < 6; i++) {
            var seat = AiMatchRuntime.seat(gm.queueCurrentPicker());
            boolean locked = seat.isAi() ? gm.lockAiPick(seat.playerId(), CharacterType.byId(group.get(seat.seatIndex() - 1)))
                    : gm.queueLock(player, group.contains("qingluo") ? "luoxia" : "qingluo");
            if (!locked) throw new AssertionError("Draft " + group);
        }
    }

    private static void stage(MinecraftServer server) {
        var level = MatchArena.arenaLevel(server);
        // Place the observer behind the friendly line. Only set the start pose, never steer the bots.
        double[][] spots = {{-9.5, 8.5}, {-5.5, 6.5}, {-4.5, 2.5}, {4.5, -2.5}, {6.5, -5.5}, {7.5, -1.5}};
        for (var seat : AiMatchRuntime.seats()) {
            var p = AiMatchRuntime.resolveHero(server, seat.playerId());
            var spot = spots[seat.seatIndex()];
            float yaw = seat.faction() == Faction.GUARDIAN ? -129 : 51;
            if ("yinzhe".equals(seat.lockedCharacterId())) spot = new double[]{-4.5, 4.5};
            if ("shuo".equals(seat.lockedCharacterId())) spot = new double[]{-1.5, 2.5};
            p.teleportTo(level, spot[0], 81, spot[1], Set.of(), yaw, 0, true);
            p.resetFallDistance();
            if (p instanceof AiHeroPlayer ai) {
                // Staging skips the entire trip from the fountain. Discard the
                // old route and delayed frames without changing skills or stats.
                ai.motion().clearLifeState();
                ai.setDeltaMovement(0, 0, 0);
                AiMatchRuntime.controller(seat.playerId()).onRecover(ai, seat);
            }
            p.connection.resetPosition();
        }
    }
}
