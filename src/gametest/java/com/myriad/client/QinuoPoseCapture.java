package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.client.firstperson.ranged.OrbitRifleView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.QinuoClient;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame capture for Qinuo (天穹武装·奇诺):
 * records full first-person (right & left hand, 4 rifle forms, recoil, reload, inspect,
 * skills, Sky Armor assembly/combat) and third-person (turnarounds, run, shoot, reload,
 * skills, Sky Armor assembly/turnarounds/combat) sequences at deterministic studio angles.
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class QinuoPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private QinuoPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_QINUO_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/qinuo-film");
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
            CharacterActions.chooseCharacter(player, CharacterType.QINUO);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null
                && "qinuo".equals(ClientDataHolder.characterId())
                && QinuoClient.view() != null, 160);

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
            // PART 1: FIRST-PERSON (HUD visible to inspect crosshair clearance)
            // =================================================================
            resetPose(client, server, false, 6.0);
            client.waitTicks(10);
            snap(client, out.resolve("fp-idle-rapid-right.png"), completed, total);

            // First-person sprint (drive local player sprint state cleanly)
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            client.waitTicks(8);
            snap(client, out.resolve("fp-sprint.png"), completed, total);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
            });
            resetPose(client, server, false, 6.0);

            // Left-hand idle
            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-rapid-left.png"), completed, total);

            // Left-hand shoot
            recordShoot(client, out, "fp-shoot-left", 10, 2, completed, total);
            setHand(client, HumanoidArm.RIGHT);
            client.waitTicks(6);

            // Right-hand rapid shoot
            resetPose(client, server, false, 6.0);
            recordShoot(client, out, "fp-shoot-rapid", 14, 2, completed, total);

            // Reload animation (fire a few shots, then press special=4)
            recordReload(client, out, "fp-reload", 22, completed, total);

            // Gun form switches: Pierce (deploy Falcon), Rail (deploy both), Suppress (recall Falcon)
            resetPose(client, server, false, 7.0);
            deployDrone(client, server, -32f, 20f);
            snap(client, out.resolve("fp-idle-pierce.png"), completed, total);
            deployDrone(client, server, 32f, 20f);
            aim(server, 0f, 0f);
            client.waitTicks(4);
            snap(client, out.resolve("fp-idle-rail.png"), completed, total);
            recordShoot(client, out, "fp-shoot-rail", 12, 6, completed, total);

            // Q Authorization
            resetPose(client, server, false, 6.0);
            recordSkillQ(client, out, "fp-q-auth", 12, completed, total);

            // E1 Pulse Boost dash
            resetPose(client, server, false, 7.0);
            recordPulseBoost(client, out, "fp-e1-boost", 14, completed, total);

            // Inspect (right & left)
            resetPose(client, server, false, 6.0);
            recordInspect(client, out, "fp-inspect-right", 36, completed, total);
            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            recordInspect(client, out, "fp-inspect-left", 24, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Sky Armor (R1) assembly + combat suite
            resetPose(client, server, false, 3.0);
            recordArmorAssembly(client, out, "fp-r1-assemble", 24, completed, total);
            client.waitTicks(4);
            snap(client, out.resolve("fp-armor-idle.png"), completed, total);
            recordShoot(client, out, "fp-armor-shoot", 12, 2, completed, total);
            recordArmorSkill(client, out, "fp-armor-q", 0, 14, completed, total);
            recordArmorSkill(client, out, "fp-armor-w", 1, 16, completed, total);
            recordArmorSkill(client, out, "fp-armor-r", 3, 18, completed, total);

            // =================================================================
            // PART 2: THIRD-PERSON (HUD hidden, fixed studio camera angles)
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, 6.0);
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(6);

            // Turnarounds (front, back, side, left-hand front)
            setThirdPersonView(client, HOME.add(0.65, 1.38, 2.75), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-0.45, 1.45, -2.85), HOME.add(0, 1.05, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.65, 1.35, 0.95), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.65, 1.38, 2.75), HOME.add(0, 1.02, 0));
            client.waitTicks(4);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Third-person sprint run
            resetPose(client, server, false, 9.0);
            recordThirdPersonRun(client, out, "tp-run", completed, total);

            // Third-person shoot + reload
            resetPose(client, server, false, 6.0);
            setThirdPersonView(client, HOME.add(2.05, 1.42, 2.15), HOME.add(0, 1.02, 0.35));
            recordShoot(client, out, "tp-shoot", 12, 2, completed, total);
            recordReload(client, out, "tp-reload", 20, completed, total);

            // Third-person Q & E1
            resetPose(client, server, false, 6.0);
            setThirdPersonView(client, HOME.add(2.2, 1.5, 2.2), HOME.add(0, 1.0, 0.4));
            recordSkillQ(client, out, "tp-q-auth", 12, completed, total);

            resetPose(client, server, false, 8.0);
            recordThirdPersonBoost(client, out, "tp-e1-boost", 14, completed, total);

            // Third-person Sky Armor assembly + turnarounds + combat
            resetPose(client, server, false, 3.2);
            setThirdPersonView(client, HOME.add(2.9, 2.15, 3.5), HOME.add(0, 1.55, 0));
            recordArmorAssembly(client, out, "tp-r1-assemble", 24, completed, total);

            // Armor turnarounds (clear dummy so sightlines are clean)
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(3);
            setThirdPersonView(client, HOME.add(1.2, 2.2, 4.4), HOME.add(0, 1.65, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-armor-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-1.1, 2.35, -4.6), HOME.add(0, 1.65, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-armor-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(4.3, 2.2, 1.4), HOME.add(0, 1.65, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-armor-side.png"), completed, total);

            // Armor combat: shoot, Q, W, R
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                LivingEntity dummy = JiarenManager.createPracticeTarget(p);
                if (dummy != null) {
                    dummy.setPos(HOME.add(0, 0, 3.0));
                    dummy.setYRot(180f);
                    dummy.setYHeadRot(180f);
                    dummy.setCustomNameVisible(false);
                }
            });
            client.waitTicks(3);
            setThirdPersonView(client, HOME.add(3.3, 2.35, 3.6), HOME.add(0, 1.55, 0.5));
            recordShoot(client, out, "tp-armor-shoot", 10, 2, completed, total);
            recordArmorSkill(client, out, "tp-armor-q", 0, 14, completed, total);
            recordArmorSkill(client, out, "tp-armor-w", 1, 16, completed, total);
            recordArmorSkill(client, out, "tp-armor-r", 3, 18, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 600);
            System.out.println("[MYRIAD-QINUO-CAPTURE] PASS: wrote " + expected + " frames to " + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                OrbitRifleView.interrupt();
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
                mc.options.setCameraType(originalCamera);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                if (mc.gui.hud.isHidden() != originalHudHidden) mc.gui.hud.toggle();
            });
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(player);
                JiarenManager.clearOwned(player);
            });
        }
    }

    private static void setupBuild(ServerPlayer p, boolean fort) {
        var data = PlayerDataProvider.get(p);
        data.setLevel(12);
        data.setMana(700);
        data.refundAllSkillPointsForTraining();
        data.setSkillLevel(FirstGroupSkills.node("qinuo", 0).getId(), 3);
        data.setSkillLevel(FirstGroupSkills.node("qinuo", 2).getId(), 3);
        data.setSkillLevel(FirstGroupSkills.node("qinuo", 3).getId(), 3);
        data.setSkillLevel(FirstGroupSkills.node("qinuo", 4).getId(), 4);
        data.setSkillLevel(FirstGroupSkills.node("qinuo", fort ? 7 : 6).getId(), 2);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("qinuo", i).getId(), 0);
        }
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean fort, double dummyDist) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, fort);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            LivingEntity dummy = JiarenManager.createPracticeTarget(p);
            if (dummy != null) {
                dummy.setPos(HOME.add(0, 0, dummyDist));
                dummy.setYRot(180f);
                dummy.setYHeadRot(180f);
                dummy.setCustomNameVisible(false);
            }
            PlayerDataProvider.syncToClient(p);
        });
        client.runOnClient(mc -> OrbitRifleView.interrupt());
        client.waitFor(mc -> QinuoClient.view() != null && QinuoClient.view().mode() == 0, 80);
        client.waitTicks(4);
    }

    private static void aim(TestServerContext server, float yaw, float pitch) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(p.getX(), p.getY(), p.getZ(), yaw, pitch);
        });
    }

    private static void deployDrone(ClientGameTestContext client, TestServerContext server, float yaw, float pitch) {
        int before = client.computeOnClient(mc -> QinuoClient.view() == null ? -1 : QinuoClient.view().gun());
        aim(server, yaw, pitch);
        client.waitTicks(3);
        client.runOnClient(mc -> QinuoClient.press(1));
        client.waitTicks(1);
        client.runOnClient(mc -> QinuoClient.press(6));
        client.waitFor(mc -> QinuoClient.view() != null && QinuoClient.view().gun() != before, 40);
        client.waitTicks(4);
    }

    private static void setHand(ClientGameTestContext client, HumanoidArm arm) {
        client.runOnClient(mc -> {
            mc.options.mainHand().set(arm);
            mc.options.broadcastOptions();
        });
        client.waitFor(mc -> mc.player != null && mc.player.getMainArm() == arm, 60);
    }

    private static void setThirdPersonView(ClientGameTestContext client, Vec3 eye, Vec3 target) {
        Vec3 look = target.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
        float pitch = (float) -Math.toDegrees(Math.asin(look.y / Math.max(1e-5, look.length())));
        client.runOnClient(mc -> TrainingCamera.view = new TrainingCamera.View(eye, yaw, pitch));
    }

    private static void snap(ClientGameTestContext client, Path file, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> TrainingCamera.capture(mc, 0.5f, file, completed));
        total[0]++;
    }

    private static void stepSubFrames(ClientGameTestContext client, Path out, String prefix,
                                      int tickIdx, AtomicInteger completed, int[] total) {
        client.waitTicks(1);
        int base = tickIdx * 2;
        client.runOnClient(mc -> {
            TrainingCamera.capture(mc, 0.25f, out.resolve("%s-%03d.png".formatted(prefix, base)), completed);
            TrainingCamera.capture(mc, 0.75f, out.resolve("%s-%03d.png".formatted(prefix, base + 1)), completed);
        });
        total[0] += 2;
    }

    private static void recordShoot(ClientGameTestContext client, Path out, String prefix,
                                    int ticks, int period, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i >= 1 && i < ticks - 4 && (i - 1) % period == 0) {
                client.runOnClient(mc -> QinuoClient.press(5));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordReload(ClientGameTestContext client, Path out, String prefix,
                                     int ticks, AtomicInteger completed, int[] total) {
        // Ensure magazine is not full before triggering manual reload
        client.runOnClient(mc -> QinuoClient.press(5));
        client.waitTicks(3);
        client.runOnClient(mc -> QinuoClient.press(4));
        for (int i = 0; i < ticks; i++) {
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordSkillQ(ClientGameTestContext client, Path out, String prefix,
                                     int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i == 2) client.runOnClient(mc -> QinuoClient.press(0));
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordPulseBoost(ClientGameTestContext client, Path out, String prefix,
                                         int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i == 2) client.runOnClient(mc -> QinuoClient.press(2));
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordThirdPersonBoost(ClientGameTestContext client, Path out, String prefix,
                                               int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i == 2) client.runOnClient(mc -> QinuoClient.press(2));
            Vec3 pos = client.computeOnClient(mc -> mc.player != null ? mc.player.position() : HOME);
            setThirdPersonView(client, pos.add(2.4, 1.5, 1.9), pos.add(0, 1.0, 0.2));
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordArmorAssembly(ClientGameTestContext client, Path out, String prefix,
                                            int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i == 2) client.runOnClient(mc -> QinuoClient.press(3));
            stepSubFrames(client, out, prefix, i, completed, total);
        }
        client.waitFor(mc -> QinuoClient.view() != null && QinuoClient.view().mode() == 3, 60);
    }

    private static void recordArmorSkill(ClientGameTestContext client, Path out, String prefix,
                                         int key, int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i == 2) client.runOnClient(mc -> QinuoClient.press(key));
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int frames, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> OrbitRifleView.inspect());
        int step = Math.max(1, 76 / frames);
        for (int i = 0; i < frames; i++) {
            client.waitTicks(step);
            int idx = i;
            client.runOnClient(mc -> TrainingCamera.capture(mc, 0.5f,
                    out.resolve("%s-%03d.png".formatted(prefix, idx)), completed));
            total[0]++;
        }
    }

    private static void recordThirdPersonRun(ClientGameTestContext client, Path out, String prefix,
                                             AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(true);
            if (mc.player != null) mc.player.setSprinting(true);
        });
        try {
            for (int i = 0; i < 14; i++) {
                Vec3 pos = client.computeOnClient(mc -> mc.player != null ? mc.player.position() : HOME);
                setThirdPersonView(client, pos.add(2.3, 1.42, 1.7), pos.add(0, 1.0, 0.2));
                stepSubFrames(client, out, prefix, i, completed, total);
            }
        } finally {
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
            });
        }
    }
}
