package com.myriad.client.input;

import com.myriad.network.payload.LeapStepPayload;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/** Moves the camera with the local body through the ordered, collision-checked server samples. */
public final class LeapMotionClient {
    private static final ArrayDeque<LeapStepPayload> steps = new ArrayDeque<>();
    private static LocalPlayer owner;
    private static ClientLevel level;
    private static int lastSampleTick;

    private LeapMotionClient() {}

    public static void receive(LeapStepPayload step) {
        var client = Minecraft.getInstance();
        var player = client.player;
        if (player == null || client.level == null || player.isSpectator()) return;
        if (owner != player || level != client.level) {
            clear();
            owner = player;
            level = client.level;
        }
        lastSampleTick = player.tickCount;
        steps.addLast(step);
    }

    public static boolean travel(LocalPlayer player) {
        if (owner != player) return false;
        if (player.level() != level || !player.isAlive() || player.isSpectator() || player.tickCount - lastSampleTick > 20) {
            clear();
            return false;
        }
        // Catch up gradually when packets arrive together. Never move through an interpolated chord.
        int count = steps.size() > 2 ? 2 : 1;
        for (int i = 0; i < count; i++) {
            var step = steps.pollFirst();
            if (step == null) break;
            player.move(MoverType.SHULKER, step.position().subtract(player.position()));
            player.resetFallDistance();
            if (step.finished()) {
                player.setDeltaMovement(step.velocity());
                com.myriad.network.Packets.sendToServer(new LeapStepPayload.Settled(step.token(),
                        player.position().distanceToSqr(step.position()) < 1E-4));
                clear();
                return true;
            }
        }
        player.setDeltaMovement(Vec3.ZERO);
        return true;
    }

    public static void clear() {
        steps.clear();
        owner = null;
        level = null;
    }
}
