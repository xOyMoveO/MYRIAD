package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmPlan.World;
import com.myriad.game.realm.RealmSchedule;
import com.myriad.game.realm.RealmSchedule.Channel;
import com.myriad.game.realm.RealmSchedule.Event;
import com.myriad.game.realm.RealmSchedule.Kind;
import com.myriad.game.realm.RealmSchedule.Slot;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

/** Two independent resonance slots. A trial's third law never starts its original world's clock. */
final class ConvergenceWeave {
    private final Site site;
    private final ConvergenceCourt court;
    private final RealmSchedule events = new RealmSchedule();
    private final Map<UUID, Long> action = new HashMap<>(), tactic = new HashMap<>(), secured = new HashMap<>();
    private final Map<UUID, Vec3> echoes = new HashMap<>();
    private Slot warning;
    private long cycle = -1;
    private long phase;

    private final int points;

    ConvergenceWeave(Site site, ConvergenceCourt court, boolean reducedEffects) {
        points = reducedEffects ? 6 : 12;
        this.site = site;
        this.court = court;
    }

    long ready(UUID id, boolean movement) { return (movement ? action : tactic).getOrDefault(id, 0L); }

    private static void impulse(Member m, Vec3 velocity) {
        var p = m.player();
        if (p.isPassenger()) return;
        p.setDeltaMovement(velocity.lengthSqr() > .49 ? velocity.normalize().scale(.7) : velocity);
        p.syncVelocity = true;
        p.setOnGround(false);
    }

    private void brace(Member m, long now, int ticks) { secured.put(m.id(), now + ticks); }
    boolean braced(Member m, long now) { return now < secured.getOrDefault(m.id(), -1L); }

    private Vec3 bridge(Member m) {
        int sign = m.feet().z < site.center().z ? -1 : 1;
        return site.center().add(m.guardian() ? -4 : 4, 4, sign * 6);
    }

    void rebuild(Member m, long now) {
        if (now >= ready(m.id(), true) && court.transit(m, bridge(m))) action.put(m.id(), now + 600);
    }

    boolean use(Member m, long now, List<World> visible, boolean movement) {
        if (now < ready(m.id(), movement) || !court.inside(m) || m.player().isPassenger()) return false;
        if (!movement && visible.size() < 2) return false;
        World source = visible.get(movement ? 0 : 1);
        var opposite = site.center().add(m.guardian() ? 4 : -4, 0, 0);
        boolean elevated = court.width() > 5 && court.next() - now > 400;
        var here = m.feet();
        switch (source) {
            case SKY -> {
                if (!elevated || !court.transit(m, bridge(m))) return false;
                impulse(m, new Vec3(m.guardian() ? .24 : -.24, .16, 0));
            }
            case WHALE -> {
                if (elevated && !court.transit(m, bridge(m))) return false;
                impulse(m, new Vec3(0, .45, 0));
            }
            case GHOST -> {
                if (!court.transit(m, opposite)) return false;
                brace(m, now, 120);
            }
            case TIME -> {
                var echo = echoes.get(m.id());
                if (echo == null || !court.transit(m, echo)) {
                    if (!court.transit(m, opposite)) return false;
                }
                echoes.put(m.id(), here);
            }
            case TREE -> {
                if (!court.transit(m, elevated ? bridge(m) : opposite)) return false;
                brace(m, now, 80);
            }
            case STAR -> impulse(m, new Vec3(m.guardian() ? .35 : -.35, .51, 0));
            case MACHINE -> brace(m, now, 200);
            case GATES -> {
                if (!court.transit(m, opposite.add(0, 0, m.guardian() ? -1 : 1))) return false;
            }
            case INVERSION -> {
                brace(m, now, 160);
                impulse(m, new Vec3(0, .32, 0));
            }
            case BEARER -> { return false; } // Approved orders never open with the Worldbearer.
        }
        (movement ? action : tactic).put(m.id(), now + (movement ? 240 : 360));
        return true;
    }

    private Vec3 strike() {
        int sign = phase % 2 == 0 ? -1 : 1;
        return site.center().add(0, 0, sign * Math.min(4, court.width()));
    }

    void paint(Vec3 at, double radius, boolean danger) {
        for (int i = 0; i < points; i++) {
            double a = i * Math.PI * 2 / points;
            site.level().sendParticles(danger ? ParticleTypes.FLAME : ParticleTypes.END_ROD,
                    at.x + Math.cos(a) * radius, at.y + .18, at.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
    }

    boolean warned(Member m, long now) {
        return warning != null && now < warning.begins() && m.feet().distanceToSqr(strike()) < 9;
    }

    long deadline() { return warning.begins(); }

    /** Spatial writes and the public response window have a single owner, including after a tick skip. */
    void step(long now, List<Member> members, World law, boolean suppress, Boolean defended) {
        long next = (now - 9600) / 1200;
        if (next != cycle) {
            cycle = next;
            long start = 9600 + cycle * 1200 + 300;
            events.offer(new Event("law." + cycle, Kind.BOSS, Channel.LOCAL, start, start + 200, 100, 60, true));
        }
        if (suppress) {
            warning = null;
            events.step(now);
            return;
        }
        var changes = events.step(now);
        for (var slot : changes.advertised()) {
            warning = slot;
            phase = cycle;
        }
        if (warning == null) return;
        if (now < warning.begins()) {
            if (now % 10 == 0) paint(strike(), 2.8, true);
            return;
        }
        if (changes.committed().contains(warning)) {
            for (var m : members) if (court.inside(m) && !braced(m, now)
                    && (defended == null || m.guardian() != defended)
                    && m.feet().distanceToSqr(strike()) < 9) law(m, law);
        }
        warning = null;
    }

    void law(Member m, World law) {
        var away = m.feet().subtract(site.center()).multiply(1, 0, 1).normalize();
        switch (law) {
            case STAR -> impulse(m, away.scale(.18).add(0, .38, 0));
            case MACHINE -> impulse(m, new Vec3(m.guardian() ? -.3 : .3, .12, 0));
            case INVERSION -> impulse(m, new Vec3(0, .52, 0));
            case BEARER -> impulse(m, away.scale(-.42).add(0, .1, 0));
            case GATES -> court.returnToLane(m);
            default -> throw new IllegalArgumentException("Unapproved terminal law");
        }
    }

    void close() { events.freeze(); warning = null; }
}
