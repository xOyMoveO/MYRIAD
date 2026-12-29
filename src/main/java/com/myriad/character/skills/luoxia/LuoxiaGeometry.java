package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.character.ability.RosterProjectileModels;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

public final class LuoxiaGeometry {
    private static final int WHITE = 0xFFF2CB, GOLD = 0xFFC65D, CORAL = 0xFF765B;
    // Packet classification and wake checks are shared across heroes. Only geometry needs the mesh.
    private static final class Mesh {
        static final RosterProjectileModels ARROWS = RosterProjectileModels.load("luoxia_arrows.json");
    }
    private LuoxiaGeometry() {}

    public static boolean persistent(AbilityVfxPayload p) {
        return p.theme() == 14 && p.variant() == 2 && p.kind() == SHIELD;
    }

    /** Bow-local mesh, nock at zero and tip along -X. Uses the same authored mesh as flight. */
    public static List<Quad> nockedArrow(String model) {
        var out = new ArrayList<Quad>(Mesh.ARROWS.faces(model));
        Vec3 forward = new Vec3(-1, 0, 0);
        Mesh.ARROWS.append(out, model, forward, forward, 1, LUOXIA_ARROW_MODEL, 1);
        return List.copyOf(out);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        Vec3 at = p.from(), to = p.to(), forward = direction(at, to);
        if (p.kind() == FLIGHT) {
            var arrow = LuoxiaArrow.Shape.fromWire((int)p.angle());
            var faces = new ArrayList<Quad>(Mesh.ARROWS.faces(arrow.model));
            var tip = at.lerp(to, Math.clamp(age, 0, 1));
            Mesh.ARROWS.append(faces, arrow.model, tip, forward, arrow.length, LUOXIA_ARROW_MODEL, 1);
            return faces;
        }
        var g = new AbilityMeshBuilder(p, age, reduced);
        Vec3 right = side(forward), up = right.cross(forward);
        switch (p.kind()) {
            case BEAM -> warning(g, p, forward, right, up);
            case CHARGE -> draw(g, p, forward, right, up);
            case TRAIL -> wake(g, p, forward, right, up);
            case BURST -> impact(g, p, forward, right, up);
            case SHIELD -> mark(g, p);
            default -> {}
        }
        return g.result();
    }

    // Renewed warning, draw and mark packets share a server clock across their overlap.
    private static double clock(AbilityMeshBuilder g, AbilityVfxPayload p) {
        return g.reduced ? 0 : p.started() % 240 + g.age;
    }

    private static int frame(double t) {
        return Math.clamp((int)(4*t), 0, 3);
    }

    private static Vec3 radial(Vec3 a, Vec3 b, double angle) {
        return a.scale(Math.cos(angle)).add(b.scale(Math.sin(angle)));
    }

    private static void warning(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, Vec3 side, Vec3 up) {
        var a = p.from();
        var b = p.to();
        double length = a.distanceTo(b);
        if (length < .001) return;
        g.line(a, b, side, .026, CORAL, .94);
        g.line(a, b, up, .016, GOLD, .92);
        if (g.reduced) return;
        int cells = Math.clamp((int)Math.ceil(length/4), 1, 16);
        double time = clock(g, p);
        for (int i = 0; i < cells; i++) {
            var mid = a.lerp(b, (i+.5)/cells);
            g.frame(mid, f, radial(side, up, .65 + .23*i), length/(2*cells), .095,
                    LANCE_WARNING, (int)time%4, .88);
        }
    }

    private static void draw(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, Vec3 side, Vec3 up) {
        boolean fan = p.variant() == 6, lance = p.variant() == 7;
        boolean winding = p.angle() == 1;
        double t = g.progress, time = clock(g, p);
        double angle = winding ? time*Math.PI/20 : t*.67;
        double r = p.radius() * (fan ? 2.8 : lance ? 1.95 : 1.52);
        double size = r * (winding ? 1 + .09*Math.sin(time*Math.PI/6) : .7 + t);
        var at = p.from().add(f.scale(winding ? 0 : t*.34));
        int cell = winding ? (int)(time/2)%4 : frame(t);
        g.frame(at, radial(side, up, angle), radial(up, side, -angle), size, size,
                fan ? VOLLEY_CHARGE : LANCE_CHARGE, cell, winding ? .68 : .92*(1-t));
        if (g.reduced) return;
        if (winding) {
            for (int i = 0; i < 3; i++) {
                double u = (time/12 + i/3.)%1;
                var axis = radial(side, up, angle+i*2*Math.PI/3);
                var center = at.add(axis.scale(size*(1.4-.85*u))).subtract(f.scale(.12*(1-u)));
                g.frame(center, axis.reverse(), f, r*.46, r*.38, LUOXIA_WAKE, frame(u), .87*Math.sin(u*Math.PI));
            }
        } else {
            double reach = (lance ? .84 : fan ? .64 : .36)*(.58+.42*t);
            g.frame(p.from().add(f.scale(reach)), f, fan ? side : up, reach,
                    r*(p.angle()==5 ? .65 : 1.1), fan ? VOLLEY_CROWN : LANCE_RELEASE, cell, .86*(1-t));
        }
    }

    private static void wake(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, Vec3 side, Vec3 up) {
        boolean step = p.angle()==2, sweet = p.angle()==4, pierce = p.angle()==5;
        boolean fan = p.variant()==6, lance = p.variant()==7;
        double t = g.progress, r = p.radius();
        double length = p.from().distanceTo(p.to());
        if (length < .001) return;
        // Keep adjacent segments joined until the light breaks up. Never extend past contact.
        var tail = p.from().lerp(p.to(), Math.max(0, t-.42)*1.35);
        var mid = tail.lerp(p.to(), .5);
        double half = tail.distanceTo(p.to())*.5;
        int mat = fan ? VOLLEY_TRAIL : lance || pierce ? LANCE_TRAIL : LUOXIA_WAKE;
        double width = r*(step ? 3.6 : fan ? 4.3 : lance || pierce ? 2.6 : 4.1)*(1-.43*t);
        g.frame(mid, f, step ? side : up, half, width, mat, frame(t), .98-.62*t);
        g.line(tail, p.to(), step ? up : side, r*(p.angle()==3 || sweet ? .52 : .32),
                step ? GOLD : WHITE, .86*(1-t));
        if (g.reduced) return;
        double sweep = Math.sin(Math.PI*t);
        int count = sweet || pierce || lance || fan ? 2 : 1;
        for (int i=0; i<count; i++) {
            var axis = radial(side, up, (step ? Math.PI/2 : .32) + i*Math.PI + .72*t);
            var center = mid.add(axis.scale(r*(.22+sweep*(pierce ? 1.5 : .85))));
            g.frame(center, f, axis, half*(.94-.25*t), width*.68,
                    step || sweet || fan ? VOLLEY_CROWN : LANCE_RELEASE, frame(t), .64*(1-t));
        }
    }

    private static void impact(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, Vec3 side, Vec3 up) {
        boolean graze = p.angle()==1, fan = p.variant()==6, lance = p.variant()==7;
        double t = g.progress, r = graze ? .21 : p.radius()*(fan ? 1.36 : 1.23);
        var at = p.from();
        int mat = graze ? LANCE_GRAZE : fan ? VOLLEY_HIT : lance ? LANCE_HIT : LUOXIA_IMPACT;
        double size = r*(.68+.56*t);
        g.frame(at, side, up, size, size, mat, frame(t), graze ? .68 : .98);
        if (graze || g.reduced) return;
        if (t < .46) {
            double half = r*(.64-.72*t);
            g.frame(at.subtract(f.scale(half)), f, up, half, r*.58, LANCE_RELEASE, frame(t/.46), .96*(1-t/.46));
        }
        if (t > .09) {
            double ring = r*(.38+.88*Math.sqrt(t));
            g.frame(at.subtract(f.scale(r*.18*t)), radial(side, up, t), radial(up, side, -t),
                    ring, ring, fan ? VOLLEY_CHARGE : LANCE_CHARGE, frame(t), .82*(1-t*t));
        }
        for (int i=0; i<5; i++) {
            double u = Math.clamp((t-.035*i)*1.2,0,1);
            var axis = radial(side, up, i*2.513+.29);
            var drift = axis.subtract(f.scale(.26+.16*i)).normalize();
            var pos = at.add(drift.scale(r*(.26+1.09*u))).add(0,-.21*u*u,0);
            g.frame(pos, drift, axis.cross(f), r*(.34-.19*u), r*.31,
                    VOLLEY_TRAIL, frame(u), Math.sin(Math.PI*u));
        }
    }

    private static void mark(AbilityMeshBuilder g, AbilityVfxPayload p) {
        double time = clock(g, p), angle = time*Math.PI/40;
        double r = p.radius();
        // Keep the crest below the health bar. The wing tips sit outside the shoulders.
        var at = p.from().add(0, .18+.035*Math.sin(time*Math.PI/10), 0);
        for (int i=0; i<4; i++) {
            var axis = radial(X, Z, angle+i*Math.PI/2);
            var center = at.add(axis.scale(.43));
            var along = radial(axis, UP, .61);
            var across = radial(UP, axis, -.61);
            g.frame(center, along, across, r*.93, r*.72, VOLLEY_CROWN, (int)(time/2)%4, .98);
        }
        if (!g.reduced) {
            g.frame(p.from(), radial(X, Z, -angle), radial(Z, X, angle),
                    .61, .61, LANCE_CHARGE, (int)(time/2)%4, .84);
        }
    }
}
