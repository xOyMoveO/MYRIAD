package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.RealmPlan.World;
import com.myriad.game.realm.RealmTerrain.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

/** Custom-only Q305–321. This scene starts with the match clock, unlike ordinary arrivals. */
public final class Convergence implements RealmScene {
    private static final int FIRST = 4200, SECOND = 7200, FALL = 9600, FINAL = 14400;
    private static final int SEALS = 10, LAWS = 15, ASSEMBLED = 18;
    private static final int NOTICE = 140, DURATION = 500;
    private static final List<String> THEMES = List.of("ocean", "train", "epoch", "galaxy", "ark", "loop", "dusk", "last");
    private enum Power { REBUILD, MARCH, REWRITE, COLLAPSE, GUARD }
    private record Claim(UUID id, long end) {}
    private final Map<UUID, Hint> hints = new HashMap<>();
    private final Map<Boolean, Claim> claims = new HashMap<>();
    private final Set<Boolean> keys = new HashSet<>();
    private final Map<UUID, Long> strikes = new HashMap<>();
    private Site site;
    private ConvergenceCourt court;
    private ConvergenceWeave weave;
    private RealmClock clock;
    private List<World> revealed = List.of();
    private long tick = -1, expires, armed, ends;
    private int stage, core;
    private Boolean winner;
    private Power power;
    private boolean closed;
    private final boolean reducedEffects;

    public Convergence() { this(false); }

    /** Visual budget of the isolated scene. Never passed to a rule or a deadline. */
    public Convergence(boolean reducedEffects) { this.reducedEffects=reducedEffects; }

    @Override public List<Cell> layout(Site site) { return ConvergenceCourt.bridges(site); }
    @Override public Hint hint(Member m) { return hints.get(m.id()); }
    public RealmClock.View view() { return clock.view(); }
    public boolean transferred() { return court != null && court.transferred(); }
    public int remainingWidth() { return court.width(); }
    public int stage() { return stage; }
    public Boolean winner() { return winner; }
    public boolean active() { return power != null && tick >= armed; }
    public long ready(UUID id, boolean action) { return weave.ready(id, action); }

    private void init(Site s) {
        site = s;
        clock = new RealmClock(s.session(), s.cherry() ? "cherry" : "cloudforge", RealmPlan.trialFusion(s.seed()));
        court = new ConvergenceCourt(site);
        weave = new ConvergenceWeave(site, court, reducedEffects);
    }

    private Vec3 point(int x, int z) { return site.center().add(x, 0, z); }

    private static boolean near(Member m, Vec3 target) { return m.feet().distanceToSqr(target) <= 2.25; }

    private boolean ready(Member m) {
        return m.canAct() && !m.interrupted() && !m.player().isPassenger() && court.inside(m);
    }

    private Hint hint(Member m, String key, Vec3 target, long end, boolean allowed) {
        return new Hint(key, target, (int) Math.max(0, end - tick), allowed && ready(m) && near(m, target));
    }

    private String theme() { return THEMES.get(Math.floorMod(site.seed(), THEMES.size())); }

    private Vec3 node(Member m) {
        int z = Math.min(4, court.width());
        if (stage < SEALS) return point((stage % 5 - 2) * 3, stage < 5 ? -z : z);
        if (stage < LAWS) return point((stage - 12) * 3, 0);
        if (stage < ASSEMBLED) return point((stage - 16) * 4, stage == 16 ? -z : z);
        if (!keys.contains(m.guardian())) return site.center();
        return point(m.guardian() ? -6 : 6, 0);
    }

    private String objective(Member m) {
        if (stage < SEALS) return "seal";
        if (stage < LAWS) return "strip";
        if (stage < ASSEMBLED) return "join";
        return keys.contains(m.guardian()) ? "console" : "source";
    }

    private boolean army() {
        return revealed.stream().anyMatch(w -> w == World.MACHINE || w == World.SKY || w == World.TREE || w == World.BEARER);
    }

    private boolean enabled(Power candidate) {
        return switch (candidate) {
            case REBUILD, COLLAPSE -> court.width() >= 5 && court.next() - tick > NOTICE + 400;
            case MARCH -> army();
            case GUARD, REWRITE -> true;
        };
    }

    private Power choice(Member m) {
        int offset = (int) Math.round((m.feet().x - site.center().x) / 4.0);
        return Power.values()[Math.clamp(offset + 2, 0, 4)];
    }

    private Hint guide(Member m) {
        if (tick < 1800) return null;
        if (tick < SECOND) {
            // A first-world wind or vine can already put the player on the upper deck.
            // A generic return must not reveal the second world or unlock the finale journal.
            if (tick >= FIRST && court.inside(m) && m.feet().y >= site.center().y + 3.8)
                return hint(m, "arrival.return", m.feet(), 0, true);
            String key = "arrival." + revealed.getFirst().name().toLowerCase(Locale.ROOT);
            long at = Math.max(FIRST, ready(m.id(), true));
            return hint(m, key, point(m.guardian() ? -4 : 4, 0), at, tick >= at);
        }
        if (tick >= FALL && !transferred()) return hint(m, "convergence.wait", site.center(), tick + 1, false);
        if (court.inside(m) && m.feet().y >= site.center().y + 3.8) {
            return hint(m, "convergence.return", m.feet(), 0, true);
        }
        if (tick >= FALL && court.next() - tick <= 400 && court.outside(m, Math.max(2, court.width() - 3))) {
            return hint(m, "convergence.leave", site.center(), court.next(), false);
        }
        if (power != null) {
            if (m.guardian() != winner) return hint(m, "convergence.break", site.center(),
                    active() ? ends : armed, tick >= strikes.getOrDefault(m.id(), 0L));
            if (active() && power == Power.REBUILD && court.width() >= 7) {
                return hint(m, "convergence.bridge", point(m.guardian() ? -4 : 4, 0), ends, tick >= ready(m.id(), true));
            }
            return hint(m, active() ? "convergence.guardcore" : "convergence.arming", site.center(),
                    active() ? ends : armed, false);
        }
        if (winner != null && winner == m.guardian() && tick < expires) {
            var mode = choice(m);
            return hint(m, enabled(mode) ? "convergence." + mode.name().toLowerCase(Locale.ROOT) : "convergence.unavailable",
                    point((mode.ordinal() - 2) * 4, 0), expires, enabled(mode));
        }
        if (weave.warned(m, tick)) return hint(m, "convergence.evade", site.center(), weave.deadline(), false);
        if (tick >= FINAL && winner == null) {
            var claim = claims.get(m.guardian());
            if (claim != null && claim.id.equals(m.id())) {
                return hint(m, "convergence.hold", node(m), claim.end, false);
            }
            return hint(m, "convergence." + objective(m), node(m), 0, true);
        }
        if (winner != null) return hint(m, "convergence.home", site.center(), 0, false);
        boolean move = m.feet().z < site.center().z;
        var pad = point(m.guardian() ? -4 : 4, move ? -2 : 2);
        long at = ready(m.id(), move);
        String key = tick < FALL ? "convergence.rift." + revealed.get(1).name().toLowerCase(Locale.ROOT)
                : "convergence." + theme();
        return hint(m, key, pad, tick < at ? at : tick < FALL ? FALL : FINAL, tick >= at);
    }

    @Override public void tick(Frame frame) {
        if (closed || tick >= frame.tick()) return;
        if (site == null) init(frame.site());
        if (!site.equals(frame.site())) return;
        tick = frame.tick();
        clock.advance(tick);
        revealed = clock.view().visible();
        hints.clear();
        boolean transfer = tick >= FALL && !transferred();
        if (tick >= FALL) {
            if (!court.transfer(frame.members())) {
                for (var m : frame.members()) hints.put(m.id(), hint(m, "convergence.wait", site.center(), tick + 1, false));
                return;
            }
            if (power != null && tick >= ends) power = null;
            if (tick >= court.next() && !(active() && power == Power.GUARD)) {
                if (court.shrink(frame.members())) claims.clear();
            }
            for (var m : frame.members()) {
                if (court.inside(m) && court.outside(m, court.width())) court.returnToLane(m);
            }
            weave.step(tick, frame.members(), revealed.get(2), power != null || court.next() - tick < 400, null);
        }
        if (tick == 5400 && !reducedEffects) site.level().sendParticles(ParticleTypes.END_ROD, site.center().x, site.center().y + 5,
                site.center().z, 10, 2, .4, 2, 0);
        var press = new ArrayList<Member>();
        var selected = new HashSet<Power>();
        var seen = new HashSet<UUID>();
        for (var m : frame.members()) {
            if (transfer || !seen.add(m.id()) || !frame.pressed(m) || !ready(m)) continue;
            var hint = guide(m);
            if (hint == null || !hint.actionable() || !frame.matches(m,hint.key())) continue;
            switch (hint.key()) {
                case "arrival.return", "convergence.return" -> court.returnToLane(m);
                case "convergence.break" -> {
                    strikes.put(m.id(), tick + 10);
                    if (--core == 0) power = null;
                }
                case "convergence.bridge" -> weave.rebuild(m, tick);
                case "convergence.seal", "convergence.strip", "convergence.join",
                     "convergence.console", "convergence.source" -> press.add(m);
                case "convergence.rebuild", "convergence.march", "convergence.rewrite",
                     "convergence.collapse", "convergence.guard" -> selected.add(choice(m));
                default -> weave.use(m, tick, revealed, tick < SECOND || m.feet().z < site.center().z);
            }
        }
        if (selected.size() == 1) {
            power = selected.iterator().next();
            expires = tick;
            armed = tick + NOTICE;
            ends = armed + DURATION;
            core = 2;
        }
        if (tick >= FINAL && winner == null) resolve(frame.members(), press);
        if (active()) affect(frame.members());
        for (var m : frame.members()) {
            var next = guide(m);
            if (next != null) hints.put(m.id(), next);
        }
    }

    private void resolve(List<Member> members, List<Member> attempts) {
        if (tick % 10 == 0 && !members.isEmpty() && stage < ASSEMBLED) weave.paint(node(members.getFirst()), 1.4, false);
        claims.entrySet().removeIf(entry -> members.stream().noneMatch(m -> m.id().equals(entry.getValue().id)
                && m.guardian() == entry.getKey() && ready(m) && near(m, node(m))));
        for (var m : attempts) claims.putIfAbsent(m.guardian(), new Claim(m.id(), tick + 40));
        if (claims.size() == 2 && (stage < ASSEMBLED || keys.isEmpty())) {
            claims.clear();
            return;
        }
        var finished = claims.entrySet().stream().filter(e -> tick >= e.getValue().end).map(Map.Entry::getKey).toList();
        if (finished.isEmpty()) return;
        if (stage < ASSEMBLED) {
            stage++;
            claims.clear();
            return;
        }
        var contenders = finished.stream().filter(keys::contains).toList();
        finished.forEach(claims::remove);
        keys.addAll(finished);
        if (contenders.size() == 1) {
            winner = contenders.getFirst();
            expires = tick + 2400;
            claims.clear();
        }
    }

    private void affect(List<Member> members) {
        if (tick % 10 == 0) weave.paint(site.center(), 1.5, false);
        if (tick % 20 != 0) return;
        for (var m : members) {
            if (!court.inside(m) || m.guardian() == winner || weave.braced(m, tick)) continue;
            switch (power) {
                case MARCH -> {
                    double x = (winner ? 1 : -1) * ((tick - armed) % 200 / 12.5 - 8);
                    if (m.feet().distanceToSqr(site.center().add(x, 0, 0)) <= 6.25) weave.law(m, World.MACHINE);
                }
                case REWRITE -> weave.law(m, revealed.get(2));
                case COLLAPSE -> { if (court.outside(m, 3)) court.returnToLane(m); }
                case GUARD -> { if (m.feet().distanceToSqr(site.center()) < 16) weave.law(m, World.MACHINE); }
                case REBUILD -> { }
            }
        }
    }

    @Override public void close(Site owner) {
        if (closed || site != null && !site.equals(owner)) return;
        closed = true;
        hints.clear();
        claims.clear();
        power = null;
        if (clock != null) {
            clock.freeze();
            weave.close();
            court.close();
        }
    }
}
