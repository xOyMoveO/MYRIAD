package com.myriad.game.match;

import com.myriad.game.balance.DamageGrowthChecks;
import com.myriad.game.realm.worlds.WhaleSea;
import com.myriad.game.realm.TideBasin;
import net.minecraft.world.entity.player.Input;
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
        var hp=b.player().getHealth();
        var immunity=b.player().damageCooldownTime;
        var hurt=b.player().hurtTime;
        var oldAir=b.player().getAirSupply();
        var yaw=a.player().getYRot();
        var pitch=a.player().getXRot();
        var keys=a.player().getLastClientInput();
        boolean sneak=a.player().isShiftKeyDown();
        var scene=new WhaleSea();
        var queued=site.level().getFluidTicks().count();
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
            check(scene.level(trench)==1 && scene.water(a.player()).phase()==TideBasin.Phase.LOW
                    && scene.level(c.add(0,0,11*side))==0,"ebb and dry perimeter");
            scene.tick(new Frame(site,5700,pair,Set.of()));
            check(scene.water(a.player()).phase()==TideBasin.Phase.RISING && scene.level(trench)>1,"rising");
            a.player().setAirSupply(20);
            for (int t=5900;t<=6300;t++) scene.tick(new Frame(site,t,pair,Set.of()));
            check(scene.level(trench)>=6 && scene.pressure(a.id())==401
                    && a.player().getAirSupply()==a.player().getMaxAirSupply(),"pressure and air");
            check(scene.water(a.player()).depth()>=60 && scene.water(a.player()).pressure()==401
                    && scene.water(b.player()).pressure()==0 && scene.hint(a).remaining()==0,"personal pressure only");
            scene.tick(new Frame(site,6301,List.of(b),Set.of()));
            a.player().setPos(c.add(0,0,9*side));
            scene.tick(new Frame(site,6302,pair,Set.of()));
            check(scene.pressure(a.id())==393,"vent");
            var hero=a.player();
            var foe=b.player();
            hero.setPos(trench);
            foe.setPos(trench.add(2,0,0));
            hero.setYRot(-90);
            hero.setXRot(0);
            hero.setShiftKeyDown(false);
            hero.setLastClientInput(new Input(false,false,false,false,true,false,false));
            scene.tick(new Frame(site,6303,pair,Set.of()));
            check(hero.getDeltaMovement().y>0 && scene.water(foe).pressure()==1,"submerged jump");
            hero.setShiftKeyDown(true);
            hero.setLastClientInput(new Input(false,false,false,false,false,true,false));
            scene.tick(new Frame(site,6304,pair,Set.of()));
            check(hero.getDeltaMovement().y<0,"dive");
            hero.setShiftKeyDown(false);
            hero.setLastClientInput(Input.EMPTY);
            scene.tick(new Frame(site,6305,pair,Set.of()));
            check(hero.getDeltaMovement().equals(Vec3.ZERO) && scene.water(hero).phase()==TideBasin.Phase.HIGH
                    && scene.water(foe).depth()>0 && hero.hasLineOfSight(foe),"hover and clear melee path");
            foe.damageCooldownTime=0;
            var before=foe.getHealth();
            DamageGrowthChecks.swing(hero,foe);
            check(foe.isAlive() && foe.getHealth()<before,"real submerged melee "+before+" -> "+foe.getHealth());
            var hit=before-foe.getHealth();
            int prior=scene.pressure(a.id());
            for (int i=6306;i<6350;i++) scene.tick(new Frame(site,i,List.of(b),Set.of()));
            check(scene.pressure(a.id())==prior,"offline pressure held");
            scene.tick(new Frame(site,6350,pair,Set.of()));
            check(scene.pressure(a.id())==prior+1,"no retroactive exposure");
            hero.setPos(c);
            foe.setPos(c.add(2,0,0));
            scene.tick(new Frame(site,6800,pair,Set.of()));
            check(scene.water(hero).phase()==TideBasin.Phase.FALLING && scene.water(hero).depth()==0,"dry corridor");
            scene.tick(new Frame(site,7100,pair,Set.of()));
            check(scene.water(hero).phase()==TideBasin.Phase.SLACK && scene.level(trench)==1,"slack");
            com.myriad.Myriad.LOGGER.info("[realm-tide] cherry={} strong={} real submerged melee loss={} held pressure={}",
                    site.cherry(),site.strong(),hit,prior);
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
            a.player().setLastClientInput(keys);
            a.player().setShiftKeyDown(sneak);
            a.player().setYRot(yaw);
            a.player().setXRot(pitch);
            b.player().setHealth(hp);
            b.player().setAirSupply(oldAir);
            b.player().damageCooldownTime=immunity;
            b.player().hurtTime=hurt;
            a.player().setAirSupply(air);
            a.player().setHealth(health);
            a.player().fallDistance=fall;
            a.player().setOnGround(ground);
            a.player().syncVelocity=syncA;
            b.player().syncVelocity=syncB;
        }
        check(scene.hint(a)==null && scene.pressure(a.id())==0 && scene.water(a.player())==null,"closed");
        check(site.level().getFluidTicks().count()==queued,"new fluid ticks");
        for (var pos:BlockPos.betweenClosed(BlockPos.containing(c).offset(-11,0,-11),
                BlockPos.containing(c).offset(11,15,11)))
            check(site.level().getFluidState(pos).isEmpty(),"fluid residue");
    }
}
