package com.myriad.character.skills.keheng;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.skills.keheng.KehengVfx.*;

/** A single short lunge per confirmed cut. No client timer schedules another attack. */
final class KehengPhantom {
    private KehengPhantom() {}

    static void draw(AbilityMeshBuilder g, AbilityVfxPayload p) {
        boolean echo = p.angle() >= ECHO_CUT;
        int hit = (int) p.angle() - (echo ? ECHO_CUT : CUT);
        boolean pierce = hit == 5;
        var origin = p.from();
        var target = p.to();
        var forward = direction(Vec3.ZERO, target.subtract(origin).multiply(1, 0, 1));
        var side = side(forward);
        double t = Math.min(1, g.age / (pierce ? 3.5 : 1.65));
        double drive = 1 - (1 - t) * (1 - t);
        double swing = pierce ? 0 : (hit % 2 == 0 ? 1 : -1) * (1 - 2 * drive);
        var stop = target.subtract(forward.scale(1.32)).add(0, .12, 0);
        var chest = pierce ? origin.lerp(target.add(forward.scale(1.85)), t)
                : origin.lerp(stop, drive).add(side.scale(.26 * swing)).add(0, .18 * Math.sin(t * Math.PI), 0);
        double opacity = (echo ? .27 : .48) * (1 - Math.pow(g.progress, 3));
        int color = echo ? 0xAB96ED : TEAL;
        int trim = echo ? 0xD6CFFF : GOLD;
        int shade = echo ? 0x625185 : 0x116A77;

        var hips = chest.subtract(forward.scale(.24)).add(0, -.32, 0);
        var neck = chest.add(forward.scale(.12)).add(0, .24, 0);
        g.rod(hips, neck, .21, color, shade, shade, opacity);
        g.rod(neck.add(0, .035, 0), neck.add(0, .44, 0).add(forward.scale(.09)),
                .22, color, shade, shade, opacity);
        var brow = neck.add(0, .29, 0).add(forward.scale(.06));
        g.rod(brow, brow.add(0, .05, 0), .23, WHITE, trim, trim, opacity);
        if (!g.reduced) {
            var pennant = brow.subtract(forward.scale(.89)).add(side.scale(.19 * swing)).add(0, -.14, 0);
            g.quad(brow, pennant, pennant.add(0, .085, 0), brow.add(0, .16, 0),
                    trim, opacity, KEHENG_HD_STREAM);
        }
        g.plane(chest.subtract(forward.scale(.25)), side, UP, .51, .51, KEHENG_HD_ARC, trim, opacity);
        for (int sign : new int[]{-1, 1}) {
            boolean lead = sign > 0;
            var hip = hips.add(side.scale(sign * .13));
            var knee = hip.add(forward.scale(lead ? .29 : -.32)).add(0, lead ? -.32 : -.26, 0);
            var toe = knee.subtract(forward.scale(lead ? .18 : .41)).add(0, lead ? -.37 : -.12, 0);
            g.rod(hip, knee, .12, color, shade, shade, opacity);
            g.rod(knee, toe, .085, color, shade, trim, opacity);
            var shoulder = neck.add(side.scale(sign * .255)).add(0, -.11, 0);
            var elbow = shoulder.add(forward.scale(lead ? .32 : -.34))
                    .add(side.scale(sign * .11)).add(0, lead ? -.14 : -.18, 0);
            var hand = elbow.add(forward.scale(lead ? .34 : -.24))
                    .add(side.scale(lead ? -.19 + .15 * swing : -.06)).add(0, lead ? .01 : .24, 0);
            g.rod(shoulder, elbow, .096, color, shade, shade, opacity);
            g.rod(elbow, hand, .08, WHITE, color, trim, opacity);
            if (lead) {
                var blade = forward.add(side.scale(.68 * swing - .14)).add(0, .56 * swing - .08, 0).normalize();
                var tip = hand.add(blade.scale(1.42));
                g.rod(hand, tip, .027, WHITE, WHITE, trim, opacity + .16);
                g.plane(hand, side, UP, .18, .18, KEHENG_HD_RING, WHITE, opacity);
                g.plane(hand.lerp(tip,.5), blade, UP, .75, .16, KEHENG_HD_STREAM, WHITE, opacity);
            }
            if (!g.reduced) {
                var hem = hip.subtract(forward.scale(.89 + .17 * drive))
                        .add(side.scale(sign * .23)).add(0, -.13 + sign * .12 * swing, 0);
                g.quad(hip.add(0,.21,0), hem.add(0,.17,0), hem, hip.add(0,-.17,0),
                        color, opacity, KEHENG_HD_STREAM);
            }
        }
        var tail = pierce ? origin : chest.lerp(origin, .84);
        if (tail.distanceToSqr(chest) > .01) {
            var mid = tail.lerp(chest,.5);
            double reach = chest.distanceTo(tail) * .5;
            var axis = direction(tail, chest);
            // The initial sidestep can be perpendicular to the attack. Frame the wake on its own axis.
            var across = side(axis);
            g.plane(mid, axis, across.cross(axis), reach, .32, KEHENG_HD_STREAM, WHITE, opacity);
            g.plane(mid, axis, across, reach, .25, KEHENG_HD_STREAM, trim, opacity);
            if (pierce) g.line(tail, chest, UP, .072, WHITE, opacity);
        }
    }
}
