package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.client.firstperson.blade.JadeSwordView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.combat.BasicAttackSystem;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame capture for Lingyuan (御剑宗师·凌渊):
 * records full first-person (right & left hand, sprint, sprint-to-attack, 3-hit basic combo,
 * Q/W/E-A/E-B/R-A+recast/R-B, inspect) and third-person (front/back/side/left/grip-closeup,
 * sprint, full kit, inspect) at deterministic camera angles.
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class LingyuanPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private LingyuanPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_LINGYUAN_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/lingyuan-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.LINGYUAN);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "lingyuan".equals(ClientDataHolder.characterId()), 120);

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
            resetPose(client, server, false, false, 2.2, 0);
            client.waitTicks(8);
            snap(client, out.resolve("fp-idle-right.png"), completed, total);

            for (int k = 0; k < 10; k++) {
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                client.waitTicks(1);
            }
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(true);
            });
            snap(client, out.resolve("fp-sprint.png"), completed, total);
            // Capture immediate sprint-to-attack transition
            triggerBasic(client, server);
            recordTicks(client, out, "fp-sprint-attack", 0, 5, 1, completed, total);
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            resetPose(client, server, false, false, 2.2, 0);

            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-left.png"), completed, total);
            recordInspect(client, out, "fp-inspect-left", 16, 4, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            resetPose(client, server, false, false, 2.2, 0);
            recordBasicCombo(client, server, out, "fp-basic", completed, total);

            resetPose(client, server, false, false, 5.0, 0);
            recordQ(client, server, out, "fp-q", completed, total);

            resetPose(client, server, false, false, 4.0, 3);
            recordW(client, server, out, "fp-w", completed, total);

            resetPose(client, server, false, false, 6.5, 0);
            recordEA(client, server, out, "fp-ea", completed, total);

            resetPose(client, server, true, false, 7.0, 0);
            recordEB(client, server, out, "fp-eb", completed, total);

            resetPose(client, server, false, false, 7.0, 2);
            recordRA(client, server, out, "fp-ra", completed, total);

            resetPose(client, server, false, true, 8.0, 3);
            recordRB(client, server, out, "fp-rb", completed, total);

            resetPose(client, server, false, false, 0.0, 2);
            recordInspect(client, out, "fp-inspect-right", 18, 4, completed, total);

            // =================================================================
            // PART 2: THIRD-PERSON — ALL ANGLES, GRIP CLOSE-UP, & FULL KIT
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, 0.0, 0);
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

            // Dedicated grip & wrist anatomy close-up
            setThirdPersonView(client, HOME.add(-1.15, 1.08, 1.18), HOME.add(-0.26, 0.96, 0.22));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            setThirdPersonView(client, HOME.add(2.25, 1.34, 1.65), HOME.add(0, 1.00, 0));
            for (int k = 0; k < 10; k++) {
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                client.waitTicks(1);
            }
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(true);
            });
            snap(client, out.resolve("tp-sprint.png"), completed, total);
            setThirdPersonView(client, HOME.add(-1.35, 1.45, -2.20), HOME.add(0, 1.00, 0));
            for (int k = 0; k < 2; k++) {
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                client.waitTicks(1);
            }
            snap(client, out.resolve("tp-sprint-back.png"), completed, total);
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            client.waitTicks(4);

            resetPose(client, server, false, false, 2.2, 0);
            setThirdPersonView(client, HOME.add(-2.15, 1.46, 2.15), HOME.add(0, 1.04, 0.35));
            recordBasicCombo(client, server, out, "tp-basic", completed, total);

            resetPose(client, server, false, false, 5.0, 0);
            setThirdPersonView(client, HOME.add(-2.65, 1.56, 3.35), HOME.add(0, 1.04, 2.40));
            recordQ(client, server, out, "tp-q", completed, total);

            resetPose(client, server, false, false, 4.0, 3);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.25), HOME.add(0, 1.04, 0.25));
            recordW(client, server, out, "tp-w", completed, total);

            resetPose(client, server, false, false, 6.5, 0);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.25), HOME.add(0, 1.04, 0.45));
            recordEA(client, server, out, "tp-ea", completed, total);

            resetPose(client, server, true, false, 7.0, 0);
            setThirdPersonView(client, HOME.add(-2.35, 1.54, 2.25), HOME.add(0, 1.04, 0.45));
            recordEB(client, server, out, "tp-eb", completed, total);

            resetPose(client, server, false, false, 7.0, 2);
            setThirdPersonView(client, HOME.add(-2.45, 1.60, 2.45), HOME.add(0, 1.08, 0.35));
            recordRA(client, server, out, "tp-ra", completed, total);

            resetPose(client, server, false, true, 8.0, 3);
            setThirdPersonView(client, HOME.add(-2.65, 1.72, 2.55), HOME.add(0, 1.15, 0.45));
            recordRB(client, server, out, "tp-rb", completed, total);

            resetPose(client, server, false, false, 0.0, 2);
            setThirdPersonView(client, HOME.add(-1.25, 1.40, 2.25), HOME.add(0, 1.04, 0.05));
            recordInspect(client, out, "tp-inspect", 18, 4, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 240);
            System.out.println("[MYRIAD-LINGYUAN-POSE-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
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
                EmbeddedSwords.clear(p);
                BasicAttackSystem.clearFor(p.getUUID());
                JiarenManager.clearOwned(p);
            });
        }
    }

    private static void setupBuild(ServerPlayer player, boolean useEB, boolean useRB) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("lingyuan", i).getId(), 0);
        data.setSkillLevel("g2_lingyuan_pa", 1);
        data.setSkillLevel("g2_lingyuan_n1", 1);
        data.setSkillLevel("g2_lingyuan_n2", 1);
        data.setSkillLevel(useEB ? "g2_lingyuan_mb" : "g2_lingyuan_ma", 1);
        data.setSkillLevel(useRB ? "g2_lingyuan_ub" : "g2_lingyuan_ua", 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("lingyuan", i).getId(), 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client,
                                  net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                  boolean useEB, boolean useRB, double dummyDist, int embeddedCount) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            EmbeddedSwords.clear(p);
            BasicAttackSystem.clearFor(p.getUUID());
            ModShieldSystem.clearFor(p);
            PlayerDataProvider.get(p).setModShield(0f);
            p.setAbsorptionAmount(0f);
            JiarenManager.clearOwned(p);
            setupBuild(p, useEB, useRB);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            for (int i = 0; i < embeddedCount; i++) {
                double ang = (i - (embeddedCount - 1) * 0.5) * 0.65;
                EmbeddedSwords.embed(p, HOME.add(Math.sin(ang) * 4.5, 0, Math.cos(ang) * 4.8), HOME);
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
        client.runOnClient(mc -> JadeSwordView.reset());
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

    private static void triggerBasic(ClientGameTestContext client,
                                     net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server) {
        client.runOnClient(JadeSwordView::attack);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            BasicAttackSystem.clearFor(p.getUUID());
            try {
                var recovery = LivingEntity.class.getDeclaredField("attackStrengthTicker");
                recovery.setAccessible(true);
                recovery.setInt(p, 200);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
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

    private static void recordBasicCombo(ClientGameTestContext client,
                                         net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                         Path out, String prefix, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int hit = 0; hit < 3; hit++) {
            triggerBasic(client, server);
            recordTicks(client, out, prefix, idx, 8, 1, completed, total);
            idx += 8;
        }
        recordTicks(client, out, prefix, idx, 4, 1, completed, total);
    }

    private static void recordQ(ClientGameTestContext client,
                                net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 2));
        });
        recordTicks(client, out, prefix, 0, 11, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client,
                                net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 3));
        });
        recordTicks(client, out, prefix, 0, 11, 1, completed, total);
    }

    private static void recordEA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 4));
        });
        recordTicks(client, out, prefix, 0, 14, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 18f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 5));
        });
        recordTicks(client, out, prefix, 0, 4, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 10, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 18f);
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 6));
        });
        recordTicks(client, out, prefix, 0, 4, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 10, 1, completed, total);
        client.waitTicks(8);
        // Trigger R-A recast (converge all swords!)
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 6));
        });
        recordTicks(client, out, prefix, 14, 10, 1, completed, total);
    }

    private static void recordRB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("lingyuan", 7));
        });
        // 24t gather + 6t chop + 6t impact follow-through (sample every 2 ticks = 18 frames)
        recordTicks(client, out, prefix, 0, 18, 2, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> JadeSwordView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
