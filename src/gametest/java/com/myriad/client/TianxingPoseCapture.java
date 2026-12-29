package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.client.firstperson.blade.ThunderBladeView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.combat.BasicAttackSystem;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame-sequence capture for Tianxing (雷部·天刑):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (grip, sprint, full kit, left-hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class TianxingPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private TianxingPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_TIANXING_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/tianxing-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.TIANXING);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "tianxing".equals(ClientDataHolder.characterId()), 120);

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
            // PART 1: FIRST-PERSON — CONTINUOUS SEQUENCES FOR VIDEO REVIEW
            // =================================================================
            resetPose(client, server, false, false, false, 2.3, 0, false);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Continuous sprint (10t, server+client synced) -> immediate sprint-to-attack hit + post-hit settle (16t)
            for (int k = 0; k < 10; k++) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                snap(client, out.resolve(String.format("fp-sprint-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            triggerBasic(client, server);
            for (int k = 0; k < 16; k++) {
                if (k >= 1) {
                    server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
                    client.runOnClient(mc -> {
                        if (mc.player != null) mc.player.setSprinting(false);
                    });
                }
                snap(client, out.resolve(String.format("fp-sprint-attack-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }

            // 3-hit basic combo hitting dummy + 12t post-hit settle (catches vanilla equipProgress drop!)
            resetPose(client, server, false, false, false, 2.3, 0, false);
            recordBasicCombo(client, server, out, "fp-basic", completed, total);

            // Q: Thunder Blink (闪雷)
            resetPose(client, server, false, false, false, 6.0, 0, false);
            recordQ(client, server, out, "fp-q", completed, total);

            // W: Thunder Arc (雷电劫, 6t windup + 10t release)
            resetPose(client, server, false, false, false, 6.0, 1, false);
            recordW(client, server, out, "fp-w", completed, total);

            // E-A: Thunder Guard (天雷护体)
            resetPose(client, server, false, false, false, 3.8, 1, false);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Thunder Slash (斩雷, 10t windup + 10t slash release)
            resetPose(client, server, true, false, false, 6.5, 1, false);
            recordEB(client, server, out, "fp-eb", completed, total);

            // R-A: Nine Thunder (九天神雷, point aim + confirm fire)
            resetPose(client, server, false, false, false, 6.5, 1, false);
            recordRA(client, server, out, "fp-ra", completed, total);

            // R-B: Thunder Judgment (雷霆裁决, 12t windup + 12t cleave release)
            resetPose(client, server, false, true, false, 4.5, 2, false);
            recordRB(client, server, out, "fp-rb", completed, total);

            // Right-hand inspect (with 2 PA stacks + PB resonance + 2 wedges for mechanism linkage)
            resetPose(client, server, false, false, true, 0.0, 2, true);
            recordInspect(client, out, "fp-inspect-right", 30, 2, completed, total);

            // Left-hand idle + basic combo + inspect
            setHand(client, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 2.3, 1, false);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasicCombo(client, server, out, "fp-basic-left", completed, total);
            resetPose(client, server, false, false, true, 0.0, 2, true);
            recordInspect(client, out, "fp-inspect-left", 22, 3, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON — CLOSE-UPS & CONTINUOUS ACTION SEQUENCES
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, false, 0.0, 1, false);
            client.waitTicks(6);

            setThirdPersonView(client, HOME.add(0.45, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-1.45, 1.50, -2.65), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.75, 1.34, 1.05), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // Dedicated grip & wrist anatomy close-up (tight on right fist + sword hilt/blade edge)
            setThirdPersonView(client, HOME.add(-1.22, 1.02, 1.24), HOME.add(-0.24, 0.88, 0.16));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Third-person continuous sprint (side + back, server+client synced)
            setThirdPersonView(client, HOME.add(2.35, 1.34, 1.55), HOME.add(0, 1.00, 0));
            for (int k = 0; k < 12; k++) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                snap(client, out.resolve(String.format("tp-sprint-side-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            setThirdPersonView(client, HOME.add(-1.35, 1.45, -2.30), HOME.add(0, 1.00, 0));
            for (int k = 0; k < 10; k++) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                snap(client, out.resolve(String.format("tp-sprint-back-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            client.waitTicks(4);

            // Third-person 3-hit basic combo
            resetPose(client, server, false, false, false, 2.3, 0, false);
            setThirdPersonView(client, HOME.add(-2.15, 1.46, 2.25), HOME.add(0, 1.02, 0.35));
            recordBasicCombo(client, server, out, "tp-basic", completed, total);

            // Third-person Q (blink forward; frame landing zone clearly)
            resetPose(client, server, false, false, false, 6.0, 0, false);
            setThirdPersonView(client, HOME.add(-2.40, 1.65, 7.60), HOME.add(0, 1.02, 5.20));
            recordQ(client, server, out, "tp-q", completed, total);

            // Third-person W (windup + release)
            resetPose(client, server, false, false, false, 6.0, 1, false);
            setThirdPersonView(client, HOME.add(-2.35, 1.48, 2.35), HOME.add(0, 1.02, 0.50));
            recordW(client, server, out, "tp-w", completed, total);

            // Third-person E-A (Thunder Guard)
            resetPose(client, server, false, false, false, 3.8, 1, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.25), HOME.add(0, 1.02, 0.25));
            recordEA(client, server, out, "tp-ea", completed, total);

            // Third-person E-B (Thunder Slash windup + release)
            resetPose(client, server, true, false, false, 6.5, 1, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.50, 2.45), HOME.add(0, 1.02, 0.45));
            recordEB(client, server, out, "tp-eb", completed, total);

            // Third-person R-A (Nine Thunder aim + calldown)
            resetPose(client, server, false, false, false, 6.5, 1, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.52, 2.35), HOME.add(0, 1.02, 0.40));
            recordRA(client, server, out, "tp-ra", completed, total);

            // Third-person R-B (Thunder Judgment windup + 120-deg cleave)
            resetPose(client, server, false, true, false, 4.5, 2, false);
            setThirdPersonView(client, HOME.add(-2.65, 1.58, 2.55), HOME.add(0, 1.02, 0.45));
            recordRB(client, server, out, "tp-rb", completed, total);

            // Third-person Inspect
            resetPose(client, server, false, false, true, 0.0, 2, true);
            setThirdPersonView(client, HOME.add(-1.35, 1.38, 2.20), HOME.add(0, 1.02, 0.05));
            recordInspect(client, out, "tp-inspect", 22, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 300);
            System.out.println("[MYRIAD-TIANXING-POSE-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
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
                ThunderCircuit.clear(p);
                BasicAttackSystem.clearFor(p.getUUID());
                JiarenManager.clearOwned(p);
            });
        }
    }

    private static void setupBuild(ServerPlayer player, boolean useEB, boolean useRB, boolean usePB) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("tianxing", i).getId(), 0);
        data.setSkillLevel(usePB ? "g1_tianxing_pb" : "g1_tianxing_pa", 1);
        data.setSkillLevel("g1_tianxing_n1", 1);
        data.setSkillLevel("g1_tianxing_n2", 1);
        data.setSkillLevel(useEB ? "g1_tianxing_mb" : "g1_tianxing_ma", 1);
        data.setSkillLevel(useRB ? "g1_tianxing_ub" : "g1_tianxing_ua", 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("tianxing", i).getId(), 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean useEB, boolean useRB, boolean usePB,
                                  double dummyDist, int wedgeCount, boolean resonancePrimed) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            ThunderCircuit.clear(p);
            BasicAttackSystem.clearFor(p.getUUID());
            JiarenManager.clearOwned(p);
            setupBuild(p, useEB, useRB, usePB);
            var data = PlayerDataProvider.get(p);
            data.setBuff(ThunderCircuit.PA_STACKS_KEY, resonancePrimed ? 2 : 0);
            data.setBuff("g1_tianxing_pb", resonancePrimed ? 80 : 0);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            for (int i = 0; i < wedgeCount; i++) {
                double sx = (i == 0 ? -2.2 : 2.2);
                ThunderCircuit.plantWedge(p, HOME.add(sx, 0, 2.8), HOME);
            }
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
        client.runOnClient(mc -> ThunderBladeView.reset());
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

    private static void setAttackStrengthFull(LivingEntity entity) {
        try {
            var recovery = LivingEntity.class.getDeclaredField("attackStrengthTicker");
            recovery.setAccessible(true);
            recovery.setInt(entity, 200);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void triggerBasic(ClientGameTestContext client, TestServerContext server) {
        client.runOnClient(mc -> {
            if (mc.player != null) {
                setAttackStrengthFull(mc.player);
                ThunderBladeView.attack(mc);
            }
        });
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            BasicAttackSystem.clearFor(p.getUUID());
            setAttackStrengthFull(p);
            var targets = p.level().getEntitiesOfClass(LivingEntity.class,
                    p.getBoundingBox().inflate(4.5), e -> e != p && e.isAlive());
            if (!targets.isEmpty()) {
                var target = targets.getFirst();
                target.damageCooldownTime = 0;
                p.attack(target);
                p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
            }
        });
    }

    private static void recordBasicCombo(ClientGameTestContext client, TestServerContext server,
                                         Path out, String prefix, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int hit = 0; hit < 3; hit++) {
            triggerBasic(client, server);
            recordTicks(client, out, prefix, idx, 9, 1, completed, total);
            idx += 9;
        }
        // Record 12 ticks after 3rd hit to catch any post-hit equipProgress drop/rise
        recordTicks(client, out, prefix, idx, 12, 1, completed, total);
    }

    private static void recordQ(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 12f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("tianxing", 2));
        });
        recordTicks(client, out, prefix, 0, 14, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("tianxing", 3));
        });
        // 6t windup + 10t release
        recordTicks(client, out, prefix, 0, 16, 1, completed, total);
    }

    private static void recordEA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("tianxing", 4));
        });
        recordTicks(client, out, prefix, 0, 15, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("tianxing", 5));
        });
        // 10t windup + 10t slash release
        recordTicks(client, out, prefix, 0, 20, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 15f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("tianxing", 6));
        });
        recordTicks(client, out, prefix, 0, 5, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 5, 12, 1, completed, total);
    }

    private static void recordRB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("tianxing", 7));
        });
        // 12t windup + 12t cleave release
        recordTicks(client, out, prefix, 0, 24, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> ThunderBladeView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
