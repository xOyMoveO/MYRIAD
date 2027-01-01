package com.myriad.game.match;

import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.worlds.Convergence;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class ConvergenceChecks {
    private record Saved(Member m, Vec3 at, Vec3 velocity, double fall, boolean ground, boolean sync) {
        Saved(Member m) {
            this(m, m.feet(), m.player().getDeltaMovement(), m.player().fallDistance,
                    m.player().onGround(), m.player().syncVelocity);
        }

        void restore() {
            var p = m.player();
            p.setPos(at);
            p.setDeltaMovement(velocity);
            p.fallDistance = fall;
            p.setOnGround(ground);
            p.syncVelocity = sync;
        }
    }

    static void run(Site site, List<Member> members) {
        var initial = members.stream().map(Saved::new).toList();
        var a = members.getFirst();
        var b = members.getLast();
        try {
            var themes = new HashSet<String>();
            for (int seed = 0; seed < 8; seed++) {
                var attempt = new Site(site.level(), site.session(), site.cherry(), false, seed, site.center());
                themes.add(fusion(attempt, a, b));
            }
            check(themes.size() == 8, "missing theme");
            contest(site, a, b);
        } finally {
            initial.forEach(Saved::restore);
        }
    }

    private static String fusion(Site site, Member a, Member b) {
        var scene = new Convergence();
        var players = List.of(a, b);
        var c = site.center();
        a.player().setPos(c.add(-4, 0, 0));
        b.player().setPos(c.add(6, 0, 0));
        try {
            var plan = RealmPlan.trialFusion(site.seed());
            var first = plan.worlds().getFirst();
            var ordinary = new RealmPlan(site.seed(), RealmPlan.Tier.NORMAL, List.of(first), plan.candidates(),
                    RealmPlan.Anomaly.SPRING, true);
            var control = new RealmClock(site.session(), "control", ordinary);
            for (int at : new int[]{0, 1800, 4200, 5400, 7199}) {
                scene.tick(new Frame(site, at, players, Set.of()));
                control.advance(at);
                check(scene.view().equals(control.view()), "future world exposed at " + at);
                check(scene.hint(a) == null || !scene.hint(a).key().contains("convergence"), "private hint");
            }
            scene.tick(new Frame(site, 7200, players, Set.of()));
            check(scene.view().finale() && scene.view().visible().size() == 2, "second card");
            a.player().setPos(c.add(-4, 0, 2));
            scene.tick(new Frame(site, 9599, players, Set.of(a.id())));
            long previous = scene.ready(a.id(), false);
            check(previous > 9600 && scene.ready(a.id(), true) == 0, "separate cooldowns " + plan.worlds());
            a.player().setPos(c.add(-3, 0, 9));
            b.player().setPos(c.add(3, 0, -9));
            float health = a.player().getHealth();
            var velocity = a.player().getDeltaMovement();
            scene.tick(new Frame(site, 9600, players, Set.of(a.id())));
            check(scene.transferred() && scene.view().visible().size() == 3 && scene.ready(a.id(), false) == previous
                    && a.player().getHealth() == health && a.player().getDeltaMovement().equals(velocity), "handoff");
            check(a.feet().x == c.x - 3 && Math.abs(a.feet().z - c.z) <= 4 && b.feet().x == c.x + 3
                    && Math.abs(b.feet().z - c.z) <= 4, "lane progress");
            String key = scene.hint(a).key();
            a.player().setPos(c.add(-4, 0, -2));
            scene.tick(new Frame(site, 9601, players, Set.of(a.id())));
            check(scene.ready(a.id(), true) > 9601 && scene.ready(a.id(), false) == previous, "action " + key);
            scene.tick(new Frame(site, 9602, List.of(b), Set.of()));
            scene.tick(new Frame(site, 9603, players, Set.of()));
            check(scene.ready(a.id(), false) == previous, "reconnect refreshed charges");
            return key;
        } finally {
            scene.close(site);
        }
    }

    private static void contest(Site site, Member a, Member b) {
        var scene = new Convergence();
        var pair = List.of(a, b);
        var c = site.center();
        a.player().setPos(c.add(-2, 0, 0));
        b.player().setPos(c.add(2, 0, 0));
        var ledge = BlockPos.containing(c).offset(0, 3, 8);
        try {
            scene.tick(new Frame(site, 9600, pair, Set.of()));
            a.player().setPos(c.add(0, 4, 8));
            scene.tick(new Frame(site, 14000, pair, Set.of()));
            check(!site.level().isEmptyBlock(ledge) && scene.hint(a).actionable(), "safe upper return");
            scene.tick(new Frame(site, 14400, pair, Set.of()));
            check(scene.remainingWidth() == 7 && site.level().isEmptyBlock(ledge) && a.feet().y == c.y,
                    "evacuate before removal");
            var node = scene.hint(a).point();
            a.player().setPos(node.add(-.6, 0, 0));
            b.player().setPos(node.add(.6, 0, 0));
            scene.tick(new Frame(site, 14401, pair, Set.of(a.id(), b.id())));
            scene.tick(new Frame(site, 14441, pair, Set.of()));
            check(scene.stage() == 0, "tie");
            scene.tick(new Frame(site, 14442, pair, Set.of(a.id())));
            scene.tick(new Frame(site, 14443, List.of(new Member(a.player(), a.guardian(), true, true), b), Set.of()));
            check(scene.stage() == 0, "hurt channel");
            b.player().setPos(c.add(9, 0, 0));
            long at = 14460;
            for (int i = 0; i < 20; i++, at += 41) {
                a.player().setPos(scene.hint(a).point());
                scene.tick(new Frame(site, at, pair, Set.of(a.id())));
                scene.tick(new Frame(site, at + 40, pair, Set.of()));
                check(scene.stage() == Math.min(i + 1, 18), "single side stage " + i + " " + scene.hint(a));
            }
            check(Boolean.TRUE.equals(scene.winner()), "one winner");
            a.player().setPos(c);
            scene.tick(new Frame(site, at, pair, Set.of(a.id())));
            scene.tick(new Frame(site, at + 140, pair, Set.of()));
            check(scene.active(), "reconstruction");
            a.player().setPos(c.add(-4, 0, 0));
            b.player().setPos(c);
            scene.tick(new Frame(site, at + 145, pair, Set.of(b.id())));
            scene.tick(new Frame(site, at + 145, pair, Set.of(b.id())));
            check(scene.active(), "replayed strike");
            scene.tick(new Frame(site, at + 155, pair, Set.of(b.id())));
            check(!scene.active() && scene.winner(), "anchor break");
            for (int t : new int[]{16800, 19200, 21600}) scene.tick(new Frame(site, t, pair, Set.of()));
            check(scene.remainingWidth() == 2 && !site.level().isEmptyBlock(BlockPos.containing(c).below()),
                    "permanent lane");
        } finally {
            scene.close(site);
        }
        check(!site.level().isEmptyBlock(ledge), "bridge recovery");
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError("Convergence: " + why);
    }
}
