package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.client.firstperson.hand.WarSpiritHandView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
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
 * Opt-in synthetic client frame capture for Yunsheng (灵契·云笙):
 * records full first-person (right & left hand) and third-person (front/back/side/left/grip-closeup
 * + sprint + 3-hit basic combo + Q/W/E-A/E-B/R-A/R-B + inspect) at deterministic camera angles.
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class YunshengPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private YunshengPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_YUNSHENG_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/yunsheng-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.YUNSHENG);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "yunsheng".equals(ClientDataHolder.characterId()), 120);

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
            // PART 1: FIRST-PERSON — RIGHT & LEFT HAND
            // =================================================================
            resetPose(client, server, false, false, 6.0);
            client.waitTicks(8);
            snap(client, out.resolve("fp-idle-right.png"), completed, total);

            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("fp-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-left.png"), completed, total);
            recordInspect(client, out, "fp-inspect-left", 16, 4, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            resetPose(client, server, false, false, 6.0);
            recordBasicCombo(client, server, out, "fp-basic", completed, total);

            resetPose(client, server, false, false, 6.0);
            recordQEnemy(client, server, out, "fp-q-enemy", completed, total);

            resetPose(client, server, false, false, 0.0);
            recordQSelf(client, server, out, "fp-q-self", completed, total);

            resetPose(client, server, false, false, 6.0);
            recordW(client, server, out, "fp-w", completed, total);

            resetPose(client, server, false, false, 7.0);
            recordEA(client, server, out, "fp-ea", completed, total);

            resetPose(client, server, true, false, 0.0);
            recordEB(client, server, out, "fp-eb", completed, total);

            resetPose(client, server, false, false, 7.0);
            recordRA(client, server, out, "fp-ra", completed, total);

            resetPose(client, server, false, true, 0.0);
            recordRB(client, server, out, "fp-rb", completed, total);

            resetPose(client, server, false, false, 0.0);
            recordInspect(client, out, "fp-inspect-right", 18, 4, completed, total);

            // =================================================================
            // PART 2: THIRD-PERSON — ALL ANGLES, GRIP CLOSE-UP, & FULL KIT
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, 0.0);
            client.waitTicks(8);

            setThirdPersonView(client, HOME.add(0.45, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-1.55, 1.52, -2.55), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.75, 1.36, 1.05), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // Dedicated grip & wrist anatomy close-up (camera on right-front side looking at right hand & bell)
            setThirdPersonView(client, HOME.add(-1.05, 1.06, 1.15), HOME.add(-0.28, 0.96, 0.20));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            setThirdPersonView(client, HOME.add(2.25, 1.34, 1.65), HOME.add(0, 1.00, 0));
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("tp-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            resetPose(client, server, false, false, 6.0);
            setThirdPersonView(client, HOME.add(-2.15, 1.46, 2.15), HOME.add(0, 1.04, 0.35));
            recordBasicCombo(client, server, out, "tp-basic", completed, total);

            resetPose(client, server, false, false, 6.0);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.25), HOME.add(0, 1.04, 0.45));
            recordQEnemy(client, server, out, "tp-q-enemy", completed, total);

            resetPose(client, server, false, false, 0.0);
            setThirdPersonView(client, HOME.add(-1.95, 1.44, 2.35), HOME.add(0, 1.06, 0.10));
            recordQSelf(client, server, out, "tp-q-self", completed, total);

            resetPose(client, server, false, false, 6.0);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.25), HOME.add(0, 1.04, 0.45));
            recordW(client, server, out, "tp-w", completed, total);

            resetPose(client, server, false, false, 7.0);
            setThirdPersonView(client, HOME.add(-2.35, 1.54, 2.25), HOME.add(0, 1.04, 0.45));
            recordEA(client, server, out, "tp-ea", completed, total);

            resetPose(client, server, true, false, 0.0);
            setThirdPersonView(client, HOME.add(-2.85, 1.62, 3.35), HOME.add(0, 1.06, 2.20));
            recordEB(client, server, out, "tp-eb", completed, total);

            resetPose(client, server, false, false, 7.0);
            setThirdPersonView(client, HOME.add(-2.35, 1.60, 2.45), HOME.add(0, 1.08, 0.25));
            recordRA(client, server, out, "tp-ra", completed, total);

            resetPose(client, server, false, true, 0.0);
            setThirdPersonView(client, HOME.add(-2.45, 1.56, 2.65), HOME.add(0, 1.06, 0.80));
            recordRB(client, server, out, "tp-rb", completed, total);

            resetPose(client, server, false, false, 0.0);
            setThirdPersonView(client, HOME.add(-1.15, 1.38, 2.15), HOME.add(0, 1.04, 0.05));
            recordInspect(client, out, "tp-inspect", 18, 4, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 240);
            System.out.println("[MYRIAD-YUNSHENG-POSE-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.setCameraType(originalCamera);
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
                if (mc.gui.hud.isHidden() != originalHudHidden) mc.gui.hud.toggle();
                mc.getWindow().setWindowed(saved[0], saved[1]);
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                CovenantLink.clear(p);
                MagicBullet.clearFor(p.getUUID());
                JiarenManager.clearOwned(p);
            });
        }
    }

    private static void setupBuild(ServerPlayer player, boolean useEB, boolean useRB) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("yunsheng", i).getId(), 0);
        data.setSkillLevel("g2_yunsheng_pa", 1);
        data.setSkillLevel("g2_yunsheng_n1", 1);
        data.setSkillLevel("g2_yunsheng_n2", 1);
        data.setSkillLevel(useEB ? "g2_yunsheng_mb" : "g2_yunsheng_ma", 1);
        data.setSkillLevel(useRB ? "g2_yunsheng_ub" : "g2_yunsheng_ua", 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("yunsheng", i).getId(), 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client,
                                  net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                  boolean useEB, boolean useRB, double dummyDist) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            CovenantLink.clear(p);
            MagicBullet.clearFor(p.getUUID());
            JiarenManager.clearOwned(p);
            setupBuild(p, useEB, useRB);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            PlayerDataProvider.syncToClient(p);
        });
        if (dummyDist > 0) {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                LivingEntity dummy = JiarenManager.createPracticeTarget(p);
                if (dummy != null) {
                    dummy.setPos(HOME.x, HOME.y, HOME.z + dummyDist);
                    dummy.setYRot(180f);
                    dummy.setYHeadRot(180f);
                    dummy.setYBodyRot(180f);
                    dummy.setHealth(dummy.getMaxHealth());
                }
            });
        }
        client.runOnClient(mc -> WarSpiritHandView.reset());
        client.waitTicks(6);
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
                                    int startIndex, int count, int step, AtomicInteger completed, int[] total) {
        for (int i = 0; i < count; i++) {
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, startIndex + i)), completed, total);
            client.waitTicks(step);
        }
    }

    private static void recordBasicCombo(ClientGameTestContext client,
                                         net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                         Path out, String prefix, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int hit = 0; hit < 3; hit++) {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                MagicBullet.clearFor(p.getUUID());
                MagicBullet.tryFire(p, p.getMainHandItem());
            });
            recordTicks(client, out, prefix, idx, 8, 1, completed, total);
            idx += 8;
        }
        recordTicks(client, out, prefix, idx, 4, 1, completed, total);
    }

    private static void recordQEnemy(ClientGameTestContext client,
                                     net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                     Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 2));
        });
        recordTicks(client, out, prefix, 0, 12, 1, completed, total);
    }

    private static void recordQSelf(ClientGameTestContext client,
                                    net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                    Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 2));
        });
        recordTicks(client, out, prefix, 0, 12, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client,
                                net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 3));
        });
        recordTicks(client, out, prefix, 0, 10, 1, completed, total);
        client.waitTicks(28);
        // Capture tether completion tug
        recordTicks(client, out, prefix, 10, 8, 1, completed, total);
    }

    private static void recordEA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 18f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 4));
        });
        recordTicks(client, out, prefix, 0, 5, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 5, 10, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 20f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 5));
        });
        recordTicks(client, out, prefix, 0, 4, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 14, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 18f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 6));
        });
        recordTicks(client, out, prefix, 0, 4, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        // 16t chorus windup + burst release
        recordTicks(client, out, prefix, 4, 24, 1, completed, total);
    }

    private static void recordRB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 7));
        });
        recordTicks(client, out, prefix, 0, 10, 1, completed, total);
        // Trigger R-B recast (rescue / retreat)
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("yunsheng", 7));
        });
        recordTicks(client, out, prefix, 10, 10, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> WarSpiritHandView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
