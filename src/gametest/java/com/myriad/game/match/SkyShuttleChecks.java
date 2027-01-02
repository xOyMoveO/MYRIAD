package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.SkyShuttle;
import com.myriad.game.realm.TerrainPatch;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

final class SkyShuttleChecks {
    private SkyShuttleChecks() {}

    static void run(ArenaFixtureChecks.Suite s) throws Exception {
        var level = s.server.overworld();
        // Protocol 101 stored the same footprint as quartz. Only that exact prior template may replay.
        var oldJournal = s.world.resolve("old-ferry.json");
        var id = new UUID(427, 91);
        var cells = new java.util.ArrayList<com.myriad.game.realm.RealmTerrain.Cell>();
        for (int x = -21; x <= 21; x++) for (int z = -42; z <= -38; z++)
            cells.add(new com.myriad.game.realm.RealmTerrain.Cell(x, 96, z,
                    com.myriad.game.realm.RealmTerrain.Tile.MARBLE));
        var old = new com.myriad.game.realm.RealmTerrain(oldJournal, level, id,
                com.myriad.game.realm.SkyApproach.CF1, cells, pos -> true);
        s.check(old.install()==TerrainPatch.Result.APPLIED, "legacy quartz deck");
        var recovered = new SkyShuttle(oldJournal, level, id);
        s.check(recovered.cleanup()==TerrainPatch.Result.CLEAN && s.server.saveEverything(true,true,true),
                "legacy deck recovery");
        recovered.releaseAfterSave();
        s.check(java.nio.file.Files.notExists(oldJournal), "legacy deck save barrier");
        var shuttle = new SkyShuttle(s.world.resolve("shuttle.json"), level, new UUID(427, 3));
        var left = s.players.getFirst();
        var right = s.players.getLast();
        var a = new Vec3(-1,0,0);
        var b = new Vec3(1,0,0);
        s.check(shuttle.begin(), "reserve shuttle");
        try {
            left.setPos(shuttle.world(a));
            right.setPos(shuttle.world(b));
            s.check(shuttle.board(left) && shuttle.board(right) && !shuttle.board(left), "two riders");
            SkyShuttle.Seat seat = null;
            double max = 0;
            for (int t=1; t<=700; t++) {
                s.check(shuttle.step(t) && !shuttle.step(t), "one authoritative step " + t);
                max = Math.max(max, left.position().distanceTo(shuttle.world(a)));
                if (t == 200) {
                    seat = shuttle.disconnect(right);
                    right.setPos(0,180,0);
                }
                if (t == 260) {
                    s.check(seat != null && shuttle.rejoinPoint(seat,left) == null, "seat owner");
                    var standing=left.position();
                    left.setPos(shuttle.world(b));
                    s.check(shuttle.rejoinPoint(seat,right)==null, "occupied seat cannot be reclaimed");
                    left.setPos(standing);
                    var point = shuttle.rejoinPoint(seat,right);
                    s.check(point != null && point.distanceToSqr(shuttle.world(b)) < 1e-8, "rejoin");
                    right.setPos(point);
                    s.check(shuttle.board(right), "reboard");
                }
                if (t < 200 || t >= 260 && t <= 300)
                    max = Math.max(max, right.position().distanceTo(shuttle.world(b)));
                if (t == 300) {
                    var impulse = new Vec3(0,.42,.1);
                    s.check(shuttle.launch(right,impulse) && !shuttle.launch(right,impulse)
                            && right.getDeltaMovement().distanceToSqr(impulse.add(.2,0,0)) < 1e-8, "impulse once");
                    right.setPos(0,180,0);
                    right.setDeltaMovement(Vec3.ZERO);
                }
                s.check(!level.noBlockCollision(null,left.getBoundingBox().move(0,-.02,0),true),
                        "deck contact " + t);
            }
            s.check(max < .001, "rider error " + max);
            // At t=700 (two full half-cycles of 160+190), shuttle has just docked at WEST.
            s.check(shuttle.state() == SkyShuttle.State.DOCKED
                    && shuttle.currentStop() == SkyShuttle.Stop.WEST
                    && shuttle.nextStop() == SkyShuttle.Stop.EAST,
                    "expected docked at WEST on t=700, got " + shuttle.state() + " " + shuttle.currentStop());
            // Q64: Docked reroute toggles between MID and EAST (set to EAST, depart, then reroute mid-flight).
            long now = shuttle.tick();
            s.check(shuttle.reroute() && shuttle.nextStop() == SkyShuttle.Stop.MID,"docked reroute");
            for (int i=1; i<=20; i++) {
                s.check(shuttle.step(++now),"dock wait");
                if (i<20) s.check(!shuttle.reroute(),"early reroute " + i);
            }
            s.check(shuttle.reroute() && shuttle.nextStop() == SkyShuttle.Stop.EAST,"reroute toggle");
            // Wait out dock and depart eastbound.
            for (int i = 0; i < SkyShuttle.DOCK_TICKS; i++) s.check(shuttle.step(++now), "depart east " + now);
            s.check(shuttle.state() == SkyShuttle.State.SAILING && shuttle.nextStop() == SkyShuttle.Stop.EAST,
                    "expected eastbound sailing");
            // Q64: Mid-flight reroute never reverses current leg; queues MID for after arrival at EAST.
            s.check(shuttle.reroute()
                    && shuttle.nextStop() == SkyShuttle.Stop.EAST
                    && shuttle.queuedStop() == SkyShuttle.Stop.MID
                    && shuttle.publishedNextStop() == SkyShuttle.Stop.MID,
                    "mid-flight reroute must queue MID without reversing");
            for (int i = 0; i < 5; i++) {
                double beforeX = shuttle.world(Vec3.ZERO).x;
                s.check(shuttle.step(++now), "continue eastbound " + now);
                s.check(shuttle.world(Vec3.ZERO).x > beforeX, "reversed mid-flight at " + now);
            }
            for (int i = 0; i < 200 && shuttle.state() != SkyShuttle.State.DOCKED; i++) {
                s.check(shuttle.step(++now), "finish eastbound leg " + now);
            }
            s.check(shuttle.state() == SkyShuttle.State.DOCKED
                    && shuttle.currentStop() == SkyShuttle.Stop.EAST
                    && shuttle.nextStop() == SkyShuttle.Stop.MID,
                    "queued MID became next stop upon docking at EAST");
            for (int i = 0; i < SkyShuttle.DOCK_TICKS + 120; i++) {
                s.check(shuttle.step(++now), "sail to mid " + now);
                if (shuttle.state() == SkyShuttle.State.DOCKED && shuttle.currentStop() == SkyShuttle.Stop.MID) break;
            }
            s.check(shuttle.state() == SkyShuttle.State.DOCKED
                    && shuttle.currentStop() == SkyShuttle.Stop.MID
                    && Math.abs(shuttle.world(Vec3.ZERO).x - 0.5) < 1e-6,
                    "docked at mid stop");
            // Q65: Core damage triggers 5s warning, retracts deck, then reforms after wreck window.
            s.check(shuttle.damageCore(now + 50) && !shuttle.damageCore(now + 55)
                    && shuttle.damageCore(now + 70) && shuttle.damageCore(now + 90)
                    && shuttle.state() == SkyShuttle.State.FALLING
                    && shuttle.countdown() == SkyShuttle.FALL_WARNING_TICKS,
                    "core destruction enters 5s fall warning");
            double frozenX = shuttle.world(Vec3.ZERO).x;
            for (int i = 0; i < SkyShuttle.FALL_WARNING_TICKS - 1; i++) {
                s.check(shuttle.step(++now), "fall warning tick " + i);
                s.check(shuttle.state() == SkyShuttle.State.FALLING
                        && Math.abs(shuttle.world(Vec3.ZERO).x - frozenX) < 1e-6,
                        "shuttle moved during warning");
            }
            s.check(shuttle.step(++now) && shuttle.state() == SkyShuttle.State.CRASHED
                    && !shuttle.carries(shuttle.world(Vec3.ZERO)),
                    "shuttle crashed and retracted deck");
            for (int i = 0; i < SkyShuttle.WRECK_TICKS; i++) s.check(shuttle.step(++now), "reforming " + i);
            s.check(shuttle.state() == SkyShuttle.State.DOCKED
                    && shuttle.coreHealth() == SkyShuttle.MAX_CORE
                    && shuttle.carries(shuttle.world(Vec3.ZERO)),
                    "shuttle core reformed and relaunched");
            Myriad.LOGGER.info("[realmfall] shuttle 700 ticks + reroute (no mid-flight reverse) + crash/relaunch verified, max drift={}", max);
        } finally {
            left.setPos(0,180,0);
            right.setPos(0,180,0);
            s.check(shuttle.cleanup()==TerrainPatch.Result.CLEAN, "shuttle cleanup");
        }
    }
}
