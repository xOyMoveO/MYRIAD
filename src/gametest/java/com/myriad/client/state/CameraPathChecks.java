package com.myriad.client.state;

import net.minecraft.world.phys.Vec3;

public final class CameraPathChecks {
    private CameraPathChecks() {}

    public static void verify() {
        Vec3[] points = {new Vec3(6, 28, -20), new Vec3(5, 18, -18), new Vec3(4, 10, -5),
                new Vec3(1, 8, 6), new Vec3(-3, 3, 7), new Vec3(0, 1, 9)};
        for (int i = 1; i < points.length - 1; i++) {
            var at = MatchScene.through(i, points);
            var before = at.subtract(MatchScene.through(i - .001, points)).scale(1000);
            var after = MatchScene.through(i + .001, points).subtract(at).scale(1000);
            if (!at.equals(points[i]) || before.length() < 1 || before.distanceTo(after) > .1)
                throw new AssertionError("Discontinuous track " + i + " " + before + " " + after);
        }
    }
}
