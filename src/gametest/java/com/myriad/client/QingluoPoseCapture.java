package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.client.firstperson.hand.StaffHandView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame capture for Qingluo (丹心·青萝):
 * records deterministic first-person (right & left hand) and third-person (front/back/side/closeup
 * + full combat kit, aim/tether holds, R-A recast, and inspect) frames for A/B visual review.
 * Does not certify subjective feel or visual acceptance.
 */
@SuppressWarnings("UnstableApiUsage")
final class QingluoPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private QingluoPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_QINGLUO_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/qingluo-pose-film");
        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }

        var server = world.getServer();
        server.runOnServer(s -> {
            ModState.setEnabled(true, s);
            TrainingMode.setEnabled(true);
            TrainingMode.setNoCooldown(true);
            TrainingMode.setNoMana(true);
            var player = s.getPlayerList().getPlayers().getFirst();
            CharacterActions.chooseCharacter(player, CharacterType.QINGLUO);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "qingluo".equals(ClientDataHolder.characterId()), 120);

        int[] saved = client.computeOnClient(mc -> new int[]{
                mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                Option.DAMAGE.value(), Option.EFFECTS.value()
        });
        var originalCamera = client.computeOnClient(mc -> mc.options.getCameraType());
        var originalHand = client.computeOnClient(mc -> mc.options.mainHand().get());
        boolean originalHudHidden = client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var completed = new AtomicInteger();
        int[] total = {0};

        try {
            client.runOnClient(mc -> {
                Option.EFFECTS.set(3);
                Option.DAMAGE.set(0);
                mc.setScreenAndShow(null);
                mc.getWindow().setWindowed(1280, 720);
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                mc.options.broadcastOptions();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                TrainingCamera.view = null;
                if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            client.waitTicks(8);

            // =================================================================
            // PART 1: FIRST-PERSON (RIGHT & LEFT HAND)
            // =================================================================
            resetPose(client, server, false, 0.0, false);
            client.waitTicks(8);
            snap(client, out.resolve("fp-idle-right.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-left.png"), completed, total);
            recordInspect(client, server, out, "fp-inspect-left", 18, 2, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            resetPose(client, server, false, 0.0, false);
            recordInspect(client, server, out, "fp-inspect", 36, 2, completed, total);

            resetPose(client, server, false, 6.0, false);
            recordBasicCombo(client, server, out, "fp-basic", completed, total);

            // Q: bud bloom / ally heal / self heal
            resetPose(client, server, false, 0.0, false);
            recordQBud(client, server, out, "fp-q-bud", completed, total);

            resetPose(client, server, false, 5.0, true);
            recordQAllyOrSelf(client, server, out, "fp-q-ally", completed, total);

            resetPose(client, server, false, 0.0, false);
            recordQAllyOrSelf(client, server, out, "fp-q-self", completed, total);

            // W: Briar Seed
            resetPose(client, server, false, 6.0, false);
            recordWSeed(client, server, out, "fp-w-seed", completed, total);

            // E-A: Heart Pill Array (aim + cast)
            resetPose(client, server, false, 0.0, false);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Life Thread (ally + tether + self)
            resetPose(client, server, true, 5.0, true);
            recordEBAllyAndTether(client, server, out, "fp-eb", completed, total);

            resetPose(client, server, true, 0.0, false);
            recordEBSelf(client, server, out, "fp-eb-self", completed, total);

            // R-A: Spring Grove (aim + cast + recast)
            resetPose(client, server, false, 0.0, false);
            recordRA(client, server, out, "fp-ra", completed, total);

            // R-B: Jade Canopy (Borrowed Life)
            resetPose(client, server, true, 0.0, false);
            recordRB(client, server, out, "fp-rb", completed, total);

            // =================================================================
            // PART 2: THIRD-PERSON (FRONT / BACK / SIDE / CLOSEUP + FULL KIT)
            // =================================================================
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            resetPose(client, server, false, 0.0, false);
            client.waitTicks(8);

            // Front-3/4 view (player faces +Z)
            setThirdPersonView(client, HOME.add(1.35, 1.48, 3.05), HOME.add(0.0, 1.08, 0.0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            // Close-up on main hand & staff grip (front-right angle, ~1.25m from hand)
            setThirdPersonView(client, HOME.add(-0.95, 1.18, 1.25), HOME.add(-0.32, 0.96, 0.12));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // Back-3/4 view (showcase twin buns, 3D spirit buds, silk ribbons, skirt)
            setThirdPersonView(client, HOME.add(-1.55, 1.56, -2.95), HOME.add(0.0, 1.08, 0.0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            // Right-side profile
            setThirdPersonView(client, HOME.add(-3.05, 1.38, 0.45), HOME.add(0.0, 1.08, 0.0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // Left-hand front-3/4 idle
            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-1.35, 1.48, 3.05), HOME.add(0.0, 1.08, 0.0));
            client.waitTicks(6);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Hero combat camera (front-right 3/4 to read both arms, torso twist, staff arc & garb)
            Vec3 tpCam = HOME.add(-2.10, 1.72, 3.05);
            Vec3 tpLook = HOME.add(0.0, 1.08, 0.20);
            setThirdPersonView(client, tpCam, tpLook);

            resetPose(client, server, false, 0.0, false);
            recordInspect(client, server, out, "tp-inspect", 24, 3, completed, total);

            resetPose(client, server, false, 6.0, false);
            setThirdPersonView(client, tpCam, tpLook);
            recordBasicCombo(client, server, out, "tp-basic", completed, total);

            resetPose(client, server, false, 0.0, false);
            setThirdPersonView(client, tpCam, tpLook);
            recordQBud(client, server, out, "tp-q-bud", completed, total);

            resetPose(client, server, false, 5.0, true);
            setThirdPersonView(client, tpCam, tpLook);
            recordQAllyOrSelf(client, server, out, "tp-q-ally", completed, total);

            resetPose(client, server, false, 0.0, false);
            setThirdPersonView(client, tpCam, tpLook);
            recordQAllyOrSelf(client, server, out, "tp-q-self", completed, total);

            resetPose(client, server, false, 6.0, false);
            setThirdPersonView(client, tpCam, tpLook);
            recordWSeed(client, server, out, "tp-w-seed", completed, total);

            resetPose(client, server, false, 0.0, false);
            setThirdPersonView(client, tpCam, tpLook);
            recordEA(client, server, out, "tp-ea", completed, total);

            resetPose(client, server, true, 5.0, true);
            setThirdPersonView(client, tpCam, tpLook);
            recordEBAllyAndTether(client, server, out, "tp-eb", completed, total);

            resetPose(client, server, true, 0.0, false);
            setThirdPersonView(client, tpCam, tpLook);
            recordEBSelf(client, server, out, "tp-eb-self", completed, total);

            resetPose(client, server, false, 0.0, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.95, 3.35), HOME.add(0.0, 1.12, 0.20));
            recordRA(client, server, out, "tp-ra", completed, total);

            resetPose(client, server, true, 0.0, false);
            setThirdPersonView(client, HOME.add(-2.30, 1.85, 3.25), HOME.add(0.0, 1.18, 0.10));
            recordRB(client, server, out, "tp-rb", completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 240);
            System.out.println("[MYRIAD-QINGLUO-POSE-CAPTURE] " + expected + " frames -> " + out.toAbsolutePath());
        } finally {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                SpiritBuds.clear(p);
                BorrowedLife.clear(p);
                ModShieldSystem.clearFor(p);
                JiarenManager.clearOwned(p);
                p.setHealth(p.getMaxHealth());
            });
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.setCameraType(originalCamera);
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
                if (mc.player != null) mc.player.setMainArm(originalHand);
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                if (mc.gui.hud.isHidden() != originalHudHidden) mc.gui.hud.toggle();
            });
        }
    }

    private static void setupBuild(ServerPlayer player, boolean branchB) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(10);
        data.refundAllSkillPointsForTraining();
        int[] indices = branchB ? new int[]{1, 2, 3, 5, 7} : new int[]{0, 2, 3, 4, 6};
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("qingluo", idx).getId(), 1);
        }
        data.setMana(500);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("qingluo", i).getId(), 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client,
                                  net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                  boolean branchB, double dummyDist, boolean friendlyDummy) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            SpiritBuds.clear(p);
            BorrowedLife.clear(p);
            ModShieldSystem.clearFor(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, branchB);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.setHealth(p.getMaxHealth());
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            if (dummyDist > 0) {
                if (friendlyDummy) {
                    JiarenManager.createFriendly(p);
                    for (var v : p.level().getEntitiesOfClass(
                            net.minecraft.world.entity.npc.villager.Villager.class,
                            p.getBoundingBox().inflate(10.0))) {
                        if (JiarenManager.isFriendlyDummy(p, v)) {
                            v.setPos(HOME.x, HOME.y, HOME.z + dummyDist);
                            v.setYRot(180f);
                            v.setYHeadRot(180f);
                            v.setYBodyRot(180f);
                        }
                    }
                } else {
                    LivingEntity dummy = JiarenManager.createPracticeTarget(p);
                    if (dummy != null) {
                        dummy.setPos(HOME.x, HOME.y, HOME.z + dummyDist);
                        dummy.setYRot(180f);
                        dummy.setYHeadRot(180f);
                        dummy.setYBodyRot(180f);
                        dummy.setHealth(dummy.getMaxHealth());
                    }
                }
            }
            PlayerDataProvider.syncToClient(p);
        });
        client.runOnClient(mc -> {
            StaffHandView.reset();
            com.myriad.client.firstperson.hand.HerbStaffView.reset();
        });
        client.waitTicks(5);
    }

    private static void recordInspect(ClientGameTestContext client,
                                      net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                      Path out, String prefix, int frames, int stepTicks,
                                      AtomicInteger completed, int[] total) {
        // Spawn 2 ripe buds behind the scene so inspect live-links spirit dew glow
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SpiritBuds.spawn(p, HOME.add(-2.4, 0, 5.0), 100f);
            SpiritBuds.spawn(p, HOME.add(2.4, 0, 5.0), 100f);
        });
        client.waitTicks(2);
        client.runOnClient(mc -> StaffHandView.inspect());
        for (int i = 0; i < frames; i++) {
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, i)), completed, total);
            client.waitTicks(stepTicks);
        }
    }

    private static void recordBasicCombo(ClientGameTestContext client,
                                         net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                         Path out, String prefix, AtomicInteger completed, int[] total) {
        for (int hit = 0; hit < 3; hit++) {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                MagicBullet.tryFire(p, p.getMainHandItem());
            });
            recordTicks(client, out, prefix + "-h" + (hit + 1), 0, 8, completed, total);
            client.waitTicks(3);
        }
    }

    private static void recordQBud(ClientGameTestContext client,
                                   net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                   Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SpiritBuds.spawn(p, HOME.add(0, 0, 4.5), 40f);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 12f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
        });
        client.waitTicks(2);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 2));
        });
        recordTicks(client, out, prefix, 0, 11, completed, total);
    }

    private static void recordQAllyOrSelf(ClientGameTestContext client,
                                          net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                          Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 2));
        });
        recordTicks(client, out, prefix, 0, 11, completed, total);
    }

    private static void recordWSeed(ClientGameTestContext client,
                                    net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                    Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 3));
        });
        recordTicks(client, out, prefix, 0, 12, completed, total);
    }

    private static void recordEA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 15f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 4));
        });
        client.waitTicks(4);
        snap(client, out.resolve(prefix + "-aim.png"), completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix + "-cast", 0, 12, completed, total);
    }

    private static void recordEBAllyAndTether(ClientGameTestContext client,
                                              net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                              Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 5));
        });
        recordTicks(client, out, prefix + "-ally", 0, 11, completed, total);
        // Wait into sustained tether phase (>= 12 ticks)
        client.waitTicks(6);
        snap(client, out.resolve(prefix + "-tether.png"), completed, total);
    }

    private static void recordEBSelf(ClientGameTestContext client,
                                     net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                     Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 5));
        });
        recordTicks(client, out, prefix, 0, 11, completed, total);
    }

    private static void recordRA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 15f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 6));
        });
        client.waitTicks(4);
        snap(client, out.resolve(prefix + "-aim.png"), completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix + "-cast", 0, 14, completed, total);
        // Wait until 1.5s (30 ticks) recast window opens, then trigger recast
        client.waitTicks(20);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 6));
        });
        recordTicks(client, out, prefix + "-recast", 0, 13, completed, total);
    }

    private static void recordRB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 7));
        });
        recordTicks(client, out, prefix + "-cast", 0, 14, completed, total);
    }

    private static void setHand(ClientGameTestContext client, HumanoidArm arm) {
        client.runOnClient(mc -> {
            mc.options.mainHand().set(arm);
            mc.options.broadcastOptions();
            if (mc.player != null) mc.player.setMainArm(arm);
        });
    }

    private static void setThirdPersonView(ClientGameTestContext client, Vec3 camPos, Vec3 lookAt) {
        Vec3 delta = lookAt.subtract(camPos);
        double horiz = Math.hypot(delta.x, delta.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        float pitch = (float) Math.toDegrees(-Math.atan2(delta.y, horiz));
        client.runOnClient(mc -> TrainingCamera.view = new TrainingCamera.View(camPos, yaw, pitch));
    }

    private static void snap(ClientGameTestContext client, Path path, AtomicInteger completed, int[] total) {
        total[0]++;
        client.runOnClient(mc -> TrainingCamera.capture(mc, 0.5f, path, completed));
    }

    private static void recordTicks(ClientGameTestContext client, Path out, String prefix,
                                    int startIndex, int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            int idx = startIndex + i;
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, idx)), completed, total);
            client.waitTicks(1);
        }
    }
}
