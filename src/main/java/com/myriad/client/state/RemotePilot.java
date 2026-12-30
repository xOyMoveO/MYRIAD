package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import com.myriad.mixin.client.ClientInputAccessor;
import com.myriad.network.Packets;
import com.myriad.network.payload.QinuoInputPayload;
import com.myriad.network.payload.QinuoViewPayload;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Local control belongs to the player who received the private view, never to a spectator panel. */
public final class RemotePilot {
    private static LocalPlayer owner;
    private static CameraType previous;
    private static float yaw, pitch;
    private static boolean dirty;
    private static long sequence;
    private static Vec3 eye, from;
    private static int movedAt;

    private RemotePilot() {}

    static void release() {
        if (previous != null) Minecraft.getInstance().options.setCameraType(previous);
        owner = null;
        previous = null;
        from = eye = null;
        dirty = false;
    }

    static void update(QinuoViewPayload view) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (view == null || !(view.remote() || view.entering()) || p == null
                || !p.isAlive() || p.isSpectator() || p.level() != mc.level) {
            release();
            return;
        }
        if (p != owner || sequence != view.sequence()) {
            release();
            owner = p;
            previous = mc.options.getCameraType();
            sequence = view.sequence();
            yaw = Mth.wrapDegrees(p.getYRot());
            pitch = Math.clamp(p.getXRot(), -90, 90);
            freeze(p);
        }
        if (view.remote() && !view.eye().equals(eye)) {
            from = eye == null ? view.eye() : position(1);
            eye = view.eye();
            movedAt = p.tickCount;
        }
    }

    public static boolean locked() {
        var mc = Minecraft.getInstance();
        return owner != null && mc.player == owner && owner.level() == mc.level && owner.isAlive()
                && !owner.isSpectator() && ClientDataHolder.modEnabled() && "qinuo".equals(ClientDataHolder.characterId());
    }

    public static boolean active() {
        return eye != null && locked() && Minecraft.getInstance().getCameraEntity() == owner && !MatchScene.cinematic();
    }

    public static Vec3 position(float partial) {
        return from.lerp(eye, Math.clamp((owner.tickCount - movedAt + partial) / 2, 0, 1));
    }

    public static float yaw() { return yaw; }
    public static float pitch() { return pitch; }

    public static boolean turn(double dx, double dy) {
        if (!locked()) return false;
        if (active()) {
            yaw = Mth.wrapDegrees(yaw + (float)dx * .15f);
            pitch = Math.clamp(pitch + (float)dy * .15f, -90, 90);
            dirty = true;
        }
        return true;
    }

    static void flush() {
        if (dirty && active()) Packets.sendToServer(command(sequence, QinuoInputPayload.AIM));
    }

    static QinuoInputPayload command(long generation, int key) {
        if (!active() || generation != sequence) return new QinuoInputPayload(generation, key);
        dirty = false;
        return new QinuoInputPayload(generation, key, yaw, pitch);
    }

    public static void freeze(LocalPlayer player) {
        player.input.keyPresses = Input.EMPTY;
        ((ClientInputAccessor) player.input).myriad$setMoveVector(Vec2.ZERO);
        player.setSprinting(false);
        player.setDeltaMovement(Vec3.ZERO);
    }
}
