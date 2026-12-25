package com.myriad.game.hero.jie;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieBlade;
import com.myriad.character.skills.jie.JieState;
import com.myriad.combat.SkillTargets;
import com.myriad.game.ModState;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

public final class JieRiftChecks {
    public static void run(GameTestHelper h) {
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        boolean mana = TrainingMode.isNoMana(), cd = TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var start = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 90, 15)));
        var p = ShuoChecks.player(h, start, new ArrayList<>());
        var target = ShuoChecks.target(h, start.add(0, 0, 10));
        var timers = new ArrayList<net.minecraft.server.level.ServerPlayer>();
        for (int rank : new int[]{1, 3, 5}) {
            var actor = ShuoChecks.player(h, start.add(rank * 2, 0, 0), new ArrayList<>());
            var data = PlayerDataProvider.get(actor);
            data.setCharacterId("jie");
            data.setSkillLevel("jie_ruxi", rank);
            timers.add(actor);
        }
        var wall = BlockPos.containing(start.add(2, 0, 3));
        var old = h.getLevel().getBlockState(wall);
        Runnable cleanup = () -> {
            h.getLevel().setBlockAndUpdate(wall, old);
            for (var actor : timers) {
                AbilityRuntime.clear(actor);
                actor.discard();
            }
            AbilityRuntime.clear(p);
            target.discard();
            p.discard();
            TrainingMode.setNoMana(mana);
            TrainingMode.setNoCooldown(cd);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        };
        try {
            var d = PlayerDataProvider.get(p);
            d.setCharacterId("jie");
            d.setSkillLevel("jie_ruxi", 5);
            d.setSkillLevel("jie_gouyue", 5);
            p.setItemInHand(InteractionHand.MAIN_HAND, ModItems.QUEYUE.get().getDefaultInstance());
            h.assertTrue(FirstGroupSkills.candidates("jie").size() == 8, "Eight candidates");
            h.assertTrue(FirstGroupGrowth.maxMana(CharacterType.JIE, 20) == 1076
                    && FirstGroupGrowth.health("jie", 20) == 2195, "Innate growth");
            h.assertTrue(Math.abs(JieBlade.multiplier(3, true, 4.5) - 1.495) < .00001
                    && JieBlade.multiplier(2, false, 1) == .6 && JieBlade.multiplier(1, false, 4) == 0, "Scythe range");
            var before = p.getBoundingBox().move(2, 0, 1);
            var after = before.move(0, 0, 4);
            h.getLevel().setBlockAndUpdate(wall, net.minecraft.world.level.block.Blocks.BARRIER.defaultBlockState());
            h.assertTrue(com.myriad.character.skills.jie.JieWallPhase.blockedPath(p, before, after),
                    "An intermediate barrier blocks a move with two clear endpoints");
            h.getLevel().setBlockAndUpdate(wall, old);
            for (boolean reduced : new boolean[]{false,true}) {
                for (float radius : new float[]{3.2F,3.8F}) {
                    var guide = new com.myriad.network.payload.AbilityVfxPayload(p.getId(),-1,16,4,0,start,
                            radius < 3.5 ? start.add(0,0,3) : start, radius,0,4,0,true);
                    var mesh = com.myriad.character.ability.AbilityVfxGeometry.build(guide,1,reduced);
                    h.assertTrue(mesh.size() >= 60 && mesh.size() <= 192, "Private sweep guide and reduced-motion budget");
                }
            }
            boolean[] done = {false};
            for (int i = 1; i <= 217; i++) {
                int tick = i;
                h.runAfterDelay(tick, () -> {
                    if (done[0]) return;
                    try {
                        for (int index = 0; index < timers.size(); index++) {
                            var actor = timers.get(index);
                            var data = PlayerDataProvider.get(actor);
                            if (tick == 1) SkillSystem.cast(actor, 1);
                            if (index == 0 && tick == 14) {
                                h.getLevel().setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                                actor.setPos(Vec3.atBottomCenterOf(wall));
                                h.assertTrue(!actor.isInWall(), "No wall suffocation while phasing in RiftWalk");
                                SkillSystem.cast(actor, 1);
                            }
                            AbilityRuntime.tick(actor);
                            int deadline = 7 + 80 + 60 * index;
                            if (tick == deadline - 1) h.assertTrue(JieState.outside(actor)
                                    && data.getBuff("jie_return") == 0, "Full movement window " + index);
                            if (tick == deadline) {
                                h.assertTrue(data.getBuff("jie_return") > 0, "Return preview " + index);
                                if (index == 0) h.assertTrue(actor.position().distanceTo(start.add(2,0,0)) < .01,
                                        "Timeout in wall goes to previous legal location");
                            }
                            if (tick == deadline + 8) h.assertTrue(!JieState.outside(actor)
                                    && data.getCooldown("jie_ruxi") == 480 - index * 40, "Return and cooldown " + index);
                        }
                        if (tick == 1) SkillSystem.cast(p, 1);
                        AbilityRuntime.tick(p);
                        if (tick == 9) {
                            h.assertTrue(JieState.outside(p) && d.getCooldown("jie_ruxi") == 0, "W enters before cooldown");
                            h.assertTrue(!SkillTargets.enemy(p, target), "No cross-layer target");
                            p.setPos(start.add(0, 0, 6));
                        }
                        if (tick == 12) SkillSystem.cast(p, 1);
                        if (tick == 19) h.assertTrue(JieState.outside(p), "Still isolated in warning");
                        if (tick == 20) {
                            h.assertTrue(!JieState.outside(p) && p.position().distanceTo(start.add(0,0,6)) < .01, "Same coordinate");
                            h.assertTrue(d.getCooldown("jie_ruxi") == 400 && d.getBuff("jie_crescent") > 0, "W cooldown and reward");
                            h.assertTrue(d.getMana() == 615, "Single flat cost");
                        }
                        if (tick == 21) JieBlade.swing(p);
                        if (tick == 22) h.assertTrue(target.getHealth() < 1000 && d.getBuff("jie_crescent") == 0
                                && com.myriad.combat.BasicAttackSystem.cooldownRemaining(p) > 0, "Empowered edge and attack pointer cooldown");
                        if (tick == 27) SkillSystem.cast(p, 0);
                        if (tick == 42) {
                            h.assertTrue(Math.abs(p.distanceTo(target) - 2.5) < .05, "Q pulls to outer blade: " + p.distanceTo(target));
                            d.setCooldown("jie_ruxi", 0);
                            SkillSystem.cast(p, 1);
                        }
                        if (tick == 44) d.setBuff("g1_root", 10);
                        if (tick == 48) h.assertTrue(!JieState.outside(p) && d.getCooldown("jie_ruxi") == 100,
                                "Root interrupts windup and starts failure cooldown");
                        if (tick == 217) {
                            done[0] = true;
                            cleanup.run();
                            h.succeed();
                        }
                    } catch (Throwable failure) { done[0] = true; cleanup.run(); throw failure; }
                });
            }
        } catch (Throwable failure) { cleanup.run(); throw failure; }
    }
}
