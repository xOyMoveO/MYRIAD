package com.myriad.acceptance;

import com.google.gson.JsonObject;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;

/** Test client only. Sample bounded windows in memory, with no IO on the render path. */
public final class MeshSamples {
    private static final ArrayList<double[]> rows = new ArrayList<>();
    private static long start;
    private static int dropped;
    private MeshSamples() {}

    public static void record(AbilityVfxPayload p, float age, List<Quad> geometry) {
        if (start == 0 || geometry.isEmpty()) return;
        var mc = Minecraft.getInstance();
        long now = System.nanoTime();
        if (now - start > 10_000_000_000L || !mc.isSameThread() || mc.level == null || mc.player == null) return;
        if (rows.size() >= 4096) { dropped++; return; }
        var q = geometry.getFirst();
        // For a world-clock shield, fractional age equals the render interpolation.
        // Record only relative distance, never hidden actor coordinates.
        var anchor = p.anchor() < 0 ? null : mc.level.getEntity(p.anchor());
        double offset = anchor == null ? -1 : p.from().distanceTo(anchor.getPosition(age % 1));
        rows.add(new double[]{(now-start)/1e6, mc.level.getGameTime(), p.started(), p.life(),
                p.owner(), p.theme(), p.variant(), p.kind(), p.angle(), p.instance(), age, geometry.size(),
                q.material(), q.startU(), q.startV(), mc.getFps(), mc.player.getX(), mc.player.getZ(),
                mc.player.getYRot(), mc.player.isSprinting() ? 1 : 0, mc.options.getCameraType().ordinal(),
                p.personal() ? 1 : 0, p.radius(), q.alpha(), offset,
                q.a().subtract(p.from()).horizontalDistance()});
    }

    static JsonObject sample(int fps, int scale, int seconds) {
        var mc = Minecraft.getInstance();
        var result = new JsonObject();
        if (fps == 30 || fps == 60 || fps == 120) {
            mc.options.enableVsync().set(false);
            mc.options.framerateLimit().set(fps);
        }
        if (scale >= 1 && scale <= 4) {
            mc.options.guiScale().set(scale);
            mc.resizeGui();
        }
        start = 0;
        result.add("rows", new com.google.gson.Gson().toJsonTree(rows));
        result.addProperty("dropped", dropped);
        rows.clear();
        dropped = 0;
        if (seconds > 0) start = System.nanoTime();
        return result;
    }
}
