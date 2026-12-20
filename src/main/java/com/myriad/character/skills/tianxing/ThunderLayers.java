package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Double-sided, depth-tested pieces of a frame. No camera-facing transform. */
public final class ThunderLayers {
    public static final int ICE = 0xFFFFFF, CYAN = 0x77F8FF, BLUE = 0x3588FF, GOLD = 0xFFD373;
    public static final Vec3 UP = new Vec3(0,1,0), X = new Vec3(1,0,0), Z = new Vec3(0,0,1);
    private static final double BORDER = ThunderFlipbook.PADDING / (ThunderFlipbook.CELL - 1.0);
    private final List<Quad> out;
    private final double time;
    private final float opacity;
    private final int limit;

    public ThunderLayers(List<Quad> out, double time, float opacity, int limit) {
        this.out = out;
        this.time = time;
        this.opacity = opacity;
        this.limit = limit;
    }

    public static Vec3 side(Vec3 axis) {
        Vec3 cross = axis.cross(UP);
        return cross.lengthSqr() < 1e-9 ? X : cross.normalize();
    }

    /** Unroll one frame over consecutive path segments. Trim transparent guards only along the path. */
    public void strip(Vec3 a, Vec3 b, Vec3 startWidth, Vec3 endWidth, double from, double to,
                      int material, int tint, double alpha, int offset) {
        var cell = ThunderFlipbook.loop(0, time, offset, material == THUNDER_PIXEL_SEAL);
        double u = cell.u0() + BORDER * (cell.u1()-cell.u0());
        double span = (1 - 2*BORDER) * (cell.u1()-cell.u0());
        pair(a.subtract(startWidth), b.subtract(endWidth), b.add(endWidth), a.add(startWidth),
                material, tint, alpha, (float)(u+span*from), (float)(u+span*to), cell.v0(), cell.v1());
    }

    public void span(Vec3 a, Vec3 b, Vec3 half, int material, int tint, double alpha, int offset) {
        strip(a,b,half,half,0,1,material,tint,alpha,offset);
    }

    /** The pillar touches both vertical anchors. Other isolated sprites keep their full gutters. */
    public void sheet(Vec3 center, Vec3 right, Vec3 up, int material, int tint, double alpha, int offset) {
        var cell = ThunderFlipbook.loop(0,time,offset,false);
        sprite(center,right,up,material,tint,alpha,cell);
    }

    public void flash(Vec3 center, Vec3 right, Vec3 up, double age, int tint, double alpha) {
        if (age < 0 || age >= 1) return;
        sprite(center,right,up,THUNDER_PIXEL_IMPACT,tint,alpha,ThunderFlipbook.once(age,0));
    }

    private void sprite(Vec3 at, Vec3 r, Vec3 u, int material, int tint, double alpha, ThunderFlipbook.Cell cell) {
        float pad = material == THUNDER_PIXEL_PILLAR ? (float)((cell.v1()-cell.v0())*BORDER) : 0;
        pair(at.subtract(r).subtract(u), at.add(r).subtract(u), at.add(r).add(u), at.subtract(r).add(u),
                material,tint,alpha,cell.u0(),cell.u1(),cell.v0()+pad,cell.v1()-pad);
    }

    private void pair(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int material, int tint, double alpha,
                      float u0, float u1, float v0, float v1) {
        float value = (float)Math.clamp(alpha*opacity,0,1);
        if (value <= 0 || out.size()+2 > limit || b.subtract(a).cross(c.subtract(a)).lengthSqr() < 1e-15) return;
        out.add(new Quad(a,b,c,d,tint,value,material,false,u0,u1,v0,v1));
        out.add(new Quad(d,c,b,a,tint,value,material,true,u0,u1,v0,v1));
    }
}
