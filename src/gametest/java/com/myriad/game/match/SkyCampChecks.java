package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.realm.SkyCamps;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;

final class SkyCampChecks {
    private SkyCampChecks() {}

    static void run(ArenaFixtureChecks.Suite s) {
        var tempo = GameManager.combatTempo();
        boolean cherry = tempo == MatchTempo.CHERRY_V3;
        var points = MonsterManager.spawnPointInfos();
        s.check(points.size() == 15, tempo + " slot count");
        var forms = EnumSet.noneOf(SkyCamps.Form.class);
        for (boolean first : new boolean[]{true, false}) {
            var plan = new SkyCamps(points, tempo, first, 0);
            var base = plan.budget(0);
            var level = s.server.overworld();
            s.check(base.skySlots() == 0 && plan.budget(SkyAccess.FIRST_TICK-1).skySlots()==0, "pre-invasion");
            long life = 0;
            for (long elapsed : new long[]{SkyAccess.FIRST_TICK, SkyAccess.TEMPLE_TICK, SkyAccess.WARDEN_TICK, SkyAccess.WARDEN_TICK+1800, 24000, 36000, 48000}) {
                var budget = plan.budget(elapsed);
                s.check(base.total().equals(budget.total()), "camp supply inflation");
                if (elapsed >= SkyAccess.WARDEN_TICK)
                    s.check(budget.skySlots() == 6, "ground return camps " + tempo);
                int gold = 0, xp = 0;
                for (var p : points) {
                    var slot = plan.spawn(p.id(), life, elapsed);
                    s.check(slot != null && plan.spawn(p.id(), life + 1, elapsed) == null, "duplicate life " + p.id());
                    if (elapsed >= SkyAccess.WARDEN_TICK && (cherry
                            ? p.id().equals("west_garden_hare_2") || p.id().equals("east_garden_fox")
                            : p.id().endsWith("hare_tower")))
                        s.check(slot.form() == null, "ground return income preserved " + p.id());
                    if (slot.form() != null) {
                        forms.add(slot.form());
                        var foot = BlockPos.containing(slot.feet());
                        s.check(!level.isEmptyBlock(foot.below()) && level.isEmptyBlock(foot)
                                && level.isEmptyBlock(foot.above()), "camp clearance " + slot);
                        if (cherry) {
                            s.check(!p.id().equals("boss_island_rift_crab") && !p.id().contains("_industry_"),
                                    "protected Cherry camps " + p.id());
                        } else {
                            s.check(!p.id().equals("rift") && !p.id().equals("forge") && !p.id().equals("spring"),
                                    "protected CF-1 camps " + p.id());
                        }
                    }
                    var value = plan.finish(slot);
                    s.check(value != null && plan.finish(slot) == null &&
                            plan.spawn(p.id(), life, elapsed) == null, "camp receipt replay");
                    gold += value.gold();
                    xp += value.xp();
                }
                s.check(gold == budget.total().gold() && xp == budget.total().xp(), "budget sum");
                if (first) Myriad.LOGGER.info("[realmfall-camps] tempo={} elapsed={} budget={}", tempo, elapsed, budget);
                life++;
            }
        }
        s.check(forms.size() == 5, "five sky forms " + tempo);
        for (var form : forms) {
            int close = 0;
            for (int tick = 0; tick < 120; tick++) {
                var m = SkyCamps.motion(form, tick);
                if (m.grounded() && m.lift() == 0) close++;
            }
            s.check(close >= 50, "melee opportunity " + form);
        }
    }
}
