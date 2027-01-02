package com.myriad.game.hero.ranged;

import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.keheng.KehengState;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.KehengVfx;
import com.myriad.combat.DamageCalc;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import static com.myriad.game.hero.ranged.KehengChecks.*;

public final class KehengRewindChecks {
    private KehengRewindChecks() {}

    public static void run(GameTestHelper h) {
        boolean mod = ModState.isEnabled(), training = TrainingMode.isEnabled();
        boolean mana = TrainingMode.isNoMana(), cd = TrainingMode.isNoCooldown();
        var lanes = new ArrayList<Fixture>();
        var trail = new ArrayList<AbilityVfxPayload>();
        Runnable cleanup = () -> {
            for (var f : lanes) {
                for (var p : f.players) {
                    AbilityRuntime.clear(p);
                    h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
                    h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
                }
                f.blocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
            }
            ModState.setEnabled(mod);
            TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(mana);
            TrainingMode.setNoCooldown(cd);
        };
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(true);
            TrainingMode.setNoMana(false);
            TrainingMode.setNoCooldown(false);
            for (int i = 0; i < 4; i++) {
                var f = fixture(h, i, (viewer, effect) -> {
                    if (effect.variant() != 6 || effect.kind() != AbilityVfxGeometry.TRAIL) return;
                    if (effect.personal()) {
                        h.assertTrue(effect.owner() == viewer.getId(), "Preview and landing are private");
                        if (viewer == lanes.getFirst().p) trail.add(effect);
                    } else if (viewer == lanes.getFirst().t && effect.owner() == lanes.getFirst().p.getId()) {
                        h.assertTrue(KehengVfx.rewindRibbon(effect) && effect.life() == 20, "Enemy sees the cast trail for one second");
                        trail.add(effect);
                    }
                });
                lanes.add(f);
                learn(f, 6, 3);
                if (i < 2) {
                    f.p.setHealth(1800);
                    f.t.setPos(f.origin.add(i == 0 ? 4 : 0, 0, 4));
                } else {
                    learn(f, 1, 5);
                    learn(f, 2, 5);
                    learn(f, 3, 5);
                    learn(f, i + 2, 7);
                    f.p.setShiftKeyDown(true);
                    SkillSystem.cast(f.p, 1);
                }
            }
            for (int age = 1; age <= 97; age++) {
                int tick = age;
                h.runAfterDelay(tick, () -> {
                    try {
                        for (var f : lanes) {
                            AbilityRuntime.tick(f.p);
                            PlayerDataProvider.get(f.p).tickCooldowns();
                            KehengTimeFields.refreshActor(f.t);
                        }
                        if (tick == 9) SkillSystem.cast(lanes.get(2).p, 1);
                        if (tick == 13) {
                            refresh(h, lanes.get(2), "keheng_chijie", 0);
                            refresh(h, lanes.get(3), "keheng_suixing", 1);
                        }
                        for (int i = 0; i < 2; i++) {
                            var f = lanes.get(i);
                            // Leave the straight chord empty. Cross the same side of the route three times.
                            if (tick == 12) f.p.setPos(f.origin.add(4, 0, 0));
                            if (tick == 22 || tick == 44) f.p.setPos(f.origin.add(4, 0, 8));
                            if (tick == 33) f.p.setPos(f.origin.add(4, 0, 1));
                            if (tick == 66) {
                                var preview = trail.stream().filter(p -> p.radius() == 1.25f).toList();
                                if (i == 0) {
                                    h.assertTrue(preview.stream().allMatch(AbilityVfxPayload::personal), "No path leaked before release");
                                    trail.clear();
                                }
                                f.p.setHealth(400);
                                f.p.setPos(f.origin.add(0, 0, 8));
                                SkillSystem.cast(f.p, 3);
                                if (i == 0) {
                                    h.assertTrue(preview.size() > 1 && !trail.isEmpty() && !trail.getFirst().personal()
                                            && !KehengVfx.replaces(preview.get(1), preview.getFirst())
                                            && KehengVfx.replaces(trail.getFirst(), preview.getFirst()),
                                            "Preview segments coexist until the cast replaces the entire preview");
                                    h.assertTrue(trail.size() > 6 && trail.getFirst().from().distanceTo(f.p.position()) < .2
                                            && trail.getLast().to().distanceTo(f.origin) < .2, "Rounded path spans live and past positions");
                                    for (int j = 0; j < trail.size(); j++) {
                                        var segment = trail.get(j);
                                        h.assertTrue((j == 0 || segment.from().equals(trail.get(j - 1).to()))
                                                && !AbilityVfxGeometry.build(segment, 2, false).isEmpty()
                                                && !AbilityVfxGeometry.build(segment, 2, true).isEmpty()
                                                && AbilityVfxGeometry.build(segment, segment.life(), false).isEmpty(),
                                                "Connected normal and reduced trails expire together");
                                    }
                                }
                            }
                            if (tick >= 66) {
                                var rate = ActionTime.multiplier(f.t.getUUID(), h.getLevel().getGameTime());
                                h.assertTrue(Math.abs(f.t.getHealth() - (i == 0 ? 9464 : 10000)) < .1,
                                        "Rewind hits only the actual path and only once, lane " + i);
                                h.assertTrue(Math.abs(rate - (i == 0 && tick < 96 ? .4 : 1)) < .001,
                                        "Rewind slow timing, lane " + i + " tick " + tick);
                            }
                            if (tick == 76) h.assertTrue(f.p.position().distanceTo(f.origin) < .1
                                    && Math.abs(f.p.getHealth() - 1380) < .1, "Return and net-loss healing");
                        }
                        if (tick == 97) { cleanup.run(); h.succeed(); }
                    } catch (Throwable error) { cleanup.run(); throw error; }
                });
            }
        } catch (Throwable error) { cleanup.run(); throw error; }
    }

    private static void refresh(GameTestHelper h, Fixture f, String major, int remaining) {
        var d = PlayerDataProvider.get(f.p);
        d.setCooldown("keheng_chizhen", 60);
        d.setCooldown(major, 90);
        d.setCooldown("keheng_yimiao", 300);
        f.p.setHealth(80);
        DamageCalc.dealUncriticalSkillDamage(f.t, f.p, 10, DamageCalc.Kind.MAGIC, 0);
        h.assertTrue(KehengState.charges(f.p) == remaining && d.getCooldown(major) == 90, "No early reset");
        DamageCalc.dealUncriticalSkillDamage(f.t, f.p, 100, DamageCalc.Kind.MAGIC, 0);
        h.assertTrue(f.p.getHealth() == 70 && d.getCooldown("keheng_hengbu") > 0
                && d.getCooldown("keheng_yimiao") == 300, "Future Sight keeps passive and R cooldowns");
        h.assertTrue(d.getCooldown("keheng_chizhen") == 0 && d.getCooldown("keheng_cuopaibu") == 0
                && d.getCooldown(major) == 0 && KehengState.charges(f.p) == 2
                && d.getBuff("g1_keheng_charges") == 2 && d.getBuff("g1_keheng_recharge") == 0
                && d.getBuff("g1_keheng_period") == 0, "Immediate QWE reset and both blink charges");
    }
}
