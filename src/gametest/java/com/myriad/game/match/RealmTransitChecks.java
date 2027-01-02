package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.ability.ActionTime;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.realm.EraBridge;
import com.myriad.game.realm.RealmTransit;
import com.myriad.game.realm.Worldbearer;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTransit.Place.*;
import static com.myriad.game.realm.Worldbearer.Detail.*;

final class RealmTransitChecks {
    private RealmTransitChecks() {}
    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    static void run() {
        var id = new UUID(427,21);
        var seat = new UUID(427,22);
        var ally = new UUID(427,23);
        var city = new Vec3(1000,90,2000);
        var beast = new Worldbearer(Vec3.ZERO,city);
        check(beast.foot(true,true).contains(-128,1,-200) && !beast.foot(false,true).contains(-128,1,-200),
                "feet independent");
        for (boolean west:java.util.List.of(true,false)) for (boolean fore:java.util.List.of(true,false)) {
            var physical=beast.foot(west,fore);
            var bounds=physical.getCenter();
            for (int sign:new int[]{-1,1}) {
                check(physical.contains(bounds.add(sign*55.999,0,0)) && !physical.contains(bounds.add(sign*56.001,0,0))
                        && physical.contains(bounds.add(0,0,sign*63.999)) && !physical.contains(bounds.add(0,0,sign*64.001)),
                        "physical seam "+west+" "+fore);
            }
            var foot=beast.landing(west,fore);
            var center=foot.getCenter();
            var player=new net.minecraft.world.phys.AABB(center.x-.3,0,center.z-.3,center.x+.3,1.8,center.z+.3);
            check(foot.intersects(player) && !foot.intersects(player.move(0,1,0))
                    && !foot.intersects(player.move(0,6,0)), "landing height");
            for (int sign:new int[]{-1,1}) {
                check(foot.intersects(player.move(sign*2.049,0,0)) && !foot.intersects(player.move(sign*2.051,0,0))
                        && foot.intersects(player.move(0,0,sign*2.299)) && !foot.intersects(player.move(0,0,sign*2.301)),
                        "foot boundary "+west+" "+fore);
            }
        }
        var edge = new Vec3(274,200,0);
        check(beast.detail(edge,LOCAL)==LOCAL && beast.detail(edge,SEGMENT)==SEGMENT
                && beast.detail(edge.scale(4),LOCAL)==DISTANT, "LOD hysteresis");
        for (int x : new int[]{-60,0,60}) for (int z : new int[]{-80,0,80}) {
            var point = city.add(x,0,z);
            check(beast.enter(beast.projected(point)).orElseThrow().equals(point), "back city seam");
        }
        check(beast.enter(beast.projected(city.add(61,0,0))).isEmpty(),"outside city");
        var field = new RealmTransit.Position(FIELD,new Vec3(0,81,0));
        var destination = new RealmTransit.Position(CITY,city);
        var roster = Map.of(seat,field,ally,field);
        var transit = new RealmTransit(id,roster);
        var pending = transit.reserve(seat,destination,0);
        check(pending!=null && transit.reserve(seat,destination,1)==null, "double reserve");
        var json = MatchProgress.JSON.toJson(transit.snapshot());
        var copy = MatchProgress.JSON.fromJson(json,RealmTransit.Snapshot.class);
        transit = RealmTransit.recover(copy,id,roster,p -> true);
        check(!transit.arrive(pending,p -> true),"orphan request");
        var fresh = transit.reserve(seat,destination,3);
        check(!transit.arrive(pending,p -> true) && transit.arrive(fresh,p -> true)
                && !transit.arrive(fresh,p -> true), "arrive once");
        check(transit.snapshot().seats().get(ally).at().equals(field), "same match, split spaces");
        var fallen = RealmTransit.recover(transit.snapshot(),id,roster,p -> p.space()==FIELD);
        check(fallen.snapshot().seats().get(seat).at().equals(field),"lost floor");
        transit.died(seat,field,80);
        check(transit.reserve(seat,destination,79)==null
                && !transit.arrive(transit.reserve(seat,destination,80),p -> false),"death and unsafe arrival");
        var late = transit.reserve(ally,destination,81);
        transit.freeze(roster,p -> true);
        check(!transit.arrive(late,p -> true) && transit.reserve(seat,destination,82)==null, "evacuation");
        var bridge = new EraBridge();
        bridge.advance(1300);
        check(bridge.reinforce() && !bridge.reinforce() && bridge.advance(1400).phase()==EraBridge.Phase.NOTICE,
                "causal action");
        check(!bridge.advance(1640).walkable() && bridge.advance(1700).phase()==EraBridge.Phase.REBUILD
                && bridge.advance(1800).walkable() && !bridge.advance(5400).walkable()
                && bridge.advance(10).cycle()==3,"one future only");
        var flight = new EraBridge.Flight(id,0);
        try {
            ActionTime.apply(id,seat,"time",.65,60);
            ActionTime.apply(id,ally,"local",.5,45);
            check(flight.pause(1) && !flight.pause(2),"bounded pause");
            for (int i=1;i<=40;i++) check(flight.step(i,12)==0,"frozen");
            check(flight.step(41,12)==.5 && flight.step(41,12)==.5 && flight.step(45,12)==1.15
                    && flight.step(60,12)==2.15,"dominant rate and real expiry");
        } finally {
            ActionTime.remove(id,seat,"time");
            ActionTime.remove(id,ally,"local");
        }
        Myriad.LOGGER.info("[realmfall] city anchors, transit recovery, era causality and flight pause verified");
    }
}
