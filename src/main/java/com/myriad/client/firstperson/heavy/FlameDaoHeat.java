package com.myriad.client.firstperson.heavy;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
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

    public static List<Quad> mesh(Matrix4f blade, int state, double now) {
        if (state < STATE_RED_BLADE || state > STATE_LOCKED_RED) return List.of();
        boolean locked = state == STATE_LOCKED_RED;
        boolean molten = state == STATE_OVERHEAT;
        var out = new ArrayList<Quad>(14);
        for (int side = -1; side <= 1; side += 2) {
            float z = side * .0105f;
            int rim = locked ? 0xffb526 : molten ? 0xff3108 : 0xff4519;
            float edge = molten ? .011f : .0075f;
            strip(out, blade, .019f, .235f, .027f, .91f, z, edge, rim, .94f);
            strip(out, blade, .027f, .91f, .049f, 1.34f, z, edge, rim, .94f);
            if (locked) {
                strip(out, blade, -.009f, .235f, .002f, .91f, z, .008f, 0xfff6a1, .96f);
                strip(out, blade, .002f, .91f, .026f, 1.25f, z, .008f, 0xfff6a1, .96f);
            } else if (molten) {
                for (int i = 0; i < 5; i++) {
                    float pulse = (float)Math.max(0, Math.sin(now * .89 + i * 1.8));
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
    private static final float U = 179.5f / FlameFlipbook.WIDTH, V = 110.5f / FlameFlipbook.HEIGHT;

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
}
