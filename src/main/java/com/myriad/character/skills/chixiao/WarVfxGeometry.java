package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.WarSpiritModels;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.skills.chixiao.WarLayers.*;
import static java.lang.Math.*;

/** Scarlet lacquer, beveled gold and iron dust. Only a confirmed break throws shards. */
public final class WarVfxGeometry {
    public static final int VALOR_DUST = 215;
    static final int LANDING = 359, FILL = 358;

    private WarVfxGeometry() {}

    public static boolean indicator(AbilityVfxPayload p) {
        if (p.theme() != 8) return false;
        if (p.variant() == 6 && p.kind() == SEAL) return p.angle() == LANDING || p.angle() == FILL;
        if (p.anchor() != p.owner()) return false;
        return (p.variant() == 2 || p.variant() == 4) && p.kind() == CHARGE
                || p.variant() == 7 && p.kind() == SEAL && p.radius() < 1 && p.angle() <= WarBladeSkill.BONUS_HITS;
    }

    public static boolean sameIndicator(AbilityVfxPayload a, AbilityVfxPayload b) {
        return a.owner() == b.owner() && a.variant() == b.variant() && a.kind() == b.kind()
                && (a.variant() != 6 || a.angle() == b.angle()) && indicator(a) && indicator(b);
    }

    public static boolean clearsIndicator(AbilityVfxPayload p) {
        return p.kind() == SEAL && (p.variant() == 7 && p.angle() == 0 || p.variant() == 6 && p.radius() == 0);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        var w = new WarLayers(p, age, reduced);
        switch (p.kind()) {
            case CHARGE -> w.sector();
            case ARC -> {
                if (p.variant() == 5 && p.angle() >= RendingWaveSkill.WAVE_LOW_ANGLE
                        && p.angle() <= RendingWaveSkill.WAVE_FULL_ANGLE) launch(w);
                else w.cut();
            }
            case FLIGHT -> wave(w);
            case BEAM, TRAIL -> track(w);
            case SHIELD -> armor(w);
            case SEAL -> seal(w);
            case BURST -> impact(w);
            default -> w.ring(w.at, w.r, 0, .86);
        }
        return w.mesh.result();
    }

    private static void launch(WarLayers w) {
        // This cue has no collision point. Keep it at the hilt, never draw the projected range.
        Vec3 hilt = w.at.add(0, .24, 0);
        int frame = w.phase(w.t * 3);
        w.sheet(hilt, w.side, UP, .76, .31, WAR_HD_EDGE, frame, .95);
        if (w.p.angle() >= RendingWaveSkill.WAVE_HALF_ANGLE) {
            for (int sign : new int[]{-1, 1}) {
                Vec3 wing = hilt.add(w.side.scale(.52 * sign));
                w.sheet(wing, w.side.add(0, sign * .68, 0), UP, .45, .22, WAR_HD_LACQUER, frame, .96);
            }
        }
        if (w.p.angle() == RendingWaveSkill.WAVE_FULL_ANGLE) {
            w.sheet(hilt, UP, w.side, .58, .31, WAR_HD_RIBBON, frame, .95);
            if (!w.low) w.sheet(hilt, w.side, UP, .9, .62, WAR_HD_FLAKES, frame, .9);
        }
    }

    /** Short, model-free wake over the received swept segment only. */
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload p) {
        if (p.theme() != 8 || !WarSpiritModels.flight(p) || p.from().distanceToSqr(p.to()) < 1e-8) return null;
        return new AbilityVfxPayload(p.owner(), -1, 8, 5, TRAIL, p.from(), p.to(),
                p.radius(), 0, 5, p.started(), false);
    }

    private static void wave(WarLayers w) {
        Vec3 head = w.at.lerp(w.end, clamp(w.mesh.age, 0, 1));
        if (WarSpiritModels.flight(w.p)) WarSpiritModels.wave(w.mesh, head, w.forward, w.side.scale(-1));
        int cell = w.phase(w.clock);
        w.sheet(head.add(w.up.scale(.1)), w.side, w.forward, 1.1, .64, WAR_HD_EDGE, cell, .98);
        w.sheet(head.subtract(w.forward.scale(.27)), w.side, w.up, 1.05, .46, WAR_HD_LACQUER, cell, .94);
        if (w.low) return;
        for (int sign : new int[]{-1, 1}) {
            Vec3 seam = head.add(w.side.scale(sign * .66));
            w.strip(seam.subtract(w.forward.scale(1.28)), seam, w.up, .22, WAR_HD_RIBBON, cell, .88);
        }
    }

    private static void track(WarLayers w) {
        if (w.at.distanceToSqr(w.end) < 1e-8) return;
        if (w.p.variant() == 5 && w.p.kind() == TRAIL) {
            double width = .54 * (1 - .7 * w.t);
            w.strip(w.at, w.end, w.side, width, WAR_HD_LACQUER, w.phase(w.clock), .76 * (1 - w.t));
            if (!w.low) w.strip(w.at, w.end, w.up, width * .43, WAR_HD_RIBBON, w.phase(w.clock), .68);
            return;
        }
        if (w.p.variant() == 4) {
            w.axis(w.at, w.r, w.at.distanceTo(w.end), w.p.angle() == CrimsonParrySkill.SWEETSPOT_STUN_ANGLE, false);
            return;
        }
        int cell = w.phase(w.t * 4);
        if (w.p.kind() == BEAM && w.p.variant() == 3) {
            // Pull starts and stops at the resolved positions, including a wall-shortened step.
            Vec3 start = w.at.lerp(w.end, w.low ? 0 : w.t * .78);
            w.strip(start, w.end, w.up, .21, WAR_HD_EDGE, cell, .92);
            if (!w.low) w.strip(start, w.end, w.side, .27, WAR_HD_LACQUER, cell, .84);
            return;
        }
        boolean leap = w.p.variant() == 6;
        for (int sign : new int[]{-1, 1}) {
            Vec3 offset = w.side.scale(sign * (leap ? .31 : .46));
            Vec3 a = w.at.add(offset), b = w.end.add(offset);
            // Join adjacent server samples with a continuous core, without predicting the next step.
            w.mesh.line(a, b, w.side, .048 * (1 - w.t * .65), GOLD, .95);
            w.mesh.line(a, b, w.up, .036 * (1 - w.t * .65), RED, .96);
            w.strip(a, b, w.up, (leap ? .38 : .28) * (1 - w.t * .7), WAR_HD_EDGE, cell, .78);
            if (!w.low) w.strip(a, b, w.side, .27, WAR_HD_LACQUER, cell, .85 * (1 - w.t));
        }
    }

    private static void armor(WarLayers w) {
        if (w.p.angle() == VALOR_DUST) {
            if (w.low) return;
            for (int i = 0; i < 5; i++) {
                Vec3 pos = circle(w.at, w.r * (1 - .38 * w.t), i * 2.4 + w.p.started() % 8, .22 + i * .17 + w.t * .42);
                w.mesh.plane(pos, w.side, UP, .036, .067, 0, i % 2 == 0 ? GOLD : IRON, .83);
            }
            return;
        }
        // Shield renewals may change their heading and radius. The plates stay on one world-time cycle.
        boolean rescue = w.p.variant() == 1;
        int count = w.p.variant() == 7 ? 4 : 3;
        double turn = w.low ? 0 : .15 * sin(w.clock * PI / 16);
        for (int i = 0; i < count; i++) {
            double a = i * PI * 2 / count + turn;
            Vec3 tangent = new Vec3(-sin(a), 0, cos(a));
            Vec3 pos = circle(w.at, .75, a, rescue ? .86 : .66);
            w.sheet(pos, tangent, UP, rescue ? .27 : .2, rescue ? .4 : .31, WAR_HD_SIGIL, w.phase(w.clock * .25), .88);
            if (!w.low) w.sheet(pos.add(0, -.16, 0), tangent, UP, .48, .14, WAR_HD_RIBBON, w.phase(w.clock * .25), .86);
        }
        w.ring(w.at.add(0, .07, 0), .92, turn, .76);
    }

    private static void seal(WarLayers w) {
        var p = w.p;
        if (clearsIndicator(p)) return;
        if (p.variant() == 6 && p.angle() == UnreturningLeapSkill.RECAST_READY_ANGLE) {
            double lift = w.low ? 1 : sin(min(1, w.t * 1.8) * PI / 2);
            Vec3 center = w.at.add(0, .32 + .96 * lift, 0);
            w.sheet(center.subtract(w.forward.scale(.48)), w.side, UP, .37, .49, WAR_HD_SIGIL, w.phase(w.t * 4), .98);
            if (!w.low) w.ring(center, w.r * .86, w.t * .5, .85);
        } else if (p.variant() == 5 && p.angle() == RendingWaveSkill.SUNDER_MARK_ANGLE) {
            Vec3 mark = w.at.subtract(w.side.scale(.53)).add(0, .3, 0);
            w.sheet(mark, w.side, UP, .26, .34, WAR_HD_SIGIL, w.phase(w.t * 4), .95);
            if (!w.low) w.sheet(mark, w.side.add(0, -.72, 0), UP, .55, .19, WAR_HD_EDGE, w.phase(w.t * 4), .96);
        } else if (p.variant() == 7 && p.radius() < 1 && p.angle() <= WarBladeSkill.BONUS_HITS) {
            int marks = (int) p.angle();
            for (int i = 0; i < marks; i++) {
                Vec3 pos = w.at.add(w.side.scale((i - (marks - 1) * .5) * .24)).add(w.forward.scale(.64)).add(0, .24, 0);
                w.sheet(pos, w.side, UP, .1, .19, WAR_HD_SIGIL, w.phase(w.clock * .25), .97);
            }
        } else if (p.angle() == LANDING || p.angle() == FILL) {
            boolean outer = p.angle() == LANDING;
            if (outer) w.mesh.ring(w.at, w.r, .065, GOLD, .95);
            w.ring(w.at.add(0, .014, 0), w.r, 0, outer ? .94 : .54);
        } else {
            w.ring(w.at, w.r, w.low ? 0 : .13 * w.t, .91);
            if (w.r >= 3) w.mesh.ring(w.at.add(0, .012, 0), w.r, .06, GOLD, .94);
        }
    }

    /** Gouge in the facing surface, then two separated chips. Never project an attack sector. */
    private static void lacquerStrike(WarLayers w, int cell) {
        double snap=1-pow(1-w.t,4), trail=max(0, (w.t-.36)/.64);
        Vec3 edge=w.side.subtract(w.up.scale(.49)).normalize();
        Vec3 cross=w.forward.cross(edge).normalize();
        Vec3 point=w.at.subtract(w.forward.scale(.38));
        Vec3 center=point.add(edge.scale((snap-1)*.35+trail*.24));
        double length=.39+.34*snap-.26*trail;
        w.sheet(center,edge,cross,length,.24*(1-.58*w.t),WAR_HD_EDGE,cell,.99);
        w.sheet(center.subtract(cross.scale(.064)),edge,cross.add(w.forward.scale(.64)),
                length*.94,.22,WAR_HD_LACQUER,cell,.87*(1-trail));
        if (w.low) return;
        w.sheet(point,w.side,w.up,.51+.24*snap,.46+.26*snap,WAR_HD_FLAKES,cell,.98);
        for(int sign : new int[]{-1,1}) {
            Vec3 chip=edge.scale(sign).add(cross.scale(.68)).normalize();
            Vec3 pos=point.add(chip.scale(.24+.41*snap)).add(w.forward.scale(.17*sign*snap))
                    .subtract(w.up.scale(.29*w.t*w.t));
            w.sheet(pos,chip,cross,.25*(1-trail),.073,WAR_HD_RIBBON,cell+sign,.95);
            w.sheet(pos,chip,cross.add(w.forward),.15,.045,WAR_HD_EDGE,cell,.97*(1-trail));
        }
    }

    private static void impact(WarLayers w) {
        var p = w.p;
        int cell = w.phase(min(3, w.t * 5));
        if (p.angle() == MountainCleaveSkill.SHATTER_CRACK_ANGLE || p.angle() == MountainCleaveSkill.SHATTER_BREAK_ANGLE) {
            boolean broken = p.angle() == MountainCleaveSkill.SHATTER_BREAK_ANGLE;
            // Offset the shield badge from the body, opposite the sunder mark.
            Vec3 badge = w.at.add(w.side.scale(.56)).add(0, .17, 0);
            w.sheet(badge, w.side, w.up, .36, .45, WAR_HD_SIGIL, cell, broken ? 1 - w.t : .89);
            Vec3 joint = badge.subtract(w.side.scale(.09));
            Vec3 top = badge.add(w.up.scale(.53)).add(w.side.scale(.2));
            Vec3 bottom = badge.subtract(w.up.scale(.51)).subtract(w.side.scale(.23));
            w.mesh.line(top, joint, w.forward, .066, IVORY, 1);
            w.mesh.line(joint, bottom, w.forward, .059, IVORY, 1);
            if (broken) {
                w.sheet(badge, w.side, w.up, w.r, w.r, WAR_HD_FLAKES, cell, .99);
                if (!w.low) w.sheet(badge, w.forward, w.up, w.r * .8, w.r, WAR_HD_FLAKES, cell, .9);
            }
        } else if (p.variant() == 0 && p.angle() == 0) {
            lacquerStrike(w, cell);
        } else if (p.variant() == 6 && p.angle() == UnreturningLeapSkill.EXECUTE_HIT_ANGLE) {
            for (int sign : new int[]{-1, 1}) {
                Vec3 blade = w.side.add(0, sign * 1.3, 0).normalize().scale(w.r * .79);
                w.strip(w.at.subtract(blade), w.at.add(blade), w.up, .54, WAR_HD_EDGE, cell, .98);
                w.mesh.line(w.at.subtract(blade), w.at.add(blade), w.forward, .055, IVORY, .97);
            }
        } else if (w.r >= 3 && p.angle() == 360) {
            quake(w, cell);
        } else if (p.angle() == 1) {
            w.sheet(w.at, w.side, w.up, .33, .27, WAR_HD_LACQUER, cell, .72);
        } else {
            w.sheet(w.at, w.side, w.up, w.r, w.r * .84, WAR_HD_FLAKES, cell, .96);
            w.sheet(w.at, w.side.add(0, .54, 0), w.up, w.r, .29, WAR_HD_EDGE, cell, .95);
            if (!w.low && p.variant() == 0) w.ring(w.at, w.r * .79, .32 * w.t, .78);
        }
    }

    private static void quake(WarLayers w, int cell) {
        boolean leap = w.p.variant() == 6, fissure = w.p.variant() == 5;
        if (w.p.variant() == 7) {
            // Stationary roar. Four raised pennants separate this stance from an airborne impact.
            for (int i = 0; i < 4; i++) {
                double a = i * PI / 2;
                Vec3 pos = circle(w.at, 1.45, a, w.low ? .6 : .21 + .84 * sin(PI * w.t));
                Vec3 tangent = new Vec3(-sin(a), 0, cos(a));
                w.sheet(pos, UP, tangent, .86, .43, WAR_HD_LACQUER, cell, .89);
                if (!w.low) w.sheet(pos, UP, tangent, .9, .15, WAR_HD_EDGE, cell, .93);
            }
            return;
        }
        double travel = w.low ? .88 : .24 + .76 * (1 - pow(1 - w.t, 3));
        w.ring(w.at.add(0, .04, 0), w.r * travel, PI / 8, .94);
        int n = w.low ? 4 : leap ? 10 : 7;
        for (int i = 0; i < n; i++) {
            double a = i * PI * 2 / n;
            Vec3 radial = new Vec3(cos(a), 0, sin(a)), tangent = radial.cross(UP);
            Vec3 point = circle(w.at, w.r * travel * .81, a, .08);
            if (fissure || leap) {
                Vec3 joint = circle(w.at, w.r * travel * .42, a + .21, .06);
                w.strip(w.at, joint, tangent, .34, WAR_HD_LACQUER, cell, .98);
                w.strip(joint, point, tangent, .18, WAR_HD_EDGE, cell, .95);
            }
            double lift = w.low ? .2 : sin(PI * w.t) * (leap ? .83 : .37);
            w.sheet(point.add(0, lift, 0), tangent, UP, .61, .2 + lift, WAR_HD_LACQUER, cell, .88);
            if (!w.low) {
                Vec3 dust = point.add(0, .14 + lift * 1.36, 0);
                w.mesh.plane(dust, tangent, UP, .086, .068, 0, i % 2 == 0 ? 0xBC8556 : 0x714740, .84);
            }
        }
    }
}
