package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.RealmFrame;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.TerrainPatch;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

final class RealmSpaceChecks {
    private RealmSpaceChecks() {}

    static void gates() {
        var first = new RealmGate.Mouth(Vec3.ZERO, new RealmFrame(Direction.UP,Direction.SOUTH),2,2);
        var exit = new RealmGate.Mouth(new Vec3(8,2,6), new RealmFrame(Direction.UP,Direction.EAST),2,2);
        var pair = new RealmGate(11,first,exit);
        var back = new RealmGate(11,exit,first);
        var motion = new Vec3(.2,.5,-.8);
        if (back.rotate(pair.rotate(motion)).distanceToSqr(motion)>1e-12) throw new AssertionError("momentum");
        var observer = new UUID(427,4);
        var ray = new RealmGate.Flight(new Vec3(1,.25,5),new Vec3(0,0,-1),17,0);
        var ticket = new RealmGate.Permission(observer,11,90,true);
        var crossed = pair.preview(observer,ticket,89,ray,10,p -> true).orElseThrow();
        if (crossed.start().distanceToSqr(new Vec3(8,2.25,7))>1e-12
                || crossed.direction().x!=1 || crossed.remaining()!=12 || crossed.crossings()!=1)
            throw new AssertionError("gate position, direction or budget " + crossed);
        if (pair.preview(observer,ticket,90,ray,10,p -> true).isPresent()
                || pair.preview(new UUID(427,5),ticket,89,ray,10,p -> true).isPresent()
                || new RealmGate(12,first,exit).preview(observer,ticket,89,ray,10,p -> true).isPresent()
                || pair.preview(observer,new RealmGate.Permission(observer,11,90,false),89,ray,10,p -> true).isPresent()
                || pair.through(ray,0,4,p -> true).isPresent() || pair.through(ray,0,10,p -> false).isPresent()
                || pair.through(ray,1.1,10,p -> true).isPresent()) throw new AssertionError("invalid visibility");
        var second = new RealmGate(11,new RealmGate.Mouth(new Vec3(12,2,7),
                new RealmFrame(Direction.UP,Direction.WEST),2,2),first);
        var twice = second.through(crossed,0,6,p -> true).orElseThrow();
        if (twice.remaining()!=8 || twice.crossings()!=2
                || pair.through(new RealmGate.Flight(ray.start(),ray.direction(),8,2),0,6,p -> true).isPresent())
            throw new AssertionError("recursive range");
        Myriad.LOGGER.info("[realmfall] portal coordinates, visibility expiry, occlusion and 17 -> 12 -> 8 verified");
    }

    static void gravity(ArenaFixtureChecks.Suite s) throws Exception {
        var level = s.server.overworld();
        var tile = new RealmTerrain.Cell(-25,118,-30,RealmTerrain.Tile.MARBLE);
        var rig = new RealmTerrain(s.world.resolve("gravity.json"),level,new UUID(427,6),
                SkyApproach.CF1,List.of(tile),tile.pos()::equals);
        s.check(rig.install()==TerrainPatch.Result.APPLIED,"six-axis cube");
        int poses=0;
        try {
            for (var up : Direction.values()) for (var forward : Direction.values()) {
                if (up.getAxis()==forward.getAxis()) continue;
                var frame = new RealmFrame(up,forward);
                var feet = Vec3.atCenterOf(tile.pos()).add(up.getUnitVec3().scale(.5));
                var box = frame.box(feet,.6,1.8);
                var fall = new Vec3(0,-.3,0);
                var step = new Vec3(.05,0,.15);
                s.check(box.contains(frame.eye(feet,1.62)), "eye "+frame);
                s.check(frame.sweep(level,box,fall).lengthSqr()<1e-10,"support "+frame);
                s.check(frame.sweep(level,box,step).distanceToSqr(step)<1e-10,"walk "+frame);
                var airborne = box.move(frame.world(new Vec3(0,.2,0)));
                s.check(Math.abs(frame.sweep(level,airborne,fall).y+.2)<1e-6,"land "+frame);
                poses++;
            }
            s.check(poses==24,"six axes");
        } finally {
            s.check(rig.restore()==TerrainPatch.Result.CLEAN,"remove six-axis cube");
        }
        Myriad.LOGGER.info("[realmfall] 24 oriented body boxes: support, tangent, landing and eyes verified");
    }
}
