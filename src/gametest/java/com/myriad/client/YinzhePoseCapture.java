package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.yinzhe.GuState;
import com.myriad.character.skills.yinzhe.YinzheRework;
import com.myriad.client.firstperson.QianyaView;
import com.myriad.client.state.ClientPreferences.Option;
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
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame capture for Yinzhe (蛊师·殷蛰):
 * records first-person (right/left idle, sprint, 4-hit combo, Q1/Q2, W hold/drain/hook,
 * E1 pounce, E2 molt, R1 devour, R2 hive + transformed form, right/left inspect) and
 * third-person (turnarounds, sprint, 4-hit combo, Q/W/E/R, inspect, R2 hive form) at
 * deterministic studio angles. Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class YinzhePoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private YinzhePoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_YINZHE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/yinzhe-film");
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
            CharacterActions.chooseCharacter(player, CharacterType.YINZHE);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "yinzhe".equals(ClientDataHolder.characterId()), 160);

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
            // PART 1: FIRST-PERSON (HUD visible to check crosshair clearance)
            // =================================================================
            resetPose(client, server, false, false, 3.0);
            client.waitTicks(10);
            snap(client, out.resolve("fp-idle-right.png"), completed, total);

            // First-person sprint
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            client.waitTicks(8);
            snap(client, out.resolve("fp-sprint.png"), completed, total);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
            });
            resetPose(client, server, false, false, 3.0);

            // Left-hand idle + 2-hit swing
            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-left.png"), completed, total);
            recordCombo(client, server, out, "fp-combo-left", 2, completed, total);
            setHand(client, HumanoidArm.RIGHT);
            client.waitTicks(6);

            // Right-hand 4-hit combo (FIRST -> SECOND -> THIRD -> FINAL)
            resetPose(client, server, false, false, 2.8);
            recordCombo(client, server, out, "fp-combo-right", 4, completed, total);

            // Q1 sweep -> Q2 thrust
            resetPose(client, server, false, false, 3.2);
            recordQ(client, server, out, "fp-q-rend", completed, total);

            // W hold + hook (pull at >= 10 stacks) & quick drain
            resetPose(client, server, false, false, 3.4);
            stackVenom(server, 12);
            client.waitTicks(2);
            recordWHook(client, server, out, "fp-w-hook", completed, total);

            resetPose(client, server, false, false, 3.0);
            stackVenom(server, 6);
            client.waitTicks(2);
            recordWDrain(client, server, out, "fp-w-drain", completed, total);

            // E1 Pounce
            resetPose(client, server, false, false, 4.2);
            recordCast(client, server, out, "fp-e1-pounce", 2, 12, completed, total);

            // E2 Molt
            resetPose(client, server, true, false, 3.0);
            recordCast(client, server, out, "fp-e2-molt", 2, 12, completed, total);

            // R1 Devour (requires >= 5 venom on hero dummy)
            resetPose(client, server, false, false, 3.2);
            stackVenom(server, 12);
            client.waitTicks(2);
            recordCast(client, server, out, "fp-r1-devour", 3, 22, completed, total);

            // R2 Hive transform + transformed idle + transformed slash
            resetPose(client, server, false, true, 2.8);
            recordCast(client, server, out, "fp-r2-hive", 3, 22, completed, total);
            client.waitTicks(6);
            snap(client, out.resolve("fp-idle-hive.png"), completed, total);
            recordCombo(client, server, out, "fp-hive-combo", 2, completed, total);

            // Inspect (right & left)
            resetPose(client, server, false, false, 3.2);
            recordInspect(client, out, "fp-inspect-right", 28, completed, total);
            setHand(client, HumanoidArm.LEFT);
            client.waitTicks(6);
            recordInspect(client, out, "fp-inspect-left", 20, completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // =================================================================
            // PART 2: THIRD-PERSON (HUD hidden, fixed studio camera angles)
            // =================================================================
            client.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            resetPose(client, server, false, false, 3.2);
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(6);

            // Idle turnarounds (front, 3/4, side, back, left-hand)
            setThirdPersonView(client, HOME.add(0.55, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.05, 1.42, 2.15), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-threeq.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.75, 1.35, 0.75), HOME.add(0, 1.02, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            setThirdPersonView(client, HOME.add(-0.55, 1.48, -2.95), HOME.add(0, 1.05, 0));
            client.waitTicks(3);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setHand(client, HumanoidArm.LEFT);
            setThirdPersonView(client, HOME.add(-0.65, 1.38, 2.85), HOME.add(0, 1.02, 0));
            client.waitTicks(4);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, HumanoidArm.RIGHT);

            // Third-person sprint run
            resetPose(client, server, false, false, 9.0);
            recordThirdPersonRun(client, out, "tp-run", completed, total);

            // Third-person 4-hit combo
            resetPose(client, server, false, false, 2.8);
            setThirdPersonView(client, HOME.add(2.15, 1.48, 2.25), HOME.add(0, 1.02, 0.35));
            recordCombo(client, server, out, "tp-combo", 4, completed, total);

            // Third-person Q1/Q2
            resetPose(client, server, false, false, 3.2);
            setThirdPersonView(client, HOME.add(2.25, 1.52, 2.35), HOME.add(0, 1.02, 0.45));
            recordQ(client, server, out, "tp-q-rend", completed, total);

            // Third-person W hook & drain
            resetPose(client, server, false, false, 3.4);
            stackVenom(server, 12);
            client.waitTicks(2);
            setThirdPersonView(client, HOME.add(2.15, 1.46, 2.35), HOME.add(0, 1.02, 0.45));
            recordWHook(client, server, out, "tp-w-hook", completed, total);

            resetPose(client, server, false, false, 3.0);
            stackVenom(server, 6);
            client.waitTicks(2);
            setThirdPersonView(client, HOME.add(2.15, 1.46, 2.35), HOME.add(0, 1.02, 0.45));
            recordWDrain(client, server, out, "tp-w-drain", completed, total);

            // Third-person E1 Pounce
            resetPose(client, server, false, false, 4.4);
            recordThirdPersonPounce(client, server, out, "tp-e1-pounce", completed, total);

            // Third-person E2 Molt
            resetPose(client, server, true, false, 3.0);
            setThirdPersonView(client, HOME.add(2.0, 1.5, 2.3), HOME.add(0, 1.02, 0.2));
            recordCast(client, server, out, "tp-e2-molt", 2, 12, completed, total);

            // Third-person R1 Devour
            resetPose(client, server, false, false, 3.2);
            stackVenom(server, 12);
            client.waitTicks(2);
            setThirdPersonView(client, HOME.add(2.2, 1.55, 2.5), HOME.add(0, 1.05, 0.45));
            recordCast(client, server, out, "tp-r1-devour", 3, 22, completed, total);

            // Third-person Inspect
            resetPose(client, server, false, false, 3.2);
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(4);
            setThirdPersonView(client, HOME.add(1.35, 1.36, 2.25), HOME.add(0, 1.04, 0.15));
            recordInspect(client, out, "tp-inspect", 24, completed, total);

            // Third-person R2 Hive transform + turnarounds + hive combo
            resetPose(client, server, false, true, 2.8);
            setThirdPersonView(client, HOME.add(2.55, 1.65, 2.95), HOME.add(0, 1.15, 0.15));
            recordCast(client, server, out, "tp-r2-hive", 3, 22, completed, total);
            server.runOnServer(s -> JiarenManager.clearOwned(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(4);

            setThirdPersonView(client, HOME.add(0.85, 1.55, 3.45), HOME.add(0, 1.15, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-hive-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(2.45, 1.58, 2.55), HOME.add(0, 1.15, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-hive-threeq.png"), completed, total);

            setThirdPersonView(client, HOME.add(-0.75, 1.62, -3.55), HOME.add(0, 1.18, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-hive-back.png"), completed, total);

            client.waitFor(mc -> completed.get() >= total[0], 240);
            System.out.println("[YINZHE-CAPTURE] Wrote " + completed.get() + " frames to " + out.toAbsolutePath());
        } finally {
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                TrainingCamera.view = null;
                mc.options.setCameraType(originalCamera);
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
                if (mc.gui.hud.isHidden() != originalHudHidden) mc.gui.hud.toggle();
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.getWindow().setWindowed(saved[0], saved[1]);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                JiarenManager.clearOwned(p);
                AbilityRuntime.clear(p);
                GuState.clear(p, false);
                TrainingMode.setNoCooldown(false);
                TrainingMode.setNoMana(false);
            });
            client.waitTicks(4);
        }
    }

    private static void setupBuild(ServerPlayer player, boolean moltBranch, boolean hiveBranch) {
        var data = PlayerDataProvider.get(player);
        data.setLevel(12);
        data.setMana(900f);
        data.refundAllSkillPointsForTraining();
        for (int idx : new int[]{0, 2, 3, moltBranch ? 5 : 4, hiveBranch ? 7 : 6}) {
            var node = FirstGroupSkills.node("yinzhe", idx);
            data.setSkillLevel(node.getId(), node.maxRank());
        }
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("yinzhe", i).getId(), 0);
        }
        player.setHealth(player.getMaxHealth());
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean moltBranch, boolean hiveBranch, double dummyDist) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            GuState.clear(p, false);
            setupBuild(p, moltBranch, hiveBranch);
            p.setDeltaMovement(Vec3.ZERO);
            p.setSprinting(false);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            JiarenManager.clearOwned(p);
            LivingEntity dummy = JiarenManager.createPracticeTarget(p);
            if (dummy != null) {
                dummy.setPos(HOME.add(0, 0, dummyDist));
                dummy.setYRot(180f);
                dummy.setYHeadRot(180f);
                dummy.setCustomNameVisible(false);
                dummy.setHealth(dummy.getMaxHealth());
            }
            PlayerDataProvider.syncToClient(p);
        });
        client.runOnClient(mc -> {
            QianyaView.reset();
            if (mc.player != null) {
                mc.player.setYRot(0f);
                mc.player.setXRot(0f);
                mc.player.setYHeadRot(0f);
                mc.player.setYBodyRot(0f);
            }
        });
        client.waitTicks(6);
    }

    private static void stackVenom(TestServerContext server, int hits) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            LivingEntity target = findDummy(p);
            if (target == null) return;
            for (int i = 0; i < hits; i++) {
                GuState.basic(p, target);
                target.setHealth(target.getMaxHealth());
            }
        });
    }

    private static LivingEntity findDummy(ServerPlayer p) {
        return p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(12),
                e -> e != p && JiarenManager.isJiaren(e.getUUID())).stream().findFirst().orElse(null);
    }

    private static void setHand(ClientGameTestContext client, HumanoidArm arm) {
        client.runOnClient(mc -> {
            mc.options.mainHand().set(arm);
            mc.options.broadcastOptions();
        });
    }

    private static void setThirdPersonView(ClientGameTestContext client, Vec3 cam, Vec3 focus) {
        Vec3 delta = focus.subtract(cam);
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z)));
        client.runOnClient(mc -> TrainingCamera.view = new TrainingCamera.View(cam, yaw, pitch));
    }

    private static void snap(ClientGameTestContext client, Path file, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> TrainingCamera.capture(mc, 0.5f, file, completed));
        total[0]++;
    }

    private static void stepSubFrames(ClientGameTestContext client, Path out, String prefix,
                                      int tickIdx, AtomicInteger completed, int[] total) {
        client.waitTicks(1);
        for (int sub = 0; sub < 2; sub++) {
            float pt = sub == 0 ? 0.25f : 0.75f;
            int idx = tickIdx * 2 + sub;
            client.runOnClient(mc -> TrainingCamera.capture(mc, pt,
                    out.resolve("%s-%03d.png".formatted(prefix, idx)), completed));
            total[0]++;
        }
    }

    private static void recordCombo(ClientGameTestContext client, TestServerContext server, Path out,
                                    String prefix, int hits, AtomicInteger completed, int[] total) {
        int ticksPerHit = 9;
        int totalTicks = hits * ticksPerHit + 6;
        for (int i = 0; i < totalTicks; i++) {
            if (i >= 2 && (i - 2) % ticksPerHit == 0 && (i - 2) / ticksPerHit < hits) {
                server.runOnServer(s -> {
                    var p = s.getPlayerList().getPlayers().getFirst();
                    LivingEntity target = findDummy(p);
                    if (target != null) {
                        GuState.basic(p, target);
                        target.setHealth(target.getMaxHealth());
                    }
                });
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordQ(ClientGameTestContext client, TestServerContext server, Path out,
                                String prefix, AtomicInteger completed, int[] total) {
        for (int i = 0; i < 26; i++) {
            if (i == 2 || i == 14) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 0));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordWHook(ClientGameTestContext client, TestServerContext server, Path out,
                                    String prefix, AtomicInteger completed, int[] total) {
        for (int i = 0; i < 20; i++) {
            if (i == 2) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 1));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordWDrain(ClientGameTestContext client, TestServerContext server, Path out,
                                     String prefix, AtomicInteger completed, int[] total) {
        for (int i = 0; i < 16; i++) {
            if (i == 2) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 1));
            } else if (i == 4) {
                server.runOnServer(s -> YinzheRework.releaseKey(s.getPlayerList().getPlayers().getFirst()));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordCast(ClientGameTestContext client, TestServerContext server, Path out,
                                   String prefix, int slot, int ticks, AtomicInteger completed, int[] total) {
        for (int i = 0; i < ticks; i++) {
            if (i == 2) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), slot));
            }
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordThirdPersonPounce(ClientGameTestContext client, TestServerContext server, Path out,
                                                String prefix, AtomicInteger completed, int[] total) {
        for (int i = 0; i < 14; i++) {
            if (i == 2) {
                server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), 2));
            }
            Vec3 pos = client.computeOnClient(mc -> mc.player != null ? mc.player.position() : HOME);
            setThirdPersonView(client, pos.add(2.35, 1.5, 1.95), pos.add(0, 1.0, 0.35));
            stepSubFrames(client, out, prefix, i, completed, total);
        }
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int frames, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> QianyaView.inspect());
        int step = Math.max(1, 74 / frames);
        for (int i = 0; i < frames; i++) {
            client.waitTicks(step);
            int idx = i;
            client.runOnClient(mc -> TrainingCamera.capture(mc, 0.5f,
                    out.resolve("%s-%03d.png".formatted(prefix, idx)), completed));
            total[0]++;
        }
    }

    private static void recordThirdPersonRun(ClientGameTestContext client, Path out, String prefix,
                                             AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(true);
            if (mc.player != null) mc.player.setSprinting(true);
        });
        try {
            for (int i = 0; i < 14; i++) {
                Vec3 pos = client.computeOnClient(mc -> mc.player != null ? mc.player.position() : HOME);
                setThirdPersonView(client, pos.add(2.3, 1.42, 1.7), pos.add(0, 1.0, 0.2));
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
