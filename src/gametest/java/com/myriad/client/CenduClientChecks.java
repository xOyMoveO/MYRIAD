package com.myriad.client;

import com.myriad.game.arena.JiarenManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.KeyInput;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** Client skill input and authoritative movement in a fresh integrated world. */
public final class CenduClientChecks implements FabricClientGameTest {
    private record Fixture(Vec3 origin, UUID dummy, Vec3 dummyPosition) {}

    @Override public void runTest(ClientGameTestContext client) {
        if (!Boolean.getBoolean("myriad.cenduClientTest")) return;
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            var fixture = server.computeOnServer(CenduClientChecks::prepare);
            var origin = fixture.origin();
            client.waitFor(mc -> mc.player != null && mc.player.position().distanceToSqr(origin) < .1
                    && mc.gui.screen() == null && ClientDataHolder.modEnabled()
                    && "cendu".equals(ClientDataHolder.characterId())
                    && mc.player.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get()), 200);
            client.runOnClient(mc -> {
                MyriadClient.KEY_SKILL_W.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_O));
                MyriadClient.KEY_SKILL_E.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_U));
                KeyMapping.resetMapping();
                mc.options.guiScale().set(1);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.player.setYRot(0);
                mc.player.setXRot(0);
                mc.gui.hud.getChat().clearMessages(true);
            });
            client.waitTicks(8);
            client.waitTicks(36);
            client.takeScreenshot("cendu-spear-first-person");
            var original=client.computeOnClient(mc -> mc.player.getMainArm());
            try {
                for (var arm : net.minecraft.world.entity.HumanoidArm.values()) {
                    client.runOnClient(mc -> mc.player.setMainArm(arm));
                    client.waitFor(mc -> mc.player.getMainArm()==arm,80);
                    client.waitTicks(5);
                    client.takeScreenshot("cendu-rest-"+arm.name());
                }
            } finally {
                client.runOnClient(mc -> mc.player.setMainArm(original));
            }
            for (var camera : new CameraType[]{CameraType.THIRD_PERSON_FRONT,CameraType.THIRD_PERSON_BACK}) {
                client.runOnClient(mc -> mc.options.setCameraType(camera));
                client.waitTicks(5);
                client.takeScreenshot("cendu-"+camera.name());
            }
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            client.waitTicks(5);
            for (int cut=1;cut<=4;cut++) {
                client.runOnClient(com.myriad.client.firstperson.dagger.CenduSpearView::attack);
                client.waitTicks(4);
                client.takeScreenshot("cendu-thrust-"+cut);
                client.waitTicks(10);
            }
            client.waitTicks(120);
            server.runOnServer(mc -> com.myriad.character.skills.cendu.CenduTideCrests.add(
                    mc.getPlayerList().getPlayers().getFirst(),3));
            client.waitTicks(19);
            client.takeScreenshot("cendu-watch-roll");
            client.waitTicks(18);
            client.takeScreenshot("cendu-watch-water");
            client.waitTicks(105);
            client.runOnClient(mc -> mc.setScreenAndShow(new InventoryScreen(mc.player)));
            client.waitForScreen(InventoryScreen.class);
            client.takeScreenshot("cendu-spear-inventory");
            client.runOnClient(mc -> mc.setScreenAndShow(null));
            for (int i=0;i<4;i++) {
                double distance=new double[]{1.8,3.0,5.0,6.5}[i];
                server.runOnServer(mc -> {
                    var dummy=mc.overworld().getEntity(fixture.dummy());
                    dummy.setPos(origin.add(0,0,distance+dummy.getBbWidth()*.5));
                });
                client.waitTicks(7);
                client.takeScreenshot("tide-range-"+i);
            }
            client.runOnClient(mc -> {
                if (!com.myriad.client.input.TideInput.hasActiveHint(mc.level.getGameTime()))
                    throw new AssertionError("Expected visible dummy at 6.5 blocks to produce crosshair hint");
            });
            server.runOnServer(mc -> mc.overworld().getEntity(fixture.dummy()).setInvisible(true));
            client.waitTicks(8);
            client.runOnClient(mc -> {
                if (com.myriad.client.input.TideInput.hasActiveHint(mc.level.getGameTime()))
                    throw new AssertionError("Invisible enemy leaked crosshair contact hint");
            });
            server.runOnServer(mc -> {
                var dummy=mc.overworld().getEntity(fixture.dummy());
                dummy.setInvisible(false);
                dummy.setPos(origin.add(0,0,1.6+dummy.getBbWidth()*.5));
            });
            client.waitTicks(5);
            client.runOnClient(com.myriad.client.firstperson.dagger.CenduSpearView::attack);
            client.waitTicks(3);
            client.takeScreenshot("cendu-short-jab");
            client.waitTicks(9);
            server.runOnServer(mc -> {
                var dummy=mc.overworld().getEntity(fixture.dummy());
                dummy.setPos(origin.add(0,0,5.0+dummy.getBbWidth()*.5));
            });
            client.waitTicks(4);
            client.runOnClient(mc -> MyriadClient.KEY_SKILL_E.setDown(true));
            press(client,InputConstants.KEY_U,'u');
            client.waitTicks(10);
            client.takeScreenshot("tide-hold");
            client.runOnClient(mc -> {
                var mouse=new com.myriad.client.platform.MouseInput(InputConstants.MOUSE_BUTTON_RIGHT,InputConstants.PRESS);
                MyriadClient.onMouseButton(mouse);
                MyriadClient.KEY_SKILL_E.setDown(false);
                if (!mouse.isCanceled()) throw new AssertionError("Right click did not cancel the held spear");
            });
            client.waitTicks(5);
            server.runOnServer(mc -> {
                var player=mc.getPlayerList().getPlayers().getFirst();
                if (com.myriad.character.ability.AbilityRuntime.channeling(player)
                        || PlayerDataProvider.get(player).getCooldown("cendu_measure_tide")!=0
                        || JiarenManager.hp(fixture.dummy())!=JiarenManager.MAX_HP)
                    throw new AssertionError("Cancelled Q charged or dealt damage");
                mc.overworld().getEntity(fixture.dummy()).setPos(fixture.dummyPosition());
            });
            client.waitTicks(2);
            press(client, InputConstants.KEY_O, 'o');
            try {
                client.waitFor(mc -> origin.z - mc.player.getZ() >= 1.5, 50);
                client.takeScreenshot("cendu-retreat-preview");
            } catch (AssertionError failure) {
                client.runOnClient(mc -> System.out.println("[MYRIAD-CENDU-CLIENT] Position=" + mc.player.position()
                        + ", facing=" + mc.player.getYRot() + ", enabled=" + ClientDataHolder.modEnabled()));
                server.runOnServer(mc -> {
                    var player = mc.getPlayerList().getPlayers().getFirst();
                    var data = PlayerDataProvider.get(player);
                    System.out.println("[MYRIAD-CENDU-CLIENT] Server position=" + player.position() + ", origin=" + origin
                            + ", yaw=" + player.getYRot() + ", mana=" + data.getMana()
                            + ", W remaining=" + data.getCooldown(FirstGroupSkills.node("cendu", 3).getId()));
                });
                throw failure;
            }
            press(client, InputConstants.KEY_U, 'u');
            client.waitTicks(6);
            client.takeScreenshot("cendu-retreat-thrust");
            client.waitTicks(6);
            server.runOnServer(mc -> {
                var player = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(player);
                double displacement = origin.z - player.getZ();
                float damage = JiarenManager.MAX_HP - JiarenManager.hp(fixture.dummy());
                int elapsedCooldown = data.getCooldown(FirstGroupSkills.node("cendu", 3).getId());
                if (Math.abs(displacement - 4) > .22 || Math.abs(damage - 115.5) > .2
                        || elapsedCooldown <= 0 || elapsedCooldown > 181) {
                    throw new AssertionError("Client W/E: displacement=" + displacement + ", damage=" + damage
                            + ", W remaining=" + elapsedCooldown);
                }
            });
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.player.setXRot(31);
                mc.gui.hud.toggle();
            });
            server.runOnServer(mc -> {
                var player = mc.getPlayerList().getPlayers().getFirst();
                PlayerDataProvider.get(player).setSkillLevel(FirstGroupSkills.node("cendu", 4).getId(), 1);
                PlayerDataProvider.syncToClient(player);
                SkillSystem.cast(player, CharacterType.SLOT_E);
            });
            client.waitTicks(9);
            client.takeScreenshot("cendu-bridge-guard");
            client.waitTicks(14);
            server.runOnServer(mc -> {
                var player = mc.getPlayerList().getPlayers().getFirst();
                PlayerDataProvider.get(player).setSkillLevel(FirstGroupSkills.node("cendu", 6).getId(), 1);
                com.myriad.character.skills.cendu.CenduTideCrests.add(player,3);
                PlayerDataProvider.syncToClient(player);
                SkillSystem.cast(player, CharacterType.SLOT_R);
            });
            client.waitTicks(8);
            client.takeScreenshot("cendu-sweep-warning");
            client.waitTicks(4);
            client.takeScreenshot("cendu-sweep-release");
            client.waitTicks(2);
            client.takeScreenshot("cendu-sweep-full");
            client.waitTicks(12);
            server.runOnServer(mc -> {
                var player = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(player);
                data.setSkillLevel(FirstGroupSkills.node("cendu", 6).getId(), 0);
                data.setSkillLevel(FirstGroupSkills.node("cendu", 7).getId(), 1);
                data.setMana(700);
                com.myriad.character.skills.cendu.CenduTideCrests.add(player,3);
                var darkTarget = mc.overworld().getEntity(fixture.dummy());
                darkTarget.setPos(origin.add(0, 0, 4.5));
                mc.getCommands().performPrefixedCommand(mc.createCommandSourceStack(), "time set midnight");
                PlayerDataProvider.syncToClient(player);
                SkillSystem.cast(player, CharacterType.SLOT_R);
            });
            client.waitTicks(10);
            client.takeScreenshot("cendu-rush-warning");
            client.waitTicks(7);
            client.takeScreenshot("cendu-rush-night");
            client.waitTicks(6);
            client.takeScreenshot("cendu-rush-hit-night");
            server.runOnServer(mc -> {
                double displacement = mc.getPlayerList().getPlayers().getFirst().getZ() - (origin.z - 4);
                if (Math.abs(displacement - 6) > .25) {
                    throw new AssertionError("Night rush displacement=" + displacement);
                }
                mc.overworld().getEntity(fixture.dummy()).discard();
                mc.getCommands().performPrefixedCommand(mc.createCommandSourceStack(), "time set noon");
            });
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                mc.player.setXRot(-23);
            });
            client.waitTicks(22);
            client.takeScreenshot("cendu-spear-third-person");
            client.runOnClient(mc -> {
                mc.gui.hud.toggle();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.player.setXRot(0);
            });
            client.waitTicks(6);
            // An isolated animation loop. Attack prediction only, no synthetic hit receipts.
            for (int i=0;i<4;i++) {
                client.runOnClient(com.myriad.client.firstperson.dagger.CenduSpearView::attack);
                for (int j=0;j<7;j++) {
                    client.waitTicks(2);
                    client.takeScreenshot("cendu-cycle-"+(i*7+j));
                }
            }
            for (int view=0;view<4;view++) {
                int index=view;
                client.runOnClient(mc->{
                    mc.player.setMainArm(index==0?net.minecraft.world.entity.HumanoidArm.LEFT:net.minecraft.world.entity.HumanoidArm.RIGHT);
                    mc.options.setCameraType(index<2?CameraType.FIRST_PERSON:index==2?CameraType.THIRD_PERSON_FRONT:CameraType.THIRD_PERSON_BACK);
                });
                client.waitTicks(4);
                for (int cut=1;cut<=4;cut++) {
                    client.runOnClient(com.myriad.client.firstperson.dagger.CenduSpearView::attack);
                    client.waitTicks(4);
                    client.takeScreenshot("cendu-cut-"+view+"-"+cut);
                    client.waitTicks(9);
                }
                for (int skill:new int[]{2,3,4,5,6,7}) {
                    server.runOnServer(mc->{
                        var p=mc.getPlayerList().getPlayers().getFirst();
                        var data=PlayerDataProvider.get(p);
                        p.teleportTo(origin.x,origin.y,origin.z);
                        p.setYRot(0);
                        p.setXRot(0);
                        data.setMana(700);
                        for(int n=2;n<8;n++) {
                            var node=FirstGroupSkills.node("cendu",n);
                            data.setCooldown(node.getId(),0);
                            data.setSkillLevel(node.getId(),n<4 || n==skill ? 1:0);
                        }
                        if(skill>=6) com.myriad.character.skills.cendu.CenduTideCrests.add(p,3);
                        PlayerDataProvider.syncToClient(p);
                        SkillSystem.cast(p,skill==2?CharacterType.SLOT_Q:skill==3?CharacterType.SLOT_W:
                                skill<6?CharacterType.SLOT_E:CharacterType.SLOT_R);
                    });
                    client.waitTicks(switch(skill){case 2->5;case 3->3;case 4->8;case 5->6;case 6->14;default->18;});
                    client.takeScreenshot("cendu-view-"+view+"-"+skill);
                    client.waitTicks(skill==4?15:9);
                }
            }
            verifyOptionsQualityAndHudStates(client, server);
            sampleWaves(client);
            System.out.println("[MYRIAD-CENDU-CLIENT] PASS: skill input, queued Q, exact stop, spear-tip damage, HUD states & 4-tier VFX");
        }
    }

    private static void verifyOptionsQualityAndHudStates(ClientGameTestContext client,
            net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server) {
        var opts = com.myriad.client.state.ClientPreferences.Option.values();
        int oldQuality = client.computeOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.value());
        int oldMeters = client.computeOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.TIDE_METERS.value());
        int oldRange = client.computeOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.TIDE_RANGE.value());
        int oldAir = client.computeOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.TIDE_AIR.value());
        int oldPreview = client.computeOnClient(mc -> com.myriad.client.state.ClientPreferences.Option.TIDE_PREVIEW.value());
        try {
            client.runOnClient(mc -> {
                if (opts.length == 0) throw new AssertionError("Missing client options");
                for (int q = 0; q <= 3; q++) {
                    com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.set(q);
                    if (com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.value() != q)
                        throw new AssertionError("TIDE_QUALITY failed to store tier " + q);
                }
                com.myriad.client.state.ClientPreferences.Option.TIDE_METERS.set(1);
                com.myriad.client.state.ClientPreferences.Option.TIDE_RANGE.set(1);
                com.myriad.client.state.ClientPreferences.Option.TIDE_AIR.set(1);
                com.myriad.client.state.ClientPreferences.Option.TIDE_PREVIEW.set(1);
                long now = mc.level.getGameTime();
                var arc = new com.myriad.network.payload.AbilityVfxPayload(1, -1, 15, 6,
                        com.myriad.character.ability.AbilityVfxGeometry.ARC, Vec3.ZERO, new Vec3(0, 0, 1), 5.8f, 140, 10, now, false);
                var guard = new com.myriad.network.payload.AbilityVfxPayload(1, -1, 15, 4,
                        com.myriad.character.ability.AbilityVfxGeometry.BEAM, new Vec3(0, 0, 2.2), new Vec3(0, 0, 4.5), .75f,
                        com.myriad.character.skills.cendu.CenduVfx.BRACED, 3, now, false);
                var shred = new com.myriad.network.payload.AbilityVfxPayload(1, -1, 15, 7,
                        com.myriad.character.ability.AbilityVfxGeometry.SEAL, Vec3.ZERO, Vec3.ZERO, 1.8f,
                        com.myriad.character.skills.cendu.CenduVfx.FRACTURE, 7, now, false);
                int prevArc = 0;
                for (int q = 0; q <= 3; q++) {
                    int arcCount = com.myriad.character.skills.cendu.CenduGeometry.build(arc, 4f, q == 0, q).size();
                    int guardCount = com.myriad.character.skills.cendu.CenduGeometry.build(guard, 1f, q == 0, q).size();
                    int shredCount = com.myriad.character.skills.cendu.CenduGeometry.build(shred, 2f, q == 0, q).size();
                    if (arcCount <= 0 || guardCount <= 0 || shredCount <= 0)
                        throw new AssertionError("Low/tier " + q + " dropped mandatory warning/shred geometry");
                    if (arcCount < prevArc)
                        throw new AssertionError("Sweep quad count regressed at tier " + q + ": " + arcCount + " < " + prevArc);
                    prevArc = arcCount;
                }
                for (int n = 0; n < 8; n++) {
                    String skillId = FirstGroupSkills.node("cendu", n).getId();
                    if (!com.myriad.client.hud.SkillIcon.hasIcon(skillId))
                        throw new AssertionError("Missing CenDu skill icon: " + skillId);
                }
            });
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setSkillLevel(FirstGroupSkills.node("cendu", 4).getId(), 1);
                com.myriad.character.skills.cendu.CenduTideCrests.add(p, 3);
                com.myriad.character.skills.cendu.CenduTideCrests.openTipWindow(p, 50);
                data.setBuff("g1_cendu_queue", 20);
                data.setBuff("g1_cendu_foot", 20);
                data.setBuff("g1_cendu_shield", 30);
                data.setBuff("g1_cendu_guard", 30);
                data.setBuff("g1_cendu_evade", 18);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(3);
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                var snap = com.myriad.client.hud.CombatHudState.current();
                if (snap == null || snap.character() != CharacterType.CENDU || snap.activeSlots().size() != 4 || snap.passive() == null)
                    throw new AssertionError("CombatHudState failed to resolve CenDu slots");
                if (ClientDataHolder.syncedCounter("g1_cendu_crest") != 3
                        || ClientDataHolder.buffTicks("g1_cendu_tip_window") <= 0)
                    throw new AssertionError("Expected 3 crests and active counter window for HUD state capture");
            });
            client.takeScreenshot("cendu-hud-states");
            server.runOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                com.myriad.character.skills.cendu.CenduTideCrests.clear(p);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(2);
        } finally {
            client.runOnClient(mc -> {
                com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.set(oldQuality);
                com.myriad.client.state.ClientPreferences.Option.TIDE_METERS.set(oldMeters);
                com.myriad.client.state.ClientPreferences.Option.TIDE_RANGE.set(oldRange);
                com.myriad.client.state.ClientPreferences.Option.TIDE_AIR.set(oldAir);
                com.myriad.client.state.ClientPreferences.Option.TIDE_PREVIEW.set(oldPreview);
            });
        }
    }

    private static void sampleWaves(ClientGameTestContext client) {
        var frames=new java.util.ArrayList<Long>();
        var before=client.computeOnClient(mc->mc.options.framerateLimit().get());
        var vsync=client.computeOnClient(mc->mc.options.enableVsync().get());
        var particles=client.computeOnClient(mc->mc.options.particles().get());
        var oldQuality=client.computeOnClient(mc->com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.value());
        try {
            for (int cap:new int[]{30,60,120,0}) {
                client.runOnClient(mc->{
                    mc.getFramerateLimitTracker().onInputReceived();
                    mc.options.enableVsync().set(false);
                    mc.options.framerateLimit().set(cap==0?60:cap);
                    mc.options.particles().set(cap==0?net.minecraft.server.level.ParticleStatus.MINIMAL:
                            net.minecraft.server.level.ParticleStatus.ALL);
                    com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.set(cap==0?0:2);
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    mc.player.setXRot(18);
                });
                client.waitTicks(10);
                client.runOnClient(mc->{
                    System.out.println("[CENDU-LIMIT] effective="+mc.getFramerateLimitTracker().getFramerateLimit()
                            +" reason="+mc.getFramerateLimitTracker().getThrottleReason());
                    frames.clear();
                    MyriadClient.frameSampler=()->frames.add(System.nanoTime());
                });
                try {
                    for(int cycle=0;cycle<10;cycle++) {
                        client.runOnClient(mc->{
                            long now=mc.level.getGameTime();
                            for(int n=0;n<6;n++) {
                                var at=mc.player.position().add(n%3*1.5-1.5,0,n/3*1.6);
                                com.myriad.client.particle.AbilityMeshParticle.receive(
                                        new com.myriad.network.payload.AbilityVfxPayload(mc.player.getId(),-1,15,6,
                                                com.myriad.character.ability.AbilityVfxGeometry.ARC,at,at.add(0,0,1),
                                                5.8f,140,10,now,false));
                            }
                        });
                        client.waitTicks(6);
                    }
                } finally {
                    client.runOnClient(mc->MyriadClient.frameSampler=null);
                }
                if (frames.size()<3) throw new AssertionError("Missing render samples");
                double[] ms=java.util.stream.IntStream.range(1,frames.size())
                        .mapToDouble(i->(frames.get(i)-frames.get(i-1))/1e6).sorted().toArray();
                double mean = java.util.Arrays.stream(ms).average().orElseThrow();
                double p95 = ms[(int)(ms.length*.95)];
                if (!(ms[0] > 0 && Double.isFinite(mean) && Double.isFinite(p95) && p95 < 500.0))
                    throw new AssertionError("Abnormal frame interval at cap=" + cap + " mean=" + mean + " p95=" + p95);
                System.out.println("[CENDU-FRAME] cap="+(cap==0?"60-minimal":cap)+" n="+ms.length+" mean="+
                        mean+" p50="+ms[ms.length/2]+" p95="+p95);
            }
        } finally {
            client.runOnClient(mc->{
                mc.options.framerateLimit().set(before);
                mc.options.enableVsync().set(vsync);
                mc.options.particles().set(particles);
                com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.set(oldQuality);
            });
        }
    }

    private static void press(ClientGameTestContext client, int scan, int key) {
        client.runOnClient(mc -> MyriadClient.onKeyInput(new KeyInput(InputConstants.PRESS, new KeyEvent(scan, key, 0))));
    }

    private static Fixture prepare(MinecraftServer server) {
        var p = server.getPlayerList().getPlayers().getFirst();
        var level = server.overworld();
        var floor = BlockPos.containing(p.getX(), 289, p.getZ());
        for (int x = -4; x <= 4; x++) for (int z = -6; z <= 8; z++)
            level.setBlockAndUpdate(floor.offset(x, 0, z), Blocks.STONE.defaultBlockState());
        var origin = Vec3.atBottomCenterOf(floor.above());
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        PlayerDataProvider.chooseCharacter(p, CharacterType.CENDU);
        var data = PlayerDataProvider.get(p);
        for (int i : new int[]{0, 2, 3, 5}) data.setSkillLevel(FirstGroupSkills.node("cendu", i).getId(), 1);
        data.setMana(700);
        p.setYRot(0);
        p.setXRot(0);
        var behind = origin.add(0, 0, -2.2);
        p.teleportTo(behind.x, behind.y, behind.z);
        JiarenManager.create(p);
        p.teleportTo(origin.x, origin.y, origin.z);
        var dummy = level.getEntitiesOfClass(Villager.class, new AABB(origin, origin.add(0, 2, 1)).inflate(2),
                v -> JiarenManager.isJiaren(v.getUUID())).stream().findFirst().orElseThrow();
        var initialDummyPosition = dummy.position();
        dummy.setPos(initialDummyPosition.add(3, 0, 0));
        PlayerDataProvider.syncToClient(p);
        return new Fixture(origin, dummy.getUUID(), initialDummyPosition);
    }
}
