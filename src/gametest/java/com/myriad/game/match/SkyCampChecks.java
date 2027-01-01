package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.realm.SkyCamps;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;

final class SkyCampChecks {
    private SkyCampChecks() {}

    static void run(ArenaFixtureChecks.Suite s) {
        var points=MonsterManager.spawnPointInfos();
        s.check(points.size()==15,"CF-1 slot count");
        var forms=EnumSet.noneOf(SkyCamps.Form.class);
        for (boolean first : new boolean[]{true,false}) {
            var plan=new SkyCamps(points,first);
            var base=plan.budget(0);
            var level=s.server.overworld();
            s.check(base.skySlots()==0,"pre-invasion");
            long life=0;
            for (long elapsed : new long[]{4200,9600,14400,16200}) {
                var budget=plan.budget(elapsed);
                s.check(base.total().equals(budget.total()),"camp supply inflation");
                if (elapsed>=14400)
                    s.check(budget.skySlots()==6,"ground return camps");
                int gold=0, xp=0;
                for (var p : points) {
                    var slot=plan.spawn(p.id(),life,elapsed);
                    s.check(slot!=null && plan.spawn(p.id(),life+1,elapsed)==null,"duplicate life "+p.id());
                    if (elapsed>=14400 && p.id().endsWith("hare_tower"))
                        s.check(slot.form()==null,"tower-side income preserved");
                    if (slot.form()!=null) {
                        forms.add(slot.form());
                        var foot=BlockPos.containing(slot.feet());
                        s.check(!level.isEmptyBlock(foot.below()) && level.isEmptyBlock(foot)
                                && level.isEmptyBlock(foot.above()),"camp clearance "+slot);
                        s.check(!p.id().equals("rift") && !p.id().equals("forge") && !p.id().equals("spring"),
                                "protected camps");
                    }
                    var value=plan.finish(slot);
                    s.check(value!=null && plan.finish(slot)==null &&
                            plan.spawn(p.id(),life,elapsed)==null,"camp receipt replay");
                    gold+=value.gold();
                    xp+=value.xp();
                }
                s.check(gold==budget.total().gold() && xp==budget.total().xp(),"budget sum");
                if (first) Myriad.LOGGER.info("[realmfall-camps] elapsed={} budget={}",elapsed,budget);
                life++;
            }
        }
        s.check(forms.size()==5,"five sky forms");
        for (var form:forms) {
            int close=0;
            for (int tick=0;tick<120;tick++) {
                var m=SkyCamps.motion(form,tick);
                if (m.grounded() && m.lift()==0) close++;
            }
            s.check(close>=50,"melee opportunity "+form);
        }
    }
}
