package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.network.NetworkSetup.FogVisibilityPayload.Brush;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Tactical brush is a fixed bed of jade blades and straw-gold seed heads, never an actor-driven effect. */
public final class TacticalBrushRenderer {
    private static final int RANGE = 80;
    private static final int VARIANTS = 12;
    private static final Clump[] CLUMPS = new Clump[VARIANTS];
    private static List<Brush> previous = List.of();
    private static List<AABB> patches = List.of();

    static {
        for (int i = 0; i < VARIANTS; i++) CLUMPS[i] = clump(i);
    }

    private TacticalBrushRenderer() {}

    public static void collectSubmits(LevelRenderContext context) {
        var zones = FogOfWarClient.view().brushes();
        if (previous != zones && !previous.equals(zones)) {
            patches = zones.stream().distinct().map(zone -> new AABB(zone.min().getX(), zone.min().getY(),
                    zone.min().getZ(), zone.max().getX() + 1., zone.min().getY() + 2., zone.max().getZ() + 1.)).toList();
        }
        previous = zones;
        if (patches.isEmpty()) return;
        var camera = context.levelState().cameraRenderState;
        var level = Minecraft.getInstance().level;
        Vec3 eye = camera.pos;
        if (eye == null || level == null) return;
        for (var patch : patches) {
            if (patch.distanceToSqr(eye) > RANGE * RANGE
                    || camera.cullFrustum != null && !camera.cullFrustum.isVisible(patch)
                    || !level.hasChunkAt(net.minecraft.core.BlockPos.containing(patch.getCenter()))) continue;
            // Only immutable geometry and this camera's position cross the extraction/submission boundary.
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.debugQuads(),
                    (pose, out) -> draw(patch, eye, out, pose));
        }
    }

    /** Local fade at eye height. A camera above the patch still sees the full silhouette. */
    public static float opacity(double cameraHeight, double distanceSquared) {
        double horizontal = Math.clamp((distanceSquared - .20) / 6.05, 0.0, 1.0);
        double vertical = Math.clamp((Math.abs(cameraHeight - 1.45) - .80) / 1.10, 0.0, 1.0);
        double t = Math.max(horizontal, vertical);
        return (float) (.035 + .91 * t * t * (3 - 2 * t));
    }

    private static void draw(AABB patch, Vec3 eye, VertexConsumer out, PoseStack.Pose pose) {
        float ground = (float) (patch.minY - eye.y);
        int cx = (int) Math.floor(eye.x), cz = (int) Math.floor(eye.z);
        int endX = Math.min((int) patch.maxX, cx + RANGE), endZ = Math.min((int) patch.maxZ, cz + RANGE);
        for (int x = Math.max((int) patch.minX, cx - RANGE); x < endX; x++) {
            for (int z = Math.max((int) patch.minZ, cz - RANGE); z < endZ; z++) {
                float dx = (float) (x + .5 - eye.x), dz = (float) (z + .5 - eye.z);
                float horizontal = dx * dx + dz * dz;
                double distance = Math.sqrt(horizontal + ground * ground);
                float strength = opacity(-ground, horizontal) * (float) Math.clamp((RANGE - distance) / 8, 0., 1.);
                if (strength < .06f) continue;
                var plant = CLUMPS[variant(x, z)];
                plant.draw(out, pose, dx, ground, dz, strength, (float) Math.clamp((34 - distance) / 10, 0., 1.));
            }
        }
    }

    /** Coprime horizontal step and staggered rows use all twelve clumps in a 5 by 3 patch. */
    public static int variant(int x, int z) {
        return Math.floorMod(x * 5 + z * 8, VARIANTS);
    }

    // Each plant fits one ground cell. Its broad outer leaves reach the cell boundary at ankle height.
    // The same radial fan and crossed seed head are visible from either lane approach.
    private static Clump clump(int variant) {
        var faces = new ArrayList<Face>();
        double twist = variant * 2.39996;
        float height = 1.46f + (variant * 3 % 7) * .032f;
        for (int i = 0; i < 5; i++) {
            double angle = twist + Math.TAU * i / 5;
            float tip = height - ((i * 7 + variant) % 5) * .095f;
            blade(faces, angle, tip, .41f, .175f, i % 2 == 0 ? 0x85d5ae : 0x57c2a2);
            blade(faces, angle + .34, .53f + .08f * (i % 3), .498f, .20f, 0x469c7b);
        }
        if (variant % 3 != 0) {
            float top = height + .25f;
            for (int i = 0; i < 2; i++) {
                double angle = twist + i * Math.PI * .5;
                float x = (float) Math.cos(angle), z = (float) Math.sin(angle);
                faces.add(new Face(new Tip(-.028f*x, .58f, -.028f*z, 0x286b56),
                        new Tip(.028f*x, .58f, .028f*z, 0x498566),
                        new Tip(.02f*x, top - .17f, .02f*z, 0xd8ba65),
                        new Tip(-.02f*x, top - .17f, -.02f*z, 0xc3ab65)));
                faces.add(new Face(new Tip(0, top - .34f, 0, 0xb48a49),
                        new Tip(.086f*x, top - .21f, .086f*z, 0xe2bc67),
                        new Tip(0, top, 0, 0xffe1a0),
                        new Tip(-.086f*x, top - .15f, -.086f*z, 0xdeb66c)));
            }
        }
        int silhouette = faces.size();
        // A second, narrower fan and pale awns soften the repeated cell edge up close.
        for (int i = 0; i < 6; i++) {
            double angle = twist + .59 + Math.TAU * i / 6;
            blade(faces, angle, height - .26f + .12f * (i % 3), .32f, .102f, 0x9cdcb1);
            if (i % 2 == 0 && variant % 3 != 0) {
                float x = (float) Math.cos(angle), z = (float) Math.sin(angle);
                faces.add(new Face(new Tip(0, height - .06f, 0, 0xa1804b),
                        new Tip(.103f*x - .035f*z, height + .065f, .103f*z + .035f*x, 0xd2b468),
                        new Tip(.154f*x, height + .155f, .154f*z, 0xffe1a0),
                        new Tip(.103f*x + .035f*z, height + .065f, .103f*z - .035f*x, 0xeecc83)));
            }
        }
        return new Clump(faces.toArray(Face[]::new), silhouette);
    }

    private static void blade(List<Face> faces, double angle, float height, float radius, float width, int tip) {
        float x = (float) Math.cos(angle), z = (float) Math.sin(angle);
        float knee = radius * .43f;
        faces.add(new Face(new Tip(.08f*x, .04f, .08f*z, 0x17483f),
                new Tip(knee*x - width*z, height*.52f, knee*z + width*x, 0x3d9d81),
                new Tip(radius*x, height, radius*z, tip),
                new Tip(knee*x + width*z, height*.39f, knee*z - width*x, 0x227560)));
    }

    private record Clump(Face[] faces, int silhouette) {
        void draw(VertexConsumer out, PoseStack.Pose pose, float x, float y, float z, float opacity, float detail) {
            int main = Math.round(255 * opacity) << 24, fine = Math.round(255 * opacity * detail) << 24;
            for (int i = 0; i < (fine == 0 ? silhouette : faces.length); i++) {
                Face f = faces[i];
                int alpha = i < silhouette ? main : fine;
                f.a.draw(out, pose, x, y, z, alpha);
                f.b.draw(out, pose, x, y, z, alpha);
                f.c.draw(out, pose, x, y, z, alpha);
                f.d.draw(out, pose, x, y, z, alpha);
            }
        }
    }

    private record Face(Tip a, Tip b, Tip c, Tip d) {}

    private record Tip(float x, float y, float z, int color) {
        void draw(VertexConsumer out, PoseStack.Pose pose, float dx, float dy, float dz, int alpha) {
            out.addVertex(pose, x + dx, y + dy, z + dz).setColor(alpha | color);
        }
    }
}
