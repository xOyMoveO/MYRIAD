package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyEncounter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

final class SkyEncounterChecks {
    private SkyEncounterChecks() {}
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void run() {
        for (var cherry:new boolean[]{false,true}) {
            var map = layout(cherry);
            for (var site : Site.values()) {
                for (var well : SkyAccess.TEMPLE.wells(cherry)) {
                    check(map.site(site).distanceToSqr(well.foot()) >= 36.0,
                            "fortress site overlaps ascent well cherry=" + cherry + " site=" + site);
                }
            }
            for (int size=1;size<=3;size++) for (var side:Faction.values())
                for (var site:Site.values()) run(size,side,cherry,site);
        }
        Myriad.LOGGER.info("[realmfall-city] 36 map/seat/side/site scenarios: anchors, Warden, contested core, "
                +"transfer, warning, three beams, counter, seventh court and restoration");
    }

    private static void run(int size,Faction side,boolean cherry,Site site) {
        UUID match=new UUID(427,size);
        List<Seat> roster=new ArrayList<>();
        for (var team : Faction.values()) for (int i=0;i<size;i++) roster.add(new Seat(new UUID(team.ordinal(),i),team));
        var a = new UUID(side.ordinal(),0);
        var b = new UUID(1-side.ordinal(),0);
        var ally = new UUID(side.ordinal(),1);
        var encounter = new SkyEncounter(match,roster,cherry);
        var map=layout(cherry);
        long now = AWAKEN-1;
        long serial = 0;
        Vec3 center = map.center();
        var ready = new Actor(center,true,false,true);
        var contested=Map.of(a,ready,b,ready);
        encounter.step(now,contested);
        check(!encounter.hit(a,0,3),"sealed");
        for (int i=0;i<4;i++) {
            var point=map.stones().get(i);
            var who=i%2==0 ? a : b;
            encounter.step(++now,Map.of(who,new Actor(point,true,false,true)));
            check(encounter.activate(who,++serial,i) && !encounter.activate(who,++serial,i),"unique stone");
            check(encounter.snapshot().opened()==(i>=2),"third stone");
        }
        check(!encounter.restart(a,++serial),"boss required");
        var anchors=map.anchors();
        if (cherry) check(center.distanceToSqr(CENTER)>400,"separate altar coordinates");
        for (int i=0;i<3;i++) {
            encounter.step(++now,Map.of(a,new Actor(anchors.get(i),true,false,false)));
            for (int j=0;j<size;j++)
                check(encounter.hit(a,++serial,i) && !encounter.hit(a,serial,i),"unique anchor hit");
        }
        var snap=encounter.snapshot();
        encounter=SkyEncounter.resume(MatchProgress.JSON.fromJson(MatchProgress.JSON.toJson(snap),Snapshot.class),match,roster);
        check(encounter.snapshot().equals(snap) && encounter.snapshot().cherry()==cherry,"phase recovery");
        for (var attack : Attack.values()) {
            var preview=encounter.strike();
            check(preview.attack()==attack && !preview.active(),"attack preview");
            encounter.step(now+=60,contested);
            var strike=encounter.strike();
            check(strike.active() && strike.impact()==preview.impact()
                    && strike.covers(center.add(0,0,4)) && !strike.covers(center.add(0,0,10)),"strike");
            encounter.step(now+=60,contested);
        }
        for (int i=0;i<8*size;i++) check(encounter.hit(a,++serial,3),"warden");
        for (int i=0;i<61;i++) encounter.step(++now,contested);
        check(encounter.snapshot().phase()==Phase.CORE && encounter.snapshot().owner()==null,"no last-hit award");
        for (int i=0;i<59;i++) encounter.step(++now,Map.of(a,ready));
        encounter.step(++now,Map.of(a,new Actor(center,true,true,true)));
        check(encounter.snapshot().progress()==0,"interrupt");
        for (int i=0;i<60;i++) encounter.step(++now,Map.of(a,ready));
        var held=encounter.snapshot();
        check(a.equals(held.owner()) && held.team()==side && held.until()==now+1800,"one claimant");
        encounter.step(++now,Map.of());
        check(encounter.snapshot().owner()==null && encounter.snapshot().until()==held.until(),"preserve deadline");
        encounter.step(++now,Map.of(a,ready,ally,ready));
        check(encounter.restart(a,++serial) && !encounter.restart(a,++serial),"one restoration");
        if (size>1) {
            check(encounter.transfer(a,++serial,ally) && !encounter.transfer(a,serial,ally),"transfer once");
            encounter.step(++now,Map.of(a,ready));
            check(a.equals(encounter.snapshot().owner()),"holder lost");
        }
        check(!encounter.deploy(a,++serial,site),"cannot deploy remotely");
        var ground=new Actor(map.site(site),true,false,true);
        var defenders=Map.of(b,ground,a,ground);
        encounter.step(++now,defenders);
        check(encounter.deploy(a,++serial,site) && !encounter.deploy(a,serial,site),"deploy once");
        encounter.step(now+=79,defenders);
        check(encounter.snapshot().phase()==Phase.WARNING,"full warning");
        int beams=0;
        for (int i=0;i<=201;i++) {
            encounter.step(++now,defenders);
            if (encounter.beam()!=0) {
                check(encounter.beam()==++beams,"beam order");
                check(!encounter.counter(a,++serial),"friendly core damage");
                encounter=SkyEncounter.resume(encounter.snapshot(),match,roster);
            }
        }
        check(beams==3,"three beams");
        var expiry=SkyEncounter.resume(encounter.snapshot(),match,roster);
        expiry.step(expiry.snapshot().until(),defenders);
        check(expiry.snapshot().phase()==Phase.SPENT && expiry.beam()==0,"expire through jump");
        for (int i=0;i<size*4;i++) check(encounter.counter(b,++serial),"counter");
        check(encounter.snapshot().phase()==Phase.SPENT && !encounter.counter(b,++serial),"destroy");
        encounter.freeze();
        encounter.step(now+500,contested);
        check(encounter.snapshot().phase()==Phase.FINISHED && !encounter.deploy(a,++serial,site),"freeze");
    }
}
