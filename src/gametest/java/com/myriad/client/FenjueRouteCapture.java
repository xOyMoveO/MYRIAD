package com.myriad.client;

import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Recreate each exchange from both sides. All damage, trails and sounds come from real casts. */
final class FenjueRouteCapture {
    private static final int FRAMES = 68;

    static void record(ClientGameTestContext client, TestSingleplayerContext world, Vec3 origin) {
        var server = world.getServer();
        var actor = server.computeOnServer(s -> FenjueDuelCapture.spawn(s.getPlayerList().getPlayers().getFirst(), origin));
        var other = actor.player();
        var cues = new CopyOnWriteArrayList<String>();
        var frame = new AtomicInteger(-1);
        SoundEventListener listener = (sound, event, distance) -> {
            if (frame.get() >= 0) cues.add(frame.get() + "," + sound.getSound().getLocation() + ","
                    + sound.getVolume() + "," + sound.getPitch() + "," + sound.getIdentifier());
        };
        var old = client.computeOnClient(mc -> mc.options.particles().get());
        try {
            client.runOnClient(mc -> mc.getSoundManager().addListener(listener));
            for (int scene = 0; scene < 4; scene++) {
                boolean defend = scene % 2 == 1;
                boolean evade = scene >= 2;
                var local = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst());
                ServerPlayer caster = defend ? other : local;
                ServerPlayer target = defend ? local : other;
                var start = origin.add(0, 0, -4);
                frame.set(-1);
                server.runOnServer(s -> {
                    for (var player : List.of(local, other)) {
                        AbilityRuntime.clear(player);
                        player.setGameMode(GameType.SURVIVAL);
                        player.setHealth(player.getMaxHealth());
                        player.setDeltaMovement(Vec3.ZERO);
                        player.damageCooldownTime = 0;
                        var data = PlayerDataProvider.get(player);
                        for (String skill : List.of("g1_fenjue_n1", "g1_fenjue_n2")) {
                            data.setSkillLevel(skill, 1);
                            data.setCooldown(skill, 0);
                        }
                    }
                    place(local, caster, start, 0, 14);
                    place(local, target, origin.add(.68, 0, 0), 180, 16);
                    FurnaceHeat.setHeat(caster, evade ? 50 : 25);
                    PlayerDataProvider.syncToClient(local);
                });
                client.runOnClient(mc -> {
                    mc.options.particles().set(evade ? ParticleStatus.MINIMAL : ParticleStatus.ALL);
                    mc.gui.hud.getChat().clearMessages(true);
                });
                client.waitTicks(16);
                float before = 0;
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
                        if (n == 4) SkillSystem.cast(caster, CharacterType.SLOT_W);
                        if (n == 16) {
                            var trails = FlameTrails.active(caster);
                            if (trails.size() != 1 || trails.getFirst().magma != evade
                                    || trails.getFirst().end.distanceTo(start) < 5)
                                throw new AssertionError("Dash did not produce the expected live path at " + caster.position());
                            place(local, caster, caster.position(), 180, 14);
                            place(local, target, origin.add(.68, 0, 0), 0, 18);
                        }
                        if (evade && n >= 20 && n <= 30) {
                            place(local, target, origin.add(.68 + .4 * (n - 19), 0, 0), 36, 13);
                        }
                        if (n == 33) {
                            if (FlameTrails.count(caster) != 1) throw new AssertionError("Trail missing before Q");
                            caster.setYRot(180);
                            caster.setXRot(14);
                            SkillSystem.cast(caster, CharacterType.SLOT_Q);
                        }
                    });
                    if (n == 32) before = server.computeOnServer(s -> target.getHealth());
                    client.takeScreenshot("fenjue-route-%03d".formatted(frame.get()));
                    if (n == 52) {
                        float loss = before - server.computeOnServer(s -> target.getHealth());
                        if (server.computeOnServer(s -> FlameTrails.count(caster)) != 0
                                || (evade ? loss > .01 : loss < 1))
                            throw new AssertionError("W-Q outcome defend=" + defend + " evade=" + evade + " loss=" + loss);
                        System.out.println("[FENJUE-ROUTE] defend=" + defend + " evade=" + evade
                                + " post-Q loss=" + loss + " remaining=0");
                    }
                }
            }
            frame.set(-1);
            // Isolated terrain pass, outside the four filmed comparisons.
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                AbilityRuntime.clear(other);
                other.setPos(origin.add(-6, 0, 8));
                place(p, p, origin.add(0, 0, -4), 0, 16);
                var data = PlayerDataProvider.get(p);
                data.setCooldown("g1_fenjue_n2", 0);
                FurnaceHeat.setHeat(p, 50);
                for (int x = -1; x <= 1; x++) for (int y = 0; y < 3; y++)
                    s.overworld().setBlockAndUpdate(BlockPos.containing(origin.add(x, y, 1)), Blocks.STONE.defaultBlockState());
                for (int z = -4; z < 0; z++)
                    s.overworld().setBlockAndUpdate(BlockPos.containing(origin.add(1, 0, z)), Blocks.STONE_SLAB.defaultBlockState());
            });
            client.waitTicks(8);
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_W));
            client.waitTicks(12);
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                var path = FlameTrails.active(p).getFirst();
                double travelled = path.start.distanceTo(path.end);
                if (travelled <= 0 || travelled >= 5 || path.end.distanceTo(p.position()) > .5)
                    throw new AssertionError("Unexpected wall stop " + path.end + " " + p.position());
                place(p, p, p.position(), 180, 30);
                System.out.println("[FENJUE-ROUTE] wall travel=" + travelled + " endpoint=" + path.end);
            });
            client.waitTicks(4);
            client.takeScreenshot("fenjue-wall-step");
            client.waitTicks(58);
            server.runOnServer(s -> {
                if (FlameTrails.count(s.getPlayerList().getPlayers().getFirst()) != 0)
                    throw new AssertionError("Expired wall path is still active");
            });
            client.takeScreenshot("fenjue-path-expired");
            var folder = Files.createDirectories(Path.of("../build/reports/fenjue-248"));
            Files.write(folder.resolve("route-cues.csv"), cues);
            for (int start = 0; start < FRAMES * 4; start += FRAMES) {
                final int offset = start;
                long bursts = cues.stream().filter(cue -> cue.endsWith(",minecraft:entity.generic.explode"))
                        .mapToInt(row -> Integer.parseInt(row.substring(0, row.indexOf(','))))
                        .filter(t -> t >= offset && t < offset + FRAMES).count();
                if (bursts != 1) throw new AssertionError("Expected one ignition, got " + bursts);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            client.runOnClient(mc -> {
                mc.getSoundManager().removeListener(listener);
                mc.options.particles().set(old);
            });
            server.runOnServer(s -> {
                AbilityRuntime.clear(other);
                other.level().removePlayerImmediately(other, Entity.RemovalReason.DISCARDED);
                s.getPlayerList().getPlayersByUUID().remove(other.getUUID(), other);
                actor.channel().finishAndReleaseAll();
                s.getPlayerList().getPlayers().getFirst().connection.send(
                        new net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket(List.of(other.getUUID())));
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
