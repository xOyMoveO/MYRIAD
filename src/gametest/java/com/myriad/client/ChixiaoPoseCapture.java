package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.firstperson.hand.WarSpiritHandView;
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
 * Opt-in synthetic client frame-sequence capture for Chixiao (破军·赤霄 / chixiao_blade):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (grip, sprint, waist, full kit, left-hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class ChixiaoPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);
    private static LivingEntity currentDummy;

    private ChixiaoPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_CHIXIAO_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/chixiao-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.CHIXIAO);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null
                && "chixiao".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.CHIXIAO_BLADE.get()), 120);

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
            resetPose(client, server, false, false, false, 0.0, 100);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Sprint (10t via live forward+sprint keys) -> immediate sprint-to-basic attack (10t)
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
                WarSpiritHandView.attack(mc);
            });
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            recordTicks(client, out, "fp-sprint-attack", 0, 10, 1, completed, total);

            // Basic attack 3-hit heavy dao combo
            resetPose(client, server, false, false, false, 2.2, 60);
            recordBasicCombo(client, server, out, "fp-basic", 3, completed, total);

            // Q: Mountain Cleave (4t windup + cleave + settle)
            resetPose(client, server, false, false, false, 3.2, 75);
            recordQ(client, server, out, "fp-q", completed, total);

            // W: Soul Pursuit (6t dash + stomp finish)
            resetPose(client, server, false, false, false, 5.5, 50);
            recordW(client, server, out, "fp-w", false, completed, total);

            // E-A: Crimson Parry (16t brace + follow-through counterwave)
            resetPose(client, server, false, false, false, 3.5, 100);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Rending Wave (full 100 Valor wave)
            resetPose(client, server, false, true, false, 6.0, 100);
            recordEB(client, server, out, "fp-eb", completed, total);

            // R-A: Unreturning Leap (selection aim + parabolic leap + landing slam)
            resetPose(client, server, false, false, false, 7.0, 100);
            recordRA(client, server, out, "fp-ra", false, completed, total);

            // R-B: War Blade (War God roar + empowered heavy cleave)
            resetPose(client, server, false, false, true, 2.5, 60);
            recordRB(client, server, out, "fp-rb", completed, total);

            // Inspect (Right, 100 Valor lock-by-lock ignition)
            resetPose(client, server, false, false, false, 0.0, 100);
            recordInspect(client, out, "fp-inspect-right", 22, 3, completed, total);

            // Left main hand: Idle + Basic 2-hit + Inspect
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 2.2, 100);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasicCombo(client, server, out, "fp-basic-left", 2, completed, total);
            resetPose(client, server, false, false, false, 0.0, 100);
            recordInspect(client, out, "fp-inspect-left", 16, 4, completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON — CONTINUOUS SEQUENCES + ANATOMICAL CLOSE-UPS
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });

            // Idle stills + grip close-up + left hand
            resetPose(client, server, false, false, false, 0.0, 100);
            setThirdPersonView(client, HOME.add(-1.60, 1.48, 2.40), HOME.add(0, 1.05, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(1.40, 1.56, -2.35), HOME.add(0, 1.08, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(-2.50, 1.40, 0.25), HOME.add(0, 1.05, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // High-res right-hand dao grip & arm clearance close-up
            setThirdPersonView(client, HOME.add(-1.18, 1.18, 1.18), HOME.add(-0.24, 0.96, 0.14));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // Left-hand idle
            setHand(client, server, HumanoidArm.LEFT);
            client.waitTicks(4);
            setThirdPersonView(client, HOME.add(1.60, 1.48, 2.40), HOME.add(0, 1.05, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // Sprint side + back (live sprint keys so LocalPlayer.aiStep sustains real sprint & stride)
            resetPose(client, server, false, false, false, 0.0, 60);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                Vec3 cur = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, cur.add(-2.45, 1.44, 0.55), cur.add(0, 1.04, 0.10));
                snap(client, out.resolve(String.format("tp-sprint-side-%02d.png", k)), completed, total);
            }
            for (int k = 0; k < 8; k++) {
                client.waitTicks(1);
                Vec3 cur = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, cur.add(1.45, 1.58, -2.40), cur.add(0, 1.08, 0.10));
                snap(client, out.resolve(String.format("tp-sprint-back-%02d.png", k)), completed, total);
            }
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
            });

            // Sprint -> Immediate Basic Attack transition (live sprint keys -> attack)
            resetPose(client, server, false, false, false, 4.2, 60);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            for (int k = 0; k < 4; k++) {
                client.waitTicks(1);
                Vec3 cur = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, cur.add(-2.15, 1.46, 2.10), cur.add(0, 1.04, 0.20));
                snap(client, out.resolve(String.format("tp-sprint-attack-%02d.png", k)), completed, total);
            }
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                WarSpiritHandView.attack(mc);
            });
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            recordTicks(client, out, "tp-sprint-attack", 4, 10, 1, completed, total);

            // Third-person Basic 3-hit combo
            resetPose(client, server, false, false, false, 2.4, 60);
            setThirdPersonView(client, HOME.add(-2.15, 1.46, 2.25), HOME.add(0, 1.04, 0.25));
            recordBasicCombo(client, server, out, "tp-basic", 3, completed, total);

            // Third-person Q: Mountain Cleave
            resetPose(client, server, false, false, false, 3.2, 80);
            setThirdPersonView(client, HOME.add(-2.25, 1.50, 2.35), HOME.add(0, 1.08, 0.30));
            recordQ(client, server, out, "tp-q", completed, total);

            // Third-person W: Soul Pursuit (camera tracks player dash)
            resetPose(client, server, false, false, false, 5.5, 50);
            recordW(client, server, out, "tp-w", true, completed, total);

            // Third-person E-A: Crimson Parry + waist/two-hand brace close-up
            resetPose(client, server, false, false, false, 3.5, 100);
            setThirdPersonView(client, HOME.add(-2.20, 1.46, 2.35), HOME.add(0, 1.05, 0.30));
            recordEA(client, server, out, "tp-ea", completed, total);

            // Dedicated brace waist/two-hand close-up mid-brace
            resetPose(client, server, false, false, false, 3.5, 100);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                PlayerDataProvider.get(p).setCooldown("g2_chixiao_ma", 0);
                SkillSystem.cast(p, CharacterType.SLOT_E);
            });
            setThirdPersonView(client, HOME.add(-1.26, 1.10, 1.32), HOME.add(0, 0.90, 0.08));
            client.waitTicks(5);
            snap(client, out.resolve("tp-ea-waist-closeup.png"), completed, total);

            // Third-person E-B: Rending Wave
            resetPose(client, server, false, true, false, 6.0, 100);
            setThirdPersonView(client, HOME.add(-2.30, 1.48, 2.35), HOME.add(0, 1.06, 0.35));
            recordEB(client, server, out, "tp-eb", completed, total);

            // Third-person R-A: Unreturning Leap (camera tracks arc)
            resetPose(client, server, false, false, false, 7.0, 100);
            recordRA(client, server, out, "tp-ra", true, completed, total);

            // Third-person R-B: War Blade (War God form + wings + cleave)
            resetPose(client, server, false, false, true, 2.8, 65);
            setThirdPersonView(client, HOME.add(-2.45, 1.56, 2.45), HOME.add(0, 1.08, 0.30));
            recordRB(client, server, out, "tp-rb", completed, total);

            // Third-person Inspect
            resetPose(client, server, false, false, false, 0.0, 100);
            setThirdPersonView(client, HOME.add(-1.48, 1.38, 2.25), HOME.add(0, 1.06, 0.05));
            recordInspect(client, out, "tp-inspect", 22, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 300);
            System.out.println("[MYRIAD-CHIXIAO-POSE-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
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
                p.setMainArm(originalHand);
                AbilityRuntime.clear(p);
                ChixiaoValor.clear(p);
                ModShieldSystem.clearFor(p);
                JiarenManager.clearOwned(p);
            });
        }
    }

    private static void setupBuild(ServerPlayer player, boolean usePB, boolean useEB, boolean useRB) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("chixiao", i).getId(), 0);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", usePB ? 1 : 0).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", 2).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", 3).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", useEB ? 5 : 4).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", useRB ? 7 : 6).getId(), 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("chixiao", i).getId(), 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean usePB, boolean useEB, boolean useRB,
                                  double dummyDist, int valor) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            ChixiaoValor.clear(p);
            ModShieldSystem.clearFor(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, usePB, useEB, useRB);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            ChixiaoValor.setValor(p, valor);
            PlayerDataProvider.syncToClient(p);
        });
        currentDummy = null;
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
                    currentDummy = dummy;
                }
            });
        }
        client.runOnClient(mc -> WarSpiritHandView.reset());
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

    private static void recordBasicCombo(ClientGameTestContext client, TestServerContext server,
                                         Path out, String prefix, int hits, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int h = 0; h < hits; h++) {
            client.runOnClient(mc -> {
                if (mc.player != null) {
                    WarSpiritHandView.attack(mc);
                }
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                var d = currentDummy;
                if (d != null && d.isAlive()) {
                    try {
                        var f = LivingEntity.class.getDeclaredField("attackStrengthTicker");
                        f.setAccessible(true);
                        f.setInt(p, 200);
                    } catch (ReflectiveOperationException ignored) {}
                    p.attack(d);
                    p.swing(net.minecraft.world.InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
                }
            });
            recordTicks(client, out, prefix, idx, 8, 1, completed, total);
            idx += 8;
        }
    }

    private static void recordQ(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g2_chixiao_n1", 0);
            SkillSystem.cast(p, CharacterType.SLOT_Q);
        });
        recordTicks(client, out, prefix, 0, 14, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, boolean trackCamera, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g2_chixiao_n2", 0);
            SkillSystem.cast(p, CharacterType.SLOT_W);
        });
        for (int i = 0; i < 14; i++) {
            if (trackCamera) {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-2.45, 1.50, 2.20), pos.add(0, 1.05, 0.25));
            }
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, i)), completed, total);
            client.waitTicks(1);
        }
    }

    private static void recordEA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g2_chixiao_ma", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 24, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g2_chixiao_mb", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 12, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, boolean trackCamera, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 16f);
            PlayerDataProvider.get(p).setCooldown("g2_chixiao_ua", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
        });
        for (int i = 0; i < 4; i++) {
            if (trackCamera) {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-2.60, 1.60, 2.40), pos.add(0, 1.08, 0.35));
            }
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, i)), completed, total);
            client.waitTicks(1);
        }
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        for (int i = 4; i < 24; i++) {
            if (trackCamera) {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-3.00, 1.75, 2.80), pos.add(0, 1.15, 0.30));
            }
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, i)), completed, total);
            client.waitTicks(1);
        }
    }

    private static void recordRB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g2_chixiao_ub", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
        });
        recordTicks(client, out, prefix, 0, 10, 1, completed, total);
        // Trigger empowered War God cleave
        client.runOnClient(mc -> {
            if (mc.player != null) {
                WarSpiritHandView.attack(mc);
            }
        });
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            var d = currentDummy;
            if (d != null && d.isAlive()) {
                try {
                    var f = LivingEntity.class.getDeclaredField("attackStrengthTicker");
                    f.setAccessible(true);
                    f.setInt(p, 200);
                } catch (ReflectiveOperationException ignored) {}
                p.attack(d);
                p.swing(net.minecraft.world.InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
            }
        });
        recordTicks(client, out, prefix, 10, 10, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> WarSpiritHandView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
