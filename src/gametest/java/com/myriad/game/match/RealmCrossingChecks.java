package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.Worldbearer;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.TrialGround;
import com.myriad.game.realm.worlds.WorldbearerCrossing;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.Worldbearer.CROSSING;
import static com.myriad.game.realm.worlds.WorldbearerCrossing.Phase.*;

final class RealmCrossingChecks {
    static void run(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        var level=s.server.overworld();
        var site=TrialGround.site(level,UUID.randomUUID(),cherry,false,562);
        var strip=new WorldbearerStrip(s.world,site);
        var scene=new WorldbearerCrossing(site);
        strip.install();
        try {
            // Endpoints can both be clear even though a sweep crosses the entire foot.
            var probe=new AABB(190,42,272,190.6,43.8,272.6);
            s.check(!WorldbearerCrossing.clears(probe,new Vec3(-140,0,0),0,1),"through-pad sweep");
            var edge=new AABB(182,58,272,182.6,59.8,272.6);
            s.check(!WorldbearerCrossing.clears(edge,Vec3.ZERO,0,1)
                    && WorldbearerCrossing.clears(edge,new Vec3(0,Worldbearer.lift(1),0),0,1),"moving contact");
            var a=s.player(10);
            var b=s.player(11);
            a.setNoGravity(false);
            b.setNoGravity(false);
            var one=new Member(a,true,true,false);
            var two=new Member(b,false,true,false);
            var both=List.of(one,two);
            for (var m:both) {
                var p=m.player();
                p.setPos(WorldbearerCrossing.start(m.guardian()));
                p.setDeltaMovement(Vec3.ZERO);
            }
            long tick=0;
            scene.tick(new Frame(site,tick,both,Set.of(a.getUUID(),b.getUUID())));
            s.check(scene.phase(a.getUUID())==APPROACH && !scene.hint(one).actionable(),"remote grab");
            int[] levels=new int[3];
            for (int i=1;i<=264;i++) {
                for (var m:both) {
                    var p=m.player();
                    p.move(net.minecraft.world.entity.MoverType.SELF,new Vec3(-.9,0,0));
                    s.check(level.noCollision(p,p.getBoundingBox().deflate(.0001)),"approach collision");
                }
                scene.tick(new Frame(site,++tick,both,Set.of()));
                levels[scene.beast(a).detail().ordinal()]++;
            }
            for (int n:levels) s.check(n>0,"skipped detail");
            s.check(Math.abs(a.getX()-184.3)<.01 && scene.hint(one).actionable() && scene.hint(two).actionable(),"foot stop "+a.position());
            scene.tick(new Frame(site,++tick,both,Set.of(a.getUUID(),b.getUUID())));
            s.check(scene.phase(one.id())==CLIMB && scene.phase(two.id())==CLIMB,"both teams attached");
            var first=a.position();
            scene.tick(new Frame(site,tick,both,Set.of(one.id())));
            s.check(a.position().equals(first),"duplicate advancement");
            scene.tick(new Frame(site,++tick,List.of(one,new Member(b,false,true,true)),Set.of()));
            s.check(scene.phase(two.id())==null && !b.isNoGravity() && b.getY()==42,"interrupted exit");
            int supported=0,travel=0;
            double min=Double.POSITIVE_INFINITY,max=0,largest=0;
            while (scene.phase(one.id())!=CITY && travel++<1200) {
                var prev=a.position();
                // Embedded seats have no live client chunk tickets. Load each possible
                // single-axis neighbour separately, including at a double chunk boundary.
                level.getChunkAt(a.blockPosition());
                level.getChunkAt(BlockPos.containing(prev.add(-1,0,0)));
                level.getChunkAt(BlockPos.containing(prev.add(1,0,0)));
                level.getChunkAt(BlockPos.containing(prev.add(0,0,1)));
                boolean ascend=supported==85;
                scene.tick(new Frame(site,++tick,both,ascend?Set.of(one.id()):Set.of()));
                s.check(scene.phase(one.id())!=null,"detached at "+tick+" "+prev);
                largest=Math.max(largest,prev.distanceTo(a.position()));
                s.check(largest<=1 && !CROSSING.forefoot(tick).intersects(a.getBoundingBox().deflate(.0001)),
                        "contact drift "+tick+" "+a.position());
                if (scene.phase(one.id())==TOE) {
                    s.check(Math.abs(a.getY()-CROSSING.forefoot(tick).maxY)<1e-5,"sole separation");
                    min=Math.min(min,a.getY());
                    max=Math.max(max,a.getY());
                    supported++;
                }
            }
            s.check(scene.phase(one.id())==CITY && supported==85 && max-min>3.99 && !a.isNoGravity()
                    && CROSSING.enter(a.position()).filter(a.position()::equals).isPresent(),"city seam "+a.position());
            b.setPos(new Vec3(184.5,42,WorldbearerCrossing.start(false).z));
            scene.tick(new Frame(site,++tick,both,Set.of(two.id())));
            s.check(scene.phase(two.id())==CLIMB,"reattach after interruption");
            scene.disconnect(b);
            s.check(!b.isNoGravity() && b.getY()==42 && scene.beast(b)==null,"disconnect before save");
            // A late tick must not jump a rider over the missed section of the leg.
            b.setPos(new Vec3(184.5,42,WorldbearerCrossing.start(false).z));
            scene.tick(new Frame(site,++tick,both,Set.of(two.id())));
            s.check(scene.phase(two.id())==CLIMB,"second contact");
            tick+=10;
            scene.tick(new Frame(site,tick,both,Set.of(two.id())));
            s.check(scene.phase(two.id())==null && !b.isNoGravity() && b.getY()==42,"skip returns safely");
            s.check(scene.phase(one.id())==CITY && a.getY()==266,"peer recovery did not move the city");
            Myriad.LOGGER.info("[realmfall-crossing] map={} levels={} steps={} toeSamples={} rise={} maxStep={} city={} cells={} chunks={}",
                    cherry?"cherry":"cloudforge",java.util.Arrays.toString(levels),travel,supported,max-min,largest,
                    a.position(),strip.size(),strip.chunks());
        } finally {
            scene.close(site);
            s.removePlayers();
            strip.restore();
            s.check(s.server.saveEverything(true,true,true),"save crossing");
            strip.releaseAfterSave();
        }
    }
}
