package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.client.firstperson.hand.FrostStaffView;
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
 * Opt-in synthetic client frame capture for Hanze (霜部·寒泽):
 * records full first-person (right & left hand) and third-person (front/back/side +
 * basics, Q volley, W wall, E-A Absolute Zero windup/blast, E-B Glacier Lance,
 * R-A Frozen Expanse + recast, R-B Winter Bastion, inspect) at deterministic camera angles.
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class HanzePoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private HanzePoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_HANZE_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/hanze-pose-film");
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
            CharacterActions.chooseCharacter(player, CharacterType.HANZE);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "hanze".equals(ClientDataHolder.characterId()), 120);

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
            // PART 1: FIRST-PERSON (Right & Left hand)
            // =================================================================
            resetPose(client, server, false, false, 6.0, 0f);
            client.waitTicks(8);
            snap(client, out.resolve("fp-idle-right.png"), completed, total);

            for (int st = 0; st < 10; st++) {
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                client.waitTicks(1);
            }
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(true);
            });
            snap(client, out.resolve("fp-sprint.png"), completed, total);
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            client.waitTicks(4);

            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-left.png"), completed, total);
            recordInspect(client, out, "fp-inspect-left", 24, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            resetPose(client, server, false, false, 6.0, 0f);
            recordBasicCombo(client, server, out, "fp-basic", completed, total);

            resetPose(client, server, false, false, 6.0, 0f);
            recordQ(client, server, out, "fp-q", completed, total);

            resetPose(client, server, false, false, 6.0, 20f);
            recordW(client, server, out, "fp-w", completed, total);

            resetPose(client, server, false, false, 6.0, 18f);
            recordEA(client, server, out, "fp-ea", completed, total);

            resetPose(client, server, true, false, 7.0, 0f);
            recordEB(client, server, out, "fp-eb", completed, total);

            resetPose(client, server, false, false, 6.5, 18f);
            recordUA(client, server, out, "fp-ua", completed, total);

            resetPose(client, server, false, true, 4.5, 0f);
            recordUB(client, server, out, "fp-ub", completed, total);

            resetPose(client, server, false, false, 6.0, 0f);
            recordInspect(client, out, "fp-inspect-right", 44, completed, total);

            // =================================================================
            // PART 2: THIRD-PERSON STUDIO CAMERA (Hero looks +Z, camera from front-right 3/4)
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });

            Vec3 front34 = HOME.add(2.0, 1.55, 2.75);
            Vec3 frontLook = HOME.add(0.0, 1.10, 0.20);
            Vec3 back34 = HOME.add(-1.9, 1.65, -2.65);
            Vec3 sideCam = HOME.add(2.85, 1.40, 0.35);

            resetPose(client, server, false, false, 0, 0f);
            setThirdPersonView(client, front34, frontLook);
            client.waitTicks(8);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, back34, frontLook);
            client.waitTicks(4);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, sideCam, frontLook);
            client.waitTicks(4);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            setThirdPersonView(client, front34, frontLook);
            for (int st = 0; st < 10; st++) {
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                client.waitTicks(1);
            }
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(true);
            });
            snap(client, out.resolve("tp-sprint.png"), completed, total);
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            client.waitTicks(4);

            resetPose(client, server, false, false, 6.0, 0f);
            setThirdPersonView(client, front34, frontLook);
            recordBasicCombo(client, server, out, "tp-basic", completed, total);

            resetPose(client, server, false, false, 6.0, 0f);
            setThirdPersonView(client, front34, frontLook);
            recordQ(client, server, out, "tp-q", completed, total);

            resetPose(client, server, false, false, 6.0, 20f);
            setThirdPersonView(client, front34, frontLook);
            recordW(client, server, out, "tp-w", completed, total);

            resetPose(client, server, false, false, 6.0, 18f);
            setThirdPersonView(client, front34, frontLook);
            recordEA(client, server, out, "tp-ea", completed, total);

            resetPose(client, server, true, false, 7.0, 0f);
            setThirdPersonView(client, front34, frontLook);
            recordEB(client, server, out, "tp-eb", completed, total);

            resetPose(client, server, false, false, 6.5, 18f);
            setThirdPersonView(client, front34, frontLook);
            recordUA(client, server, out, "tp-ua", completed, total);

            resetPose(client, server, false, true, 4.5, 0f);
            setThirdPersonView(client, front34, frontLook);
            recordUB(client, server, out, "tp-ub", completed, total);

            resetPose(client, server, false, false, 0, 0f);
            setThirdPersonView(client, front34, frontLook);
            recordInspect(client, out, "tp-inspect", 44, completed, total);

            client.waitFor(mc -> completed.get() >= total[0], 300);
            System.out.println("[MYRIAD-HANZE-POSE-CAPTURE] wrote " + completed.get() + " frames to " + out.toAbsolutePath());
        } finally {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                AbilityRuntime.clear(p);
                FrostShatter.clear(p);
                IceBarriers.clear(p);
                ModShieldSystem.clearFor(p);
                MagicBullet.clearFor(p.getUUID());
                JiarenManager.clearOwned(p);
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
            client.waitTicks(4);
        }
    }

    private static void setupBuild(ServerPlayer p, boolean useEB, boolean useUB) {
        var data = PlayerDataProvider.get(p);
        data.setLevel(10);
        data.setMana(900);
        for (int i = 0; i < 8; i++) {
            String key = FirstGroupSkills.node("hanze", i).getId();
            boolean selected = i == 0 || i == 2 || i == 3
                    || i == (useEB ? 5 : 4)
                    || i == (useUB ? 7 : 6);
            data.setSkillLevel(key, selected ? 1 : 0);
            data.setCooldown(key, 0);
        }
    }

    private static void resetPose(ClientGameTestContext client,
                                  net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                  boolean useEB, boolean useUB, double dummyDist, float pitch) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.setSprinting(false);
            AbilityRuntime.clear(p);
            FrostShatter.clear(p);
            IceBarriers.clear(p);
            ModShieldSystem.clearFor(p);
            MagicBullet.clearFor(p.getUUID());
            JiarenManager.clearOwned(p);
            setupBuild(p, useEB, useUB);
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, pitch);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            if (dummyDist > 0) {
                LivingEntity dummy = JiarenManager.createPracticeTarget(p);
                if (dummy != null) {
                    dummy.setPos(HOME.x, HOME.y, HOME.z + dummyDist);
                    dummy.setYRot(180f);
                    dummy.setYHeadRot(180f);
                    dummy.setYBodyRot(180f);
                    dummy.setHealth(dummy.getMaxHealth());
                }
            }
            PlayerDataProvider.syncToClient(p);
        });
        client.runOnClient(mc -> FrostStaffView.reset());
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
                                    int startIndex, int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            int idx = startIndex + i;
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, idx)), completed, total);
            client.waitTicks(1);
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
            recordTicks(client, out, prefix, idx, 8, completed, total);
            idx += 8;
        }
        recordTicks(client, out, prefix, idx, 4, completed, total);
    }

    private static void recordQ(ClientGameTestContext client,
                                net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_Q));
        recordTicks(client, out, prefix, 0, 22, completed, total);
    }

    private static void recordW(ClientGameTestContext client,
                                net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        // Show point selection pose for 5 ticks, then confirm release for 13 ticks.
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_W));
        recordTicks(client, out, prefix, 0, 5, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 5, 13, completed, total);
    }

    private static void recordEA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        // Selection pose (4t) -> 17t windup -> Absolute Zero slam release (13t).
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_E));
        recordTicks(client, out, prefix, 0, 4, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 30, completed, total);
    }

    private static void recordEB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_E));
        recordTicks(client, out, prefix, 0, 14, completed, total);
    }

    private static void recordUA(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        // Selection (4t) -> Release blizzard (14t) -> wait to recast unlock -> Recast detonation (12t).
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_R));
        recordTicks(client, out, prefix, 0, 4, completed, total);
        server.runOnServer(s -> AbilityRuntime.confirm(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 4, 14, completed, total);
        client.waitTicks(20);
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_R));
        recordTicks(client, out, prefix, 18, 12, completed, total);
    }

    private static void recordUB(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_R));
        recordTicks(client, out, prefix, 0, 16, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int ticks, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> FrostStaffView.inspect());
        recordTicks(client, out, prefix, 0, ticks, completed, total);
    }
}
