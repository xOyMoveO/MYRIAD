package com.myriad.client;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.myriad.character.CharacterType;
import com.myriad.MyriadClient;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.MapSignalRequest;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.ServerLevelData;
import org.joml.Vector2f;

/** Opt-in: real queued match rendering and packets, deterministic motion on an isolated flat game-test lane. */
@SuppressWarnings("UnstableApiUsage")
public final class MapMotionCapture {
    static final boolean FRONTLINE = "1".equals(System.getenv("MYRIAD_FRONTLINE_MINIMAP"));
    public static final boolean ENABLED = FRONTLINE || "1".equals(System.getenv("MYRIAD_MAP_PROBE"));
    private static final String[] ROLES = {"tianxing","luoxia","qingluo","shuo","hanze","yingxiao"};
    private static final List<ServerPlayer> seats = new ArrayList<>();
    private static final List<Sample> samples = new ArrayList<>();
    private record Sample(long frame, long map, boolean changed, boolean intel, float ally, float enemy) {}
    private static MinecraftServer arena;
    private static int elapsed, crowdRadius;
    private static boolean sampling, moving, hidden, spread;
    private static long start;
    private static Object lastMap, lastIntel;
    private static float ally, enemy;

    public static void begin() {
        if (!sampling || Minecraft.getInstance().gui.screen() != null) return;
        ally = enemy = Float.NaN;
        start = System.nanoTime();
    }

    public static void pin(GuiGraphicsExtractor g, CharacterType role, float x, float y) {
        if (start == 0 || role == null) return;
        var screen = g.pose().transformPosition(x, y, new Vector2f()).mul(Minecraft.getInstance().getWindow().getGuiScale());
        float screenX = screen.x;
        if (FRONTLINE && (role == CharacterType.LUOXIA || role == CharacterType.SHUO))
            FrontlineMinimap.observe(screen, role == CharacterType.SHUO);
        if (role == CharacterType.LUOXIA) ally = screenX;
        if (role == CharacterType.SHUO) enemy = screenX;
    }

    public static void end() {
        if (start == 0) return;
        long cost = System.nanoTime()-start;
        start = 0;
        var net = MinimapClientState.snapshot();
        var view = MinimapClientState.intel();
        var frame = view == null ? null : view.frame();
        samples.add(new Sample(Minecraft.getInstance().getFrameTimeNs(), cost, net != lastMap, frame != lastIntel, ally, enemy));
        lastMap = net;
        lastIntel = frame;
    }

    static void run(ClientGameTestContext client) {
        int scale = client.computeOnClient(mc -> mc.options.guiScale().get());
        var previous = client.computeOnClient(mc -> HudLayoutConfig.state(HudLayoutConfig.Element.MINIMAP));
        int rotate = client.computeOnClient(mc -> Option.MAP_ROTATE.value());
        int portraits = client.computeOnClient(mc -> Option.MAP_PORTRAITS.value());
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            client.getInput().resizeWindow(1710, 960);
            client.runOnClient(mc -> { mc.options.guiScale().set(3); mc.resizeGui(); });
            if (FRONTLINE) client.runOnClient(mc -> {
                Option.MAP_ROTATE.set(0);
                Option.MAP_PORTRAITS.set(100);
                HudLayoutConfig.setTransient(HudLayoutConfig.Element.MINIMAP, 1, 0, 1, true);
            });
            server.runOnServer(MapMotionCapture::setup);
            client.waitFor(mc -> MinimapClientState.intel() != null && mc.gui.screen() == null, 300);
            // Let the client sync the synthetic world's clock, then require a complete authorized frame.
            client.waitTicks(62);
            client.waitFor(mc -> MinimapClientState.intel() != null && !MinimapClientState.intel().frame().enemies().isEmpty(), 100);
            server.runOnServer(mc -> {
                var player = seats.getFirst();
                var v = com.myriad.game.signal.TacticalMap.versionFor(player);
                if (!TeamSignals.request(player, FRONTLINE ? FrontlineMinimap.crabSignal(v) : new MapSignalRequest(v, .5, .81, 6))) throw new AssertionError("signal");
            });
            client.waitTicks(5);
            if (FRONTLINE) client.runOnClient(mc -> FrontlineMinimap.checkSignal());
            System.out.println("[map-probe] "+client.takeScreenshot(name("compact-field")));
            client.runOnClient(mc -> {
                var w = mc.getWindow();
                var slot = HudLayoutConfig.Element.MINIMAP;
                System.out.println("[map-probe] "+w.getWidth()+"x"+w.getHeight()+" scale="+w.getGuiScale()
                        +" box="+HudGeometry.at(slot,HudLayoutConfig.state(slot),w.getGuiScaledWidth(),w.getGuiScaledHeight())
                        +" data="+MinimapClientState.snapshot().markers().size()+" enemies="+(MinimapClientState.intel()==null?-1:MinimapClientState.intel().frame().enemies().size()));
            });
            server.runOnServer(mc -> moving = true);
            client.waitTicks(42);
            client.takeScreenshot(name("compact-wave"));
            for (int phase = 0; phase < (FRONTLINE ? 4 : 3); phase++) {
                int n = phase;
                if (FRONTLINE) {
                    boolean isolated = n == 3;
                    int guiScale = isolated ? 3 : n+2;
                    if (isolated) server.runOnServer(s -> spread = true);
                    client.runOnClient(mc -> { mc.options.guiScale().set(guiScale); mc.resizeGui(); });
                    client.waitTicks(isolated ? 14 : 5);
                    client.runOnClient(mc -> FrontlineMinimap.measure(mc, guiScale, isolated));
                    client.takeScreenshot(isolated ? "frontline-spread" : "frontline-gui-"+guiScale);
                }
                client.runOnClient(mc -> { samples.clear(); sampling = true; });
                client.waitTicks(80);
                client.runOnClient(mc -> {
                    sampling = false;
                    report(n);
                    if (FRONTLINE) FrontlineMinimap.results(samples.size());
                });
            }
            server.runOnServer(mc -> { moving = false; hidden = true; });
            client.waitFor(mc -> MinimapClientState.intel() != null && MinimapClientState.intel().frame().enemies().stream()
                    .noneMatch(v -> v.role().equals("shuo")), 40);
            client.runOnClient(mc -> {samples.clear(); sampling = true;});
            client.waitTicks(10);
            client.runOnClient(mc -> {
                sampling = false;
                if (samples.isEmpty() || samples.stream().anyMatch(s -> Float.isFinite(s.enemy)))
                    throw new AssertionError("Removed contact rendered");
                System.out.println("[map-probe] hidden frames="+samples.size()+" enemy portraits=0");
            });
            variants(client);
            if (!FRONTLINE) {
                for (int radius : new int[]{9, 2}) {
                    server.runOnServer(mc -> { hidden = false; crowdRadius = radius; });
                    client.waitTicks(16);
                    client.waitFor(mc -> MinimapClientState.intel() != null
                            && MinimapClientState.intel().frame().enemies().size() == 3, 60);
                    System.out.println("[map-probe] " + client.takeScreenshot(radius == 9
                            ? "compact-symbols" : "compact-counts"));
                }
            }

            server.runOnServer(mc -> {
                for (var actor:seats.subList(1, seats.size())) {
                    mc.getPlayerList().getPlayersByUUID().remove(actor.getUUID());
                    actor.level().removePlayerImmediately(actor, Entity.RemovalReason.DISCARDED);
                }
                seats.clear(); arena = null;
            });
            client.getInput().resizeWindow(854, 480);
        } finally {
            sampling = false;
            client.runOnClient(mc -> {
                if (FRONTLINE) {
                    ClientPreferences.get().put(HudLayoutConfig.Element.MINIMAP, previous);
                    Option.MAP_ROTATE.set(rotate);
                    Option.MAP_PORTRAITS.set(portraits);
                }
                mc.options.guiScale().set(scale);
                mc.resizeGui();
            });
            lastMap = lastIntel = null;
            arena = null;
            samples.clear();
            seats.clear();
        }
    }

    private static String name(String shot) {
        return FRONTLINE ? "frontline-" + shot : shot;
    }

    private static void variants(ClientGameTestContext client) {
        var settings = Map.of(Option.MAP_LOW, 1, Option.MAP_ROTATE, 1, Option.MAP_PALETTE, 2, Option.MAP_TOGGLE, 0);
        var old = new EnumMap<Option, Integer>(Option.class);
        var slot = HudLayoutConfig.Element.MINIMAP;
        var state = client.computeOnClient(mc -> HudLayoutConfig.state(slot));
        try {
            client.runOnClient(mc -> {
                for (var key:settings.keySet()) old.put(key, key.value());
                ClientPreferences.get().updateOptions(settings);
                HudLayoutConfig.setTransient(slot, .95f, .1f, 1.25f, true);
                mc.player.setYRot(30);
            });
            client.waitTicks(3);
            client.takeScreenshot(name("compact-rotated"));
            client.getInput().holdKey(options -> MyriadClient.KEY_TACTICAL_MAP);
            try {
                client.waitTicks(6);
                boolean open = client.computeOnClient(mc -> TacticalMapInput.isOpen());
                System.out.println("[map-probe] expanded="+open+" focused="+client.computeOnClient(Minecraft::isWindowActive));
                if (!open) throw new AssertionError("Bound map key did not open");
                if (FRONTLINE) client.runOnClient(mc -> FrontlineMinimap.checkArea(TacticalMapInput.area()));
                client.takeScreenshot(name("compact-expanded"));
            } finally {
                client.getInput().releaseKey(options -> MyriadClient.KEY_TACTICAL_MAP);
            }
            client.waitTicks(2);
            if (client.computeOnClient(mc -> TacticalMapInput.isOpen())) throw new AssertionError("Map still open");
        } finally {
            client.runOnClient(mc -> {
                ClientPreferences.get().put(slot, state);
                ClientPreferences.get().updateOptions(old);
            });
        }
    }

    private static void report(int index) {
        int n = samples.size();
        if (n<30) throw new AssertionError("Only "+n+" samples");
        long[] total = samples.stream().mapToLong(Sample::frame).sorted().toArray();
        long[] costs = samples.stream().mapToLong(Sample::map).sorted().toArray();
        int a = 0, b = 0, fa = 0, fb = 0;
        float da = 0, db = 0;
        for (int i = 1; i<n; i++) {
            var prev = samples.get(i-1); var next = samples.get(i);
            float ax = Math.abs(next.ally-prev.ally), bx = Math.abs(next.enemy-prev.enemy);
            if (Float.isFinite(ax)) { fa++; if (ax>.001) a++; da = Math.max(da, ax); }
            if (Float.isFinite(bx)) { fb++; if (bx>.001) b++; db = Math.max(db, bx); }
        }
        System.out.printf(Locale.ROOT,"[map-probe] #%d n=%d frames_us=%d/%d/%d map_us=%d/%d/%d updates=%d/%d ally=%d/%d enemy=%d/%d peak_px=%.3f/%.3f%n",
                index, n, total[n/2]/1000, total[n*95/100]/1000, total[n*99/100]/1000, costs[n/2]/1000, costs[n*95/100]/1000, costs[n*99/100]/1000,
                samples.stream().filter(Sample::changed).count(), samples.stream().filter(Sample::intel).count(), a, fa, b, fb, da, db);
        // At this fixture's speed even a five-tick enemy update travels only about two pixels.
        if (FRONTLINE && (da > 8 || db > 8 || a < fa/2 || b < fb/2))
            throw new AssertionError("Portrait jumped across a crowded group or stopped following motion");
        if (fa != n-1 || fb != n-1 || a == 0 || b == 0) throw new AssertionError("Expected two moving, visible portraits");
    }

    private static void setup(MinecraftServer server) {
        elapsed = crowdRadius = 0;
        moving = hidden = spread = false;
        var level = server.overworld();
        var owner = server.getPlayerList().getPlayers().getFirst();
        ((ServerLevelData)level.getLevelData()).setGameTime(2000);
        ModState.setEnabled(true);
        int width = FRONTLINE ? 142 : 78;
        int extent = FRONTLINE ? 45 : 34;
        for (int x = -width; x<=width; x++) for (int z = -extent; z<=extent; z++)
            level.setBlock(new BlockPos(x, FRONTLINE ? 80 : 79, z), Blocks.SMOOTH_STONE.defaultBlockState(), 2);
        var tempo = FRONTLINE ? FrontlineMinimap.select(server) : GameManager.combatTempo();
        UUID round = UUID.randomUUID();
        var match = MatchProgress.JSON.toJsonTree(new GameManager()).getAsJsonObject();
        match.addProperty("queueRound", round.toString());
        match.addProperty("phase","PLAYING");
        match.addProperty("matchStartTime", 2000-tempo.firstWaveTicks());
        if (FRONTLINE) {
            match.addProperty("tempo", tempo.name());
            match.addProperty("spiritVeinsEnabled", false);
        }
        for (int i = 0; i<6; i++) {
            var p = owner;
            if (i>0) {
                var profile = new GameProfile(new UUID(7, i),"MapSeat"+i);
                p = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
                p.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), p,
                        CommonListenerCookie.createInitial(profile, false)) {
                    @Override public void send(Packet<?> packet) {}
                };
                p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
                p.setPos(.5, FRONTLINE ? 81 : 80, .5);
                server.getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
                owner.connection.send(com.myriad.game.ai.AiMatchRuntime.createUnlistedPlayerInfoPacket(List.of(p)));
                level.addNewPlayer(p);
            }
            p.setGameMode(GameType.ADVENTURE);
            var team = i<3 ? Faction.GUARDIAN : Faction.DESTRUCTION;
            var id = p.getUUID().toString();
            var data = PlayerDataProvider.get(p);
            data.beginQueueRound(round); data.setFaction(team); data.setCharacterId(ROLES[i]);
            match.getAsJsonObject("factions").addProperty(id, team.getName());
            match.getAsJsonArray("queueRoster").add(id);
            match.getAsJsonArray("pickOrder").add(id);
            match.getAsJsonObject("charPicks").addProperty(ROLES[i], id);
            match.getAsJsonObject("queueNames").addProperty(id, p.getGameProfile().name());
            seats.add(p);
        }
        GameManager.restore(match, server);
        owner.teleportTo(level, .5, FRONTLINE ? 81 : 80, .5, Set.of(), 0, 12, true);
        for (var p:seats) com.myriad.character.CharacterActions.applyChosenCharacter(p, PlayerDataProvider.get(p));
        PlayerDataProvider.syncToClient(owner);
        if (!FRONTLINE) activateLegacy();
        arena = server;
        ServerTickEvents.START_SERVER_TICK.register(MapMotionCapture::step);
        step(server);
    }

    private static void activateLegacy() {
        MapSystem.activate(new MapSystem.Layout(Map.of(1, new BlockPos(-80, 80, -61), 2, new BlockPos(80, 80, -61),
                3, new BlockPos(80, 80, 61), 4, new BlockPos(-80, 80, 61)), Identifier.parse("myriad:minimap/maps/cherry_rift_frontline_3v3_v2")));
        LaneSystem.activateLayout(LaneSystem.decodeLayout(JsonParser.parseString("""
                {"enabledLanes":["mid"],"towerTiers":[1,2],"paths":{"mid":[
                  {"slot":1,"x":-68,"y":80,"z":20},{"slot":2,"x":-30,"y":80,"z":20},
                  {"slot":3,"x":0,"y":80,"z":0},{"slot":4,"x":30,"y":80,"z":-20},{"slot":5,"x":68,"y":80,"z":-20}]},
                "towers":[{"x":-25,"y":80,"z":20,"faction":"guardian","lane":"mid","tier":1},
                  {"x":-50,"y":80,"z":20,"faction":"guardian","lane":"mid","tier":2},
                  {"x":25,"y":80,"z":-20,"faction":"destruction","lane":"mid","tier":1},
                  {"x":50,"y":80,"z":-20,"faction":"destruction","lane":"mid","tier":2}],
                "crystals":[{"x":-68,"y":80,"z":20,"faction":"guardian"},{"x":68,"y":80,"z":-20,"faction":"destruction"}],
                "fountains":[{"x":-72,"y":80,"z":22,"faction":"guardian"},{"x":72,"y":80,"z":-22,"faction":"destruction"}]}
                """).getAsJsonObject(),false));
        MonsterManager.activateSpawns(MonsterManager.decodeSpawns(JsonParser.parseString("""
                {"points":[{"x":-38,"y":80,"z":-12,"id":"small","type":"frost_hare"},
                  {"x":40,"y":80,"z":19,"id":"fox","type":"dusk_fox"},{"x":0,"y":80,"z":40,"id":"boss","type":"large_random"}]}
                """).getAsJsonObject()));
    }

    private static void step(MinecraftServer server) {
        if (server != arena) return;
        double x = moving ? Math.abs(++elapsed%120-60)*.4-12 : -10;
        int y = FRONTLINE ? 81 : 80;
        // Keep the measured ally clear of portrait deconfliction at the larger terrain extent.
        seats.get(1).setPos(FRONTLINE ? x-59.5 : x+.5, y, FRONTLINE ? -17.5 : -25.5);
        if (spread) seats.get(2).setPos(-65.5, y, 23.5);
        else seats.get(2).setPos(FRONTLINE ? -4.5 : -19.5, y, 2.5);
        seats.get(3).setPos(hidden?93:.5-x, y, spread ? 37.5 : 27.5);
        seats.get(4).setPos(22.5, y, 3.5);
        seats.get(5).setPos(24.5, y, 6.5);
        if (crowdRadius > 0) {
            for (int i = 1; i < seats.size(); i++) {
                double angle = i * Math.PI * 2 / (seats.size() - 1);
                seats.get(i).setPos(.5 + crowdRadius * Math.cos(angle), y, .5 + crowdRadius * Math.sin(angle));
            }
        }
        seats.get(3).setInvisible(hidden);
        for (var p:seats) {
            p.setHealth(p.getMaxHealth() * (crowdRadius > 0 && p == seats.get(1) ? .2f : 1));
            if (p != seats.getFirst()) p.setYRot(elapsed*2);
        }
    }
}
