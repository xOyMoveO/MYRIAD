package com.myriad.client.state;

import com.myriad.client.MatchBgm;
import com.myriad.client.gui.astral.Astral;
import com.myriad.network.payload.MatchScenePayload;
import com.myriad.network.payload.MatchScenePayload.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Camera-only view of the match clock. No spectator entity, local countdown transition, or
 * mutation of perspective, player position or FOV preference is needed to enter or leave a shot.
 */
public final class MatchScene {
    public record Shot(Vec3 eye, float yaw, float pitch, float fov, float blend) {}

    private static MatchScenePayload sample;
    private static int age;
    private static boolean fixed;
    private static Vec3 lastEye;
    private static Shot shot;
    private MatchScene() {}

    public static void receive(MatchScenePayload payload) {
        if (sample != null && sample.serverTick() > payload.serverTick()) return;
        com.myriad.client.audio.InterfaceAudio.scene(payload, stage() != payload.stage());
        if (stage() != payload.stage()) {
            // Close only the quick view on the packet boundary. Do not wait for another rendered tick.
            if (preparing() && Minecraft.getInstance().gui.screen() instanceof com.myriad.client.gui.choice.FirstGroupScreen hub
                    && hub.isQuick()) hub.onClose();
            clear();
            MatchBgm.onScene(payload);
        }
        if (payload.stage() == Stage.CLEAR) return;
        sample = payload;
        age = 0;
    }

    public static Stage stage() { return sample == null ? Stage.CLEAR : sample.stage(); }
    public static boolean preparing() { return stage() == Stage.PREPARATION; }
    public static boolean cinematic() {
        return switch (stage()) {
            case OPENING, VICTORY, DEFEAT, DRAW -> true;
            default -> false;
        };
    }

    public static boolean needsBackdrop() { return cinematic() && shot == null; }

    public static String arena() { return sample == null ? "" : sample.arena(); }
    public static boolean hasCrystal() {
        return sample != null && sample.crystal() != null && sample.opposite() != null;
    }
    public static int remainingTicks() {
        // Only LIVE confirms the end of shopping, even if a server tick arrives late.
        return sample == null ? 0 : Math.max(preparing() ? 1 : 0, sample.remainingTicks() - age);
    }
    public static float elapsed(float partial) {
        if (stage() == Stage.LIVE) return age + partial;
        return Math.clamp(MatchScenePayload.SCENE_TICKS - remainingTicks() + partial, 0, MatchScenePayload.SCENE_TICKS);
    }
    public static void clear() {
        sample = null;
        age = 0;
        fixed = false;
        shot = null;
        lastEye = null;
    }

    public static void tick(Minecraft mc) {
        if (sample == null) return;
        if (mc.getConnection() == null) {
            clear();
            return;
        }
        if (!mc.isPaused()) age++;
        if (stage() == Stage.LIVE && age >= 36) clear();
    }

    private static float smooth(double x) {
        x = Math.clamp(x, 0.0, 1.0);
        return (float) (x * x * (3 - 2 * x));
    }

    /** A stepped Hermite track with look targets evaluated independently from camera position. */
    private static Vec3 through(double t, Vec3 a, Vec3 b, Vec3 c, Vec3 d, Vec3 e, Vec3 f) {
        if (t <= 1) return a.lerp(b, smooth(t));
        if (t <= 2) return b.lerp(c, smooth(t - 1));
        if (t <= 3) return c.lerp(d, smooth(t - 2));
        if (t <= 4) return d.lerp(e, smooth(t - 3));
        return e.lerp(f, smooth(t - 4));
    }

    public static Shot camera(float partial, Vec3 vanillaEye, float vanillaYaw, float vanillaPitch) {
        if (!cinematic() || fixed || !Astral.motion()) return shot = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || sample.fountain() == null || sample.opposite() == null)
            return shot = null;
        // ClientLevel.hasChunk() is unconditionally true in 26.3. Do not mistake placeholder
        // air for a real sky, or fly over CPU-loaded terrain that has no submitted mesh yet.
        if (!loaded(mc, mc.player.blockPosition())) return shot = null;
        Vec3 home = Vec3.atCenterOf(sample.fountain());
        Vec3 far = Vec3.atCenterOf(sample.opposite());
        Vec3 forward = far.subtract(home).multiply(1, 0, 1).normalize();
        if (forward.lengthSqr() < .5) return shot = null;
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        Vec3 crystal = sample.crystal() == null ? home.add(forward.scale(8)) : Vec3.atCenterOf(sample.crystal());
        double t = elapsed(partial) / 20.0;
        Vec3 eye;
        Vec3 focus;
        float fov;
        float blend = 1;
        if (stage() == Stage.OPENING) {
            if (sample.tower() == null) return shot = null;
            Vec3 tower = Vec3.atCenterOf(sample.tower());
            Vec3 side = right.scale(8);
            eye = through(t, home.lerp(tower, .85).add(0, 38, 0).add(side.scale(2)),
                    tower.add(0, 18, 0).add(side),
                    crystal.add(0, 12, 0).add(forward.scale(11)).add(side),
                    crystal.add(0, 8, 0).subtract(forward.scale(7)).add(side),
                    vanillaEye.add(0, 2.4, 0).subtract(forward.scale(5)), vanillaEye);
            focus = through(t, tower.add(0, 2, 0), crystal.lerp(tower, .4),
                    crystal.add(0, 3, 0), home.add(0, 2, 0),
                    mc.player.getEyePosition(), vanillaEye.add(forward));
            fov = (float) (76 - 19 * smooth(t / 3));
            blend = 1 - smooth(t - 4);
        } else {
            if (!hasCrystal() || stage() == Stage.DRAW) return shot = null;
            boolean won = stage() == Stage.VICTORY;
            focus = (won ? far : crystal).add(0, 2.5, 0);
            double approach = smooth((t - .35) / 1.8);
            double release = smooth((t - 2.6) / 1.7);
            eye = focus.add(forward.scale((won ? -1 : 1) * (14 - approach * 6 + release * 9)))
                    .add(right.scale(5 - t * 1.4)).add(0, 5 - approach * 3 + release * 7, 0);
            fov = (float) (60 - 13 * approach + 20 * release);
        }
        BlockPos anchor = stage() == Stage.OPENING
                ? t < 1.5 ? sample.tower() : t < 3 && sample.crystal() != null ? sample.crystal() : sample.fountain()
                : stage() == Stage.VICTORY ? sample.opposite() : sample.crystal();
        if (!ready(mc, anchor) || !safe(mc, eye, focus)) {
            // Let chunks arrive behind the first-second versus card. Once unveiled, latch the
            // independent composition so a late chunk never makes the shot blink or restart.
            fixed = stage() != Stage.OPENING || t >= 1;
            return shot = null;
        }
        lastEye = eye;
        Vec3 delta = focus.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z)));
        return shot = new Shot(eye, vanillaYaw + Mth.wrapDegrees(yaw - vanillaYaw) * blend,
                vanillaPitch + (pitch - vanillaPitch) * blend, fov, blend);
    }

    private static boolean loaded(Minecraft mc, BlockPos pos) {
        return mc.level.getChunkSource().getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false) != null;
    }

    private static boolean ready(Minecraft mc, BlockPos anchor) {
        if (anchor == null || !loaded(mc, anchor)) return false;
        long fade = Math.round(mc.options.chunkSectionFadeInTime().get() * 1000);
        return mc.levelRenderer.isSectionCompiledAndVisible(anchor.below(), fade);
    }

    private static boolean safe(Minecraft mc, Vec3 eye, Vec3 focus) {
        if (eye.distanceToSqr(mc.player.position()) > 384 * 384
                || !loaded(mc, BlockPos.containing(eye))
                || !loaded(mc, BlockPos.containing(focus))
                || !mc.level.getBlockState(BlockPos.containing(eye)).isAir()) return false;
        if (lastEye != null && obstructed(mc, lastEye, eye)) return false;
        return !obstructed(mc, eye, focus.lerp(eye, .08));
    }

    private static boolean obstructed(Minecraft mc, Vec3 from, Vec3 to) {
        double distance = from.distanceTo(to);
        if (distance > 384) return true;
        for (int i = 8; i < distance; i += 8) {
            if (!loaded(mc, BlockPos.containing(from.lerp(to, i / distance)))) return true;
        }
        return mc.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, mc.player)).getType() != HitResult.Type.MISS;
    }

    public static float fov(float standard) {
        return cinematic() && shot != null ? standard + shot.blend * (shot.fov - standard) : standard;
    }
}
