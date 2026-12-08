package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.platform.HandRenderContext;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** A short full-bright accent at the rendered weapon attachment, in the same camera space. */
public final class WeaponCastLight {
    private WeaponCastLight() {}

    public static void submit(HandRenderContext event, Matrix4f model, Vector3f attachment, Vector3f direction,
                       double age, double lifetime, double length, double width, int color) {
        if (age < 0 || age >= lifetime) return;
        Vec3 at = toVec(model.transformPosition(attachment, new Vector3f()));
        if (at.z > -.08) return;
        Vec3 tangent = toVec(model.transformDirection(direction, new Vector3f())).normalize();
        Vec3 across = tangent.cross(new Vec3(0, 0, 1));
        if (across.lengthSqr() < 1e-6) across = new Vec3(1, 0, 0);
        across = across.normalize().scale(width);
        Vec3 tip = at.add(tangent.scale(length * (.6 + age / lifetime)));
        Vec3 tail = at.subtract(tangent.scale(length * .3));
        float alpha = (float)(Math.min(1, .35 + age * 2) * (1 - age / lifetime));
        var glow = new Quad(tail, at.subtract(across), tip, at.add(across), color, .85f * alpha, 0, false);
        var core = new Quad(tail.lerp(at,.4), at.subtract(across.scale(.38)), tip,
                at.add(across.scale(.38)), 0xF9FFF5, alpha, 0, false);
        AttackTrailRenderer.submit(event, List.of(glow, reverse(glow), core, reverse(core)));
    }

    private static Quad reverse(Quad q) {
        return new Quad(q.d(), q.c(), q.b(), q.a(), q.color(), q.alpha(), q.material(), true);
    }

    private static Vec3 toVec(Vector3f v) { return new Vec3(v.x, v.y, v.z); }
}
