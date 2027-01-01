package com.myriad.game.match;

import com.myriad.game.realm.worlds.MotherTree;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.worlds.RealmScene.*;

final class MotherTreeChecks {
    private static void check(boolean condition,String name) {
        if (!condition) throw new AssertionError("MotherTree "+name);
    }

    static void run(Site site,List<Member> members) throws Exception {
        var a=members.getFirst();
        var b=members.stream().filter(m -> m.guardian()!=a.guardian()).findFirst().orElseThrow();
        var oldA=a.feet();
        var oldB=b.feet();
        var velA=a.player().getDeltaMovement();
        var velB=b.player().getDeltaMovement();
        var hpA=a.player().getHealth();
        var hpB=b.player().getHealth();
        var ground=a.player().onGround();
        var fall=a.player().fallDistance;
        var syncA=a.player().syncVelocity;
        var syncB=b.player().syncVelocity;
        var scene=new MotherTree();
        var c=site.center();
        var pair=List.of(a,b);
        var left=Set.of(a.id());
        var right=Set.of(b.id());
        var both=Set.of(a.id(),b.id());
        var root=c.add(-5,0,-3);
        var bridge=c.add(0,4,-6);
        try {
            a.player().setPos(root);
            b.player().setPos(root.add(.8,0,0));
            scene.tick(new Frame(site,0,pair,both));
            check(scene.dew(a)==2 && scene.dew(b)==2 && !scene.bridge(),"simultaneous root");
            b.player().setPos(c);
            scene.tick(new Frame(site,10,pair,left));
            check(scene.hint(a).key().equals("tree.direct"),"preview");
            a.player().setPos(c);
            scene.tick(new Frame(site,20,pair,left));
            check(scene.dew(a)==2 && scene.vineStage()==0,"illegal endpoint");
            a.player().setPos(root.add(0,0,-2));
            scene.tick(new Frame(site,30,pair,left));
            check(scene.vineStage()==1 && scene.dew(a)==1,"germination");
            scene.tick(new Frame(site,50,pair,Set.of()));
            check(scene.vineStage()==2,"seedling");
            scene.tick(new Frame(site,110,pair,Set.of()));
            check(scene.vineStage()==3 && !scene.bridge(),"mature");
            b.player().setPos(bridge.add(0,-1,0));
            scene.tick(new Frame(site,190,pair,Set.of()));
            check(scene.vineStage()==4 && !scene.bridge(),"blocked growth");
            b.player().setPos(c);
            scene.tick(new Frame(site,200,pair,Set.of()));
            check(scene.bridge(),"bridge open");
            for (int x=-7;x<=7;x++) {
                var foot=bridge.add(x,0,0);
                check(!site.level().isEmptyBlock(BlockPos.containing(foot).below()) && site.level()
                        .noCollision(a.player(),a.player().getBoundingBox().move(foot.subtract(a.feet()))),"span "+x);
            }
            a.player().setPos(bridge);
            b.player().setPos(root);
            scene.tick(new Frame(site,210,pair,right));
            scene.tick(new Frame(site,270,pair,Set.of()));
            check(scene.bridge(),"occupied span protected");
            a.player().setPos(c);
            scene.tick(new Frame(site,330,pair,Set.of()));
            check(!scene.bridge() && site.level().isEmptyBlock(BlockPos.containing(bridge).below()),"wither");
            a.player().setPos(c.add(-8,0,-9));
            scene.tick(new Frame(site,3010,pair,left));
            check(scene.seated(a.id()),"stag");
            scene.tick(new Frame(site,3011,List.of(b),Set.of()));
            check(!scene.seated(a.id()),"bond cleared");
            a.player().setPos(c.add(0,0,4));
            a.player().setDeltaMovement(Vec3.ZERO);
            scene.tick(new Frame(site,5410,pair,left));
            check(scene.seated(a.id()) && scene.hint(a).key().equals("tree.swap"),"grab");
            var old=scene.hint(a).point();
            scene.tick(new Frame(site,5420,pair,left));
            check(!scene.hint(a).point().equals(old) && a.player().getDeltaMovement().y>0,"handoff");
            scene.tick(new Frame(site,5421,List.of(new Member(a.player(),a.guardian(),false,true),b),Set.of()));
            check(!scene.seated(a.id()),"control dismount");
            a.player().setPos(c.add(-7,0,-6));
            scene.tick(new Frame(site,5450,pair,left));
            check(a.feet().y==c.y+4,"middle lift");
            scene.tick(new Frame(site,5460,pair,left));
            check(a.feet().y==c.y+10,"canopy");
            scene.tick(new Frame(site,5470,pair,left));
            check(a.feet().y==c.y,"ground return");

            a.player().setPos(c.add(-3,0,0));
            b.player().setPos(c.add(3,0,0));
            scene.tick(new Frame(site,10200,pair,both));
            check(scene.dew(b)==1,"offering cost");
            scene.tick(new Frame(site,10210,pair,left));
            scene.tick(new Frame(site,10220,pair,left));
            for (int i=0;i<3;i++) {
                b.player().setPos(c.add(4*(i-1),10,-6));
                scene.tick(new Frame(site,10230+10*i,pair,right));
            }
            b.player().setPos(c.add(7,10,-6));
            a.player().setPos(c.add(0,10,-6));
            for (int t=10260;t<=10300;t+=10) scene.tick(new Frame(site,t,pair,left));
            a.player().setPos(c.add(-.6,0,0));
            b.player().setPos(c.add(.6,0,0));
            scene.tick(new Frame(site,10360,pair,both));
            check(scene.hint(a).key().equals("tree.confirming") && scene.hint(b).key().equals("tree.confirming"),
                    "both costs met");
            scene.tick(new Frame(site,10420,pair,Set.of()));
            check(scene.result()==null,"simultaneous confirmations");
            var winner=site.cherry()?b:a;
            var rival=site.cherry()?a:b;
            var press=Set.of(winner.id());
            scene.tick(new Frame(site,10430,pair,press));
            scene.tick(new Frame(site,10490,pair,Set.of()));
            check(scene.result()==(site.cherry()?MotherTree.Path.RESONANCE:MotherTree.Path.CONQUEST)
                    && winner.id().equals(scene.carrier()),"sole award");
            scene.tick(new Frame(site,10500,pair,press));
            check(!scene.active() && scene.hint(rival).remaining()==80,"field warning");
            scene.tick(new Frame(site,10580,pair,Set.of()));
            check(scene.active(),"domain");
            for (int i=0;i<3;i++) {
                rival.player().setPos(scene.hint(rival).point());
                scene.tick(new Frame(site,10590+i*10,pair,Set.of(rival.id())));
            }
            check(!scene.active() && scene.carrier()==null,"counter");
        } finally {
            scene.close(site);
            a.player().setPos(oldA);
            b.player().setPos(oldB);
            a.player().setDeltaMovement(velA);
            b.player().setDeltaMovement(velB);
            a.player().setOnGround(ground);
            a.player().fallDistance=fall;
            a.player().setHealth(hpA);
            b.player().setHealth(hpB);
            a.player().syncVelocity=syncA;
            b.player().syncVelocity=syncB;
        }
        check(scene.hint(a)==null && !scene.seated(a.id()),"cleanup");
    }
}
