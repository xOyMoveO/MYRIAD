package com.myriad.game.hero.jie;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieBlade;
import com.myriad.character.skills.jie.JieState;
import com.myriad.combat.SkillTargets;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

public final class JieRiftChecks {
    public static void run(GameTestHelper h) {
        var training = new JieTrainingScope();
        var start = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30, 90, 15)));
        var p = ShuoChecks.player(h, start, new ArrayList<>());
        var target = ShuoChecks.target(h, start.add(0, 0, 10));
        var overlap = ShuoChecks.player(h, start.add(0, 0, -10), new ArrayList<>());
        var levels = PlayerDataProvider.get(overlap);
        levels.setCharacterId("jie");
        levels.setSkillLevel("jie_ruxi", 1);
        levels.setSkillLevel("jie_tanyue", 1);
        var dasher = ShuoChecks.player(h, start.add(-12, 0, 0), new ArrayList<>());
        var dasherData = PlayerDataProvider.get(dasher);
        dasherData.setCharacterId("jie");
        dasherData.setSkillLevel("jie_tanyue", 7);
        var dashStopper = ShuoChecks.target(h, start.add(-12, 0, 4.5));
        var dashMinion = new com.myriad.game.lane.LaneMinionEntity(com.myriad.registry.ModEntities.LANE_MINION.get(), h.getLevel());
        dashMinion.setPos(start.x - 12, start.y, start.z + 2.2);
        dashMinion.configure(com.myriad.game.Faction.DESTRUCTION, 0);
        h.getLevel().addFreshEntity(dashMinion);
        var timers = new ArrayList<ServerPlayer>();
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
            AbilityRuntime.clear(dasher);
            dasher.discard();
            dashStopper.discard();
            dashMinion.discard();
            AbilityRuntime.clear(overlap);
            overlap.discard();
            AbilityRuntime.clear(p);
            target.discard();
            p.discard();
            training.close();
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
                            radius < 3.5 ? start.add(0,0,7) : start, radius,0,4,0,true);
                    var mesh = com.myriad.character.ability.AbilityVfxGeometry.build(guide,1,reduced);
                    h.assertTrue(mesh.size() >= 60 && mesh.size() <= 192, "Private sweep guide and reduced-motion budget");
                }
                var ripple = new com.myriad.network.payload.AbilityVfxPayload(p.getId(),-1,16,0,
                        com.myriad.character.ability.AbilityVfxGeometry.SEAL,start,start.add(0,0,1),1.45f,360f,18,0,true,99);
                var rippleMesh = com.myriad.character.ability.AbilityVfxGeometry.build(ripple,5,reduced);
                h.assertTrue(rippleMesh.size() >= 48 && rippleMesh.size() <= 192, "Bone Echo ripple mesh budget");
            }
            boolean[] done = {false};
            for (int i = 1; i <= 217; i++) {
                int tick = i;
                h.runAfterDelay(tick, () -> {
                    if (done[0]) return;
                    try {
                        if (tick <= 152) checkOverlappingInputs(h, overlap, tick);
                        checkMoonHuntDash(h, dasher, dashStopper, dashMinion, start.add(-12, 0, 0), tick);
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
                            checkSteps(h, p, wall);
                            p.setPos(start.add(0, 0, 6));
                        }
                        if (tick == 12) SkillSystem.cast(p, 1);
                        if (tick == 19) h.assertTrue(JieState.outside(p), "Still isolated in warning");
                        if (tick == 20) {
                            h.assertTrue(!JieState.outside(p) && p.position().distanceTo(start.add(0,0,6)) < .01, "Same coordinate");
                            h.assertTrue(d.getCooldown("jie_ruxi") == 400 && d.getBuff("jie_crescent") > 0, "W cooldown and reward");
                            h.assertTrue(d.getMana() == 615, "Single flat cost");
                            p.setYRot(180);
                            JieBlade.swing(p);
                            h.assertTrue(JieBlade.remaining(p) == 0 && d.getBuff("jie_crescent") > 0,
                                    "An empty arc preserves the empowered cut and its readiness");
                            p.setYRot(0);
                        }
                        if (tick == 21) JieBlade.swing(p);
                        if (tick == 22) h.assertTrue(target.getHealth() < 1000 && d.getBuff("jie_crescent") == 0
                                && com.myriad.combat.BasicAttackSystem.cooldownRemaining(p) > 0, "Empowered edge and attack pointer cooldown");
                        if (tick == 27) {
                            target.setPos(p.position().add(0, 0, 6.0));
                            SkillSystem.cast(p, 0);
                        }
                        if (tick == 42) {
                            h.assertTrue(Math.abs(p.distanceTo(target) - 3.5) < .05, "Q pulls from 6.0 to 3.5 blocks ahead: " + p.distanceTo(target));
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

    private static void checkSteps(GameTestHelper h, ServerPlayer p, BlockPos slab) {
        var level = h.getLevel();
        var floor = slab.north().below();
        var upper = slab.south();
        var oldFloor = level.getBlockState(floor);
        var oldSlab = level.getBlockState(slab);
        var oldUpper = level.getBlockState(upper);
        var from = Vec3.atBottomCenterOf(slab.north());
        try {
            level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(slab, Blocks.STONE_SLAB.defaultBlockState());
            level.setBlockAndUpdate(upper, Blocks.STONE.defaultBlockState());
            p.setPos(from);
            p.setOnGround(true);
            for (int i = 1; i <= 4; i++) {
                // Keep the leading edge of the player box away from the exact block seam.
                p.move(MoverType.SELF, new Vec3(0, -.08, .36));
                var expected = from.add(0, i < 4 ? .5 : 1, .36 * i);
                h.assertTrue(p.position().distanceTo(expected) < .001 && p.onGround(),
                        "Rift step " + i + " without jumping or wall damping: " + p.position() + " expected " + expected);
            }
            level.setBlockAndUpdate(slab, Blocks.STONE.defaultBlockState());
            p.setPos(from);
            p.move(MoverType.SELF, new Vec3(0, -.08, .4));
            h.assertTrue(p.position().distanceTo(from.add(0, 0, .28)) < .001,
                    "A full block still phases at 70% speed with floor support");
        } finally {
            level.setBlockAndUpdate(floor, oldFloor);
            level.setBlockAndUpdate(slab, oldSlab);
            level.setBlockAndUpdate(upper, oldUpper);
        }
    }

    /** E finishes on tick 4, so its 30-tick recast window closes during W's six-tick windup.
     * A second W press after input recovery must not schedule a second rift. */
    private static void checkOverlappingInputs(GameTestHelper h, ServerPlayer actor, int tick) {
        var data = PlayerDataProvider.get(actor);
        if (tick == 1) SkillSystem.cast(actor, 2);
        if (tick == 32) {
            h.assertTrue(data.getBuff("jie_hunt_recast") > 0, "Moon Hunt has a pending recast");
            SkillSystem.cast(actor, 1);
        }
        if (tick == 36) {
            h.assertTrue(data.getCooldown("jie_tanyue") == 240 && !JieState.outside(actor),
                    "Moon Hunt expires during Rift Walk entry");
            SkillSystem.cast(actor, 1);
        }
        if (tick == 44) SkillSystem.cast(actor, 1);
        if (tick == 58) {
            // As in the interruption check, allow a fresh cast without waiting out the full cooldown.
            data.setCooldown("jie_ruxi", 0);
            SkillSystem.cast(actor, 1);
        }
        AbilityRuntime.tick(actor);
        var speed = actor.getAttribute(Attributes.MOVEMENT_SPEED)
                .getModifier(Identifier.fromNamespaceAndPath("myriad", "jie_rift"));
        if (tick == 38) h.assertTrue(JieState.canPhase(actor), "the first entry completes on schedule");
        if (tick == 43 || tick == 51) {
            h.assertTrue(JieState.outside(actor) && speed != null && Math.abs(speed.amount() - .10) < 1e-6
                            && data.getMana() == 545 && data.getCooldown("jie_ruxi") == 0,
                    "one W cost and one rank-one speed bonus through the exit warning");
        }
        if (tick == 64 || tick == 126 || tick == 151) {
            h.assertTrue(JieState.outside(actor) && speed != null && Math.abs(speed.amount() - .10) < 1e-6
                            && data.getMana() == 460 && data.getCooldown("jie_ruxi") == 0,
                    "the old rift deadline cannot end the later rift");
        }
        if (tick == 52 || tick == 152) {
            h.assertTrue(!JieState.outside(actor) && speed == null && data.getCooldown("jie_ruxi") == 480,
                    "only the actual exit removes the speed bonus and starts cooldown");
        }
    }

    /** Verify Moon Hunt dashes 7 blocks, passes through minions, and stops in front of non-minion enemies. */
    private static void checkMoonHuntDash(GameTestHelper h, ServerPlayer dasher,
            net.minecraft.world.entity.LivingEntity stopper, com.myriad.game.lane.LaneMinionEntity minion,
            Vec3 origin, int tick) {
        var data = PlayerDataProvider.get(dasher);
        if (tick == 1) {
            dasher.setYRot(0);
            dasher.setXRot(0);
            SkillSystem.cast(dasher, 2);
        }
        if (tick == 7) SkillSystem.cast(dasher, 2);
        if (tick == 10) {
            double zTraveled = dasher.getZ() - origin.z;
            h.assertTrue(zTraveled > 3.2 && zTraveled < 3.9 && stopper.getZ() - dasher.getZ() >= 0.7,
                    "Moon Hunt stops in front of non-minion enemy while passing minion; traveled=" + zTraveled);
        }
        if (tick == 14) {
            SkillSystem.cast(dasher, 2);
        }
        if (tick == 25) {
            // Reset and dash through only a minion with no hero ahead: must travel full 7 blocks.
            stopper.setPos(origin.add(0, 0, 20));
            minion.setPos(origin.x, origin.y, origin.z + 2.5);
            dasher.setPos(origin);
            dasher.setYRot(0);
            dasher.setXRot(0);
            data.setCooldown("jie_tanyue", 0);
            data.setMana(700);
            SkillSystem.cast(dasher, 2);
        }
        if (tick == 31) SkillSystem.cast(dasher, 2);
        if (tick == 34) {
            double zTraveled = dasher.getZ() - origin.z;
            h.assertTrue(Math.abs(zTraveled - 7.0) < 0.15,
                    "Moon Hunt passes through minion for full 7-block dash; traveled=" + zTraveled);
        }
        AbilityRuntime.tick(dasher);
    }
}
