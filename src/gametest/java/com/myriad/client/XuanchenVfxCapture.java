package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/** Opt-in synthetic states for inspecting real Xuanzhen Mo Chen client meshes and gestures. */
@SuppressWarnings("UnstableApiUsage")
final class XuanchenVfxCapture {
    private static final Vec3 HOME = new Vec3(.5, 65, 6.5);
    private static final Path OUT = Path.of("../build/xuanchen-frames");

    private XuanchenVfxCapture() {}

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
            CharacterActions.chooseCharacter(p, CharacterType.XUANCHEN);
            p.getInventory().setSelectedSlot(0);
            var data = PlayerDataProvider.get(p);
            data.setLevel(12);
            data.refundAllSkillPointsForTraining();
            for (int index : new int[]{1, 2, 3, 5, 7}) {
                data.setSkillLevel(FirstGroupSkills.node("xuanchen", index).getId(), 1);
            }
            data.setMana(900);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player != null && "xuanchen".equals(ClientDataHolder.characterId()));
        var originalCam = client.computeOnClient(mc -> mc.options.getCameraType());
        var originalArm = client.computeOnClient(mc -> mc.options.mainHand().get());
        var completed = new AtomicInteger();
        try {
            client.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
            });
            client.waitTicks(12);
            int frames = 0;
            for (int i = 0; i < 99; i++) {
                int tick = i;
                if (i == 6) {
                    client.runOnClient(mc -> {
                        mc.options.mainHand().set(HumanoidArm.LEFT);
                        mc.options.broadcastOptions();
                    });
                } else if (i == 16) {
                    client.runOnClient(mc -> {
                        mc.options.mainHand().set(originalArm);
                        mc.options.broadcastOptions();
                        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    });
                }
                if (i == 0 || i == 9 || i == 16 || i == 24 || i == 36 || i == 56 || i == 72) {
                    server.runOnServer(s -> stage(s.getPlayerList().getPlayers().getFirst(), tick));
                }
                client.waitTicks(1);
                if (i % 3 != 0) continue;
                client.runOnClient(mc -> {
                    if (tick < 16) {
                        TrainingCamera.view = null;
                    } else {
                        Vec3 eye = HOME.add(tick < 36 ? new Vec3(7.5, 4.2, 4.5) : new Vec3(8.5, 6.2, 5.0));
                        Vec3 look = HOME.add(0, .9, 4.8).subtract(eye);
                        TrainingCamera.view = new TrainingCamera.View(eye,
                                (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                                (float) -Math.toDegrees(Math.asin(look.y / look.length())));
                    }
                    TrainingCamera.capture(mc, .5f, OUT.resolve("xuanchen-%03d.png".formatted(tick)), completed);
                });
                frames++;
            }
            int expected = frames;
            client.waitFor(mc -> completed.get() == expected);
            System.out.println("[MYRIAD-XUANCHEN-FRAMES] " + expected + " frames");
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.mainHand().set(originalArm);
                mc.options.broadcastOptions();
                mc.options.setCameraType(originalCam);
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
        switch (tick) {
            case 0, 9 -> MagicBullet.tryFire(p, p.getMainHandItem());
            case 16 -> {
                var w = FirstGroupSkills.node("xuanchen", 3);
                var c = AbilityRuntime.context(p, w);
                InkPortals.deploy(c, HOME.add(0, 0, 2.5), HOME.add(0, 0, 9.5), InkPortals.PORTAL_DURATION_TICKS);
            }
            case 24 -> {
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
                var q = FirstGroupSkills.node("xuanchen", 2);
                data.setCooldown(q.getId(), 0);
                q.release(AbilityRuntime.context(p, q));
            }
            case 36 -> {
                var eb = FirstGroupSkills.node("xuanchen", 5);
                var c = AbilityRuntime.context(p, eb);
                c.point = HOME.add(0, 0, 3.0);
                eb.present(c);
                eb.release(c);
            }
            case 56 -> {
                var rb = FirstGroupSkills.node("xuanchen", 7);
                var c = AbilityRuntime.context(p, rb);
                c.point = HOME.add(0, 0, 3.5);
                rb.present(c);
                rb.release(c);
            }
            case 72 -> {
                AbilityRuntime.clear(p);
                data.refundAllSkillPointsForTraining();
                for (int index : new int[]{0, 2, 3, 4, 6}) {
                    data.setSkillLevel(FirstGroupSkills.node("xuanchen", index).getId(), 1);
                }
                var w = FirstGroupSkills.node("xuanchen", 3);
                InkPortals.deploy(AbilityRuntime.context(p, w), HOME.add(0, 0, 2.5), HOME.add(0, 0, 9.5),
                        InkPortals.PORTAL_DURATION_TICKS);
                var ra = FirstGroupSkills.node("xuanchen", 6);
                var c = AbilityRuntime.context(p, ra);
                ra.present(c);
                ra.release(c);
            }
        }
    }
}
