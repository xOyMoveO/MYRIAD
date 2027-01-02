package com.myriad.game.realm.worlds;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** The lantern district and its sealed upper street. The escort and the judge share a single reward. */
public final class GhostMarket implements RealmScene {
    private static final int PARADE = 5400, ARRIVAL = 10200;
    private static final List<String> SHOPS = List.of("mask", "paper", "lantern", "ward",
            "inn", "opera", "ferry", "pawn");
    private final FoldedHall city = new FoldedHall();
    private final MarketSight sight = new MarketSight();
    private final GhostEscort cart = new GhostEscort();
    private final Map<UUID, Integer> coins = new HashMap<>();
    private final Map<UUID, Long> gateReady = new HashMap<>(), shopReady = new HashMap<>();
    private final Map<UUID, Long> earned = new HashMap<>();
    private List<Member> members = List.of();
    private Site site;
    private long now = -1;
    private boolean closed;
    private Vec3 ink;
    private long strike;
    private record Task(String key, Vec3 point, long until, boolean enabled, int index) {}

    private static void block(List<Cell> cells, Site site, int x, int y, int z, Tile tile) {
        var pos = BlockPos.containing(site.center()).offset(x, y, z);
        cells.add(new Cell(pos.getX(), pos.getY(), pos.getZ(), tile));
    }

    private static int shopX(int i) {
        return switch (i % 4) { case 0 -> -8; case 1 -> -4; case 2 -> 4; default -> 8; };
    }

    @Override public List<Cell> layout(Site site) {
        var cells = new ArrayList<Cell>();
        FoldedHall.addRoom(site, cells, Tile.LAPIS);
        for (int i = 0; i < 8; i++) {
            int x = shopX(i), z = i < 4 ? -9 : 9;
            for (int dx = -1; dx <= 1; dx++) {
                block(cells, site, x + dx, 0, z, Tile.TEAL);
                block(cells, site, x + dx, 3, z, Tile.INLAY);
            }
            block(cells, site, x, 2, z, i == 7 ? Tile.TRIM : Tile.LIGHT);
            for (int side : new int[]{-1, 1}) for (int y = 1; y < 3; y++)
                block(cells, site, x + side, y, z, Tile.RIB);
        }
        for (int side : new int[]{-1, 1}) {
            for (int z : new int[]{-4, 4}) for (int y = 0; y < 4; y++)
                block(cells, site, side * 8, y, z, y == 3 ? Tile.LIGHT : y == 2 ? Tile.INLAY : Tile.TEAL);
            for (int x : new int[]{-2, 2}) for (int y = 0; y < 4; y++)
                block(cells, site, x, y, side * 7, y == 3 ? Tile.LIGHT : Tile.LAPIS);
            for (int x = -1; x <= 1; x++) block(cells, site, x, 3, side * 7, Tile.INLAY);
        }
        return cells;
    }

    private boolean ready(Member m) {
        return !closed && m.canAct() && !m.interrupted() && m.player().isAlive()
                && !m.player().isSpectator() && m.player().level() == site.level();
    }

    private boolean near(Member m, Vec3 point) { return m.feet().distanceToSqr(point) <= 2.25; }

    private boolean escort(Member m) {
        return ready(m) && !sight.masked(m.id()) && !city.riding(m) && city.inside(m) == cart.inCity()
                && m.feet().distanceToSqr(cart.point(site)) <= 4;
    }

    private Vec3 shop(int i) { return site.center().add(shopX(i), 0, i < 4 ? -8 : 8); }
    private Vec3 door(int sign) { return site.center().add(0, 0, sign * 6.5); }
    private Vec3 exit(Member m) { return site.center().add(m.feet().x < site.center().x ? -6 : 6, 6, 0); }
    private Vec3 nearestDoor(Member m) { return door(m.feet().z < site.center().z ? -1 : 1); }
    private int teamSide(Member m) { return m.guardian() ? -1 : 1; }

    private Task task(Member m, String key, Vec3 point, long until, int index) {
        return new Task(key, point, until, ready(m) && near(m, point), index);
    }

    private Task info(String key, Vec3 point, long until) {
        return new Task(key, point, until, false, -1);
    }

    private Task objective(Member m) {
        Vec3 point = cart.point(site);
        if (!cart.won()) {
            if (cart.inCity() != city.inside(m))
                return city.inside(m) ? task(m, "return", exit(m), now + city.remaining(m), 0)
                        : task(m, "enter", nearestDoor(m), 0, 0);
            if (cart.channeling(m)) return info("channel", point, cart.finish());
            if (cart.atLamp() && m.guardian() == (point.x < site.center().x)) {
                String key = switch (cart.broken()) { case 0 -> "first"; case 1 -> "second"; default -> "third"; };
                return task(m, key, point, 0, 0);
            }
            return info(cart.road(), point, 0);
        }
        if (city.inside(m)) return task(m, "return", exit(m), now + city.remaining(m), 0);
        if (cart.held(now)) return cart.holder(m) ? task(m, "release", site.center(), cart.expires(), 0)
                : info("held", site.center(), cart.expires());
        if (cart.warning(now)) return info("warning", nearestDoor(m), cart.opens());
        if (cart.sealed(now)) return task(m, cart.victor(m) ? "pass" : "core", nearestDoor(m), cart.until(), 0);
        return info("dawn", site.center(), 0);
    }

    private Task option(Member m) {
        boolean sneak = m.player().isShiftKeyDown();
        if (city.inside(m)) {
            if (city.riding(m)) return task(m, "land", m.feet(), now + city.remaining(m), 0);
            if (now >= ARRIVAL && cart.inCity() && !sneak && !cart.won()) return objective(m);
            return task(m, "return", exit(m), now + city.remaining(m), 0);
        }
        if (sight.masked(m.id())) return task(m, "unmask", m.feet(), 0, 0);
        if (sight.onStreet(m.feet())) {
            if (now >= ARRIVAL && cart.fork() && sneak && near(m, site.center()))
                return task(m, "fork", site.center(), 0, 0);
            if (sneak) return task(m, sight.lampAction(m), sight.lampPoint(m), 0, 0);
            if (cart.warning(now)) return objective(m);
            if (cart.sealed(now) && near(m, nearestDoor(m))) {
                long ready = gateReady.getOrDefault(m.id(), 0L);
                if (ready > now) return info("rest", nearestDoor(m), ready);
                return objective(m);
            }
            if (now >= ARRIVAL && !cart.won() && !cart.inCity() && escort(m)) return objective(m);
            for (int i = 0; i < 4; i++) if (near(m, sight.tower(i))) {
                if (cart.sealed(now)) return cart.victor(m) ? objective(m)
                        : task(m, "counter", sight.tower(i), cart.until(), i);
                if (now < sight.ready(i)) return info("rest", sight.tower(i), sight.ready(i));
                return task(m, sight.lit(i) ? "darken" : "relight", sight.tower(i), 0, i);
            }
            if ((now >= PARADE || site.strong()) && near(m, nearestDoor(m)))
                return task(m, "enter", nearestDoor(m), 0, 0);
            for (int i = 0; i < SHOPS.size(); i++) if (near(m, shop(i))) {
                if (shopReady.getOrDefault(m.id(), 0L) > now)
                    return info("rest", shop(i), shopReady.get(m.id()));
                if (i != 4 && i != 6 && coins.getOrDefault(m.id(), 2) == 0)
                    return info("earn", sight.tower(teamSide(m) < 0 ? 0 : 3), 0);
                return task(m, SHOPS.get(i), shop(i), 0, i);
            }
        }
        if (now >= ARRIVAL) return objective(m);
        if (now >= ARRIVAL - 300) return info("judge", site.center(), ARRIVAL);
        if (now >= PARADE - 300 && now < PARADE) return info("parade", site.center(), PARADE);
        String bearing = sight.bearing(m);
        if (bearing != null) return info(bearing, m.feet(), 0);
        if (now >= PARADE) return info("parade", nearestDoor(m), ARRIVAL);
        int i = m.guardian() ? 0 : 2;
        return info("street", sight.tower(i), PARADE);
    }

    private void trade(Member m, Task t) {
        int balance = coins.getOrDefault(m.id(), 2);
        if (balance <= 0 || shopReady.getOrDefault(m.id(), 0L) > now) return;
        switch (t.key) {
            case "mask" -> sight.mask(m);
            case "paper" -> sight.paper(m);
            case "lantern" -> sight.raise(m);
            case "ward" -> sight.ward(m);
            case "opera" -> sight.ring(m);
            case "pawn" -> sight.paper(m);
            default -> { return; }
        }
        coins.put(m.id(), balance - 1);
        shopReady.put(m.id(), now + 100);
    }

    private void act(Member m, Task t) {
        if (!t.enabled || !ready(m) || !near(m, t.point)) return;
        switch (t.key) {
            case "light", "raise", "place", "collect" -> sight.lamp(m);
            case "unmask" -> sight.unmask(m);
            case "relight", "darken" -> {
                if (members.stream().anyMatch(o -> ready(o) && o.guardian() != m.guardian() && near(o, t.point))) return;
                sight.toggle(t.index);
                if (sight.lit(t.index) && earned.getOrDefault(m.id(), 0L) <= now) {
                    coins.put(m.id(), Math.min(3, coins.getOrDefault(m.id(), 2) + 1));
                    earned.put(m.id(), now + 400);
                }
            }
            case "enter", "inn" -> city.enter(m, t.point, teamSide(m), 0);
            case "ferry" -> city.enter(m, t.point, teamSide(m), 120);
            case "land" -> city.leave(m, shop(6));
            case "return" -> city.leave(m, door(m.feet().x < site.center().x ? -1 : 1));
            case "fork" -> {
                if (members.stream().anyMatch(o -> ready(o) && o.guardian() != m.guardian() && near(o, site.center()))) return;
                if (city.enter(m, site.center(), teamSide(m), 0)) cart.choose(3);
            }
            case "first", "second", "third" -> {
                if (escort(m) && members.stream().noneMatch(o -> o.guardian() != m.guardian() && escort(o)))
                    cart.light(m, now);
            }
            case "release" -> cart.release(m, now);
            case "counter", "core" -> cart.counter(m, now);
            case "pass" -> {
                var destination = door(t.point.z < site.center().z ? 1 : -1);
                if (cart.sealed(now) && cart.victor(m) && gateReady.getOrDefault(m.id(), 0L) <= now
                        && FoldedHall.safe(site, members, m.player(), destination)
                        && FoldedHall.move(m.player(), destination, m.player().getYRot(), m.player().getDeltaMovement()))
                    gateReady.put(m.id(), now + 40);
            }
            default -> trade(m, t);
        }
    }

    private void patrol() {
        boolean judge = now >= ARRIVAL && !cart.won();
        if (!judge && !cart.sealed(now)) {
            ink = null;
            return;
        }
        if (ink != null && now == strike) for (Member m : members) {
            if (m.player().isAlive() && sight.onStreet(m.feet()) && near(m, ink)
                    && (judge || !cart.victor(m)))
                NpcCombat.environmentHit(m.player(), m.player().getMaxHealth() * .07f, DamageCalc.Kind.MAGIC);
        }
        if (ink == null || now >= strike) {
            strike = now + 100;
            int path = (int)(now / 100 % 3) - 1;
            ink = site.center().add(path * 4, 0, ((now / 100) & 1) == 0 ? 3 : -3);
        }
        if (strike - now <= 40 && now % 5 == 0) for (Member m : members)
            if (!city.inside(m)) FoldedHall.mark(m, ParticleTypes.FLAME, ink);
    }

    private void display() {
        if (now % 8 != 0) return;
        for (Member m : members) {
            if (!city.inside(m)) {
                for (int i = 0; i < 4; i++)
                    FoldedHall.mark(m, sight.lit(i) ? ParticleTypes.END_ROD : ParticleTypes.SMOKE, sight.tower(i));
                if (now >= PARADE && now < ARRIVAL) {
                    for (int i = 0; i < 6; i++) {
                        double x = (now + 32 * i) % 400 * .05 - 10;
                        FoldedHall.mark(m, ParticleTypes.SOUL_FIRE_FLAME, site.center().add(x, 0, Math.sin(x * .5)));
                    }
                }
            }
            if (now >= ARRIVAL && !cart.won() && city.inside(m) == cart.inCity()) {
                var p = cart.point(site);
                FoldedHall.mark(m, cart.atLamp() ? ParticleTypes.FLAME : ParticleTypes.SOUL_FIRE_FLAME, p.add(0, 1, 0));
                for (int i = 0; i < 8; i++) {
                    double angle = i * Math.PI / 4;
                    FoldedHall.mark(m, ParticleTypes.END_ROD, p.add(2 * Math.cos(angle), 0, 2 * Math.sin(angle)));
                }
            }
        }
    }

    @Override public void tick(Frame frame) {
        if (closed || now >= frame.tick() || site != null && !site.equals(frame.site())) return;
        boolean skip = frame.tick() != now + 1;
        site = frame.site();
        members = frame.members();
        now = frame.tick();
        city.step(frame);
        sight.tick(frame, cart.sealed(now));
        if (now >= ARRIVAL && cart.fork() && !cart.inCity()) {
            // Enter the circle from the side route to select the exposed, alley or river approach.
            var circle = members.stream().filter(this::escort).toList();
            if (!circle.isEmpty() && circle.stream().allMatch(m -> m.guardian() == circle.getFirst().guardian())) {
                double z = circle.getFirst().feet().z - site.center().z;
                cart.choose(Math.abs(z) < 1 ? 0 : z < 0 ? 1 : 2);
            }
        }
        for (Member m : members) if (frame.pressed(m)) {
            var task = option(m);
            if (task != null && frame.matches(m, "market." + task.key)) act(m,task);
        }
        if (now >= ARRIVAL) cart.step(now, members, members.stream().filter(this::escort).toList(), skip);
        sight.seal(cart.sealed(now));
        patrol();
        display();
    }

    @Override public Hint hint(Member m) {
        if (closed || site == null || !members.contains(m)) return null;
        if (ink != null && strike - now <= 40 && near(m, ink))
            return new Hint("market.dodge", site.center(), (int)(strike - now), false);
        Task t = option(m);
        return new Hint("market." + t.key, t.point, (int)Math.max(0, t.until - now), t.enabled);
    }

    @Override public boolean allows(ServerPlayer viewer, ServerPlayer target) {
        return closed || sight.permits(viewer, target);
    }

    @Override public boolean allowsBody(ServerPlayer viewer,net.minecraft.world.entity.Entity body) {
        var owner=com.myriad.character.skills.huzuo.TwinState.owner(body);
        return closed || owner==null || sight.permits(viewer,owner,body);
    }

    @Override public boolean seated(UUID actor) { return city.riding(actor) || sight.masked(actor); }

    @Override public void close(Site site) {
        if (closed || this.site != null && !this.site.equals(site)) return;
        closed = true;
        city.close();
        sight.clear();
        coins.clear();
        shopReady.clear();
        earned.clear();
        gateReady.clear();
        members = List.of();
    }
}
