package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieBlade;
import com.myriad.client.firstperson.JieView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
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
 * Opt-in synthetic client frame capture for Jie (听虚·界):
 * records full first-person (right & left hand) and third-person (front/back/side + all basics, skills, inspect)
 * sequences at deterministic camera angles for before/after motion review.
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class JiePoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private JiePoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_JIE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/jie-film");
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
            CharacterActions.chooseCharacter(player, CharacterType.JIE);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "jie".equals(ClientDataHolder.characterId()), 120);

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
            // PART 1: FIRST-PERSON (HUD visible so crosshair clearance is clear)
            // =================================================================
            resetPose(client, server, false, false, 3.0);
            client.waitTicks(12);
            snap(client, out.resolve("fp-idle-right.png"), completed, total);

            // First-person sprint poise
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("fp-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            // Left-hand idle
            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-left.png"), completed, total);

            // Left-hand 3-step basic combo
            recordBasicCombo(client, server, out, "fp-basic-left", completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Right-hand 3-step basic combo (with dummy hit-stop)
            resetPose(client, server, false, false, 2.8);
            recordBasicCombo(client, server, out, "fp-basic", completed, total);

            // Empowered crescent strike (from rift return)
            resetPose(client, server, false, false, 3.4);
            recordEmpoweredBasic(client, server, out, "fp-empowered", completed, total);

            // Q1 Moon Hook + Q2 Shadow Blink Backstab
            resetPose(client, server, false, false, 4.4);
            recordMoonHook(client, server, out, "fp-q-hook", completed, total);

            // W Rift Walk enter -> return
            resetPose(client, server, false, false, 3.2);
            recordRiftWalk(client, server, out, "fp-w-rift", completed, total);

            // E1 Moon Hunt 3-stage combo
            resetPose(client, server, false, false, 2.8);
            recordMoonHunt(client, server, out, "fp-e1-hunt", completed, total);

            // E2 Rift Barrier activation + 3 ranged crescent waves
            resetPose(client, server, true, false, 5.5);
            recordRiftBarrier(client, server, out, "fp-e2-barrier", completed, total);

            // R1 Solitary Sky pose preview (DOME -> FIELD_SHIELD)
            resetPose(client, server, false, false, 3.2);
            recordSolitarySkyPose(client, server, out, "fp-r1-dome", completed, total);

            // R2 Fold Heavens (LINE_READY -> LINE)
            resetPose(client, server, false, true, 4.2);
            recordFoldHeavens(client, server, out, "fp-r2-fold", completed, total);

            // Right-hand & Left-hand Inspect
            resetPose(client, server, false, false, 3.5);
            recordInspect(client, out, "fp-inspect-right", 40, completed, total);
            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            recordInspect(client, out, "fp-inspect-left", 20, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON (HUD hidden, fixed studio angles)
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, 3.0);
            client.waitTicks(10);

            // Static turnaround shots (front, back, side, left-hand front) with clear sightlines (no blocking dummy)
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(3);
            setThirdPersonView(client, HOME.add(0.45, 1.35, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-0.35, 1.45, -2.95), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.75, 1.35, 1.15), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.35, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(4);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Third-person sprint run clip
            resetPose(client, server, false, false, 8.0);
            recordThirdPersonRun(client, server, out, "tp-run", completed, total);

            // Third-person 3-step basic combo + empowered cleave
            resetPose(client, server, false, false, 2.8);
            setThirdPersonView(client, HOME.add(2.2, 1.55, 2.5), HOME.add(0, 1.0, 0.5));
            recordBasicCombo(client, server, out, "tp-basic", completed, total);

            resetPose(client, server, false, false, 3.4);
            setThirdPersonView(client, HOME.add(2.4, 1.55, 2.6), HOME.add(0, 1.0, 0.7));
            recordEmpoweredBasic(client, server, out, "tp-empowered", completed, total);

            // Third-person Q1 + Q2
            resetPose(client, server, false, false, 4.4);
            setThirdPersonView(client, HOME.add(3.6, 2.1, 2.8), HOME.add(0, 1.0, 2.2));
            recordMoonHook(client, server, out, "tp-q-hook", completed, total);

            // Third-person W Rift enter + exit
            resetPose(client, server, false, false, 3.5);
            setThirdPersonView(client, HOME.add(2.4, 1.6, 2.5), HOME.add(0, 1.0, 0.3));
            recordRiftWalk(client, server, out, "tp-w-rift", completed, total);

            // Third-person E1 Moon Hunt 3 stages
            resetPose(client, server, false, false, 2.8);
            setThirdPersonView(client, HOME.add(3.4, 2.1, 2.6), HOME.add(0, 1.0, 1.6));
            recordMoonHunt(client, server, out, "tp-e1-hunt", completed, total);

            // Third-person E2 Rift Barrier + ranged waves
            resetPose(client, server, true, false, 5.5);
            setThirdPersonView(client, HOME.add(2.8, 1.8, 2.6), HOME.add(0, 1.0, 1.4));
            recordRiftBarrier(client, server, out, "tp-e2-barrier", completed, total);

            // Third-person R1 Solitary Sky pose
            resetPose(client, server, false, false, 3.2);
            setThirdPersonView(client, HOME.add(2.4, 1.55, 2.6), HOME.add(0, 1.05, 0.2));
            recordSolitarySkyPose(client, server, out, "tp-r1-dome", completed, total);

            // Third-person R2 Fold Heavens
            resetPose(client, server, false, true, 4.2);
            setThirdPersonView(client, HOME.add(3.6, 2.3, 3.2), HOME.add(0, 1.0, 2.2));
            recordFoldHeavens(client, server, out, "tp-r2-fold", completed, total);

            // Third-person Inspect
            resetPose(client, server, false, false, 3.5);
            setThirdPersonView(client, HOME.add(1.6, 1.4, 2.3), HOME.add(0, 1.15, 0.1));
            recordInspect(client, out, "tp-inspect", 40, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 600);
            System.out.println("[MYRIAD-JIE-CAPTURE] PASS: wrote " + expected + " frames to " + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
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

    private static void setupBuild(ServerPlayer p, boolean e2Barrier, boolean r2Fold) {
        var data = PlayerDataProvider.get(p);
        data.setLevel(12);
        data.setMana(700);
        data.refundAllSkillPointsForTraining();
        data.setSkillLevel(FirstGroupSkills.node("jie", 0).getId(), 3);
        data.setSkillLevel(FirstGroupSkills.node("jie", 2).getId(), 3);
        data.setSkillLevel(FirstGroupSkills.node("jie", 3).getId(), 3);
        data.setSkillLevel(FirstGroupSkills.node("jie", e2Barrier ? 5 : 4).getId(), 4);
        data.setSkillLevel(FirstGroupSkills.node("jie", r2Fold ? 7 : 6).getId(), 2);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("jie", i).getId(), 0);
        }
    }

    private static void resetPose(ClientGameTestContext client,
                                  net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                  boolean e2Barrier, boolean r2Fold, double dummyDist) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, e2Barrier, r2Fold);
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
        client.runOnClient(mc -> JieView.reset());
        client.waitTicks(6);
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

    private static void recordBasicCombo(ClientGameTestContext client,
                                         net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                         Path out, String prefix, AtomicInteger completed, int[] total) {
        // Level-12 Jie basic recovery is ~21 ticks; trigger at ticks 2, 25, 48 so all 3 distinct combo cuts execute cleanly.
        int ticks = 70;
        for (int i = 0; i < ticks; i++) {
            if (i == 2 || i == 25 || i == 48) {
                server.runOnServer(s -> JieBlade.swing(s.getPlayerList().getPlayers().getFirst()));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordEmpoweredBasic(ClientGameTestContext client,
                                             net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                             Path out, String prefix, AtomicInteger completed, int[] total) {
        // Enter W rift quickly and return to trigger genuine empowered crescent state, then swing.
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_W));
        client.waitTicks(8);
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_W));
        client.waitTicks(10);
        for (int i = 0; i < 20; i++) {
            if (i == 3) {
                server.runOnServer(s -> JieBlade.swing(s.getPlayerList().getPlayers().getFirst()));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordMoonHook(ClientGameTestContext client,
                                       net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                       Path out, String prefix, AtomicInteger completed, int[] total) {
        int ticks = 34;
        for (int i = 0; i < ticks; i++) {
            if (i == 2 || i == 16) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_Q));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordRiftWalk(ClientGameTestContext client,
                                       net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                       Path out, String prefix, AtomicInteger completed, int[] total) {
        int ticks = 38;
        for (int i = 0; i < ticks; i++) {
            if (i == 2 || i == 14) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_W));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordMoonHunt(ClientGameTestContext client,
                                       net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                       Path out, String prefix, AtomicInteger completed, int[] total) {
        int ticks = 42;
        for (int i = 0; i < ticks; i++) {
            if (i == 2 || i == 13 || i == 25) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_E));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordRiftBarrier(ClientGameTestContext client,
                                          net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                          Path out, String prefix, AtomicInteger completed, int[] total) {
        int ticks = 54;
        for (int i = 0; i < ticks; i++) {
            if (i == 2) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_E));
            } else if (i == 12 || i == 26 || i == 40) {
                server.runOnServer(s -> JieBlade.swing(s.getPlayerList().getPlayers().getFirst()));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordSolitarySkyPose(ClientGameTestContext client,
                                              net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                              Path out, String prefix, AtomicInteger completed, int[] total) {
        // SolitarySky requires a hostile ServerPlayer; preview the exact pose packets (DOME -> FIELD_SHIELD) in solo training.
        int ticks = 24;
        for (int i = 0; i < ticks; i++) {
            if (i == 2) {
                server.runOnServer(s -> WeaponPosePayload.play(s.getPlayerList().getPlayers().getFirst(), Move.DOME, 14));
            } else if (i == 11) {
                server.runOnServer(s -> WeaponPosePayload.play(s.getPlayerList().getPlayers().getFirst(), Move.FIELD_SHIELD, 60));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordFoldHeavens(ClientGameTestContext client,
                                          net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                          Path out, String prefix, AtomicInteger completed, int[] total) {
        int ticks = 42;
        for (int i = 0; i < ticks; i++) {
            if (i == 2) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_R));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int frames, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> JieView.inspect());
        int step = Math.max(1, 80 / frames);
        for (int i = 0; i < frames; i++) {
            client.waitTicks(step);
            int idx = i;
            client.runOnClient(mc -> TrainingCamera.capture(mc, 0.5f,
                    out.resolve("%s-%03d.png".formatted(prefix, idx)), completed));
            total[0]++;
        }
    }

    private static void recordThirdPersonRun(ClientGameTestContext client,
                                             net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                             Path out, String prefix, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(true);
            if (mc.player != null) mc.player.setSprinting(true);
        });
        try {
            for (int i = 0; i < 16; i++) {
                Vec3 pos = client.computeOnClient(mc -> mc.player != null ? mc.player.position() : HOME);
                setThirdPersonView(client, pos.add(2.3, 1.45, 1.8), pos.add(0, 1.0, 0.2));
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
