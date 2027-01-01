package com.myriad.game.realm.worlds;

import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A signed track shared by both escorts. A reversal must retrace the fork before picking a new branch. */
final class GhostEscort {
    private static final int ALTAR = 240;
    private static final int[] LAMPS = {60, 120, 180};
    private int position, route, broken;
    private long idle = -1, finish;
    private UUID channel;
    private boolean litBy;
    private boolean won;
    private boolean victor;
    private UUID holder;
    private long expires, opening = -1;
    private boolean countered;

    Vec3 point(Site site) {
        double fraction = (double)position / ALTAR;
        double z = switch (route) {
            case 1 -> -3 * Math.sin(Math.PI * Math.abs(fraction));
            case 2 -> 3 * Math.sin(Math.PI * Math.abs(fraction));
            default -> 0;
        };
        return site.center().add((route == 3 ? 6 : 8) * fraction, route == 3 ? 6 : 0, z);
    }

    boolean inCity() { return route == 3; }
    boolean fork() { return position == 0 && !won; }
    boolean won() { return won; }
    boolean victor(Member m) { return m.guardian() == victor; }
    boolean warning(long now) { return opening >= 0 && now < opening; }
    boolean sealed(long now) { return opening >= 0 && now >= opening && now < opening + 300 && !countered; }
    long until() { return opening + 300; }
    long opens() { return opening; }
    boolean held(long now) { return won && opening < 0 && now < expires; }
    long expires() { return expires; }
    boolean holder(Member m) { return m.id().equals(holder); }
    boolean channeling(Member m) { return m.id().equals(channel); }
    long finish() { return finish; }
    int broken() { return broken; }
    boolean atLamp() { return broken < 3 && Math.abs(position) == LAMPS[broken]; }
    String road() { return switch (route) {
        case 1 -> "alley";
        case 2 -> "river";
        case 3 -> "shadow";
        default -> "avenue";
    }; }

    void choose(int road) {
        if (fork() && road >= 0 && road <= 3) route = road;
    }

    void light(Member m, long now) {
        if (atLamp() && channel == null && m.guardian() == (position < 0)) {
            channel = m.id();
            litBy = m.guardian();
            finish = now + 24;
        }
    }

    void release(Member m, long now) {
        if (held(now) && holder(m)) opening = now + 80;
    }

    void counter(Member m, long now) {
        if (sealed(now) && !victor(m)) countered = true;
    }

    void step(long now, List<Member> members, List<Member> circle, boolean skip) {
        if (won) {
            if (held(now) && members.stream().noneMatch(this::holder))
                holder = members.stream().filter(this::victor).map(Member::id).findFirst().orElse(null);
            return;
        }
        if (skip) {
            channel = null;
            idle = -1;
        }
        int blue = 0, red = 0;
        for (Member m : circle) if (m.guardian()) blue++; else red++;
        if (channel != null) {
            if (blue > 0 && red > 0 || circle.stream().noneMatch(m -> channeling(m) && m.guardian() == litBy)) {
                channel = null;
            } else if (now >= finish) {
                broken++;
                channel = null;
            }
        }
        if (circle.isEmpty()) {
            if (idle < 0) idle = now;
            if (now - idle >= 60) position -= Integer.signum(position);
            return;
        }
        idle = -1;
        if (blue > 0 && red > 0) return;
        boolean guardian = blue > 0;
        int direction = guardian ? -1 : 1;
        int speed = circle.size() > 1 && now % 4 == 0 ? 2 : 1;
        int limit = broken == 3 ? ALTAR : LAMPS[broken];
        if (direction != Integer.signum(position) && Math.abs(position) < speed) speed = Math.abs(position);
        if (position == 0) speed = 1;
        position = Math.clamp(position + direction * speed, -limit, limit);
        if (Math.abs(position) == ALTAR && broken == 3) {
            won = true;
            victor = guardian;
            holder = circle.getFirst().id();
            expires = now + 1800;
        }
    }
}
