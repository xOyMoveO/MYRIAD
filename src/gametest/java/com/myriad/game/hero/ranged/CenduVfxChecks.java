package com.myriad.game.hero.ranged;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.cendu.CenduGeometry;
import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

public final class CenduVfxChecks {
    public static void run(GameTestHelper h) {
        var facing = new Vec3(0, 0, 1);
        var thrust = recipe(2, BEAM, facing.scale(3.8), .16f, 0, 7);
        var vertical = recipe(2, BEAM, new Vec3(0, -4, 0), .16f, 0, 7);
        var tip = recipe(2, BURST, facing, .54f, CenduVfx.TIP, 10);
        var shaft = recipe(2, BURST, facing, .34f, 0, 7);
        var basic = recipe(2, BURST, facing, .28f, CenduVfx.BASIC, 6);
        var wake = recipe(3, TRAIL, facing.scale(-.7), .18f, 0, 7);
        var dash = recipe(7, TRAIL, facing.scale(.75), .18f, 0, 7);
        var guard = recipe(4, BEAM, facing.scale(2), .55f, CenduVfx.BRACED, 3);
        var outer = recipe(6, ARC, facing, 5.2f, 110, 3);
        var inner = recipe(6, ARC, facing, 3.6f, 110, 3);
        var sweep = recipe(6, ARC, facing, 5.2f, 110, 10);
        var locked = recipe(7, BEAM, facing.scale(10.4), .18f, CenduVfx.LOCKED, 3);
        var finish = recipe(7, BEAM, facing.scale(4.4), .24f, 0, 7);
        var shield = recipe(1, SHIELD, new Vec3(0, 1.7, 0), .6f, 0, 12);
        var refund = recipe(0, SEAL, facing, .8f, 0, 9);
        var charge = recipe(6, CHARGE, facing, .36f, 0, 8);
        h.assertTrue(materials(thrust).containsAll(Set.of(CENDU_EDGE, CENDU_WAKE, CENDU_FLAKES, CENDU_GLOW_LINE, CENDU_GLOW_BURST))
                        && build(thrust, 2, false).stream().flatMap(CenduVfxChecks::points).allMatch(v -> v.z <= 3.800001),
                "Layers follow the clipped path of a thrust");
        h.assertTrue(materials(tip).containsAll(Set.of(CENDU_IMPACT, CENDU_RIM, CENDU_FLAKES, CENDU_GLOW_BURST, CENDU_GLOW_RIM))
                        && !materials(shaft).contains(CENDU_GLOW_RIM) && !materials(basic).contains(CENDU_GLOW_RIM)
                        && glowAlpha(tip, CENDU_GLOW_BURST, 1) > glowAlpha(tip, CENDU_GLOW_BURST, 5)
                        && glowAlpha(tip, CENDU_GLOW_RIM, 1) < glowAlpha(tip, CENDU_GLOW_RIM, 5),
                "The spear-tip impact adds a visible ripple at contact");
        h.assertTrue(!materials(wake).contains(CENDU_EDGE) && materials(dash).contains(CENDU_EDGE),
                "The forward burst has a brighter core than the retreat");
        var trailSpine = build(dash, 5, true).stream().filter(q -> q.material() == 0)
                .flatMap(CenduVfxChecks::points).map(v -> v.z).toList();
        h.assertTrue(trailSpine.contains(0.0) && trailSpine.contains(.75),
                "Older movement segments keep both endpoints joined by their low-detail wake");
        h.assertTrue(CenduGeometry.replaces(outer, outer) && CenduGeometry.replaces(guard, guard)
                        && !CenduGeometry.replaces(outer, inner) && !CenduGeometry.replaces(locked, finish),
                "Renewed outlines replace their predecessor while distinct boundaries and release effects coexist");
        var shieldRefresh = recipe(1, SHIELD, shield.to(), .65f, 0, 8);
        h.assertTrue(CenduGeometry.replaces(shieldRefresh, shield), "Shield refreshes do not stack coplanar rings");
        h.assertTrue(materials(sweep).containsAll(Set.of(CENDU_SWEEP, CENDU_WAKE, CENDU_FLAKES, CENDU_GLOW_LINE))
                        && build(sweep, 3, false).stream().flatMap(CenduVfxChecks::points).anyMatch(v -> v.y > .50),
                "The released sweep has a raised edge and an independent low wake");
        h.assertTrue(build(sweep, 3, true).stream().anyMatch(q -> q.material() == CENDU_GLOW_LINE)
                        && materials(outer).stream().noneMatch(m -> m >= CENDU_GLOW_LINE),
                "Low detail keeps sweep emission and the early warning stays readable as an outline");
        for (var p : List.of(thrust, vertical, tip, shaft, basic, wake, dash, guard, outer, inner, sweep, locked,
                finish, shield, refund, charge)) {
            float age = p.life() / 2f;
            var full = build(p, age, false);
            var reduced = build(p, age, true);
            h.assertTrue(!reduced.isEmpty() && reduced.size() <= full.size() && full.size() <= CenduGeometry.BUDGET,
                    "Every Cendu cue retains its core in low detail and fits the mesh budget");
            h.assertTrue(full.stream().flatMap(CenduVfxChecks::points).allMatch(v ->
                            Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z))
                            && build(p, p.life(), false).isEmpty(),
                    "Cendu meshes stay finite and disappear at the end of their lifetime");
        }
        h.assertTrue(build(recipe(7, FLIGHT, facing, .18f, 0, 7), 1, false).isEmpty(),
                "Cendu's melee effects never render a projectile");
    }

    private static AbilityVfxPayload recipe(int variant, int kind, Vec3 to, float radius, int angle, int life) {
        return new AbilityVfxPayload(1, -1, CenduVfx.THEME, variant, kind, Vec3.ZERO, to, radius, angle, life, 10, false);
    }

    private static Set<Integer> materials(AbilityVfxPayload p) {
        return build(p, 2, false).stream().map(Quad::material).collect(Collectors.toSet());
    }

    private static double glowAlpha(AbilityVfxPayload p, int material, float age) {
        return build(p, age, false).stream().filter(q -> q.material() == material).mapToDouble(Quad::alpha).max().orElseThrow();
    }

    private static Stream<Vec3> points(Quad q) {
        return Stream.of(q.a(), q.b(), q.c(), q.d());
    }
}
