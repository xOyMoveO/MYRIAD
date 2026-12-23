package com.myriad.client.firstperson.hand;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 赤霄战刃刀背分段嵌金几何（物品局部空间，坐标源自 chixiao_blade.json 的 spine_trim 与 copper_lock_0..3）。
 * - 刀背位于 -X 侧（model x ∈ [7.225, 7.535] → local x ∈ [-0.0484, -0.0291]），不遮挡银色刃口（+X）；
 * - 0 势无发光嵌金；1–49 势仅亮第 1 段；50–74 势亮第 1–2 段（保留明显半势断口）；
 *   75–99 势亮第 1–3 段（第 3–4 段间仍断开）；100 势亮全部 4 段并合拢为整条刀背金脊连线。
 */
public final class WarBladeValorGeometry {
    // Model coordinates (origin 8,8,8 -> /16), strictly on the blade spine (-X) side.
    private static final float SPINE_X0 = (7.225f - 8.0f) / 16.0f;
    private static final float SPINE_X1 = (7.535f - 8.0f) / 16.0f;
    private static final float SPINE_CX = (SPINE_X0 + SPINE_X1) * 0.5f;
    private static final float FRONT_Z = (6.915f - 8.0f) / 16.0f - 0.0045f;
    private static final float REAR_Z = (8.775f - 8.0f) / 16.0f + 0.0045f;

    // Four inlay segments along the spine corresponding to copper_lock_0..3 with an explicit gap between #1 and #2.
    private static final float[][] SEGMENTS = {
            {(15.42f - 8.0f) / 16.0f, (17.75f - 8.0f) / 16.0f},
            {(19.13f - 8.0f) / 16.0f, (21.15f - 8.0f) / 16.0f},
            {(22.575f - 8.0f) / 16.0f, (24.60f - 8.0f) / 16.0f},
            {(25.755f - 8.0f) / 16.0f, (28.15f - 8.0f) / 16.0f}
    };
    private static final float FULL_LINE_Y0 = (14.89f - 8.0f) / 16.0f;
    private static final float FULL_LINE_Y1 = (28.405f - 8.0f) / 16.0f;
    private static final float FULL_LINE_MIN_LENGTH = FULL_LINE_Y1 - FULL_LINE_Y0 - 0.05f;

    private static final int COLOR_WARM_BRONZE = 0xC88A4B;
    private static final int COLOR_HALF_GOLD = 0xE8B44C;
    private static final int COLOR_FULL_GOLD = 0xFFD972;
    private static final int COLOR_SPINE_LINE = 0xFFE9A8;

    private WarBladeValorGeometry() {}

    public static List<Quad> mesh(Matrix4f blade, int valor, double now, boolean reduced) {
        return segments(blade, ChixiaoValor.inlaySegments(valor), now, reduced);
    }

    /** Purely cosmetic sequential lock check (0 -> 1 -> 2 -> 3 -> full spine flash) for Chixiao's inspect. */
    public static List<Quad> inspectMesh(Matrix4f blade, int valor, double progress, double now, boolean reduced) {
        if (progress < 0.14 || progress > 0.78) return List.of();
        double u = (progress - 0.14) / 0.50; // 0..1 across lock ignition sequence
        int active = Math.min(SEGMENTS.length, 1 + (int) Math.floor(Math.max(0.0, u) * SEGMENTS.length));
        float tailFade = progress > 0.66 ? (float) Math.clamp((0.78 - progress) / 0.12, 0.0, 1.0) : 1.0f;
        int realSegments = ChixiaoValor.inlaySegments(valor);
        float pulse = reduced ? 1.0f : (0.90f + 0.10f * (float) Math.sin(now * 0.45));
        List<Quad> out = new ArrayList<>(12);
        for (int s = 0; s < active; s++) {
            double lockStart = s * 0.23;
            float pop = (float) Math.clamp((u - lockStart) / 0.10, 0.0, 1.0);
            float hot = (float) Math.exp(-Math.max(0.0, u - lockStart - 0.05) * 6.5);
            int color = s < realSegments ? COLOR_FULL_GOLD : (hot > 0.45f ? COLOR_SPINE_LINE : COLOR_HALF_GOLD);
            float alpha = (0.58f + 0.42f * Math.max(hot, s < realSegments ? 0.55f : 0.0f)) * pop * tailFade * pulse;
            float halfW = (SPINE_X1 - SPINE_X0) * (0.56f + 0.26f * hot);
            float y0 = SEGMENTS[s][0];
            float y1 = SEGMENTS[s][1];
            addStrip(out, blade, SPINE_CX - halfW, SPINE_CX + halfW, y0, y1, FRONT_Z, color, alpha, false);
            addStrip(out, blade, SPINE_CX - halfW, SPINE_CX + halfW, y0, y1, REAR_Z, color, alpha, true);
        }
        if (progress >= 0.54 && progress <= 0.76) {
            float lineFade = (float) Math.sin(Math.PI * (progress - 0.54) / 0.22);
            float lineHalfW = 0.0085f;
            addStrip(out, blade, SPINE_CX - lineHalfW, SPINE_CX + lineHalfW,
                    FULL_LINE_Y0, FULL_LINE_Y1, FRONT_Z - 0.0025f, COLOR_SPINE_LINE, 0.96f * lineFade * tailFade, false);
            addStrip(out, blade, SPINE_CX - lineHalfW, SPINE_CX + lineHalfW,
                    FULL_LINE_Y0, FULL_LINE_Y1, REAR_Z + 0.0025f, COLOR_SPINE_LINE, 0.96f * lineFade * tailFade, true);
        }
        return out;
    }

    public static List<Quad> segments(Matrix4f blade, int activeSegments, double now, boolean reduced) {
        if (activeSegments <= 0 || activeSegments > SEGMENTS.length) return List.of();
        boolean fullLine = activeSegments == SEGMENTS.length;
        float pulse = reduced ? 1.0f : (0.90f + 0.10f * (float) Math.sin(now * 0.22));
        int color = fullLine ? COLOR_FULL_GOLD : activeSegments >= 2 ? COLOR_HALF_GOLD : COLOR_WARM_BRONZE;
        float alpha = (fullLine ? 0.94f : activeSegments >= 2 ? 0.84f : 0.62f) * pulse;
        float halfW = (SPINE_X1 - SPINE_X0) * (fullLine ? 0.62f : 0.50f);

        List<Quad> out = new ArrayList<>(activeSegments * 2 + (fullLine ? 2 : 0));
        for (int s = 0; s < activeSegments; s++) {
            float y0 = SEGMENTS[s][0];
            float y1 = SEGMENTS[s][1];
            addStrip(out, blade, SPINE_CX - halfW, SPINE_CX + halfW, y0, y1, FRONT_Z, color, alpha, false);
            addStrip(out, blade, SPINE_CX - halfW, SPINE_CX + halfW, y0, y1, REAR_Z, color, alpha, true);
        }
        if (fullLine) {
            float lineHalfW = 0.0055f;
            float lineAlpha = 0.96f * pulse;
            addStrip(out, blade, SPINE_CX - lineHalfW, SPINE_CX + lineHalfW,
                    FULL_LINE_Y0, FULL_LINE_Y1, FRONT_Z - 0.002f, COLOR_SPINE_LINE, lineAlpha, false);
            addStrip(out, blade, SPINE_CX - lineHalfW, SPINE_CX + lineHalfW,
                    FULL_LINE_Y0, FULL_LINE_Y1, REAR_Z + 0.002f, COLOR_SPINE_LINE, lineAlpha, true);
        }
        return out;
    }

    /** 检查是否包含贯通刀背的整条满势金脊连线（用于数值门禁校验）。 */
    public static boolean hasFullSpineLine(List<Quad> quads) {
        for (Quad q : quads) {
            double yMin = Math.min(Math.min(q.a().y, q.b().y), Math.min(q.c().y, q.d().y));
            double yMax = Math.max(Math.max(q.a().y, q.b().y), Math.max(q.c().y, q.d().y));
            if (yMax - yMin >= FULL_LINE_MIN_LENGTH) return true;
        }
        return false;
    }

    private static void addStrip(List<Quad> out, Matrix4f m, float x0, float x1, float y0, float y1,
                                 float z, int color, float alpha, boolean flipWinding) {
        Vec3 a = point(m, x0, y0, z);
        Vec3 b = point(m, x1, y0, z);
        Vec3 c = point(m, x1, y1, z);
        Vec3 d = point(m, x0, y1, z);
        if (flipWinding) {
            out.add(new Quad(d, c, b, a, color, Math.clamp(alpha, 0f, 1f), 0, true, 0.45f, 0.55f, 0.45f, 0.55f));
        } else {
            out.add(new Quad(a, b, c, d, color, Math.clamp(alpha, 0f, 1f), 0, false, 0.45f, 0.55f, 0.45f, 0.55f));
        }
    }

    private static Vec3 point(Matrix4f m, float x, float y, float z) {
        Vector3f p = m.transformPosition(new Vector3f(x, y, z));
        return new Vec3(p.x, p.y, p.z);
    }
}
