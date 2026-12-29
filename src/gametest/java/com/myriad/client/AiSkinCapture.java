package com.myriad.client;

import com.myriad.character.CharacterType;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.AiHeroSkins;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.HeroSkinSync;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** Real integrated matches and production tab/skin packets on a disposable synthetic range. */
@SuppressWarnings("UnstableApiUsage")
final class AiSkinCapture {
    private static final double X = 336.5, Y = 144, Z = 96.5;
    private static final int WIDTH = 3200, HEIGHT = 960;
    private record Subject(UUID id, String role, boolean ai, Vec3 feet) {}
    private record Camera(CameraType view, int fov, boolean hidden, int width, int height) {}

    private AiSkinCapture() {}

    static void record(ClientGameTestContext client) {
        require(AiHeroPool.POOL.size() == 20, "expected four groups of five heroes");
        int saved = client.computeOnClient(mc -> Option.HERO_SKIN.value());
        var previous = client.computeOnClient(mc -> new Camera(mc.options.getCameraType(), mc.options.fov().get(),
                mc.gui.hud.isHidden(), mc.getWindow().getScreenWidth(), mc.getWindow().getScreenHeight()));
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            client.getInput().resizeWindow(WIDTH, HEIGHT);
            client.runOnClient(mc -> Option.HERO_SKIN.set(1));
            server.runOnServer(AiSkinCapture::setup);
            var host = client.computeOnClient(mc -> mc.player.getUUID());
            var fixture = server.computeOnServer(ArenaFixtureChecks.Suite::new);
            try {
                for (int i = 0; i < 4; i++) {
                    var group = AiHeroPool.POOL.subList(i * 5, i * 5 + 5);
                    photograph(client, server, host, group, null, "group-" + (i + 1));
                }
                // The same camera and character as group 1, this time with a non-AI remote
                // player in the centre. Its vanilla profile is deliberately unlisted too.
                UUID human = server.computeOnServer(s -> {
                    var peer = fixture.player(51);
                    s.getPlayerList().getPlayer(host).connection.send(
                            AiMatchRuntime.createUnlistedPlayerInfoPacket(List.of(peer)));
                    return peer.getUUID();
                });
                photograph(client, server, host, AiHeroPool.POOL.subList(0, 5), human, "human-control");
            } finally {
                server.runOnServer(s -> {
                    if (GameManager.get().getPhase() != GameManager.Phase.WAITING)
                        GameManager.get().resetToLobby(s, false);
                    fixture.removePlayers();
                });
            }
            System.out.println("[ai-skins] PASS 20 roles, local player and unlisted remote human control");
        } finally {
            client.runOnClient(mc -> {
                Option.HERO_SKIN.set(saved);
                mc.options.setCameraType(previous.view());
                mc.options.fov().set(previous.fov());
                if (mc.gui.hud.isHidden() != previous.hidden()) mc.gui.hud.toggle();
            });
            client.getInput().resizeWindow(previous.width(), previous.height());
        }
    }

    static void startBuildMatch(MinecraftServer server, UUID host) {
        setup(server);
        draft(server, host, AiHeroPool.POOL.subList(0, 5), null);
    }

    private static void setup(MinecraftServer server) {
        // Copy only the five required arena inputs into this newly generated world.
        // Keep the integrated connection and its player data alive throughout all rounds.
        var base = server.getWorldPath(LevelResource.ROOT).resolve("myriad_arenas/3v3");
        try {
            Files.createDirectories(base);
            for (String name : List.of("lane_layout", "monster_spawns", "brush_zones", "vein_spawns", "minimap")) {
                String file = "myriad_" + name + ".json";
                try (var stream = AiSkinCapture.class.getResourceAsStream("/arena-fixture/myriad_arenas/3v3/" + file)) {
                    require(stream != null, "missing fixture " + file);
                    Files.copy(stream, base.resolve(file), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException ex) {
            throw new AssertionError("Cannot prepare synthetic 3v3 layout", ex);
        }
        var level = server.overworld();
        for (int x = 256; x <= 416; x++) for (int z = 50; z <= 78; z++)
            level.setBlock(new BlockPos(x, 63, z), Blocks.STONE.defaultBlockState(), 2);
        // A high, unobstructed platform keeps the lane and its structures out of frame.
        // Neutral matte backdrop, open sky and an invisible strip of fill light.
        var origin = BlockPos.containing(X, Y, Z);
        for (int x = -15; x <= 15; x++) {
            for (int z = -10; z <= 5; z++)
                level.setBlock(origin.offset(x, -1, z), Blocks.SMOOTH_STONE.defaultBlockState(), 2);
            for (int y = 0; y <= 7; y++)
                level.setBlock(origin.offset(x, y, 5), Blocks.POLISHED_ANDESITE.defaultBlockState(), 2);
            if (x % 2 == 0) level.setBlock(origin.offset(x, 2, -1), Blocks.LIGHT.defaultBlockState(), 2);
        }
        var source = server.createCommandSourceStack().withSuppressedOutput();
        for (String command : List.of("time set noon", "weather clear", "gamerule minecraft:advance_time false"))
            server.getCommands().performPrefixedCommand(source, command);
        ModState.setEnabled(true, server);
        PlayerDataProvider.broadcastModState(server);
        require(MatchArena.select(server, "3v3") && MatchArena.arenaLevel(server) == level, "synthetic arena selection");
    }

    private static void photograph(ClientGameTestContext client, TestServerContext server, UUID host,
                                   List<CharacterType> group, UUID peer, String name) {
        var row = server.computeOnServer(s -> draft(s, host, group, peer));
        client.waitFor(mc -> ClientDataHolder.phase() == GameManager.Phase.PLAYING
                && MatchTabOverlay.players().size() == 6, 800);
        client.runOnClient(mc -> {
            mc.gui.setScreen(null);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.fov().set(30);
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
        });
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayer(host);
            player.teleportTo(s.overworld(), X, Y, Z - 4.65, Set.of(), 0, 8, true);
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            for (var subject : row) {
                var actor = AiMatchRuntime.resolveHero(s, subject.id());
                require(actor != null && (actor instanceof AiHeroPlayer) == subject.ai(), "wrong actor " + subject);
                if (actor instanceof AiHeroPlayer ai) {
                    AiMatchRuntime.setController(ai.getUUID(), AiSeatController.IDLE);
                    ai.motion().clearLifeState();
                }
                place(actor, subject.feet(), 180);
            }
        });
        client.waitFor(mc -> ready(mc, row), 300);
        client.waitTicks(48); // Wait for the start announcement to clear the head ornaments.
        shot(client, row, name + "-front");
        server.runOnServer(s -> {
            for (var subject : row) place(AiMatchRuntime.resolveHero(s, subject.id()), subject.feet(), 0);
        });
        client.waitTicks(16);
        shot(client, row, name + "-back");
        if (peer != null) {
            // A real remote player entity backed by a synthetic server seat. Its preference
            // must round-trip independently of the host and four AI seats.
            server.runOnServer(s -> HeroSkinSync.choose(s.getPlayerList().getPlayer(peer), false));
            client.waitFor(mc -> mc.level.getPlayerByUUID(peer) instanceof RemotePlayer p
                    && AiHeroSkins.body(p) == null, 100);
            shot(client, row, "personal-front");
            server.runOnServer(s -> HeroSkinSync.choose(s.getPlayerList().getPlayer(peer), true));
            client.waitFor(mc -> mc.level.getPlayerByUUID(peer) instanceof RemotePlayer p
                    && AiHeroSkins.body(p) != null, 100);
            client.runOnClient(mc -> Option.HERO_SKIN.set(0));
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayer(host);
                player.teleportTo(s.overworld(), X, Y, Z - 2, Set.of(), 180, 0, true);
                player.setYHeadRot(180);
                player.setYBodyRot(180);
                for (var subject : row)
                    place(AiMatchRuntime.resolveHero(s, subject.id()), subject.feet().add(0, 0, 2), 180);
            });
            client.runOnClient(mc -> {
                mc.options.fov().set(53);
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            });
            client.waitTicks(16);
            client.runOnClient(AiSkinCapture::checkHost);
            System.out.println("[ai-skins] local " + client.takeScreenshot("ai-skins-local-profile"));
            client.runOnClient(mc -> {
                Option.HERO_SKIN.set(1);
                checkHost(mc);
            });
            client.waitTicks(5);
            System.out.println("[ai-skins] local " + client.takeScreenshot("ai-skins-local-hero"));
        }
        server.runOnServer(s -> GameManager.get().resetToLobby(s, false));
        client.waitFor(mc -> ClientDataHolder.phase() == GameManager.Phase.WAITING
                && MatchTabOverlay.players().stream().noneMatch(p -> p.ai()), 200);
    }

    private static List<Subject> draft(MinecraftServer server, UUID host, List<CharacterType> group, UUID peer) {
        var viewer = server.getPlayerList().getPlayer(host);
        var humans = new ArrayList<ServerPlayer>();
        humans.add(viewer);
        var seats = new ArrayList<MatchSeat.Spec>();
        seats.add(MatchSeat.Spec.human(host, viewer.getGameProfile().name(), Faction.GUARDIAN));
        for (int i = 0; i < group.size(); i++) {
            var side = i < 2 ? Faction.GUARDIAN : Faction.DESTRUCTION;
            if (peer != null && i == 2) {
                var human = server.getPlayerList().getPlayer(peer);
                humans.add(human);
                seats.add(MatchSeat.Spec.human(peer, human.getGameProfile().name(), side));
            } else seats.add(MatchSeat.Spec.ai(side, AiDifficulty.NORMAL, AiStatAssist.NONE, group.get(i).getId()));
        }
        var gm = GameManager.get();
        require(gm.startSeatedMatch(server, humans, seats), "start seated match");
        var viewerRole = group.contains(CharacterType.LINGYUAN) ? CharacterType.HANZE : CharacterType.LINGYUAN;
        // Pick order is shuffled. Assign by the registered seat, never by its draft turn.
        var row = new ArrayList<Subject>();
        for (int i = 0; i < 6; i++) {
            var seat = AiMatchRuntime.seat(gm.queueCurrentPicker());
            int position = seat.seatIndex() - 1;
            var role = position < 0 ? viewerRole : group.get(position);
            require(seat.isAi() ? gm.lockAiPick(seat.playerId(), role)
                    : gm.queueLock(server.getPlayerList().getPlayer(seat.playerId()), role.getId()), "pick " + role);
            if (position >= 0) row.add(new Subject(seat.playerId(), role.getId(), seat.isAi(),
                    new Vec3(X + (2 - position) * 2.1, Y, Z)));
        }
        for (var subject : row) if (subject.ai()) AiMatchRuntime.setController(subject.id(), AiSeatController.IDLE);
        row.sort(java.util.Comparator.comparingDouble(a -> -a.feet().x));
        return List.copyOf(row);
    }

    private static void place(ServerPlayer player, Vec3 at, float yaw) {
        player.snapTo(at.x, at.y, at.z, yaw, 0);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.connection.resetPosition();
    }

    private static boolean ready(Minecraft mc, List<Subject> row) {
        if (mc.level == null || mc.player == null || mc.gui.screen() != null
                || ClientDataHolder.currentPlayerSnapshot(mc) == null) return false;
        for (var subject : row) {
            if (!(mc.level.getPlayerByUUID(subject.id()) instanceof RemotePlayer p)
                    || p.position().distanceToSqr(subject.feet()) > .12 || FogOfWarClient.hiddenActor(p)) return false;
        }
        return true;
    }

    private static void shot(ClientGameTestContext client, List<Subject> row, String name) {
        client.waitFor(mc -> ready(mc, row), 100);
        client.runOnClient(mc -> {
            checkHost(mc);
            var roster = MatchTabOverlay.players();
            for (var subject : row) {
                var actor = (RemotePlayer) mc.level.getPlayerByUUID(subject.id());
                // Teleport interpolation leaves remote torsos pointing along their
                // previous movement. Set the same pose on both sides for the photo.
                float yaw = name.endsWith("-front") ? 180 : 0;
                actor.setYRot(yaw);
                actor.setYHeadRot(yaw);
                actor.yBodyRot = yaw;
                actor.setXRot(0);
                var seat = roster.stream().filter(p -> p.id().equals(subject.id())).findFirst().orElseThrow();
                require(subject.role().equals(seat.character()) && subject.ai() == seat.ai(), "incorrect tab row " + subject);
                var skin = actor.getSkin();
                if (seat.ai()) {
                    var expected = Identifier.parse("myriad:textures/entity/ai/" + subject.role() + ".png");
                    require(AiHeroSkins.resolve(actor) == skin && skin.model() == PlayerModelType.WIDE
                            && expected.equals(skin.body().texturePath()), "incorrect AI texture " + subject + " " + skin);
                } else {
                    var profile = mc.getConnection().getPlayerInfo(subject.id());
                    var expected = Identifier.parse("myriad:textures/entity/ai/" + subject.role() + ".png");
                    require(profile != null && (name.startsWith("personal") ? profile.getSkin().equals(skin)
                            : expected.equals(skin.body().texturePath())), "wrong human body " + name + " " + skin);
                }
            }
            System.out.println("[ai-skins] " + name + " left-to-right=" + row.stream()
                    .map(p -> p.role() + (p.ai() ? "" : "(human)")).toList()
                    + " resolution=" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight());
        });
        client.waitTicks(3);
        // Qinuo's two passive guns can keep the neighbouring model tinted red
        // continuously. Clear only the local portrait flash after identity checks.
        client.runOnClient(mc -> {
            for (var subject : row) mc.level.getPlayerByUUID(subject.id()).hurtTime = 0;
        });
        System.out.println("[ai-skins] " + client.takeScreenshot("ai-skins-" + name));
    }

    private static void checkHost(Minecraft mc) {
        var profile = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        var skin = mc.player.getSkin();
        var expected = Identifier.parse("myriad:textures/entity/ai/" + ClientDataHolder.characterId() + ".png");
        require(profile != null && (Option.HERO_SKIN.on() ? expected.equals(skin.body().texturePath())
                : profile.getSkin().equals(skin)), "wrong local player body " + skin);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError("[ai-skins] " + message);
    }
}
