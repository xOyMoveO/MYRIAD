package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.worlds.InversionGravity.HEIGHT;
import static net.minecraft.core.Direction.*;

/** Q260–276. Isolated paired faces, running from 3:30. Never writes a live tower or camp. */
public final class Inversion implements RealmScene {
    private static final int OPEN = 3000, FLIP = 5400, RETURN = 10100, FINAL = 10200;
    private static final int CHANNEL = 40;
    private static final double REACH = 1.8;
    private static final List<String> STAGES = List.of("earth", "sky", "hammer", "spear", "console");
    private enum Power { RISE, SIDE, LINK }
    private record Attempt(Member member, String action, Vec3 point) {}
    private final Map<UUID, InversionGravity> seats = new HashMap<>();
    private final Map<Boolean, Integer> towers = new HashMap<>(Map.of(true, 5, false, 5));
    private final Map<UUID, Long> nextStrike = new HashMap<>();
    private final Map<UUID, Hint> hints = new HashMap<>();
    private final Set<UUID> forced = new HashSet<>();
    private Site site;
    private CarrierDeck tread;

    // The ceiling remains the contact surface. The tread has no independent client collision.
    private Vec3 tread(long time) {
        long phase=Math.floorMod(time-OPEN,120);
        return site.center().add(3-Math.abs(60-phase)*.1, HEIGHT, site.cherry()?-2:2);
    }
    private static boolean running(long time) {
        return time>=OPEN && time<RETURN && (time<FLIP || time>=FLIP+100);
    }

    private long tick = -1, started, expires, armed, ends;
    private int stage, core;
    private UUID channel;
    private Boolean winner;
    private Power power;
    private boolean closed;

    public Direction up(UUID seat) { return seats.containsKey(seat) ? seats.get(seat).up() : UP; }
    public int charges(UUID seat) { return seats.containsKey(seat) ? seats.get(seat).charges() : 2; }
    public int tower(boolean guardian) { return towers.get(guardian); }
    public int stage() { return stage; }
    public Boolean winner() { return winner; }
    public boolean field() { return power != null && tick >= armed; }

    @Override public List<Cell> layout(Site site) {
        var origin = BlockPos.containing(site.center());
        var cells = new ArrayList<Cell>();
        for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) {
            int radius = x * x + z * z;
            var tile = radius == 0 || radius == 16 ? Tile.LIGHT : radius >= 32 && radius <= 40
                    ? Tile.INLAY : (x == 0 || z == 0) ? Tile.TEAL : Tile.MARBLE;
            cells.add(new Cell(origin.getX() + x, origin.getY() + HEIGHT, origin.getZ() + z, tile));
        }
        for (int side : new int[]{-1, 1}) for (int y = 0; y < HEIGHT; y++) {
            for (int j = -4; j <= 4; j++) {
                Tile wall = y == 5 ? Tile.INLAY : j == 0 ? Tile.LIGHT : y < 5 ? Tile.TEAL : Tile.RIB;
                cells.add(new Cell(origin.getX() + j, origin.getY() + y, origin.getZ() + side * 8, wall));
            }
            for (int z = -6; z <= 6; z++) if (Math.abs(z) >= 2) {
                Tile wall = z == gateZ(site) ? Tile.LIGHT : y == 5 ? Tile.INLAY : y < 5 ? Tile.LAPIS : Tile.TRIM;
                cells.add(new Cell(origin.getX() + side * 8, origin.getY() + y, origin.getZ() + z, wall));
            }
        }
        return List.copyOf(cells);
    }

    private static int gateZ(Site s) { return s.cherry() ? 4 : -4; }
    private boolean upper() { return tick >= FLIP + 100 && tick < FINAL; }
    private boolean switching() { return tick >= FLIP && tick < FLIP + 100 || tick >= RETURN && tick < FINAL; }
    private long warning() {
        if (tick >= FLIP - 400 && tick < FLIP) return FLIP;
        return tick >= RETURN - 500 && tick < RETURN ? RETURN : -1;
    }

    private Vec3 level(Member m, int x, int z, boolean sky) {
        return site.center().add(x, sky ? HEIGHT - m.player().getBbHeight() : 0, z);
    }
    private static boolean near(Member m, Vec3 point) { return m.feet().distanceToSqr(point) <= REACH * REACH; }
    private Vec3 gate(Member m) {
        return level(m, m.feet().x < site.center().x ? -5 : 5, gateZ(site), up(m.id()) == DOWN);
    }
    private Vec3 node(Member m) {
        return switch (stage) {
            case 0 -> level(m, 0, -gateZ(site), false);
            case 1 -> level(m, 0, gateZ(site), true);
            case 2 -> level(m, -3, 0, false);
            case 3 -> level(m, 3, 0, true);
            default -> site.center();
        };
    }

    private Hint point(Member m, String action, Vec3 point, long end, boolean active) {
        return new Hint("inversion." + action, point, (int) Math.max(0, end - tick),
                active && m.canAct() && !m.interrupted() && !m.player().isPassenger() && near(m, point));
    }

    private Hint guide(Member m) {
        var seat = seats.get(m.id());
        if (switching() || warning() >= 0) return point(m, switching() ? "sea" : "warning", site.center(),
                switching() ? tick < RETURN ? FLIP + 100 : FINAL : warning(), false);
        if (seat.busy()) return point(m, "turn", m.feet(), seat.until(), false);
        if (seat.up() != UP && m.player().isShiftKeyDown() && !forced.contains(m.id()))
            return point(m, "descend", m.feet(), tick + 100, seat.canReach(m.player(), UP));
        if (power != null) {
            Vec3 anchor = level(m, 0, -gateZ(site), seat.up() == DOWN);
            if (winner != m.guardian()) {
                if (power != Power.LINK && tick < armed && near(m, anchor)) {
                    return point(m, "anchor", anchor, armed, true);
                }
                return point(m, "break", level(m, 0, 0, seat.up() == DOWN), tick < armed ? armed : ends, true);
            }
            if (power == Power.LINK && field()) return point(m, "bridge", gate(m), ends, true);
            return point(m, tick < armed ? "arming" : "active", site.center(), tick < armed ? armed : ends, false);
        }
        if (winner != null && winner == m.guardian() && tick < expires) {
            int x = (int) Math.round((m.feet().x - site.center().x) / 4);
            int pad = Math.clamp(x, -1, 1);
            String key = pad == -1 ? "side" : pad == 1 ? "link" : "rise";
            return point(m, key, level(m, pad * 4, 0, false), expires, true);
        }
        boolean quest = tick >= FINAL && stage < STAGES.size();
        boolean sky = quest ? stage == 1 || stage == 3 : upper();
        Vec3 goal = quest ? node(m) : level(m, m.guardian() ? 5 : -5, 0, sky);
        if (seat.up() == (sky ? DOWN : UP) && near(m, goal)) {
            if (quest) {
                if (m.id().equals(channel)) return point(m, "hold", goal, started + CHANNEL, false);
                return point(m, STAGES.get(stage), goal, 0, true);
            }
            if (tower(!m.guardian()) > 0) return point(m, "mirror", goal, nextStrike.getOrDefault(m.id(), 0L),
                    tick >= nextStrike.getOrDefault(m.id(), 0L));
        }
        if (tick >= OPEN && (seat.up() == (sky ? UP : DOWN) || !quest && near(m, gate(m)))) {
            return point(m, "cross", gate(m), 0, seat.canReach(m.player(), seat.up() == DOWN ? UP : DOWN));
        }
        var surface = seat.aim(m.player(), tick, tick >= OPEN);
        if (surface != null) return new Hint("inversion.flip", surface.soles(), 0, m.canAct() && !m.interrupted());
        if (quest) return point(m, STAGES.get(stage), goal, 0, false);
        if (tower(!m.guardian()) == 0) return point(m, "clear", site.center(), FINAL, false);
        return point(m, "mirror", goal, 0, false);
    }

    @Override public Direction localUp(net.minecraft.server.level.ServerPlayer viewer) {
        return up(viewer.getUUID());
    }

    @Override public Hint hint(Member m) { return hints.get(m.id()); }

    @Override public void tick(Frame frame) {
        if (closed || frame.tick() <= tick) return;
        if (site == null) site = frame.site();
        if (!site.equals(frame.site())) return;
        long last = tick;
        tick = frame.tick();
        hints.clear();
        var live = new HashSet<UUID>();
        var actions = new ArrayList<Attempt>();
        if (power != null && tick >= ends) clearField();
        if (running(tick)) {
            if (tread==null) tread=new CarrierDeck(site);
            tread.mark("inverted",tread(tick).add(0,-.065,0),
                    net.minecraft.world.item.Items.GOLD_BLOCK,2.5f,.11f,1.8f);
        } else if (tread!=null) tread.remove("inverted");
        for (var m : frame.members()) {
            if (!live.add(m.id())) continue;
            var seat = seats.computeIfAbsent(m.id(), id -> new InversionGravity(site));
            if (seat.inside(m.player()) && !m.player().isPassenger()) {
                if (last < RETURN && tick >= RETURN) seat.cross(m.player(), UP, RETURN);
                else if (last < FLIP && tick >= FLIP) seat.cross(m.player(), DOWN, FLIP);
            }
            if (last+1==tick && running(last) && running(tick) && seat.inside(m.player()) && !m.player().isPassenger())
                seat.carry(m.player(),tread(last),tread(tick));
            seat.update(m, tick);
            if (!frame.pressed(m) || !seat.inside(m.player())) continue;
            var choice = guide(m);
            if (choice.actionable() && frame.matches(m,choice.key())) actions.add(new Attempt(m, choice.key().substring("inversion.".length()), choice.point()));
        }
        seats.forEach((id, seat) -> { if (!live.contains(id)) seat.detach(); });
        for (var a : actions) {
            var m = a.member;
            var seat = seats.get(m.id());
            switch (a.action) {
                case "flip" -> {
                    var surface = seat.aim(m.player(), tick, tick >= OPEN);
                    if (surface != null && surface.soles().distanceToSqr(a.point) < .001) seat.start(surface, tick);
                }
                case "descend" -> seat.cross(m.player(), UP, tick);
                case "cross", "bridge" -> seat.cross(m.player(), seat.up() == DOWN ? UP : DOWN,
                        tick - (a.action.equals("bridge") ? 80 : 0));
                case "mirror" -> {
                    towers.compute(!m.guardian(), (side, hp) -> Math.max(0, hp - 1));
                    nextStrike.put(m.id(), tick + 20);
                }
                case "anchor" -> seat.stableUntil = ends;
                case "break" -> { if (power != null && --core <= 0) clearField(); }
                default -> { }
            }
        }
        resolve(frame, actions);
        if (field() && power != Power.LINK) {
            for (var m : frame.members()) if (winner != m.guardian() && !forced.contains(m.id())) {
                var seat = seats.get(m.id());
                var normal = power == Power.RISE ? DOWN : m.feet().z > site.center().z ? NORTH : SOUTH;
                if (seat.force(m.player(), normal, tick)) forced.add(m.id());
            }
        }
        for (var m : frame.members()) hints.put(m.id(), guide(m));
    }

    private void resolve(Frame frame, List<Attempt> actions) {
        if (winner != null) {
            if (power == null && tick < expires) {
                var picks = actions.stream().filter(a -> a.member.guardian() == winner)
                        .map(a -> a.action).filter(key -> List.of("rise", "side", "link").contains(key)).distinct().toList();
                if (picks.size() == 1) {
                    power = Power.valueOf(picks.getFirst().toUpperCase(java.util.Locale.ROOT));
                    expires = tick;
                    armed = tick + 100;
                    ends = armed + (power == Power.LINK ? 500 : 140);
                    core = 2;
                }
            }
            return;
        }
        if (tick < FINAL) return;
        var attempts = actions.stream().filter(a -> a.action.equals(STAGES.get(stage))).map(Attempt::member).toList();
        if (attempts.stream().map(Member::guardian).distinct().count() > 1) {
            channel = null;
            return;
        }
        if (channel == null && !attempts.isEmpty()) {
            channel = attempts.getFirst().id();
            started = tick;
        }
        if (channel == null) return;
        Member holder = frame.members().stream().filter(m -> m.id().equals(channel)).findFirst().orElse(null);
        if (holder == null || !holder.canAct() || holder.interrupted() || !near(holder, node(holder))
                || up(holder.id()) != (stage == 1 || stage == 3 ? DOWN : UP)
                || attempts.stream().anyMatch(m -> m.guardian() != holder.guardian())) {
            channel = null;
            return;
        }
        if (tick >= started + CHANNEL) {
            channel = null;
            if (++stage == STAGES.size()) {
                winner = holder.guardian();
                expires = tick + 1800;
            }
        }
    }

    private void clearField() {
        for (UUID id : forced) seats.get(id).release();
        forced.clear();
        power = null;
    }

    @Override public void disconnect(net.minecraft.server.level.ServerPlayer player) {
        var seat=seats.get(player.getUUID());
        if (seat!=null) seat.disconnect(player);
    }

    @Override public void close(Site owner) {
        if (site != null && !site.equals(owner)) return;
        closed = true;
        if (tread!=null) tread.clear();
        seats.values().forEach(InversionGravity::release);
        seats.clear();
        hints.clear();
        forced.clear();
        power = null;
        channel = null;
    }
}
