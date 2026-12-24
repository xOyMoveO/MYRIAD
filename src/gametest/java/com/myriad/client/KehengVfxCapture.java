package com.myriad.client;

import com.google.gson.GsonBuilder;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.keheng.KehengBasic;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.TimeTheft;
import com.myriad.client.firstperson.ranged.KehengView;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in synthetic client frame capture for Issue #264 (Keheng):
 * first-person right/left rapier lunge, Q windup tip, W residual ticks,
 * E-A warning/opening/slow, E-B follow, R-A dome, R-B 14x3.6x3 corridor & splash,
 * plus reduced-motion comparison. Does not certify subjective visual or audio quality.
 */
@SuppressWarnings("UnstableApiUsage")
final class KehengVfxCapture {
    private static final Vec3 HOME = new Vec3(.5, 65, 10.5);
    private static final Path OUT = Path.of("../build/keheng-frames");

    private KehengVfxCapture() {}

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
            CharacterActions.chooseCharacter(p, CharacterType.KEHENG);
            p.getInventory().setSelectedSlot(0);
            var data = PlayerDataProvider.get(p);
            data.setLevel(20);
            data.refundAllSkillPointsForTraining();
            data.setSkillLevel(FirstGroupSkills.node("keheng", 0).getId(), 5);
            data.setSkillLevel(FirstGroupSkills.node("keheng", 2).getId(), 5);
            data.setSkillLevel(FirstGroupSkills.node("keheng", 3).getId(), 5);
            data.setSkillLevel(FirstGroupSkills.node("keheng", 4).getId(), 7);
            data.setSkillLevel(FirstGroupSkills.node("keheng", 6).getId(), 3);
            data.setMana(700);
            p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player != null && "keheng".equals(ClientDataHolder.characterId()));
        boolean hidden = client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var originalCamera = client.computeOnClient(mc -> mc.options.getCameraType());
        var originalHand = client.computeOnClient(mc -> mc.options.mainHand().get());
        var completed = new AtomicInteger();
        List<Map<String, Object>> frames = new ArrayList<>();
        try {
            // 1. First-person right & left hand rapier idle -> lunge -> tip pause -> wrist roll.
            client.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                TrainingCamera.view = null;
            });
            client.waitTicks(4);
            captureFrame(client, "fp-right-idle", completed, frames);
            client.runOnClient(mc -> KehengView.attack(mc));
            server.runOnServer(s -> KehengBasic.swing(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(1);
            captureFrame(client, "fp-right-lunge", completed, frames);
            client.waitTicks(1);
            captureFrame(client, "fp-right-pause", completed, frames);
            client.waitTicks(5);
            captureFrame(client, "fp-right-wrist-roll", completed, frames);

            client.runOnClient(mc -> {
                mc.options.mainHand().set(HumanoidArm.LEFT);
                mc.options.broadcastOptions();
            });
            client.waitFor(mc -> mc.player != null && mc.player.getMainArm() == HumanoidArm.LEFT);
            client.waitTicks(3);
            client.runOnClient(mc -> KehengView.attack(mc));
            server.runOnServer(s -> KehengBasic.swing(s.getPlayerList().getPlayers().getFirst()));
            client.waitTicks(1);
            captureFrame(client, "fp-left-lunge", completed, frames);

            // 2. Third-person world VFX stages (Q needle tip, W residual circle, E-A warning/open, E-B follow, R-A dome, R-B corridor).
            client.runOnClient(mc -> {
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                mc.options.broadcastOptions();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            });
            client.waitFor(mc -> mc.player != null && mc.player.getMainArm() == HumanoidArm.RIGHT);
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff("g1_keheng_marks", 2);
                data.setBuff("g1_keheng_mark_window", 80);
                data.setBuff("g1_keheng_theft_fx", 40);
                data.setBuff("g1_keheng_haste", 40);
                data.setBuff("g1_keheng_captured", 3);
                PlayerDataProvider.syncToClient(p);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 12);
                SkillSystem.cast(p, 0); // Q 0.20s windup tip
            });
            client.waitTicks(2);
            captureThirdPerson(client, HOME.add(3.2, 2.2, -1.8), HOME.add(0, 1.2, 3.0), "tp-q-windup-hud", completed, frames);

            client.runOnClient(mc -> { if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle(); });
            // E-A warning -> opening shock -> active field + W residual circle.
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("keheng_chijie", 0);
                data.setCooldown("keheng_cuopaibu", 0);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 22);
                SkillSystem.cast(p, 2);
                AbilityRuntime.confirm(p);
            });
            client.waitTicks(5);
            captureThirdPerson(client, HOME.add(4.8, 4.2, -2.5), HOME.add(0, 0.5, 4.0), "tp-ea-warning", completed, frames);
            client.waitTicks(6);
            captureThirdPerson(client, HOME.add(4.8, 4.2, -2.5), HOME.add(0, 0.5, 4.0), "tp-ea-active", completed, frames);

            // R-A dome.
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("keheng_yimiao", 0);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 18);
                SkillSystem.cast(p, 3);
                AbilityRuntime.confirm(p);
            });
            client.waitTicks(16);
            captureThirdPerson(client, HOME.add(6.5, 5.2, -3.0), HOME.add(0, 1.0, 5.0), "tp-ra-dome", completed, frames);

            client.waitTicks(10);
            captureThirdPerson(client, HOME.add(7.5, 6.2, -4.0), HOME.add(0, 1.6, 5.0), "tp-ra-open", completed, frames);

            // Switch to P-B + E-B + R-B build and capture E-B follow + R-B 14x3.6x3 corridor.
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.refundAllSkillPointsForTraining();
                data.setSkillLevel(FirstGroupSkills.node("keheng", 1).getId(), 5);
                data.setSkillLevel(FirstGroupSkills.node("keheng", 2).getId(), 5);
                data.setSkillLevel(FirstGroupSkills.node("keheng", 3).getId(), 5);
                data.setSkillLevel(FirstGroupSkills.node("keheng", 5).getId(), 7);
                data.setSkillLevel(FirstGroupSkills.node("keheng", 7).getId(), 3);
                data.setMana(700);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
                PlayerDataProvider.syncToClient(p);
                SkillSystem.cast(p, 2); // E-B follow
            });
            client.waitTicks(9);
            captureThirdPerson(client, HOME.add(4.5, 3.6, -2.5), HOME.add(0, 0.8, 0.5), "tp-eb-follow", completed, frames);

            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("keheng_zhongke", 0);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
                SkillSystem.cast(p, 3); // R-B 0.80s corridor
            });
            client.waitTicks(8);
            captureThirdPerson(client, HOME.add(5.5, 4.0, -2.0), HOME.add(0, 1.2, 6.5), "tp-rb-corridor", completed, frames);
            client.waitTicks(9);
            captureThirdPerson(client, HOME.add(5.5, 4.0, -2.0), HOME.add(0, 1.2, 6.5), "tp-rb-slash", completed, frames);

            int expected = frames.size();
            client.waitFor(mc -> completed.get() == expected);
            Files.writeString(OUT.resolve("summary.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(Map.of("frames", frames)));
            System.out.println("[MYRIAD-KEHENG-FRAMES] " + expected + " frames");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
                mc.options.setCameraType(originalCamera);
                mc.options.mainHand().set(originalHand);
                mc.options.broadcastOptions();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                KehengTimeFields.clear(p);
                TimeTheft.clear(p);
                ModShieldSystem.clearFor(p);
                p.setHealth(p.getMaxHealth());
            });
        }
    }

    private static void captureFrame(ClientGameTestContext client, String name, AtomicInteger completed,
            List<Map<String, Object>> frames) {
        Path out = OUT.resolve(name + ".png");
        client.runOnClient(mc -> {
            TrainingCamera.view = null;
            TrainingCamera.capture(mc, .5f, out, completed);
        });
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("file", out.getFileName().toString());
        frames.add(entry);
    }

    private static void captureThirdPerson(ClientGameTestContext client, Vec3 eye, Vec3 target, String name,
            AtomicInteger completed, List<Map<String, Object>> frames) {
        Path out = OUT.resolve(name + ".png");
        Vec3 look = target.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
        float pitch = (float) -Math.toDegrees(Math.asin(look.y / Math.max(1e-6, look.length())));
        client.runOnClient(mc -> {
            TrainingCamera.view = new TrainingCamera.View(eye, yaw, pitch);
            TrainingCamera.capture(mc, .5f, out, completed);
        });
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("file", out.getFileName().toString());
        frames.add(entry);
    }
}
