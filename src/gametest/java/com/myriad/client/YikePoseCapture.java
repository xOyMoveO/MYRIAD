package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.character.skills.yike.YikeRework;
import com.myriad.client.firstperson.ranged.YikeWeaponView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.YikeClientState;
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
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame-sequence capture for Yike (虹轨·伊珂 / 虹烈):
 * records continuous per-tick first-person and third-person sequences (for video review)
 * plus dedicated anatomical close-ups (grip, sprint, full kit, left-hand, inspect).
 * Does not certify subjective visual or feel quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class YikePoseCapture {
    private static final Vec3 HOME = new Vec3(0.5, 65.0, 10.5);

    private YikePoseCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        String customDir = System.getenv("MYRIAD_YIKE_POSE_CAPTURE_DIR");
        Path out = (customDir != null && !customDir.isBlank())
                ? Path.of(customDir)
                : Path.of("../build/yike-pose-film/current");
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
            CharacterActions.chooseCharacter(player, CharacterType.YIKE);
            player.getInventory().setSelectedSlot(0);
            setupBuild(player, false, false, false);
            player.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.syncToClient(player);
        });
        client.waitFor(mc -> mc.player != null && "yike".equals(ClientDataHolder.characterId()), 120);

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
            resetPose(client, server, false, false, false, 8.0, false);
            recordTicks(client, out, "fp-idle-right", 0, 6, 1, completed, total);

            // Sprint (10t) -> immediate sprint-to-basic attack (10t)
            for (int k = 0; k < 10; k++) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
                client.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setSprinting(true);
                });
                snap(client, out.resolve(String.format("fp-sprint-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                YikeBasicAttack.tryFire(p);
            });
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            recordTicks(client, out, "fp-sprint-attack", 0, 10, 1, completed, total);

            // Basic attack 2-shot cadence
            resetPose(client, server, false, false, false, 8.0, false);
            recordBasic(client, server, out, "fp-basic", completed, total);

            // Q: Rainbow Shell (5t windup + shot + settle)
            resetPose(client, server, false, false, false, 9.0, false);
            recordQ(client, server, out, "fp-q", completed, total);

            // W: Refraction Denial (prism placement burst)
            resetPose(client, server, false, false, false, 9.0, false);
            recordW(client, server, out, "fp-w", completed, total);

            // E-A: Fixed Artillery deploy + shell fire
            resetPose(client, server, false, false, false, 10.0, false);
            recordEA(client, server, out, "fp-ea", completed, total);

            // E-B: Mobile Array deploy + mobile shell fire
            resetPose(client, server, true, true, false, 10.0, false);
            recordEB(client, server, out, "fp-eb", completed, total);

            // R-A: Distant Bombardment (12t windup + heavy fire + settle)
            resetPose(client, server, false, false, false, 10.0, false);
            recordRA(client, server, out, "fp-ra", completed, total);

            // R-B: Prismatic Beam (12t charge + sustained beam)
            resetPose(client, server, false, false, true, 10.0, false);
            recordRB(client, server, out, "fp-rb", completed, total);

            // Inspect (Right, mechanism-linked with prisms + shield)
            resetPose(client, server, false, false, false, 0.0, true);
            recordInspect(client, out, "fp-inspect-right", 24, 3, completed, total);

            // Left main hand: Idle + Basic + Inspect
            setHand(client, server, HumanoidArm.LEFT);
            resetPose(client, server, false, false, false, 8.0, true);
            recordTicks(client, out, "fp-idle-left", 0, 5, 1, completed, total);
            recordBasic(client, server, out, "fp-basic-left", completed, total);
            resetPose(client, server, false, false, false, 0.0, true);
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
            resetPose(client, server, false, false, false, 0.0, false);
            setThirdPersonView(client, HOME.add(-1.55, 1.48, 2.35), HOME.add(0, 1.05, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-front.png"), completed, total);

            setThirdPersonView(client, HOME.add(1.35, 1.56, -2.25), HOME.add(0, 1.08, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-back.png"), completed, total);

            setThirdPersonView(client, HOME.add(-2.45, 1.38, 0.25), HOME.add(0, 1.05, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-side.png"), completed, total);

            // High-res right-hand cannon grip & arm clearance close-up
            setThirdPersonView(client, HOME.add(-1.12, 1.16, 1.12), HOME.add(-0.24, 0.96, 0.16));
            client.waitTicks(2);
            snap(client, out.resolve("tp-grip-closeup.png"), completed, total);

            // Left-hand idle
            setHand(client, server, HumanoidArm.LEFT);
            client.waitTicks(4);
            setThirdPersonView(client, HOME.add(1.55, 1.48, 2.35), HOME.add(0, 1.05, 0));
            client.waitTicks(2);
            snap(client, out.resolve("tp-idle-left.png"), completed, total);
            setHand(client, server, HumanoidArm.RIGHT);

            // Sprint side + back (also check waist/legs & dorsal fin/prisms)
            resetPose(client, server, false, false, false, 0.0, false);
            for (int k = 0; k < 10; k++) {
                int step = k;
                server.runOnServer(s -> {
                    var p = s.getPlayerList().getPlayers().getFirst();
                    p.setSprinting(true);
                    p.setDeltaMovement(0, 0, 0.24);
                    p.connection.teleport(HOME.x, HOME.y, HOME.z + step * 0.22, 0f, 0f);
                });
                client.runOnClient(mc -> {
                    if (mc.player != null) {
                        mc.player.setSprinting(true);
                        mc.player.walkAnimation.update(0.75f, 1.0f, 1.0f);
                    }
                });
                Vec3 cur = HOME.add(0, 0, step * 0.22);
                setThirdPersonView(client, cur.add(-2.35, 1.42, 0.55), cur.add(0, 1.02, 0.1));
                client.waitTicks(1);
                snap(client, out.resolve(String.format("tp-sprint-side-%02d.png", k)), completed, total);
            }
            for (int k = 0; k < 8; k++) {
                int step = k;
                server.runOnServer(s -> {
                    var p = s.getPlayerList().getPlayers().getFirst();
                    p.setSprinting(true);
                    p.connection.teleport(HOME.x, HOME.y, HOME.z + step * 0.22, 0f, 0f);
                });
                client.runOnClient(mc -> {
                    if (mc.player != null) {
                        mc.player.setSprinting(true);
                        mc.player.walkAnimation.update(0.75f, 1.0f, 1.0f);
                    }
                });
                Vec3 cur = HOME.add(0, 0, step * 0.22);
                setThirdPersonView(client, cur.add(1.40, 1.56, -2.35), cur.add(0, 1.06, 0.1));
                client.waitTicks(1);
                snap(client, out.resolve(String.format("tp-sprint-back-%02d.png", k)), completed, total);
            }

            // Sprint -> Immediate Basic Attack transition (checks arm/cannon pass-through)
            resetPose(client, server, false, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.10, 1.44, 2.05), HOME.add(0, 1.04, 0.25));
            for (int k = 0; k < 4; k++) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setSprinting(true));
                client.runOnClient(mc -> {
                    if (mc.player != null) {
                        mc.player.setSprinting(true);
                        mc.player.walkAnimation.update(0.70f, 1.0f, 1.0f);
                    }
                });
                snap(client, out.resolve(String.format("tp-sprint-attack-%02d.png", k)), completed, total);
                client.waitTicks(1);
            }
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setSprinting(false);
                YikeBasicAttack.tryFire(p);
            });
            client.runOnClient(mc -> {
                if (mc.player != null) mc.player.setSprinting(false);
            });
            recordTicks(client, out, "tp-sprint-attack", 4, 10, 1, completed, total);

            // Third-person Basic Attack
            resetPose(client, server, false, false, false, 8.0, false);
            setThirdPersonView(client, HOME.add(-2.10, 1.44, 2.15), HOME.add(0, 1.04, 0.30));
            recordBasic(client, server, out, "tp-basic", completed, total);

            // Third-person Q: Rainbow Shell
            resetPose(client, server, false, false, false, 9.0, false);
            setThirdPersonView(client, HOME.add(-2.15, 1.44, 2.25), HOME.add(0, 1.04, 0.35));
            recordQ(client, server, out, "tp-q", completed, total);

            // Third-person W: Refraction Denial
            resetPose(client, server, false, false, false, 9.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.25), HOME.add(0, 1.05, 0.35));
            recordW(client, server, out, "tp-w", completed, total);

            // Third-person E-A: Fixed Artillery + waist close-up
            resetPose(client, server, false, false, false, 10.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.46, 2.35), HOME.add(0, 1.05, 0.35));
            recordEA(client, server, out, "tp-ea", completed, total);
            setThirdPersonView(client, HOME.add(-1.28, 1.04, 1.24), HOME.add(0, 0.86, 0.08));
            client.waitTicks(1);
            snap(client, out.resolve("tp-ea-waist-closeup.png"), completed, total);

            // Third-person E-B: Mobile Array
            resetPose(client, server, true, true, false, 10.0, false);
            setThirdPersonView(client, HOME.add(-2.25, 1.48, 2.35), HOME.add(0, 1.05, 0.35));
            recordEB(client, server, out, "tp-eb", completed, total);

            // Third-person R-A: Distant Bombardment
            resetPose(client, server, false, false, false, 10.0, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.54, 2.40), HOME.add(0, 1.08, 0.40));
            recordRA(client, server, out, "tp-ra", completed, total);

            // Third-person R-B: Prismatic Beam
            resetPose(client, server, false, false, true, 10.0, false);
            setThirdPersonView(client, HOME.add(-2.45, 1.50, 2.45), HOME.add(0, 1.06, 0.45));
            recordRB(client, server, out, "tp-rb", completed, total);

            // Third-person Inspect
            resetPose(client, server, false, false, false, 0.0, true);
            setThirdPersonView(client, HOME.add(-1.45, 1.38, 2.25), HOME.add(0, 1.05, 0.05));
            recordInspect(client, out, "tp-inspect", 22, 3, completed, total);

            int expected = total[0];
            client.waitFor(mc -> completed.get() == expected, 300);
            System.out.println("[MYRIAD-YIKE-POSE-CAPTURE] wrote " + expected + " frames to " + out.toAbsolutePath());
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
                YikeRework.clear(p);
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
        for (int i = 0; i < 8; i++) data.setSkillLevel(FirstGroupSkills.node("yike", i).getId(), 0);
        data.setSkillLevel(FirstGroupSkills.node("yike", usePB ? 1 : 0).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("yike", 2).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("yike", 3).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("yike", useEB ? 5 : 4).getId(), 1);
        data.setSkillLevel(FirstGroupSkills.node("yike", useRB ? 7 : 6).getId(), 1);
        for (int i = 0; i < 8; i++) {
            data.setCooldown(FirstGroupSkills.node("yike", i).getId(), 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    private static void resetPose(ClientGameTestContext client, TestServerContext server,
                                  boolean usePB, boolean useEB, boolean useRB,
                                  double dummyDist, boolean empoweredInspect) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            YikeRework.clear(p);
            ModShieldSystem.clearFor(p);
            JiarenManager.clearOwned(p);
            setupBuild(p, usePB, useEB, useRB);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            p.removeAllEffects();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            p.setYHeadRot(0f);
            p.setYBodyRot(0f);
            if (empoweredInspect) {
                var w = FirstGroupSkills.node("yike", 3);
                RefractionPrisms.spawn(AbilityRuntime.context(p, w), HOME.add(-2.5, 0, 5.5), new Vec3(0, 0, 1));
                RefractionPrisms.spawn(AbilityRuntime.context(p, w), HOME.add(2.5, 0, 5.5), new Vec3(0, 0, 1));
                ModShieldSystem.grant(p, "yike_inspect_demo", 120f, 200);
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
        client.runOnClient(mc -> {
            YikeClientState.reset();
            YikeWeaponView.reset();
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

    private static void recordBasic(ClientGameTestContext client, TestServerContext server,
                                    Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> YikeBasicAttack.tryFire(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 0, 8, 1, completed, total);
        server.runOnServer(s -> YikeBasicAttack.tryFire(s.getPlayerList().getPlayers().getFirst()));
        recordTicks(client, out, prefix, 8, 8, 1, completed, total);
    }

    private static void recordQ(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("yike_rainbow_shell", 0);
            SkillSystem.cast(p, CharacterType.SLOT_Q);
        });
        recordTicks(client, out, prefix, 0, 15, 1, completed, total);
    }

    private static void recordW(ClientGameTestContext client, TestServerContext server,
                                Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 12f);
            PlayerDataProvider.get(p).setCooldown("yike_refraction_denial", 0);
            SkillSystem.cast(p, CharacterType.SLOT_W);
            AbilityRuntime.confirm(p);
        });
        recordTicks(client, out, prefix, 0, 11, 1, completed, total);
    }

    private static void recordEA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("yike_fixed_artillery", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 12, 1, completed, total);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("yike_rainbow_shell", 0);
            SkillSystem.cast(p, CharacterType.SLOT_Q);
        });
        recordTicks(client, out, prefix, 12, 14, 1, completed, total);
    }

    private static void recordEB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("yike_mobile_array", 0);
            SkillSystem.cast(p, CharacterType.SLOT_E);
        });
        recordTicks(client, out, prefix, 0, 10, 1, completed, total);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(p).setCooldown("yike_rainbow_shell", 0);
            SkillSystem.cast(p, CharacterType.SLOT_Q);
        });
        recordTicks(client, out, prefix, 10, 14, 1, completed, total);
    }

    private static void recordRA(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 10f);
            PlayerDataProvider.get(p).setCooldown("yike_distant_bombardment", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
            AbilityRuntime.confirm(p);
        });
        recordTicks(client, out, prefix, 0, 24, 1, completed, total);
    }

    private static void recordRB(ClientGameTestContext client, TestServerContext server,
                                 Path out, String prefix, AtomicInteger completed, int[] total) {
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0f, 0f);
            PlayerDataProvider.get(p).setCooldown("yike_prismatic_beam", 0);
            SkillSystem.cast(p, CharacterType.SLOT_R);
        });
        recordTicks(client, out, prefix, 0, 28, 1, completed, total);
    }

    private static void recordInspect(ClientGameTestContext client, Path out, String prefix,
                                      int count, int step, AtomicInteger completed, int[] total) {
        client.runOnClient(mc -> YikeWeaponView.inspect());
        recordTicks(client, out, prefix, 0, count, step, completed, total);
    }
}
