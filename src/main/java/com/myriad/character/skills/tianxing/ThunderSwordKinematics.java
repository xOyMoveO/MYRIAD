package com.myriad.character.skills.tianxing;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Common camera-space keyframes for authoritative cues and the first-person blade. */
public final class ThunderSwordKinematics {
    private ThunderSwordKinematics() {}
    private static final float DEG = (float)(Math.PI / 180);
    public static final float VIEW_SCALE = .74f, BLADE_SCALE = 1.35f, TIP = 1.40625f;
    public static final double ARC_SETTLE = .30, SLASH_SETTLE = .32;
    public static final Pose LOW = new Pose(.58,-.56,-1.14,-10,-10,48);
    public static final Pose LEFT_GUARD = new Pose(-.34,.01,-1.48,-10,-8,110);
    public record Pose(double x,double y,double z,double pitch,double yaw,double roll) {
        public Pose blend(Pose b,double t) {
            return new Pose(mix(x,b.x,t),mix(y,b.y,t),mix(z,b.z,t),
                    mix(pitch,b.pitch,t),mix(yaw,b.yaw,t),mix(roll,b.roll,t));
        }
    }
    public static final Pose IDLE=new Pose(.48,-.475,-1.08,-18,-6,56);

    public static Matrix4f wrist(Pose p, float equip, boolean left) {
        float side = left ? -1 : 1;
        float e = Float.isFinite(equip) ? Math.clamp(equip, 0, 1) : 0;
        return new Matrix4f().translation(side*(float)p.x(), (float)p.y()-.48f*e, (float)p.z())
                .rotateX((float)p.pitch()*DEG).rotateY(side*(float)p.yaw()*DEG)
                .rotateZ(side*(float)p.roll()*DEG).scale(VIEW_SCALE);
    }

    // Axial twist leaves the tip fixed. Ground starts at idle, before the blade flips.
    public static Vector3f tip(Pose target, double progress, boolean left) {
        double u = Math.clamp(progress, 0, 1);
        Pose pose = IDLE.blend(target, u*u*(3-2*u));
        return wrist(pose, 0, left).rotateZ((left ? 65 : -65)*DEG)
                .transformPosition(new Vector3f(0, TIP*BLADE_SCALE, 0));
    }

    private static double mix(double a,double b,double t){return a+(b-a)*t;}
}
