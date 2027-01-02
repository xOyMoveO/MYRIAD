package com.myriad.game.match;

import com.myriad.game.lane.LaneSystem.Kind;
import com.myriad.game.realm.worlds.ForgeRail;
import com.myriad.game.realm.worlds.MachineCity;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.List;
import java.util.Set;
import net.minecraft.world.phys.Vec3;

final class MachineCityChecks {
    private MachineCityChecks() {}

    private record State(Member m, Vec3 feet, Vec3 motion, double fall, boolean ground, boolean sync) {
        State(Member m) {
            this(m,m.feet(),m.player().getDeltaMovement(),m.player().fallDistance,
                    m.player().onGround(),m.player().syncVelocity);
        }

        void restore() {
            m.player().setPos(feet);
            m.player().setDeltaMovement(motion);
            m.player().fallDistance=fall;
            m.player().setOnGround(ground);
            m.player().syncVelocity=sync;
        }
    }

    static void run(Site site, List<Member> members) {
        var guardian=members.stream().filter(Member::guardian).findFirst().orElseThrow();
        var rival=members.stream().filter(m -> !m.guardian()).findFirst().orElseThrow();
        var before=List.of(new State(guardian),new State(rival));
        var both=List.of(guardian,rival);
        var city=new MachineCity();
        var c=site.center();
        var driver=c.add(-4.76,0,0);
        try {
            for (int i=1;i<=12;i++) {
                for (var first : List.of(Kind.SIEGE, Kind.MELEE)) {
                    var roster=List.of(first,Kind.MELEE,Kind.RANGED,Kind.MAGIC);
                    var wave=ForgeRail.route(roster,i,true,0);
                    check(wave.middle().size()+wave.branch().size()==roster.size()
                            && wave.branch().stream().allMatch(k -> k==Kind.MELEE)
                            && (first!=Kind.SIEGE || wave.middle().contains(Kind.SIEGE)),"roster "+i);
                    check(wave.side()==(i<3 || i%2==0 ? 0 : i%4==3 ? -1 : 1),"routing "+i);
                }
            }
            check(ForgeRail.route(List.of(Kind.MELEE),3,true,1).side()==1,"manual diversion");
            guardian.player().setPos(driver);
            rival.player().setPos(driver.add(0,0,.95));
            city.tick(new Frame(site,0,both,Set.of()));
            city.tick(new Frame(site,1,both,Set.of(guardian.id(),rival.id())));
            check(!city.seated(guardian.id()) && !city.seated(rival.id()),"contested helm");
            rival.player().setPos(c.add(8,0,-7));
            city.tick(new Frame(site,2,both,Set.of(guardian.id())));
            check(city.seated(guardian.id()),"board");
            city.tick(new Frame(site,3,List.of(rival),Set.of()));
            check(!city.seated(guardian.id()),"disconnect");
            city.tick(new Frame(site,14,both,Set.of()));
            city.tick(new Frame(site,15,both,Set.of(guardian.id())));
            check(city.seated(guardian.id()),"rejoin on fresh request");
            for (int tick=96; tick<=160;tick++) {
                city.tick(new Frame(site,tick,both,Set.of()));
                check(guardian.feet().distanceToSqr(city.engine().add(1.24,0,0))<1e-5,"carriage "+tick);
                check(!site.level().noBlockCollision(null,guardian.player().getBoundingBox().move(0,-.02,0),true),
                        "rail contact "+tick);
            }
            check(city.engine().z<c.z-2,"branch motion");
            rival.player().setPos(c.add(0,0,-7));
            city.tick(new Frame(site,161,both,Set.of()));
            city.tick(new Frame(site,162,both,Set.of(rival.id())));
            check(city.hint(guardian).key().equals("machine.eject"),"warning");
            city.tick(new Frame(site,221,both,Set.of()));
            check(city.seated(guardian.id()),"escape window");
            city.tick(new Frame(site,222,both,Set.of()));
            check(!city.seated(guardian.id()) && guardian.feet().distanceToSqr(city.engine())>4,"eject");
            rival.player().setPos(city.engine());
            city.tick(new Frame(site,223,both,Set.of()));
            int stock=city.stock(false);
            city.tick(new Frame(site,224,both,Set.of(rival.id())));
            city.tick(new Frame(site,225,both,Set.of(rival.id())));
            check(city.stock(false)==stock+20,"single salvage");
            rival.player().setPos(c.add(9,0,4));
            int time=10200;
            for (var target:List.of(c.add(-3,0,-7),c.add(0,0,-9),c.add(3,0,-7),c.add(3,0,-7),c.add(0,0,-7))) {
                guardian.player().setPos(target);
                city.tick(new Frame(site,time,both,Set.of()));
                city.tick(new Frame(site,time+1,both,Set.of(guardian.id())));
                time+=20;
            }
            rival.player().setPos(c.add(1,0,-7));
            city.tick(new Frame(site,time,both,Set.of()));
            check(city.hint(guardian).key().equals("machine.contest") && city.protocol()==0,"deny core");
            rival.player().setPos(c.add(9,0,4));
            city.tick(new Frame(site,time+1,both,Set.of()));
            city.tick(new Frame(site,time+2,both,Set.of(guardian.id())));
            city.tick(new Frame(site,time+42,both,Set.of()));
            check(city.protocol()==1,"sole protocol");
        } finally {
            city.close(site);
            before.forEach(State::restore);
        }
        check(city.hint(guardian)==null && !city.seated(guardian.id()),"release");
    }

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError("Machine City: "+label);
    }
}
