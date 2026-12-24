package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/** Opt-in synthetic states for inspecting real Yike client weapon poses, prism frames, two-fold shells and split beams. */
@SuppressWarnings("UnstableApiUsage")
final class YikeVfxCapture {
    private static final Vec3 HOME = new Vec3(.5, 65, 6.5);
    private static final Path OUT = Path.of("../build/yike-frames");

    private YikeVfxCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        try {
            Files.createDirectories(OUT);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        var server = world.getServer();
        server.runOnServer(s -> {
            ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
            ModState.setEnabled(true, s);
            if (!TrainingGround.enter(p)) throw new AssertionError("Training unavailable");
            CharacterActions.chooseCharacter(p, CharacterType.YIKE);
            p.getInventory().setSelectedSlot(0);
            var data = PlayerDataProvider.get(p);
            data.setLevel(12);
            data.refundAllSkillPointsForTraining();
            for (int index : new int[]{0, 2, 3, 4, 6}) {
                data.setSkillLevel(FirstGroupSkills.node("yike", index).getId(), 1);
            }
            data.setMana(900);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player != null && "yike".equals(ClientDataHolder.characterId()));
        var originalCam = client.computeOnClient(mc -> mc.options.getCameraType());
        boolean hidden = client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var originalArm = client.computeOnClient(mc -> mc.options.mainHand().get());
        var originalParticles = client.computeOnClient(mc -> mc.options.particles().get());
        var completed = new AtomicInteger();
        try {
            client.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.particles().set(ParticleStatus.ALL);
            });
            client.waitTicks(12);
            int frames = 0;
            for (int i = 0; i < 238; i++) {
                int tick = i;
                if (i == 9) {
                    client.runOnClient(mc -> {
                        mc.options.mainHand().set(HumanoidArm.LEFT);
                        mc.options.broadcastOptions();
                    });
                } else if (i == 18) {
                    client.runOnClient(mc -> {
                        mc.options.mainHand().set(originalArm);
                        mc.options.broadcastOptions();
                        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                        if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                    });
                } else if (i == 211) {
                    client.runOnClient(mc -> mc.options.particles().set(ParticleStatus.MINIMAL));
                }
                if (i == 0 || i == 10 || i == 20 || i == 30 || i == 42 || i == 60 || i == 72 || i == 82 || i == 96 || i == 112 || i == 166) {
                    server.runOnServer(s -> stage(s.getPlayerList().getPlayers().getFirst(), tick));
                }
                client.waitTicks(1);

                client.runOnClient(mc -> {
                    if (tick < 18) {
                        TrainingCamera.view = null;
                    } else {
                        Vec3 eye = HOME.add(tick < 42 ? new Vec3(6.5, 3.8, 4.0)
                                : tick < 60 ? new Vec3(8.5, 5.8, 5.5)
                                : tick < 112 ? new Vec3(4.5, 2.3, 2.8)
                                : tick < 166 ? new Vec3(6, 7, 3)
                                : tick < 192 ? new Vec3(8, 3, 6)
                                : tick < 211 ? new Vec3(2.8, 3, 14)
                                : new Vec3(8, 6, 5.5));
                        Vec3 look = HOME.add(0, 1.0, tick >= 60 && tick < 112 ? 1.7 : 5.5).subtract(eye);
                        TrainingCamera.view = new TrainingCamera.View(eye,
                                (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                                (float) -Math.toDegrees(Math.asin(look.y / look.length())));
                    }
                    TrainingCamera.capture(mc, .5f, OUT.resolve("yike-%03d.png".formatted(tick)), completed);
                });
                frames++;
            }
            int expected = frames;
            client.waitFor(mc -> completed.get() == expected);
            System.out.println("[MYRIAD-YIKE-FRAMES] " + expected + " frames");
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.mainHand().set(originalArm);
                mc.options.broadcastOptions();
                if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
                mc.options.setCameraType(originalCam);
                mc.options.particles().set(originalParticles);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                ModShieldSystem.clearFor(p);
                p.setHealth(p.getMaxHealth());
            });
        }
    }

    private static void stage(ServerPlayer p, int tick) {
        var data = PlayerDataProvider.get(p);
        data.setMana(900);
        for (int idx = 2; idx < 8; idx++) data.setCooldown(FirstGroupSkills.node("yike", idx).getId(), 0);
        switch (tick) {
            case 0, 10, 20 -> YikeBasicAttack.tryFire(p);
            case 30 -> {
                // Two prisms at a corner for two-fold Q demonstration
                var w = FirstGroupSkills.node("yike", 3);
                RefractionPrisms.spawn(AbilityRuntime.context(p, w), HOME.add(0, 0, 5.5), new Vec3(1, 0, 0));
                RefractionPrisms.spawn(AbilityRuntime.context(p, w), HOME.add(5.0, 0, 5.5), new Vec3(0, 0, 1));
            }
            case 42 -> {
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
                SkillSystem.cast(p, 0); // Q two-fold refraction
            }
            case 60 -> {
                // E-A Fixed Artillery
                SkillSystem.cast(p, 2);
            }
            case 72, 96 -> SkillSystem.cast(p, 0);
            case 82 -> {
                AbilityRuntime.clear(p);
                data.setSkillLevel("yike_fixed_artillery", 0);
                data.setSkillLevel("yike_mobile_array", 1);
                SkillSystem.cast(p, 2);
            }
            case 112 -> {
                // R-A Distant Bombardment landing on prism
                AbilityRuntime.clear(p);
                var w = FirstGroupSkills.node("yike", 3);
                RefractionPrisms.spawn(AbilityRuntime.context(p, w), HOME.add(0, 0, 6.5), new Vec3(0, 0, 1));
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 14f);
                SkillSystem.cast(p, 3);
                AbilityRuntime.confirm(p);
            }
            case 166 -> {
                // R-B Prismatic Beam sweeping prism -> +-25 deg split beams (full & MINIMAL particles)
                AbilityRuntime.clear(p);
                data.setSkillLevel("yike_distant_bombardment", 0);
                data.setSkillLevel("yike_prismatic_beam", 1);
                var w = FirstGroupSkills.node("yike", 3);
                RefractionPrisms.spawn(AbilityRuntime.context(p, w), HOME.add(0, 0, 6.0), new Vec3(0, 0, 1));
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
                SkillSystem.cast(p, 3);
            }
            default -> {}
        }
    }
}
