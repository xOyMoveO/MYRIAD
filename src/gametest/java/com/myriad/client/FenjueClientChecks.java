package com.myriad.client;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.EmberBurnSkill;
import com.myriad.client.hud.CombatHudState;
import com.myriad.client.firstperson.heavy.FlameDaoView;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker;
import com.myriad.game.arena.JiarenManager;
import com.myriad.MyriadClient;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.EntityHitResult;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Integrated server transitions, real client sync and captured frames. No mocked HUD counters. */
public final class FenjueClientChecks implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext client) {
        if (!Boolean.getBoolean("myriad.fenjueClientTest")) return;
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            var origin = server.computeOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                var floor = BlockPos.containing(p.getX(), 289, p.getZ());
                for (int x = -7; x <= 7; x++) for (int z = -6; z <= 10; z++)
                    mc.overworld().setBlockAndUpdate(floor.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                ModState.setEnabled(true);
                TrainingMode.setEnabled(true);
                PlayerDataProvider.chooseCharacter(p, CharacterType.FENJUE);
                var data = PlayerDataProvider.get(p);
                for (int i : new int[]{1, 2, 3, 5, 7}) data.setSkillLevel(FirstGroupSkills.node("fenjue", i).getId(), 1);
                var at = Vec3.atBottomCenterOf(floor.above());
                p.teleportTo(at.x, at.y, at.z);
                PlayerDataProvider.syncToClient(p);
                return at;
            });
            client.waitFor(mc -> mc.player != null && mc.player.position().distanceToSqr(origin) < .1
                    && mc.gui.screen() == null && ClientDataHolder.modEnabled()
                    && "fenjue".equals(ClientDataHolder.characterId())
                    && mc.player.getMainHandItem().is(ModItems.LIEYANJIAN.get()), 200);
            client.runOnClient(mc -> {
                mc.options.guiScale().set(1);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.player.setYRot(0);
                mc.player.setXRot(9);
                mc.gui.hud.getChat().clearMessages(true);
            });
            client.waitTicks(38);
            if (Boolean.getBoolean("myriad.fenjueLighting")) {
                // Actual landing and persistent field on several materials, with the same view at night.
                server.runOnServer(mc -> {
                    var p = mc.getPlayerList().getPlayers().getFirst();
                    var data = PlayerDataProvider.get(p);
                    data.setSkillLevel(FirstGroupSkills.node("fenjue",7).getId(),0);
                    data.setSkillLevel(FirstGroupSkills.node("fenjue",6).getId(),1);
                    var base = BlockPos.containing(origin).below();
                    for (int x=-12;x<=12;x++) for (int z=-6;z<=18;z++) {
                        var block = x < -2 ? Blocks.GRASS_BLOCK : x > 2 ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS;
                        mc.overworld().setBlockAndUpdate(base.offset(x,0,z),block.defaultBlockState());
                        if (x==3 && z>=3 && z<=9)
                            mc.overworld().setBlockAndUpdate(base.offset(x,1,z),Blocks.STONE_SLAB.defaultBlockState());
                    }
                    FurnaceHeat.setHeat(p,75);
                    PlayerDataProvider.syncToClient(p);
                });
                client.runOnClient(mc -> mc.player.setXRot(15));
                client.waitTicks(12);
                server.runOnServer(mc -> {
                    var p=mc.getPlayerList().getPlayers().getFirst();
                    SkillSystem.cast(p,CharacterType.SLOT_R);
                    AbilityRuntime.confirm(p);
                    if (!AbilityRuntime.moving(p)) throw new AssertionError("Fire sea leap did not start");
                });
                for(int i=0;i<88;i++) {
                    if (i==23) server.runOnServer(mc -> {
                        var p=mc.getPlayerList().getPlayers().getFirst();
                        if (p.position().distanceTo(origin)<3 || AbilityRuntime.moving(p))
                            throw new AssertionError("Expected completed leap before returning camera");
                        p.connection.teleport(origin.x,origin.y,origin.z-2,0,13);
                    });
                    if (i==45) server.runOnServer(mc -> mc.getCommands().performPrefixedCommand(
                            mc.createCommandSourceStack().withSuppressedOutput(),"time set midnight"));
                    client.takeScreenshot("fenjue-light-%03d".formatted(i));
                }
                return;
            }
            if (Boolean.getBoolean("myriad.fenjueBuilds")) {
                FenjueBuildsCapture.record(client, world, origin);
                return;
            }
            if (Boolean.getBoolean("myriad.fenjueRoutes")) {
                FenjueRouteCapture.record(client, world, origin);
                return;
            }
            if (Boolean.getBoolean("myriad.fenjueCapture")) {
                FenjueDuelCapture.record(client, world, origin);
                return;
            }
            capture(client, 0, FurnaceHeat.STATE_NORMAL, "cold");
            for (int heat : new int[]{49, 50, 75, 100}) {
                server.runOnServer(mc -> FurnaceHeat.setHeat(mc.getPlayerList().getPlayers().getFirst(), heat));
                capture(client, heat, heat < 50 ? FurnaceHeat.STATE_NORMAL : heat < 100
                        ? FurnaceHeat.STATE_RED_BLADE : FurnaceHeat.STATE_OVERHEAT, "heat-" + heat);
            }
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                for (int slot : new int[]{CharacterType.SLOT_Q, CharacterType.SLOT_W, CharacterType.SLOT_E})
                    SkillSystem.cast(p, slot);
                if (data.getCooldown("g1_fenjue_n1") != 0 || data.getCooldown("g1_fenjue_n2") != 0
                        || data.getCooldown("g1_fenjue_mb") != 0 || AbilityRuntime.moving(p) || AbilityRuntime.channeling(p))
                    throw new AssertionError("Overheat accepted a minor skill");
            });
            var dummy = server.computeOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                var target = JiarenManager.createPracticeTarget(p);
                target.setPos(origin.add(0, 0, 2.2));
                return target.getUUID();
            });
            client.waitFor(mc -> mc.hitResult instanceof EntityHitResult hit && hit.getEntity().getUUID().equals(dummy)
                    && mc.player.getAttackStrengthScale(.5f) >= 1, 40);
            client.runOnClient(mc -> {
                var target = ((EntityHitResult)mc.hitResult).getEntity();
                if (MyriadClient.attack(false).isCanceled()) throw new AssertionError("Recovered attack rejected");
                mc.gameMode.attack(mc.player, target);
                mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getAttackAnimation(), false);
            });
            client.waitFor(mc -> FlameDaoView.currentCutConfirmed(), 8);
            client.takeScreenshot("fenjue-swing");
            float hp = server.computeOnServer(mc -> JiarenManager.hp(dummy));
            if (hp >= JiarenManager.MAX_HP) throw new AssertionError("No damage on confirmed cleave");
            server.runOnServer(mc -> mc.overworld().getEntity(dummy).setPos(origin.add(4, 0, 7)));
            client.waitFor(mc -> mc.hitResult != null && mc.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                    && mc.player.getAttackStrengthScale(.5f) >= 1, 40);
            for (int tick = 0; tick < 8; tick++) {
                client.runOnClient(mc -> {
                    var input = MyriadClient.attack(true);
                    if (!input.isCanceled() || input.shouldSwingHand() || mc.player.isSwinging()
                            || FlameDaoPoseTracker.getOrCreate(mc.player.getId())
                                    .sample(mc.player.tickCount, false, false).active())
                        throw new AssertionError("Air click after a hit started another cut");
                });
                client.waitTicks(1);
            }
            if (server.computeOnServer(mc -> JiarenManager.hp(dummy)) != hp)
                throw new AssertionError("Empty attacks damaged the out-of-range target");
            client.takeScreenshot("fenjue-whiff");
            System.out.println("[MYRIAD-FENJUE-CLIENT] confirmed hit HP=" + hp + ", whiff HP unchanged");
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
            client.waitTicks(8);
            client.takeScreenshot("fenjue-molten-front");
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            client.waitTicks(6);
            client.takeScreenshot("fenjue-molten-back");
            client.runOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.FENJUE_COSMETICS.set(0));
            client.waitTicks(4);
            client.takeScreenshot("fenjue-garb-hidden");
            client.runOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.FENJUE_COSMETICS.set(1));
            server.runOnServer(mc -> FurnaceHeat.lockRedBlade(mc.getPlayerList().getPlayers().getFirst(), 100));
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            capture(client, 75, FurnaceHeat.STATE_LOCKED_RED, "locked");
            server.runOnServer(mc -> mc.getPlayerList().getPlayers().getFirst()
                    .setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, Items.TORCH.getDefaultInstance()));
            client.runOnClient(mc -> mc.player.setMainArm(HumanoidArm.LEFT));
            client.waitFor(mc -> mc.player.getOffhandItem().is(Items.TORCH) && mc.player.getMainArm() == HumanoidArm.LEFT, 40);
            client.waitTicks(10);
            client.takeScreenshot("fenjue-left-offhand");
            client.runOnClient(mc -> mc.player.setMainArm(HumanoidArm.RIGHT));
            capture(client, 75, FurnaceHeat.STATE_RED_BLADE, "unlocked");
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setSkillLevel("g1_fenjue_pb", 0);
                data.setSkillLevel("g1_fenjue_pa", 1);
                p.setHealth(p.getMaxHealth() * .5f);
                float before = p.getHealth();
                FurnaceHeat.ventHeat(p, false);
                if (p.getHealth() <= before) throw new AssertionError("Vent must heal a damaged Ember Burn owner");
                float healed = p.getHealth();
                FurnaceHeat.setHeat(p, 75);
                FurnaceHeat.ventHeat(p, false);
                if (p.getHealth() != healed) throw new AssertionError("Second vent bypassed heal cooldown");
                PlayerDataProvider.syncToClient(p);
            });
            client.waitFor(mc -> ClientDataHolder.buffTicks(EmberBurnSkill.HEAL_TIMER) > 0, 20);
            capture(client, 0, FurnaceHeat.STATE_NORMAL, "vented");
            client.waitTicks(42);
            client.takeScreenshot("fenjue-ember-recovery");
            client.waitFor(mc -> ClientDataHolder.buffTicks(EmberBurnSkill.HEAL_TIMER) == 0, 80);
            client.takeScreenshot("fenjue-ember-ready");
            server.runOnServer(mc -> FurnaceHeat.setHeat(mc.getPlayerList().getPlayers().getFirst(), 100));
            capture(client, 100, FurnaceHeat.STATE_OVERHEAT, "reheated");
            client.waitTicks(42);
            client.takeScreenshot("fenjue-fuse-ending");
            capture(client, 0, FurnaceHeat.STATE_NORMAL, "cooled");
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                mc.overworld().getEntity(dummy).setPos(origin.add(0, 0, 9));
                FurnaceHeat.setHeat(p, 85);
            });
            capture(client, 85, FurnaceHeat.STATE_RED_BLADE, "pre-fuse");
            float beforeWave = server.computeOnServer(mc -> JiarenManager.hp(dummy));
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                SkillSystem.cast(p, CharacterType.SLOT_Q);
                if (!FurnaceHeat.isOverheated(p)) throw new AssertionError("85 heat Q did not trip the fuse");
            });
            client.waitFor(mc -> ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY) == FurnaceHeat.STATE_OVERHEAT, 20);
            client.waitTicks(6);
            if (server.computeOnServer(mc -> JiarenManager.hp(dummy)) != beforeWave)
                throw new AssertionError("9-block target hit before the fissure");
            client.waitTicks(6);
            float afterWave = server.computeOnServer(mc -> JiarenManager.hp(dummy));
            if (afterWave >= beforeWave) throw new AssertionError("Overheat swallowed the red-blade fissure");
            client.takeScreenshot("fenjue-red-cast-fissure");
            System.out.println("[MYRIAD-FENJUE-CLIENT] 85 heat Q, 9-block wave damage=" + (beforeWave - afterWave));
            // Leave the dimension while still overheated. No role switch or explicit reset in this fixture.
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                if (!FurnaceHeat.isOverheated(p)) throw new AssertionError("Missing pre-transfer fuse");
                var dest = java.util.Objects.requireNonNull(mc.getLevel(net.minecraft.world.level.Level.NETHER));
                p.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                p.teleportTo(dest, .5, 132, .5, java.util.Set.of(), 0, 0, true);
            });
            client.waitFor(mc -> mc.level != null && mc.level.dimension().equals(net.minecraft.world.level.Level.NETHER)
                    && mc.player != null && "fenjue".equals(ClientDataHolder.characterId())
                    && ClientDataHolder.syncedCounter(FurnaceHeat.HEAT_KEY) == 0, 160);
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                if (FurnaceHeat.heat(p) != 0 || FurnaceHeat.overheatRemaining(p) != 0
                        || FurnaceHeat.lockRemaining(p) != 0 || !FurnaceHeat.canCastMinor(p))
                    throw new AssertionError("Heat survived world transfer");
            });
            if (client.computeOnClient(mc -> FlameDaoView.currentCutConfirmed()
                    || ClientDataHolder.buffTicks(FurnaceHeat.WINDOW_TIMER) != 0))
                throw new AssertionError("Stale client contact or heat timer after world transfer");
            System.out.println("[MYRIAD-FENJUE-CLIENT] PASS: world transfer and synced furnace transitions, origin=" + origin);
        }
    }

    private static void capture(ClientGameTestContext client, int heat, int state, String name) {
        client.waitFor(mc -> ClientDataHolder.syncedCounter(FurnaceHeat.HEAT_KEY) == heat
                && ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY) == state, 140);
        client.waitTicks(5);
        client.runOnClient(mc -> {
            var hud = CombatHudState.current();
            if (hud == null || hud.character() != CharacterType.FENJUE)
                throw new AssertionError("Expected only Fenjue in the test world");
            boolean overheated = state == FurnaceHeat.STATE_OVERHEAT;
            int remaining = ClientDataHolder.buffTicks(FurnaceHeat.WINDOW_TIMER);
            if ((remaining > 0) != (overheated || state == FurnaceHeat.STATE_LOCKED_RED))
                throw new AssertionError("Wrong window timer at " + name + ": " + remaining);
            for (var slot : hud.activeSlots()) {
                boolean blocked = overheated && slot.index() != CharacterType.SLOT_R;
                var expected = blocked ? CombatHudState.SkillStatus.UNAVAILABLE : CombatHudState.SkillStatus.READY;
                if (slot.status() != expected) throw new AssertionError(name + " slot " + slot.index() + " " + slot.status());
            }
            System.out.println("[MYRIAD-FENJUE-CLIENT] " + name + " heat=" + heat + " window=" + remaining);
        });
        client.takeScreenshot("fenjue-" + name);
    }
}
