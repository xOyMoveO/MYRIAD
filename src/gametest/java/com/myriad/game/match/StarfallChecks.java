package com.myriad.game.match;

import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import com.myriad.game.realm.worlds.Starfall;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

final class StarfallChecks {
    private static void check(boolean value,String message) {
        if (!value) throw new AssertionError("Starfall "+message);
    }

    private static void press(Starfall scene, Site site,List<Member> players,int t,int x,int z,String action) {
        var m=players.getFirst();
        m.player().setPos(site.center().add(x,0,z));
        scene.tick(new Frame(site,t-1,players,Set.of()));
        var h=scene.hint(m);
        check(h!=null && h.actionable() && h.key().equals("star."+action),action+" at "+t+" got "+h);
        scene.tick(new Frame(site,t,players,Set.of(m.id())));
    }

    static void run(Site site, List<Member> members) {
        var scene=new Starfall();
        var a=members.getFirst();
        var b=members.stream().filter(p -> p.guardian()!=a.guardian()).findFirst().orElseThrow();
        var pair=List.of(a,b);
        var start=a.feet();
        var other=b.feet();
        var speed=a.player().getDeltaMovement();
        var motion=a.player().syncVelocity;
        try {
            a.player().setPos(site.center().add(-8,0,-4));
            b.player().setPos(site.center().add(8,0,2));
            scene.tick(new Frame(site,0,pair,Set.of()));
            var first=scene.status();
            check(first.size()==Starfall.Size.MEDIUM && first.lock()==600,"first trajectory");
            scene.tick(new Frame(site,586,pair,Set.of()));
            scene.tick(new Frame(site,587,pair,Set.of(a.id(),b.id())));
            for (int t=588;t<600;t++) scene.tick(new Frame(site,t,pair,Set.of()));
            var turned=scene.status();
            check(turned.changes()==1 && turned.version()==2 && !turned.target().equals(first.target())
                    && turned.impact()==899 && turned.lock()==799,"one ordered turn and new 15 s warning");
            scene.tick(new Frame(site,798,pair,Set.of()));
            scene.tick(new Frame(site,799,pair,Set.of(a.id(),b.id())));
            check(scene.status().equals(turned) && !scene.hint(a).actionable(),"immutable final warning");
            a.player().setPos(site.center());
            b.player().setPos(site.center().add(-2,0,0));
            scene.tick(new Frame(site,899,pair,Set.of()));
            scene.tick(new Frame(site,899,pair,Set.of()));
            var p=BlockPos.containing(turned.target());
            check(scene.status().strikes()==1 && site.level().getBlockState(p).isAir()
                    && site.level().getBlockState(p.below()).isCollisionShapeFullBlock(site.level(),p.below()),
                    "one impact and supported pit");
            for (int x=-10;x<=10;x++) for (int z=-1;z<=1;z++) {
                var path=BlockPos.containing(site.center()).offset(x,0,z);
                check(site.level().getBlockState(path).isAir() && site.level().getBlockState(path.above()).isAir()
                        && !site.level().getBlockState(path.below()).isAir(),"aisle obstructed");
            }
            a.player().setPos(turned.target());
            scene.tick(new Frame(site,958,pair,Set.of(a.id())));
            check(scene.status().harvests()==0,"uncool mineral");
            scene.tick(new Frame(site,959,pair,Set.of()));
            scene.tick(new Frame(site,960,pair,Set.of(a.id())));
            check(scene.status().harvests()==1,"cooled mineral");
            b.player().setPos(site.center().add(9,0,0));
            press(scene,site,pair,10201,-8,0,"shield");
            press(scene,site,pair,10210,0,-3,"feed");
            for (int t=10220;t<=10250;t+=5) press(scene,site,pair,t,0,0,"core");
            check(scene.status().beast()==Starfall.Beast.ORBIT,"final orbit");
            press(scene,site,pair,10260,-8,-4,"guide");
            for (int t=10261;t<=10272;t++) scene.tick(new Frame(site,t,pair,Set.of()));
            var finalStar=scene.status();
            check(finalStar.target().equals(site.center()) && finalStar.impact()-10272>=300,"guided main star");
            int end=(int)finalStar.impact();
            scene.tick(new Frame(site,end,pair,Set.of()));
            check(scene.status().beast()==Starfall.Beast.ENGINE && scene.status().winner()==0,"separate engine claim");
            press(scene,site,pair,end+5,0,0,"engine");
            check(a.id().equals(scene.status().holder()),"engine holder");
            press(scene,site,pair,end+10,4,0,"singularity");
            press(scene,site,List.of(b,a),end+15,4,0,"counter");
            check(scene.status().shape()==0 && scene.status().holder()==null,"break without refund");
            a.player().setPos(site.center());
            b.player().setPos(site.center().add(8,0,0));
            scene.close(site);
            check(site.level().getBlockState(p).is(Blocks.CHISELED_QUARTZ_BLOCK),"pit restored");
        } finally {
            a.player().setPos(start);
            b.player().setPos(other);
            a.player().setDeltaMovement(speed);
            a.player().syncVelocity=motion;
            scene.close(site);
        }
    }
}
