package com.myriad.client.gui.astral;

import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.SkyView;
import com.myriad.client.render.SkyBattleView;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.TerrainPatch;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.client.state.MinimapClientState;
import com.myriad.network.MinimapProjection;
import com.myriad.client.gui.MatchResultsScreen;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.state.MatchResultsStore;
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
        boolean garden="cherry".equals(System.getenv("MYRIAD_REALMFALL"));
        boolean scenes=System.getenv("MYRIAD_REALMFALL_SCENE")!=null || System.getenv("MYRIAD_REALMFALL_ROLES")!=null;
        if (scenes) client.getInput().resizeWindow(1600,1000);
        if (garden || "1".equals(System.getenv("MYRIAD_CLOUDFORGE"))) {
            var refresh=client.computeOnClient(mc->{
                mc.getLanguageManager().setSelected(scenes && "1".equals(System.getenv("MYRIAD_REALMFALL_EN"))
                        ? "en_us" : "zh_cn");
                return mc.reloadResourcePacks();
            });
            client.waitFor(mc->refresh.isDone() && mc.gui.overlay()==null,400);
            refresh.join();
        }
        if (System.getenv("MYRIAD_REALMFALL") != null) journal(client);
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
                        || VisionSystem.brushInfos().size() != 8) throw new AssertionError("Expected dual bridge arena");
                if (!LobbySystem.teleportToLobby(player)) throw new AssertionError("Lobby unavailable");
                PlayerDataProvider.broadcastModState(server);
                QueueLobby.sync(player);
                var source = server.createCommandSourceStack().withSuppressedOutput();
                for (var command : List.of("time set noon", "weather clear")) server.getCommands().performPrefixedCommand(source, command);
            });
            if (garden && RealmSceneCapture.roster(client,server,host)) return;
            if (garden) {
                skyGarden(client,server,host);
                return;
            }
            if ("1".equals(System.getenv("MYRIAD_CLOUDFORGE"))) {
                cloudforge(client,server,host);
                return;
            }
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

    private static void journal(ClientGameTestContext client) {
        client.waitForScreen(TitleScreen.class);
        client.waitTicks(10);
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-title"));
        client.runOnClient(mc -> {
            String title = com.myriad.client.gui.realm.RealmJournalScreen.t("title").getString();
            var entry = mc.gui.screen().children().stream().filter(AstralButton.class::isInstance)
                    .map(AstralButton.class::cast).filter(b -> b.visible && b.active && b.getMessage().getString().equals(title))
                    .findFirst().orElseThrow(() -> new AssertionError("Missing realm journal"));
            entry.onPress(new net.minecraft.client.input.KeyEvent(257,0,0));
        });
        client.waitForScreen(com.myriad.client.gui.realm.RealmJournalScreen.class);
        for (int tab = 0; tab < 6; tab++) {
            press(client,"tab"+tab);
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-journal-"+tab));
        }
        press(client,"back");
        client.waitForScreen(TitleScreen.class);
        System.out.println("[realmfall-client] PASS title journal, six tabs and back");
    }

    private static void press(ClientGameTestContext client, String id) {
        client.runOnClient(mc -> {
            try {
                var field=com.myriad.client.gui.polish.PanelScreen.class.getDeclaredField("controls");
                field.setAccessible(true);
                var button=(net.minecraft.client.gui.components.Button)((java.util.Map<?,?>)field.get(mc.gui.screen())).get(id);
                if (button==null || !button.active || !button.visible) throw new AssertionError("Inactive " + id);
                button.onPress(new net.minecraft.client.input.KeyEvent(257,0,0));
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
        client.waitTicks(6);
    }

    /** Opt-in combined fixture only, inside the freshly created bundled world. */
    private static void skyGarden(ClientGameTestContext client,MinecraftServer server,UUID host) {
        client.waitTicks(15);
        execute(client,server,()->draft(server,host,GROUPS.getFirst()));
        // Resolving the dual-map arena can load chunks. Never do this from the test thread.
        var selected=server.submit(()->MatchArena.arenaLevel(server));
        client.waitFor(mc->selected.isDone() && ClientDataHolder.phase()==GameManager.Phase.PLAYING
                && mc.level.dimension()==selected.join().dimension(),850);
        client.runOnClient(mc->mc.gui.setScreen(null));
        client.waitTicks(32);
        if (RealmSceneCapture.requested(client,server,host,true)) return;
        var arena=selected.join();
        var root=server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        var garden=new SkyGarden();
        var patch=new RealmTerrain(root.resolve("sky-garden.json"),arena,UUID.randomUUID(),
                SkyGarden.FRONTLINE,garden.cells(),SkyGarden::authorized);
        execute(client,server,()->{
            System.out.println("[realmfall-client] Cherry arena "+arena.dimension());
            if (arena!=server.overworld() || GameManager.combatTempo()!=MatchTempo.CHERRY_V3 || VisionSystem.brushInfos().size()!=8
                    || AiMatchRuntime.aiPlayers().size()!=5) throw new AssertionError("Invalid garden match");
            for (var c:garden.cells()) arena.getChunkAt(c.pos());
            try {
                if (patch.install()!=TerrainPatch.Result.APPLIED) throw new AssertionError("Garden occupied");
            } catch (IOException e) { throw new AssertionError(e); }
        });
        try {
            client.runOnClient(mc->SkyView.showGarden());
            for (int side:new int[]{-1,1}) {
                var path=SkyGarden.route(side);
                var first=path.getFirst();
                execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                        first.x,first.y,first.z,Set.of(),-90*side,-24,true));
                client.waitFor(mc->mc.player.position().distanceToSqr(first)<.5
                        && mc.level.getBlockState(net.minecraft.core.BlockPos.containing(first.add(side,0,0)))
                        .is(net.minecraft.world.level.block.Blocks.QUARTZ_STAIRS),200);
                client.waitTicks(10);
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-garden-entry-"+side));
                var forward=com.mojang.blaze3d.platform.InputConstants.KEY_W;
                client.getInput().holdKey(forward);
                try {
                    client.waitFor(mc->mc.player.getY()>=94.99 && (mc.player.getX()-.5)*side>28,240);
                } finally {
                    client.getInput().releaseKey(forward);
                }
                client.waitTicks(10);
                execute(client,server,()->{
                    var p=server.getPlayerList().getPlayer(host);
                    if (!p.onGround() || p.position().distanceToSqr(path.get(1))>9)
                        throw new AssertionError("Missed garden "+p.position());
                    System.out.println("[realmfall-client] garden landing "+p.position());
                });
            }
            int fov=client.computeOnClient(mc->mc.options.fov().get());
            boolean hide=client.computeOnClient(mc->!mc.gui.hud.isHidden());
            if (hide) client.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F1);
            try {
                client.waitFor(mc->mc.gui.hud.isHidden(),40);
                // Fixed viewpoints are for occlusion and proportion, not route or jump acceptance.
                for (var name:List.of("west","east","altar","plan")) {
                    execute(client,server,()->{
                        var p=server.getPlayerList().getPlayer(host);
                        switch (name) {
                            case "west" -> p.teleportTo(arena,-7.5,103,39.5,Set.of(),-73,8,true);
                            case "east" -> p.teleportTo(arena,37.5,103,29.5,Set.of(),26,9,true);
                            case "altar" -> p.teleportTo(arena,16.5,103,46.5,Set.of(),-90,-12,true);
                            case "plan" -> {
                                p.setGameMode(GameType.SPECTATOR);
                                p.teleportTo(arena,3.5,157,19.5,Set.of(),180,90,true);
                            }
                        }
                    });
                    if (name.equals("plan")) client.runOnClient(mc->mc.options.fov().set(92));
                    client.waitTicks(25);
                    if (name.equals("altar")) client.runOnClient(mc->{
                        if (!SkyView.stoneRendered()) throw new AssertionError("Missing starstone");
                    });
                    System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-garden-"+name));
                }
            } finally {
                client.runOnClient(mc->mc.options.fov().set(fov));
                if (hide) client.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F1);
            }
        } finally {
            client.runOnClient(mc->SkyView.clear());
            execute(client,server,()->{
                GameManager.get().resetToLobby(server,true);
                if (server.getPlayerList().getPlayer(host).level()==arena)
                    throw new AssertionError("Garden still occupied");
                try {
                    if (patch.restore()!=TerrainPatch.Result.CLEAN || !server.saveEverything(true,true,true))
                        throw new AssertionError("Failed garden restore");
                    patch.releaseAfterSave();
                } catch (IOException e) { throw new AssertionError(e); }
            });
        }
        client.waitFor(mc->ClientDataHolder.phase()==GameManager.Phase.WAITING,240);
        System.out.println("[realmfall-client] PASS both garden stairs, return, restore and save");
    }

    private static void fly(ClientGameTestContext client,MinecraftServer server,UUID host) {
        var arena=MatchArena.arenaLevel(server);
        var pad=com.myriad.game.realm.SkyWind.STATIONS.getFirst();
        execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                pad.x,pad.y,pad.z,Set.of(),0,18,true));
        client.waitFor(mc->mc.player.onGround() && mc.player.position().distanceToSqr(pad)<.1
                && SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.RISE,80);
        client.waitTicks(4);
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitTicks(6);
        execute(client,server,()->{
            var p=server.getPlayerList().getPlayer(host);
            System.out.println("[realmfall-client] lift "+p.position()+" grounded="+p.onGround()
                    +" offer="+GameManager.skyBattle().frame(host));
        });
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.GLIDE
                && mc.player.getY()>pad.y+5.5,60);
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.FOLD,60);
        client.waitTicks(18);
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-wing"));
        execute(client,server,()->{
            var p=server.getPlayerList().getPlayer(host);
            System.out.println("[realmfall-client] wind "+pad+" -> "+p.position()+" airborne="+!p.onGround());
            if (p.onGround() || p.getZ()-pad.z<5 || p.getZ()-pad.z>14 || Math.abs(p.getX()-pad.x)>1.5)
                throw new AssertionError("Server wind trajectory "+p.position());
        });
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.NONE,60);
        client.waitFor(mc->mc.player.onGround(),80);
        execute(client,server,()->{
            var p=server.getPlayerList().getPlayer(host);
            if (!p.onGround() || p.getY()<98 || p.getY()>103)
                throw new AssertionError("Off deck "+p.position());
            System.out.println("[realmfall-client] folded and landed "+p.position());
        });
    }

    /** Measure an actual ground-to-court decision. Never assign the objective or force a claimant. */
    private static void templePilot(ClientGameTestContext client, MinecraftServer server, UUID host) {
        execute(client,server,()->{
            var gm=GameManager.get();
            var viewer=server.getPlayerList().getPlayer(host);
            var level=viewer.level();
            viewer.teleportTo(level,-11.5,103,.5,Set.of(),-90,6,true);
            for (var bot:AiMatchRuntime.aiPlayers()) {
                boolean west=gm.factionOf(bot)==com.myriad.game.Faction.GUARDIAN;
                boolean north=bot.seatIndex()%2==0;
                var approach=new com.myriad.game.realm.SkyApproach(north,west);
                var foot=approach.ground(com.myriad.game.realm.SkyApproach.Entry.INNER);
                bot.setPos(foot);
                bot.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                bot.setOnGround(true);
                bot.setHealth(bot.getMaxHealth());
            }
            gm.startSkyTrial();
        });
        client.runOnClient(mc->{
            SkyView.show(new com.myriad.game.realm.SkyApproach(true,true),2,false,0,true);
            SkyView.awaken();
        });
        var arrivals=new HashSet<UUID>();
        for (int pass=0;pass<36;pass++) {
            client.waitTicks(20);
            var observed=server.submit(()->{
                var encounter=GameManager.skyBattle().snapshot();
                for (var bot:AiMatchRuntime.aiPlayers()) {
                    if (bot.position().distanceToSqr(SkyEncounter.CENTER)<=42.25 && arrivals.add(bot.getUUID()))
                        System.out.println("[realmfall-client] AI reached court "+bot.seatIndex()+" "+bot.position());
                }
                System.out.println("[realmfall-client] temple AI "+encounter.phase()+" rings="+encounter.rings()
                        +" shell="+encounter.health()+" channel="+encounter.progress()+" arrivals="+arrivals.size());
                return !arrivals.isEmpty() && encounter.rings().stream().mapToInt(Integer::intValue).sum()<9;
            });
            client.waitFor(mc->observed.isDone(),80);
            if (observed.join()) {
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-ai"));
                System.out.println("[realmfall-client] PASS ground AI reached court and damaged rings");
                return;
            }
        }
        throw new AssertionError("No AI reached and attacked the temple from the ground");
    }

    /** Fixed inspection points. All interactions still use the ordinary server offer and bound key. */
    private static void seventhCourt(ClientGameTestContext client,MinecraftServer server,UUID host) {
        var arena=MatchArena.arenaLevel(server);
        var map=SkyEncounter.layout(false);
        for (var stone:map.stones()) {
            execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                    stone.x,stone.y,stone.z,Set.of(),0,12,true));
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.STONE,60);
            client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()!=Action.STONE,40);
        }
        var gate=map.gate();
        execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                gate.x,gate.y,gate.z,Set.of(),180,0,true));
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.ENTER,60);
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().visitUntil()>0,40);
        client.waitTicks(8);
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-archive"));
        for (var seal:com.myriad.game.realm.SkyCourt.Seal.values()) {
            var spot=map.court().add(seal.x,0,seal.z);
            execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                    spot.x,spot.y,spot.z,Set.of(),seal.x<0?-90:seal.x>0?90:seal.z<0?0:180,0,true));
            client.waitFor(mc->SkyBattleView.current()!=null && (SkyBattleView.current().seals()&seal.bit())!=0,40);
            client.waitTicks(4);
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-archive-"+seal.name()));
        }
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().visitUntil()==0,60);
    }

    private static void skyRings(ClientGameTestContext client,MinecraftServer server,UUID host) {
        var arena=MatchArena.arenaLevel(server);
        execute(client,server,()->GameManager.get().startSkyTrial().guideEnabled(false));
        fly(client,server,host);
        boolean memory="1".equals(System.getenv("MYRIAD_SKY_MEMORY"));
        if (memory) {
            seventhCourt(client,server,host);
            // Let the first updraft settle before placing the camera on the ring markers.
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().tick()
                    >=SkyEncounter.AWAKEN+com.myriad.game.realm.SkyGravity.WINDOW,360);
        }
        for (int i=0;i<3;i++) {
            var target=SkyEncounter.ANCHORS.get(i);
            var action=new Action[]{Action.WEST,Action.EAST,Action.NORTH}[i];
            int index=i;
            int left=3;
            for (int attempt=0;attempt<7 && left>0;attempt++) {
                execute(client,server,()->{
                    var player=server.getPlayerList().getPlayer(host);
                    player.teleportTo(arena,target.x,target.y,target.z+1,Set.of(),180,28,true);
                    player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                });
                client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==action,100);
                if (index==0 && attempt==0) {
                    client.waitTicks(5);
                    System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-rings"));
                }
                client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
                client.waitTicks(8);
                var remaining=server.submit(()->GameManager.skyBattle().snapshot().rings().get(index));
                client.waitFor(mc->remaining.isDone(),40);
                if (remaining.join()==left-1) {
                    left--;
                    System.out.println("[realmfall-client] confirmed K "+action+" "+(3-left));
                } else if (remaining.join()!=left) throw new AssertionError("Unexpected ring health "+remaining.join());
            }
            if (left!=0) throw new AssertionError("Ring still active "+action);
        }
        execute(client,server,()->{
            if (GameManager.skyBattle().snapshot().phase()!=SkyEncounter.Phase.WARDEN)
                throw new AssertionError("Server still shielded");
            server.getPlayerList().getPlayer(host).teleportTo(arena,-6.5,103,.5,Set.of(),-90,15,true);
        });
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().attack()==0,40);
        client.waitTicks(20);
        client.runOnClient(mc -> {
            var bounds = new net.minecraft.world.phys.AABB(SkyEncounter.CENTER, SkyEncounter.CENTER).inflate(2);
            var bodies = mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.pig.Pig.class, bounds);
            if (bodies.size() != 1 || !bodies.getFirst().isInvisible())
                throw new AssertionError("Warden hitbox missing or exposed: " + bodies);
        });
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-sweep"));
        execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                .5,103,-1.5,Set.of(),0,20,true));
        // A warning ending or incoming damage can invalidate an offer in transit. Retry only
        // on a fresh offer, and check authoritative health rather than assuming a key was accepted.
        int hits=0;
        for (int attempt=0;attempt<36 && hits<24;attempt++) {
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.WARDEN
                    && (SkyBattleView.current().impact()<0 || SkyBattleView.current().impact()>8),100);
            int hp=24-hits;
            client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
            client.waitTicks(8);
            var reply=client.computeOnClient(mc->SkyBattleView.current());
            if (reply==null || reply.health()<hp-1 || reply.health()>hp)
                throw new AssertionError("Unexpected Warden response "+reply);
            if (reply.health()==hp-1) hits++;
            else System.out.println("[realmfall-client] Warden offer interrupted "+reply);
        }
        if (hits!=24) throw new AssertionError("Only "+hits+" Warden hits");
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.CLAIM,80);
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().progress()>20,60);
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-core"));
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().phase()==SkyEncounter.Phase.HELD,80);
        if (memory) {
            execute(client,server,()->server.getPlayerList().getPlayer(host).teleportTo(arena,
                    .5,103,-1.5,Set.of(),180,-44,true));
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.RESTART,80);
            client.waitTicks(5);
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-inverted"));
            for (int n=0;n<4;n++) {
                client.waitFor(mc->SkyBattleView.current()!=null && (SkyBattleView.current().restored()
                        || SkyBattleView.current().action()==Action.RESTART),60);
                if (client.computeOnClient(mc->SkyBattleView.current().restored())) break;
                client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
                client.waitTicks(8);
                execute(client,server,()->System.out.println("[realmfall-client] restart response "
                        +GameManager.skyBattle().frame(host)));
            }
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().restored(),40);
            for (int age:new int[]{34,94,131,162,206}) {
                client.waitFor(mc->SkyBattleView.current()!=null
                        && SkyBattleView.current().tick()-SkyBattleView.current().restoredAt()>=age,100);
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-revival-"+age));
            }
        }
        execute(client,server,()->{
            if (!host.equals(GameManager.skyBattle().snapshot().owner())) throw new AssertionError("Wrong holder");
            server.getPlayerList().getPlayer(host).teleportTo(arena,.5,81,.5,Set.of(),0,5,true);
        });
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==Action.MID,80);
        client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().phase()==SkyEncounter.Phase.WARNING,80);
        client.waitTicks(8);
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-deploy"));
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().phase()==SkyEncounter.Phase.FORTRESS,100);
        execute(client,server,()->{
            var objective=GameManager.skyBattle().snapshot();
            if (objective.site()!=SkyEncounter.Site.MID || objective.phase()!=SkyEncounter.Phase.FORTRESS)
                throw new AssertionError("Wrong fortress");
            System.out.println("[realmfall-client] PASS 24 shell hits, claim and deployment");
            GameManager.get().stopSkyTrial();
        });
        client.waitFor(mc->SkyBattleView.current()==null,30);
    }

    private static void skyApproach(ClientGameTestContext client, MinecraftServer server, UUID host) {
        var route = new com.myriad.game.realm.SkyApproach(true, true);
        var arena = MatchArena.arenaLevel(server);
        var root = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        var patch = new com.myriad.game.realm.SkyCity(root,arena,UUID.randomUUID());
        var start = route.ground(com.myriad.game.realm.SkyApproach.Entry.INNER);
        // A spectator position in open air can be reset by the active match before the screenshot.
        var floor = new com.myriad.game.realm.RealmTerrain.Cell(-23,94,-26,
                com.myriad.game.realm.RealmTerrain.Tile.MARBLE);
        var camera = new com.myriad.game.realm.RealmTerrain(root.resolve("sky-camera.json"),arena,UUID.randomUUID(),
                com.myriad.game.realm.SkyApproach.CF1,List.of(floor),floor.pos()::equals);
        execute(client,server,()->{
            for (var cell : patch.cells()) arena.getChunkAt(cell.pos());
            server.getPlayerList().getPlayer(host).teleportTo(arena,start.x,start.y,start.z,Set.of(),90,-38,true);
        });
        client.waitFor(mc -> mc.player.position().distanceToSqr(start)<1,200);
        client.runOnClient(mc -> SkyView.show(route,0,true,60,false));
        client.waitTicks(20);
        System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-warning"));
        client.waitTicks(40);
        execute(client,server,()->{
            try {
                if (!patch.install())
                    throw new AssertionError("Blocked sky approach");
                GameManager.get().startSkyCamps(true, SkyEncounter.AWAKEN);
            } catch (IOException e) { throw new AssertionError(e); }
            server.getPlayerList().getPlayer(host).teleportTo(arena,start.x,start.y,start.z,Set.of(),90,-28,true);
        });
        try {
            client.waitFor(mc -> mc.player.position().distanceToSqr(start)<1
                    && mc.level.getBlockState(net.minecraft.core.BlockPos.containing(start.add(-1,0,0)))
                    .is(net.minecraft.world.level.block.Blocks.QUARTZ_STAIRS),200);
            if ("1".equals(System.getenv("MYRIAD_SKY_EPILOGUE"))) {
                epilogue(client,server,host);
                return;
            }
            for (int quality=0; quality<4; quality++) {
                final int detail=quality;
                client.runOnClient(mc -> {
                    SkyView.show(route,detail,detail==0,0,true);
                    var map=MinimapProjection.of(MinimapClientState.snapshot());
                    if (map==null) throw new AssertionError("No CF-1 calibration");
                    for (var layer : SkyView.Layer.values()) {
                        var pos=layer==SkyView.Layer.GROUND ? start : route.landing();
                        var uv=map.project(pos.x,pos.z);
                        if (!pos.equals(SkyView.target(map,uv[0],uv[1],layer))
                                || SkyView.target(map,uv[0],uv[1],layer==SkyView.Layer.GROUND
                                ? SkyView.Layer.SKY : SkyView.Layer.GROUND)!=null)
                            throw new AssertionError("Incorrect tactical floor");
                    }
                });
                client.waitTicks(16);
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-detail-"+detail));
            }
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-approach"));
            var forward = com.mojang.blaze3d.platform.InputConstants.KEY_W;
            client.getInput().holdKey(forward);
            try {
                client.waitFor(mc -> mc.player.getY()>=94.99 && mc.player.getX() < -28, 240);
            } finally {
                client.getInput().releaseKey(forward);
            }
            client.waitTicks(10);
            execute(client,server,()->{
                var p = server.getPlayerList().getPlayer(host);
                if (!p.onGround() || p.position().distanceToSqr(route.landing())>9)
                    throw new AssertionError("Server did not confirm landing " + p.position());
                System.out.println("[realmfall-client] server landing "+p.position());
                p.teleportTo(arena,p.getX(),p.getY(),p.getZ(),Set.of(),-90,38,true);
            });
            client.waitTicks(15);
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-landing"));
            client.runOnClient(mc -> SkyView.awaken());
            skyRings(client,server,host);
            client.runOnClient(mc -> {
                SkyView.show(route,2,false,0,true);
                SkyView.awaken();
            });
            // Fixed inspection points after the input check. These are not traversal evidence.
            for (var name : List.of("dock","temple","strike","east","overlook")) {
                execute(client,server,()->{
                    var p=server.getPlayerList().getPlayer(host);
                    if (name.equals("overlook")) p.setGameMode(GameType.SPECTATOR);
                    switch (name) {
                        case "dock" -> p.teleportTo(arena,-29.5,99,-17.5,Set.of(),-56,9,true);
                        case "temple", "strike" -> p.teleportTo(arena,-22.5,103,.5,Set.of(),-90,-18,true);
                        case "east" -> p.teleportTo(arena,23.5,103,.5,Set.of(),90,-18,true);
                        case "overlook" -> p.teleportTo(arena,-37,139,41,Set.of(),-137,25,true);
                    }
                });
                client.waitTicks(name.equals("strike") ? 44 : 28);
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-"+name));
            }
            var lookout = net.minecraft.world.phys.Vec3.atBottomCenterOf(floor.pos().above());
            execute(client,server,()->{
                try {
                    if (camera.install()!=com.myriad.game.realm.TerrainPatch.Result.APPLIED)
                        throw new AssertionError("Occupied capture position");
                } catch (IOException e) { throw new AssertionError(e); }
                var p=server.getPlayerList().getPlayer(host);
                p.setGameMode(GameType.ADVENTURE);
                p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                p.teleportTo(arena,lookout.x,lookout.y,lookout.z,Set.of(),106,0,true);
            });
            client.waitFor(mc -> mc.player.position().distanceToSqr(lookout)<.04 && mc.player.onGround(),120);
            for (var form : com.myriad.game.realm.SkyCamps.Form.values()) {
                client.runOnClient(mc -> {
                    SkyView.show(route,2,false,0,true);
                    SkyView.specimen(form);
                });
                client.waitTicks(20);
                client.runOnClient(mc -> {
                    if (mc.player.position().distanceToSqr(lookout)>.04 || !SkyView.rendered(form))
                        throw new AssertionError("Missed specimen "+form+" from "+mc.player.position());
                });
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-"+form.model));
            }
            client.runOnClient(mc->SkyView.clear());
            execute(client,server,()->{
                var p=server.getPlayerList().getPlayer(host);
                p.teleportTo(arena,lookout.x,lookout.y,lookout.z,Set.of(),122,1,true);
                var mobs=arena.getEntitiesOfClass(com.myriad.game.arena.CherryRiftMonsterEntity.class,
                        new net.minecraft.world.phys.AABB(-36,93,-34,-24,104,-22),m->m.skyForm()!=null);
                if (mobs.size()!=2) throw new AssertionError("No sky camp pair "+mobs.size());
                System.out.println("[realmfall-client] active camps "+mobs.stream().map(m->m.skyForm().name()).toList());
            });
            client.waitFor(mc->mc.level.getEntitiesOfClass(com.myriad.game.arena.CherryRiftMonsterEntity.class,
                    new net.minecraft.world.phys.AABB(-36,93,-34,-24,104,-22),m->m.skyForm()!=null).size()==2,80);
            client.waitTicks(15);
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-sky-camp"));
            templePilot(client,server,host);
        } finally {
            client.runOnClient(mc -> SkyView.clear());
            execute(client,server,()->{
                GameManager.get().resetToLobby(server,true);
                if (server.getPlayerList().getPlayer(host).level() == arena)
                    throw new AssertionError("Player still in arena before removal");
                try {
                    if (camera.restore()!=com.myriad.game.realm.TerrainPatch.Result.CLEAN)
                        throw new AssertionError("Unclean capture position");
                    if (!patch.cleanup())
                        throw new AssertionError("Unclean sky approach");
                    if (!server.saveEverything(true,true,true)) throw new AssertionError("Save failed");
                    if (java.nio.file.Files.exists(root.resolve("sky-camera.json"))) camera.releaseAfterSave();
                    patch.releaseAfterSave();
                } catch (IOException e) { throw new AssertionError(e); }
            });
        }
        client.waitFor(mc -> ClientDataHolder.phase()==GameManager.Phase.WAITING,240);
        System.out.println("[realmfall-client] PASS entry, ascent, server landing, return and cleanup");
    }

    private static void epilogue(ClientGameTestContext client,MinecraftServer server,UUID host) {
        var arena=MatchArena.arenaLevel(server);
        var map=SkyEncounter.layout(false);
        execute(client,server,()->GameManager.get().startSkyTrial().guideEnabled(false));
        client.waitTicks(8);
        seventhCourt(client,server,host);
        client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().permits()==7
                && SkyBattleView.current().tick()>=SkyEncounter.AWAKEN+com.myriad.game.realm.SkyGravity.WINDOW,360);
        for (var lever:com.myriad.game.realm.SkyCourt.Lever.values()) {
            var spot=lever.at(map);
            execute(client,server,()->{
                var player=server.getPlayerList().getPlayer(host);
                player.teleportTo(arena,spot.x,spot.y,spot.z,Set.of(),spot.x<0?-90:90,20,true);
                player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            });
            System.out.println("[realmfall-client] checking "+lever);
            client.waitFor(mc->SkyBattleView.current()!=null && SkyBattleView.current().action()==lever.action,100);
            client.waitTicks(3);
            System.out.println("[realmfall-client] "+client.takeScreenshot("sky-"+lever));
            client.getInput().pressKey(com.myriad.MyriadClient.KEY_BATTLEFIELD);
            client.waitFor(mc->SkyBattleView.current()!=null && (SkyBattleView.current().permits()&lever.bit())==0,60);
        }
        eventCards(client,server,host,true);
        System.out.println("[realmfall-client] PASS three permits, sky and ordinary event cards");
    }

    private static void eventCards(ClientGameTestContext client,MinecraftServer server,UUID host,boolean sky) {
        boolean supply=false, lamp=false;
        int seen=0;
        // Use one whole four-card deck after awakening for both appearances.
        int first=sky ? 4 : 0;
        for (int round=first;round<first+4 && (sky || !supply || !lamp);round++) {
            long t=com.myriad.game.arena.CloudforgeEvents.start(round);
            execute(client,server,()->((net.minecraft.world.level.storage.ServerLevelData)server.overworld().getLevelData())
                    .setGameTime(GameManager.get().getMatchStartTime()+t-40));
            client.waitTicks(5);
            var choice=server.submit(()->com.myriad.game.arena.MatchProgress.JSON.toJsonTree(GameManager.cloudforgeEvents())
                    .getAsJsonObject().get("card").getAsInt());
            client.waitFor(mc->choice.isDone(),100);
            int card=choice.join();
            boolean lantern=card>=2;
            if (!sky && (lantern && lamp || !lantern && supply)) continue;
            seen|=1<<card;
            String bank=sky ? ((card&1)==0?"-north":"-south") : "";
            execute(client,server,()->{
                var p=server.getPlayerList().getPlayer(host);
                int index=(card&1)*2+1;
                // Sample the third sweep in the inner lane. The first outer pass can
                // put the observer inside the south staircase when Sky City is present.
                if (sky && lantern) {
                    var data=(net.minecraft.world.level.storage.ServerLevelData)server.overworld().getLevelData();
                    data.setGameTime(GameManager.get().getMatchStartTime()+t+134);
                }
                var pos=lantern ? com.myriad.game.arena.CloudforgeLayout.lamp(index,sky?200:30)
                        : net.minecraft.world.phys.Vec3.atBottomCenterOf(com.myriad.game.arena.CloudforgeLayout.SUPPLY.get(index));
                p.teleportTo(MatchArena.arenaLevel(server),pos.x-4,pos.y,pos.z,Set.of(),-90,lantern?-19:12,true);
            });
            client.waitTicks(66);
            if (sky) {
                client.waitFor(mc->SkyBattleView.current()!=null,60);
                System.out.println("[cloudforge] "+client.takeScreenshot((lantern?"sky-beacon":"sky-pod")+bank));
                execute(client,server,()->GameManager.get().stopSkyTrial());
                client.waitFor(mc->SkyBattleView.current()==null,60);
                client.waitTicks(4);
            }
            System.out.println("[cloudforge] "+client.takeScreenshot((lantern?"cloudforge-lantern":"cloudforge-supply")+bank));
            if (sky) execute(client,server,()->GameManager.get().startSkyTrial(false).guideEnabled(false));
            supply|=!lantern;
            lamp|=lantern;
        }
        if (!supply || !lamp || sky && seen!=15) throw new AssertionError("Incomplete CF-1 event deck");
    }

    private static void cloudforge(ClientGameTestContext client, MinecraftServer server, UUID host) {
        // Both maps have eight zones. Count alone cannot detect a stale map after switching.
        var original = server.submit(VisionSystem::brushInfos);
        client.waitFor(mc -> original.isDone(), 100);
        var cherryBrushes = original.join();
        // Map selection moved into rooms. Set up this isolated match through the same map switch.
        execute(client,server,()-> {
            if (!MatchArena.switchLane(server,true) || !MatchArena.refreshReadiness(server))
                throw new AssertionError("Bundled CF-1 unavailable");
            QueueLobby.sync(server.getPlayerList().getPlayer(host));
        });
        client.runOnClient(mc -> mc.gui.setScreen(null));
        execute(client,server,()->{
            if (!MatchArena.cloudforge() || MatchArena.arenaLevel(server)!=server.getLevel(MatchArena.ARENA_3V3_KEY)
                    || VisionSystem.brushInfos().size()!=8 || VisionSystem.brushInfos().equals(cherryBrushes))
                throw new AssertionError("CF-1 selection");
            if ("1".equals(System.getenv("MYRIAD_SKY_EPILOGUE"))) draft(server,host,GROUPS.getFirst(),"yunsheng");
            else draft(server,host,GROUPS.getFirst());
        });
        client.waitFor(mc -> ClientDataHolder.phase()==GameManager.Phase.PLAYING && mc.level.dimension()==MatchArena.ARENA_3V3_KEY,850);
        client.runOnClient(mc -> mc.gui.setScreen(null));
        client.waitTicks(32);
        execute(client,server,()->{
            var p=server.getPlayerList().getPlayer(host);
            if (GameManager.combatTempo()!=MatchTempo.CLOUDFORGE_V1 || Math.abs(p.getX()+129.5)>7
                    || QueueLobby.snapshot(p).switchable() || AiMatchRuntime.aiPlayers().size()!=5)
                throw new AssertionError("Incorrect battle entry "+p.position());
        });
        if ("1".equals(System.getenv("MYRIAD_REALMFALL"))) {
            if (RealmSceneCapture.requested(client,server,host,false)) return;
            skyApproach(client,server,host);
            return;
        }
        System.out.println("[cloudforge] "+client.takeScreenshot("cloudforge-spawn"));
        execute(client,server,()->{
            var p=server.getPlayerList().getPlayer(host);
            p.teleportTo(MatchArena.arenaLevel(server),.5,81,.5,Set.of(),0,0,true);
        });
        client.waitTicks(40);
        System.out.println("[cloudforge] "+client.takeScreenshot("cloudforge-south"));
        execute(client,server,()->{
            var data=(net.minecraft.world.level.storage.ServerLevelData)server.overworld().getLevelData();
            data.setGameTime(GameManager.get().getMatchStartTime()+3310);
        });
        for (var point : List.of("spring","forge","rift","gate")) {
            execute(client,server,()->{
                var p=server.getPlayerList().getPlayer(host);
                boolean forge=point.equals("forge");
                var arena=MatchArena.arenaLevel(server);
                var north=com.myriad.game.arena.CloudforgeLayout.GATES.get(1);
                boolean closed=!arena.getBlockState(north).isAir();
                if (point.equals("gate"))
                    p.teleportTo(arena,32.5,81,closed?-7.5:8.5,Set.of(),closed?180:0,0,true);
                else p.teleportTo(arena,point.equals("rift")?2.5:forge?-1.5:2.5,point.equals("rift")?79:forge?80:81,point.equals("rift")?-53:forge?34:-25,
                        Set.of(),forge?-24:158,8,true);
            });
            client.waitTicks(25);
            System.out.println("[cloudforge] "+client.takeScreenshot("cloudforge-"+point));
        }
        eventCards(client,server,host,false);
        // End through the normal outro so the integrated server must encode and send the report.
        execute(client, server, () -> GameManager.get().endMatch(Faction.GUARDIAN));
        client.waitFor(mc -> mc.getSingleplayerServer() == server && LobbySystem.isInBuiltinLobby(mc.level)
                && mc.gui.screen() instanceof MatchResultsScreen, 400);
        var history = client.computeOnClient(mc -> MatchResultsStore.archive(mc).read());
        client.waitFor(mc -> history.isDone(), 200);
        var sheet = client.computeOnClient(mc -> MatchResultsStore.latest());
        if (sheet == null || !sheet.hasAi() || sheet.entries().size() != 6 || history.join().stream().noneMatch(game ->
                game.sheet().equals(sheet) && game.report().matches(sheet) && game.mode().equals("cloudforge_ai")))
            throw new AssertionError("Cloudforge results did not round trip through the solo match archive");
        client.runOnClient(mc -> mc.gui.screen().onClose());
        client.waitTicks(6);
        if (client.computeOnClient(mc -> mc.gui.screen() instanceof MatchResultsScreen)) {
            System.out.println("[cloudforge] " + client.takeScreenshot("cloudforge-results"));
            client.runOnClient(mc -> mc.gui.screen().onClose());
        }
        // WAITING can arrive before the dimension change, which closes any open panel.
        client.waitFor(mc -> ClientDataHolder.phase() == GameManager.Phase.WAITING
                && LobbySystem.isInBuiltinLobby(mc.level) && mc.player != null
                && mc.gui.screen() == null && mc.gui.overlay() == null, 300);
        client.runOnClient(mc -> com.myriad.client.LobbyClient.openLobby());
        client.waitFor(mc -> mc.gui.screen() instanceof com.myriad.client.gui.lobby.LobbyScreen
                && com.myriad.client.LobbyClient.snapshot() != null
                && com.myriad.client.LobbyClient.snapshot().switchable(), 200);
        client.waitTicks(6);
        press(client,"modes");
        press(client,"3v3");
        System.out.println("[cloudforge] "+client.takeScreenshot("cherry-select"));
        press(client,"enter");
        client.waitFor(mc -> !com.myriad.client.LobbyClient.snapshot().cloudforge(),200);
        execute(client,server,()->{
            if (MatchArena.selectedTempo()!=MatchTempo.CHERRY_V3 || MatchArena.arenaLevel(server)!=server.overworld()
                    || !VisionSystem.brushInfos().equals(cherryBrushes))
                throw new AssertionError("Failed to restore Cherry arena and brush positions");
        });
        System.out.println("[cloudforge] PASS switch, draft, six seats, results, archive, lobby, Cherry");
    }

    private static void draft(MinecraftServer server, UUID host, List<String> group) {
        draft(server,host,group,group.contains("qingluo") ? "luoxia" : "qingluo");
    }

    static void draft(MinecraftServer server, UUID host, List<String> group, String role) {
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
                    : gm.queueLock(player, role);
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
