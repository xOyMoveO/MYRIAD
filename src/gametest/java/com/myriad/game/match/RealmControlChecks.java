package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.CrewControl;
import com.myriad.game.realm.TideBasin;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.CrewControl.Station.*;

final class RealmControlChecks {
    private RealmControlChecks() {}

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static void run() {
        var tank = new TideBasin(new AABB(0,0,0,6,18,6), 1, 18);
        var diver = new TideBasin.Diver(0,-1);
        int[] phases = new int[5];
        int damage = 0;
        for (int t=0; t<2400; t++) {
            phases[tank.tide(t).phase().ordinal()]++;
            var swimming = tank.step(diver,t,new Vec3(2,2,2),new Vec3(1,t%2==0 ? 1 : -1,0),
                    true,false,Vec3.ZERO).orElseThrow();
            diver = swimming.diver();
            if (swimming.damagePulse()) damage++;
            if (t==1100) check(swimming.breathing() && swimming.velocity().y>0, "swim up");
            if (t==1101) check(swimming.velocity().y<0, "dive");
            if (t==1800) check(swimming.velocity().x < .2, "slow sprint");
            if (t==1900) check(diver.band()==TideBasin.Band.CRITICAL,"pressure damage");
        }
        check(java.util.Arrays.equals(phases,new int[]{800,300,800,300,200}) && damage>0, "tide cycle");
        check(tank.step(diver,2399,Vec3.ZERO,Vec3.ZERO,false,false,Vec3.ZERO).isEmpty(), "duplicate");
        var vent = tank.step(diver,3500,new Vec3(2,2,2),Vec3.ZERO,false,true,Vec3.ZERO).orElseThrow();
        check(!vent.damagePulse() && vent.diver().pressureTicks()<diver.pressureTicks(), "relief");
        var outside = tank.step(vent.diver(),3501,new Vec3(8,2,2),Vec3.ZERO,false,false,
                new Vec3(1,1,1)).orElseThrow();
        check(!outside.breathing() && outside.velocity().lengthSqr()==0, "no current outside");
        var pilot = new UUID(427,11);
        var gun = new UUID(427,12);
        var engineer = new UUID(427,13);
        var vehicle = new CrewControl(new UUID(427,10),Set.of(DRIVER,GUNNER,ENGINEER));
        var a = vehicle.board(pilot,DRIVER);
        check(a!=null && vehicle.board(gun,DRIVER)==null && vehicle.board(pilot,GUNNER)==null, "seat race");
        var b = vehicle.board(gun,GUNNER);
        var c = vehicle.board(engineer,ENGINEER);
        check(b!=null && c!=null && vehicle.accept(gun,b,1) && !vehicle.accept(gun,b,1)
                && !vehicle.accept(gun,a,2), "command ownership");
        check(vehicle.exit(a) && !vehicle.seated(pilot) && !vehicle.accept(pilot,a,3), "exit");
        var again = vehicle.board(pilot,DRIVER);
        check(!vehicle.accept(pilot,a,4) && vehicle.accept(pilot,again,0), "epoch");
        check(vehicle.destroy().size()==3 && vehicle.destroy().isEmpty() && !vehicle.accept(gun,b,5)
                && vehicle.board(pilot,DRIVER)==null, "destroy and eject once");
        Myriad.LOGGER.info("[realmfall] tide 2400 ticks, pressure pulses={}, three crew leases verified",damage);
    }
}
