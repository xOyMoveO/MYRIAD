package com.myriad.game.ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** One-way damage audit. Never read this ledger from navigation, planning or combat. */
public final class FlankTelemetry {
    private FlankTelemetry() {}

    private record Strike(long tick, Vec3 origin) {}
    private static final Map<UUID, Ledger> records = new HashMap<>();

    static final class Ledger {
        final Map<String, Integer> decisions = new LinkedHashMap<>();
        final List<Journey> journeys = new ArrayList<>();
        int entries, rear, crossfire, opposed, near;
        transient final Map<UUID, Strike> attacks = new HashMap<>();
        transient Journey active;
    }

    private static final class Journey {
        final String route;
        final long start;
        final transient UUID target, partner;
        long reached = -1, wait = -1, release = -1, contact = -1;
        String stop;
        int waiting, concealed;
        boolean crossed, behind, assisted, angled;
        transient int basics, skills;
        transient long pending = -1;

        Journey(String route, long start, UUID target, UUID partner) {
            this.route = route;
            this.start = start;
            this.target = target;
            this.partner = partner;
        }
    }

    static void reset() { records.clear(); }
    static Ledger forSeat(UUID id) { return records.computeIfAbsent(id, ignored -> new Ledger()); }

    public static void count(UUID seat, String reason) {
        if (AiMatchTelemetry.isFileExportEnabled()) forSeat(seat).decisions.merge(reason, 1, Integer::sum);
    }

    public static void begin(UUID seat, String route, UUID target, UUID partner, long now) {
        if (!AiMatchTelemetry.isFileExportEnabled()) return;
        var ledger = forSeat(seat);
        var j = new Journey(route, now, target, partner);
        ledger.active = j;
        ledger.journeys.add(j);
    }

    public static void phase(UUID seat, String event, long now) {
        if (!AiMatchTelemetry.isFileExportEnabled()) return;
        var ledger = records.get(seat);
        if (ledger == null || ledger.active == null) return;
        var j = ledger.active;
        switch (event) {
            case "reach" -> { if (j.reached < 0) j.reached = now; }
            case "wait" -> { if (j.wait < 0) j.wait = now; j.waiting++; }
            case "release" -> {
                j.release = now;
                var acts = AiMatchTelemetry.actions(seat);
                j.basics = acts.basics();
                j.skills = acts.skills();
            }
            default -> {
                if (j.release < 0) j.stop = event;
                ledger.active = null;
            }
        }
    }

    /** A real wait is distinct from concealment against the designated opponent. */
    static void waitAtCover(AiHeroPlayer player, long now) {
        if (!AiMatchTelemetry.isFileExportEnabled()) return;
        var ledger = records.get(player.getUUID());
        if (ledger == null || ledger.active == null) return;
        phase(player.getUUID(), "wait", now);
        var opponent = player.level().getPlayerByUUID(ledger.active.target);
        if (opponent instanceof ServerPlayer foe && foe.isAlive() && !foe.isSpectator()
                && !com.myriad.game.lane.VisionSystem.canSee(foe, player))
            ledger.active.concealed++;
    }

    /** Instant melee damage can precede the input acknowledgment on the same stack.
     * Resolve it once all seats have acted. A later tick cannot validate an earlier hit. */
    static void settle(UUID id, long now) {
        var ledger = records.get(id);
        if (ledger == null || ledger.active == null) return;
        var j = ledger.active;
        if (j.pending < 0) return;
        var acts = AiMatchTelemetry.actions(id);
        if (now == j.pending && (acts.basics() > j.basics || acts.skills() > j.skills)) j.contact = now;
        else if (j.contact < 0) j.behind = j.crossed = j.angled = j.assisted = false;
        j.pending = -1;
    }

    static void damage(ServerPlayer attacker, ServerPlayer victim) {
        var seat = AiMatchRuntime.seat(attacker.getUUID());
        if (seat == null || !seat.isAi()) return;
        UUID id = attacker.getUUID(), target = victim.getUUID();
        long now = attacker.level().getGameTime();
        var log = forSeat(id);
        var origin = attacker.position();
        var previous = log.attacks.put(target, new Strike(now, origin));
        var j = log.active;
        boolean followup = j != null && target.equals(j.target) && j.release >= 0 && j.contact < 0
                && now >= j.release && now - j.release <= 50;
        boolean first = previous == null || now - previous.tick > 60;
        if (!first && !followup) return;
        Vec3 point = victim.position();
        Vec3 side = origin.subtract(point).multiply(1, 0, 1);
        boolean measurable = side.lengthSqr() >= 1 && side.lengthSqr() <= 30 * 30;
        var facing = Vec3.directionFromRotation(0, victim.getYRot());
        boolean behind = measurable && facing.dot(side.normalize()) <= -.5;
        boolean helped = false;
        double cosine = 1;
        for (var entry : records.entrySet()) {
            if (id.equals(entry.getKey())) continue;
            var prior = entry.getValue().attacks.get(target);
            if (prior == null || now - prior.tick > 40 || now < prior.tick) continue;
            var mate = AiMatchRuntime.seat(entry.getKey());
            if (mate == null || mate.faction() != seat.faction()) continue;
            Vec3 direction = prior.origin.subtract(point).multiply(1, 0, 1);
            if (direction.lengthSqr() < 1 || direction.lengthSqr() > 24 * 24) continue;
            if (followup && entry.getKey().equals(j.partner)) helped = true;
            if (measurable) cosine = Math.min(cosine, side.normalize().dot(direction.normalize()));
        }
        if (first) {
            log.entries++;
            if (measurable) log.near++;
            if (behind) log.rear++;
            if (cosine <= .5) log.crossfire++;
            if (cosine <= -.5) log.opposed++;
        }
        if (followup) {
            var acts = AiMatchTelemetry.actions(id);
            if (acts.basics() > j.basics || acts.skills() > j.skills) j.contact = now;
            else j.pending = now;
            j.angled = false;
            j.crossed = cosine <= .5;
            j.behind = behind;
            j.assisted = helped;
            // Score the live geometry separately from prior damage. Never feed it back.
            var anchor = attacker.level().getPlayerByUUID(j.partner);
            if (anchor != null && anchor.isAlive() && anchor.distanceToSqr(victim) < 18 * 18) {
                Vec3 direction = anchor.position().subtract(point).multiply(1, 0, 1);
                j.angled = measurable && direction.lengthSqr() >= 1 && side.normalize().dot(direction.normalize()) <= .5;
            }
        }
    }
}
