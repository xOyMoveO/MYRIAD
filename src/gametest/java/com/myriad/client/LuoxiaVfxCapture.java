package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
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

/** Opt-in synthetic states for inspecting real client Luoxia bow poses, sweet spot, mark, pierce and ultimates. */
@SuppressWarnings("UnstableApiUsage")
final class LuoxiaVfxCapture {
    private static final Vec3 HOME = new Vec3(.5, 65, 10.5);
    private static final Path OUT = Path.of("../build/luoxia-frames");

    private LuoxiaVfxCapture() {}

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
            CharacterActions.chooseCharacter(p, CharacterType.LUOXIA);
            p.getInventory().setSelectedSlot(0);
            var data = PlayerDataProvider.get(p);
            data.setLevel(10);
            data.refundAllSkillPointsForTraining();
            // P-B + Q + W + E-B + R-B first
            for (int index : new int[]{1, 2, 3, 5, 7}) {
                data.setSkillLevel(FirstGroupSkills.node("luoxia", index).getId(), 1);
            }
            data.setMana(1000);
            p.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            var front = JiarenManager.createPracticeTarget(p);
            if (front != null) front.setPos(HOME.add(0, 0, 7));
            var back = JiarenManager.createPracticeTarget(p);
            if (back != null) back.setPos(HOME.add(0, 0, 12));
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player != null && "luoxia".equals(ClientDataHolder.characterId()));
        var originalCam = client.computeOnClient(mc -> mc.options.getCameraType());
        var originalHand = client.computeOnClient(mc -> mc.options.mainHand().get());
        boolean wasHidden = client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var completed = new AtomicInteger();
        int frames = 0;
        try {
            // 1) First-person right hand: idle -> partial -> sweet spot -> past-window hold -> release
            client.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                TrainingCamera.view = null;
            });
            client.waitTicks(4);
            frames += capture(client, "fp-right-idle", completed);

            client.runOnClient(mc -> LuoxiaPoseClient.begin(1, true));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.PRESS, 1));
            client.waitTicks(10);
            frames += capture(client, "fp-right-half-draw", completed);

            client.waitTicks(12);
            frames += capture(client, "fp-right-sweet-spot", completed);

            client.waitTicks(9);
            frames += capture(client, "fp-right-past-window-hold", completed);

            client.runOnClient(mc -> LuoxiaPoseClient.letGo(false));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.RELEASE, 1));
            client.waitTicks(2);
            frames += capture(client, "fp-right-release", completed);

            // 2) First-person left hand sweet spot + half-draw Slant Step
            client.runOnClient(mc -> {
                mc.options.mainHand().set(HumanoidArm.LEFT);
                mc.options.broadcastOptions();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setMainArm(HumanoidArm.LEFT);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            });
            client.waitTicks(3);
            client.runOnClient(mc -> LuoxiaPoseClient.begin(2, true));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.PRESS, 2));
            client.waitTicks(22);
            frames += capture(client, "fp-left-sweet-spot", completed);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                PlayerDataProvider.get(p).setCooldown("luoxia_slant_step", 0);
                SkillSystem.cast(p, CharacterType.SLOT_W);
            });
            client.waitTicks(2);
            frames += capture(client, "fp-left-step-hold", completed);
            client.runOnClient(mc -> LuoxiaPoseClient.letGo(true));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.CANCEL, 2));
            client.waitTicks(4);

            // 3) Third-person side & front: P-B heavy draw, Q Dusk Mark, E-B pierce, R-B lock warning
            client.runOnClient(mc -> {
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                mc.options.broadcastOptions();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setMainArm(HumanoidArm.RIGHT);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            });
            client.waitTicks(3);
            client.runOnClient(mc -> LuoxiaPoseClient.begin(3, true));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.PRESS, 3));
            client.waitTicks(22);
            frames += captureCam(client, "tp-side-heavy-sweet", HOME.add(3.2, 1.4, .5), HOME.add(0, 1.1, .5), completed);
            frames += captureCam(client, "tp-front-heavy-sweet", HOME.add(.8, 1.4, 3.8), HOME.add(0, 1.2, 0), completed);
            client.runOnClient(mc -> LuoxiaPoseClient.letGo(true));
            server.runOnServer(s -> LuoxiaBow.input(s.getPlayerList().getPlayers().getFirst(), LuoxiaBow.CANCEL, 3));

            // Q mark -> E-B marked 8-block pierce trail
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                PlayerDataProvider.get(p).setCooldown("luoxia_dusk_mark", 0);
                PlayerDataProvider.get(p).setCooldown("luoxia_last_sun", 0);
                SkillSystem.cast(p, CharacterType.SLOT_Q);
            });
            client.waitTicks(6);
            frames += captureCam(client, "tp-dusk-mark", HOME.add(3.6, 2.0, 5.5), HOME.add(0, 1.0, 7.0), completed);
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_E));
            frames += sequence(client, "eb", 21, HOME.add(3.7, 1.96, 8.9), HOME.add(0, 1.45, 8.9), completed);
            frames += captureCam(client, "tp-eb-pierce", HOME.add(5.0, 2.6, 8.5), HOME.add(0, 1.0, 9.5), completed);

            // R-B locked line warning
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                PlayerDataProvider.get(p).setCooldown("luoxia_sunset_line", 0);
                SkillSystem.cast(p, CharacterType.SLOT_R);
            });
            client.waitTicks(13);
            frames += captureCam(client, "tp-rb-lock-warning", HOME.add(4.0, 2.4, 5.0), HOME.add(0, 1.0, 8.0), completed);

            // Follow the locked shot through both contacts.
            frames += sequence(client, "rb", 17, HOME.add(4.0, 2.4, 5.0), HOME.add(0, 1.0, 8.0), completed);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                var d = PlayerDataProvider.get(p);
                d.refundAllSkillPointsForTraining();
                for (int index : new int[]{0, 2, 3, 4, 6}) d.setSkillLevel(FirstGroupSkills.node("luoxia", index).getId(), 1);
                d.setCooldown("luoxia_thousand_feathers", 0);
                SkillSystem.cast(p, CharacterType.SLOT_R);
            });
            client.waitTicks(8);
            frames += captureCam(client, "tp-ra-fan-volley", HOME.add(4.2, 2.6, 4.5), HOME.add(0, 1.0, 6.5), completed);

            frames += sequence(client, "ra", 36, HOME.add(2.5, 4.25, 2.2), HOME.add(0, 1.3, 6.2), completed);
            int expected = frames;
            client.waitFor(mc -> completed.get() == expected);
            System.out.println("[MYRIAD-LUOXIA-FRAMES] " + expected + " frames");
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                mc.options.setCameraType(originalCam);
                if (mc.gui.hud.isHidden() != wasHidden) mc.gui.hud.toggle();
                mc.options.mainHand().set(originalHand);
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                p.setMainArm(originalHand);
                AbilityRuntime.clear(p);
                JiarenManager.clearOwned(p);
            });
        }
    }

    private static int sequence(ClientGameTestContext client, String skill, int count,
                                Vec3 eye, Vec3 focus, AtomicInteger completed) {
        for (int i = 0; i < count; i++) {
            client.waitTicks(1);
            captureCam(client, "tp-" + skill + "-" + String.format("%02d", i), eye, focus, completed);
        }
        return count;
    }

    private static int capture(ClientGameTestContext client, String name, AtomicInteger completed) {
        client.runOnClient(mc -> TrainingCamera.capture(mc, .5f, OUT.resolve("luoxia-" + name + ".png"), completed));
        return 1;
    }

    private static int captureCam(ClientGameTestContext client, String name, Vec3 eye, Vec3 focus, AtomicInteger completed) {
        client.runOnClient(mc -> {
            Vec3 look = focus.subtract(eye);
            TrainingCamera.view = new TrainingCamera.View(eye,
                    (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                    (float) -Math.toDegrees(Math.asin(look.y / look.length())));
            TrainingCamera.capture(mc, .5f, OUT.resolve("luoxia-" + name + ".png"), completed);
        });
        return 1;
    }
}
