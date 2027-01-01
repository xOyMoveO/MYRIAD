package com.myriad.game.arena;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.game.GameManager;
import com.myriad.game.realm.RealmTerrain;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Immutable CF-1 installation contract. Coordinates use block indices until converted here. */
public final class CloudforgeLayout {
    private CloudforgeLayout() {}
    static final JsonObject CONFIG = read("contract.json");
    static final String HASH = read("cloudforge.json").get("mapSha256").getAsString();
    private static final JsonObject BANKS = CONFIG.getAsJsonObject("myriad_match_tempo").getAsJsonObject("banks");
    public static final List<BlockPos> GATES = points("gates");
    public static final List<BlockPos> SUPPLY = points("supply");
    private static final List<List<Vec3>> ROUTES = routes();

    private static JsonObject read(String file) {
        try (var stream = CloudforgeLayout.class.getResourceAsStream("/myriad/worlds/" + file)) {
            if (stream == null) throw new IOException(file);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException error) { throw new IllegalStateException("Missing CF-1 data", error); }
    }

    private static List<BlockPos> points(String key) {
        var points = new ArrayList<BlockPos>();
        for (var value : BANKS.getAsJsonArray(key)) {
            var row = value.getAsJsonArray();
            points.add(new BlockPos(row.get(0).getAsInt(), row.get(1).getAsInt(), row.get(2).getAsInt()));
        }
        return List.copyOf(points);
    }

    private static List<List<Vec3>> routes() {
        var routes = new ArrayList<List<Vec3>>();
        for (var value : BANKS.getAsJsonArray("routes")) {
            var route = new ArrayList<Vec3>();
            for (var index : value.getAsJsonArray()) {
                var node = BANKS.getAsJsonArray("nodes").get(index.getAsInt()).getAsJsonArray();
                route.add(new Vec3(node.get(2).getAsDouble()+.5, node.get(3).getAsDouble(), node.get(4).getAsDouble()+.5));
            }
            routes.add(List.copyOf(route));
        }
        return List.copyOf(routes);
    }

    public static Vec3 lamp(int index, double ticks) {
        var route = ROUTES.get(index);
        double length = 0;
        for (int i=1; i<route.size(); i++) length += route.get(i).subtract(route.get(i-1)).horizontalDistance();
        double left = length * Math.clamp(ticks / 400, 0, 1);
        for (int i=1; i<route.size(); i++) {
            Vec3 from = route.get(i-1), to = route.get(i);
            double span = from.subtract(to).horizontalDistance();
            if (left <= span) return from.lerp(to, left / span);
            left -= span;
        }
        return route.getLast();
    }

    /** The published walking surface only. The live world still determines clearance and gate collision. */
    public static double floorY(int x, int z) {
        if (x < -140 || x > 140 || z < -70 || z > 54) return Double.NaN;
        char value = BANKS.getAsJsonArray("feet").get(z + 70).getAsString().charAt(x + 140);
        return value == '.' ? Double.NaN : 79 + (value - '0') * .5;
    }

    /** The block below can be solid even on a ridge or in the outer canal. */
    public static boolean landing(net.minecraft.world.entity.player.Player p, Vec3 feet) {
        if (!(p instanceof ServerPlayer player) || !MatchArena.cloudforge() || !MatchArena.isArenaLevel(player.level())
                || GameManager.cloudforgeEvents()==null) return true;
        var bounds=p.getBoundingBox().move(feet.subtract(p.position())).deflate(1e-6);
        for (int z=(int)Math.floor(bounds.minZ);z<=Math.floor(bounds.maxZ);z++) {
            for (int x=(int)Math.floor(bounds.minX);x<=Math.floor(bounds.maxX);x++) {
                double floor = floorY(x, z);
                if (Double.isFinite(floor) && Math.abs(feet.y - floor) <= .501) continue;
                // Point selection adds 0.025 above the surface. Every off-map column under the
                // footprint must still be backed by the live installation, even at platform edges.
                int top = (int)Math.floor(feet.y + .001);
                if (feet.y - top >= .08 || !GameManager.get().isParticipant(player.getUUID())
                        || !RealmTerrain.supports(player.level(), new BlockPos(x, top - 1, z))) return false;
            }
        }
        return true;
    }

    public static boolean overPass(ServerLevel level, Vec3 center, double halfX, double halfZ) {
        if (!MatchArena.cloudforge() || !MatchArena.isArenaLevel(level)) return false;
        for (var p:GATES) if (Math.abs(p.getX()+.5-center.x)<2.5+halfX
                && Math.abs(p.getZ()+.5-center.z)<1.5+halfZ) return true;
        return false;
    }

    static boolean ready(ServerLevel level) {
        if (level == null) return false;
        for (var gate : GATES) {
            for (var p : BlockPos.betweenClosed(gate.offset(-2,0,-1), gate.offset(2,2,1)))
                if (!level.getBlockState(p).is(Blocks.CHISELED_TUFF_BRICKS)) return false;
        }
        for (var element : BANKS.getAsJsonArray("nodes")) {
            var node = element.getAsJsonArray();
            var p = new BlockPos(node.get(2).getAsInt(),node.get(3).getAsInt(),node.get(4).getAsInt());
            if (!level.getBlockState(p.below()).isFaceSturdy(level,p.below(),net.minecraft.core.Direction.UP)
                    || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) return false;
        }
        return true;
    }
}
