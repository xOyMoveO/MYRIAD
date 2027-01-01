package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.client.firstperson.dagger.OperaView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.TwinClient;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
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
 * Opt-in synthetic client frame capture for Huzuo & Huwei (诡戏双生·胡作、胡为):
 * records full first-person (right & left hand) and third-person (front/back/side/duet +
 * all basics, skills, swap, inspect) for both Hu Zuo and Hu Wei at deterministic camera angles.
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class HuzuoPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private HuzuoPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_HUZUO_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/huzuo-film");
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
            CharacterActions.chooseCharacter(player, CharacterType.HUZUO);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "huzuo".equals(ClientDataHolder.characterId())
                && TwinClient.view() != null && TwinClient.pose(mc.player.getId()) != null, 120);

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
            // PART 1: FIRST-PERSON — HU ZUO (body = 0, red_thread rope dart)
            // =================================================================
            resetPose(client, server, false, false, false, 3.6);
            client.waitTicks(10);
            snap(client, out.resolve("fp-zuo-idle-right.png"), completed, total);

            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("fp-zuo-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-zuo-idle-left.png"), completed, total);
            recordInspect(client, out, "fp-zuo-inspect-left", 24, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            resetPose(client, server, false, false, false, 3.6);
            recordBasicCombo(client, server, out, "fp-zuo-basic", completed, total);

            resetPose(client, server, false, false, false, 4.5);
            recordZuoQ(client, server, out, "fp-zuo-q", completed, total);

            resetPose(client, server, false, false, false, 4.5);
            recordZuoW(client, server, out, "fp-zuo-w", completed, total);

            resetPose(client, server, false, false, false, 0);
            recordZuoE1(client, server, out, "fp-zuo-e1", completed, total);

            resetPose(client, server, false, true, false, 4.5);
            recordE2(client, server, out, "fp-zuo-e2", completed, total);

            resetPose(client, server, false, false, false, 4.5);
            recordR1(client, server, out, "fp-zuo-r1", completed, total);

            resetPose(client, server, false, false, true, 4.5);
            recordR2(client, server, out, "fp-zuo-r2", completed, total);

            resetPose(client, server, false, false, false, 4.0);
            recordInspect(client, out, "fp-zuo-inspect-right", 44, completed, total);

            // Swap transition FP (Zuo -> Wei)
            resetPose(client, server, false, false, false, 4.0);
            recordSwap(client, server, out, "fp-swap-to-wei", completed, total);

            // =================================================================
            // PART 2: FIRST-PERSON — HU WEI (body = 1, opera_long + opera_short)
            // =================================================================
            resetPose(client, server, true, false, false, 2.6);
            client.waitTicks(10);
            snap(client, out.resolve("fp-wei-idle-right.png"), completed, total);

            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("fp-wei-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-wei-idle-left.png"), completed, total);
            recordInspect(client, out, "fp-wei-inspect-left", 24, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            resetPose(client, server, true, false, false, 2.6);
            recordBasicCombo(client, server, out, "fp-wei-basic", completed, total);

            resetPose(client, server, true, false, false, 3.2);
            recordWeiQ(client, server, out, "fp-wei-q", completed, total);

            resetPose(client, server, true, false, false, 3.5);
            recordWeiW(client, server, out, "fp-wei-w", completed, total);

            resetPose(client, server, true, false, false, 4.0);
            recordWeiE1(client, server, out, "fp-wei-e1", completed, total);

            resetPose(client, server, true, true, false, 4.0);
            recordE2(client, server, out, "fp-wei-e2", completed, total);

            resetPose(client, server, true, false, false, 4.2);
            recordR1(client, server, out, "fp-wei-r1", completed, total);

            resetPose(client, server, true, false, true, 4.2);
            recordR2(client, server, out, "fp-wei-r2", completed, total);

            resetPose(client, server, true, false, false, 3.5);
            recordInspect(client, out, "fp-wei-inspect-right", 44, completed, total);

            // =================================================================
            // PART 3: THIRD-PERSON — HU ZUO + PARTNER STAGE + ALL MOVES
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, false, 0);
            client.waitTicks(10);

            setThirdPersonView(client, HOME.add(0.45, 1.35, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-zuo-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-1.55, 1.48, -2.55), HOME.add(0, 1.02, 0));
            server.runOnServer(s -> positionReserve(s.getPlayerList().getPlayers().getFirst(), HOME.add(2.4, 0, -1.2)));
            client.waitTicks(2);
            snap(client, out.resolve("tp-zuo-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.75, 1.35, 1.15), HOME.add(0, 1.02, 0));
            server.runOnServer(s -> positionReserve(s.getPlayerList().getPlayers().getFirst(), HOME.add(-1.2, 0, -1.8)));
            client.waitTicks(2);
            snap(client, out.resolve("tp-zuo-idle-side.png"), completed, total);

            // Duet wide shot: player (Hu Zuo) + reserve actor (Hu Wei) side-by-side in clean frame
            server.runOnServer(s -> positionReserve(s.getPlayerList().getPlayers().getFirst(), HOME.add(-1.55, 0, -0.55)));
            setThirdPersonView(client, HOME.add(0.45, 1.48, 3.55), HOME.add(-0.72, 0.98, -0.25));
            client.waitTicks(2);
            snap(client, out.resolve("tp-duet-stage.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.35, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-zuo-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Zuo sprint
            setThirdPersonView(client, HOME.add(2.35, 1.32, 1.65), HOME.add(0, 1.0, 0));
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("tp-zuo-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            // Zuo TP combat & skills
            resetPose(client, server, false, false, false, 3.6);
            setThirdPersonView(client, HOME.add(2.35, 1.42, 2.05), HOME.add(0, 1.02, 0.4));
            recordBasicCombo(client, server, out, "tp-zuo-basic", completed, total);

            resetPose(client, server, false, false, false, 4.5);
            setThirdPersonView(client, HOME.add(2.55, 1.45, 2.15), HOME.add(0, 1.02, 0.6));
            recordZuoQ(client, server, out, "tp-zuo-q", completed, total);

            resetPose(client, server, false, false, false, 4.5);
            setThirdPersonView(client, HOME.add(2.45, 1.42, 2.15), HOME.add(0, 1.02, 0.5));
            recordZuoW(client, server, out, "tp-zuo-w", completed, total);

            resetPose(client, server, false, false, false, 0);
            setThirdPersonView(client, HOME.add(2.55, 1.48, 0.65), HOME.add(0, 1.02, -0.9));
            recordZuoE1(client, server, out, "tp-zuo-e1", completed, total);

            resetPose(client, server, false, true, false, 4.5);
            setThirdPersonView(client, HOME.add(1.35, 1.38, 2.45), HOME.add(0, 1.02, 0));
            recordE2(client, server, out, "tp-zuo-e2", completed, total);

            resetPose(client, server, false, false, false, 4.5);
            setThirdPersonView(client, HOME.add(3.25, 1.72, 2.45), HOME.add(0, 1.02, 1.6));
            recordR1(client, server, out, "tp-zuo-r1", completed, total);

            resetPose(client, server, false, false, true, 4.5);
            setThirdPersonView(client, HOME.add(2.45, 1.52, 2.35), HOME.add(0, 1.02, 0.3));
            recordR2(client, server, out, "tp-zuo-r2", completed, total);

            resetPose(client, server, false, false, false, 0);
            setThirdPersonView(client, HOME.add(1.05, 1.34, 2.35), HOME.add(0, 1.02, 0));
            recordInspect(client, out, "tp-zuo-inspect", 44, completed, total);

            // =================================================================
            // PART 4: THIRD-PERSON — HU WEI + ALL MOVES
            // =================================================================
            resetPose(client, server, true, false, false, 0);
            client.waitTicks(10);

            setThirdPersonView(client, HOME.add(0.45, 1.35, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-wei-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(-1.55, 1.48, -2.55), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-wei-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.75, 1.35, 1.15), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-wei-idle-side.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.45, 1.35, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-wei-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            setThirdPersonView(client, HOME.add(2.35, 1.32, 1.65), HOME.add(0, 1.0, 0));
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
            client.waitTicks(8);
            snap(client, out.resolve("tp-wei-sprint.png"), completed, total);
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            client.waitTicks(4);

            resetPose(client, server, true, false, false, 2.6);
            setThirdPersonView(client, HOME.add(2.25, 1.38, 1.95), HOME.add(0, 1.02, 0.4));
            recordBasicCombo(client, server, out, "tp-wei-basic", completed, total);

            resetPose(client, server, true, false, false, 3.2);
            setThirdPersonView(client, HOME.add(2.45, 1.42, 2.25), HOME.add(0, 1.02, 0.8));
            recordWeiQ(client, server, out, "tp-wei-q", completed, total);

            resetPose(client, server, true, false, false, 3.5);
            setThirdPersonView(client, HOME.add(1.35, 1.36, 2.45), HOME.add(0, 1.02, 0));
            recordWeiW(client, server, out, "tp-wei-w", completed, total);

            resetPose(client, server, true, false, false, 4.0);
            setThirdPersonView(client, HOME.add(2.65, 1.45, 2.35), HOME.add(0, 1.02, 0.9));
            recordWeiE1(client, server, out, "tp-wei-e1", completed, total);

            resetPose(client, server, true, true, false, 4.0);
            setThirdPersonView(client, HOME.add(2.35, 1.42, 2.35), HOME.add(0, 1.02, 0.2));
            recordE2(client, server, out, "tp-wei-e2", completed, total);

            resetPose(client, server, true, false, false, 4.2);
            setThirdPersonView(client, HOME.add(3.25, 1.72, 2.45), HOME.add(0, 1.02, 1.6));
            recordR1(client, server, out, "tp-wei-r1", completed, total);

            resetPose(client, server, true, false, true, 4.2);
            setThirdPersonView(client, HOME.add(2.45, 1.52, 2.35), HOME.add(0, 1.02, 0.3));
            recordR2(client, server, out, "tp-wei-r2", completed, total);

            resetPose(client, server, true, false, false, 0);
            setThirdPersonView(client, HOME.add(1.05, 1.34, 2.35), HOME.add(0, 1.02, 0));
            recordInspect(client, out, "tp-wei-inspect", 44, completed, total);

            // Keep the original misses for comparison. Add a target well inside the two pulses.
            resetPose(client, server, false, true, false, 2.7);
            setThirdPersonView(client, HOME.add(4.05, 2.25, 2.3), HOME.add(0, 1.02, 1.35));
            recordE2(client, server, out, "tp-hush-hit", completed, total);

            resetPose(client, server, false, false, true, 3.1);
            setThirdPersonView(client, HOME.add(5.2, 3.4, 3.8), HOME.add(0, .70, 1.05));
            recordR2(client, server, out, "tp-stage-hit", completed, total);

            resetPose(client, server, false, false, false, 6.0);
            setThirdPersonView(client, HOME.add(5.5, 2.4, 3.0), HOME.add(0, .9, 3.0));
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                TwinControls.press(p, 2);
            });
            recordTicks(client, out, "tp-trip-hit", 0, 22, completed, total);

            // Put the reserve on a supported point in the synthetic arena before a real long handoff.
            resetPose(client, server, false, false, false, 0);
            var landing=server.computeOnServer(s -> {
                var p=s.getPlayerList().getPlayers().getFirst();
                for (int distance=42;distance<=50;distance++) {
                    for (int i=0;i<16;i++) {
                        var at=HOME.add(Math.cos(i*Math.PI/8)*distance,0,Math.sin(i*Math.PI/8)*distance);
                        if (com.myriad.character.ability.AbilityTargeting.canStand(p,at)) {
                            positionReserve(p,at);
                            if (!TwinControls.press(p,4)) throw new AssertionError("Start remote transfer");
                            return at;
                        }
                    }
                }
                throw new AssertionError("No supported remote landing");
            });
            setThirdPersonView(client,landing.add(3.2,1.55,2.75),landing.add(0,1.05,0));
            recordTicks(client,out,"tp-transfer",0,40,completed,total);
            client.waitFor(mc -> TwinClient.view()!=null && TwinClient.view().body()==1,40);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 240);
            System.out.println("[MYRIAD-HUZUO-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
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
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
        }
    }

    private static void setupBuild(ServerPlayer player, boolean useE2, boolean useR2) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("huzuo", i).getId(), 0);
        data.setSkillLevel("huzuo_duet", 1);
        data.setSkillLevel("huzuo_trick", 1);
        data.setSkillLevel("huzuo_dart", 1);
        data.setSkillLevel("huzuo_double", 1);
        data.setSkillLevel(useE2 ? "huzuo_masks" : "huzuo_bridge", 1);
        data.setSkillLevel(useR2 ? "huzuo_curtain" : "huzuo_opening", 1);
        for (int i = 0; i < 8; i++) {
            String id = FirstGroupSkills.node("huzuo", i).getId();
            data.setCooldown(id, 0);
            data.setCooldown(id + "_reserve", 0);
        }
        TwinState.refill(player);
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client,
                                  net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                  boolean wantWei, boolean useE2, boolean useR2, double dummyDist) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            JiarenManager.clearOwned(p);
            TwinState.clear(p);
            setupBuild(p, useE2, useR2);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitTicks(3);
        if (wantWei) {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                TwinState.refill(p);
                TwinControls.press(p, 4);
            });
            client.waitFor(mc -> TwinClient.view() != null && TwinClient.view().body() == 1, 60);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                setupBuild(p, useE2, useR2);
                p.setDeltaMovement(Vec3.ZERO);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
                p.setYHeadRot(0f);
                p.setYBodyRot(0f);
                // Keep reserve partner clearly to the rear-left and remove transient TRICK paper left at HOME.
                for (var actor : p.level().getEntitiesOfClass(
                        com.myriad.character.skills.huzuo.ActorEntity.class,
                        p.getBoundingBox().inflate(8.0))) {
                    if (actor.ownerId() == p.getId()) {
                        if (actor.paper()) {
                            actor.discard();
                        } else {
                            actor.setPos(HOME.x + 2.2, HOME.y, HOME.z - 2.2);
                            actor.setYRot(0f);
                            actor.setYHeadRot(0f);
                        }
                    }
                }
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(8);
        }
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
        client.runOnClient(mc -> OperaView.interrupt());
        client.waitTicks(4);
    }

    private static void positionReserve(ServerPlayer p, Vec3 pos) {
        for (var actor : p.level().getEntitiesOfClass(
                com.myriad.character.skills.huzuo.ActorEntity.class,
                p.getBoundingBox().inflate(12.0))) {
            if (actor.ownerId() == p.getId() && !actor.paper()) {
                actor.setPos(pos.x, pos.y, pos.z);
                actor.setYRot(0f);
                actor.setYHeadRot(0f);
            }
        }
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
                TwinState.refill(p);
                TwinControls.press(p, 5);
            });
            recordTicks(client, out, prefix, idx, 10, completed, total);
            idx += 10;
        }
        recordTicks(client, out, prefix, idx, 6, completed, total);
    }

    private static void recordZuoQ(ClientGameTestContext client,
                                   net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                   Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 0));
        recordTicks(client, out, prefix, 0, 12, completed, total);
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 0));
        recordTicks(client, out, prefix, 12, 12, completed, total);
    }

    private static void recordWeiQ(ClientGameTestContext client,
                                   net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                   Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 0));
        recordTicks(client, out, prefix, 0, 14, completed, total);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            TwinControls.press(p, 0);
        });
        recordTicks(client, out, prefix, 14, 10, completed, total);
    }

    private static void recordZuoW(ClientGameTestContext client,
                                   net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                   Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 1));
        recordTicks(client, out, prefix, 0, 12, completed, total);
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 1));
        recordTicks(client, out, prefix, 12, 10, completed, total);
    }

    private static void recordWeiW(ClientGameTestContext client,
                                   net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                   Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 1));
        recordTicks(client, out, prefix, 0, 14, completed, total);
    }

    private static void recordZuoE1(ClientGameTestContext client,
                                    net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                    Path out, String prefix, AtomicInteger completed, int[] total) {
        // Turn toward reserve partner behind HOME (-Z) so Tightrope hooks directly to partner
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 180f, 0f);
            p.setYHeadRot(180f);
            p.setYBodyRot(180f);
        });
        client.waitTicks(2);
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 2));
        recordTicks(client, out, prefix, 0, 16, completed, total);
    }

    private static void recordWeiE1(ClientGameTestContext client,
                                    net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                    Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 2));
        recordTicks(client, out, prefix, 0, 16, completed, total);
    }

    private static void recordE2(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 2));
        recordTicks(client, out, prefix, 0, 16, completed, total);
    }

    private static void recordR1(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 3));
        recordTicks(client, out, prefix, 0, 34, completed, total);
    }

    private static void recordR2(ClientGameTestContext client,
                                 net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> TwinControls.press(s.getPlayerList().getPlayers().getFirst(), 3));
        // Include the second beat after 7 ticks of windup and the 20-tick escape window.
        recordTicks(client, out, prefix, 0, 34, completed, total);
    }

    private static void recordSwap(ClientGameTestContext client,
                                   net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                   Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            TwinState.refill(p);
            TwinControls.press(p, 4);
        });
        recordTicks(client, out, prefix, 0, 14, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int ticks, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> OperaView.inspect());
        recordTicks(client, out, prefix, 0, ticks, completed, total);
    }
}
