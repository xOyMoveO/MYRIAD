package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.client.firstperson.ranged.LuoxiaBowView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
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
 * Opt-in synthetic client frame-sequence capture for Luoxia (落霞):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (grip, sprint, full kit, left-hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class LuoxiaPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private LuoxiaPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_LUOXIA_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/luoxia-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.LUOXIA);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "luoxia".equals(ClientDataHolder.characterId()), 120);

        int[] saved = client.computeOnClient(mc -> new int[]{
                mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                Option.DAMAGE.value(), Option.EFFECTS.value()
        });
        var originalCamera = client.computeOnClient(mc -> mc.options.getCameraType());
        var originalHand = client.computeOnClient(mc -> mc.options.mainHand().get());
        boolean originalHudHidden = client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var completed = new AtomicInteger();
        int[] total = {0};
        int[] token = {1};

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
            resetPose(client, server, false, false, false, 8.0, false);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Continuous sprint (10t) -> immediate sprint-to-draw & sweet-spot release (22t)
            for (int k = 0; k < 10; k++) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                snap(client, out.resolve(String.format("fp-sprint-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            int sprTok = token[0]++;
            client.runOnClient(mc -> LuoxiaPoseClient.begin(sprTok, true));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.PRESS, sprTok));
            for (int k = 0; k < 14; k++) {
                if (k >= 1) {
                    server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
                    client.runOnClient(mc -> {
                        if (mc.player != null) mc.player.setSprinting(false);
                    });
                }
                snap(client, out.resolve(String.format("fp-sprint-draw-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            client.runOnClient(mc -> LuoxiaPoseClient.letGo(false));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.RELEASE, sprTok));
            recordTicks(client, out, "fp-sprint-draw", 14, 10, 1, completed, total);

            // P-A: Chase Dusk quick draw -> sweet spot -> release -> settle
            resetPose(client, server, false, false, false, 8.0, false);
            recordBasicDraw(client, server, out, "fp-basic-pa", token[0]++, 13, 10, completed, total);

            // P-B: Steady Dusk heavy full draw -> sweet spot -> release -> settle
            resetPose(client, server, true, false, false, 8.0, false);
            recordBasicDraw(client, server, out, "fp-basic-pb", token[0]++, 22, 10, completed, total);

            // Q: Dusk Mark (雁过霞痕)
            resetPose(client, server, false, false, false, 8.0, false);
            recordQ(client, server, out, "fp-q", completed, total);

            // W: Slant Step while holding mid-draw (斜照撤步)
            resetPose(client, server, true, false, false, 8.0, false);
            recordWWhileDrawing(client, server, out, "fp-w", token[0]++, completed, total);

            // E-A: Feather Burst (飞羽连弦, 3-shot burst)
            resetPose(client, server, false, false, false, 8.0, false);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Last Sun (一点残阳, heavy windup + pierce shot)
            resetPose(client, server, true, true, false, 8.0, false);
            recordEB(client, server, out, "fp-eb", completed, total);

            // R-A: Thousand Feathers (千羽照野, 3-round fan volley)
            resetPose(client, server, false, false, false, 8.0, false);
            recordRA(client, server, out, "fp-ra", completed, total);

            // R-B: Sunset Line (霞沉一线, heavy windup + lock warning + pierce release)
            resetPose(client, server, true, true, true, 8.0, false);
            recordRB(client, server, out, "fp-rb", completed, total);

            // Right-hand inspect (with Instant Sweet + 4 Chase stacks + Dusk Mark for mechanism linkage)
            resetPose(client, server, false, false, false, 0.0, true);
            recordInspect(client, out, "fp-inspect-right", 30, 2, completed, total);

            // Left-hand idle + basic draw/release + inspect
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, true, false, false, 8.0, false);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasicDraw(client, server, out, "fp-basic-left", token[0]++, 22, 9, completed, total);
            resetPose(client, server, false, false, false, 0.0, true);
            recordInspect(client, out, "fp-inspect-left", 22, 3, completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON — CLOSE-UPS & CONTINUOUS ACTION SEQUENCES
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, false, 0.0, false);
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

            // Dedicated grip & wrist anatomy close-up (tight on right fist + Guixia Bow riser)
            setThirdPersonView(client, HOME.add(-1.18, 1.04, 1.28), HOME.add(-0.22, 0.90, 0.14));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            setHand(client, server, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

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

            // Third-person P-A quick draw + release + settle
            resetPose(client, server, false, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.46, 2.35), HOME.add(0, 1.05, 0.35));
            recordBasicDraw(client, server, out, "tp-basic-pa", token[0]++, 13, 10, completed, total);

            // Third-person P-B heavy draw + release + settle
            resetPose(client, server, true, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.46, 2.35), HOME.add(0, 1.05, 0.35));
            recordBasicDraw(client, server, out, "tp-basic-pb", token[0]++, 22, 10, completed, total);

            // Third-person Q: Dusk Mark
            resetPose(client, server, false, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.30, 1.46, 2.30), HOME.add(0, 1.05, 0.35));
            recordQ(client, server, out, "tp-q", completed, total);

            // Third-person W: Slant Step while holding draw
            resetPose(client, server, true, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.65, 1.56, 2.85), HOME.add(0, 1.02, -1.40));
            recordWWhileDrawing(client, server, out, "tp-w", token[0]++, completed, total);

            // Third-person E-A: Feather Burst
            resetPose(client, server, false, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.46, 2.35), HOME.add(0, 1.05, 0.35));
            recordEA(client, server, out, "tp-ea", completed, total);

            // Third-person E-B: Last Sun
            resetPose(client, server, true, true, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.35, 1.48, 2.40), HOME.add(0, 1.05, 0.40));
            recordEB(client, server, out, "tp-eb", completed, total);

            // Third-person R-A: Thousand Feathers
            resetPose(client, server, false, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.52, 2.45), HOME.add(0, 1.05, 0.40));
            recordRA(client, server, out, "tp-ra", completed, total);

            // Third-person R-B: Sunset Line
            resetPose(client, server, true, true, true, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.50, 2.50), HOME.add(0, 1.05, 0.45));
            recordRB(client, server, out, "tp-rb", completed, total);

            // Third-person Inspect
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(-1.45, 1.38, 2.25), HOME.add(0, 1.05, 0.05));
            recordInspect(client, out, "tp-inspect", 22, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 300);
            System.out.println("[MYRIAD-LUOXIA-POSE-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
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
                p.setMainArm(originalHand);
                AbilityRuntime.clear(p);
                LuoxiaBow.clear(p);
                JiarenManager.clearOwned(p);
            });
        }
    }

    private static void setupBuild(ServerPlayer player, boolean usePB, boolean useEB, boolean useRB) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("luoxia", i).getId(), 0);
        data.setSkillLevel(FirstGroupSkills.node("luoxia", usePB ? 1 : 0).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("luoxia", useEB ? 5 : 4).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("luoxia", useRB ? 7 : 6).getId(), 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("luoxia", i).getId(), 0);
        }
        var as = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (as != null) as.setBaseValue(0.70);
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean usePB, boolean useEB, boolean useRB,
                                  double dummyDist, boolean empoweredInspect) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            LuoxiaBow.clear(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, usePB, useEB, useRB);
            var data = PlayerDataProvider.get(p);
            data.setBuff("g1_luoxia_instant_sweet", empoweredInspect ? 100 : 0);
            data.setBuff("g1_luoxia_chase_stacks", empoweredInspect ? 4 : 0);
            data.setBuff("g1_luoxia_chase_ticks", empoweredInspect ? 100 : 0);
            data.setBuff("g1_luoxia_dusk_mark", empoweredInspect ? 100 : 0);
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
        client.runOnClient(mc -> {
            LuoxiaPoseClient.reset();
            LuoxiaBowView.reset();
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

    private static void recordBasicDraw(ClientGameTestContext client, TestServerContext server,
                                        Path out, String prefix, int tok, int drawTicks, int afterTicks,
                                        AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> LuoxiaPoseClient.begin(tok, true));
        server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.PRESS, tok));
        recordTicks(client, out, prefix, 0, drawTicks, 1, completed, total);
        client.runOnClient(mc -> LuoxiaPoseClient.letGo(false));
        server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.RELEASE, tok));
        recordTicks(client, out, prefix, drawTicks, afterTicks, 1, completed, total);
    }

    private static void recordQ(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("luoxia_dusk_mark", 0);
            SkillSystem.cast(p, CharacterType.SLOT_Q);
        });
        recordTicks(client, out, prefix, 0, 14, 1, completed, total);
    }

    private static void recordWWhileDrawing(ClientGameTestContext client, TestServerContext server,
                                            Path out, String prefix, int tok, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> LuoxiaPoseClient.begin(tok, true));
        server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.PRESS, tok));
        recordTicks(client, out, prefix, 0, 8, 1, completed, total);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("luoxia_slant_step", 0);
            SkillSystem.cast(p, CharacterType.SLOT_W);
        });
        recordTicks(client, out, prefix, 8, 10, 1, completed, total);
        client.runOnClient(mc -> LuoxiaPoseClient.letGo(false));
        server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.RELEASE, tok));
        recordTicks(client, out, prefix, 18, 8, 1, completed, total);
    }

    private static void recordEA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("luoxia_feather_burst", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 18, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("luoxia_last_sun", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 22, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("luoxia_thousand_feathers", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
        });
        recordTicks(client, out, prefix, 0, 26, 1, completed, total);
    }

    private static void recordRB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("luoxia_sunset_line", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
        });
        recordTicks(client, out, prefix, 0, 28, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> LuoxiaBowView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
