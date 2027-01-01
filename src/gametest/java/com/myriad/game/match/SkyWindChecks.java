package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.SkyWind;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyWind.Action.*;

final class SkyWindChecks {
    private SkyWindChecks() {}

    static void run(ArenaFixtureChecks.Suite s) {
        var level = s.server.overworld();
        var rider = s.players.getFirst();

        try {
            for (int iCase=0; iCase<=SkyWind.Action.values().length; iCase++) {
                var blocked = iCase == 0;
                var stop = blocked ? NONE : SkyWind.Action.values()[iCase-1];
                if (stop == DEPLOY) continue;
                // Copper at (-18,84,-26) blocks the old line. Shift the clear lane eight blocks west.
                var pad = new Vec3(blocked ? -29.5 : -37.5,81,-29.5);
                var wind = new SkyWind(level,rider.getUUID(),pad);
                rider.setPos(pad);
                rider.setOnGround(true);
                s.check(wind.step(rider,0,NONE) && wind.charged() && !wind.step(rider,0,DEPLOY), "one takeoff");
                for (int i=1; i<=12; i++) {
                    rider.move(MoverType.SELF, rider.getDeltaMovement());
                    rider.setDeltaMovement(rider.getDeltaMovement().add(0,-.08,0).scale(.98));
                    wind.step(rider,i,NONE);
                }
                var from = rider.position();
                s.check(from.y > pad.y + 5 && !rider.onGround(), "clear wind pad");
                for (int i=0; i<60; i++) {
                    rider.setYRot(i < 30 ? -90 : 0);
                    if (i == 10 && stop != NONE) {
                        var impact = new Vec3(-.25,.25,.3);
                        rider.setDeltaMovement(impact);
                        s.check(!wind.step(rider,13+i,stop) && rider.getDeltaMovement().equals(impact)
                                && !wind.step(rider,14+i,DEPLOY), "stop " + stop);
                        break;
                    }
                    s.check(wind.step(rider,13+i,i == 0 ? DEPLOY : NONE) && !wind.charged(), "glide " + i);
                    rider.move(MoverType.SELF,rider.getDeltaMovement());
                    rider.setDeltaMovement(rider.getDeltaMovement().add(0,-.08,0));
                }
                if (stop == NONE) {
                    var d = rider.position().subtract(from);
                    s.check(Math.abs(d.x-12)<.01 && Math.abs(d.z-(blocked ? 3.2 : 12))<.01 && !wind.step(rider,73,DEPLOY),
                            "turn and expiry " + d);
                }
                rider.setPos(pad);
                rider.setOnGround(true);
                s.check(!wind.step(rider,98,NONE), "recharge early");
                rider.setOnGround(false);
                wind.step(rider,99,NONE);
                rider.setOnGround(true);
                s.check(wind.step(rider,100,NONE), "recharge boundary");
                wind.close();
                s.check(!wind.charged() && !wind.step(rider,101,DEPLOY), "no cross-life charge");
            }
            Myriad.LOGGER.info("[realmfall] CF-1 wind, 12+12 turn, attack/cast/control/impact/cancel, recharge verified");
        } finally {
            rider.setPos(0,180,0);
            rider.setDeltaMovement(Vec3.ZERO);
        }
    }
}
