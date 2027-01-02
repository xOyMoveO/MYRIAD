package com.myriad.client;

import com.google.gson.GsonBuilder;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.keheng.KehengBasic;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.KehengState;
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
 * Synthetic training frames for the rapier, watch, sector, both E branches and both ultimates.
 * Does not certify subjective visual or audio quality.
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
        var originalParticles = client.computeOnClient(mc -> mc.options.particles().get());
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

            client.waitTicks(76);
            client.runOnClient(mc -> KehengView.inspect());
            client.waitTicks(43);
            client.runOnClient(mc -> {
                double phase=KehengView.inspectProgress(mc.player.tickCount);
                if(phase<.45||phase>.65)throw new AssertionError("Inspect missed reconstruction "+phase);
            });
            captureFrame(client,"fp-left-inspect",completed,frames);
            client.waitTicks(40);
            // Third-person spell geometry.
            client.runOnClient(mc -> {
                mc.options.mainHand().set(HumanoidArm.RIGHT);
                mc.options.broadcastOptions();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            });
            client.waitFor(mc -> mc.player != null && mc.player.getMainArm() == HumanoidArm.RIGHT);
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                PlayerDataProvider.syncToClient(p);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 12);
                SkillSystem.cast(p, 0);
            });
            client.waitTicks(2);
            captureThirdPerson(client, HOME.add(3.2, 2.2, -1.8), HOME.add(0, 1.2, 3.0), "tp-q-windup-hud", completed, frames);

            client.runOnClient(mc -> { if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle(); });
            // Thousand Instants against a real practice target.
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("keheng_chijie", 0);
                data.setCooldown("keheng_cuopaibu", 0);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 7);
                var dummy=com.myriad.game.arena.JiarenManager.createPracticeTarget(p);
                if(dummy==null)throw new AssertionError("Missing practice target");
                dummy.setPos(HOME.add(0,0,4));
            });
            // Let the client finish interpolating the dummy from its spawn to the firing line.
            client.waitTicks(6);
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                SkillSystem.cast(p,2);
                if(data.getCooldown("keheng_chijie")==0)throw new AssertionError("Cuts rejected");
            });
            client.waitTicks(3);
            var chest = HOME.add(0, 1, 4);
            captureThirdPerson(client, HOME.add(0, 1.62, 1.1), chest, "tp-ea-front", completed, frames);
            client.waitTicks(2);
            captureThirdPerson(client, HOME.add(4.8, 4.2, -2.5), HOME.add(0, 0.5, 4.0), "tp-ea-cuts", completed, frames);
            client.waitTicks(2);
            captureThirdPerson(client, HOME.add(4, 1.62, 4), chest, "tp-ea-side", completed, frames);
            client.waitTicks(9);
            captureThirdPerson(client, HOME.add(1.25, 1.62, .7), chest, "tp-ea-finale", completed, frames);
            client.runOnClient(mc -> mc.options.particles().set(net.minecraft.server.level.ParticleStatus.MINIMAL));
            captureThirdPerson(client, HOME.add(1.25, 1.62, .7), chest, "tp-ea-low", completed, frames);
            client.runOnClient(mc -> mc.options.particles().set(originalParticles));

            // Keep two turns and the landing silhouette in the same preview.
            client.waitTicks(42);
            for (var waypoint : List.of(HOME.add(-3, 0, 1), HOME.add(-3, 0, 6), HOME.add(2, 0, 6))) {
                server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().connection
                        .teleport(waypoint.x, waypoint.y, waypoint.z, 155, 20));
                client.waitTicks(8);
            }
            var rewindCamera = HOME.add(6.5, 6.5, -3);
            var rewindCenter = HOME.add(0, .5, 3);
            captureThirdPerson(client, rewindCamera, rewindCenter, "tp-ra-preview", completed, frames);
            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                var data=PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("keheng_yimiao",0);
                p.setHealth(p.getHealth()*.65f);
                p.connection.teleport(HOME.x, HOME.y, HOME.z+4, 0, 18);
                SkillSystem.cast(p, 3);
                if(data.getCooldown("keheng_yimiao")==0)throw new AssertionError("Rewind rejected");
            });
            client.waitTicks(3);
            captureThirdPerson(client, rewindCamera, rewindCenter, "tp-ra-return", completed, frames);

            client.waitTicks(10);
            captureThirdPerson(client, rewindCamera, rewindCenter, "tp-ra-restored", completed, frames);

            // Switch to P-B + E-B + R-B build and capture rifts and independent time.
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
                p.connection.teleport(HOME.x,HOME.y,HOME.z,0,22);
                SkillSystem.cast(p,2);
                AbilityRuntime.confirm(p);
                if(data.getCooldown("keheng_suixing")==0)throw new AssertionError("Rifts rejected");
            });
            var riftEye = HOME.add(5.5, 3.6, -2.5);
            var riftCenter = HOME.add(0, .8, 3.8);
            client.waitTicks(6);
            captureThirdPerson(client, riftEye, riftCenter, "tp-eb-warning", completed, frames);
            client.waitTicks(4);
            captureThirdPerson(client, riftEye, riftCenter, "tp-eb-rifts", completed, frames);
            client.waitTicks(4);
            captureThirdPerson(client, riftEye, riftCenter, "tp-eb-cross", completed, frames);
            client.waitTicks(4);
            captureThirdPerson(client, riftEye, riftCenter, "tp-eb-last", completed, frames);

            server.runOnServer(s -> {
                ServerPlayer p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                var data = PlayerDataProvider.get(p);
                data.setMana(700);
                data.setCooldown("keheng_zhongke", 0);
                p.connection.teleport(HOME.x, HOME.y, HOME.z, 0, 0);
                SkillSystem.cast(p, 3);
            });
            client.waitTicks(5);
            captureThirdPerson(client, HOME.add(5.5, 4.0, -2.0), HOME.add(0, 1.2, 6.5), "tp-rb-start", completed, frames);
            client.waitTicks(11);
            captureThirdPerson(client, HOME.add(5.5, 4.0, -2.0), HOME.add(0, 1.2, 6.5), "tp-rb-field", completed, frames);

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
                mc.options.particles().set(originalParticles);
                mc.options.broadcastOptions();
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                KehengTimeFields.clear(p);
                KehengState.clear(p);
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
