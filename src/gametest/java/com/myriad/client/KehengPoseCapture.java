package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.keheng.KehengBasic;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.TimeTheft;
import com.myriad.client.firstperson.ranged.KehengHeldView;
import com.myriad.client.firstperson.ranged.KehengView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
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
 * Opt-in synthetic client frame-sequence capture for Keheng (时律·刻衡 / hengke):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (grip, sprint, waist, full kit, left-hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class KehengPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private KehengPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_KEHENG_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/keheng-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.KEHENG);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null
                && "keheng".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.HENGKE.get()), 120);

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
                Option.KEHENG_COSMETICS.set(1);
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
            resetPose(client, server, false, false, false, 0.0, false);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Sprint (10t via live forward+sprint keys) -> immediate sprint-to-basic lunge (12t)
            resetPose(client, server, false, false, false, 0.0, false);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                snap(client, out.resolve(String.format("fp-sprint-%02d.png", k)), completed, total);
            }
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                KehengView.attack(mc);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                KehengBasic.swing(p);
            });
            recordTicks(client, out, "fp-sprint-attack", 0, 14, 1, completed, total);

            // Basic attack 2-thrust sequence (with close dummy for hit-stop & post-recovery dip check)
            resetPose(client, server, false, false, false, 3.0, false);
            recordBasicCombo(client, server, out, "fp-basic", 2, completed, total);

            // Q: Delayed Needle (windup 4t + thrust 6t + recover 6t)
            resetPose(client, server, false, false, false, 6.0, false);
            recordQ(client, server, out, "fp-q", completed, total);

            // W: Offbeat Step (directional dash + relax)
            resetPose(client, server, false, false, false, 0.0, false);
            recordW(client, server, out, "fp-w", completed, total);

            // E-A: Delayed Boundary (aim + confirm release)
            resetPose(client, server, false, false, false, 0.0, false);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Following Second (windup + sustained follow + settle)
            resetPose(client, server, false, true, false, 0.0, false);
            recordEB(client, server, out, "fp-eb", completed, total);

            // R-A: Beyond One Second (aim + confirm dome release)
            resetPose(client, server, false, false, false, 0.0, true);
            recordRA(client, server, out, "fp-ra", completed, total);

            // R-B: Final Penetration (16t channel + 8t aimed corridor thrust)
            resetPose(client, server, false, false, true, 6.0, false);
            recordRB(client, server, out, "fp-rb", completed, total);

            // Right-hand inspect (with 3 marks + follow + theft live linkage)
            resetPose(client, server, false, false, false, 0.0, true);
            recordInspect(client, out, "fp-inspect-right", 36, 2, completed, total);

            // Left-hand mirror: idle + basic + inspect
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 3.0, false);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasicCombo(client, server, out, "fp-basic-left", 1, completed, total);
            resetPose(client, server, false, false, false, 0.0, true);
            recordInspect(client, out, "fp-inspect-left", 18, 4, completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON — VIDEO SEQUENCES + ANATOMICAL CLOSE-UPS
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            client.waitTicks(4);

            // Static TP views: Idle front/back/side + grip close-up + chronometric marks back
            resetPose(client, server, false, false, false, 0.0, false);
            setThirdPersonView(client, HOME.add(-0.75, 1.38, 2.65), HOME.add(0, 1.00, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(0.45, 1.48, -2.65), HOME.add(0, 1.04, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(-2.50, 1.28, 0.50), HOME.add(0, 1.00, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // High-res right-hand grip close-up
            setThirdPersonView(client, HOME.add(-1.12, 1.10, 0.92), HOME.add(-0.32, 0.94, 0.16));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // High-chrono garb back view (3 marks + follow + theft)
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(0.45, 1.48, -2.75), HOME.add(0, 1.04, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-chrono-back.png"), completed, total);

            // Left-hand TP idle
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 0.0, false);
            setThirdPersonView(client, HOME.add(0.75, 1.38, 2.65), HOME.add(0, 1.00, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // TP Sprint (side-front + back-quarter + waist close-up) -> Sprint-to-attack
            resetPose(client, server, false, false, false, 0.0, false);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-2.20, 1.34, 1.50), pos.add(0, 0.95, 0.15));
                snap(client, out.resolve(String.format("tp-sprint-side-%02d.png", k)), completed, total);
            }
            for (int k = 0; k < 6; k++) {
                client.waitTicks(1);
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.60, 1.44, -2.10), pos.add(0, 1.00, 0.10));
                snap(client, out.resolve(String.format("tp-sprint-back-%02d.png", k)), completed, total);
            }
            {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.38, 1.04, 0.68), pos.add(0, 0.86, 0.08));
                snap(client, out.resolve("tp-sprint-waist-closeup.png"), completed, total);
            }
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                KehengView.attack(mc);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                KehengBasic.swing(p);
            });
            for (int k = 0; k < 12; k++) {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.95, 1.38, 1.90), pos.add(0, 1.00, 0.15));
                snap(client, out.resolve(String.format("tp-sprint-attack-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }

            // TP Basic 2-thrust combo
            resetPose(client, server, false, false, false, 3.0, false);
            setThirdPersonView(client, HOME.add(-2.15, 1.42, 2.20), HOME.add(0, 1.00, 0.30));
            recordBasicCombo(client, server, out, "tp-basic", 2, completed, total);

            // TP Q: Delayed Needle
            resetPose(client, server, false, false, false, 6.0, false);
            setThirdPersonView(client, HOME.add(-2.20, 1.44, 2.30), HOME.add(0, 1.02, 0.30));
            recordQ(client, server, out, "tp-q", completed, total);

            // TP W: Offbeat Step (dynamic camera follows player dash)
            resetPose(client, server, false, false, false, 0.0, false);
            recordWTp(client, server, out, "tp-w", completed, total);

            // TP E-A: Delayed Boundary
            resetPose(client, server, false, false, false, 0.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.46, 2.35), HOME.add(0, 1.02, 0.25));
            recordEA(client, server, out, "tp-ea", completed, total);

            // TP E-B: Following Second
            resetPose(client, server, false, true, false, 0.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.46, 2.35), HOME.add(0, 1.02, 0.25));
            recordEB(client, server, out, "tp-eb", completed, total);

            // TP R-A: Beyond One Second
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(-2.35, 1.50, 2.45), HOME.add(0, 1.05, 0.25));
            recordRA(client, server, out, "tp-ra", completed, total);

            // TP R-B: Final Penetration (16t channel + 8t corridor thrust)
            resetPose(client, server, false, false, true, 6.0, false);
            setThirdPersonView(client, HOME.add(-2.30, 1.44, 2.40), HOME.add(0, 1.04, 0.30));
            recordRB(client, server, out, "tp-rb", completed, total);

            // TP Inspect (F5)
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(-1.58, 1.36, 2.02), HOME.add(0, 1.02, 0.10));
            recordInspect(client, out, "tp-inspect", 24, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() >= expected, 240);
            System.out.println("[MYRIAD-KEHENG-POSE-CAPTURE] PASS: frames=" + completed.get() + " out=" + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                TrainingCamera.view = null;
                mc.options.setCameraType(originalCamera);
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
                if (mc.gui.hud.isHidden() != originalHudHidden) mc.gui.hud.toggle();
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                KehengView.reset();
                KehengHeldView.reset();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                p.setMainArm(originalHand);
                AbilityRuntime.clear(p);
                KehengTimeFields.clear(p);
                TimeTheft.clear(p);
                ModShieldSystem.clearFor(p);
                JiarenManager.clearOwned(p);
                TrainingMode.setNoCooldown(false);
                TrainingMode.setNoMana(false);
                TrainingMode.setEnabled(false);
            });
            client.waitTicks(4);
        }
    }

    private static void setupBuild(ServerPlayer player, boolean pb, boolean eb, boolean rb) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(16);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) {
            data.setSkillLevel(FirstGroupSkills.node("keheng", i).getId(), 0);
        }
        data.setSkillLevel(FirstGroupSkills.node("keheng", pb ? 1 : 0).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("keheng", 2).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("keheng", 3).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("keheng", eb ? 5 : 4).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("keheng", rb ? 7 : 6).getId(), 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("keheng", i).getId(), 0);
        }
        data.setMana(900);
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean pb, boolean eb, boolean rb, double dummyDist, boolean highChrono) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            if (mc.player != null) mc.player.setSprinting(false);
        });
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            KehengTimeFields.clear(p);
            TimeTheft.clear(p);
            ModShieldSystem.clearFor(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, pb, eb, rb);
            var data = PlayerDataProvider.get(p);
            if (highChrono) {
                data.setBuff("g1_keheng_marks", 3);
                data.setBuff("g1_keheng_mark_window", 160);
                data.setBuff("g1_keheng_follow", 160);
                data.setBuff("g1_keheng_graze_mark", 160);
                data.setBuff("g1_keheng_theft_fx", 160);
                data.setBuff("g1_keheng_captured", 4);
            } else {
                data.setBuff("g1_keheng_marks", 0);
                data.setBuff("g1_keheng_mark_window", 0);
                data.setBuff("g1_keheng_follow", 0);
                data.setBuff("g1_keheng_graze_mark", 0);
                data.setBuff("g1_keheng_theft_fx", 0);
                data.setBuff("g1_keheng_captured", 0);
            }
            p.setDeltaMovement(Vec3.ZERO);
            p.setSprinting(false);
            p.setPose(net.minecraft.world.entity.Pose.STANDING);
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
        client.runOnClient(mc -> {
            KehengView.reset();
            KehengHeldView.reset();
        });
        client.waitTicks(6);
    }

    private static void setHand(ClientGameTestContext client, TestServerContext server, HumanoidArm arm) {
        client.runOnClient(mc -> {
            mc.options.mainHand().set(arm);
            mc.options.broadcastOptions();
            if (mc.player != null) mc.player.setMainArm(arm);
        });
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setMainArm(arm));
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

    private static void recordBasicCombo(ClientGameTestContext client, TestServerContext server, Path out,
                                         String prefix, int hits, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int h = 0; h < hits; h++) {
            client.runOnClient(mc -> KehengView.attack(mc));
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                KehengBasic.swing(p);
            });
            int frames = (h == hits - 1) ? 16 : 11;
            recordTicks(client, out, prefix, idx, frames, 1, completed, total);
            idx += frames;
        }
    }

    private static void recordQ(ClientGameTestContext client, TestServerContext server, Path out,
                                String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, 0);
        });
        recordTicks(client, out, prefix, 0, 16, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client, TestServerContext server, Path out,
                                String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, 1);
        });
        recordTicks(client, out, prefix, 0, 12, 1, completed, total);
    }

    private static void recordWTp(ClientGameTestContext client, TestServerContext server, Path out,
                                  String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, 1);
        });
        for (int i = 0; i < 12; i++) {
            Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
            setThirdPersonView(client, pos.add(-2.20, 1.40, 2.20), pos.add(0, 1.00, 0.25));
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, i)), completed, total);
            client.waitTicks(1);
        }
    }

    private static void recordEA(ClientGameTestContext client, TestServerContext server, Path out,
                                 String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 18f);
            SkillSystem.cast(p, 2);
        });
        recordTicks(client, out, prefix, 0, 4, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 12, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client, TestServerContext server, Path out,
                                 String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, 2);
        });
        recordTicks(client, out, prefix, 0, 16, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client, TestServerContext server, Path out,
                                 String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 16f);
            SkillSystem.cast(p, 3);
        });
        recordTicks(client, out, prefix, 0, 4, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 16, 1, completed, total);
    }

    private static void recordRB(ClientGameTestContext client, TestServerContext server, Path out,
                                 String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, 3);
        });
        recordTicks(client, out, prefix, 0, 28, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int frames, int stepTicks, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> KehengView.inspect());
        recordTicks(client, out, prefix, 0, frames, stepTicks, completed, total);
    }
}
