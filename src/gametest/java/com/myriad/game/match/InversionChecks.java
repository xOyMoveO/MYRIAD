package com.myriad.game.match;

import com.myriad.game.realm.worlds.Inversion;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import static net.minecraft.core.Direction.*;

final class InversionChecks {
    private record Saved(Member m, Vec3 pos, Vec3 motion, double fall, float yaw, float pitch,
                         boolean ground, boolean gravity, boolean sync, Input input) {
        Saved(Member m) {
            this(m, m.feet(), m.player().getDeltaMovement(), m.player().fallDistance, m.player().getYRot(),
                    m.player().getXRot(), m.player().onGround(), m.player().isNoGravity(), m.player().syncVelocity,
                    m.player().getLastClientInput());
        }
        void restore() {
            var p = m.player();
            p.setPos(pos);
            p.setDeltaMovement(motion);
            p.fallDistance = fall;
            p.setYRot(yaw);
            p.setXRot(pitch);
            p.setOnGround(ground);
            p.setNoGravity(gravity);
            p.syncVelocity = sync;
            p.setLastClientInput(input);
        }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError("Inversion: " + reason);
    }

    private static void place(Member m, Vec3 at) {
        var p = m.player();
        p.setPos(at);
        p.setLastClientInput(Input.EMPTY);
        p.setDeltaMovement(Vec3.ZERO);
        p.setYRot(0);
        p.setXRot(0);
    }

    static void run(Site site, List<Member> members) {
        var a = members.stream().filter(Member::guardian).findFirst().orElseThrow();
        var b = members.stream().filter(m -> !m.guardian()).findFirst().orElseThrow();
        var saved = members.stream().map(Saved::new).toList();
        try {
            for (int i = 0; i < members.size(); i++) place(members.get(i), site.center().add(i - 3, 0, 9));
            var hand=a.player().getMainArm();
            try {
                for (var arm:net.minecraft.world.entity.HumanoidArm.values()) {
                    a.player().setMainArm(arm);
                    for (var direction : List.of(DOWN, NORTH, SOUTH, EAST, WEST)) {
                        face(site,a,direction);
                        check(a.player().getMainArm()==arm,"hand changed during flip");
                    }
                }
            } finally {
                a.player().setMainArm(hand);
            }
            moving(site, a);
            exit(site, a);
            mirror(site, a);
            stones(site, a, b);
        } finally {
            saved.forEach(Saved::restore);
        }
    }

    private static void face(Site site, Member m, Direction normal) {
        var scene = new Inversion();
        var p = m.player();
        place(m, site.center().add(0, 0, normal.getAxis() == Direction.Axis.X ? 3 : 0));
        p.setYRot(switch (normal) { case EAST -> 90; case WEST -> -90; case SOUTH -> 180; default -> 0; });
        if (normal == DOWN) p.setXRot(-90);
        boolean initial = p.isNoGravity();
        try {
            var alone = List.of(m);
            scene.tick(new Frame(site, 0, alone, Set.of(m.id())));
            check(scene.charges(m.id()) == 2 && scene.up(m.id()) == UP, "premature charge");
            scene.tick(new Frame(site, 12, alone, Set.of()));
            check(scene.up(m.id()) == normal && scene.charges(m.id()) == 1
                    && p.isNoGravity() && site.level().noCollision(p, p.getBoundingBox()), "contact " + normal);
            var stand = m.feet();
            p.setLastClientInput(new Input(true, false, false, false, true, false, true));
            scene.tick(new Frame(site, 13, alone, Set.of()));
            var jump = m.feet().subtract(stand);
            check(jump.dot(normal.getUnitVec3()) > .35 && jump.length() < .66, "local jump " + normal);
            scene.tick(new Frame(site, 14, List.of(), Set.of()));
            check(p.isNoGravity() == initial && scene.charges(m.id()) == 1, "disconnect");
            scene.tick(new Frame(site, 372, alone, Set.of()));
            check(scene.charges(m.id()) == 2, "recharge");
        } finally {
            scene.close(site);
            check(p.isNoGravity() == initial, "gravity not restored");
        }
    }

    private static void moving(Site site, Member a) {
        var scene=new Inversion();
        var crew=List.of(a);
        var p=a.player();
        boolean prior=p.isNoGravity();
        p.setNoGravity(false);
        place(a,site.center().add(-1.8,0,site.cherry()?-2:2));
        p.setXRot(-90);
        try {
            scene.tick(new Frame(site,3000,crew,Set.of(a.id())));
            scene.tick(new Frame(site,3012,crew,Set.of()));
            check(scene.up(a.id())==DOWN,"tread arrival");
            var origin=p.position();
            for (int i=1;i<=12;i++) {
                scene.tick(new Frame(site,3012+i,crew,Set.of()));
                check(p.position().distanceToSqr(origin.add(i*.1,0,0))<1e-6,"tread drift "+i);
            }
            p.setLastClientInput(new Input(false,false,false,false,true,false,false));
            scene.tick(new Frame(site,3025,crew,Set.of()));
            check(p.getY()<origin.y-.35 && Math.abs(p.getX()-origin.x-1.2)<.001,"jump not towed");
            scene.disconnect(p);
            check(!p.isNoGravity() && Math.abs(p.getY()-site.center().y)<.001 && scene.charges(a.id())==1,
                    "disconnect before save");
        } finally {
            scene.close(site);
            p.setNoGravity(prior);
        }
    }

    private static void exit(Site site, Member a) {
        var scene = new Inversion();
        var crew = List.of(a);
        var p = a.player();
        var oldShift = p.isShiftKeyDown();
        var oldGravity = p.isNoGravity();
        place(a,site.center());
        try {
            scene.tick(new Frame(site,5400,crew,Set.of()));
            scene.tick(new Frame(site,5500,crew,Set.of()));
            check(scene.up(a.id()) == DOWN && p.isNoGravity(), "arrival on inverted deck");
            p.setShiftKeyDown(true);
            scene.tick(new Frame(site,5510,crew,Set.of()));
            check(scene.hint(a).key().equals("inversion.descend") && scene.hint(a).actionable(),"return hint");
            scene.tick(new Frame(site,5511,crew,Set.of(a.id())));
            scene.tick(new Frame(site,5561,crew,Set.of()));
            check(p.getY() > site.center().y + 2, "must traverse the whole return path");
            scene.tick(new Frame(site,5611,crew,Set.of()));
            check(scene.up(a.id())==UP && p.isNoGravity()==oldGravity
                    && Math.abs(p.getY()-site.center().y)<.01, "return with original gravity");
        } finally {
            p.setShiftKeyDown(oldShift);
            scene.close(site);
        }
    }

    private static void mirror(Site site, Member a) {
        var scene = new Inversion();
        var players = List.of(a);
        place(a, site.center().add(5, 0, 0));
        try {
            scene.tick(new Frame(site, 4800, players, Set.of(a.id())));
            scene.tick(new Frame(site, 5400, players, Set.of(a.id())));
            scene.tick(new Frame(site, 5450, players, Set.of(a.id())));
            check(a.feet().y > site.center().y + 3 && scene.tower(false) == 4, "protected crossing");
            scene.tick(new Frame(site, 5500, players, Set.of()));
            scene.tick(new Frame(site, 6000, players, Set.of(a.id())));
            scene.tick(new Frame(site, 6000, players, Set.of(a.id())));
            check(scene.up(a.id()) == DOWN && scene.tower(false) == 3, "projected tower");
            scene.tick(new Frame(site, 10100, players, Set.of()));
            scene.tick(new Frame(site, 10200, players, Set.of()));
            check(scene.up(a.id()) == UP && scene.tower(false) == 3 && a.feet().distanceToSqr(
                    site.center().add(5, 0, 0)) < .01, "return");
        } finally {
            scene.close(site);
        }
    }

    private static void stones(Site site, Member a, Member b) {
        var scene = new Inversion();
        var players = List.of(a, b);
        int gate = site.cherry() ? 4 : -4;
        var origin = site.center();
        place(a, origin.add(-.7, 0, -gate));
        place(b, origin.add(.7, 0, -gate));
        try {
            scene.tick(new Frame(site, 10200, players, Set.of(a.id(), b.id())));
            scene.tick(new Frame(site, 10241, players, Set.of()));
            check(scene.stage() == 0, "simultaneous resolution");
            scene.tick(new Frame(site, 10242, players, Set.of(a.id())));
            scene.tick(new Frame(site, 10243, List.of(b), Set.of()));
            check(scene.stage() == 0, "channel survived departure");
            place(b, origin.add(-3, 0, 6));
            long now = 10300;
            for (int i = 0; i < 5; i++) {
                if (i > 0) {
                    var hint = scene.hint(a);
                    check(hint.key().equals("inversion.cross"), "crossing offered " + i + " " + hint);
                    place(a, hint.point());
                    scene.tick(new Frame(site, now, players, Set.of(a.id())));
                    now += 101;
                    scene.tick(new Frame(site, now, players, Set.of()));
                    now++;
                }
                place(a, scene.hint(a) == null ? origin.add(0, 0, -gate) : scene.hint(a).point());
                scene.tick(new Frame(site, now, players, Set.of(a.id())));
                scene.tick(new Frame(site, now + 40, players, Set.of()));
                check(scene.stage() == i + 1, "stone " + i + " " + scene.hint(a));
                now += 41;
            }
            check(Boolean.TRUE.equals(scene.winner()), "single survivor");
            scene.tick(new Frame(site, now, players, Set.of(a.id())));
            scene.tick(new Frame(site, now + 100, players, Set.of()));
            check(scene.field() && scene.up(b.id()) == DOWN, "forced rise");
            place(b, origin.add(0, 10 - b.player().getBbHeight(), 0));
            scene.tick(new Frame(site, now + 110, players, Set.of(b.id())));
            place(a, origin.add(4, 0, 0));
            scene.tick(new Frame(site, now + 120, players, Set.of(b.id())));
            check(!scene.field() && scene.up(b.id()) == UP && scene.winner(), "break core");
        } finally {
            scene.close(site);
        }
    }
}
