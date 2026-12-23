package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/** Opt-in synthetic states for inspecting real client meshes. No multiplayer visibility claims. */
@SuppressWarnings("UnstableApiUsage")
final class QingluoVfxCapture {
    private static final Vec3 HOME = new Vec3(.5, 65, 10.5);
    private static final Path OUT = Path.of("../build/qingluo-frames");

    private QingluoVfxCapture() {}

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
            CharacterActions.chooseCharacter(p, CharacterType.QINGLUO);
            p.getInventory().setSelectedSlot(0);
            var data = PlayerDataProvider.get(p);
            data.setLevel(10);
            data.refundAllSkillPointsForTraining();
            for (int index : new int[]{1, 2, 3, 5, 7}) data.setSkillLevel(FirstGroupSkills.node("qingluo", index).getId(), 1);
            data.setMana(500);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player != null && "qingluo".equals(ClientDataHolder.characterId()));
        var original = client.computeOnClient(mc -> mc.options.getCameraType());
        var completed = new AtomicInteger();
        try {
            client.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            });
            client.waitTicks(85);
            int frames = 0;
            for (int i = 0; i < 86; i++) {
                int tick = i;
                if (i == 0 || i == 13 || i == 26 || i == 43 || i == 60 || i == 66 || i == 74) {
                    server.runOnServer(s -> stage(s.getPlayerList().getPlayers().getFirst(), tick));
                }
                client.waitTicks(1);
                if (i % 2 != 0) continue;
                client.runOnClient(mc -> {
                    Vec3 eye = HOME.add(tick < 13 ? new Vec3(0, 2.5, .2)
                            : tick < 43 ? new Vec3(5, 3.2, 2) : new Vec3(3, 1.8, -2.7));
                    Vec3 look = HOME.add(0, tick < 43 ? -.18 : .35, tick < 26 ? 4 : tick < 43 ? 2 : 0).subtract(eye);
                    TrainingCamera.view = new TrainingCamera.View(eye,
                            (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                            (float) -Math.toDegrees(Math.asin(look.y / look.length())));
                    TrainingCamera.capture(mc, .5f, OUT.resolve("qingluo-%03d.png".formatted(tick)), completed);
                });
                frames++;
            }
            int expected = frames;
            client.waitFor(mc -> completed.get() == expected);
            System.out.println("[MYRIAD-QINGLUO-FRAMES] " + expected + " frames");
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.setCameraType(original);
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
        switch (tick) {
            case 0 -> {
                SpiritBuds.spawn(p, HOME.add(-2, 0, 4), 0);
                SpiritBuds.spawn(p, HOME.add(0, 0, 4), 40);
                SpiritBuds.spawn(p, HOME.add(2, 0, 4), 100);
            }
            case 13 -> SpiritBuds.forceBloom(AbilityRuntime.context(p, FirstGroupSkills.node("qingluo", 2)),
                    SpiritBuds.snapshot(p).getLast());
            case 26 -> {
                p.setHealth(p.getMaxHealth() * .2f);
                AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 5));
            }
            case 43 -> {
                AbilityRuntime.clear(p);
                ModShieldSystem.clearFor(p);
                AbilityRuntime.request(p, PlayerDataProvider.get(p), FirstGroupSkills.node("qingluo", 7));
                if (!BorrowedLife.isWarded(p)) throw new AssertionError("Expected self ward");
            }
            case 60 -> {
                if (!BorrowedLife.interceptLethal(p, p.damageSources().generic(), null))
                    throw new AssertionError("Expected overdraft");
            }
            case 66 -> p.setHealth(p.getMaxHealth() * .125f);
            case 74 -> p.setHealth(p.getMaxHealth() * .25f);
        }
    }
}
