package com.myriad.client;

import com.google.gson.GsonBuilder;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.game.Faction;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * Phase 3 (#249) 8-build dual-perspective capture + bright/dark, low-particle, near/far and 3v3 overlap benchmark.
 * 4 E/R rows x 2 passives (PA/PB) x 2 outcomes (success/counter) x 2 views (attacker/defender) = 32 clips.
 */
final class FenjueBuildsCapture {
    static final int FRAMES = 26;

    static void record(ClientGameTestContext client, TestSingleplayerContext world, Vec3 origin) {
        var server = world.getServer();
        var actor = server.computeOnServer(s -> FenjueDuelCapture.spawn(s.getPlayerList().getPlayers().getFirst(), origin));
        var other = actor.player();
        var cues = new CopyOnWriteArrayList<String>();
        var frame = new AtomicInteger(-1);
        SoundEventListener listener = (sound, event, distance) -> {
            if (frame.get() >= 0) {
                cues.add(frame.get() + "," + sound.getSound().getLocation() + ","
                        + sound.getVolume() + "," + sound.getPitch() + "," + sound.getIdentifier());
            }
        };
        var oldParticles = client.computeOnClient(mc -> mc.options.particles().get());
        try {
            client.runOnClient(mc -> mc.getSoundManager().addListener(listener));
            // 32 scenes: row (0..3) * 8 + passive (0..1) * 4 + counter (0..1) * 2 + defend (0..1)
            for (int scene = 0; scene < 32; scene++) {
                int row = scene / 8;
                boolean pb = ((scene / 4) % 2) == 1;
                boolean counter = ((scene / 2) % 2) == 1;
                boolean defend = (scene % 2) == 1;
                int pIdx = pb ? 1 : 0;
                int eIdx = (row >= 2) ? 5 : 4;
                int rIdx = (row % 2 == 1) ? 7 : 6;
                var local = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst());
                ServerPlayer caster = defend ? other : local;
                ServerPlayer target = defend ? local : other;
                frame.set(-1);
                server.runOnServer(s -> {
                    for (var player : List.of(local, other)) {
                        AbilityRuntime.clear(player);
                        ModShieldSystem.clearFor(player);
                        player.setGameMode(GameType.SURVIVAL);
                        player.setHealth(player.getMaxHealth());
                        player.setDeltaMovement(Vec3.ZERO);
                        player.damageCooldownTime = 0;
                        var data = PlayerDataProvider.get(player);
                        data.setCharacterId("fenjue");
                        data.setLevel(10);
                        data.setFaction(player == caster ? Faction.GUARDIAN : Faction.DESTRUCTION);
                        var all = FirstGroupSkills.candidates("fenjue");
                        for (var sk : all) {
                            data.setSkillLevel(sk.getId(), 0);
                            data.setCooldown(sk.getId(), 0);
                        }
                        for (int idx : new int[]{pIdx, 2, 3, eIdx, rIdx}) {
                            data.setSkillLevel(all.get(idx).getId(), 1);
                        }
                    }
                    Vec3 cPos = origin.add(0, 0, -4.5);
                    Vec3 tPos = origin.add(0, 0, 1.0);
                    place(local, caster, cPos, 0, row == 0 ? 22 : 12);
                    place(local, target, tPos, 180, 12);
                    if (row == 0) FurnaceHeat.setHeat(caster, 60);
                    else if (row == 1) { FurnaceHeat.setHeat(caster, 90); FurnaceHeat.addHeat(caster, 25); }
                    else if (row == 2) FurnaceHeat.setHeat(caster, 75);
                    else FurnaceHeat.setHeat(caster, 65);
                    PlayerDataProvider.syncToClient(local);
                });
                client.runOnClient(mc -> {
                    mc.options.particles().set(ParticleStatus.ALL);
                    mc.gui.hud.getChat().clearMessages(true);
                });
                client.waitTicks(8);
                for (int i = 0; i < FRAMES; i++) {
                    int n = i;
                    frame.set(scene * FRAMES + i);
                    server.runOnServer(s -> {
                        if (defend) {
                            if (AbilityRuntime.moving(other)) {
                                other.move(MoverType.SELF, other.getDeltaMovement());
                                other.setOnGround(true);
                            }
                            AbilityRuntime.tick(other);
                        }
                        runSceneTick(local, caster, target, origin, row, counter, n);
                    });
                    client.takeScreenshot("fenjue-build-%03d".formatted(frame.get()));
                }
                if (scene % 4 == 3) {
                    System.out.println("[FENJUE-249] captured row=" + row + " passive=" + (pb ? "PB" : "PA")
                            + " counter=" + counter);
                }
            }
            frame.set(-1);

            // --- Readability & 3v3 overlap frame-time benchmark ---
            var perf = runReadabilityAndStress(client, world, origin, other);

            var folder = Files.createDirectories(Path.of("../build/reports/fenjue-249"));
            Files.write(folder.resolve("builds-cues.csv"), cues);
            Files.writeString(folder.resolve("builds-perf.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(perf));
            System.out.println("[FENJUE-249] PASS: 32 clips captured, cues=" + cues.size() + " perf=" + perf);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            client.runOnClient(mc -> {
                mc.getSoundManager().removeListener(listener);
                mc.options.particles().set(oldParticles);
            });
            server.runOnServer(s -> {
                AbilityRuntime.clear(other);
                ModShieldSystem.clearFor(other);
                other.level().removePlayerImmediately(other, Entity.RemovalReason.DISCARDED);
                s.getPlayerList().getPlayersByUUID().remove(other.getUUID(), other);
                actor.channel().finishAndReleaseAll();
                s.getPlayerList().getPlayers().getFirst().connection.send(
                        new net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket(List.of(other.getUUID())));
            });
        }
    }

    private static void runSceneTick(ServerPlayer local, ServerPlayer caster, ServerPlayer target,
                                     Vec3 origin, int row, boolean counter, int n) {
        if (row == 0) {
            // 牢笼 / 火海
            if (n == 1) {
                place(local, caster, caster.position(), 0, 22);
                SkillSystem.cast(caster, CharacterType.SLOT_E);
                AbilityRuntime.confirm(caster);
            }
            if (!counter) {
                if (n == 12) place(local, target, origin.add(0, 0, 4.9), 180, 14); // cross rim -> red root & fissure
                if (n == 15) {
                    var wCast = AbilityRuntime.context(caster, FirstGroupSkills.node("fenjue", 3));
                    FlameTrails.spawn(wCast, origin.add(-2, 0, 1.0), origin.add(2, 0, 1.0), true, 16);
                    place(local, caster, caster.position(), 0, 18);
                    SkillSystem.cast(caster, CharacterType.SLOT_R);
                    AbilityRuntime.confirm(caster);
                }
            } else {
                if (n == 5) place(local, target, origin.add(5.8, 0, 1.0), 150, 14); // skirt around cage rim
                if (n == 12) {
                    place(local, caster, caster.position(), 0, 18);
                    SkillSystem.cast(caster, CharacterType.SLOT_R);
                    AbilityRuntime.confirm(caster);
                }
                if (n == 15) place(local, target, origin.add(7.8, 0, -2.0), 130, 14); // leave landing zone
            }
        } else if (row == 1) {
            // 牢笼 / 战甲
            if (n == 2) SkillSystem.cast(caster, CharacterType.SLOT_R); // Overheat -> locked 75 armor
            if (!counter) {
                if (n == 8) {
                    place(local, caster, caster.position(), 0, 22);
                    SkillSystem.cast(caster, CharacterType.SLOT_E);
                    AbilityRuntime.confirm(caster);
                }
            } else {
                if (n == 7) ModShieldSystem.consume(caster, 9999f, caster.damageSources().magic()); // early shield break
                if (n == 10) place(local, target, origin.add(5.5, 0, 1.0), 140, 14); // pull out of 3.5-block burn
            }
        } else if (row == 2) {
            // 爆发 / 火海
            if (n == 2) SkillSystem.cast(caster, CharacterType.SLOT_E); // Red Blade E-B charge
            if (!counter) {
                if (n == 16) {
                    FurnaceHeat.setHeat(caster, 90);
                    FurnaceHeat.addHeat(caster, 25); // reheat to Overheat
                    place(local, caster, caster.position(), 0, 16);
                    SkillSystem.cast(caster, CharacterType.SLOT_R);
                    AbilityRuntime.confirm(caster);
                }
            } else {
                if (n == 6) PlayerDataProvider.get(caster).setBuff("g1_stun", 8); // interrupt E-B windup
                if (n == 16) {
                    PlayerDataProvider.get(caster).setBuff("g1_stun", 0);
                    place(local, caster, caster.position(), 0, 16);
                    SkillSystem.cast(caster, CharacterType.SLOT_R);
                    AbilityRuntime.confirm(caster);
                }
                if (n == 19) place(local, target, origin.add(7.5, 0, -2.0), 130, 14); // dodge landing
            }
        } else {
            // 爆发 / 战甲
            if (n == 2) SkillSystem.cast(caster, CharacterType.SLOT_R); // Red Blade -> lock 75
            if (!counter) {
                if (n == 6) SkillSystem.cast(caster, CharacterType.SLOT_Q);
                if (n == 12) SkillSystem.cast(caster, CharacterType.SLOT_W);
                if (n == 18) SkillSystem.cast(caster, CharacterType.SLOT_E);
            } else {
                if (n == 5) place(local, target, origin.add(6.5, 0, 1.5), 145, 14); // kite out during lock
                if (n == 16) {
                    // Simulate lock expiring and verifying heat buildup resumes
                    FurnaceHeat.setHeat(caster, 10);
                    place(local, target, origin.add(0, 0, -2.0), 180, 14);
                    SkillSystem.cast(caster, CharacterType.SLOT_Q);
                }
            }
        }
    }

    private static Map<String, Object> runReadabilityAndStress(
            ClientGameTestContext client, TestSingleplayerContext world, Vec3 origin, ServerPlayer other) {
        var server = world.getServer();
        var local = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst());
        var extra = new ArrayList<FenjueDuelCapture.Actor>();
        var metrics = new LinkedHashMap<String, Object>();
        try {
            // 1. Bright day vs Dark night, ALL vs MINIMAL, Near (5b) vs Far (14b), all on stone floor z=-6..+10
            for (int mode = 0; mode < 4; mode++) {
                boolean night = mode == 1;
                boolean minimal = mode == 2;
                boolean far = mode == 3;
                server.runOnServer(s -> {
                    s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(),
                            night ? "time set midnight" : "time set noon");
                    AbilityRuntime.clear(local);
                    AbilityRuntime.clear(other);
                    place(local, local, origin.add(0, 0, far ? -5.5 : -4.5), 0, far ? 12 : 18);
                    place(local, other, origin.add(0, 0, far ? 8.5 : 1.0), 180, 18);
                    var d = PlayerDataProvider.get(other);
                    for (int idx : new int[]{1, 2, 3, 4, 6}) {
                        var sk = FirstGroupSkills.node("fenjue", idx);
                        d.setSkillLevel(sk.getId(), 1);
                        d.setCooldown(sk.getId(), 0);
                    }
                    FurnaceHeat.setHeat(other, 65);
                    SkillSystem.cast(other, CharacterType.SLOT_E);
                    AbilityRuntime.confirm(other);
                });
                client.runOnClient(mc -> mc.options.particles().set(minimal ? ParticleStatus.MINIMAL : ParticleStatus.ALL));
                for (int tick = 1; tick <= 13; tick++) {
                    int tk = tick;
                    server.runOnServer(s -> {
                        AbilityRuntime.tick(other);
                        if (tk == 11) {
                            FurnaceHeat.setHeat(other, 65);
                            SkillSystem.cast(other, CharacterType.SLOT_Q);
                        }
                    });
                    client.waitTicks(1);
                }
                String tag = mode == 0 ? "fenjue-249-day" : mode == 1 ? "fenjue-249-night"
                        : mode == 2 ? "fenjue-249-min-particles" : "fenjue-249-far";
                client.takeScreenshot(tag);
            }

            // 2. 3v3 overlap benchmark (6 actors casting simultaneously) in ALL and MINIMAL particles
            server.runOnServer(s -> {
                s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(), "time set noon");
                for (int i = 0; i < 4; i++) {
                    var spawned = FenjueDuelCapture.spawn(local, origin.add((i - 1.5) * 2.5, 0, 2.0));
                    var d = PlayerDataProvider.get(spawned.player());
                    d.setFaction(i < 2 ? Faction.GUARDIAN : Faction.DESTRUCTION);
                    for (int idx : new int[]{1, 2, 3, 4, 5, 6, 7}) {
                        d.setSkillLevel(FirstGroupSkills.node("fenjue", idx).getId(), 1);
                    }
                    extra.add(spawned);
                }
            });
            for (boolean minimal : new boolean[]{false, true}) {
                client.runOnClient(mc -> mc.options.particles().set(minimal ? ParticleStatus.MINIMAL : ParticleStatus.ALL));
                server.runOnServer(s -> {
                    place(local, local, origin.add(0, 0, -7.5), 0, 16);
                    var allActors = new ArrayList<ServerPlayer>();
                    allActors.add(other);
                    for (var a : extra) allActors.add(a.player());
                    for (int i = 0; i < allActors.size(); i++) {
                        ServerPlayer sp = allActors.get(i);
                        AbilityRuntime.clear(sp);
                        sp.setPos(origin.add((i - 2) * 2.2, 0, 1.5));
                        sp.setYRot(180);
                        sp.setXRot(15);
                        FurnaceHeat.setHeat(sp, 60);
                        SkillSystem.cast(sp, CharacterType.SLOT_Q);
                        if (i % 2 == 0) {
                            SkillSystem.cast(sp, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(sp);
                        } else {
                            SkillSystem.cast(sp, CharacterType.SLOT_R);
                        }
                    }
                });
                double[] samples = new double[16];
                for (int i = 0; i < samples.length; i++) {
                    long startNs = System.nanoTime();
                    client.waitTicks(1);
                    samples[i] = (System.nanoTime() - startNs) / 1_000_000.0;
                    if (i == 6 && !minimal) client.takeScreenshot("fenjue-249-3v3-overlap");
                }
                Arrays.sort(samples);
                double avg = Arrays.stream(samples).average().orElse(0);
                double p95 = samples[(int) Math.min(samples.length - 1, Math.ceil(samples.length * 0.95) - 1)];
                double max = samples[samples.length - 1];
                metrics.put(minimal ? "overlap3v3_minimal" : "overlap3v3_all",
                        Map.of("avgTickMs", Math.round(avg * 100.0) / 100.0,
                                "p95TickMs", Math.round(p95 * 100.0) / 100.0,
                                "maxTickMs", Math.round(max * 100.0) / 100.0));
            }
            server.runOnServer(s -> s.getCommands().performPrefixedCommand(
                    s.createCommandSourceStack().withSuppressedOutput(), "time set noon"));
            return metrics;
        } finally {
            server.runOnServer(s -> {
                for (var a : extra) {
                    AbilityRuntime.clear(a.player());
                    ModShieldSystem.clearFor(a.player());
                    a.player().level().removePlayerImmediately(a.player(), Entity.RemovalReason.DISCARDED);
                    s.getPlayerList().getPlayersByUUID().remove(a.player().getUUID(), a.player());
                    a.channel().finishAndReleaseAll();
                }
            });
        }
    }

    private static void place(ServerPlayer local, ServerPlayer p, Vec3 pos, float yaw, float pitch) {
        if (p == local) p.connection.teleport(pos.x, pos.y, pos.z, yaw, pitch);
        else {
            p.setPos(pos);
            p.setYRot(yaw);
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
        }
    }
}
