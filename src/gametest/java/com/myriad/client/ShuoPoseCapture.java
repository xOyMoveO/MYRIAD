package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.client.firstperson.blade.ShuoView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.Packets;
import com.myriad.network.payload.CrescentInputPayload;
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
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame-sequence capture for Shuo (居合·朔 / shuo_sword + shuo_scabbard):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (hip scabbard, drawn grip, sprint waist, full kit, left hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class ShuoPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private ShuoPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_SHUO_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/shuo-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.SHUO);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null
                && "shuo".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.SHUO_SWORD.get()), 120);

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
            // 1. Sheathed idle
            resetPose(client, server, false, false, false, false, false);
            recordTicks(client, out, "fp-sheathed-idle", 0, 6, 1, completed, total);

            // 2. Sheathed sprint -> immediate iai draw attack
            resetPose(client, server, false, false, false, false, false);
            startSprint(client);
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                snap(client, out.resolve(String.format("fp-sheathed-sprint-%02d.png", k)), completed, total);
            }
            stopSprint(client);
            server.runOnServer(s -> ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "fp-sprint-draw", 0, 12, 1, completed, total);

            // 3. Drawn idle & basic 3-hit combo (rise -> sweep -> return) + sheathe
            resetPose(client, server, false, false, false, true, false);
            recordTicks(client, out, "fp-drawn-idle", 0, 6, 1, completed, total);
            recordBasicCombo(client, server, out, "fp-basic", 3, completed, total);
            server.runOnServer(s -> ShuoCombat.requestSheathe(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "fp-sheathe", 0, 12, 1, completed, total);

            // 4. Drawn sprint -> immediate basic attack
            resetPose(client, server, false, false, false, true, false);
            startSprint(client);
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                snap(client, out.resolve(String.format("fp-drawn-sprint-%02d.png", k)), completed, total);
            }
            stopSprint(client);
            server.runOnServer(s -> ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "fp-drawn-sprint-attack", 0, 12, 1, completed, total);

            // 5. W Guard (sheathed) -> Q Backstep (sheathed)
            resetPose(client, server, false, false, false, false, false);
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 1));
            recordTicks(client, out, "fp-guard", 0, 12, 1, completed, total);

            // 6. E-A YiShan (sheathed charge + dash flash)
            resetPose(client, server, false, false, false, false, false);
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 2));
            recordTicks(client, out, "fp-yishan", 0, 16, 1, completed, total);

            // 7. R-A WuSheng (Silent Line charge + eclipse flash + lock)
            resetPose(client, server, false, false, false, false, false);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                ShuoCombat.addGauge(p, 100);
                SkillSystem.cast(p, 3);
            });
            recordTicks(client, out, "fp-wusheng", 0, 22, 1, completed, total);

            // 8. R-B CanYue (Crescent 3-cut combo)
            resetPose(client, server, false, false, true, false, false);
            recordCanYue(client, server, out, "fp-canyue", completed, total);

            // 9. Inspect (sheathed + drawn)
            resetPose(client, server, false, false, false, false, false);
            triggerInspect(client);
            recordTicks(client, out, "fp-inspect-sheathed", 0, 24, 2, completed, total);

            resetPose(client, server, false, false, false, true, false);
            triggerInspect(client);
            recordTicks(client, out, "fp-inspect-drawn", 0, 24, 2, completed, total);

            // 10. Left main hand (sheathed idle, draw + basic, drawn idle)
            resetPose(client, server, false, false, false, false, true);
            recordTicks(client, out, "fp-sheathed-left", 0, 6, 1, completed, total);
            server.runOnServer(s -> ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "fp-draw-left", 0, 12, 1, completed, total);
            recordTicks(client, out, "fp-drawn-left", 0, 6, 1, completed, total);

            // =================================================================
            // PART 2: THIRD-PERSON — STILLS, CLOSE-UPS & CONTINUOUS SEQUENCES
            // =================================================================
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            client.waitTicks(4);

            // Sheathed stills + hip close-up
            setThirdPersonView(client, HOME.add(-1.55, 1.38, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-sheathed-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(1.15, 1.38, -2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-sheathed-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.45, 1.28, 0.55), HOME.add(0, 0.96, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-sheathed-side.png"), completed, total);

            // Hip scabbard + hand-on-hilt close-up (left hip of character facing +Z is at +X)
            setThirdPersonView(client, HOME.add(1.15, 0.95, 0.85), HOME.add(0.28, 0.82, 0.02));
            client.waitTicks(2);
            snap(client, out.resolve("tp-hip-closeup.png"), completed, total);

            // Drawn stills + fist grip close-up
            resetPose(client, server, false, false, false, true, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(-1.55, 1.38, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-drawn-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-1.05, 1.02, 1.05), HOME.add(-0.34, 0.88, 0.14));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // Left main arm sheathed + drawn
            resetPose(client, server, false, false, false, false, true);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(1.55, 1.38, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-sheathed-left.png"), completed, total);

            resetPose(client, server, false, false, false, true, true);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(1.55, 1.38, 2.55), HOME.add(0, 0.96, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-drawn-left.png"), completed, total);

            // Sheathed Sprint (side + back + waist close-up)
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            startSprint(client);
            for (int k = 0; k < 14; k++) {
                client.waitTicks(1);
                Vec3 pos = playerPos(client);
                setThirdPersonView(client, pos.add(2.55, 1.30, 0.45), pos.add(0, 0.95, 0.12));
                snap(client, out.resolve(String.format("tp-sheathed-sprint-side-%02d.png", k)), completed, total);
                if (k == 7) {
                    setThirdPersonView(client, pos.add(1.30, 0.88, 0.35), pos.add(0.08, 0.78, 0.02));
                    snap(client, out.resolve("tp-sprint-waist-closeup.png"), completed, total);
                }
            }
            stopSprint(client);

            // Drawn Sprint (back + side) -> direct basic attack
            resetPose(client, server, false, false, false, true, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            startSprint(client);
            for (int k = 0; k < 12; k++) {
                client.waitTicks(1);
                Vec3 pos = playerPos(client);
                setThirdPersonView(client, pos.add(-0.75, 1.36, -2.55), pos.add(0, 0.96, 0.12));
                snap(client, out.resolve(String.format("tp-drawn-sprint-back-%02d.png", k)), completed, total);
            }
            stopSprint(client);
            Vec3 atkPos = playerPos(client);
            setThirdPersonView(client, atkPos.add(-1.85, 1.38, 2.35), atkPos.add(0, 0.96, 0.18));
            server.runOnServer(s -> ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "tp-sprint-attack", 0, 12, 1, completed, total);

            // TP Draw + 3-hit basic combo + sheathe
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(-1.90, 1.36, 2.40), HOME.add(0, 0.98, 0.15));
            server.runOnServer(s -> ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "tp-draw", 0, 12, 1, completed, total);
            recordBasicCombo(client, server, out, "tp-basic", 3, completed, total);
            server.runOnServer(s -> ShuoCombat.requestSheathe(s.getPlayerList().getPlayers().getFirst()));
            recordTicks(client, out, "tp-sheathe", 0, 12, 1, completed, total);

            // TP W Guard (sheathed)
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(-1.75, 1.35, 2.35), HOME.add(0, 0.96, 0.15));
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 1));
            recordTicks(client, out, "tp-guard", 0, 12, 1, completed, total);

            // TP E-A YiShan (moving camera tracks player)
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 2));
            for (int k = 0; k < 16; k++) {
                Vec3 pos = playerPos(client);
                setThirdPersonView(client, pos.add(-2.15, 1.40, 2.25), pos.add(0, 0.98, 0.2));
                snap(client, out.resolve(String.format("tp-yishan-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }

            // TP R-A WuSheng
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                ShuoCombat.addGauge(p, 100);
                SkillSystem.cast(p, 3);
            });
            for (int k = 0; k < 20; k++) {
                Vec3 pos = playerPos(client);
                setThirdPersonView(client, pos.add(-2.25, 1.42, 2.35), pos.add(0, 0.98, 0.2));
                snap(client, out.resolve(String.format("tp-wusheng-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }

            // TP R-B CanYue
            resetPose(client, server, false, false, true, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(-1.95, 1.38, 2.40), HOME.add(0, 0.98, 0.15));
            recordCanYue(client, server, out, "tp-canyue", completed, total);

            // TP F5 Inspect (drawn & sheathed)
            resetPose(client, server, false, false, false, false, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(-1.55, 1.32, 2.20), HOME.add(0, 0.98, 0.10));
            triggerInspect(client);
            recordTicks(client, out, "tp-inspect-sheathed", 0, 22, 2, completed, total);

            resetPose(client, server, false, false, false, true, false);
            client.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            setThirdPersonView(client, HOME.add(-1.55, 1.32, 2.20), HOME.add(0, 0.98, 0.10));
            triggerInspect(client);
            recordTicks(client, out, "tp-inspect-drawn", 0, 22, 2, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() >= expected, 160);
            System.out.println("[MYRIAD-SHUO-POSE-CAPTURE] Captured " + expected + " frames to " + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                TrainingCamera.view = null;
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
                mc.options.setCameraType(originalCamera);
                if (mc.gui.hud.isHidden() != originalHudHidden) mc.gui.hud.toggle();
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                ShuoView.reset();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                p.setMainArm(originalHand);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
                TrainingMode.setNoCooldown(false);
                TrainingMode.setNoMana(false);
                TrainingMode.setEnabled(false);
                PlayerDataProvider.syncToClient(p);
            });
        }
    }

    private static void setupBuild(ServerPlayer p, boolean jianqie, boolean duanliu, boolean canyue) {
        var d = PlayerDataProvider.get(p);
        d.setMana(700);
        d.setSkillLevel("shuo_cangfeng", jianqie ? 0 : 1);
        d.setSkillLevel("shuo_jianqie", jianqie ? 1 : 0);
        d.setSkillLevel("shuo_nadao", 1);
        d.setSkillLevel("shuo_qiaofan", 1);
        d.setSkillLevel("shuo_yishan", duanliu ? 0 : 1);
        d.setSkillLevel("shuo_duanliu", duanliu ? 1 : 0);
        d.setSkillLevel("shuo_wusheng", canyue ? 0 : 1);
        d.setSkillLevel("shuo_canyue", canyue ? 1 : 0);
        for (String id : java.util.List.of("shuo_nadao", "shuo_qiaofan", "shuo_yishan",
                "shuo_duanliu", "shuo_wusheng", "shuo_canyue")) {
            d.setCooldown(id, 0);
        }
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean jianqie, boolean duanliu, boolean canyue,
                                  boolean startDrawn, boolean leftArm) {
        HumanoidArm arm = leftArm ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            if (mc.player != null) mc.player.setSprinting(false);
            mc.options.mainHand().set(arm);
            mc.options.broadcastOptions();
            ShuoView.reset();
        });
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            ShuoCombat.clear(p);
            p.setMainArm(arm);
            setupBuild(p, jianqie, duanliu, canyue);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setDeltaMovement(Vec3.ZERO);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            if (startDrawn) {
                ShuoCombat.basic(p);
            } else {
                ShuoWeaponState.sync(p, false);
            }
            PlayerDataProvider.syncToClient(p);
        });
        client.waitTicks(startDrawn ? 16 : 6);
    }

    private static void startSprint(ClientGameTestContext client) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(true);
            if (mc.player != null) mc.player.setSprinting(true);
        });
    }

    private static void stopSprint(ClientGameTestContext client) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            if (mc.player != null) mc.player.setSprinting(false);
        });
    }

    private static void triggerInspect(ClientGameTestContext client) {
        client.runOnClient(mc -> ShuoView.inspect());
    }

    private static Vec3 playerPos(ClientGameTestContext client) {
        return client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
    }

    private static void setThirdPersonView(ClientGameTestContext client, Vec3 camPos, Vec3 lookAt) {
        Vec3 diff = lookAt.subtract(camPos);
        double horiz = Math.hypot(diff.x, diff.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-diff.x, diff.z));
        float pitch = (float) Math.toDegrees(-Math.atan2(diff.y, Math.max(1e-4, horiz)));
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
            server.runOnServer(s -> ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
            int frames = (h == hits - 1) ? 14 : 11;
            recordTicks(client, out, prefix, idx, frames, 1, completed, total);
            idx += frames;
        }
    }

    private static void recordCanYue(ClientGameTestContext client, TestServerContext server, Path out,
                                     String prefix, AtomicInteger completed, int[] total) {
        int idx = 0;
        for (int cut = 0; cut < 3; cut++) {
            final int step = cut;
            client.runOnClient(mc -> {
                Packets.sendToServer(new CrescentInputPayload(step, CrescentInputPayload.Edge.PRESS));
                Packets.sendToServer(new CrescentInputPayload(step, CrescentInputPayload.Edge.TAP));
            });
            recordTicks(client, out, prefix, idx, 12, 1, completed, total);
            idx += 12;
        }
    }
}
