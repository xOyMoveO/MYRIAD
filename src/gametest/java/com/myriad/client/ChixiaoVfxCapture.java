package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.arena.JiarenManager;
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

/** MYRIAD_CHIXIAO_VFX=1. Production casts with a server-set loadout in the synthetic training world. */
@SuppressWarnings("UnstableApiUsage")
final class ChixiaoVfxCapture {
    private static final Vec3 HOME = new Vec3(.5, 65, 10.5);
    private record Shot(String name, int skill, int valor, int ticks, double target, Vec3 eye, double aim) {}
    private static final Shot[] SHOTS = {
            new Shot("basic", 0, 50, 22, 2.2, new Vec3(3.2, 1.9, 3.6), 1),
            new Shot("q-half", 2, 50, 23, 4, new Vec3(4, 6, -3), 3),
            new Shot("q-full", 2, 100, 23, 4, new Vec3(1, 3, 10.8), 3.6),
            new Shot("w", 3, 0, 28, 6, new Vec3(8, 4, 5), 4.5),
            new Shot("ea", 4, 50, 34, 4, new Vec3(4.6, 6.2, -3.5), 3.8),
            new Shot("eb", 5, 100, 29, 7, new Vec3(7, 2.7, 5), 5),
            new Shot("ra", 6, 100, 34, 7, new Vec3(9, 6, 3), 5.3),
            new Shot("rb", 7, 100, 38, 2.2, new Vec3(5, 4, 6), 1)
    };

    private static void reset(ServerPlayer player) {
        AbilityRuntime.clear(player);
        ChixiaoValor.clear(player);
        ModShieldSystem.clearFor(player);
        JiarenManager.clearOwned(player);
    }

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        var server = world.getServer();
        var out = Path.of("../build/chixiao-film");
        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            CharacterActions.chooseCharacter(player, CharacterType.CHIXIAO);
            player.getInventory().setSelectedSlot(0);
        });
        client.waitFor(mc -> mc.player != null && "chixiao".equals(ClientDataHolder.characterId()));
        int[] saved = client.computeOnClient(mc -> new int[]{mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                Option.DAMAGE.value(), Option.EFFECTS.value()});
        var completed = new AtomicInteger();
        int total = 0;
        try {
            client.runOnClient(mc -> {
                Option.EFFECTS.set(3);
                Option.DAMAGE.set(0);
                mc.setScreenAndShow(null);
                mc.getWindow().setWindowed(1280, 720);
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            for (var shot : SHOTS) {
                var target = server.computeOnServer(s -> {
                    var player = s.getPlayerList().getPlayers().getFirst();
                    reset(player);
                    var data = PlayerDataProvider.get(player);
                    data.setLevel(10);
                    data.setMana(700);
                    for (int i = 0; i < 8; i++) {
                        String key = FirstGroupSkills.node("chixiao", i).getId();
                        boolean selected = i == 0 || i == 2 || i == 3 || i == (shot.skill == 5 ? 5 : 4)
                                || i == (shot.skill == 7 ? 7 : 6);
                        data.setSkillLevel(key, selected ? 1 : 0);
                        data.setCooldown(key, 0);
                    }
                    float pitch = shot.skill == 6 ? (float) Math.toDegrees(Math.atan2(player.getEyeHeight(), 7)) : 0;
                    player.connection.teleport(HOME.x, HOME.y, HOME.z, 0, pitch);
                    PlayerDataProvider.syncToClient(player);
                    var dummy = JiarenManager.createPracticeTarget(player);
                    if (dummy == null) throw new AssertionError("No training target");
                    dummy.setPos(HOME.add(0, 0, shot.target));
                    dummy.setCustomNameVisible(false);
                    if (shot.skill == 2) ModShieldSystem.grantMaxSource(dummy, "test_q", 200, 80);
                    return dummy;
                });
                client.runOnClient(mc -> {
                    Vec3 eye = HOME.add(shot.eye);
                    Vec3 look = HOME.add(0, .8, shot.aim).subtract(eye);
                    TrainingCamera.view = new TrainingCamera.View(eye,
                            (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                            (float) -Math.toDegrees(Math.asin(look.y / look.length())));
                });
                client.waitTicks(shot.skill == 0 ? 50 : 16);
                server.runOnServer(s -> ChixiaoValor.setValor(s.getPlayerList().getPlayers().getFirst(), shot.valor));
                for (int i = 0; i < shot.ticks; i++) {
                    int frame = i * 2;
                    boolean basic = shot.skill == 0 || shot.skill == 7 && i == 23;
                    if (i == 4 || shot.skill == 7 && i == 23) {
                        server.runOnServer(s -> {
                            var player = s.getPlayerList().getPlayers().getFirst();
                            if (basic) {
                                player.attack(target);
                                player.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                                        player.getMainHandItem().getAttackAnimation(), true);
                            } else {
                                var skill = FirstGroupSkills.node("chixiao", shot.skill);
                                SkillSystem.cast(player, skill.slot());
                                if (skill.needsPoint()) AbilityRuntime.confirm(player);
                            }
                            System.out.println("[CHIXIAO-FILM] " + shot.name + " tick=" + s.getTickCount()
                                    + " origin=" + player.position() + " target=" + target.position());
                        });
                    }
                    client.waitTicks(1);
                    client.runOnClient(mc -> {
                        for (int sub = 0; sub < 2; sub++) {
                            Path file = out.resolve("%s-%03d.png".formatted(shot.name, frame + sub));
                            TrainingCamera.capture(mc, .25f + .5f * sub, file, completed);
                        }
                    });
                    total += 2;
                }
                server.runOnServer(s -> {
                    System.out.println("[CHIXIAO-FILM] " + shot.name + " hp=" + JiarenManager.hp(target.getUUID())
                            + " shield=" + ModShieldSystem.value(target) + " end=" + s.getPlayerList().getPlayers().getFirst().position());
                    ModShieldSystem.clearFor(target.getUUID());
                });
            }
            int expected = total;
            client.waitFor(mc -> completed.get() == expected);
        } finally {
            client.runOnClient(mc -> {
                TrainingCamera.view = null;
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.getWindow().setWindowed(saved[0], saved[1]);
                if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            server.runOnServer(s -> reset(s.getPlayerList().getPlayers().getFirst()));
        }
    }
}
