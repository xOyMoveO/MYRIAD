package com.myriad.client.firstperson.heavy;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.vfx.FlameFlipbook;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.myriad.character.ability.AbilityVfxMaterials.FENJUE_PIXEL_STREAM;
import static com.myriad.character.skills.fenjue.FurnaceHeat.*;

/** In item space +X is the sharpened edge. Use the same final blade transform for either hand. */
public final class FlameDaoHeat {
    private FlameDaoHeat() {}

    /** Purely cosmetic furnace-tempering heat wave sweeping root->tip along +X cutting edge during inspect. */
    public static List<Quad> inspectMesh(Matrix4f blade, int state, double progress, double now, boolean reduced) {
        if (progress <= 0.0 || progress >= 1.0) return List.of();
        double u = Math.clamp(progress, 0.0, 1.0);
        var out = new ArrayList<Quad>(16);
        // Active molten sweep from u=0.14 to u=0.66 traveling guard (0.24) -> tip (1.36).
        if (u >= 0.14 && u <= 0.72) {
            float wave = (float) Math.clamp((u - 0.14) / 0.48, 0.0, 1.0);
            float frontY = 0.24f + wave * 1.12f;
            float tailY = Math.max(0.22f, frontY - 0.34f);
            float alpha = (float) (Math.sin(Math.PI * Math.clamp((u - 0.14) / 0.58, 0.0, 1.0))
                    * (state >= STATE_OVERHEAT ? 1.0 : 0.92));
            for (int side = -1; side <= 1; side += 2) {
                float z = side * 0.0125f;
                float xTail = 0.022f + Math.max(0f, tailY - 0.91f) * 0.05f;
                float xFront = 0.022f + Math.max(0f, frontY - 0.91f) * 0.05f;
                strip(out, blade, xTail, tailY, xFront, frontY, z, 0.016f, 0xFF4E12, alpha * 0.92f);
                strip(out, blade, xTail - 0.008f, Math.min(frontY, tailY + 0.08f),
                        xFront - 0.006f, frontY, z, 0.009f, 0xFFF2A0, alpha * 0.95f);
            }
        }
        // Ember flecks flicked off the tip during the horizontal whip (u=0.66..0.90).
        if (!reduced && u >= 0.64 && u <= 0.90) {
            float sp = (float) ((u - 0.64) / 0.26);
            float fade = 1.0f - sp;
            for (int i = 0; i < 6; i++) {
                float phase = Math.clamp(sp * 1.35f - i * 0.11f, 0f, 1f);
                if (phase <= 0f || phase >= 1f) continue;
                float bx = 0.055f + phase * (0.14f + 0.03f * (i % 3));
                float by = 1.08f + (i - 2.5f) * 0.09f + phase * 0.08f;
                float bz = ((i % 2 == 0) ? 1f : -1f) * (0.018f + phase * 0.05f);
                float sz = (0.022f - 0.012f * phase) * (0.8f + 0.2f * (float) Math.sin(now * 0.9 + i));
                var c = point(blade, bx, by, bz);
                out.add(new Quad(
                        c.add(-sz, -sz, 0), c.add(sz, -sz, 0), c.add(sz, sz, 0), c.add(-sz, sz, 0),
                        i % 2 == 0 ? 0xFFF096 : 0xFF6B1A, fade * (1f - phase) * 0.95f,
                        FENJUE_PIXEL_STREAM, false, U, U, V, V));
            }
        }
        return out;
    }

    public static List<Quad> mesh(Matrix4f blade, int state, double now) {
        if (state < STATE_RED_BLADE || state > STATE_LOCKED_RED) return List.of();
        boolean locked = state == STATE_LOCKED_RED;
        boolean molten = state == STATE_OVERHEAT;
        var out = new ArrayList<Quad>(14);
        for (int side = -1; side <= 1; side += 2) {
            float z = side * .0105f;
            int rim = locked ? 0xffc255 : molten ? 0xff6325 : 0xea5924;
            float edge = (molten ? .009f : .006f) * (1 + .11f * (float)Math.sin(now*.38));
            strip(out, blade, .019f, .235f, .027f, .91f, z, edge, rim, .94f);
            strip(out, blade, .027f, .91f, .049f, 1.34f, z, edge, rim, .94f);
            if (locked) {
                strip(out, blade, -.009f, .235f, .002f, .91f, z, .008f, 0xfff6a1, .96f);
                strip(out, blade, .002f, .91f, .026f, 1.25f, z, .008f, 0xfff6a1, .96f);
            } else if (molten) {
                for (int i = 0; i < 5; i++) {
                    float pulse = (float)Math.max(0, Math.sin(now * .57 - i * 1.35));
                    if (pulse < .08f) continue;
                    float y = .27f + i * .19f;
                    float x = .021f + Math.max(0, y - .91f) * .05f;
                    float tip = x + .014f + pulse * .059f;
                    float height = .045f + pulse * .087f;
                    float w = .014f * pulse;
                    out.add(new Quad(point(blade,x,y,z), point(blade,x + w,y,z),
                            point(blade,tip,y + height,z), point(blade,x + .006f,y + .053f,z),
                            0xff9b29, .82f * pulse, FENJUE_PIXEL_STREAM, false, U, U, V, V));
                }
            }
        }
        return out;
    }

    // Bright core texel of frame zero. A full stretched stream leaves gaps in the narrow cutting edge.
    private static final float U = 16.5f / FlameFlipbook.WIDTH, V = 16.5f / FlameFlipbook.HEIGHT;

    private static void strip(List<Quad> out, Matrix4f m, float x, float y, float tx, float ty,
                              float z, float width, int color, float alpha) {
        float w = Math.copySign(width, z);
        out.add(new Quad(point(m,x-w,y,z), point(m,x+w,y,z), point(m,tx+w,ty,z), point(m,tx-w,ty,z),
                color, alpha, FENJUE_PIXEL_STREAM, false, U, U, V, V));
    }

    private static Vec3 point(Matrix4f m, float x, float y, float z) {
        var p = m.transformPosition(new Vector3f(x, y, z));
        return new Vec3(p.x, p.y, p.z);
    }

    public static final List<String> GARB_PARTS = List.of(
            "fenjue_garb_crown", "fenjue_garb_furnace", "fenjue_garb_shoulder_l",
            "fenjue_garb_shoulder_r", "fenjue_garb_cloak");

    /** Furnace hearth glow and overheat twin exhaust vents, strictly driven by visible furnace state. */
    public static List<Quad> furnaceGlowQuads(int heat, float ageTicks, boolean reduced) {
        if (heat == FurnaceHeat.STATE_NORMAL) return List.of();
        var quads = new ArrayList<Quad>(16);
        float pulse = reduced ? 0.88f : switch (heat) {
            case FurnaceHeat.STATE_OVERHEAT -> 0.72f + 0.28f * (float) Math.abs(Math.sin(ageTicks * 0.65f));
            case FurnaceHeat.STATE_LOCKED_RED -> 0.94f;
            default -> 0.80f + 0.14f * (float) Math.sin(ageTicks * 0.22f);
        };
        int coreColor = switch (heat) {
            case FurnaceHeat.STATE_OVERHEAT -> 0xFFF2A6;
            case FurnaceHeat.STATE_LOCKED_RED -> 0xFFD45A;
            default -> 0xFF6E22;
        };
        int sideColor = switch (heat) {
            case FurnaceHeat.STATE_OVERHEAT -> 0xFF5218;
            case FurnaceHeat.STATE_LOCKED_RED -> 0xFF9628;
            default -> 0xE64818;
        };
        float z = 3.82f / 16f;
        float y0 = 2.35f / 16f, y1 = 5.25f / 16f;
        addGarbPlane(quads, -0.66f / 16f, 0.66f / 16f, y0, y1, z, coreColor, pulse);
        addGarbPlane(quads, -1.72f / 16f, -1.10f / 16f, y0, y1, z, sideColor, pulse * 0.90f);
        addGarbPlane(quads, 1.10f / 16f, 1.72f / 16f, y0, y1, z, sideColor, pulse * 0.90f);

        if (heat == FurnaceHeat.STATE_OVERHEAT) {
            for (int side : new int[]{-1, 1}) {
                float phase = reduced ? 0.75f : 0.45f + 0.55f * (float) Math.abs(Math.sin(ageTicks * 0.72f + side * 1.4f));
                float cx = side * 2.35f / 16f;
                float czBase = 4.18f / 16f;
                float czTop = (4.85f + 0.75f * phase) / 16f;
                float base = -0.35f / 16f;
                float top = (-2.35f - 2.1f * phase) / 16f;
                float halfW = (0.58f + 0.18f * phase) / 16f;
                addSlantedFlame(quads, cx - halfW, cx + halfW, base, top, czBase, czTop, 0xFF8E24, 0.90f * phase);
                addSlantedFlame(quads, cx - halfW * 0.52f, cx + halfW * 0.52f, base, top * 0.84f,
                        czBase + 0.012f, czTop + 0.012f, 0xFFF4B8, 0.96f * phase);
            }
        }
        return quads;
    }

    private static void addSlantedFlame(List<Quad> out, float x0, float x1, float yBase, float yTop,
                                        float zBase, float zTop, int color, float alpha) {
        float crown = (x0 + x1) * .55f;
        float spread = (x1 - x0) * .13f;
        var a = new Vec3(crown - spread, yTop, zTop);
        var b = new Vec3(crown + spread, yTop, zTop);
        var c = new Vec3(x1, yBase, zBase);
        var d = new Vec3(x0, yBase, zBase);
        out.add(new Quad(a, b, c, d, color, Math.clamp(alpha, 0f, 1f), 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        out.add(new Quad(d, c, b, a, color, Math.clamp(alpha, 0f, 1f), 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }

    private static void addGarbPlane(List<Quad> out, float x0, float x1, float y0, float y1, float z, int color, float alpha) {
        var a = new Vec3(x0, y0, z);
        var b = new Vec3(x1, y0, z);
        var c = new Vec3(x1, y1, z);
        var d = new Vec3(x0, y1, z);
        out.add(new Quad(a, b, c, d, color, Math.clamp(alpha, 0f, 1f), 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        out.add(new Quad(d, c, b, a, color, Math.clamp(alpha, 0f, 1f), 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }
}
