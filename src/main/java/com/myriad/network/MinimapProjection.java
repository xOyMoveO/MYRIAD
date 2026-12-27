package com.myriad.network;

public record MinimapProjection(double originX, double originZ,
        double ux, double uz, double vx, double vz, double determinant) {
    public static MinimapProjection of(NetworkSetup.MinimapSnapshotPayload data) {
        return data == null || !data.configured() ? null
                : of(data.x1(), data.z1(), data.x2(), data.z2(), data.x3(), data.z3(), data.x4(), data.z4());
    }

    /** Same averaged edge vectors and validity limits as the arena corner calibration. */
    public static MinimapProjection of(double x1, double z1, double x2, double z2,
            double x3, double z3, double x4, double z4) {
        double ux = ((x2 - x1) + (x3 - x4)) * .5;
        double uz = ((z2 - z1) + (z3 - z4)) * .5;
        double vx = ((x4 - x1) + (x3 - x2)) * .5;
        double vz = ((z4 - z1) + (z3 - z2)) * .5;
        double determinant = ux * vz - uz * vx;
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1
                || ux * ux + uz * uz < 16 || vx * vx + vz * vz < 16) return null;
        return new MinimapProjection(x1, z1, ux, uz, vx, vz, determinant);
    }

    /** Static X/Z only. Reject instead of clamping invalid network or pointer input. */
    public double[] unproject(double u, double v) {
        if (!(u >= 0 && u <= 1 && v >= 0 && v <= 1)) return null;
        double x = originX + u * ux + v * vx;
        double z = originZ + u * uz + v * vz;
        return Double.isFinite(x) && Double.isFinite(z) ? new double[]{x, z} : null;
    }

    public double aspect() {
        return Math.hypot(ux, uz) / Math.hypot(vx, vz);
    }

    public double[] project(double x, double z) {
        double rx = x - originX, rz = z - originZ;
        return new double[] {(rx * vz - rz * vx) / determinant, (ux * rz - uz * rx) / determinant};
    }

    /** Invert the same calibrated affine projection. No terrain or hidden-unit query. */
    public net.minecraft.world.phys.Vec3 unproject(double u, double v, double eyeY) {
        double[] point = unproject(u, v);
        return point == null || !Double.isFinite(eyeY) ? null : new net.minecraft.world.phys.Vec3(point[0], eyeY, point[1]);
    }

    public double[] heading(double x, double z, float yaw, int width, int height) {
        double radians = Math.toRadians(yaw);
        double[] origin = project(x, z);
        double[] ahead = project(x - Math.sin(radians), z + Math.cos(radians));
        double dx = (ahead[0] - origin[0]) * (width - 1), dy = (ahead[1] - origin[1]) * (height - 1);
        double length = Math.hypot(dx, dy);
        return new double[] {dx / length, dy / length};
    }
}
