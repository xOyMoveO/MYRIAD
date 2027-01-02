package com.myriad.game.realm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;

/** Map-specific geometry, previews, evacuation safe points, shuttle stop policies, and route
 * verification for Awakened Sky City across Cloudforge and Cherry Frontline.
 */
enum SkyAwakeningLayouts {
    CLOUDFORGE {
        @Override String mapHash() { return SkyApproach.CF1; }

        @Override List<RealmTerrain.Cell> buildFormation(Vec3 center, boolean north) {
            var out = new LinkedHashMap<BlockPos, RealmTerrain.Cell>();
            var base = BlockPos.containing(center);
            int sign = north ? -1 : 1;

            buildSanctum(out, base, sign, false);
            // Sculpted underside keel for Cloudforge Sanctum
            for (int x = -2; x <= 2; x++) for (int z = 12; z <= 14; z++) {
                var keel = (x == 0 && z == 13) ? AMETHYST : (Math.abs(x) == 2 || z != 13) ? TEAL_SOFFIT : TEAL;
                put(out, base.offset(x, 2, sign * z), keel);
            }
            put(out, base.offset(0, 1, sign * 13), PENDANT);

            // West & East Shifting Relay Islands + Dual Bridges + Wing Stairway to Central Sanctum
            for (int side : new int[]{-1, 1}) {
                // 6x6 Relay Island at |X|=15..20, Z=sign*(7..12), Y=102
                for (int ax = 15; ax <= 20; ax++) for (int az = 7; az <= 12; az++) {
                    boolean border = ax == 15 || ax == 20 || az == 7 || az == 12;
                    boolean core = (ax == 17 || ax == 18) && (az == 9 || az == 10);
                    var tile = (ax == 17 && az == 9) ? GOLD_LIGHT
                            : core ? AMETHYST
                            : border ? ((ax + az) % 2 == 0 ? COPPER_CHISEL : TEAL)
                            : (ax == 18 || az == 9) ? CARVED : CALCITE;
                    put(out, new BlockPos(side * ax, 102, sign * az), tile);
                }
                for (int ax = 16; ax <= 19; ax++) for (int az = 8; az <= 11; az++) {
                    boolean rim = ax == 16 || ax == 19 || az == 8 || az == 11;
                    put(out, new BlockPos(side * ax, 101, sign * az), rim ? TEAL : PRISM_BRICK);
                }
                for (int ax = 17; ax <= 18; ax++) for (int az = 9; az <= 10; az++)
                    put(out, new BlockPos(side * ax, 100, sign * az), AMETHYST);
                put(out, new BlockPos(side * 17, 99, sign * 9), PENDANT);
                for (int ax : new int[]{15, 20}) {
                    put(out, new BlockPos(side * ax, 103, sign * 12), POST_TEAL);
                    put(out, new BlockPos(side * ax, 104, sign * 12), SPIRE);
                }
                // Entrance 1: Main Bridge Connector (|X|=17..19, Z=sign*(3..6))
                for (int ax = 17; ax <= 19; ax++) {
                    put(out, new BlockPos(side * ax, 103, sign * 3), ax == 18 ? CARVED : BRICK);
                    for (int az = 4; az <= 6; az++) {
                        put(out, new BlockPos(side * ax, 102, sign * az),
                                ax == 18 ? (az == 5 ? COPPER_GOLD : CARVED) : CALCITE);
                    }
                }
                put(out, new BlockPos(side * 18, 101, sign * 5), TEAL_SOFFIT);
                // Entrance 2: Flank Bridge Connector (|X|=21..28, Z=sign*(8..10))
                for (int ax = 21; ax <= 28; ax++) for (int az = 8; az <= 10; az++) {
                    var tile = az == 9 ? (ax % 3 == 0 ? COPPER_CHISEL : CARVED)
                            : (ax % 4 == 0 ? BRICK : CALCITE);
                    put(out, new BlockPos(side * ax, 102, sign * az), tile);
                }
                for (int ax : new int[]{23, 26}) put(out, new BlockPos(side * ax, 101, sign * 9), TEAL_SOFFIT);
                put(out, new BlockPos(side * 24, 103, sign * 10), QUARTZ_CAP);
                put(out, new BlockPos(side * 25, 103, sign * 10), QUARTZ_CAP);
                // Second/Third Entrance for Central Sanctum: Wing Stair Bridge linking Relay (|X|=15) to Sanctum (|X|=4)
                for (int ax = 5; ax <= 14; ax++) {
                    int y = ax >= 13 ? 103 : ax >= 11 ? 104 : ax >= 9 ? 105 : 106;
                    for (int az : new int[]{11, 12}) {
                        var tile = az == 11 ? (ax % 3 == 0 ? COPPER_GOLD : CARVED) : CALCITE;
                        put(out, new BlockPos(side * ax, y, sign * az), tile);
                    }
                }
            }
            return List.copyOf(out.values());
        }

        @Override List<Vec3> pads(Vec3 center) {
            return List.of(
                    center.add(-2, 4, -13),
                    center.add(2, 4, -13),
                    center.add(-2, 4, 13),
                    center.add(2, 4, 13),
                    new Vec3(-17.5, 103, -9.5),
                    new Vec3(17.5, 103, -9.5),
                    new Vec3(-17.5, 103, 9.5),
                    new Vec3(17.5, 103, 9.5)
            );
        }

        @Override Vec3 statueAnchor(Vec3 center, boolean north) {
            return center.add(0, 6.5, north ? -24.5 : 24.5);
        }

        @Override SkyAwakening.FormationPreview preview(Vec3 center, boolean north) {
            int sign = north ? -1 : 1;
            var islands = new ArrayList<SkyAwakening.IslandSpec>();
            var links = new ArrayList<SkyAwakening.LinkSpec>();
            islands.add(new SkyAwakening.IslandSpec(center.add(0, 4, sign * 13.0), 4.5, 2.5, true));
            links.add(new SkyAwakening.LinkSpec(center.add(0, 0, sign * 5.0), center.add(0, 4, sign * 11.0)));
            for (int side : new int[]{-1, 1}) {
                Vec3 relay = new Vec3(side * 17.5, 103, sign * 9.5);
                islands.add(new SkyAwakening.IslandSpec(relay, 3.0, 3.0, true));
                links.add(new SkyAwakening.LinkSpec(new Vec3(side * 18.0, 103, sign * 2.5), new Vec3(side * 18.0, 103, sign * 7.0)));
                links.add(new SkyAwakening.LinkSpec(new Vec3(side * 20.5, 103, sign * 9.0), new Vec3(side * 29.0, 103, sign * 9.0)));
                links.add(new SkyAwakening.LinkSpec(new Vec3(side * 15.0, 103, sign * 11.5), center.add(side * 4.0, 4, sign * 11.5)));
            }
            var stops = List.of(new Vec3(0.5, 99.0, north ? -18.5 : 18.5));
            return new SkyAwakening.FormationPreview(List.copyOf(islands), List.copyOf(links), stops, conduitPos(center, north));
        }

        @Override List<Vec3> strikeZones(Vec3 center, boolean north, int pattern) {
            int sign = north ? -1 : 1;
            return switch (pattern & 3) {
                case 0 -> List.of(center.add(-5.5, 0, 0), center.add(5.5, 0, 0));
                case 1 -> List.of(center.add(-2.8, 4, sign * 13.0), center.add(2.8, 4, sign * 13.0));
                case 2 -> List.of(new Vec3(-17.5, 103, sign * 9.5), new Vec3(17.5, 103, sign * 9.5));
                default -> List.of(center.add(0, 0, sign * 4.5), center.add(0, 4, sign * 14.0));
            };
        }

        @Override Vec3 fallbackPoint() { return SkyEncounter.CENTER; }

        @Override Vec3 evacuationSafePoint(Vec3 pos) {
            if (Math.abs(pos.x) > 12.0) {
                return new Vec3(Math.copySign(18.0, pos.x), 103.0, 0.5);
            }
            return fallbackPoint();
        }

        @Override List<SkyShuttle> shuttles(ServerLevel level) {
            var city = SkyCity.active(level);
            return city != null ? city.ferries() : List.of();
        }

        @Override void applyFormationStops(ServerLevel level, boolean northOpen) {
            var ferries = shuttles(level);
            if (ferries.size() >= 2) {
                ferries.get(0).setMidStopEnabled(northOpen);
                ferries.get(1).setMidStopEnabled(!northOpen);
            }
        }

        @Override boolean verifyRoutes(ServerLevel level, Vec3 center, boolean northOpen) {
            if (!RealmTerrain.supports(level, BlockPos.containing(center).below())) return false;
            var city = SkyCity.active(level);
            if (city != null) {
                city.refresh();
                for (var island : city.islands()) {
                    if (island.plan(SkyApproach.Entry.INNER, false) == null
                            || island.plan(SkyApproach.Entry.OUTER, false) == null) return false;
                }
            }
            int sign = northOpen ? -1 : 1;
            var base = BlockPos.containing(center);
            return clearPassage(level, base.offset(0, 3, sign * 13))
                    && clearPassage(level, new BlockPos(-18, 102, sign * 5))
                    && clearPassage(level, new BlockPos(18, 102, sign * 5))
                    && clearPassage(level, new BlockPos(-24, 102, sign * 9))
                    && clearPassage(level, new BlockPos(24, 102, sign * 9));
        }
    },

    CHERRY {
        @Override String mapHash() { return SkyGarden.FRONTLINE; }

        @Override List<RealmTerrain.Cell> buildFormation(Vec3 center, boolean north) {
            var out = new LinkedHashMap<BlockPos, RealmTerrain.Cell>();
            var base = BlockPos.containing(center);
            int sign = north ? -1 : 1;

            buildSanctum(out, base, sign, true);
            // Independent West & East Flanking Stairways from Altar open rim (a=±5, b=±4) to Sanctum wings
            for (int side : new int[]{-1, 1}) {
                for (int zOff = 5; zOff <= 13; zOff++) {
                    int yOff = Math.min(3, zOff - 5);
                    var mainTile = zOff == 5 ? COPPER_GOLD : zOff % 2 == 0 ? CARVED : CALCITE;
                    put(out, base.offset(side * 5, yOff, sign * zOff), mainTile);
                    if (zOff >= 7 && zOff <= 10) {
                        put(out, base.offset(side * 4, yOff, sign * zOff), CALCITE);
                    }
                }
            }

            // Cross-Span Shifting Relay Island + Dual Skybridges (all Y>=102 for >=18 brush clearance)
            int midZ = north ? 14 : 22;
            for (int x = -2; x <= 2; x++) for (int dz = -2; dz <= 2; dz++) {
                boolean border = Math.abs(x) == 2 || Math.abs(dz) == 2;
                var tile = (x == 0 && dz == 0) ? PEARL_LIGHT
                        : (Math.abs(x) <= 1 && Math.abs(dz) <= 1 && (x == 0 || dz == 0)) ? AMETHYST
                        : border ? ((x + dz) % 2 == 0 ? COPPER_OX : CHERRY_STONE) : CALCITE;
                put(out, new BlockPos(x, 102, midZ + dz), tile);
            }
            for (int sx : new int[]{-2, 2}) for (int sz : new int[]{-2, 2}) {
                put(out, new BlockPos(sx, 103, midZ + sz), POST_TEAL);
                put(out, new BlockPos(sx, 104, midZ + sz), SPIRE);
            }
            for (int side : new int[]{-1, 1}) {
                for (int ax = 3; ax <= 6; ax++) for (int dz = -1; dz <= 1; dz++) {
                    var tile = dz == 0 ? (ax == 4 ? COPPER_GOLD : CARVED) : CALCITE;
                    put(out, new BlockPos(side * ax, 102, midZ + dz), tile);
                }
            }
            // South Formation also opens the Mid-Ferry Docking Island (X=12..16, Z=28..31) connecting East Bridge to Ferry MID
            if (!north) {
                for (int x = 13; x <= 15; x++)
                    put(out, new BlockPos(x, 102, 28), x == 14 ? CARVED : CALCITE);
                for (int x = 12; x <= 16; x++) for (int z = 29; z <= 31; z++) {
                    boolean border = x == 12 || x == 16 || z == 31;
                    var tile = (x == 14 && z == 30) ? PEARL_LIGHT
                            : border ? ((x + z) % 2 == 0 ? COPPER_CHISEL : TEAL) : CALCITE;
                    put(out, new BlockPos(x, 102, z), tile);
                }
                for (int x : new int[]{12, 16}) {
                    put(out, new BlockPos(x, 103, 31), POST_TEAL);
                    put(out, new BlockPos(x, 104, 31), SPIRE);
                }
            }
            return List.copyOf(out.values());
        }

        @Override List<Vec3> pads(Vec3 center) {
            return List.of(
                    center.add(-2, 4, -13),
                    center.add(2, 4, -13),
                    center.add(-2, 4, 13),
                    center.add(2, 4, 13),
                    new Vec3(0.5, 103, 14.5),
                    new Vec3(0.5, 103, 22.5),
                    new Vec3(14.5, 103, 30.5)
            );
        }

        /** North statue sits clear north of East Main Bridge (Z=24..28) at Z=18.5, Y=111.5. */
        @Override Vec3 statueAnchor(Vec3 center, boolean north) {
            return north ? center.add(0, 8.5, -28.0) : center.add(0, 6.5, 19.0);
        }

        @Override SkyAwakening.FormationPreview preview(Vec3 center, boolean north) {
            int sign = north ? -1 : 1;
            var islands = new ArrayList<SkyAwakening.IslandSpec>();
            var links = new ArrayList<SkyAwakening.LinkSpec>();
            islands.add(new SkyAwakening.IslandSpec(center.add(0, 4, sign * 13.0), 4.5, 2.5, true));
            links.add(new SkyAwakening.LinkSpec(center.add(0, 0, sign * 5.0), center.add(0, 4, sign * 11.0)));
            links.add(new SkyAwakening.LinkSpec(center.add(-5, 0, sign * 4.5), center.add(-5, 4, sign * 12.5)));
            links.add(new SkyAwakening.LinkSpec(center.add(5, 0, sign * 4.5), center.add(5, 4, sign * 12.5)));
            double midZ = north ? 14.5 : 22.5;
            islands.add(new SkyAwakening.IslandSpec(new Vec3(0.5, 103, midZ), 2.5, 2.5, true));
            links.add(new SkyAwakening.LinkSpec(new Vec3(-7.0, 103, midZ), new Vec3(7.0, 103, midZ)));
            List<Vec3> stops;
            if (!north) {
                islands.add(new SkyAwakening.IslandSpec(new Vec3(14.5, 103, 30.0), 2.5, 1.5, true));
                links.add(new SkyAwakening.LinkSpec(new Vec3(14.5, 103, 27.0), new Vec3(14.5, 103, 32.5)));
                stops = List.of(new Vec3(14.5, 103.0, 34.5));
            } else {
                stops = List.of(new Vec3(-4.0, 103.0, 34.5), new Vec3(33.0, 103.0, 34.5));
            }
            return new SkyAwakening.FormationPreview(List.copyOf(islands), List.copyOf(links), stops, conduitPos(center, north));
        }

        @Override List<Vec3> strikeZones(Vec3 center, boolean north, int pattern) {
            int sign = north ? -1 : 1;
            return switch (pattern & 3) {
                case 0 -> List.of(center.add(-5.5, 0, 0), center.add(5.5, 0, 0));
                case 1 -> List.of(center.add(-2.8, 4, sign * 13.0), center.add(2.8, 4, sign * 13.0));
                case 2 -> List.of(new Vec3(0.5, 103, north ? 14.5 : 22.5), center.add(0, 4, sign * 11.5));
                default -> List.of(center.add(0, 0, sign * 4.5), center.add(0, 4, sign * 14.0));
            };
        }

        @Override Vec3 fallbackPoint() { return SkyGarden.ALTAR; }

        @Override Vec3 evacuationSafePoint(Vec3 pos) {
            if (pos.x < 12.0) {
                return new Vec3(pos.x < 0 ? -7.5 : 7.5, 103.0, Math.clamp(pos.z, 10.0, 26.0));
            }
            if (pos.z < 35.0) {
                return new Vec3(Math.clamp(pos.x, 9.0, 36.0), 103.0, 26.5);
            }
            return fallbackPoint();
        }

        @Override List<SkyShuttle> shuttles(ServerLevel level) {
            var host = SkyGarden.activeFerry(level);
            return host != null ? List.of(host.ferry()) : List.of();
        }

        @Override void applyFormationStops(ServerLevel level, boolean northOpen) {
            for (var ferry : shuttles(level)) ferry.setMidStopEnabled(!northOpen);
        }

        @Override boolean verifyRoutes(ServerLevel level, Vec3 center, boolean northOpen) {
            if (!RealmTerrain.supports(level, BlockPos.containing(center).below())) return false;
            int sign = northOpen ? -1 : 1;
            int midZ = northOpen ? 14 : 22;
            var base = BlockPos.containing(center);
            boolean ok = clearPassage(level, new BlockPos(-8, 102, 26))
                    && clearPassage(level, new BlockPos(37, 102, 26))
                    && clearPassage(level, new BlockPos(14, 102, 26))
                    && clearPassage(level, new BlockPos(0, 102, midZ))
                    && clearPassage(level, base.offset(0, 3, sign * 13));
            if (!northOpen) {
                ok &= clearPassage(level, new BlockPos(14, 102, 30));
            }
            return ok;
        }
    };

    static SkyAwakeningLayouts of(boolean cherry) { return cherry ? CHERRY : CLOUDFORGE; }

    abstract String mapHash();
    abstract List<RealmTerrain.Cell> buildFormation(Vec3 center, boolean north);
    abstract List<Vec3> pads(Vec3 center);
    abstract Vec3 statueAnchor(Vec3 center, boolean north);
    abstract SkyAwakening.FormationPreview preview(Vec3 center, boolean north);
    abstract List<Vec3> strikeZones(Vec3 center, boolean north, int pattern);
    abstract Vec3 fallbackPoint();
    abstract Vec3 evacuationSafePoint(Vec3 pos);
    abstract List<SkyShuttle> shuttles(ServerLevel level);
    abstract void applyFormationStops(ServerLevel level, boolean northOpen);
    abstract boolean verifyRoutes(ServerLevel level, Vec3 center, boolean northOpen);

    Vec3 conduitPos(Vec3 center, boolean north) {
        return center.add(0, 4.0, north ? -14.0 : 14.0);
    }

    private static void buildSanctum(LinkedHashMap<BlockPos, RealmTerrain.Cell> out,
                                     BlockPos base, int sign, boolean cherry) {
        var lightTile = cherry ? PEARL_LIGHT : GOLD_LIGHT;
        for (int z = 5; z <= 15; z++) {
            int halfW = z >= 11 ? 4 : 2;
            for (int x = -halfW; x <= halfW; x++) {
                if (z <= 7 && x == 0) continue;
                boolean edge = Math.abs(x) == halfW || z == 15;
                var tile = (z == 14 && x == 0) ? AMETHYST
                        : (z == 13 && Math.abs(x) == 2) ? lightTile
                        : edge ? (z % 2 == 0 ? COPPER_OX : TEAL)
                        : x == 0 ? CARVED
                        : Math.abs(x) == 1 ? BRICK : CALCITE;
                put(out, base.offset(x, Math.min(3, z - 5), sign * z), tile);
            }
        }
        // Outer corner lantern spires only (keep side entrance mouths at z=11..13 unobstructed)
        for (int sx : new int[]{-4, 4}) {
            put(out, base.offset(sx, 4, sign * 15), POST_TEAL);
            put(out, base.offset(sx, 5, sign * 15), SPIRE);
        }
    }

    private static boolean clearPassage(ServerLevel level, BlockPos floor) {
        return RealmTerrain.supports(level, floor)
                && level.isEmptyBlock(floor.above())
                && level.isEmptyBlock(floor.above(2));
    }

    private static void put(LinkedHashMap<BlockPos, RealmTerrain.Cell> out, BlockPos p, RealmTerrain.Tile tile) {
        out.put(p, new RealmTerrain.Cell(p.getX(), p.getY(), p.getZ(), tile));
    }
}
