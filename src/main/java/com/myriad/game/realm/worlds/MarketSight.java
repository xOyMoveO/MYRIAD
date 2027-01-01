package com.myriad.game.realm.worlds;

import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Additional limits only. Ordinary brush, detection, observer and line-of-sight checks still apply. */
final class MarketSight {
    private final boolean[] towers = new boolean[4];
    private final long[] switchAt = new long[4];
    private final Map<UUID, Member> live = new HashMap<>();
    private final Map<UUID, Lamp> lamps = new HashMap<>();
    private final Map<UUID, Long> masks = new HashMap<>();
    private final Map<UUID, Long> ward = new HashMap<>();
    private final Map<UUID, Long> cover = new HashMap<>();
    private final Map<UUID, ArrayDeque<Sample>> history = new HashMap<>();
    private final Map<UUID, Echo> echoes = new HashMap<>();
    private record Lamp(Vec3 placed, long raisedUntil) {}
    private record Sample(Vec3 feet, List<UUID> witnesses) {}
    private record Echo(List<Sample> steps, long start) {}
    private Site site;
    private long now;
    private boolean midnight;
    private long gong;

    void tick(Frame frame, boolean sealed) {
        if (now + 1 != frame.tick()) {
            history.clear();
            echoes.clear();
        }
        now = frame.tick();
        site = frame.site();
        midnight = sealed;
        live.clear();
        for (var m : frame.members()) if (m.player().isAlive() && !m.player().isSpectator()) live.put(m.id(), m);
        lamps.keySet().retainAll(live.keySet());
        history.keySet().retainAll(live.keySet());
        echoes.keySet().retainAll(live.keySet());
        masks.entrySet().removeIf(e -> !live.containsKey(e.getKey()) || e.getValue() <= now || broken(live.get(e.getKey())));
        for (var m : frame.members()) {
            if (!live.containsKey(m.id())) continue;
            if (!onStreet(m.feet())) {
                history.remove(m.id());
                echoes.remove(m.id());
                masks.remove(m.id());
                continue;
            }
            var steps = history.computeIfAbsent(m.id(), id -> new ArrayDeque<>());
            if (steps.size() == 60) steps.removeFirst();
            // Save witnesses, never reconstruct a previously unseen route on a later reveal.
            steps.addLast(new Sample(m.feet(), frame.members().stream().filter(v -> v == m
                    || permits(v.player(), m.player()) && VisionSystem.personallySeesHero(v.player(), m.player())
                    && v.player().hasLineOfSight(m.player())).map(Member::id).toList()));
            var echo = echoes.get(m.id());
            if (echo == null) continue;
            long i = now - echo.start;
            if (i >= echo.steps.size()) {
                echoes.remove(m.id());
                continue;
            }
            var sample = echo.steps.get((int)i);
            if (frame.members().stream().anyMatch(v -> v.guardian() != m.guardian()
                    && (raised(v) || v.player().isSwinging()) && sample.feet.distanceToSqr(v.feet()) <= 9
                    && VisionSystem.personallySeesPoint(v.player(), sample.feet))) {
                echoes.remove(m.id());
                continue;
            }
            if (now % 4 == 0) for (Member v : frame.members()) if (sample.witnesses.contains(v.id())
                    && onStreet(v.feet()) && sample.feet.distanceToSqr(v.feet()) <= radius(v) * radius(v)
                    && VisionSystem.personallySeesPoint(v.player(), sample.feet))
                FoldedHall.mark(v, ParticleTypes.END_ROD, sample.feet.add(0, .75, 0));
        }
    }

    boolean onStreet(Vec3 p) {
        var d = p.subtract(site.center());
        return Math.abs(d.x) <= 10.4 && Math.abs(d.z) <= 10.4 && d.y >= -.1 && d.y < 3;
    }

    Vec3 tower(int index) {
        return site.center().add(index < 2 ? -7 : 7, 0, index % 2 == 0 ? -4 : 4);
    }

    void seal(boolean value) { midnight = value; }
    boolean lit(int index) { return !midnight && towers[index]; }
    long ready(int index) { return switchAt[index]; }
    void toggle(int index) {
        if (now < switchAt[index] || midnight) return;
        towers[index] = !towers[index];
        switchAt[index] = now + 80;
    }

    private boolean inLight(Vec3 feet) {
        if (midnight) return false;
        for (int i = 0; i < towers.length; i++) if (lit(i) && feet.distanceToSqr(tower(i)) <= 36) return true;
        for (Lamp lamp : lamps.values()) if (lamp.placed != null && lamp.placed.distanceToSqr(feet) <= 16) return true;
        return false;
    }

    private boolean raised(Member m) {
        Lamp lamp = lamps.get(m.id());
        return lamp != null && lamp.placed == null && lamp.raisedUntil > now;
    }

    private boolean carrying(Member m) {
        Lamp lamp = lamps.get(m.id());
        return lamp != null && lamp.placed == null;
    }

    int radius(Member m) {
        if (FoldedHall.within(site, m.feet())) return 16;
        if (!onStreet(m.feet())) return 40;
        if (inLight(m.feet()) || raised(m)) return 40;
        double z = m.feet().z - site.center().z;
        int base = midnight || z < -2 ? 8 : z > 2 ? 16 : 28;
        if (ward.getOrDefault(m.id(), 0L) > now) base = Math.max(16, base);
        return carrying(m) ? Math.max(10, base) : base;
    }

    boolean permits(ServerPlayer viewer, ServerPlayer target) {
        return permits(viewer,target,target);
    }

    boolean permits(ServerPlayer viewer, ServerPlayer target, net.minecraft.world.entity.Entity body) {
        if (site == null || viewer == target) return true;
        boolean a = FoldedHall.within(site, viewer.position()), b = FoldedHall.within(site, body.position());
        if (a != b) return false;
        if (!a && !onStreet(viewer.position()) && !onStreet(body.position())) return true;
        var eye = live.get(viewer.getUUID());
        var subject = live.get(target.getUUID());
        if (eye == null || subject == null || eye.player() != viewer || subject.player() != target
                || viewer.isSpectator() || !viewer.isAlive() || !target.isAlive()) return false;
        if (eye.guardian() == subject.guardian()) return true;
        double d = eye.feet().distanceToSqr(body.position());
        if (masked(subject.id()) && !broken(subject) && d > 9 && !raised(eye) && !inLight(body.position())) return false;
        int max = radius(eye);
        if (onStreet(body.position()) && carrying(subject)) max = Math.max(max, raised(subject) ? 40 : 16);
        return d <= max * max && viewer.hasLineOfSight(body);
    }

    private boolean broken(Member m) {
        return m.interrupted() || m.player().isSprinting() || m.player().isSwinging() || carrying(m);
    }

    boolean masked(UUID id) { return masks.getOrDefault(id, 0L) > now; }

    void mask(Member m) {
        lamps.remove(m.id());
        masks.put(m.id(), now + 180);
    }

    void unmask(Member m) { masks.remove(m.id()); }

    void paper(Member m) {
        var queue = history.get(m.id());
        if (queue != null) echoes.put(m.id(), new Echo(List.copyOf(queue), now));
    }

    void ward(Member m) { ward.put(m.id(), now + 240); }
    void raise(Member m) { lamps.put(m.id(), new Lamp(null, now + 80)); }
    void ring(Member m) { cover.put(m.id(), now + 160); gong = now + 60; }

    String lampAction(Member m) {
        var lamp = lamps.get(m.id());
        if (lamp == null) return "light";
        if (lamp.placed != null) return "collect";
        return raised(m) ? "place" : "raise";
    }

    Vec3 lampPoint(Member m) {
        var lamp = lamps.get(m.id());
        return lamp != null && lamp.placed != null ? lamp.placed : m.feet();
    }

    void lamp(Member m) {
        switch (lampAction(m)) {
            case "light" -> lamps.put(m.id(), new Lamp(null, 0));
            case "raise" -> raise(m);
            case "place" -> lamps.put(m.id(), new Lamp(m.feet(), 0));
            case "collect" -> { if (lampPoint(m).distanceToSqr(m.feet()) <= 4) lamps.remove(m.id()); }
        }
    }

    /** Short silent bearings. No target id, true position, or information from an unauthorized footstep. */
    String bearing(Member viewer) {
        if (now < gong || !onStreet(viewer.feet())) return null;
        for (var m : live.values()) {
            if (m.guardian() == viewer.guardian() || !onStreet(m.feet()) || m.player().isShiftKeyDown()
                    || cover.getOrDefault(m.id(), 0L) > now) continue;
            var path = history.get(m.id());
            if (path == null || path.size() < 2) continue;
            var recent = path.descendingIterator();
            recent.next();
            Vec3 prior = recent.next().feet;
            Vec3 d = m.feet().subtract(viewer.feet());
            if (d.lengthSqr() > (m.player().isSprinting() ? 100 : 16)
                    || prior.distanceToSqr(m.feet()) < .001 || !permits(viewer.player(), m.player())
                    || !VisionSystem.personallySeesHero(viewer.player(), m.player())) continue;
            if (Math.abs(d.x) > Math.abs(d.z)) return d.x > 0 ? "east" : "west";
            return d.z > 0 ? "south" : "north";
        }
        return null;
    }

    void clear() {
        live.clear();
        lamps.clear();
        masks.clear();
        ward.clear();
        cover.clear();
        echoes.clear();
        history.clear();
    }
}
