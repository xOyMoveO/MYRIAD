package com.myriad.client;

import com.myriad.MyriadClient;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.firstperson.heavy.FlameDaoView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.Faction;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.InitialLoadout;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Two mirrored, scripted Fenjue duels. Capture only the game window and its resolved sound events. */
final class FenjueDuelCapture {
    private record Actor(ServerPlayer player, EmbeddedChannel channel) {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world, Vec3 origin) {
        var server = world.getServer();
        var frame = new AtomicInteger(-1);
        var cues = new CopyOnWriteArrayList<String>();
        SoundEventListener listener = (sound, event, distance) -> {
            int n = frame.get();
            if (n < 0) return;
            var resource = sound.getSound().getLocation();
            cues.add(n + "," + resource + "," + sound.getVolume() + "," + sound.getPitch() + "," + sound.getIdentifier());
        };
        var actor = server.computeOnServer(s -> spawn(s.getPlayerList().getPlayers().getFirst(), origin));
        var other = actor.player();
        var options = client.computeOnClient(mc -> new int[]{Option.FENJUE_TRAIL.value(), Option.FENJUE_HIT_STOP.value()});
        try {
            client.runOnClient(mc -> {
                mc.getSoundManager().addListener(listener);
                Option.FENJUE_HIT_STOP.set(1);
                mc.player.setXRot(4);
            });
            for (int scene = 0; scene < 2; scene++) {
                boolean defend = scene == 1;
                frame.set(-1);
                server.runOnServer(s -> {
                    var local = s.getPlayerList().getPlayers().getFirst();
                    for (var p : List.of(local, other)) {
                        p.setGameMode(GameType.SURVIVAL);
                        p.setHealth(p.getMaxHealth());
                        p.setDeltaMovement(Vec3.ZERO);
                        p.setOnGround(true);
                        p.damageCooldownTime = 0;
                        FurnaceHeat.setHeat(p, 0);
                    }
                    local.connection.teleport(origin.x, origin.y, origin.z, 0, 4);
                    other.setPos(origin.add(0, 0, 2.45));
                    other.setYRot(180);
                    other.setYHeadRot(180);
                    PlayerDataProvider.syncToClient(local);
                });
                client.runOnClient(mc -> {
                    mc.gui.hud.getChat().clearMessages(true);
                    Option.FENJUE_TRAIL.set(1);
                });
                client.waitTicks(35);
                server.runOnServer(s -> {
                    if (!InitialLoadout.isInitialWeapon(other.getMainHandItem()))
                        throw new AssertionError("Scripted opponent is not holding its own initial dao");
                });
                float initial = server.computeOnServer(s -> (defend ? s.getPlayerList().getPlayers().getFirst() : other).getHealth());
                float after = initial;
                for (int i = 0; i < 88; i++) {
                    int n = i;
                    frame.set(scene * 88 + i);
                    if (i == 3 || i == 13 || i == 24 || i == 54 || i == 75 || (i >= 36 && i < 47)) {
                        server.runOnServer(s -> {
                            var local = s.getPlayerList().getPlayers().getFirst();
                            var attacker = defend ? other : local;
                            if (n == 3) FurnaceHeat.setHeat(attacker, 75);
                            if (n == 13) FurnaceHeat.setHeat(attacker, 100);
                            if (n == 75) FurnaceHeat.lockRedBlade(attacker, 100);
                            if (n >= 36 && n < 47) {
                                double away = (n - 35) * .34;
                                if (defend) local.connection.teleport(origin.x, origin.y, origin.z - away, 0, 4);
                                else other.setPos(origin.add(0, 0, 2.45 + away));
                            }
                            if (defend && (n == 24 || n == 54)) {
                                // Embedded opponents have no connection tick to advance vanilla recovery.
                                try {
                                    var field = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
                                    field.setAccessible(true);
                                    field.setInt(other, 200);
                                } catch (ReflectiveOperationException e) {
                                    throw new IllegalStateException(e);
                                }
                                System.out.println("[FENJUE-DUEL] actor ready=" + com.myriad.combat.VanillaMeleeAttack.canStrike(other)
                                        + " heat=" + FurnaceHeat.heat(other) + " distance=" + other.distanceTo(local));
                                if (n == 24) other.attack(local);
                                else com.myriad.combat.VanillaMeleeAttack.tryAssist(other);
                                other.swing(InteractionHand.MAIN_HAND, other.getMainHandItem().getAttackAnimation(), true);
                            }
                        });
                    }
                    if (i == 24 || i == 54) server.runOnServer(s -> {
                        var a = defend ? other : s.getPlayerList().getPlayers().getFirst();
                        if (!FurnaceHeat.isOverheated(a)) throw new AssertionError("Missed molten window at " + n);
                    });
                    if (!defend && i == 47) client.runOnClient(mc -> Option.FENJUE_TRAIL.set(0));
                    if (!defend && (i == 24 || i == 54)) {
                        client.runOnClient(mc -> {
                            if (MyriadClient.attack(n == 54).isCanceled()) throw new AssertionError("Duel attack rejected");
                            if (n == 24) {
                                mc.gameMode.attack(mc.player, mc.level.getEntity(other.getId()));
                                mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getAttackAnimation(), false);
                            }
                        });
                    }
                    client.takeScreenshot("fenjue-duel-%03d".formatted(frame.get()));
                    if (i == 30 || i == 64) {
                        float hp = server.computeOnServer(s -> (defend ? s.getPlayerList().getPlayers().getFirst() : other).getHealth());
                        if (i == 30) {
                            if (hp >= initial) throw new AssertionError("Duel cleave did not land: " + defend);
                            after = hp;
                        } else if (hp < after) throw new AssertionError("Retreat took damage");
                        if (!defend && client.computeOnClient(mc -> FlameDaoView.currentCutConfirmed()) != (i == 30))
                            throw new AssertionError("Unexpected contact receipt at frame " + i);
                        System.out.println("[FENJUE-DUEL] defenderView=" + defend + " frame=" + i + " HP=" + hp);
                    }
                }
            }
            frame.set(-1);
            Files.createDirectories(Path.of("../build/reports/fenjue-247"));
            Files.write(Path.of("../build/reports/fenjue-247/duel-cues.csv"), cues);
            for (int offset : new int[]{0, 88}) {
                long hurt = cues.stream().filter(line -> line.endsWith(",minecraft:entity.player.hurt"))
                        .mapToInt(line -> Integer.parseInt(line.substring(0, line.indexOf(','))))
                        .filter(t -> t >= offset && t < offset + 88).count();
                if (hurt != 1) throw new AssertionError("Expected one hurt cue per duel, got " + hurt);
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        } finally {
            client.runOnClient(mc -> {
                mc.getSoundManager().removeListener(listener);
                Option.FENJUE_TRAIL.set(options[0]);
                Option.FENJUE_HIT_STOP.set(options[1]);
            });
            server.runOnServer(s -> {
                AbilityRuntime.clear(other);
                other.level().removePlayerImmediately(other, Entity.RemovalReason.DISCARDED);
                s.getPlayerList().getPlayersByUUID().remove(other.getUUID(), other);
                actor.channel().finishAndReleaseAll();
                s.getPlayerList().getPlayers().getFirst().connection.send(new ClientboundPlayerInfoRemovePacket(List.of(other.getUUID())));
            });
        }
    }

    private static Actor spawn(ServerPlayer viewer, Vec3 origin) {
        var level = viewer.level();
        var p = new ServerPlayer(level.getServer(), level, new com.mojang.authlib.GameProfile(UUID.randomUUID(),
                "Fenjue"), net.minecraft.server.level.ClientInformation.createDefault());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        p.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(), connection, p,
                net.minecraft.server.network.CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        p.setPos(origin.add(0, 0, 2.45));
        p.setNoGravity(true);
        PlayerDataProvider.get(viewer).setFaction(Faction.GUARDIAN);
        var data = PlayerDataProvider.get(p);
        data.setCharacterId("fenjue");
        data.setFaction(Faction.DESTRUCTION);
        data.setSkillLevel("g1_fenjue_pb", 1);
        PlayerDataProvider.applyChosenCharacter(p, data);
        InitialLoadout.applyWeaponLock(p, data);
        viewer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(p)));
        level.getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        level.addNewPlayer(p);
        return new Actor(p, channel);
    }
}
