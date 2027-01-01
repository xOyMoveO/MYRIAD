package com.myriad.game.match;

import com.myriad.game.realm.worlds.WhaleSea;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.worlds.RealmScene.*;

final class WhaleSeaChecks {
    private static void check(boolean test, String what) {
        if (!test) throw new AssertionError("WhaleSea " + what);
    }

    static void run(Site site,List<Member> members) throws Exception {
        var a=members.getFirst();
        var b=members.stream().filter(m -> a.guardian()!=m.guardian()).findFirst().orElseThrow();
        var originalA=a.feet();
        var originalB=b.feet();
        var velocityA=a.player().getDeltaMovement();
        var velocityB=b.player().getDeltaMovement();
        var health=a.player().getHealth();
        int air=a.player().getAirSupply();
        var fall=a.player().fallDistance;
        var ground=a.player().onGround();
        var syncA=a.player().syncVelocity;
        var syncB=b.player().syncVelocity;
        var scene=new WhaleSea();
        var pair=List.of(a,b);
        var tap=Set.of(a.id());
        var c=site.center();
        int side=site.cherry()?1:-1;
        var root=c.add(0,0,3*side);
        var spine=c.add(0,2,6*side);
        var rib=BlockPos.containing(c.add(0,0,4*side));
        try {
            a.player().setPos(root);
            b.player().setPos(c.add(6,0,0));
            scene.tick(new Frame(site,0,pair,Set.of()));
            var gap = BlockPos.containing(spine);
            check(site.level().isEmptyBlock(gap) && !com.myriad.game.realm.RealmTerrain.supports(site.level(),gap),
                    "hidden bridge rejects landing");
            com.myriad.game.realm.RealmTerrain.retractable(site.level(), java.util.UUID.randomUUID())
                    .set(gap, Blocks.QUARTZ_PILLAR.defaultBlockState());
            check(site.level().isEmptyBlock(gap),"foreign actor cannot restore hidden bridge");
            for (int t=10;t<=60;t+=10) scene.tick(new Frame(site,t,pair,tap));
            check(scene.hint(a).remaining()==60,"full warning");
            b.player().setPos(spine);
            scene.tick(new Frame(site,120,pair,Set.of()));
            check(site.level().getBlockState(rib).is(Blocks.QUARTZ_PILLAR),"occupied delay");
            b.player().setPos(c.add(6,0,0));
            scene.tick(new Frame(site,180,pair,Set.of()));
            check(site.level().isEmptyBlock(rib),"open sight line");
            check(com.myriad.game.realm.RealmTerrain.supports(site.level(),gap),
                    "landing returns when the authorized bridge reappears");
            for (int x=-7;x<=7;x++) {
                var feet=spine.add(x,1,0);
                check(site.level().getBlockState(BlockPos.containing(feet).below()).is(Blocks.QUARTZ_PILLAR)
                        && site.level().noCollision(a.player(),a.player().getBoundingBox().move(feet.subtract(a.feet()))),
                        "bridge headroom "+x);
            }
            int launch=site.strong()?650:1150;
            a.player().setPos(c.add(-8,1,-6*side));
            a.player().setDeltaMovement(Vec3.ZERO);
            scene.tick(new Frame(site,launch,pair,tap));
            check(scene.riding(a),"ride");
            double start=a.feet().x;
            scene.tick(new Frame(site,launch+1,pair,Set.of()));
            check(scene.riding(a) && a.feet().x>start,"carriage");
            scene.tick(new Frame(site,launch+2,List.of(b),Set.of()));
            check(!scene.riding(a),"dismount on disconnect");

            var trench=c.add(3,0,5*side);
            a.player().setPos(trench);
            scene.tick(new Frame(site,5400,pair,Set.of()));
            check(scene.level(trench)==1,"ebb");
            a.player().setAirSupply(20);
            for (int t=5900;t<=6300;t++) scene.tick(new Frame(site,t,pair,Set.of()));
            check(scene.level(trench)>=6 && scene.pressure(a.id())==401
                    && a.player().getAirSupply()==a.player().getMaxAirSupply(),"pressure and air");
            scene.tick(new Frame(site,6301,List.of(b),Set.of()));
            a.player().setPos(c.add(0,0,9*side));
            scene.tick(new Frame(site,6302,pair,Set.of()));
            check(scene.pressure(a.id())==393,"vent");
            a.player().setPos(c);
            scene.tick(new Frame(site,10200,pair,Set.of()));
            for (int t=10210;t<=10230;t+=10) {
                a.player().setPos(scene.hint(a).point());
                scene.tick(new Frame(site,t,pair,tap));
            }
            check(scene.hunt()==WhaleSea.Hunt.TRENCH && !scene.hint(a).actionable(),"bite window");
            for (int t=10280;t<=10330;t+=10) {
                a.player().setPos(scene.hint(a).point());
                scene.tick(new Frame(site,t,pair,tap));
            }
            check(scene.hunt()==WhaleSea.Hunt.HEART && scene.carrier()==null,"no last-hit award");
            a.player().setPos(c.add(-.5,0,0));
            b.player().setPos(c.add(.5,0,0));
            scene.tick(new Frame(site,10340,pair,Set.of(a.id(),b.id())));
            scene.tick(new Frame(site,10380,pair,Set.of()));
            check(scene.carrier()==null,"contested");
            scene.tick(new Frame(site,10390,pair,tap));
            scene.tick(new Frame(site,10430,pair,Set.of()));
            check(a.id().equals(scene.carrier()),"sole claim");
            scene.tick(new Frame(site,10431,pair,tap));
            check(scene.carrier()==null && scene.hint(b).remaining()==80,"wave warning");
            scene.tick(new Frame(site,10511,pair,Set.of()));
            check(scene.level(c)==4,"flood");
            scene.tick(new Frame(site,10811,pair,Set.of()));
            check(scene.level(c)==0,"dry exit");
        } finally {
            scene.close(site);
            a.player().setPos(originalA);
            b.player().setPos(originalB);
            a.player().setDeltaMovement(velocityA);
            b.player().setDeltaMovement(velocityB);
            a.player().setAirSupply(air);
            a.player().setHealth(health);
            a.player().fallDistance=fall;
            a.player().setOnGround(ground);
            a.player().syncVelocity=syncA;
            b.player().syncVelocity=syncB;
        }
        check(scene.hint(a)==null && scene.pressure(a.id())==0,"closed");
    }
}
