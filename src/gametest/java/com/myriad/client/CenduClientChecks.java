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
                MyriadClient.KEY_SKILL_Q.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_U));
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
                double distance=new double[]{1.8,2.8,3.4,3.95}[i];
                server.runOnServer(mc -> {
                    var dummy=mc.overworld().getEntity(fixture.dummy());
                    dummy.setPos(origin.add(0,0,distance+dummy.getBbWidth()*.5));
                });
                client.waitTicks(7);
                client.takeScreenshot("tide-range-"+i);
            }
            client.runOnClient(mc -> MyriadClient.KEY_SKILL_Q.setDown(true));
            press(client,InputConstants.KEY_U,'u');
            client.waitTicks(10);
            client.takeScreenshot("tide-hold");
            client.runOnClient(mc -> {
                var mouse=new com.myriad.client.platform.MouseInput(InputConstants.MOUSE_BUTTON_RIGHT,InputConstants.PRESS);
                MyriadClient.onMouseButton(mouse);
                MyriadClient.KEY_SKILL_Q.setDown(false);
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
                if (Math.abs(displacement - 4) > .22 || Math.abs(damage - 105) > .1
                        || elapsedCooldown <= 0 || elapsedCooldown > 181) {
                    throw new AssertionError("Client W/Q: displacement=" + displacement + ", damage=" + damage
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
            sampleWaves(client);
            System.out.println("[MYRIAD-CENDU-CLIENT] PASS: skill input, queued Q, exact stop, spear-tip damage");
        }
    }

    private static void sampleWaves(ClientGameTestContext client) {
        var frames=new java.util.ArrayList<Long>();
        var before=client.computeOnClient(mc->mc.options.framerateLimit().get());
        var vsync=client.computeOnClient(mc->mc.options.enableVsync().get());
        var particles=client.computeOnClient(mc->mc.options.particles().get());
        try {
            for (int cap:new int[]{30,60,120,0}) {
                client.runOnClient(mc->{
                    mc.getFramerateLimitTracker().onInputReceived();
                    mc.options.enableVsync().set(false);
                    mc.options.framerateLimit().set(cap==0?60:cap);
                    mc.options.particles().set(cap==0?net.minecraft.server.level.ParticleStatus.MINIMAL:
                            net.minecraft.server.level.ParticleStatus.ALL);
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
                System.out.println("[CENDU-FRAME] cap="+(cap==0?"60-minimal":cap)+" n="+ms.length+" mean="+
                        java.util.Arrays.stream(ms).average().orElseThrow()+" p50="+ms[ms.length/2]+" p95="+ms[(int)(ms.length*.95)]);
            }
        } finally {
            client.runOnClient(mc->{
                mc.options.framerateLimit().set(before);
                mc.options.enableVsync().set(vsync);
                mc.options.particles().set(particles);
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
        for (int i : new int[]{0, 2, 3}) data.setSkillLevel(FirstGroupSkills.node("cendu", i).getId(), 1);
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
