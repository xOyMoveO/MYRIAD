package com.myriad.game.realm.worlds;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.realm.RealmGate;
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

/** Gate Station. Times relative to first arrival at 03:30. Only public transit and objective points leave the server. */
public final class GateStation implements RealmScene {
    private static final int DEEP = 5400, BOSS = 10200, PERIOD = 2400, WARNING = 300;
    private record Task(String key, Vec3 point, long until, boolean enabled, int door) {}
    private record Charge(String key, Vec3 point, long end, RealmGate gate, boolean team, UUID carrier) {}
    private static UUID carrier(Member m) {
        var vehicle=m.player().getVehicle();
        return vehicle==null?null:vehicle.getUUID();
    }
    private record Claim(boolean team, long until) {}
    private final FoldedHall mirror = new FoldedHall();
    private final List<StationBolt> bolts=new ArrayList<>();
    private final Map<UUID, Charge> charges = new HashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>(), shots = new HashMap<>();
    private final Claim[] hubs = new Claim[2];
    private Site site;
    private List<Member> members = List.of();
    private StationRoutes routes;
    private long now = -1, revision = -1, changeAt, castAt = -1, expires;
    private int seals, reroute;
    private boolean closed, won, winner, countered;
    private UUID holder;
    private long attackAt = -1;
    private Vec3 attackPoint;

    @Override public List<Cell> layout(Site site) {
        var cells = new ArrayList<Cell>();
        new StationRoutes(site).build(cells);
        FoldedHall.addRoom(site, cells, Tile.TEAL);
        for (int sign : new int[]{-1, 1}) for (int x : new int[]{-1, 1}) {
            var pos = BlockPos.containing(site.center()).offset(x, 0, sign * 5);
            cells.add(new Cell(pos.getX(), pos.getY(), pos.getZ(), sign < 0 ? Tile.INLAY : Tile.LAPIS));
        }
        return cells;
    }

    private boolean ready(Member m) {
        return m.canAct() && !m.interrupted() && m.player().isAlive() && !m.player().isSpectator()
                && m.player().level() == site.level();
    }

    private boolean owns(int i, boolean team) {
        return hubs[i] != null && hubs[i].team == team && hubs[i].until > now;
    }

    private boolean both(boolean team) {
        return owns(0, team) && owns(1, team);
    }

    private boolean contested(Vec3 point, boolean team) {
        for (Member m : members) if (m.guardian() != team && ready(m) && near(m, point)) return true;
        return false;
    }

    private static boolean near(Member m, Vec3 point) {
        return m.feet().distanceToSqr(point) <= 1.65 * 1.65;
    }

    private Vec3 hub(int i) { return site.center().add(0, 0, i == 0 ? -5 : 5); }
    private Vec3 desk() { return site.center().add(0, 6, 0); }
    private Vec3 entrance() { return site.center().add(0, 0, -2.5); }
    private Vec3 boarding() { return site.center().add(0, 0, 2.5); }
    private boolean strategic(int door) { return castAt >= 0 && !countered && now < castAt + 500 && (door == 8 || door == 11); }
    private boolean festival() { return site.strong() || now >= 3000 && now % PERIOD < 600; }
    private boolean locked(int door) { return now >= BOSS && !won && seals == 0 && (door == 0 || door == 4); }

    private Task action(Member m, String key, Vec3 point, long until) {
        return new Task(key, point, until, ready(m) && near(m, point), -1);
    }

    private Task info(String key, Vec3 point, long until) {
        return new Task(key, point, until, false, -1);
    }

    private int first() {
        return (site.seed() & 1) == 0 ? 0 : 4;
    }

    private boolean beamOpen(int door) {
        return !locked(door) && !locked(routes.exit(door))
                && (!strategic(door) || now>=castAt)
                && (door<8 ? now>=DEEP || door/4==first()/4 : festival() || strategic(door));
    }

    @Override public RealmGate.Window window(ServerPlayer player) {
        if (closed || site==null || !player.isShiftKeyDown() || charges.containsKey(player.getUUID())) return null;
        for (var m:members) if (m.player()==player && ready(m) && !mirror.inside(m)) {
            var task=option(m);
            if (!task.key.equals("beam")) return null;
            var trace=routes.trace(m,members,task.door,now,this::beamOpen);
            return trace==null ? null : trace.image();
        }
        return null;
    }

    private Task option(Member m) {
        boolean side = m.guardian();
        Charge charge = charges.get(m.id());
        if (charge != null) return info("channel", charge.point, charge.end);
        if (mirror.inside(m)) {
            if (mirror.riding(m)) return action(m, "detrain", m.feet(), now + mirror.remaining(m));
            Vec3 exit = desk().add(m.feet().x < desk().x ? -6 : 6, 0, 0);
            if (!won && both(side) && seals == 1 && !m.player().isShiftKeyDown())
                return action(m, "mirror_seal", desk(), now + mirror.remaining(m));
            return action(m, "return", exit, now + mirror.remaining(m));
        }
        if (won && !countered && castAt >= 0 && now < castAt + 500 && side != winner) {
            int anchor = m.feet().distanceToSqr(routes.platform(8)) < m.feet().distanceToSqr(routes.platform(11)) ? 8 : 11;
            if (near(m, routes.platform(anchor))) return now < castAt
                    ? info("warning", routes.platform(anchor), castAt) : action(m, "counter", routes.platform(anchor), castAt + 500);
        }
        int door = routes.nearby(m);
        if (door >= 0) {
            Vec3 to = StationRoutes.platform(routes.at(door).exit());
            boolean special = strategic(door);
            if (special && now < castAt) return info("warning", to, castAt);
            if (!beamOpen(door))
                return info("closed", routes.platform(door), now < DEEP ? DEEP : changeAt);
            if (m.player().isShiftKeyDown()) {
                long end = shots.getOrDefault(m.id(), 0L);
                return new Task("beam", to, end, end <= now && ready(m), door);
            }
            if (special && side != winner) return info("closed", to, castAt + 500);
            long end = cooldown.getOrDefault(m.id(), 0L);
            if (end > now && !special) return info("cooldown", to, end);
            return new Task(special ? "avenue" : changeAt - now <= WARNING ? "last" : "travel",
                    to, special ? castAt + 500 : changeAt, ready(m), door);
        }
        if (near(m, entrance()) && (now >= DEEP || site.strong())
                && m.feet().distanceToSqr(entrance()) < m.feet().distanceToSqr(hub(0))
                && m.feet().distanceToSqr(entrance()) < m.feet().distanceToSqr(site.center()))
            return action(m, "enter", entrance(), 0);
        if (near(m, boarding()) && now >= DEEP && m.feet().distanceToSqr(boarding()) < m.feet().distanceToSqr(hub(1))
                && m.feet().distanceToSqr(boarding()) < m.feet().distanceToSqr(site.center()))
            return action(m, "train", boarding(), 0);
        if (now < BOSS) {
            if (now >= DEEP && now < DEEP + 600) return action(m, "train", boarding(), DEEP + 600);
            int n = first() + (side ? 1 : 2);
            if (changeAt - now <= WARNING) return info("switch", routes.platform(n), changeAt);
            return info("station", routes.platform(n), now < DEEP ? DEEP : BOSS);
        }
        if (!won) {
            for (int i = 0; i < 2; i++) if (near(m, hub(i)) && !owns(i, side))
                return action(m, i == 0 ? "sun" : "moon", hub(i), 0);
            if (!both(side)) {
                int i = owns(0, side) ? 1 : owns(1, side) ? 0 : side ? 0 : 1;
                return action(m, i == 0 ? "sun" : "moon", hub(i), 0);
            }
            long end = Math.min(hubs[0].until, hubs[1].until);
            if (seals == 1) return action(m, "enter", entrance(), end);
            return action(m, seals == 0 ? "warden" : "key", site.center(), end);
        }
        if (castAt < 0 && now < expires)
            return m.id().equals(holder) ? action(m, "deploy", site.center(), expires)
                    : info("held", site.center(), expires);
        if (strategic(8)) {
            int n = m.feet().distanceToSqr(routes.platform(8)) < m.feet().distanceToSqr(routes.platform(11)) ? 8 : 11;
            return info(now < castAt ? "warning" : side == winner ? "avenue" : "counter",
                    routes.platform(n), now < castAt ? castAt : castAt + 500);
        }
        return info(countered ? "broken" : "station", routes.platform(first() + 1), changeAt);
    }

    private void act(Member m, Task task) {
        if (!task.enabled || !ready(m)) return;
        switch (task.key) {
            case "travel", "last", "avenue" -> charges.put(m.id(),
                    new Charge(task.key, routes.platform(task.door), now + 30, routes.at(task.door), m.guardian(),carrier(m)));
            case "beam" -> {
                shots.put(m.id(), now + 24);
                if (task.door>=8) {
                    var ray=routes.launch(m,task.door,now,this::beamOpen);
                    if (ray!=null) bolts.add(new StationBolt(m.player(),ray,now));
                    return;
                }
                var trace=routes.trace(m,members,task.door,now,this::beamOpen);
                if (trace!=null && trace.target()!=null) {
                    var victim=trace.target().player();
                    DamageCalc.dealDamage(m.player(),victim,victim.getMaxHealth()*.08f,DamageCalc.Kind.MAGIC);
                }
            }
            case "enter" -> mirror.enter(m, entrance(), m.guardian() ? -1 : 1, 0);
            case "train" -> mirror.enter(m, boarding(), m.guardian() ? -1 : 1, 400);
            case "detrain" -> mirror.leave(m, boarding());
            case "return" -> mirror.leave(m, entrance());
            case "sun", "moon", "warden", "mirror_seal", "key", "deploy", "counter" -> {
                if (!contested(task.point, m.guardian()))
                    charges.put(m.id(), new Charge(task.key, task.point, now + 30, null, m.guardian(),null));
            }
            default -> {}
        }
    }

    private void settle(Member m, Charge charge) {
        boolean side = m.guardian();
        if (charge.gate != null) {
            if (charge.key.equals("avenue") && (!strategic(8) || side != winner)) return;
            if (StationRoutes.travel(site, members, m, charge.gate)) cooldown.put(m.id(), now + 500);
            return;
        }
        switch (charge.key) {
            case "sun", "moon" -> {
                int i = charge.key.equals("sun") ? 0 : 1;
                if (!won && !owns(i, side)) hubs[i] = new Claim(side, now + 900);
            }
            case "warden" -> { if (both(side) && seals == 0) seals = 1; }
            case "mirror_seal" -> { if (both(side) && seals == 1 && mirror.inside(m)) seals = 2; }
            case "key" -> {
                if (!won && both(side) && seals == 2) {
                    won = true;
                    winner = side;
                    holder = m.id();
                    expires = now + 1800;
                    attackPoint = null;
                }
            }
            case "deploy" -> {
                if (side == winner && m.id().equals(holder) && now < expires && castAt < 0) {
                    castAt = now + 80;
                    reroute++;
                }
            }
            case "counter" -> { if (strategic(8) && side != winner) countered = true; }
            default -> {}
        }
    }

    private void charge(Member m) {
        Charge c = charges.get(m.id());
        if (c == null) return;
        boolean invalid = !ready(m) || c.team != m.guardian() || (c.gate == null
                ? !near(m, c.point) || contested(c.point, c.team)
                : !java.util.Objects.equals(c.carrier,carrier(m)) || !StationRoutes.fits(c.gate,m));
        if (invalid || now >= c.end) {
            charges.remove(m.id());
            if (!invalid) settle(m, c);
        }
    }

    private void warden() {
        if (now < BOSS || won) return;
        if (now >= attackAt) {
            if (attackAt == now && attackPoint != null) {
                for (Member m : members) if (near(m, attackPoint)) {
                    charges.remove(m.id());
                    NpcCombat.environmentHit(m.player(), m.player().getMaxHealth() * .10f, DamageCalc.Kind.MAGIC);
                }
            }
            attackAt = now + 140;
            attackPoint = routes.platform((int)(now / 140 % 12));
        }
        if (attackAt - now <= 50 && now % 5 == 0)
            for (Member m : members) if (!mirror.inside(m)) FoldedHall.mark(m, ParticleTypes.FLAME, attackPoint);
    }

    @Override public void tick(Frame frame) {
        if (closed || now >= frame.tick() || site != null && !site.equals(frame.site())) return;
        if (site == null) {
            site = frame.site();
            routes = new StationRoutes(site);
        }
        if (now + 1 != frame.tick()) {
            charges.clear();
            clearBolts();
        }
        now = frame.tick();
        members = frame.members();
        long next = now / PERIOD * 2 + reroute;
        boolean rewired=revision != next;
        if (rewired) {
            revision = next;
            routes.link(revision, (int)((now / PERIOD + reroute) % 3));
            changeAt = (now / PERIOD + 1) * PERIOD;
        }
        mirror.step(frame);
        for (var bolt:List.copyOf(bolts)) if (!bolt.advance(site,routes,members,now,this::beamOpen)) {
            bolt.close();
            bolts.remove(bolt);
        }
        charges.keySet().removeIf(id -> members.stream().noneMatch(m -> m.id().equals(id)));
        if (won && castAt < 0 && now < expires && members.stream().noneMatch(m -> m.id().equals(holder)))
            holder = members.stream().filter(m -> m.guardian() == winner).map(Member::id).findFirst().orElse(null);
        warden();
        // Complete captures before key claims, independent of iteration order.
        for (Member m : members) {
            Charge c = charges.get(m.id());
            if (c != null && (c.key.equals("sun") || c.key.equals("moon") || c.key.equals("counter"))) charge(m);
        }
        for (Member m : members) charge(m);
        for (Member m : members) if (frame.pressed(m)) {
            var task = option(m);
            if (task != null && frame.matches(m, "gate." + task.key)
                    && !(rewired && task.key.equals("beam"))) act(m,task);
        }
        if (now % 10 == 0) for (Member m : members) {
            if (mirror.inside(m)) {
                FoldedHall.mark(m, ParticleTypes.END_ROD, desk());
                continue;
            }
            for (int i = 0; i < 12; i++) {
                if (i >= 8 && !festival() && !strategic(i) || locked(i)) continue;
                if (now < DEEP && i < 8 && i / 4 != first() / 4) continue;
                FoldedHall.mark(m, strategic(i) ? ParticleTypes.FLAME : ParticleTypes.END_ROD, routes.platform(i));
            }
            for (Charge c : charges.values()) if (c.gate != null)
                FoldedHall.mark(m, ParticleTypes.ELECTRIC_SPARK, StationRoutes.platform(c.gate.exit()));
        }
    }

    @Override public Hint hint(Member m) {
        if (closed || site == null || !members.contains(m)) return null;
        if (attackPoint != null && attackAt - now <= 50 && near(m, attackPoint))
            return new Hint("gate.dodge", site.center(), (int)(attackAt - now), false);
        Task task = option(m);
        return new Hint("gate." + task.key, task.point, (int)Math.max(0, task.until - now), task.enabled);
    }

    @Override public boolean seated(UUID actor) { return mirror.riding(actor); }

    @Override public boolean allows(ServerPlayer viewer, ServerPlayer target) {
        return allowsBody(viewer,target);
    }

    @Override public boolean allowsBody(ServerPlayer viewer, net.minecraft.world.entity.Entity target) {
        return site == null || closed || FoldedHall.within(site, viewer.position()) == FoldedHall.within(site, target.position());
    }

    private void clearBolts() {
        bolts.forEach(StationBolt::close);
        bolts.clear();
    }

    @Override public void close(Site site) {
        if (closed || this.site != null && !this.site.equals(site)) return;
        closed = true;
        mirror.close();
        charges.clear();
        shots.clear();
        clearBolts();
        cooldown.clear();
        members = List.of();
    }
}
