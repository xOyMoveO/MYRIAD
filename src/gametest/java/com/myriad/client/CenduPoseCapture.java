package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.cendu.CenduTideCrests;
import com.myriad.client.firstperson.dagger.CenduSpearView;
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
 * Opt-in synthetic client frame-sequence capture for Cendu (渡卫·岑渡 / liangchao_spear):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (dual-hand grip, sprint waist/leg connection, rear cloak
 * & front cord, full kit, left-hand mirror, and FP/TP inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class CenduPoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private CenduPoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_CENDU_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/cendu-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.CENDU);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null
                && "cendu".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get()), 120);

        int[] saved = client.computeOnClient(mc -> new int[]{
                mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                Option.DAMAGE.value(), Option.EFFECTS.value(), Option.CENDU_COSMETICS.value()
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
                Option.CENDU_COSMETICS.set(1);
                mc.setScreenAndShow(null);
                mc.getWindow().setWindowed(1280, 720);
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                mc.options.broadcastOptions();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                TrainingCamera.view = null;
                if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            // Wait past initial PICK + PLANT showcase (40 ticks) to settle in true idle.
            client.waitTicks(44);

            // =================================================================
            // PART 1: FIRST-PERSON — CONTINUOUS SEQUENCES FOR VIDEO REVIEW
            // =================================================================
            resetPose(client, server, false, false, false, 0.0, false);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Sprint (10t via live forward+sprint keys) -> immediate sprint-to-basic thrust (14t)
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
                CenduSpearView.attack(mc);
            });
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            recordTicks(client, out, "fp-sprint-attack", 0, 14, 1, completed, total);

            // Basic attack 4-hit combo (with dummy at tip range 4.6m for real hit-stop & post-recovery dip check)
            resetPose(client, server, false, false, false, 4.6, false);
            recordBasicCombo(client, server, out, "fp-basic", 4, completed, total);

            // Close-range short-grip jab (dummy at 1.6m)
            resetPose(client, server, false, false, false, 1.6, false);
            recordBasicCombo(client, server, out, "fp-short", 1, completed, total);

            // Q: SidestepThrust (6t forward dash + thrust)
            resetPose(client, server, false, false, false, 7.0, false);
            recordSkill(client, server, out, "fp-q", CharacterType.SLOT_Q, 18, completed, total);

            // W: YieldShore (5t back retreat + settle)
            resetPose(client, server, false, false, false, 4.5, false);
            recordSkill(client, server, out, "fp-w", CharacterType.SLOT_W, 14, completed, total);

            // E-A: BridgeGuard (5t windup + 15t brace)
            resetPose(client, server, false, false, false, 4.0, false);
            recordSkill(client, server, out, "fp-ea", CharacterType.SLOT_E, 18, completed, total);

            // E-B: MeasureTide (4t charge + long thrust)
            resetPose(client, server, false, true, false, 5.2, true);
            recordSkill(client, server, out, "fp-eb", CharacterType.SLOT_E, 18, completed, total);

            // R-A: CloseCrossing (11t windup + wide sweep + low recovery)
            resetPose(client, server, false, false, false, 4.8, true);
            recordSkill(client, server, out, "fp-ra", CharacterType.SLOT_R, 28, completed, total);

            // R-B: BreakTide (13t windup + 8t rush + break thrust & wave)
            resetPose(client, server, false, false, true, 7.5, true);
            recordSkill(client, server, out, "fp-rb", CharacterType.SLOT_R, 30, completed, total);

            // Right-hand inspect (full 3 crests + tip window linkage)
            resetPose(client, server, false, false, false, 0.0, true);
            recordInspect(client, out, "fp-inspect-right", 34, 2, completed, total);

            // Left-hand mirror: idle + basic + inspect
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 4.6, false);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasicCombo(client, server, out, "fp-basic-left", 2, completed, total);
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

            // Static TP views: Idle front/back/side + dual-palm grip close-up + full crest cloak back
            resetPose(client, server, false, false, false, 0.0, false);
            setThirdPersonView(client, HOME.add(-0.85, 1.38, 2.75), HOME.add(0, 1.00, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(0.45, 1.48, -2.75), HOME.add(0, 1.04, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(-2.65, 1.28, 0.50), HOME.add(0, 1.00, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // High-res dual-palm grip close-up
            setThirdPersonView(client, HOME.add(-1.18, 1.12, 1.15), HOME.add(-0.08, 0.96, 0.25));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // Full 3-crest cloak + front cord close-up
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(0.55, 1.42, -2.25), HOME.add(0, 1.02, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-cloak-back-closeup.png"), completed, total);

            // Left-hand TP idle
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 0.0, false);
            setThirdPersonView(client, HOME.add(0.85, 1.38, 2.75), HOME.add(0, 1.00, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // TP Sprint (side-front + back-quarter + waist/leg close-up) -> Sprint-to-attack
            resetPose(client, server, false, false, false, 0.0, false);
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            });
            for (int k = 0; k < 10; k++) {
                client.waitTicks(1);
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-2.35, 1.34, 1.65), pos.add(0, 0.95, 0.15));
                snap(client, out.resolve(String.format("tp-sprint-side-%02d.png", k)), completed, total);
            }
            for (int k = 0; k < 6; k++) {
                client.waitTicks(1);
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.65, 1.44, -2.20), pos.add(0, 1.00, 0.10));
                snap(client, out.resolve(String.format("tp-sprint-back-%02d.png", k)), completed, total);
            }
            {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-1.38, 1.04, 0.72), pos.add(0, 0.86, 0.08));
                snap(client, out.resolve("tp-sprint-waist-closeup.png"), completed, total);
            }
            client.runOnClient(mc -> {
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                if (mc.player != null) mc.player.setSprinting(false);
                CenduSpearView.attack(mc);
            });
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(false));
            for (int k = 0; k < 12; k++) {
                Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
                setThirdPersonView(client, pos.add(-2.15, 1.38, 2.05), pos.add(0, 1.00, 0.15));
                snap(client, out.resolve(String.format("tp-sprint-attack-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }

            // TP Basic 4-hit combo (F5 local attack)
            resetPose(client, server, false, false, false, 4.6, false);
            setThirdPersonView(client, HOME.add(-2.30, 1.42, 2.35), HOME.add(0, 1.00, 0.30));
            recordBasicCombo(client, server, out, "tp-basic", 4, completed, total);

            // TP Q: SidestepThrust (dynamic camera follows dash)
            resetPose(client, server, false, false, false, 7.0, false);
            recordSkillTpFollow(client, server, out, "tp-q", CharacterType.SLOT_Q, 18, completed, total);

            // TP W: YieldShore (dynamic camera follows retreat)
            resetPose(client, server, false, false, false, 4.5, false);
            recordSkillTpFollow(client, server, out, "tp-w", CharacterType.SLOT_W, 14, completed, total);

            // TP E-A: BridgeGuard
            resetPose(client, server, false, false, false, 4.0, false);
            setThirdPersonView(client, HOME.add(-2.35, 1.44, 2.40), HOME.add(0, 1.02, 0.25));
            recordSkill(client, server, out, "tp-ea", CharacterType.SLOT_E, 18, completed, total);

            // TP E-B: MeasureTide
            resetPose(client, server, false, true, false, 5.2, true);
            setThirdPersonView(client, HOME.add(-2.35, 1.44, 2.40), HOME.add(0, 1.02, 0.25));
            recordSkill(client, server, out, "tp-eb", CharacterType.SLOT_E, 18, completed, total);

            // TP R-A: CloseCrossing
            resetPose(client, server, false, false, false, 4.8, true);
            setThirdPersonView(client, HOME.add(-2.55, 1.52, 2.55), HOME.add(0, 1.04, 0.25));
            recordSkill(client, server, out, "tp-ra", CharacterType.SLOT_R, 28, completed, total);

            // TP R-B: BreakTide (dynamic camera follows dash + break thrust)
            resetPose(client, server, false, false, true, 7.5, true);
            recordSkillTpFollow(client, server, out, "tp-rb", CharacterType.SLOT_R, 30, completed, total);

            // TP Inspect (F5)
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(-1.72, 1.38, 2.20), HOME.add(0, 1.04, 0.12));
            recordInspect(client, out, "tp-inspect", 22, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() >= expected, 240);
            System.out.println("[MYRIAD-CENDU-POSE-CAPTURE] PASS: frames=" + completed.get() + " out=" + out.toAbsolutePath());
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
                Option.CENDU_COSMETICS.set(saved[4]);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                CenduSpearView.reset();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                p.setMainArm(originalHand);
                AbilityRuntime.clear(p);
                CenduTideCrests.clear(p);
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
            data.setSkillLevel(FirstGroupSkills.node("cendu", i).getId(), 0);
        }
        data.setSkillLevel(FirstGroupSkills.node("cendu", pb ? 1 : 0).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("cendu", 2).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("cendu", 3).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("cendu", eb ? 5 : 4).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("cendu", rb ? 7 : 6).getId(), 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("cendu", i).getId(), 0);
        }
        data.setMana(900);
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean pb, boolean eb, boolean rb, double dummyDist, boolean fullCrests) {
        client.runOnClient(mc -> {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            if (mc.player != null) mc.player.setSprinting(false);
        });
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            CenduTideCrests.clear(p);
            ModShieldSystem.clearFor(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, pb, eb, rb);
            if (fullCrests) {
                CenduTideCrests.add(p, 3);
                CenduTideCrests.openTipWindow(p, 160);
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
        client.runOnClient(mc -> CenduSpearView.reset());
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
            client.runOnClient(mc -> CenduSpearView.attack(mc));
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                var target = p.level().getEntitiesOfClass(LivingEntity.class,
                        p.getBoundingBox().inflate(6.0), e -> e != p && JiarenManager.isJiaren(e.getUUID()))
                        .stream().findFirst().orElse(null);
                if (target != null) {
                    CenduTideCrests.onBasicHit(p, target);
                }
            });
            int frames = (h == hits - 1) ? 15 : 10;
            recordTicks(client, out, prefix, idx, frames, 1, completed, total);
            idx += frames;
        }
    }

    private static void recordSkill(ClientGameTestContext client, TestServerContext server, Path out,
                                    String prefix, int slot, int frames, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, slot);
        });
        recordTicks(client, out, prefix, 0, frames, 1, completed, total);
    }

    private static void recordSkillTpFollow(ClientGameTestContext client, TestServerContext server, Path out,
                                            String prefix, int slot, int frames, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            SkillSystem.cast(p, slot);
        });
        for (int i = 0; i < frames; i++) {
            Vec3 pos = client.computeOnClient(mc -> mc.player == null ? HOME : mc.player.position());
            setThirdPersonView(client, pos.add(-2.35, 1.44, 2.35), pos.add(0, 1.02, 0.25));
            snap(client, out.resolve(String.format("%s-%02d.png", prefix, i)), completed, total);
            client.waitTicks(1);
        }
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int frames, int stepTicks, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> CenduSpearView.inspect());
        recordTicks(client, out, prefix, 0, frames, stepTicks, completed, total);
    }
}
