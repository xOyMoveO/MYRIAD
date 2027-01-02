package com.myriad.game.realm;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.CloudforgeEvents;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;

/** Strong Sky City (Awakening of the Gods · 诸神苏醒).
 * Rearranges a full multi-island satellite cluster with bridge connections while preserving two
 * independent entrances per island, previews connection changes before shifting, pauses and
 * resumes shuttle cruises around transitions with safe evacuation, and awakens the twin giant
 * celestial statues without ever duplicating the Warden or Celestial Core.
 */
public final class SkyAwakening {
    public static final int NOTICE = 160;
    public static final int EVACUATE_GRACE = 60;
    public static final int INTERVAL = 900;
    public static final int STATUE_INTERVAL = 440;
    public static final int STATUE_WARN = 60;
    public static final int STATUE_CALM_DURATION = 520;
    public static final double STATUE_STRIKE_RADIUS = 3.6;

    public enum ShiftPhase { STABLE, WARNING, EVACUATING }
    public enum StatueState { AWAKENED, RESONANT, JUDGEMENT_WARN, JUDGEMENT_STRIKE }

    /** Public preview footprint of an awakening island/bridge cluster, shared by 3D preview & minimap. */
    public record IslandSpec(Vec3 center, double halfX, double halfZ, boolean windPad) {}
    public record LinkSpec(Vec3 start, Vec3 end) {}
    public record FormationPreview(List<IslandSpec> islands, List<LinkSpec> links, Vec3 conduit) {}

    private final ServerLevel level;
    private final boolean cherry;
    private final RealmTerrain terrain;
    private final List<RealmTerrain.Cell> north, south;
    private final HashSet<BlockPos> northPos = new HashSet<>(), southPos = new HashSet<>();
    private final TerrainPatch.Surface<BlockPos, BlockState> surface;
    private final Vec3 center;

    private long next, last = -1;
    private long evacuateUntil = Long.MIN_VALUE;
    private long nextStatueAt = Long.MIN_VALUE;
    private long statueImpactAt = Long.MIN_VALUE;
    private long calmUntil = Long.MIN_VALUE;
    private int statuePattern;
    private int shiftCount;
    private int statueStrikes;
    private boolean active, northOpen, shuttleHeld;
    private ShiftPhase shiftPhase = ShiftPhase.STABLE;
    private StatueState statueState = StatueState.AWAKENED;

    public SkyAwakening(ServerLevel level, Path root, UUID session, boolean cherry, boolean northFirst) {
        this.level = level;
        this.cherry = cherry;
        this.center = SkyEncounter.layout(cherry).center();
        this.northOpen = northFirst;
        this.north = buildFormation(cherry, center, true);
        this.south = buildFormation(cherry, center, false);
        var all = new LinkedHashMap<BlockPos, RealmTerrain.Cell>();
        for (var c : north) {
            northPos.add(c.pos());
            if (all.putIfAbsent(c.pos(), c) != null) throw new IllegalArgumentException("Overlap in north awakening " + c);
        }
        for (var c : south) {
            southPos.add(c.pos());
            if (all.putIfAbsent(c.pos(), c) != null) throw new IllegalArgumentException("Overlap in south awakening " + c);
        }
        var allowed = HashSet.newHashSet(all.size());
        allowed.addAll(all.keySet());
        terrain = new RealmTerrain(root.resolve("sky-awakening.json"), level, session,
                cherry ? SkyGarden.FRONTLINE : SkyApproach.CF1, List.copyOf(all.values()), allowed::contains);
        surface = RealmTerrain.retractable(level, session);
    }

    /** Construct the multi-island satellite cluster & bridges for one formation (north=true / south=false). */
    private static List<RealmTerrain.Cell> buildFormation(boolean cherry, Vec3 center, boolean north) {
        var out = new LinkedHashMap<BlockPos, RealmTerrain.Cell>();
        var base = BlockPos.containing(center);
        int sign = north ? -1 : 1;
        var lightTile = cherry ? PEARL_LIGHT : GOLD_LIGHT;
        var accentTile = cherry ? CHERRY_STONE : COPPER_CHISEL;

        // 1. Central Shifting Wind Sanctum & Twin Ceremonial Stairways (clears North Ring Anchor at x=0,z=-5 & South Gate)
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
        // Sanctum corner lanterns & conduit plinth (zero overlap with walkway)
        for (int sx : new int[]{-4, 4}) {
            put(out, base.offset(sx, 4, sign * 15), POST_TEAL);
            put(out, base.offset(sx, 5, sign * 15), SPIRE);
            put(out, base.offset(sx, 4, sign * 11), POST_GOLD);
            put(out, base.offset(sx, 5, sign * 11), SPIRE);
        }
        // Sculpted underside keel for Cloudforge Sanctum (Cherry keeps Y=103..105 clear for ferry headroom)
        if (!cherry) {
            for (int x = -2; x <= 2; x++) for (int z = 12; z <= 14; z++) {
                var keel = (x == 0 && z == 13) ? AMETHYST : (Math.abs(x) == 2 || z != 13) ? TEAL_SOFFIT : TEAL;
                put(out, base.offset(x, 2, sign * z), keel);
            }
            put(out, base.offset(0, 1, sign * 13), PENDANT);
        }

        if (!cherry) {
            // 2. Cloudforge West & East Shifting Relay Islands + Dual Bridges (Main Bridge <-> Relay <-> Flank Bridge)
            // Every relay island has TWO independent entrances plus a central Wind Beacon.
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
                // Tapered floating island keel under Relay Island
                for (int ax = 16; ax <= 19; ax++) for (int az = 8; az <= 11; az++) {
                    boolean rim = ax == 16 || ax == 19 || az == 8 || az == 11;
                    put(out, new BlockPos(side * ax, 101, sign * az), rim ? TEAL : PRISM_BRICK);
                }
                for (int ax = 17; ax <= 18; ax++) for (int az = 9; az <= 10; az++)
                    put(out, new BlockPos(side * ax, 100, sign * az), AMETHYST);
                put(out, new BlockPos(side * 17, 99, sign * 9), PENDANT);
                // Outer corner lantern spires (both bridge mouths stay 100% open)
                for (int ax : new int[]{15, 20}) {
                    put(out, new BlockPos(side * ax, 103, sign * 12), POST_TEAL);
                    put(out, new BlockPos(side * ax, 104, sign * 12), SPIRE);
                }
                // Entrance 1: Main Bridge Connector (|X|=17..19, Z=sign*3 at Y=103 step over low parapet, Z=sign*(4..6) at Y=102)
                for (int ax = 17; ax <= 19; ax++) {
                    put(out, new BlockPos(side * ax, 103, sign * 3), ax == 18 ? CARVED : BRICK);
                    for (int az = 4; az <= 6; az++) {
                        put(out, new BlockPos(side * ax, 102, sign * az),
                                ax == 18 ? (az == 5 ? COPPER_GOLD : CARVED) : CALCITE);
                    }
                }
                put(out, new BlockPos(side * 18, 101, sign * 5), TEAL_SOFFIT);
                // Entrance 2: Flank Bridge Connector (|X|=21..28, Z=sign*(8..10), Y=102 directly flush to Flank Bridge |X|=29)
                for (int ax = 21; ax <= 28; ax++) for (int az = 8; az <= 10; az++) {
                    var tile = az == 9 ? (ax % 3 == 0 ? COPPER_CHISEL : CARVED)
                            : (ax % 4 == 0 ? BRICK : CALCITE);
                    put(out, new BlockPos(side * ax, 102, sign * az), tile);
                }
                for (int ax : new int[]{23, 26}) put(out, new BlockPos(side * ax, 101, sign * 9), TEAL_SOFFIT);
                put(out, new BlockPos(side * 24, 103, sign * 10), QUARTZ_CAP);
                put(out, new BlockPos(side * 25, 103, sign * 10), QUARTZ_CAP);
            }
        } else {
            // 2. Cherry Frontline Cross-Span Shifting Relay Island + Dual Skybridges (all Y>=102 for >=18 brush clearance)
            // North Formation opens Z=12..16 cross-span; South Formation opens Z=20..24 cross-span + Mid-Ferry Pier!
            int midZ = north ? 14 : 22;
            // 5x5 Cross-Span Floating Island centered at (0, 102, midZ)
            for (int x = -2; x <= 2; x++) for (int dz = -2; dz <= 2; dz++) {
                boolean border = Math.abs(x) == 2 || Math.abs(dz) == 2;
                var tile = (x == 0 && dz == 0) ? PEARL_LIGHT
                        : (Math.abs(x) <= 1 && Math.abs(dz) <= 1 && (x == 0 || dz == 0)) ? AMETHYST
                        : border ? ((x + dz) % 2 == 0 ? COPPER_OX : accentTile) : CALCITE;
                put(out, new BlockPos(x, 102, midZ + dz), tile);
            }
            for (int sx : new int[]{-2, 2}) for (int sz : new int[]{-2, 2}) {
                put(out, new BlockPos(sx, 103, midZ + sz), POST_TEAL);
                put(out, new BlockPos(sx, 104, midZ + sz), SPIRE);
            }
            // Entrance 1 (West Bridge X=-7) & Entrance 2 (East Bridge X=7) through natural railing openings
            for (int side : new int[]{-1, 1}) {
                for (int ax = 3; ax <= 6; ax++) for (int dz = -1; dz <= 1; dz++) {
                    var tile = dz == 0 ? (ax == 4 ? COPPER_GOLD : CARVED) : CALCITE;
                    put(out, new BlockPos(side * ax, 102, midZ + dz), tile);
                }
            }
            // South Formation also opens the Mid-Ferry Docking Island (X=12..16, Z=28..31) connecting East Bridge to Ferry MID!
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
        }
        return List.copyOf(out.values());
    }

    private static void put(LinkedHashMap<BlockPos, RealmTerrain.Cell> out, BlockPos p, RealmTerrain.Tile tile) {
        out.put(p, new RealmTerrain.Cell(p.getX(), p.getY(), p.getZ(), tile));
    }

    /** Wind launch stations on both formations (only open blocks have solid ground to stand on). */
    public List<Vec3> pads() {
        var list = new ArrayList<Vec3>();
        list.add(center.add(-2, 4, -13));
        list.add(center.add(2, 4, -13));
        list.add(center.add(-2, 4, 13));
        list.add(center.add(2, 4, 13));
        if (!cherry) {
            list.add(new Vec3(-17.5, 103, -9.5));
            list.add(new Vec3(17.5, 103, -9.5));
            list.add(new Vec3(-17.5, 103, 9.5));
            list.add(new Vec3(17.5, 103, 9.5));
        } else {
            list.add(new Vec3(0.5, 103, 14.5));
            list.add(new Vec3(0.5, 103, 22.5));
        }
        return List.copyOf(list);
    }

    /** Monumental Giant Celestial Statue world anchor for the given bank (north or south). */
    public static Vec3 statueAnchor(boolean cherry, boolean north) {
        var c = SkyEncounter.layout(cherry).center();
        return c.add(0, 6.5, north ? (cherry ? -19.0 : -24.5) : (cherry ? 19.0 : 24.5));
    }

    /** Active Resonance Conduit pedestal on the currently open Sanctum Island. */
    public static Vec3 conduitPos(boolean cherry, boolean north) {
        var c = SkyEncounter.layout(cherry).center();
        return c.add(0, 4.0, north ? -14.0 : 14.0);
    }

    public Vec3 conduitPos() { return conduitPos(cherry, northOpen); }

    /** Public connection & island preview for either formation, shared by 3D renderer and minimap. */
    public static FormationPreview preview(boolean cherry, boolean north) {
        var c = SkyEncounter.layout(cherry).center();
        int sign = north ? -1 : 1;
        var islands = new ArrayList<IslandSpec>();
        var links = new ArrayList<LinkSpec>();
        islands.add(new IslandSpec(c.add(0, 4, sign * 13.0), 4.5, 2.5, true));
        links.add(new LinkSpec(c.add(0, 0, sign * 5.0), c.add(0, 4, sign * 11.0)));
        if (!cherry) {
            for (int side : new int[]{-1, 1}) {
                Vec3 relay = new Vec3(side * 17.5, 103, sign * 9.5);
                islands.add(new IslandSpec(relay, 3.0, 3.0, true));
                links.add(new LinkSpec(new Vec3(side * 18.0, 103, sign * 2.5), new Vec3(side * 18.0, 103, sign * 7.0)));
                links.add(new LinkSpec(new Vec3(side * 20.5, 103, sign * 9.0), new Vec3(side * 29.0, 103, sign * 9.0)));
            }
        } else {
            double midZ = north ? 14.5 : 22.5;
            islands.add(new IslandSpec(new Vec3(0.5, 103, midZ), 2.5, 2.5, true));
            links.add(new LinkSpec(new Vec3(-7.0, 103, midZ), new Vec3(7.0, 103, midZ)));
            if (!north) {
                islands.add(new IslandSpec(new Vec3(14.5, 103, 30.0), 2.5, 1.5, false));
                links.add(new LinkSpec(new Vec3(14.5, 103, 27.0), new Vec3(14.5, 103, 32.5)));
            }
        }
        return new FormationPreview(List.copyOf(islands), List.copyOf(links), conduitPos(cherry, north));
    }

    /** Public symmetric Judgement Sweep hazard circles (never locked onto a player, identical server/client). */
    public static List<Vec3> strikeZones(boolean cherry, boolean north, int pattern) {
        var c = SkyEncounter.layout(cherry).center();
        int sign = north ? -1 : 1;
        return switch (pattern & 3) {
            case 0 -> List.of(c.add(-5.5, 0, 0), c.add(5.5, 0, 0));
            case 1 -> List.of(c.add(-2.8, 4, sign * 13.0), c.add(2.8, 4, sign * 13.0));
            case 2 -> cherry
                    ? List.of(new Vec3(0.5, 103, north ? 14.5 : 22.5), c.add(0, 4, sign * 11.5))
                    : List.of(new Vec3(-17.5, 103, sign * 9.5), new Vec3(17.5, 103, sign * 9.5));
            default -> List.of(c.add(0, 0, sign * 6.0), c.add(0, 4, sign * 14.0));
        };
    }

    /** Install Awakened Sky City: reserve both clusters, open initial active formation, awaken statue clock. */
    public boolean install(long elapsed) throws IOException {
        if (active || !(Boolean.getBoolean("myriad.combatTests") || com.myriad.game.GameManager.isLiveRealmfall())
                || elapsed < 0
                || !RealmTerrain.supports(level, BlockPos.containing(center).below())) return false;
        for (var half : List.of(north, south)) {
            for (var c : half) {
                var p = c.pos();
                if (!level.isLoaded(p) || !level.getBlockState(p).is(Blocks.AIR)) return false;
            }
        }
        if (!terrain.reserveMoving()) return false;
        if (!toggle(northOpen ? north : south, true)) {
            if (!restore()) throw new IOException("Awakening island cluster needs recovery");
            return false;
        }
        next = elapsed + INTERVAL;
        nextStatueAt = elapsed + STATUE_INTERVAL;
        statueImpactAt = Long.MIN_VALUE;
        calmUntil = Long.MIN_VALUE;
        evacuateUntil = Long.MIN_VALUE;
        shiftPhase = ShiftPhase.STABLE;
        statueState = StatueState.AWAKENED;
        active = true;
        return true;
    }

    /** Atomically open or retract one full multi-tile formation with exact rollback on obstruction. */
    private boolean toggle(List<RealmTerrain.Cell> half, boolean open) {
        var air = Blocks.AIR.defaultBlockState();
        for (var c : half) {
            var p = c.pos();
            if (!level.isLoaded(p) || level.getBlockEntity(p) != null) return false;
            var expected = open ? air : c.tile().state;
            if (!surface.read(p).equals(expected)) return false;
            if (!level.getEntitiesOfClass(Entity.class, new AABB(p).expandTowards(0, open ? 2.0 : .15, 0)).isEmpty())
                return false;
        }
        var written = new ArrayList<RealmTerrain.Cell>(half.size());
        for (var c : open ? half : half.reversed()) {
            var p = c.pos();
            var target = open ? c.tile().state : air;
            surface.set(p, target);
            if (!surface.read(p).equals(target)) {
                for (var prev : written.reversed()) {
                    surface.set(prev.pos(), open ? air : prev.tile().state);
                }
                return false;
            }
            written.add(c);
        }
        return true;
    }

    /** Hold or release arena shuttles during island rearrangement transitions. */
    private void setShuttleHold(boolean hold) {
        if (shuttleHeld == hold) return;
        shuttleHeld = hold;
        if (cherry) {
            var host = SkyGarden.activeFerry(level);
            if (host != null) host.ferry().setShiftHold(hold);
        } else {
            var city = SkyCity.active(level);
            if (city != null) for (var ferry : city.ferries()) ferry.setShiftHold(hold);
        }
    }

    /** Check whether any live player stands on or immediately above the given formation. */
    private List<ServerPlayer> occupantsOf(boolean northSide, List<ServerPlayer> seats) {
        var set = northSide ? northPos : southPos;
        var found = new ArrayList<ServerPlayer>();
        for (var p : seats) {
            if (!CloudforgeEvents.live(p) || p.level() != level) continue;
            var below = BlockPos.containing(p.position().add(0, -0.05, 0));
            var at = BlockPos.containing(p.position());
            if (set.contains(below) || set.contains(at)) found.add(p);
        }
        return found;
    }

    /** Relocate any lingering player after full warning + evacuation grace to the nearest permanent safe deck. */
    private void evacuateOccupants(List<ServerPlayer> occupants) {
        Vec3 fallback = cherry ? SkyGarden.ALTAR : SkyEncounter.CENTER;
        for (var p : occupants) {
            Vec3 safe = fallback;
            if (!cherry && Math.abs(p.getX()) > 12.0) {
                safe = new Vec3(Math.copySign(18.0, p.getX()), 103.0, 0.5);
            } else if (cherry && p.getX() < 12.0) {
                safe = new Vec3(p.getX() < 0 ? -7.5 : 7.5, 103.0, Math.clamp(p.getZ(), 10.0, 26.0));
            }
            if (!SkyFortress.land(p, safe)) SkyFortress.land(p, fallback);
            if (!(p instanceof AiHeroPlayer))
                p.sendSystemMessage(Component.translatable("realmfall.sky.evacuated"), true);
        }
    }

    /** Verify permanent entrances & active formation support before releasing shuttle hold. */
    private boolean verifyRoutesAndResume() {
        if (!RealmTerrain.supports(level, BlockPos.containing(center).below())) return false;
        if (!cherry) {
            var city = SkyCity.active(level);
            if (city != null) city.refresh();
        }
        com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
        setShuttleHold(false);
        return true;
    }

    /** True if the player can attune the Awakened Giant Statue's Resonance Conduit right now. */
    public boolean canAttune(ServerPlayer player, long now) {
        if (!active || shiftPhase != ShiftPhase.STABLE || now < calmUntil || player.level() != level
                || !CloudforgeEvents.canAct(player)) return false;
        return player.position().distanceToSqr(conduitPos()) <= 9.0;
    }

    /** Attune the active Giant Statue Conduit: calms Judgement sweeps & grants brief Celestial Tailwind.
     * Explicitly NEVER creates or alters Warden Core or SkyEncounter objective state. */
    public boolean attune(ServerPlayer actor, List<ServerPlayer> seats, long now) {
        if (!canAttune(actor, now)) return false;
        calmUntil = now + STATUE_CALM_DURATION;
        statueImpactAt = Long.MIN_VALUE;
        nextStatueAt = calmUntil + 120;
        statueState = StatueState.RESONANT;
        var at = conduitPos();
        level.sendParticles(ParticleTypes.END_ROD, at.x, at.y + 1.0, at.z, 24, 0.9, 0.8, 0.9, 0.08);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, at.x, at.y + 1.2, at.z, 18, 1.1, 0.6, 1.1, 0.09);
        level.playSound(null, at.x, at.y, at.z, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 1.3f, 1.35f);
        var gm = com.myriad.game.GameManager.get();
        var team = gm != null ? gm.factionOf(actor) : null;
        for (var p : seats) {
            if (!CloudforgeEvents.live(p) || p.level() != level) continue;
            if (p == actor || (team != null && gm.factionOf(p) == team && p.position().distanceToSqr(at) <= 100.0)) {
                p.addEffect(new MobEffectInstance(MobEffects.SPEED, 160, 0, false, true, true));
            }
        }
        return true;
    }

    public void tick(long now, List<ServerPlayer> seats) {
        if (!active || now <= last) return;
        last = now;

        // 1. Dynamic Island Cluster Rearrangement State Machine
        if (shiftPhase == ShiftPhase.STABLE && now >= next - NOTICE) {
            // A skipped warning must never turn a delayed change into an instant drop.
            next = now + NOTICE;
            shiftPhase = ShiftPhase.WARNING;
            // Cancel any overlapping statue sweep so players focus cleanly on island transition (Q039).
            statueImpactAt = Long.MIN_VALUE;
            statueState = now < calmUntil ? StatueState.RESONANT : StatueState.AWAKENED;
            for (var p : seats) if (p.level() == level && !(p instanceof AiHeroPlayer))
                p.sendSystemMessage(Component.translatable(northOpen
                        ? "realmfall.sky.south_dock" : "realmfall.sky.north_dock"), true);
        }

        if (shiftPhase == ShiftPhase.WARNING && now >= next - 40) {
            setShuttleHold(true);
        }

        if (shiftPhase == ShiftPhase.WARNING && now >= next) {
            var before = northOpen ? north : south;
            var after = northOpen ? south : north;
            if (tryCommitShift(before, after)) {
                finishShift(now);
            } else {
                // Occupant on departing island: enter 3s urgent evacuation window while keeping deck solid!
                shiftPhase = ShiftPhase.EVACUATING;
                evacuateUntil = now + EVACUATE_GRACE;
                setShuttleHold(true);
                for (var p : seats) if (p.level() == level && !(p instanceof AiHeroPlayer))
                    p.sendSystemMessage(Component.translatable("realmfall.sky.evacuate"), true);
            }
        } else if (shiftPhase == ShiftPhase.EVACUATING) {
            var before = northOpen ? north : south;
            var after = northOpen ? south : north;
            if (tryCommitShift(before, after)) {
                finishShift(now);
            } else if (now >= evacuateUntil) {
                var lingering = occupantsOf(northOpen, seats);
                if (!lingering.isEmpty()) evacuateOccupants(lingering);
                if (tryCommitShift(before, after)) {
                    finishShift(now);
                } else {
                    // External non-player obstruction: keep current deck intact, resume cruise, retry later with full notice.
                    shiftPhase = ShiftPhase.STABLE;
                    evacuateUntil = Long.MIN_VALUE;
                    setShuttleHold(false);
                    next = now + NOTICE + 20;
                }
            }
        }

        // 2. Awakened Giant Statue Judgement Sweep & Resonance State Machine (only while STABLE)
        if (shiftPhase == ShiftPhase.STABLE) {
            if (now < calmUntil) {
                statueState = StatueState.RESONANT;
                statueImpactAt = Long.MIN_VALUE;
            } else if (statueImpactAt != Long.MIN_VALUE) {
                if (now >= statueImpactAt) {
                    resolveStatueJudgement(seats);
                    statueState = StatueState.JUDGEMENT_STRIKE;
                    statueImpactAt = Long.MIN_VALUE;
                    statuePattern = (statuePattern + 1) & 3;
                    nextStatueAt = now + STATUE_INTERVAL;
                } else {
                    statueState = StatueState.JUDGEMENT_WARN;
                }
            } else {
                statueState = StatueState.AWAKENED;
                if (now >= nextStatueAt && next - now > NOTICE + STATUE_WARN + 20) {
                    statueImpactAt = now + STATUE_WARN;
                    statueState = StatueState.JUDGEMENT_WARN;
                    var anchor = statueAnchor(cherry, northOpen);
                    level.playSound(null, anchor.x, anchor.y, anchor.z,
                            SoundEvents.BELL_RESONATE, SoundSource.AMBIENT, 1.4f, 0.72f);
                }
            }
        }

        // 3. Ambient & Warning World Particles (every 10 ticks)
        if (now % 10 == 0) emitAmbientParticles(now);
    }

    private boolean tryCommitShift(List<RealmTerrain.Cell> before, List<RealmTerrain.Cell> after) {
        if (!toggle(after, true)) return false;
        if (toggle(before, false)) {
            northOpen = !northOpen;
            return true;
        }
        if (!toggle(after, false)) throw new IllegalStateException("Failed to retract unused awakening cluster");
        return false;
    }

    private void finishShift(long now) {
        shiftPhase = ShiftPhase.STABLE;
        evacuateUntil = Long.MIN_VALUE;
        next = now + INTERVAL;
        nextStatueAt = Math.max(now + 140, calmUntil + 80);
        shiftCount++;
        verifyRoutesAndResume();
        var anchor = statueAnchor(cherry, northOpen);
        level.playSound(null, anchor.x, anchor.y, anchor.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 1.4f, 0.9f);
    }

    private void resolveStatueJudgement(List<ServerPlayer> seats) {
        statueStrikes++;
        var zones = strikeZones(cherry, northOpen, statuePattern);
        for (var zone : zones) {
            level.sendParticles(ParticleTypes.END_ROD, zone.x, zone.y + 1.0, zone.z, 22, 1.4, 1.6, 1.4, 0.08);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, zone.x, zone.y + 0.6, zone.z, 18, 1.6, 0.4, 1.6, 0.09);
            level.playSound(null, zone.x, zone.y, zone.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.AMBIENT, 0.85f, 1.4f);
        }
        double r2 = STATUE_STRIKE_RADIUS * STATUE_STRIKE_RADIUS;
        for (var p : seats) {
            if (!CloudforgeEvents.live(p) || p.level() != level) continue;
            for (var zone : zones) {
                var d = p.position().subtract(zone);
                if (Math.abs(d.y) <= 2.2 && d.horizontalDistanceSqr() <= r2) {
                    float hp = p.getHealth();
                    NpcCombat.environmentHit(p, p.getMaxHealth() * 0.10f, DamageCalc.Kind.MAGIC);
                    if (p.isAlive() && p.getHealth() < hp && !SkyCamps.resistKnockback(p)) {
                        var away = d.horizontalDistanceSqr() > 1e-4
                                ? d.multiply(1, 0, 1).normalize() : new Vec3(0, 0, northOpen ? 1 : -1);
                        p.setDeltaMovement(away.scale(0.28).add(0, 0.14, 0));
                        p.syncVelocity = true;
                    }
                    break;
                }
            }
        }
    }

    private void emitAmbientParticles(long now) {
        var activePreview = preview(cherry, northOpen);
        for (var isl : activePreview.islands()) {
            var p = isl.center();
            var pt = shiftPhase == ShiftPhase.EVACUATING ? ParticleTypes.FLAME
                    : shiftPhase == ShiftPhase.WARNING ? ParticleTypes.WAX_ON : ParticleTypes.END_ROD;
            level.sendParticles(pt, p.x, p.y + 0.25, p.z, 6, 0.7, 0.15, 0.7, 0.02);
        }
        if (shiftPhase != ShiftPhase.STABLE) {
            var targetPreview = preview(cherry, !northOpen);
            for (var isl : targetPreview.islands()) {
                var p = isl.center();
                level.sendParticles(ParticleTypes.WAX_ON, p.x, p.y + 0.3, p.z, 5, 0.9, 0.15, 0.9, 0.02);
            }
        }
        var conduit = conduitPos();
        level.sendParticles(now < calmUntil ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.ENCHANT,
                conduit.x, conduit.y + 0.9, conduit.z, 5, 0.45, 0.4, 0.45, 0.03);
        if (statueState == StatueState.JUDGEMENT_WARN) {
            for (var z : strikeZones(cherry, northOpen, statuePattern))
                level.sendParticles(ParticleTypes.FLAME, z.x, z.y + 0.2, z.z, 8, 1.3, 0.1, 1.3, 0.02);
        }
    }

    /** Compact 25-bit wire summary synced inside SkyBattlePayload (0 when Awakening is inactive). */
    public int packState(long now) {
        if (!active) return 0;
        int shiftCd = switch (shiftPhase) {
            case WARNING -> (int) Math.clamp(next - now, 0, 255);
            case EVACUATING -> (int) Math.clamp(evacuateUntil - now, 0, 255);
            case STABLE -> 0;
        };
        int statueCd = statueState == StatueState.JUDGEMENT_WARN && statueImpactAt != Long.MIN_VALUE
                ? (int) Math.clamp(statueImpactAt - now, 0, 127)
                : statueState == StatueState.RESONANT ? (int) Math.clamp((calmUntil - now) / 5, 0, 127) : 0;
        return 1
                | (northOpen ? 2 : 0)
                | ((shiftPhase.ordinal() & 3) << 2)
                | ((shiftCd & 255) << 4)
                | ((statueState.ordinal() & 3) << 12)
                | ((statueCd & 127) << 14)
                | ((statuePattern & 3) << 21)
                | (shuttleHeld ? (1 << 23) : 0)
                | (now < calmUntil ? (1 << 24) : 0);
    }

    public static boolean unpackEnabled(int packed) { return (packed & 1) != 0; }
    public static boolean unpackNorth(int packed) { return (packed & 2) != 0; }
    public static ShiftPhase unpackShiftPhase(int packed) {
        int idx = (packed >> 2) & 3;
        return idx < ShiftPhase.values().length ? ShiftPhase.values()[idx] : ShiftPhase.STABLE;
    }
    public static int unpackShiftCountdown(int packed) { return (packed >> 4) & 255; }
    public static StatueState unpackStatueState(int packed) { return StatueState.values()[(packed >> 12) & 3]; }
    public static int unpackStatueTicks(int packed) { return (packed >> 14) & 127; }
    public static int unpackStatuePattern(int packed) { return (packed >> 21) & 3; }
    public static boolean unpackShuttleHeld(int packed) { return ((packed >> 23) & 1) != 0; }
    public static boolean unpackCalmed(int packed) { return ((packed >> 24) & 1) != 0; }

    public boolean active() { return active; }
    public boolean northOpen() { return northOpen; }
    public ShiftPhase shiftPhase() { return shiftPhase; }
    public StatueState statueState() { return statueState; }
    public int statuePattern() { return statuePattern; }
    public boolean shuttleHeld() { return shuttleHeld; }
    public int shiftCount() { return shiftCount; }
    public int statueStrikes() { return statueStrikes; }
    public List<RealmTerrain.Cell> activeCells() { return northOpen ? north : south; }
    public List<RealmTerrain.Cell> inactiveCells() { return northOpen ? south : north; }

    public boolean restore() throws IOException {
        setShuttleHold(false);
        active = false;
        shiftPhase = ShiftPhase.STABLE;
        statueState = StatueState.AWAKENED;
        statueImpactAt = Long.MIN_VALUE;
        evacuateUntil = Long.MIN_VALUE;
        return terrain.restore() == TerrainPatch.Result.CLEAN;
    }

    public void releaseAfterSave() throws IOException { terrain.releaseAfterSave(); }
}
