package com.myriad.client;

import com.google.gson.JsonParser;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.EnemyHealthPayload.Kind;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MinimapClientState;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.network.RoomProtocol.*;
import com.myriad.player.PlayerDataProvider;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/** Opt-in only. Each run uses a disposable copy of the repository's published, player-free map. */
final class TowerHudCapture {
    private TowerHudCapture() {}

    static void record(ClientGameTestContext c) {
        var path = c.computeOnClient(mc -> mc.gameDirectory.toPath().resolve("saves"));
        var directory = unpack(path);
        System.out.println("[TOWER] Opening isolated Cherry Rift distribution " + directory.getFileName());
        c.getInput().resizeWindow(1920,1080);
        int mode = c.computeOnClient(mc -> Option.UI_MODE.value());
        var save = new TestWorldSaveImpl(c, directory);
        boolean frontline = "frontline".equals(System.getenv("MYRIAD_TOWER_CAPTURE"));
        if (frontline) {
            // No commands, mod toggle, player data or teleport before the first spawn check.
            try (var first = save.open()) {
                var server = first.getServer();
                verifySpawn(c, server, "fresh");
                server.runOnServer(s -> player(s).kill(s.overworld()));
                c.waitFor(mc -> mc.player != null && mc.player.isDeadOrDying(), 100);
                c.runOnClient(mc -> mc.player.respawn());
                c.waitFor(mc -> mc.player != null && mc.player.isAlive() && mc.gui.screen() == null, 200);
                verifySpawn(c, server, "respawn");
            }
        }
        try (var world = save.open()) {
            var server = world.getServer();
            if (frontline) verifySpawn(c, server, "reopen");
            if (frontline && "1".equals(System.getenv("MYRIAD_FRONTLINE_VIEWS"))) captureTerrain(c);
            c.runOnClient(mc -> {
                mc.options.guiScale().set(3);
                mc.resizeGui();
                mc.gui.setScreen(null);
                Option.UI_MODE.set(0);
            });
            server.runOnServer(s -> {
                var p = player(s);
                p.setGameMode(GameType.ADVENTURE);
                ModState.setEnabled(true, s);
                PlayerDataProvider.broadcastModState(s);
                require(MatchArena.active() == MatchArena.Mode.DUEL && AiLobbyManager.isAiRouteReady(s), "map not ready");
                // The flat map has void outside its island. Keep the draft on the paved middle lane.
                p.teleportTo(s.overworld(), -32.5, 83, 31.5, Set.of(), 0, 0, true);
                p.fallDistance = 0;
                long request=System.nanoTime();
                for (var op:java.util.List.of(Op.CREATE,Op.FILL,Op.START)) {
                    var v=MatchRooms.view(p);
                    var reason=MatchRooms.handle(p,new RoomRequest(++request,v.room(),v.revision(),op,-1,0,
                            op==Op.CREATE?"3v3":"normal"));
                    require(reason.isEmpty(),"Room start rejected: "+reason);
                }
            });
            for (int i=0;i<50;i++) {
                if (server.computeOnServer(s -> player(s).getUUID().equals(GameManager.get().queueCurrentPicker()))) break;
                c.waitTicks(4);
            }
            server.runOnServer(s -> {
                var p = player(s);
                require(GameManager.get().queueLock(p, "tianxing") || GameManager.get().queueLock(p, "hanze"), "lock role");
            });
            c.waitFor(mc -> ClientDataHolder.phase() == GameManager.Phase.PLAYING, 1300);
            c.runOnClient(mc -> mc.gui.setScreen(null));
            c.waitTicks(28);
            server.runOnServer(s -> {
                require(player(s).isAlive() && GameManager.get().queuePickOrder().size() == 6,
                        "need a live participant and five AI");
                require(MatchArena.arenaLevel(s) == s.overworld() && GameManager.combatTempo() == MatchTempo.CHERRY_V3,
                        "expected an overworld match with CHERRY_V3");
            });

            var home = server.computeOnServer(s -> GameManager.get().factionOf(player(s)));
            var foe = home == Faction.GUARDIAN ? Faction.DESTRUCTION : Faction.GUARDIAN;
            System.out.println("[TOWER] PLAYING, human on "+home+", seats="+server.computeOnServer(s -> GameManager.get().queuePickOrder().size()));
            faceAlly(c);
            c.takeScreenshot("tower-team");
            if (frontline) captureBrush(c, server);
            if (frontline && "1".equals(System.getenv("MYRIAD_FRONTLINE_MOTES"))) {
                captureCamp(c, server, "garden", -41.5, -18.5, 113);
                captureCamp(c, server, "island", 25.5, 52.5, -146);
            }
            view(c, server, home, 15, "ally");
            // The 4-block baseline grazes the tower's hitbox. Then look down at the pavement.
            view(c, server, home, 4, "close");
            c.runOnClient(mc -> mc.player.setXRot(14));
            c.waitTicks(5);
            shot(c, server, home, "close-free");
            c.runOnClient(mc -> Option.UI_MODE.set(2));
            view(c, server, home, 15, "vanilla");
            c.runOnClient(mc -> Option.UI_MODE.set(0));
            view(c, server, foe, 15, "enemy");
            var enemyId = server.computeOnServer(s -> LaneSystem.activeUnitSnapshots().stream()
                    .filter(u -> u.faction() == foe && u.kind().equals("TOWER") && u.tier() == 1)
                    .findFirst().orElseThrow().id());
            hit(server,foe,14000);
            c.waitTicks(12);
            shot(c,server,foe,"damage");
            hit(server,foe,2000000);
            c.waitTicks(16);
            c.runOnClient(mc -> {
                var old = mc.level.getEntity(enemyId);
                require(old == null || EnemyHealthBars.visible(old) == null, "stale tower after lethal damage");
            });
            shot(c,server,foe,"destroyed");
            verifyOcclusion(c, server, home);
            server.runOnServer(s -> {
                var pos = LaneSystem.crystalPoint(home);
                int dir = home == Faction.GUARDIAN ? 1 : -1;
                player(s).teleportTo(s.overworld(), pos.getX() + .5 + 14 * dir, pos.getY() + 1,
                        pos.getZ() + .5, Set.of(), dir * 90 + 14, -7, true);
            });
            c.waitTicks(22);
            c.takeScreenshot("tower-crystal");
        } finally {
            c.runOnClient(mc -> Option.UI_MODE.set(mode));
        }
    }

    /** Actual distributed terrain, real hero and five AI. Keep the first wave out of this sight check. */
    private static void captureBrush(ClientGameTestContext c, TestServerContext server) {
        server.runOnServer(s -> player(s).teleportTo(s.overworld(), -69.5, 81, -36.5,
                Set.of(), 144, 10, true));
        c.waitTicks(16);
        for (int scale : new int[]{2, 4, 3}) {
            c.runOnClient(mc -> {
                mc.options.guiScale().set(scale);
                mc.resizeGui();
            });
            c.waitTicks(6);
            c.runOnClient(mc -> {
                var fog = FogOfWarClient.view();
                require(fog.enabled() && fog.brushes().size() == 8 && fog.brushState() == 0,
                        "expected eight real patches and observer outside cover");
                FrontlineMinimap.measure(mc, scale);
            });
            c.takeScreenshot("frontline-world-gui-" + scale);
        }
        server.runOnServer(s -> player(s).teleportTo(s.overworld(), -72.5, 81, -40.5,
                Set.of(), 144, 4, true));
        c.waitTicks(12);
        c.runOnClient(mc -> require(FogOfWarClient.view().brushState() == 1, "concealed inside the western grove"));
        c.takeScreenshot("frontline-world-concealed");
    }

    private static void captureCamp(ClientGameTestContext c, TestServerContext server,
            String name, double x, double z, float yaw) {
        server.runOnServer(s -> player(s).teleportTo(s.overworld(), x, 81, z, Set.of(), yaw, 12, true));
        c.waitFor(mc -> mc.player != null && mc.player.distanceToSqr(x, 81, z) < 1, 80);
        boolean hidden = c.computeOnClient(mc -> mc.gui.hud.isHidden());
        try {
            c.runOnClient(mc -> {
                var map = MinimapClientState.snapshot();
                require(map != null && map.mapVersion() != 0 && map.markers().stream().filter(m ->
                        m.kind() == MinimapMarker.CAMP
                        || m.kind() == MinimapMarker.BOSS).count() == 15,
                        "expected all public camp pins");
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            c.waitTicks(26);
            for (int i = 0; i < 3; i++) {
                c.takeScreenshot("frontline-motes-" + name + "-" + i);
                c.waitTicks(5);
            }
        } finally {
            c.runOnClient(mc -> { if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle(); });
        }
    }

    /** Static terrain, before enabling combat. No move or mode change on the server. */
    private static void captureTerrain(ClientGameTestContext c) {
        var oldCamera = c.computeOnClient(mc -> mc.options.getCameraType());
        int distance = c.computeOnClient(mc -> mc.options.renderDistance().get());
        int fov = c.computeOnClient(mc -> mc.options.fov().get());
        boolean hidden = c.computeOnClient(mc -> mc.gui.hud.isHidden());
        try {
            c.runOnClient(mc -> {
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
                mc.options.renderDistance().set(Math.max(distance, 16));
                mc.options.fov().set(71);
                mc.options.broadcastOptions();
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            c.waitFor(mc -> {
                if (mc.level == null) return false;
                for (int x = -144; x <= 144; x += 16)
                    for (int z = -112; z <= 112; z += 16)
                        if (!mc.level.hasChunkAt(new net.minecraft.core.BlockPos(x, 80, z))) return false;
                return true;
            }, 500);
            terrainView(c, "overview", 0, 268, 0, 90, 96);
            terrainView(c, "sky", -27, 122, -47, 25, 42);
            terrainView(c, "works", 83, 104, -46, 37, 32);
            terrainView(c, "west", -66, 148, -18, 90, 32);
            terrainView(c, "east", 66, 146, 15, 90, 32);
            terrainView(c, "island", 24, 117, 44, 90, 32);
            terrainView(c, "landing", 24, 108, 76, 42, 32);
            terrainView(c, "fork", -39, 110, 3, 90, 32);
            terrainView(c, "plaza", 0, 127, 0, 90, 32);
            terrainView(c, "lane", -74, 122, 35, 90, 32);
        } finally {
            c.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.setCameraType(oldCamera);
                mc.options.renderDistance().set(distance);
                mc.options.fov().set(fov);
                mc.options.broadcastOptions();
                if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
            });
        }
    }

    private static void terrainView(ClientGameTestContext c, String name, int x, int y, int z, int pitch, int wait) {
        c.runOnClient(mc -> TrainingCamera.view = new TrainingCamera.View(
                new net.minecraft.world.phys.Vec3(x + .5, y, z + .5), 180, pitch));
        c.waitTicks(wait);
        c.takeScreenshot("frontline-terrain-" + name);
    }

    private static void verifySpawn(ClientGameTestContext c, TestServerContext server, String stage) {
        for (int i = 0; i <= 6; i++) {
            if (i != 0) c.waitTicks(10);
            boolean settled = i > 0;
            server.runOnServer(s -> {
                var p = player(s);
                require(!ModState.isEnabled() && p.level() == s.overworld()
                        && p.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                        "expected vanilla Adventure before enabling the mod");
                require(p.isAlive() && p.position().distanceToSqr(-6.5, 81, 7.5) < .01
                        && (!settled || p.onGround()), stage + " server spawn " + p.position());
                require(p.level().getBlockState(p.blockPosition().below()).is(net.minecraft.world.level.block.Blocks.POLISHED_DIORITE),
                        stage + " missing floor");
            });
            c.runOnClient(mc -> require(mc.player != null && mc.player.isAlive()
                    && mc.player.position().distanceToSqr(-6.5, 81, 7.5) < .01
                    && (!settled || mc.player.onGround()), stage + " client spawn"));
        }
        System.out.println("[first-spawn] PASS " + stage + " adventure at (-6.5,81,7.5) for 60 ticks");
        c.takeScreenshot("frontline-spawn-" + stage);
    }

    private static void faceAlly(ClientGameTestContext c) {
        c.runOnClient(mc -> {
            var viewer = mc.player;
            for (var target : mc.level.players()) {
                var sample = EnemyHealthBars.visible(target);
                if (target == viewer || sample == null || !sample.ally() || target.distanceTo(viewer) < 3) continue;
                var delta = target.getEyePosition().subtract(viewer.getEyePosition());
                viewer.setYRot((float) Math.toDegrees(Math.atan2(-delta.x,delta.z)));
                viewer.setXRot(-4);
                System.out.println("[TOWER] ally hero " + sample);
                break;
            }
        });
        c.waitTicks(3);
    }

    /** Add a wall only in the disposable test copy, then check the live server and client filters. */
    private static void verifyOcclusion(ClientGameTestContext c, TestServerContext server, Faction side) {
        view(c,server,side,15,"clear");
        var id = server.computeOnServer(s -> {
            var pos = LaneSystem.towerPoint(side, LaneSystem.Lane.MID, 1);
            int dir = side == Faction.GUARDIAN ? 1 : -1;
            for (int y=-2;y<10;y++) for (int z=-4;z<=4;z++)
                s.overworld().setBlockAndUpdate(pos.offset(dir * 7,y,z),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            return LaneSystem.activeUnitSnapshots().stream()
                    .filter(u -> u.faction()==side && u.kind().equals("TOWER") && u.tier()==1)
                    .findFirst().orElseThrow().id();
        });
        c.waitTicks(12);
        server.runOnServer(s -> require(com.myriad.game.lane.VisionSystem.healthSnapshot(player(s)).entries()
                .stream().noneMatch(row -> row.playerId().equals(id)), "tower through wall on server"));
        c.runOnClient(mc -> {
            var target = mc.level.getEntity(id);
            require(target != null && EnemyHealthBars.visible(target) == null, "tower through wall on client");
        });
        c.takeScreenshot("tower-wall");
        System.out.println("[TOWER] PASS occlusion on server and client");
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(p -> !(p instanceof com.myriad.game.ai.AiHeroPlayer))
                .findFirst().orElseThrow();
    }

    private static void view(ClientGameTestContext c, TestServerContext server, Faction side, int range, String name) {
        server.runOnServer(s -> {
            var tower=LaneSystem.towerPoint(side, LaneSystem.Lane.MID, 1);
            int dir=side==Faction.GUARDIAN?1:-1;
            var p=player(s);
            p.teleportTo(s.overworld(), tower.getX()+.5+range*dir, tower.getY()+1, tower.getZ()+.5,
                    Set.of(),dir*90+(range < 6 ? 29 : 17), -5, true);
        });
        c.waitTicks(18);
        shot(c,server,side,name);
    }

    private static void shot(ClientGameTestContext c, TestServerContext server, Faction side, String name) {
        var sample=server.computeOnServer(s -> {
            var p=player(s);
            var t=LaneSystem.activeUnitSnapshots().stream().filter(u -> u.faction()==side && u.kind().equals("TOWER") && u.tier()==1)
                    .findFirst().orElse(null);
            if (t != null) {
                var actor = s.overworld().getEntity(t.id());
                System.out.println("[TOWER] " + name + " eye=" + (actor != null && p.hasLineOfSight(actor))
                        + " base=" + com.myriad.game.lane.VisionSystem.canSeePosition(p, t.pos())
                        + " receipt=" + com.myriad.game.lane.VisionSystem.healthSnapshot(p).entries()
                        .stream().anyMatch(row -> row.playerId().equals(t.id())));
            }
            System.out.println("[TOWER] "+name+" server="+t+" player="+p.position()+" hp="+p.getHealth());
            if (name.equals("destroyed")) {
                require(t == null, "tower still standing after lethal test damage");
                return null;
            }
            require(t != null && t.health() > 0 && (!name.equals("damage") || t.health() < t.maxHealth()),
                    "missing live tower or no test damage");
            return t;
        });
        c.runOnClient(mc -> {
            var target = sample == null ? null : mc.level.getEntity(sample.id());
            var e = target == null ? null : EnemyHealthBars.visible(target);
            require(mc.gui.screen() == null && ClientDataHolder.inGame(), "battle HUD obscured: " + mc.gui.screen());
            if (sample != null) {
                if (!name.equals("close")) {
                    require(!(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit && hit.getEntity() == target),
                            "unexpected tower pick " + name);
                }
                require(e != null && e.kind() == Kind.TOWER && e.ally() == (com.myriad.network.NetworkSetup.factionId(side) == ClientDataHolder.get().factionId())
                        && e.health() == sample.health() && e.maximum() == sample.maxHealth(), "tower receipt " + name);
            }
            System.out.println("[TOWER] "+name+" client="+e+" aim="+mc.hitResult.getType()+" screen="+mc.gui.screen());
        });
        c.takeScreenshot("tower-"+name);
    }

    private static void hit(TestServerContext server, Faction side, float amount) {
        server.runOnServer(s -> {
            var p=player(s);
            var unit=LaneSystem.activeUnitSnapshots().stream().filter(u -> u.faction()==side && u.kind().equals("TOWER") && u.tier()==1)
                    .findFirst().orElseThrow();
            var tower=(DefenseTowerEntity)s.overworld().getEntity(unit.id());
            tower.damageCooldownTime = 0;
            DamageCalc.dealBasicDamage(p, tower, amount, DamageCalc.Kind.TRUE);
        });
    }

    private static void require(boolean value,String msg) { if(!value)throw new AssertionError(msg); }

    private static Path unpack(Path saves) {
        boolean frontline = "frontline".equals(System.getenv("MYRIAD_TOWER_CAPTURE"));
        var base = Path.of("../maps/cherry-rift-frontline").resolve(frontline ? "3v3-frontline" : "3v3-scaled");
        var zip = base.resolve(frontline ? "cherry-rift-frontline-3v3.zip" : "cherry-rift-frontline-3v3-90pct.zip");
        String prefix = frontline ? "Cherry_Rift_3v3_Frontline/" : "Cherry_Rift_3v3_90pct/";
        try {
            String expected = frontline
                    ? JsonParser.parseString(Files.readString(base.resolve("release.json"))).getAsJsonObject()
                            .get("zipSha256").getAsString()
                    : "2b23b1f86bf2c4849f371fb3e8345cf021755d94c975613a739397627e9342f2";
            var data = Files.readAllBytes(zip);
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            var hash = java.util.HexFormat.of().formatHex(digest.digest(data));
            require(hash.equals(expected), "unrecognized Cherry Rift distribution");
            System.out.println("[TOWER] archive=" + zip.getFileName() + " sha256=" + hash);
            Files.createDirectories(saves);
            var dest=Files.createTempDirectory(saves, "tower-check-");
            try (var input = new java.util.zip.ZipInputStream(new ByteArrayInputStream(data))) {
                for (var entry=input.getNextEntry(); entry!=null; entry=input.getNextEntry()) {
                    require(entry.getName().startsWith(prefix),"unexpected archive root");
                    var file=dest.resolve(entry.getName().substring(prefix.length())).normalize();
                    require(file.startsWith(dest),"unexpected archive path");
                    if(entry.isDirectory())continue;
                    Files.createDirectories(file.getParent());
                    Files.copy(input,file);
                }
            }
            return dest;
        } catch(IOException | java.security.NoSuchAlgorithmException ex) {throw new IllegalStateException(ex);}
    }
}
