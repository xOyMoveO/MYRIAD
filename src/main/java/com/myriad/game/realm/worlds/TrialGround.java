package com.myriad.game.realm.worlds;

import com.myriad.game.GameManager;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.RealmRun;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyCity;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;
import static com.myriad.game.realm.TerrainPatch.Result.*;

/** Reuse the surveyed stairways and tower shields on a disposable copy of a verified arena.
 * Only the trial harness supplies the layout. Configs and save files cannot supply new coordinates.
 */
public final class TrialGround {
    private record Approach(boolean west, boolean north) {}

    private final Site site;
    private final List<Cell> cells;
    private final RealmTerrain patch;
    private final Map<Approach, List<BlockPos>> floors = new HashMap<>();

    public static Site site(ServerLevel level, UUID session, boolean cherry, boolean strong, long seed) {
        return new Site(level, session, cherry, strong, seed, cherry ? SkyGarden.ALTAR : SkyEncounter.CENTER);
    }

    public TrialGround(Path root, Site site, RealmScene scene) {
        this.site = site;
        if (!(site.cherry() ? SkyGarden.ALTAR : SkyEncounter.CENTER).equals(site.center()))
            throw new IllegalArgumentException("Unknown trial court");
        var blocks = new LinkedHashMap<BlockPos, Cell>();
        if (site.cherry()) {
            for (var c : new SkyGarden().cells()) {
                // Keep the stair gardens, northern crossbars and the Guardian-facing screen.
                if (c.y() <= 106 && (Math.abs(c.z()) <= 2 || Math.abs(c.x()) >= 12 && Math.abs(c.z()) <= 15
                        || c.x() == -10 && c.z() >= 10 && c.z() <= 44)) blocks.put(c.pos(), c);
            }
            for (boolean west : List.of(true, false)) {
                var path = route(true, west, true);
                for (int i = 4; i < path.size(); i++) bridge(blocks, path.get(i - 1), path.get(i));
            }
        } else {
            // Static spans only. This trial neither registers nor moves a SkyCity ferry.
            for (var c : new SkyCity(root, site.level(), site.session()).cells()) {
                if (c.y() <= 106 && (Math.abs(c.x()) > 10 || Math.abs(c.z()) > 10)) blocks.put(c.pos(), c);
            }
        }
        var center = BlockPos.containing(site.center());
        for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) {
            var pos = center.offset(x, -1, z);
            int ring = Math.max(Math.abs(x), Math.abs(z));
            var tile = x == 0 && z == 0 ? LIGHT : z == 0 ? CARVED : Math.abs(z) == 1 ? INLAY
                    : ring == 10 ? TEAL : ring == 9 ? INLAY : (x + z) % 2 == 0 ? TRIM : MARBLE;
            if (Math.abs(z)>1) {
                tile=scene.floor(site,x,z,tile);
                if (tile==NORTH || tile==SOUTH || tile==WEST || tile==EAST)
                    throw new IllegalArgumentException("Court decoration must preserve a level floor");
            }
            blocks.put(pos, new Cell(pos.getX(), pos.getY(), pos.getZ(), tile));
        }
        for (boolean west : List.of(true, false)) for (boolean north : List.of(true, false)) {
            if (!site.cherry() || north) floors.put(new Approach(west, north),
                    trace(route(site.cherry(), west, north), blocks.keySet()));
        }
        var fixed = Set.copyOf(blocks.keySet());
        for (var c : scene.layout(site)) {
            if (!allowed(center, c.pos()) || blocks.putIfAbsent(c.pos(), c) != null)
                throw new IllegalArgumentException("Unsafe trial cell " + c);
        }
        cells = List.copyOf(blocks.values());
        patch = new RealmTerrain(root.resolve("realm-trial.json"), site.level(), site.session(),
                site.cherry() ? SkyGarden.FRONTLINE : SkyApproach.CF1, cells,
                p -> fixed.contains(p) || allowed(center, p));
    }

    private static boolean allowed(BlockPos center, BlockPos p) {
        long dz = Math.abs((long) p.getZ() - center.getZ());
        return p.getX() >= center.getX() - 10 && p.getX() <= center.getX() + 10
                && dz <= 10 && p.getY() >= 103 && p.getY() <= 119
                && (dz > 1 || p.getY() > 105);
    }

    public List<Cell> cells() { return cells; }

    public static List<Vec3> route(boolean cherry, boolean west, boolean north) {
        if (!cherry) {
            var island = new SkyApproach(north, west);
            return List.of(island.ground(SkyApproach.Entry.INNER), island.landing(),
                    new Vec3(island.landing().x, 103, .5), SkyEncounter.CENTER);
        }
        // Equal length from both gardens. The east approach must turn outside the 21-wide court.
        var path = new ArrayList<>(SkyGarden.route(west ? -1 : 1).subList(0, 4));
        if (west) path.addAll(List.of(new Vec3(-7.5,103,51.5), new Vec3(4.5,103,51.5), new Vec3(4.5,103,46.5)));
        else path.addAll(List.of(new Vec3(8.5,103,26.5), new Vec3(42.5,103,26.5), new Vec3(42.5,103,46.5)));
        path.add(SkyGarden.ALTAR);
        return List.copyOf(path);
    }

    private static void bridge(Map<BlockPos, Cell> out, Vec3 from, Vec3 to) {
        int dx = Double.compare(to.x, from.x), dz = Double.compare(to.z, from.z);
        var start = BlockPos.containing(from).below();
        for (int i = 0; i <= (int) from.distanceTo(to); i++) for (int w = -1; w <= 1; w++) {
            var p = start.offset(i * dx + w * dz, 0, i * dz + w * dx);
            out.putIfAbsent(p, new Cell(p.getX(), p.getY(), p.getZ(), w == 0 ? CARVED : MARBLE));
        }
    }

    /** Derive headroom from the trusted stair profile. Never scan upward for a replacement support. */
    private static List<BlockPos> trace(List<Vec3> path, Set<BlockPos> template) {
        var result = new ArrayList<BlockPos>();
        var last = BlockPos.containing(path.getFirst()).below();
        result.add(last);
        for (int i = 1; i < path.size(); i++) {
            var end = BlockPos.containing(path.get(i)).below();
            int dx = Integer.compare(end.getX(), last.getX()), dz = Integer.compare(end.getZ(), last.getZ());
            int steps = Math.abs(end.getX() - last.getX()) + Math.abs(end.getZ() - last.getZ());
            for (int j = 0; j < steps; j++) {
                var p = last.offset(dx, 0, dz);
                if (!template.contains(p)) p = p.above();
                if (!template.contains(p)) throw new IllegalStateException("Missing trial step " + p);
                result.add(p);
                last = p;
            }
            if (!last.equals(end)) throw new IllegalStateException("Broken trial approach " + last + " to " + end);
        }
        return List.copyOf(result);
    }

    private boolean clear(List<BlockPos> route, boolean installed) {
        var level = site.level();
        for (var p : route) {
            if (!level.isLoaded(p)) return false;
            if (p.equals(route.getFirst())) {
                if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()) return false;
            } else if (installed && !RealmTerrain.supports(level, p)) return false;
            for (int height = 1; height <= 3; height++) if (!level.isEmptyBlock(p.above(height))) return false;
        }
        return true;
    }

    public boolean passable(boolean west, boolean north) {
        return clear(floors.get(new Approach(west, site.cherry() || north)), true);
    }

    public boolean install() throws IOException { return install(null); }

    /** When a plan owns the arena, register the exact journal before its first write. */
    public boolean install(RealmRun owner) throws IOException {
        if (!Boolean.getBoolean("myriad.combatTests") || !site.level().getServer().isSameThread()
                || !MatchArena.isArenaLevel(site.level())
                || GameManager.combatTempo() != (site.cherry() ? MatchTempo.CHERRY_V3 : MatchTempo.CLOUDFORGE_V1))
            return false;
        for (var path : floors.values()) if (!clear(path, false)) return false;
        var center = BlockPos.containing(site.center());
        for (var p : BlockPos.betweenClosed(center.offset(-10, 0, -10), center.offset(10, 2, 10)))
            if (!site.level().isLoaded(p) || !site.level().isEmptyBlock(p)) return false;
        return (owner == null ? patch.install() : owner.install(site.level(),patch)) == APPLIED;
    }

    public boolean cleanup(RealmRun owner) throws IOException {
        return owner.cleanup(site.level(),List.of(patch));
    }

    public boolean restore() throws IOException { return patch.restore() == CLEAN; }
    public void releaseAfterSave() throws IOException { patch.releaseAfterSave(); }
}
