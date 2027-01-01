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
            Myriad.LOGGER.info("[realmfall] shuttle 700 ticks, two riders, seat rejoin, detach once, max drift={}",max);
        } finally {
            left.setPos(0,180,0);
            right.setPos(0,180,0);
            s.check(shuttle.cleanup()==TerrainPatch.Result.CLEAN, "shuttle cleanup");
        }
    }
}
