package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.worlds.Convergence;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
            combinations();
            var themes = new HashSet<String>();
            for (int seed = 0; seed < 8; seed++) {
                var attempt = new Site(site.level(), site.session(), site.cherry(), false, seed, site.center());
                themes.add(fusion(attempt, a, b));
            }
            check(themes.size() == 8, "missing theme");
            contest(site, a, b);
            firstReturn(site,a,b);
            var before = members.stream().map(Saved::new).toList();
            var normal = exercise(site,a,b,false);
            before.forEach(Saved::restore);
            check(normal.equals(exercise(site,a,b,true)), "effects changed a decision");
            Myriad.LOGGER.info("[realm-fusion] cherry={} 120 groups, 720 orders, 8 admitted, "
                    + "sky + whale + star, full and reduced traces identical, main lane intact",site.cherry());
        } finally {
            initial.forEach(Saved::restore);
        }
    }

    private static void combinations() {
        var expected=new HashSet<List<RealmPlan.World>>();
        for (int i=0;i<8;i++) expected.add(RealmPlan.trialFusion(i).worlds());
        var groups=new HashSet<Set<RealmPlan.World>>();
        var admitted=new HashSet<List<RealmPlan.World>>();
        int attempts=0;
        for (var x:RealmPlan.World.values()) for (var y:RealmPlan.World.values())
            for (var z:RealmPlan.World.values()) {
                if (x==y || x==z || y==z) continue;
                groups.add(Set.of(x,y,z));
                var order=List.of(x,y,z);
                attempts++;
                try {
                    var plan=new RealmPlan(0,RealmPlan.Tier.FINAL,order,List.of(y,x),null,false);
                    admitted.add(plan.worlds());
                } catch (IllegalArgumentException rejected) {
                    check(!expected.contains(order),"approved order refused " + order);
                }
            }
        check(attempts==720 && groups.size()==120 && admitted.size()==8 && admitted.equals(expected),
                "fusion whitelist");
    }

    private static void lane(Site site) {
        var center=BlockPos.containing(site.center());
        for (int x=-10;x<=10;x++) for(int z=-1;z<=1;z++) {
            var pos=center.offset(x,0,z);
            check(RealmTerrain.supports(site.level(),pos.below()) && site.level().isEmptyBlock(pos)
                    && site.level().isEmptyBlock(pos.above()), "lane blocked at " + pos);
        }
    }

    private record Trace(long tick, Vec3 feet, Vec3 motion, long move, long tactic, int width, int stage,
                         com.myriad.game.realm.worlds.RealmScene.Hint hint, float health) {}

    private static List<Trace> exercise(Site base, Member a, Member b, boolean reduced) {
        var site=new Site(base.level(),base.session(),base.cherry(),false,0,base.center());
        var scene=new Convergence(reduced);
        var members=List.of(a,b);
        var c=site.center();
        var trace=new java.util.ArrayList<Trace>();
        try {
            a.player().setPos(c.add(-4,0,0));
            b.player().setPos(c.add(6,0,0));
            for (long at:new long[]{0,1800,4200,4201,4202,5400,7199,7200,7201,7202,9599,9600,9900,
                    9999,10000,14400,16800,19200,21600}) {
                if (at==7200) a.player().setPos(c.add(-4,0,2));
                if (at==9900) {
                    a.player().setPos(c.add(0,0,-4));
                    a.player().setDeltaMovement(Vec3.ZERO);
                }
                boolean press=at==4201 || at==4202 || at==7201 || at==7202;
                var frame=Frame.live(site,at,members,press?Map.of(a.id(),scene.hint(a).key()):Map.of());
                scene.tick(frame);
                lane(site);
                if (at==4201 || at==7201) check(a.feet().y==c.y+4,"bridge action " + at);
                if (at==4202 || at==7202) check(a.feet().y==c.y,"bridge exit " + at);
                if (at==9900 || at==9999) check(scene.hint(a).key().equals("convergence.evade")
                        && scene.hint(a).remaining()==10000-at && a.player().getDeltaMovement().equals(Vec3.ZERO),
                        "complete star warning");
                if (at==10000) {
                    check(Math.abs(a.player().getDeltaMovement().y-.38)<.001,"third law");
                    a.player().setDeltaMovement(Vec3.ZERO);
                    scene.tick(frame);
                    check(a.player().getDeltaMovement().equals(Vec3.ZERO),"same-tick star replay");
                }
                trace.add(new Trace(at,a.feet(),a.player().getDeltaMovement(),scene.ready(a.id(),true),
                        scene.ready(a.id(),false),scene.remainingWidth(),scene.stage(),scene.hint(a),a.player().getHealth()));
            }
            check(scene.remainingWidth()==2,"last main road");
            return List.copyOf(trace);
        } finally {
            scene.close(site);
        }
    }

    private static void firstReturn(Site base, Member a, Member b) {
        var site=new Site(base.level(),base.session(),base.cherry(),false,451,base.center());
        var scene=new Convergence();
        var members=List.of(a,b);
        var c=site.center();
        try {
            a.player().setPos(c.add(-4,0,0));
            b.player().setPos(c.add(6,0,0));
            scene.tick(new Frame(site,4200,members,Set.of()));
            check(scene.hint(a).key().equals("arrival.sky") && scene.hint(a).actionable(),"first wind");
            scene.tick(Frame.live(site,4201,members,Map.of(a.id(),"arrival.sky")));
            check(a.feet().y==c.y+4 && scene.hint(a).key().equals("arrival.return")
                    && !scene.view().finale(),"early bridge exit without disclosure");
            long cd=scene.ready(a.id(),true);
            scene.tick(Frame.live(site,4202,members,Map.of(a.id(),"arrival.sky")));
            check(a.feet().y==c.y+4,"old action relabeled as exit");
            scene.tick(Frame.live(site,4203,members,Map.of(a.id(),"arrival.return")));
            check(a.feet().y==c.y && Math.abs(a.feet().z-c.z)<=2 && scene.ready(a.id(),true)==cd,
                    "early exit or cooldown");
            a.player().setPos(c.add(-4,4,6));
            scene.tick(new Frame(site,7199,members,Set.of()));
            check(scene.hint(a).key().equals("arrival.return"),"public exit before reveal");
            scene.tick(Frame.live(site,7200,members,Map.of(a.id(),"arrival.return")));
            check(scene.view().finale() && a.feet().y==c.y+4
                    && scene.hint(a).key().equals("convergence.return"),"stale input crossed reveal");
            scene.tick(Frame.live(site,7201,members,Map.of(a.id(),"convergence.return")));
            check(a.feet().y==c.y,"fresh return after reveal");
        } finally {
            scene.close(site);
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
