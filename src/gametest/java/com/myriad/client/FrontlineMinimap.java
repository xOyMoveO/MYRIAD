package com.myriad.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.state.MapMotion;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.payload.MapSignalRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.joml.Vector2f;

/** Opt-in HUD probe. Load the shipped public coordinates, not a save, into the motion fixture. */
final class FrontlineMinimap {
    private static final Path PROFILE = Path.of("../maps/cherry-rift-frontline/3v3-frontline/myriad_arenas/3v3");
    private static final Identifier ART = Identifier.parse("myriad:minimap/maps/cherry_rift_frontline_3v3_v3");
    private static final UUID ALLY = new UUID(7, 1);
    private record Site(int kind, float x, float z) {}
    private static int samples, enemies;
    private static boolean separated;
    private static double error;
    private static HudGeometry.Box box;
    private static MinimapOverlay.Area area;

    private FrontlineMinimap() {}

    private static JsonObject config(String name) {
        try {
            return JsonParser.parseString(Files.readString(PROFILE.resolve("myriad_" + name + ".json"))).getAsJsonObject();
        } catch (IOException e) {
            throw new AssertionError("Missing Frontline " + name, e);
        }
    }

    static MatchTempo select(MinecraftServer server) {
        // LaneSystem only consumes an authored path in DUEL. Install all six files in the disposable
        // world before entering PLAYING so selection and activation follow the normal server path.
        Path world = server.getWorldPath(LevelResource.ROOT);
        try {
            for (String name : java.util.List.of("lane_layout", "monster_spawns", "brush_zones",
                    "minimap", "vein_spawns", "match_tempo")) {
                String file = "myriad_" + name + ".json";
                Path target = MatchArena.configuration(world, MatchArena.Mode.DUEL, file);
                Files.createDirectories(target.getParent());
                Files.copy(PROFILE.resolve(file), target);
            }
        } catch (IOException e) {
            throw new AssertionError("Could not install Frontline configuration into fixture", e);
        }
        var failure = MatchArena.selectError(server, MatchArena.Mode.DUEL.id);
        if (failure != null || MatchArena.active() != MatchArena.Mode.DUEL
                || MatchArena.selectedTempo() != MatchTempo.CHERRY_V3 || MatchArena.arenaLevel(server) != server.overworld())
            throw new AssertionError("Expected Frontline 3v3 V3 on the test floor: " + failure);
        System.out.println("[frontline-map] mode=3v3 tempo=" + MatchArena.selectedTempo());
        return MatchArena.selectedTempo();
    }

    static MapSignalRequest crabSignal(long version) {
        return new MapSignalRequest(version, (29 + 146) / 292., (46 + 113) / 223., 6);
    }

    static void checkSignal() {
        long version = MinimapClientState.snapshot().mapVersion();
        if (TeamSignalClient.mapSignals(version).stream().noneMatch(s -> s.kind() == 6
                && Math.hypot(s.x() - 29.5, s.z() - 46.5) < .01)) throw new AssertionError("Crab signal missed the island");
    }

    private static Set<Site> expectedSites(JsonObject lane) {
        var expected = new HashSet<Site>();
        for (var group : java.util.List.of("towers", "crystals", "fountains", "points")) {
            var source = group.equals("points") ? config("monster_spawns") : lane;
            for (var row : source.getAsJsonArray(group)) {
                var p = row.getAsJsonObject();
                int kind = switch (group) {
                    case "towers" -> 4;
                    case "crystals" -> 5;
                    case "fountains" -> MinimapMarker.FOUNTAIN;
                    default -> "cherry_rift_crab".equals(p.get("type").getAsString())
                            ? MinimapMarker.BOSS : MinimapMarker.CAMP;
                };
                expected.add(new Site(kind, p.get("x").getAsInt()+.5f, p.get("z").getAsInt()+.5f));
            }
        }
        return expected;
    }

    static void checkArea(MinimapOverlay.Area layout) {
        if (layout == null || !ART.equals(MinimapClientState.backdrop())
                || !ART.withPath("textures/gui/" + ART.getPath() + ".png").equals(layout.texture()))
            throw new AssertionError("Missing Frontline texture or schematic fallback: " + layout);
        var view = layout.view();
        var data = MinimapClientState.snapshot();
        var lane = config("lane_layout");
        var expected = expectedSites(lane);
        var path = lane.getAsJsonObject("paths").getAsJsonArray("mid");
        if (path.size() != 11 || data.paths().size() != path.size()) throw new AssertionError("Expected 11 manual lane points: " + data.paths());
        for (var marker : data.paths()) {
            var position = path.get(marker.order()).getAsJsonObject();
            if (marker.x() != position.get("x").getAsInt()+.5f || marker.z() != position.get("z").getAsInt()+.5f)
                throw new AssertionError("Lane waypoint offset: " + marker);
        }
        int staticPins = 0;
        for (var marker : data.markers()) {
            switch (marker.kind()) {
                case 4, 5, MinimapMarker.FOUNTAIN, MinimapMarker.CAMP, MinimapMarker.BOSS -> staticPins++;
                default -> { continue; }
            }
            if (!expected.remove(new Site(marker.kind(), marker.x(), marker.z())))
                throw new AssertionError("Unexpected duplicate, displaced or mistyped site: " + marker);
            var point = view.project(layout.projection(), marker.x(), marker.z());
            if (point == null || Math.abs(point.u() - (marker.x() + 145.5) / 292) > 1e-6
                    || Math.abs(point.v() - (marker.z() + 112.5) / 223) > 1e-6)
                throw new AssertionError("Static marker calibration: " + marker);
            var hit = view.point(point.x(view), point.y(view));
            if (hit == null || Math.abs(hit.u() - point.u()) * (view.width()-1) > .50001
                    || Math.abs(hit.v() - point.v()) * (view.height()-1) > .50001)
                throw new AssertionError("Map click displaced: " + marker);
        }
        if (staticPins != 21 || !expected.isEmpty() || data.markers().stream().noneMatch(m ->
                m.kind() == MinimapMarker.BOSS && m.x() == 29.5 && m.z() == 46.5))
            throw new AssertionError("Incorrect camps, structures or legacy boss: " + data.markers());
        System.out.println("[frontline-map] " + layout.texture() + " static_pins=" + staticPins + " view=" + view);
    }

    static void measure(Minecraft mc, int guiScale, boolean isolated) {
        var window = mc.getWindow();
        if (window.getGuiScale() != guiScale) throw new AssertionError("GUI scale " + window.getGuiScale());
        var slot = HudLayoutConfig.Element.MINIMAP;
        box = HudGeometry.at(slot, HudLayoutConfig.state(slot), window.getGuiScaledWidth(), window.getGuiScaledHeight());
        int extent = MinimapOverlay.SIZE - 10;
        area = MinimapOverlay.area(MinimapClientState.snapshot(), MinimapClientState.backdrop(), 5, 5, extent, extent);
        checkArea(area);
        samples = enemies = 0;
        separated = isolated;
        error = 0;
        System.out.println("[frontline-map] gui=" + guiScale + " box=" + box + " px_per_block="
                + guiScale * box.scale() * (area.view().width()-1) / 292.);
    }

    /** The real portrait draw call has already passed through all HUD and GUI transforms. */
    static void observe(Vector2f screen, boolean enemy) {
        var mc = Minecraft.getInstance();
        double time = mc.level.getGameTime() + (double) mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (enemy) {
            // A displaced badge follows a leader. Compare the enemy centre only in the clear track.
            if (!separated) return;
            var intel = MinimapClientState.intel();
            if (intel == null) return;
            for (var contact : intel.frame().enemies()) {
                if (!contact.role().equals("shuo")) continue;
                var position = intel.position(contact, time);
                if (position != null) {
                    compare(screen, position, mc.getWindow().getGuiScale());
                    enemies++;
                }
                return;
            }
        } else {
            for (var m : MinimapClientState.snapshot().markers()) {
                if (!ALLY.equals(m.playerId())) continue;
                compare(screen, MinimapClientState.position(m, time), mc.getWindow().getGuiScale());
                samples++;
                return;
            }
        }
    }

    private static void compare(Vector2f screen, MapMotion pos, double scale) {
        var v = area.view();
        double x = v.left() + (pos.x() + 145.5) * (v.width()-1) / 292;
        double y = v.top() + (pos.z() + 112.5) * (v.height()-1) / 223;
        error = Math.max(error, Math.hypot(screen.x - scale * (box.x() + x * box.scale()),
                screen.y - scale * (box.y() + y * box.scale())));
    }

    static void results(int frames) {
        System.out.printf(Locale.ROOT, "[frontline-map] ally=%d/%d separated_enemy=%d max_error_px=%.4f%n",
                samples, frames, enemies, error);
        if (samples != frames || separated && enemies != frames || !Double.isFinite(error) || error > .5)
            throw new AssertionError("Uncrowded icon moved off its calibrated anchor");
    }
}
