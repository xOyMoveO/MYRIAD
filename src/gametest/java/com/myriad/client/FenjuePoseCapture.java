package com.myriad.client;

import com.myriad.client.platform.AttackInput;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.firstperson.heavy.FlameDaoView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame-sequence capture for Fenjue (火部·焚诀 / lieyanjian):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (grip, sprint, waist, full kit, left-hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class FenjuePoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);
    private static LivingEntity currentDummy;

    private FenjuePoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_FENJUE_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/fenjue-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.FENJUE);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null
                && "fenjue".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.LIEYANJIAN.get()), 120);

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
                Option.FENJUE_COSMETICS.set(1);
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
            resetPose(client, server, false, false, false, 0.0, 75);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Overheat idle (100 heat)
            resetPose(client, server, false, false, false, 0.0, 100);
            recordTicks(client, out, "fp-idle-overheat", 0, 6, 1, completed, total);

            // Sprint (10t via live forward+sprint keys) -> immediate sprint-to-basic attack (10t)
            resetPose(client, server, false, false, false, 0.0, 75);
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
                triggerLocalAttack(mc);
            });
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            recordTicks(client, out, "fp-sprint-attack", 0, 10, 1, completed, total);

            // Basic attack 3-hit changdao combo (overheat molten hit-stop)
            resetPose(client, server, false, false, false, 2.2, 100);
            recordBasicCombo(client, server, out, "fp-basic", 3, completed, total);

            // Q: Flame Slash (double descending cross cut)
            resetPose(client, server, false, false, false, 3.2, 75);
            recordQ(client, server, out, "fp-q", completed, total);

            // W: Flame Step (dash hold + endpoint slash)
            resetPose(client, server, false, false, false, 6.0, 75);
            recordW(client, server, out, "fp-w", false, completed, total);

            // E-A: Lava Cage (aim + fire)
            resetPose(client, server, false, false, false, 5.0, 75);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Flame Burst (charge + erupt)
            resetPose(client, server, false, true, false, 3.5, 75);
            recordEB(client, server, out, "fp-eb", completed, total);

            // R-A: Heaven Fire Sea (aim + leap ascent/descent + slam)
            resetPose(client, server, false, false, false, 7.0, 100);
            recordRA(client, server, out, "fp-ra", false, completed, total);

            // R-B: Flame Armor (join + open + locked red)
            resetPose(client, server, false, false, true, 2.5, 60);
            recordRB(client, server, out, "fp-rb", completed, total);

            // Right-hand inspect (every 2 ticks across 62t = 31 frames)
            resetPose(client, server, false, false, false, 0.0, 75);
            recordInspect(client, out, "fp-inspect-right", 32, 2, completed, total);

            // Left-hand mirror: idle + 2-hit basic + inspect
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 2.2, 75);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasicCombo(client, server, out, "fp-basic-left", 2, completed, total);
            resetPose(client, server, false, false, false, 0.0, 75);
            recordInspect(client, out, "fp-inspect-left", 16, 4, completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON — VIDEO SEQUENCES + ANATOMICAL CLOSE-UPS
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            client.waitTicks(4);

            // Static TP views: Normal heat (0) + Overheat (100) front/back/side + high-res grip close-up
            resetPose(client, server, false, false, false, 0.0, 0);
            setThirdPersonView(client, HOME.add(-0.70, 1.35, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-cold-front.png"), completed, total);

            resetPose(client, server, false, false, false, 0.0, 100);
            setThirdPersonView(client, HOME.add(-0.70, 1.35, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(0.45, 1.48, -2.55), HOME.add(0, 1.04, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(-2.45, 1.25, 0.50), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // High-res right-hand grip close-up (verify fist centering, blade edge & no forearm clipping)
            setThirdPersonView(client, HOME.add(-1.12, 1.10, 0.85), HOME.add(-0.32, 0.92, 0.20));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // Left-hand TP idle
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 0.0, 75);
            setThirdPersonView(client, HOME.add(0.75, 1.35, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // TP Sprint (side-front + back-quarter + waist close-up) -> Sprint-to-attack
            resetPose(client, server, false, false, false, 0.0, 100);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-2.15, 1.30, 1.45), pos.add(0, 0.92, 0.15));
                snap(client, out.resolve(String.format("tp-sprint-side-%02d.png", k)), completed, total);
            }
            // Back-quarter sprint for furnace/cloak/waist check
            for (int k = 0; k < 6; k++) {
                client.waitTicks(1);
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.60, 1.42, -2.05), pos.add(0, 0.98, 0.10));
                snap(client, out.resolve(String.format("tp-sprint-back-%02d.png", k)), completed, total);
            }
            // Sprint waist close-up
            {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.35, 1.02, 0.65), pos.add(0, 0.85, 0.08));
                snap(client, out.resolve("tp-sprint-waist-closeup.png"), completed, total);
            }
            // Immediate sprint -> attack
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                triggerLocalAttack(mc);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
            });
            for (int k = 0; k < 10; k++) {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.90, 1.35, 1.85), pos.add(0, 0.98, 0.15));
                snap(client, out.resolve(String.format("tp-sprint-attack-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }

            // TP Basic 3-hit combo
            resetPose(client, server, false, false, false, 2.2, 100);
            setThirdPersonView(client, HOME.add(-2.15, 1.40, 2.15), HOME.add(0, 0.98, 0.35));
            recordBasicCombo(client, server, out, "tp-basic", 3, completed, total);

            // TP Q: Flame Slash
            resetPose(client, server, false, false, false, 3.2, 75);
            setThirdPersonView(client, HOME.add(-2.25, 1.45, 2.35), HOME.add(0, 1.00, 0.45));
            recordQ(client, server, out, "tp-q", completed, total);

            // TP W: Flame Step
            resetPose(client, server, false, false, false, 6.0, 75);
            recordW(client, server, out, "tp-w", true, completed, total);

            // TP E-A: Lava Cage
            resetPose(client, server, false, false, false, 5.0, 75);
            setThirdPersonView(client, HOME.add(-2.20, 1.40, 2.35), HOME.add(0, 1.00, 0.25));
            recordEA(client, server, out, "tp-ea", completed, total);

            // TP E-B: Flame Burst (charge + erupt + waist close-up)
            resetPose(client, server, false, true, false, 3.5, 75);
            setThirdPersonView(client, HOME.add(-2.25, 1.42, 2.30), HOME.add(0, 1.00, 0.25));
            recordEB(client, server, out, "tp-eb", completed, total);

            // TP R-A: Heaven Fire Sea (leap + slam)
            resetPose(client, server, false, false, false, 7.0, 100);
            recordRA(client, server, out, "tp-ra", true, completed, total);

            // TP R-B: Flame Armor
            resetPose(client, server, false, false, true, 2.5, 60);
            setThirdPersonView(client, HOME.add(-2.15, 1.42, 2.25), HOME.add(0, 1.02, 0.25));
            recordRB(client, server, out, "tp-rb", completed, total);

            // TP Inspect (F5)
            resetPose(client, server, false, false, false, 0.0, 75);
            setThirdPersonView(client, HOME.add(-1.60, 1.32, 1.95), HOME.add(0, 0.98, 0.10));
            recordInspect(client, out, "tp-inspect", 22, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() >= expected, 240);
            System.out.println("[MYRIAD-FENJUE-POSE-CAPTURE] PASS: frames=" + completed.get() + " out=" + out.toAbsolutePath());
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
                FlameDaoView.reset();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                p.setMainArm(originalHand);
                AbilityRuntime.clear(p);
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
        data.setLevel(12);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) {
            data.setSkillLevel(FirstGroupSkills.node("fenjue", i).getId(), 0);
        }
        data.setSkillLevel(FirstGroupSkills.node("fenjue", pb ? 1 : 0).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("fenjue", 2).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("fenjue", 3).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("fenjue", eb ? 5 : 4).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("fenjue", rb ? 7 : 6).getId(), 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("fenjue", i).getId(), 0);
        }
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean pb, boolean eb, boolean rb, double dummyDist, int heat) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            if (mc.player != null) mc.player.setSprinting(false);
        });
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, pb, eb, rb);
            p.setDeltaMovement(Vec3.ZERO);
            p.setSprinting(false);
            p.setPose(net.minecraft.world.entity.Pose.STANDING);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            FurnaceHeat.setHeat(p, heat);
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
        client.runOnClient(mc -> FlameDaoView.reset());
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

    private static void triggerLocalAttack(net.minecraft.client.Minecraft mc) {
        if (mc.player == null) return;
        try {
            var f = LivingEntity.class.getDeclaredField("attackStrengthTicker");
            f.setAccessible(true);
            f.setInt(mc.player, 200);
        } catch (ReflectiveOperationException ignored) {}
        // Authored transition sample, independent of the ray target in this camera setup.
        FlameDaoView.onAttack(new AttackInput());
    }

    private static void recordBasicCombo(ClientGameTestContext client, TestServerContext server,
                                         Path out, String prefix, int hits, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int h = 0; h < hits; h++) {
            client.runOnClient(FenjuePoseCapture::triggerLocalAttack);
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
                    p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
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
            PlayerDataProvider.get(p).setCooldown("g1_fenjue_n1", 0);
            SkillSystem.cast(p, CharacterType.SLOT_Q);
        });
        recordTicks(client, out, prefix, 0, 14, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, boolean trackCamera, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g1_fenjue_n2", 0);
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
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 18f);
            PlayerDataProvider.get(p).setCooldown("g1_fenjue_ma", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 5, 1, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 5, 12, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("g1_fenjue_mb", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 22, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, boolean trackCamera, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 16f);
            PlayerDataProvider.get(p).setCooldown("g1_fenjue_ua", 0);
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
        for (int i = 4; i < 28; i++) {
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
            PlayerDataProvider.get(p).setCooldown("g1_fenjue_ub", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
        });
        recordTicks(client, out, prefix, 0, 20, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> FlameDaoView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
