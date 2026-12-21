package com.myriad.client;

import com.myriad.character.*;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Opt-in Hanze training-world VFX capture (2 rendered subframes/tick across all 5 showcase scenes). */
public final class HanzeCapture {
    private HanzeCapture() {}

    private static final Vec3 HOME = new Vec3(.5, 65, 10.5);
    // Scenes:
    // 0: Q Ice Volley (3 shots + heavy 3rd shatter on brittle target)
    // 1: W Frost Wall + E-B Glacier Lance piercing wall into 6x7 directional shatter + frost shield
    // 2: E-A Absolute Zero (expanded 6.0b warning overlapping wall -> towering ice spike burst)
    // 3: R-A Frozen Expanse (7b blizzard perimeter + pulse ice spikes + grand recast shatter)
    // 4: R-B Winter Bastion (8b concave 3-panel crystal bastion + direct freeze + curved frost shield)
    private static final int[] LENGTH = {34, 34, 42, 62, 34};
    private static final double[][] CAMERA = {
            {4.6, 2.5, 0.2,   0, 1.0, 3.6},
            {6.2, 3.8, -0.8,  0, 1.2, 5.2},
            {7.8, 6.4, -0.5,  0, 1.2, 6.0},
            {9.5, 8.8, -1.5,  0, 1.2, 6.5},
            {6.8, 4.4, -1.4,  0, 1.2, 4.2}
    };

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        var server = world.getServer();
        var out = java.nio.file.Path.of("../build/hanze-film/final");
        try {
            java.nio.file.Files.createDirectories(out);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }

        server.runOnServer(s -> {
            ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
            ModState.setEnabled(true, s);
            if (!TrainingGround.enter(p)) throw new AssertionError("Training unavailable");
            CharacterActions.chooseCharacter(p, CharacterType.HANZE);
            p.getInventory().setSelectedSlot(0);
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), "time set 12600");
        });
        client.waitFor(mc -> mc.player != null && "hanze".equals(ClientDataHolder.characterId()));

        double fovScale = client.computeOnClient(mc -> mc.options.fovEffectScale().get());
        int[] saved = client.computeOnClient(mc -> new int[]{
                mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                Option.DAMAGE.value(), Option.EFFECTS.value()
        });
        client.runOnClient(mc -> {
            mc.options.fovEffectScale().set(0.0);
            Option.DAMAGE.set(0);
            Option.EFFECTS.set(3);
            mc.setScreenAndShow(null);
            mc.getWindow().setWindowed(1280, 720);
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
        });
        client.waitTicks(20);

        var completed = new java.util.concurrent.atomic.AtomicInteger();
        int total = 0;
        try {
            for (int scene = 0; scene < LENGTH.length; scene++) {
                int id = scene;
                server.runOnServer(s -> {
                    var p = s.getPlayerList().getPlayers().getFirst();
                    AbilityRuntime.clear(p);
                    FrostShatter.clear(p);
                    IceBarriers.clear(p);
                    ModShieldSystem.clearFor(p);
                    JiarenManager.clearOwned(p);
                    var data = PlayerDataProvider.get(p);
                    data.setLevel(10);
                    data.setMana(900);
                    for (int i = 0; i < 8; i++) {
                        String key = FirstGroupSkills.node("hanze", i).getId();
                        boolean selected = i == 0 || i == 2 || i == 3
                                || i == (id == 1 ? 5 : 4)
                                || i == (id == 4 ? 7 : 6);
                        data.setSkillLevel(key, selected ? 1 : 0);
                        data.setCooldown(key, 0);
                    }
                    double aimDist = id == 1 ? 4.5 : 6.0;
                    float pitch = (id == 2 || id == 3)
                            ? (float) Math.toDegrees(Math.atan2(p.getEyeHeight(), aimDist))
                            : 0f;
                    p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, pitch);
                    PlayerDataProvider.syncToClient(p);

                    var dummy = JiarenManager.createPracticeTarget(p);
                    dummy.setPos(HOME.add(0, 0, new double[]{5.5, 7.5, 6.0, 6.5, 3.6}[id]));
                    dummy.setCustomNameVisible(false);
                    if (id == 0) {
                        var c = AbilityRuntime.context(p, FirstGroupSkills.node("hanze", 2));
                        FrostShatter.addStacks(c, dummy, 1);
                    } else if (id == 1 || id == 2) {
                        var w = AbilityRuntime.context(p, FirstGroupSkills.node("hanze", 3));
                        IceBarriers.spawnWall(w, HOME.add(0, 0, id == 1 ? 4.2 : 5.0), new Vec3(0, 0, 1));
                    }
                });
                client.waitTicks(8);
                client.runOnClient(mc -> {
                    double[] v = CAMERA[id];
                    Vec3 eye = HOME.add(v[0], v[1], v[2]);
                    Vec3 look = HOME.add(v[3], v[4], v[5]).subtract(eye);
                    LingyuanCapture.view = new LingyuanCapture.View(eye,
                            (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                            (float) -Math.toDegrees(Math.asin(look.y / look.length())));
                });
                client.waitTicks(6);

                for (int i = 0; i < LENGTH[id]; i++) {
                    int tick = i;
                    if (tick == 4
                            || (id == 1 && tick == 10)
                            || (id == 3 && tick == 42)) {
                        server.runOnServer(s -> {
                            var p = s.getPlayerList().getPlayers().getFirst();
                            if (id == 0) {
                                SkillSystem.cast(p, CharacterType.SLOT_Q);
                            } else if (id == 1 && tick == 4) {
                                // Show W Frost Shield + Frost Wall first, then shatter with E-B at tick 10.
                                p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), 4.2)));
                                SkillSystem.cast(p, CharacterType.SLOT_W);
                                AbilityRuntime.confirm(p);
                            } else if (id == 1 && tick == 10) {
                                p.setXRot(0f);
                                SkillSystem.cast(p, CharacterType.SLOT_E);
                            } else if (id == 2) {
                                SkillSystem.cast(p, CharacterType.SLOT_E);
                                AbilityRuntime.confirm(p);
                            } else if (id == 3 && tick == 4) {
                                SkillSystem.cast(p, CharacterType.SLOT_R);
                                AbilityRuntime.confirm(p);
                            } else if (id == 3 && tick == 42) {
                                // Early recast detonation after 1.5s lock & 1st/2nd pulses.
                                SkillSystem.cast(p, CharacterType.SLOT_R);
                            } else if (id == 4) {
                                SkillSystem.cast(p, CharacterType.SLOT_R);
                            }
                            System.out.println("[HZ-FILM] scene=" + id + " tick=" + tick
                                    + " walls=" + IceBarriers.activeCount(p));
                        });
                    }
                    client.waitTicks(1);
                    client.runOnClient(mc -> {
                        for (int k = 0; k < 2; k++) {
                            var stamp = new Sample(.25f + .5f * k);
                            var renderer = mc.gameRenderer;
                            renderer.update(stamp);
                            renderer.extract(stamp, true);
                            renderer.render();
                            com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().submit();
                            var path = out.resolve("frost-%d-%03d.png".formatted(id, 2 * tick + k));
                            net.minecraft.client.Screenshot.takeScreenshot(renderer.mainRenderTarget(), image -> {
                                try (image) {
                                    image.writeToFile(path);
                                    completed.incrementAndGet();
                                } catch (java.io.IOException e) {
                                    throw new IllegalStateException(e);
                                }
                            });
                        }
                    });
                    total += 2;
                }
                client.runOnClient(mc -> LingyuanCapture.view = null);
            }
            int expected = total;
            client.waitFor(mc -> completed.get() == expected);
        } finally {
            client.runOnClient(mc -> {
                LingyuanCapture.view = null;
                mc.options.fovEffectScale().set(fovScale);
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                FrostShatter.clear(p);
                IceBarriers.clear(p);
                ModShieldSystem.clearFor(p);
                JiarenManager.clearOwned(p);
                TrainingGround.teleportToSpawn(p, (net.minecraft.server.level.ServerLevel) p.level());
            });
        }
    }

    private record Sample(float value) implements net.minecraft.client.DeltaTracker {
        public float getGameTimeDeltaTicks() { return .5f; }
        public float getGameTimeDeltaPartialTick(boolean frozen) { return value; }
        public float getRealtimeDeltaTicks() { return .5f; }
    }
}
