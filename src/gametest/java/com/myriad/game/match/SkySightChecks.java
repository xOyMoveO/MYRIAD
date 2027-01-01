package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.realm.RealmTerrain;
import java.util.List;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Survey real collision in both directions. Distance bins are geometry, not a claim that a skill lands. */
final class SkySightChecks {
    private SkySightChecks() {}

    static void survey(ArenaFixtureChecks.Suite suite,List<RealmTerrain.Cell> cells,String map) {
        var level=suite.server.overworld();
        var targets=level.getEntitiesOfClass(DefenseTowerEntity.class,new AABB(-150,72,-100,150,118,100));
        for (var team:Faction.values()) {
            var base=Vec3.atBottomCenterOf(LaneSystem.towerPoint(team,LaneSystem.Lane.MID,1));
            var tower=targets.stream().filter(t->t.position().distanceToSqr(base)<1).findFirst().orElseThrow();
            Vec3 crown=tower.position().add(0,tower.getBbHeight()*.78,0);
            double closest=Double.POSITIVE_INFINITY;
            Vec3 risk=null;
            int shots=0,near=0,mid=0,far=0,reverse=0,deck32=0,deck48=0;
            for (var c:cells) {
                if (c.y()<93 || !level.isEmptyBlock(c.pos().above()) || !level.isEmptyBlock(c.pos().above(2))) continue;
                var feet=Vec3.atBottomCenterOf(c.pos().above());
                for (double elevation:new double[]{1.62,2.87}) {
                    if (elevation>2 && !level.isEmptyBlock(c.pos().above(3))) continue;
                    var eye=feet.add(0,elevation,0);
                    double range=eye.distanceTo(crown);
                    if (range>48) continue;
                    shots++;
                    boolean forward=clear(suite,eye,crown);
                    boolean returning=clear(suite,crown,eye);
                    if (returning) reverse++;
                    if (!forward) continue;
                    if (range<closest) { closest=range; risk=eye; }
                    if (range<=24) near++;
                    if (range<=32) mid++;
                    if (c.y()<=102) {
                        if (range<=32) deck32++;
                        deck48++;
                    }
                    far++;
                }
            }
            Myriad.LOGGER.info("[realmfall-sight] {} {} probes={} visible24={} visible32={} visible48={} reverse48={} deck32={} deck48={} closest={} eye={}",
                    map,team,shots,near,mid,far,reverse,deck32,deck48,closest,risk);
            suite.check(shots>0,"no sight samples "+team);
        }
    }

    private static boolean clear(ArenaFixtureChecks.Suite suite,Vec3 from,Vec3 to) {
        var ray=new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,suite.players.getFirst());
        return suite.server.overworld().clip(ray).getType()==HitResult.Type.MISS;
    }
}
