package com.myriad.client.firstperson.hand;

/**
 * Pure-math third-person gesture & talisman-face orientation keyframes for Xuanzhen Mo Chen.
 * Kept free of client-only Minecraft classes so server-side GameTests can verify pose bounds.
 */
public final class InkHeldPose {
    public enum Cue { IDLE, BASIC, AIM, WINDUP, BIND, GATE, VOLLEY, ARRAY, LOCK }

    public record RigPose(
            float bodyY, float mainX, float mainY, float mainZ,
            float offX, float offY, float offZ,
            float flagPitch, float flagYaw, float flagRoll) {
        public RigPose mix(RigPose o, float t) {
            float c = Math.clamp(t, 0f, 1f);
            return new RigPose(
                    lerp(bodyY, o.bodyY, c),
                    lerp(mainX, o.mainX, c), lerp(mainY, o.mainY, c), lerp(mainZ, o.mainZ, c),
                    lerp(offX, o.offX, c), lerp(offY, o.offY, c), lerp(offZ, o.offZ, c),
                    lerp(flagPitch, o.flagPitch, c), lerp(flagYaw, o.flagYaw, c), lerp(flagRoll, o.flagRoll, c));
        }
        private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    }

    public static final RigPose IDLE = new RigPose(
            0.05f, -0.34f, 0.08f, 0.08f,
            -0.14f, -0.10f, -0.06f,
            0.08f, 0.00f, 0.04f);

    private static final RigPose BASIC_LIFT = new RigPose(
            0.14f, -1.02f, 0.22f, 0.16f,
            -0.68f, 0.18f, -0.12f,
            -0.24f, -0.12f, 0.12f);
    private static final RigPose BASIC_SEND = new RigPose(
            -0.16f, -1.26f, -0.18f, 0.06f,
            -1.08f, 0.34f, -0.08f,
            0.64f, 0.10f, -0.08f);
    private static final RigPose BASIC_SEND_ALT = new RigPose(
            -0.20f, -1.16f, -0.32f, 0.18f,
            -0.96f, 0.42f, -0.16f,
            0.56f, -0.22f, 0.18f);

    private static final RigPose AIM_HOLD = new RigPose(
            0.08f, -0.92f, 0.10f, 0.12f,
            -1.02f, 0.24f, -0.10f,
            0.30f, 0.04f, 0.06f);
    private static final RigPose WINDUP_GATHER = new RigPose(
            0.00f, -1.18f, -0.24f, -0.12f,
            -1.18f, 0.28f, 0.14f,
            -0.32f, 0.00f, 0.18f);

    private static final RigPose BIND_CAST = new RigPose(
            -0.22f, -1.42f, -0.14f, 0.04f,
            -1.26f, 0.26f, -0.06f,
            0.78f, 0.06f, -0.06f);
    private static final RigPose GATE_CAST = new RigPose(
            0.12f, -1.24f, 0.36f, 0.32f,
            -1.22f, -0.34f, -0.30f,
            0.44f, 0.18f, 0.24f);
    private static final RigPose VOLLEY_CAST = new RigPose(
            -0.18f, -1.34f, -0.20f, 0.10f,
            -1.16f, 0.38f, -0.10f,
            0.70f, -0.10f, 0.12f);
    private static final RigPose ARRAY_OPEN = new RigPose(
            0.00f, -1.38f, 0.56f, 0.48f,
            -1.36f, -0.56f, -0.46f,
            0.52f, 0.20f, 0.26f);
    private static final RigPose LOCK_PRESS = new RigPose(
            -0.10f, -0.82f, -0.16f, 0.08f,
            -0.88f, 0.32f, -0.12f,
            0.86f, 0.00f, -0.14f);

    private InkHeldPose() {}

    public static RigPose evaluate(Cue cue, double age, double duration, int basicStep, boolean reduced) {
        if (cue == null || cue == Cue.IDLE || age < 0 || age >= duration) return IDLE;
        float t = (float) (age / Math.max(1e-4, duration));
        RigPose pose = switch (cue) {
            case BASIC -> {
                RigPose send = basicStep == 1 ? BASIC_SEND_ALT : BASIC_SEND;
                if (t < 0.24f) yield IDLE.mix(BASIC_LIFT, smooth(t / 0.24f));
                if (t < 0.56f) yield BASIC_LIFT.mix(send, smooth((t - 0.24f) / 0.32f));
                yield send.mix(IDLE, smooth((t - 0.56f) / 0.44f));
            }
            case AIM -> IDLE.mix(AIM_HOLD, smooth(Math.min(1f, (float) (age / 2.5))));
            case WINDUP -> IDLE.mix(WINDUP_GATHER, smooth(Math.min(1f, (float) (age / 4.0))));
            case BIND -> burstPose(BIND_CAST, t);
            case GATE -> burstPose(GATE_CAST, t);
            case VOLLEY -> burstPose(VOLLEY_CAST, t);
            case ARRAY -> burstPose(ARRAY_OPEN, t);
            case LOCK -> burstPose(LOCK_PRESS, t);
            case IDLE -> IDLE;
        };
        return reduced ? IDLE.mix(pose, 0.55f) : pose;
    }

    private static RigPose burstPose(RigPose peak, float t) {
        if (t < 0.28f) return IDLE.mix(peak, smooth(t / 0.28f));
        if (t < 0.62f) return peak;
        return peak.mix(IDLE, smooth((t - 0.62f) / 0.38f));
    }

    private static float smooth(float t) {
        float c = Math.clamp(t, 0f, 1f);
        return c * c * (3f - 2f * c);
    }
}
