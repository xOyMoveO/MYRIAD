package com.myriad.client;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.Packets;
import com.myriad.network.payload.LuoxiaBowInputPayload;
import com.myriad.player.PlayerDataProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.phys.HitResult;

/** Render the same training-ground run, turn, attack and recovery for every equipped hero. */
@SuppressWarnings("UnstableApiUsage")
public final class RosterMotionCapture {
    public static final boolean ENABLED = "1".equals(System.getenv("MYRIAD_ROSTER_MOTION"));
    private static boolean measuring;
    private static float pitch, stride;

    public static void measure(AvatarRenderState state, HumanoidModel<?> model) {
        if (!measuring || Minecraft.getInstance().player.getId() != state.id) return;
        pitch = model.body.xRot;
        stride = Math.abs(model.leftLeg.xRot - model.rightLeg.xRot) * .5f;
    }

    private RosterMotionCapture() {}

    static void record(ClientGameTestContext client, TestSingleplayerContext world) {
        Path out = Path.of(System.getenv().getOrDefault("MYRIAD_ROSTER_MOTION_DIR", "../build/roster-motion"));
        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        var camera = client.computeOnClient(mc -> mc.options.getCameraType());
        boolean hidden = client.computeOnClient(mc -> mc.gui.hud.isHidden());
        var done = new AtomicInteger();
        int total = 0;
        var failures = new java.util.ArrayList<String>();
        try {
            for (var hero : CharacterType.values()) {
                world.getServer().runOnServer(server -> {
                    ModState.setEnabled(true, server);
                    TrainingMode.setEnabled(true);
                    var p = server.getPlayerList().getPlayers().getFirst();
                    CharacterActions.chooseCharacter(p, hero);
                    p.getInventory().setSelectedSlot(0);
                    p.connection.teleport(0.5, 65, 10.5, 0f, -5f);
                    PlayerDataProvider.syncToClient(p);
                });
                client.waitFor(mc -> hero.getId().equals(ClientDataHolder.characterId())
                        && ClientDataHolder.canFight() && !mc.player.getMainHandItem().isEmpty(), 120);
                client.runOnClient(mc -> {
                    mc.setScreenAndShow(null);
                    if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                });
                client.waitTicks(12);
                for (int tick = 0; tick <= 44; tick++) {
                    int frame = tick;
                    client.runOnClient(mc -> {
                        if (frame == 1 || frame == 15) run(mc, frame == 1);
                        if (frame == 11) mc.player.setYRot(20);
                        if (frame >= 13 && frame <= 32) attack(mc, hero, frame - 13);
                    });
                    client.waitTicks(1);
                    if (tick == 0 || tick == 3 || tick == 8 || tick == 11 || tick == 44
                            || tick >= 13 && tick <= 33 && tick % 2 == 1) {
                        String stem = hero.getId() + "-" + String.format("%02d", tick);
                        client.runOnClient(mc -> {
                            TrainingCamera.view = null;
                            mc.options.setCameraType(CameraType.FIRST_PERSON);
                            TrainingCamera.capture(mc, .5f, out.resolve(stem + "-fp.png"), done);
                            mc.gui.hud.toggle();
                            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                            var eye = mc.player.position().add(3.2, 1.05, 0);
                            TrainingCamera.view = new TrainingCamera.View(eye, 90f, 0f);
                            measuring = frame == 8;
                            pitch = stride = Float.NaN;
                            TrainingCamera.capture(mc, .5f, out.resolve(stem + "-side.png"), done);
                            if (measuring) {
                                System.out.println("[roster-run] " + hero.getId() + " pitch=" + pitch + " stride=" + stride);
                                if (!mc.player.isSprinting() || !(pitch > .05f && pitch <= .205f && stride <= 1.06f))
                                    failures.add(hero + " sprint=" + mc.player.isSprinting() + " pitch=" + pitch + " stride=" + stride);
                                measuring = false;
                            }
                            mc.gui.hud.toggle();
                            TrainingCamera.view = null;
                            mc.options.setCameraType(CameraType.FIRST_PERSON);
                        });
                        total += 2;
                    }
                }
                System.out.println("[roster-motion] " + hero.getId() + " frames=" + total);
            }
            int expected = total;
            client.waitFor(mc -> done.get() == expected, 160);
            if (!failures.isEmpty()) throw new AssertionError("Unexpected running poses " + failures);
        } finally {
            client.runOnClient(mc -> {
                measuring = false;
                run(mc, false);
                mc.options.keyUse.setDown(false);
                TrainingCamera.view = null;
                mc.options.setCameraType(camera);
                if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
            });
        }
    }

    private static void run(Minecraft mc, boolean active) {
        mc.options.keyUp.setDown(active);
        mc.options.keySprint.setDown(active);
        mc.player.setSprinting(active);
    }

    private static void attack(Minecraft mc, CharacterType hero, int tick) {
        switch (hero) {
            case LUOXIA -> {
                if (tick == 0 || tick == 18)
                    Packets.sendToServer(new LuoxiaBowInputPayload(tick == 0 ? LuoxiaBow.PRESS : LuoxiaBow.RELEASE, 1));
            }
            case HANZE, QINGLUO, YUNSHENG, XUANCHEN -> {
                mc.options.keyUse.setDown(tick < 19);
                MyriadClient.tickHoldRangedAutoAttack(mc);
            }
            default -> {
                if (mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.MISS)
                    throw new AssertionError("Expected empty training lane for " + hero);
                mc.options.setCameraType(tick % 2 == 0 ? CameraType.FIRST_PERSON : CameraType.THIRD_PERSON_BACK);
                var input = MyriadClient.attack(true);
                if (VanillaMeleeAttack.usesVanilla(hero) && (!input.isCanceled() || input.shouldSwingHand()
                        || mc.player.isSwinging() || input.isMeleeAssist()))
                    throw new AssertionError("Empty attack started a swing for " + hero + " tick=" + tick);
            }
        }
    }
}
