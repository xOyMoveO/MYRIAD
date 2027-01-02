package com.myriad.game.match;

import com.myriad.game.realm.worlds.GhostMarket;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.List;
import java.util.Set;
import net.minecraft.world.phys.Vec3;

final class GhostMarketChecks {
    private final GhostMarket market = new GhostMarket();
    private final Site site;
    private final Member a, b;
    private long tick = -1;

    private GhostMarketChecks(Site site, List<Member> pair) {
        this.site = site;
        a = pair.stream().filter(Member::guardian).findFirst().orElseThrow();
        b = pair.stream().filter(m -> !m.guardian()).findFirst().orElseThrow();
    }

    private static void require(boolean condition, String what) {
        if (!condition) throw new AssertionError("ghost market: " + what);
    }

    private void place(Member m, double x, double z) {
        Vec3 point = site.center().add(x, 0, z);
        require(site.level().noCollision(m.player(), m.player().getBoundingBox().move(point.subtract(m.feet()))),
                "blocked waypoint " + point);
        m.player().setPos(point);
    }

    private void step(Member press) {
        market.tick(new Frame(site, ++tick, List.of(a, b), press == null ? Set.of() : Set.of(press.id())));
    }

    private void action(Member m, String key) {
        step(null);
        var t = market.hint(m);
        require(t != null && t.actionable() && t.key().equals("market." + key), "expected " + key + ", got " + t);
        step(m);
    }

    private void lights() {
        place(a, 0, -3);
        place(b, 8, -3);
        step(null);
        require(market.allows(a.player(), b.player()), "inclusive fog radius");
        place(b, 8.2, -3);
        step(null);
        require(!market.allows(a.player(), b.player()), "fog boundary");
        a.player().setShiftKeyDown(true);
        action(a, "light");
        require(market.allows(a.player(), b.player()), "carried lantern");
        action(a, "raise");
        action(a, "place");
        place(a, -5, -3);
        step(a);
        require(!market.hint(a).actionable(), "remote collection denied");
        place(a, 0, -3);
        action(a, "collect");
        a.player().setShiftKeyDown(false);
        place(a, -7, -4);
        place(b, 5, -4);
        action(a, "relight");
        require(market.allows(a.player(), b.player()), "tower illumination");
        tick += 80;
        action(a, "darken");
        require(!market.allows(a.player(), b.player()), "immediate sight loss");
        place(a, -4, -8);
        place(b, -8, -8);
        action(b, "mask");
        require(market.seated(b.id()) && !market.allows(a.player(), b.player()), "mask");
        place(a, -6, -8);
        step(null);
        require(market.allows(a.player(), b.player()), "close inspection");
        action(b, "unmask");
        require(!market.seated(b.id()), "unmask releases controls");
        tick = 5399;
        place(a, 0, 6.5);
        place(b, 2, 0);
        action(a, "enter");
        require(a.feet().y == site.center().y + 6 && !market.allows(a.player(), b.player())
                && !market.allows(b.player(), a.player()), "both streets isolated");
        market.tick(new Frame(site, ++tick, List.of(b), Set.of()));
        require(market.hint(a) == null, "no absent seat intel");
        step(null);
        require(a.feet().y == site.center().y, "forced return on reconnect");
        place(a, 4, 8);
        action(a, "ferry");
        require(market.seated(a.id()), "ferry board");
        for (int k = 0; k < 121; k++) step(null);
        require(a.feet().distanceToSqr(site.center().add(6, 0, 0)) < .01 && !market.seated(a.id()), "ferry crossing");
    }

    private void escort() {
        tick = 10199;
        place(a, -.5, 0);
        place(b, .5, 0);
        for (int i = 0; i < 20; i++) step(null);
        require(market.hint(a).point().distanceToSqr(site.center()) < 1e-6, "contested cart");
        place(b, 6, 0);
        place(a, 0, -1.25);
        for (int i = 0; i < 20; i++) step(null);
        var partial = market.hint(a);
        require(partial.key().equals("market.alley") && partial.point().x < site.center().x, "alley fork");
        place(a, -5, 0);
        place(b, 0, -1);
        for (int i = 0; i < 10; i++) step(null);
        require(market.hint(b).point().x > partial.point().x && market.hint(b).key().equals("market.alley"),
                "reverse along same fork");
        for (int i = 0; i < 10; i++) step(null);
        place(b, 6, 0);
        place(a, -.5, 0);
        int lamps = 0;
        boolean challenged = false;
        for (int i = 0; i < 450; i++) {
            var hint = market.hint(a);
            if (hint.key().equals("market.release")) break;
            a.player().setPos(hint.point());
            if (hint.actionable()) {
                require(List.of("market.first", "market.second", "market.third").contains(hint.key()), "lamp action " + hint);
                step(a);
                if (!challenged) {
                    place(b, -1, 0);
                    step(null);
                    require(market.hint(a).key().equals("market.first"), "interrupted first lamp");
                    place(b, 6, 0);
                    challenged = true;
                } else lamps++;
            } else step(null);
        }
        require(lamps == 3 && market.hint(a).key().equals("market.release"), "three lamps and altar");
        place(a, 0, 0);
        action(a, "release");
        require(market.hint(a).key().equals("market.warning") && market.hint(a).remaining() == 80, "full warning");
        place(a, 0, 6.5);
        place(b, -7, -4);
        for (int i = 0; i < 80; i++) step(null);
        action(a, "pass");
        require(a.feet().z < site.center().z, "winner gate");
        action(b, "counter");
        require(!market.hint(a).key().equals("market.pass") && !market.hint(b).key().equals("market.counter"),
                "counter terminates lockdown");
        place(a, 0, 0);
        step(a);
        require(market.hint(a).key().equals("market.dawn"), "no double award");
    }

    static void run(Site site, List<Member> pair) {
        var test = new GhostMarketChecks(site, pair);
        var saved = pair.stream().map(Saved::new).toList();
        try {
            for (Member m : pair) {
                m.player().setShiftKeyDown(false);
                m.player().setSprinting(false);
            }
            test.lights();
            test.escort();
        } finally {
            test.market.close(site);
            saved.forEach(Saved::restore);
        }
    }

    private record Saved(Member m, Vec3 feet, Vec3 delta, float yaw, float pitch, boolean shift, boolean sprint,
                         boolean ground, boolean sync, double fall) {
        Saved(Member m) {
            this(m, m.feet(), m.player().getDeltaMovement(), m.player().getYRot(), m.player().getXRot(),
                    m.player().isShiftKeyDown(), m.player().isSprinting(), m.player().onGround(), m.player().syncVelocity,
                    m.player().fallDistance);
        }
        void restore() {
            var p = m.player();
            p.setPos(feet);
            p.setYRot(yaw);
            p.setXRot(pitch);
            p.setDeltaMovement(delta);
            p.setShiftKeyDown(shift);
            p.setSprinting(sprint);
            p.setOnGround(ground);
            p.syncVelocity = sync;
            p.fallDistance = fall;
        }
    }
}
