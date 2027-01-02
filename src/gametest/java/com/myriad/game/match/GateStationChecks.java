package com.myriad.game.match;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.realm.RealmFrame;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.worlds.GateStation;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

final class GateStationChecks {
    private final GateStation station = new GateStation();
    private final Site site;
    private final Member a, b;
    private long tick = 7179;

    private GateStationChecks(Site site, List<Member> members) {
        this.site = site;
        a = members.stream().filter(Member::guardian).findFirst().orElseThrow();
        b = members.stream().filter(m -> !m.guardian()).findFirst().orElseThrow();
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError("gate station: " + message);
    }

    private void place(Member m, double x, double z) {
        Vec3 pos = site.center().add(x, 0, z);
        check(site.level().noCollision(m.player(), m.player().getBoundingBox().move(pos.subtract(m.feet()))), "blocked " + pos);
        m.player().setPos(pos.x, pos.y, pos.z);
    }

    private void step(Member pressing) {
        station.tick(new Frame(site, ++tick, List.of(a, b), pressing == null ? Set.of() : Set.of(pressing.id())));
    }

    private void channel(Member m, String key) {
        step(null);
        var hint = station.hint(m);
        check(hint.actionable() && hint.key().equals("gate." + key), "expected " + key + " got " + hint);
        step(m);
        for (int i = 0; i < 30; i++) step(null);
    }

    private void carriage() {
        var level=site.level();
        var train=new GateStation();
        var cart=net.minecraft.world.entity.EntityTypes.MINECART.create(level,
                net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
        check(cart!=null,"cart allocation");
        var from=site.center().add(-3,0,-7);
        cart.setPos(from);
        cart.addTag("realm_station_"+site.session());
        var trainId=cart.getUUID();
        var pair=List.of(a,b);
        var p=a.player();
        try {
            place(a,-3,-7);
            place(b,-8,7.15);
            check(level.addFreshEntity(com.myriad.game.ModEntityTracker.markGenerated(cart)) && p.startRiding(cart,true,true),
                    "attach real cart");
            cart.positionRider(p);
            com.myriad.Myriad.LOGGER.info("[realm-gate] cart={} bounds={} seat={} bounds={}",
                    cart.position(),cart.getBoundingBox(),p.position(),p.getBoundingBox());
            var velocity=new Vec3(.05,0,-.2);
            cart.setDeltaMovement(velocity);
            train.tick(new Frame(site,6000,pair,Set.of()));
            check(train.hint(a).key().equals("gate.travel"),"mounted travel "+train.hint(a));
            for (int i=1;i<=31;i++) train.tick(new Frame(site,6000+i,pair,i==1?Set.of(a.id()):Set.of()));
            check(cart.position().equals(from) && p.getVehicle()==cart,"occupied exit rejects entire cart");
            place(b,5,0);
            for (int i=1;i<=31;i++) train.tick(new Frame(site,6031+i,pair,i==1?Set.of(a.id()):Set.of()));
            var target=site.center().add(-8,0,7.16);
            check(cart.position().distanceToSqr(target)<.01 && p.getVehicle()==cart
                    && p.position().distanceToSqr(cart.position())<1.5 && cart.getPassengers().size()==1
                    && cart.getDeltaMovement().distanceToSqr(velocity)<1e-8,
                    "whole cart with passenger and momentum "+cart.position()+" rider="+p.position());
            check(train.hint(a).key().equals("gate.cooldown"),"cart uses rider cooldown");
        } finally {
            train.close(site);
            if (p.getVehicle()==cart) p.stopRiding();
            cart.discard();
        }
        check(level.getEntity(trainId)==null && !p.isPassenger(),"cart detached and removed");
    }

    private void bolt() {
        var depot=new GateStation();
        var pair=List.of(a,b);
        var shooter=a.player();
        var target=b.player();
        float hp=target.getHealth();
        boolean hidden=target.isInvisible();
        int immune=target.damageCooldownTime,hurt=target.hurtTime;
        java.util.function.Supplier<List<AbilityRuntime.ProjectileSnapshot>> active=()->
                AbilityRuntime.trackedProjectiles(site.level()).stream().filter(f->f.owner()==shooter).toList();
        try {
            place(a,-8,-4);
            place(b,6,4);
            shooter.setYRot(90);
            shooter.setXRot(0);
            shooter.setShiftKeyDown(true);
            target.damageCooldownTime=0;
            check(active.get().isEmpty(),"clean start");
            for (int run=0;run<5;run++) {
                int t=7200+run*40;
                target.setInvisible(false);
                place(b,6,4);
                depot.tick(new Frame(site,t,pair,Set.of()));
                check(depot.window(shooter)!=null && depot.window(shooter).height()>0,"forward stationary sight");
                depot.tick(Frame.live(site,t+1,pair,java.util.Map.of(a.id(),"gate.beam")));
                check(active.get().size()==1 && target.getHealth()==hp,"no instant projectile damage");
                var id=active.get().getFirst().flightId();
                if (run==0) check(AbilityRuntime.shatterProjectile(id),"shatter before contact");
                if (run==1) target.setInvisible(true);
                if (run==2 || run==3) place(b,6,2);
                for (int step=2;step<=28;step++) {
                    depot.tick(new Frame(site,t+step,pair,Set.of()));
                    if (run==3 && step==24) {
                        var track=active.get().getFirst();
                        check(track.prevPosition().distanceTo(track.position())<=.81
                                && track.position().x-site.center().x>8
                                && active.get().size()==1 && id.equals(track.flightId()),
                                "crossing retains one flight and resets the swept segment");
                        check(AbilityRuntime.shatterProjectile(id) && !AbilityRuntime.shatterProjectile(id),
                                "one shatter after second crossing");
                    }
                    if (run!=4 || step<5) check(target.getHealth()==hp,"early or unauthorized contact");
                }
                check(active.get().isEmpty(),"untracked on expiry");
            }
            check(target.getHealth()<hp,"live travelling contact");
            com.myriad.Myriad.LOGGER.info("[realm-gate] side bolt: shatter, invisible, sidestep, second gate and hit loss={}",
                    hp-target.getHealth());
        } finally {
            depot.close(site);
            shooter.setShiftKeyDown(false);
            target.setInvisible(hidden);
            target.setHealth(hp);
            target.damageCooldownTime=immune;
            target.hurtTime=hurt;
        }
    }

    private void optics() {
        var shooter=a.player();
        var target=b.player();
        var hp=target.getHealth();
        var seen=!target.isInvisible();
        int immunity=target.damageCooldownTime,hurt=target.hurtTime;
        var test=new GateStation();
        try {
            var pair=List.of(a,b);
            shooter.setYRot(180);
            shooter.setXRot(0);
            shooter.setShiftKeyDown(true);
            place(a,-3,-7);
            place(b,-8,6);
            test.tick(new Frame(site,6000,pair,Set.of()));
            var first=test.window(shooter);
            check(first!=null && first.hops()==1 && first.height()>0 && first.exit()==4,"first sight "+first);
            target.setInvisible(true);
            target.damageCooldownTime=0;
            test.tick(Frame.live(site,6001,pair,java.util.Map.of(a.id(),"gate.beam")));
            check(test.window(shooter).height()==0 && target.getHealth()==hp,"lost vision before firing");
            target.setInvisible(false);
            place(b,-3,6);
            test.tick(new Frame(site,6026,pair,Set.of()));
            var second=test.window(shooter);
            check(second!=null && second.hops()==2 && second.height()>0 && second.height()<first.height(),
                    "two-hop image shrinks with distance "+second);
            target.damageCooldownTime=0;
            test.tick(Frame.live(site,6027,pair,java.util.Map.of(a.id(),"gate.beam")));
            float after=target.getHealth();
            check(after<hp,"two-hop beam damage "+after+" vs "+hp);
            target.damageCooldownTime=0;
            test.tick(Frame.live(site,6028,pair,java.util.Map.of(a.id(),"gate.beam")));
            check(target.getHealth()==after,"no second hit during cooldown");
            place(b,-3,3);
            test.tick(Frame.live(site,6053,pair,java.util.Map.of(a.id(),"gate.beam")));
            check(target.getHealth()==after && test.window(shooter).height()==0,"two-hop remaining range");
            shooter.setYRot(0);
            check(test.window(shooter)==null,"backwards preview");
            shooter.setYRot(180);
            place(a,8,-7);
            test.tick(new Frame(site,10201,pair,Set.of()));
            check(test.window(shooter)==null && test.hint(a).key().equals("gate.closed"),"locked destination");
            com.myriad.Myriad.LOGGER.info("[realm-gate] cherry={} strong={} one/two projected heights={}/{} damage={}",
                    site.cherry(),site.strong(),first.height(),second.height(),hp-after);
        } finally {
            target.setInvisible(!seen);
            target.setHealth(hp);
            target.damageCooldownTime=immunity;
            target.hurtTime=hurt;
            shooter.setShiftKeyDown(false);
            test.close(site);
        }
    }

    private void verify() {
        var front = new RealmFrame(Direction.UP, Direction.SOUTH);
        var right = new RealmFrame(Direction.UP, Direction.EAST);
        var gate = new RealmGate(0, new RealmGate.Mouth(new Vec3(0, 1.5, 0), front, 1.5, 1.5),
                new RealmGate.Mouth(new Vec3(4, 1.5, 0), right, 1.5, 1.5));
        var impulse = new Vec3(.1, .25, -.8);
        var out = gate.enter(new Vec3(.5, 0, 1), .6, 1.8, 180, impulse, p -> true).orElseThrow();
        check(out.feet().distanceToSqr(new Vec3(4.65, 0, .5)) < 1e-8 && out.velocity().y == .25
                && out.velocity().x == .8 && Math.abs(out.yaw() + 90) < 1e-5, "rotation");
        check(gate.enter(new Vec3(1.25, 0, 1), .6, 1.8, 0, impulse, p -> true).isEmpty()
                && gate.enter(new Vec3(0, 0, -1), .6, 1.8, 0, impulse, p -> true).isEmpty()
                && gate.enter(Vec3.ZERO, .6, 1.8, 0, impulse, p -> false).isEmpty(), "rim, back face, obstruction");

        place(a, -3, -7);
        place(b, 3, 7);
        a.player().setDeltaMovement(impulse);
        station.tick(new Frame(site, ++tick, List.of(a, b), Set.of(a.id(), b.id())));
        for (int i = 0; i < 30; i++) step(null);
        check(Math.abs(a.feet().x - site.center().x + 8) < .01 && a.feet().z > site.center().z + 7
                && a.player().getDeltaMovement().distanceToSqr(impulse) < 1e-8
                && Math.abs(b.feet().x - site.center().x - 8) < .01 && b.feet().z < site.center().z - 7,
                "simultaneous two-way locked exits at timetable change");
        check(station.hint(a).key().equals("gate.cooldown"), "personal cooldown");
        tick += 505;
        place(a, -3, -7);
        place(b, -3, 7.35);
        channel(a, "travel");
        check(a.feet().z < site.center().z, "occupied exit");
        place(b, 6, 0);
        step(a);
        var hit = new Member(a.player(), true, true, true);
        station.tick(new Frame(site, ++tick, List.of(hit, b), Set.of()));
        for (int i = 0; i < 31; i++) step(null);
        check(a.feet().z < site.center().z && station.hint(a).actionable(), "interruption");
        place(a, 0, -2.5);
        step(a);
        check(a.feet().y == site.center().y + 6 && !station.allows(a.player(), b.player()), "mirror sight");
        station.tick(new Frame(site, ++tick, List.of(b), Set.of()));
        step(null);
        check(a.feet().y == site.center().y && station.allows(a.player(), b.player()), "disconnect evacuation");
        place(a, 0, 2.5);
        step(a);
        check(station.hint(a).key().equals("gate.detrain"), "board");
        for (int i = 0; i < 401; i++) step(null);
        check(a.feet().distanceToSqr(site.center().add(5, 0, 0)) < .01
                && b.feet().distanceToSqr(site.center().add(6, 0, 0)) < .01
                && !station.seated(a.id()), "train sidestep at occupied stop: " + a.feet());
        place(b, -5, 0);
        place(a, 0, 2.5);
        step(a);
        check(station.seated(a.id()), "second train");
        for (int i = 0; i < 401; i++) step(null);
        check(a.feet().distanceToSqr(site.center().add(6, 0, 0)) < .01
                && !station.seated(a.id()), "train arrival at open stop: " + a.feet());
        tick = 10199;
        place(a, 0, -5);
        place(b, 0, -4);
        step(a);
        check(!station.hint(a).key().equals("gate.channel"), "contest");
        place(b, 5, 0);
        channel(a, "sun");
        place(a, 0, 5);
        channel(a, "moon");
        place(a, 0, 0);
        channel(a, "warden");
        place(a, 0, -2.5);
        step(a);
        var seal = site.center().add(0, 6, 0);
        a.player().setPos(seal.x, seal.y, seal.z);
        channel(a, "mirror_seal");
        a.player().setPos(seal.x - 6, seal.y, seal.z);
        step(a);
        place(a, 0, 0);
        channel(a, "key");
        channel(a, "deploy");
        place(b, -8, -4);
        step(null);
        check(station.hint(b).key().equals("gate.warning") && !station.hint(b).actionable(), "warning");
        for (int i = 0; i < 79; i++) step(null);
        channel(b, "counter");
        check(!station.hint(a).key().equals("gate.deploy") && !station.hint(b).key().equals("gate.counter"),
                "single award and counter");
    }

    static void run(Site site, List<Member> members) {
        var test = new GateStationChecks(site, members);
        var state = members.stream().map(Restore::new).toList();
        try {
            int n = 0;
            for (var m : members) if (m != test.a && m != test.b) test.place(m, -4 + 2 * n++, 9);
            test.a.player().setShiftKeyDown(false);
            test.b.player().setShiftKeyDown(false);
            test.bolt();
            test.carriage();
            test.optics();
            test.verify();
        } finally {
            test.station.close(site);
            state.forEach(Restore::apply);
        }
    }

    private record Restore(Member m, Vec3 feet, Vec3 delta, float yaw, float pitch, boolean shift, boolean sync, boolean ground, double fall) {
        Restore(Member m) {
            this(m, m.feet(), m.player().getDeltaMovement(), m.player().getYRot(), m.player().getXRot(),
                    m.player().isShiftKeyDown(), m.player().syncVelocity, m.player().onGround(), m.player().fallDistance);
        }
        void apply() {
            var p = m.player();
            p.setPos(feet.x, feet.y, feet.z);
            p.setYRot(yaw);
            p.setXRot(pitch);
            p.setDeltaMovement(delta);
            p.setShiftKeyDown(shift);
            p.syncVelocity = sync;
            p.setOnGround(ground);
            p.fallDistance = fall;
        }
    }
}
