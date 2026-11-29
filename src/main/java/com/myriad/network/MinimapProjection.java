package com.myriad.network;

public record MinimapProjection(double originX, double originZ,
        double ux, double uz, double vx, double vz, double determinant) {
    public static MinimapProjection of(NetworkSetup.MinimapSnapshotPayload data) {
        double ux = ((data.x2() - data.x1()) + (data.x3() - data.x4())) * .5;
        double uz = ((data.z2() - data.z1()) + (data.z3() - data.z4())) * .5;
        double vx = ((data.x4() - data.x1()) + (data.x3() - data.x2())) * .5;
        double vz = ((data.z4() - data.z1()) + (data.z3() - data.z2())) * .5;
        double determinant = ux * vz - uz * vx;
        return Math.abs(determinant) < .001 ? null :
                new MinimapProjection(data.x1(), data.z1(), ux, uz, vx, vz, determinant);
    }

    public double aspect() {
        return Math.hypot(ux, uz) / Math.hypot(vx, vz);
    }

    public double[] project(double x, double z) {
        double rx = x - originX, rz = z - originZ;
        return new double[] {(rx * vz - rz * vx) / determinant, (ux * rz - uz * rx) / determinant};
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
