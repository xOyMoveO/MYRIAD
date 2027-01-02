package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.maxQuads;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static java.lang.Math.*;

/** Four-cell strips. U runs along a blade or track, V across its bevel. */
final class WarLayers {
    static final int IVORY = 0xFFF5DF, GOLD = 0xFFBC57, RED = 0xF54632, IRON = 0x672533;
    final AbilityMeshBuilder mesh;
    final AbilityVfxPayload p;
    final Vec3 at, end, forward, side, up;
    final double r, t, clock;
    final boolean low;

    WarLayers(AbilityVfxPayload p, float age, boolean reduced) {
        this.p = p;
        mesh = new AbilityMeshBuilder(p, age, reduced, maxQuads(p));
        at = p.from();
        end = p.to();
        forward = direction(at, end);
        side = AbilityMeshBuilder.side(forward);
        up = side.cross(forward).normalize();
        r = max(.16, p.radius());
        t = mesh.progress;
        low = reduced;
        clock = (p.started() % 256) + age;
    }

    int phase(double time) {
        return low ? 0 : (int) floor(time);
    }

    void sheet(Vec3 center, Vec3 right, Vec3 vertical, double w, double h, int material, int cell, double opacity) {
        mesh.frame(center, right, vertical, w, h, material, cell, opacity);
    }

    void strip(Vec3 start, Vec3 finish, Vec3 normal, double height, int material, int cell, double opacity) {
        double length = start.distanceTo(finish);
        if (length < .005) return;
        sheet(start.lerp(finish, .5), direction(start, finish), normal, length * .5, height, material, cell, opacity);
    }

    void ring(Vec3 pos, double radius, double turn, double opacity) {
        Vec3 x = new Vec3(cos(turn), 0, sin(turn));
        sheet(pos, x, x.cross(UP), radius, radius, WAR_HD_RIM, phase(clock * .25), opacity);
    }

    /** One continuous atlas interval per sweep. The world-space outer edge never leaves the sector. */
    void sweep(Vec3 origin, double radius, double span, double width, double rise, double slope,
               int material, int cell, double opacity) {
        int steps = low ? 10 : 18;
        double yaw = atan2(forward.z, forward.x);
        Vec3 lastInner = null, lastOuter = null;
        int slot = floorMod(cell, 4);
        boolean grid2x2 = warGrid2x2(material);
        float left = grid2x2 ? (slot % 2) * .5f + .5f / 1024 : (slot * 512 + .5f) / 2048;
        float spanU = grid2x2 ? 511f / 1024 : 511f / 2048;
        float v0 = grid2x2 ? (slot / 2) * .5f + .002f : .004f;
        float v1 = grid2x2 ? v0 + .496f : .996f;
        float u0 = left;
        for (int i = 0; i <= steps; i++) {
            double u = (double) i / steps;
            double a = yaw + (u - .5) * span;
            double taper = .35 + .65 * sin(PI * u);
            double y = slope * (u - .5);
            Vec3 outer = circle(origin, radius, a, y + rise * taper);
            Vec3 inner = circle(origin, max(0, radius - width * taper), a, y - rise * taper);
            float u1 = left + (float) (spanU * u);
            if (i > 0) {
                double alpha = opacity * mesh.fade;
                mesh.modelFace(lastInner, inner, outer, lastOuter, material, 0xFFFFFF, alpha, u0, u1, v0, v1, false);
                mesh.modelFace(lastOuter, outer, inner, lastInner, material, 0xFFFFFF, alpha, u0, u1, v0, v1, true);
            }
            lastInner = inner;
            lastOuter = outer;
            u0 = u1;
        }
    }

    void sector() {
        double span = toRadians(p.angle());
        double yaw = atan2(forward.z, forward.x);
        Vec3 floor = at.add(0, .055, 0);
        sweep(floor, r, span, .34, .038, 0, WAR_HD_EDGE, phase(clock * .5), .98);
        for (int sign : new int[]{-1, 1}) {
            Vec3 outer = circle(floor, r, yaw + sign * span * .5, 0);
            mesh.line(floor, outer, UP, .055, GOLD, .94);
            if (!low) strip(floor, outer, side(direction(floor, outer)), .23, WAR_HD_LACQUER, phase(clock * .5), .86);
        }
        if (!low) {
            double u = (clock % 8) / 8;
            sweep(floor.add(0, .015, 0), r * (.68 + .26 * u), span, .58, .02, 0,
                    WAR_HD_RIBBON, phase(clock * .5), .68 * sin(PI * u));
        }
        if (p.variant() == 2) {
            // Inside the cone, the far rim may be behind the target's camera.
            Vec3 shoulder = at.add(forward.scale(.51)).add(side.scale(.51)).add(0, 1.18, 0);
            Vec3 bevel = side.scale(.58).add(0, .82, 0);
            sheet(shoulder, bevel, forward.cross(bevel), .62, .23, WAR_HD_EDGE, phase(clock * .5), .92);
        }
        if (p.variant() == 4) {
            axis(floor, CrimsonParrySkill.SWEETSPOT_HALF_WIDTH, r, false, true);
            Vec3 guard = at.add(forward.scale(.76)).add(0, .94, 0);
            sheet(guard, side, UP, .27, .33, WAR_HD_SIGIL, phase(clock * .25), .86);
            for (int sign : new int[]{-1, 1}) {
                var blade = side.add(0, sign * .45, 0).normalize();
                sheet(guard.add(forward.scale(sign * .035)), blade, forward.cross(blade),
                        .94, .21, WAR_HD_EDGE, phase(clock * .5), .93);
            }
        }
    }

    void axis(Vec3 origin, double half, double length, boolean stun, boolean warning) {
        double reach = sqrt(max(0, length * length - half * half));
        for (int sign : new int[]{-1, 1}) {
            Vec3 base = origin.add(side.scale(sign * half));
            Vec3 finish = base.add(forward.scale(reach));
            mesh.line(base.subtract(forward.scale(.25)), finish, UP, .065, warning ? 0xFFE7AD : RED, .97);
            strip(base, finish, warning ? side : UP, warning ? .16 : .44, WAR_HD_RIBBON, phase(clock), .93);
        }
        if (stun) {
            Vec3 center = origin.add(0, .04, 0);
            mesh.line(center, center.add(forward.scale(length)), UP, .10, IVORY, .99);
            if (!low) strip(center, center.add(forward.scale(length)), UP, .65, WAR_HD_EDGE, phase(mesh.age), .9);
        }
    }

    void cut() {
        double span = toRadians(p.angle() == 0 ? 80 : p.angle());
        boolean counter = p.variant() == 4, heavy = p.variant() == 7;
        double fall = low ? .5 : min(1, t * 2);
        double slope = low ? 0 : counter ? .6 : heavy ? -.24 : -.78;
        Vec3 blade = at.add(0, (counter ? -1 : 1) * (.42 - .62 * fall), 0);
        int frame = phase(min(3, t * 6));
        double width = min(r * .52, heavy ? 2.65 : 2.1);
        sweep(blade, r, span, width, .42, slope, WAR_HD_EDGE, frame, .99);
        // The sloped inner face remains visible edge-on while the upper bevel falls.
        sweep(blade.add(0, -.11, 0), r * .94, span, width * 1.5, -.59, slope,
                WAR_HD_LACQUER, frame, .96 - t * .38);
        if (p.variant() == 2) {
            // A short falling stroke stays on the weapon side of a nearby opponent.
            sweep(blade.add(0, .17, 0), min(r, 1.25 + fall * .64), span, .77, -.35, slope * .56,
                    WAR_HD_RIBBON, frame, .94 * (1 - .65 * t));
        }
        if (low) return;
        sweep(at.add(0, -.56, 0), r, span, .43, .035, 0, WAR_HD_RIBBON, frame, .93);
        double tail = max(0, (t - .1) / .9);
        if (p.variant() != 2) {
            sweep(blade.add(0, .14, 0), r * (.61 + .22 * tail), span * .91, width * .66, .37, slope * .63,
                    WAR_HD_RIBBON, phase(tail * 4), .84 * (1 - tail));
        }
        if (heavy) sweep(blade.add(0, .29, 0), r * .95, span, width, .23, slope, WAR_HD_EDGE, frame, .8);
        double yaw = atan2(forward.z, forward.x);
        for (int i = 0; i < 5; i++) {
            double u = (i + .5) / 5;
            Vec3 spark = circle(blade, r * (.68 + t * .21), yaw + (u - .5) * span, slope * (u - .5) + t * .48);
            sheet(spark, side, UP, .3, .21, WAR_HD_FLAKES, frame, .84 * (1 - t));
        }
    }
}
