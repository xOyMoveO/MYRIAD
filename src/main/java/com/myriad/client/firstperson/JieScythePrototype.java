package com.myriad.client.firstperson;

import com.myriad.network.payload.WeaponPosePayload.Move;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure camera-space first-person kinematics for Jie's crescent scythe ({@code queyue}).
 * <p>
 * Camera coordinates: {@code +X} right, {@code +Y} up, {@code -Z} forward.
 * All poses are authored for a right main hand with model {@code +Y} along the shaft and
 * model {@code -X} toward the curved crescent blade edge. Left-hand output mirrors across the
 * sagittal plane with {@code det = +1} and {@code rotateY(PI)} so the asymmetric {@code -X}
 * blade edge stays correctly oriented without winding inversion.
 */
public final class JieScythePrototype {
    public enum Action {
        BASIC_1,       // Right-high -> left-low sweeping crescent reap
        BASIC_2,       // Left-low -> right-high reverse upward moon cut
        BASIC_3,       // High right poise -> heavy steep diagonal cleave (framed safely on screen)
        EMPOWERED,     // Rift-return wide horizontal dimensional cleave
        HOOK_THROW,    // Q1: windback -> long forward thrust-throw -> crisp inward hook yank
        BACKSTAB,      // Q2: tight assassin reverse rising cut after shadow blink
        RIFT_ENTER,    // W1: vertical guard slice opening the spatial seam
        RIFT_RETURN,   // W2: sweeping unfold emerge into empowered stance
        HUNT_PROBE,    // E1-1: agile low forward probe slash
        HUNT_DASH,     // E1-2: flat aerodynamic side-sweep during rift step
        HUNT_REAP,     // E1-3: wide 180-deg execution circle reap
        BARRIER_OPEN,  // E2 cast: erect scythe guard brace opening spatial barrier
        BARRIER_BURST, // E2 activate: horizontal space-rend sweep
        WAVE_1,        // E2 ranged wave 1: extended sweeping right-to-left wave cast
        WAVE_2,        // E2 ranged wave 2: extended backhand left-to-right wave cast
        WAVE_3,        // E2 ranged wave 3: heavy crossed overhead wave cast
        DUEL_OPEN,     // R1: high ceremonial scythe raise opening Solitary Sky
        DUEL_SETTLE,   // R1 open: firm downward boundary plant
        FOLD_READY,    // R2 warn: deep low-right coiled tension hold
        FOLD_SLASH,    // R2 collapse: sustained tension draw (0..12t) -> explosive centerline cleave (12..17t) -> settle
        INSPECT        // Armless "碎月聆音" inspect showcasing floating shards & moon resonance
    }

    public record Pose(Vector3f grip, Quaternionf rotation) {
        Pose toward(Pose other, double amount) {
            float t = (float) Math.clamp(amount, 0.0, 1.0);
            var blend = new Quaternionf(rotation).slerp(other.rotation, t);
            // Explicitly interpolate the long scythe shaft axis so low recoveries never
            // roll the curved blade across the crosshair.
            var axis = rotation.transformPositiveY(new Vector3f())
                    .lerp(other.rotation.transformPositiveY(new Vector3f()), t);
            if (axis.lengthSquared() < 1e-6f) axis.set(0f, 1f, 0f);
            axis.normalize();
            var blendAxis = blend.transformPositiveY(new Vector3f());
            var adjust = new Quaternionf().rotationTo(blendAxis, axis);
            return new Pose(new Vector3f(grip).lerp(other.grip, t), adjust.mul(blend).normalize());
        }

        Pose copy() {
            return new Pose(new Vector3f(grip), new Quaternionf(rotation));
        }
    }

    /** Shard float & separation state driven alongside the main shaft pose. */
    public record ShardState(float radialSpread, float liftY, float tiltZ, float glowBoost) {
        public static final ShardState ZERO = new ShardState(0f, 0f, 0f, 0f);
    }

    /** Authoritative single-frame readout shared by shaft, shards, blade ribbon, and camera hooks. */
    public record Frame(
            Matrix4f itemMatrix,
            Action action,
            boolean active,
            boolean inspecting,
            boolean trailActive,
            float trailIntensity,
            boolean heavyTrail,
            float microWeight,
            ShardState shards) {}

    public static final float SCALE = 0.44f;
    // Exact queyue.json model coordinates under ItemDisplayContext.NONE ((px - 8) / 16):
    public static final float MAIN_GRIP_Y = (9.8f - 8.0f) / 16.0f;      // +0.1125
    public static final float POMMEL_Y = (-16.0f - 8.0f) / 16.0f;       // -1.50
    public static final float HEAD_Y = (24.5f - 8.0f) / 16.0f;          // +1.03125
    public static final float CREST_Y = (31.55f - 8.0f) / 16.0f;        // +1.471875
    public static final Vector3f BLADE_ROOT = v(-0.22f, 1.24f, 0f);
    public static final Vector3f BLADE_MID = v(-0.98f, 1.18f, 0f);
    public static final Vector3f BLADE_TIP = v(-1.45f, 0.55f, 0f);
    public static final Vector3f BLADE_INNER_MID = v(-0.74f, 0.98f, 0f);
    public static final Vector3f BLADE_INNER_TIP = v(-1.10f, 0.60f, 0f);
    public static final Vector3f SHARDS_PIVOT = v(-0.42f, 1.18f, 0f);

    public static final double INSPECT_DURATION = 68.0;
    private static final double INSPECT_CANCEL_SPAN = 3.5;
    private static final Vector3f SHOULDER = v(0.68f, -0.92f, -0.22f);
    private static final Vector3f FORWARD = v(0f, 0f, -1f);

    // -------------------------------------------------------------------------
    // Canonical right-hand authored poses (camera space: +X right, +Y up, -Z forward)
    // -------------------------------------------------------------------------
    // 3/4 lower-right assassin poise: crescent curve framed clearly below/right of crosshair, center sightline open.
    public static final Pose REST = guard(
            v(0.56f, -0.52f, -0.98f),
            v(-0.16f, 0.87f, -0.46f),
            v(-0.58f, -0.14f, -0.80f));

    // Sprint low-drag poise: shaft tucked backward & downward on the right flank.
    public static final Pose SPRINT = guard(
            v(0.66f, -0.68f, -0.94f),
            v(0.26f, 0.50f, -0.83f),
            v(-0.70f, -0.28f, -0.66f));

    // Empowered / Hengguan primed guard: blade leaned slightly forward with keen readiness.
    public static final Pose PRIMED_REST = guard(
            v(0.52f, -0.50f, -1.04f),
            v(-0.22f, 0.82f, -0.53f),
            v(-0.64f, -0.16f, -0.75f));

    // Low-arc recovery & combo guard waypoints keeping the crosshair strictly unobstructed.
    private static final Pose LEFT_GUARD = guard(
            v(-0.50f, -0.66f, -1.34f),
            v(-0.72f, 0.24f, -0.65f),
            v(-0.22f, -0.92f, 0.32f));
    private static final Pose RIGHT_GUARD = guard(
            v(0.54f, -0.50f, -1.22f),
            v(0.76f, 0.14f, -0.63f),
            v(-0.26f, -0.86f, -0.44f));
    private static final Pose LOW_CENTRE = guard(
            v(-0.04f, -0.84f, -1.32f),
            v(0.14f, -0.06f, -0.99f),
            v(-0.12f, -0.96f, 0.25f));
    private static final Pose LOW_RIGHT = guard(
            v(0.60f, -0.72f, -1.16f),
            v(0.36f, 0.36f, -0.86f),
            v(-0.42f, -0.66f, -0.62f));

    // Shoulder-pivot sweep descriptor (same orthogonal cutting-plane math as TianxingSwordPrototype).
    private record Sweep(
            float slopeDeg, float depthDeg, float fromDeg, float toDeg,
            Vector3f initial, Vector3f control, Vector3f finish,
            double windup, double sweep, double guardTicks, double recover,
            double split, double overshootAmp, double contactStart, double contactEnd,
            Pose holdGuard, boolean lowArcReturn, boolean heavy) {

        Pose at(double phase) {
            float t = (float) Math.clamp(phase, 0.0, 1.0);
            double slope = Math.toRadians(slopeDeg);
            double depth = Math.toRadians(depthDeg);
            var across = v((float) Math.cos(slope), (float) Math.sin(slope), 0f);
            var up = v(-across.y, across.x, 0f).mul((float) Math.cos(depth)).fma((float) Math.sin(depth), FORWARD);
            float theta = (float) Math.toRadians(fromDeg + (toDeg - fromDeg) * t);
            var shaft = new Vector3f(up).mul((float) Math.cos(theta)).fma((float) Math.sin(theta), across);
            var tangent = new Vector3f(across).mul((float) Math.cos(theta)).fma(-(float) Math.sin(theta), up)
                    .mul(Math.signum(toDeg - fromDeg));
            float a = (1f - t) * (1f - t), b = 2f * t * (1f - t), c = t * t;
            var r0 = new Vector3f(initial).sub(SHOULDER);
            var r1 = new Vector3f(control).sub(SHOULDER);
            var r2 = new Vector3f(finish).sub(SHOULDER);
            float radius = a * r0.length() + b * r1.length() + c * r2.length();
            var grip = r0.normalize().mul(a).fma(b, r1.normalize()).fma(c, r2.normalize())
                    .normalize(radius).add(SHOULDER);
            return new Pose(grip, orientation(shaft, tangent));
        }
    }

    private static final Sweep SWEEP_BASIC_1 = new Sweep(
            24f, 60f, 60f, -66f,
            v(0.56f, -0.44f, -1.10f), v(0.08f, -0.50f, -1.52f), v(-0.48f, -0.68f, -1.36f),
            2.1, 4.4, 5.5, 9.0, 0.56, 0.036, 0.25, 0.85, LEFT_GUARD, true, false);

    private static final Sweep SWEEP_BASIC_2 = new Sweep(
            -26f, 54f, -64f, 62f,
            v(-0.54f, -0.72f, -1.34f), v(0.04f, -0.44f, -1.50f), v(0.56f, -0.46f, -1.24f),
            1.8, 4.3, 5.5, 8.5, 0.54, 0.036, 0.22, 0.84, RIGHT_GUARD, false, false);

    // Basic 3: high-right poised raise -> steep diagonal reaping cleave (kept safely inside screen bounds!).
    private static final Sweep SWEEP_BASIC_3 = new Sweep(
            62f, 48f, 58f, -68f,
            v(0.46f, -0.26f, -1.16f), v(0.10f, -0.50f, -1.56f), v(-0.34f, -0.82f, -1.36f),
            2.8, 4.8, 6.0, 10.0, 0.62, 0.056, 0.30, 0.88, LOW_CENTRE, true, true);

    // Empowered Rift-Return horizontal crescent cleave: broadest, sharpest dimensional sweep.
    private static final Sweep SWEEP_EMPOWERED = new Sweep(
            8f, 68f, 74f, -76f,
            v(0.66f, -0.46f, -1.08f), v(0.02f, -0.46f, -1.64f), v(-0.60f, -0.64f, -1.38f),
            2.3, 4.5, 6.2, 10.0, 0.58, 0.062, 0.22, 0.86, LEFT_GUARD, true, true);

    // Q2 Backstab: ultra-tight lightning upward reverse riposte.
    private static final Sweep SWEEP_BACKSTAB = new Sweep(
            -38f, 48f, -72f, 58f,
            v(-0.56f, -0.74f, -1.24f), v(-0.02f, -0.40f, -1.58f), v(0.50f, -0.34f, -1.26f),
            1.2, 3.6, 5.0, 8.0, 0.50, 0.052, 0.16, 0.82, RIGHT_GUARD, false, true);

    // E1-1 Moon Hunt probe: swift low forward horizontal flick.
    private static final Sweep SWEEP_HUNT_PROBE = new Sweep(
            14f, 68f, 52f, -54f,
            v(0.54f, -0.58f, -1.06f), v(0.10f, -0.56f, -1.56f), v(-0.40f, -0.68f, -1.36f),
            1.6, 3.4, 4.2, 7.5, 0.52, 0.032, 0.20, 0.82, LEFT_GUARD, true, false);

    // E1-2 Moon Hunt dash: flat streamlined pass-through reverse swipe.
    private static final Sweep SWEEP_HUNT_DASH = new Sweep(
            -12f, 70f, -66f, 60f,
            v(-0.52f, -0.66f, -1.28f), v(0.06f, -0.52f, -1.60f), v(0.60f, -0.54f, -1.22f),
            1.2, 3.6, 4.5, 7.5, 0.48, 0.040, 0.18, 0.82, RIGHT_GUARD, false, false);

    // E1-3 Moon Hunt execution reap: massive 180-deg circular sweep.
    private static final Sweep SWEEP_HUNT_REAP = new Sweep(
            4f, 72f, 80f, -82f,
            v(0.68f, -0.44f, -1.06f), v(0.00f, -0.46f, -1.68f), v(-0.62f, -0.64f, -1.36f),
            3.2, 4.6, 6.8, 10.5, 0.62, 0.068, 0.24, 0.88, LEFT_GUARD, true, true);

    // E2 Barrier burst: space-rending horizontal sweep releasing barrier waves.
    private static final Sweep SWEEP_BARRIER_BURST = new Sweep(
            -8f, 66f, -68f, 68f,
            v(-0.46f, -0.58f, -1.26f), v(0.04f, -0.44f, -1.62f), v(0.62f, -0.46f, -1.18f),
            1.8, 4.2, 5.2, 8.5, 0.54, 0.048, 0.20, 0.84, RIGHT_GUARD, false, true);

    // E2 Ranged Waves 1 / 2 / 3 (extended wrist-flick wave casts matching 158 / 202 / 330 deg angles).
    private static final Sweep SWEEP_WAVE_1 = new Sweep(
            20f, 66f, 66f, -64f,
            v(0.60f, -0.44f, -1.16f), v(0.06f, -0.44f, -1.66f), v(-0.52f, -0.62f, -1.42f),
            1.8, 4.2, 5.2, 8.5, 0.54, 0.042, 0.20, 0.85, LEFT_GUARD, true, false);

    private static final Sweep SWEEP_WAVE_2 = new Sweep(
            -22f, 64f, -66f, 66f,
            v(-0.56f, -0.66f, -1.38f), v(0.04f, -0.42f, -1.64f), v(0.60f, -0.44f, -1.26f),
            1.7, 4.2, 5.2, 8.5, 0.54, 0.042, 0.20, 0.85, RIGHT_GUARD, false, false);

    private static final Sweep SWEEP_WAVE_3 = new Sweep(
            54f, 54f, 64f, -68f,
            v(0.52f, -0.28f, -1.18f), v(0.06f, -0.46f, -1.66f), v(-0.42f, -0.78f, -1.40f),
            2.4, 4.6, 5.8, 9.5, 0.60, 0.058, 0.24, 0.88, LOW_CENTRE, true, true);

    // Keyframe sequence poses for non-sweep actions (Q1 hook, W rift, E2 open, R1 dome, R2 fold, Inspect).
    private record Key(double u, Pose pose) {}

    // Q1 Moon Hook: draw back -> extended forward hurl -> crisp inward hook yank -> settle.
    private static final Key[] KEYS_HOOK_THROW = {
            k(0.18, guard(v(0.68f, -0.52f, -0.82f), v(0.28f, 0.64f, -0.72f), v(-0.62f, -0.26f, -0.74f))),
            k(0.42, guard(v(0.24f, -0.42f, -1.64f), v(-0.18f, 0.16f, -0.97f), v(-0.92f, -0.26f, 0.28f))),
            k(0.62, guard(v(0.54f, -0.56f, -1.16f), v(0.06f, 0.52f, -0.85f), v(-0.84f, -0.34f, -0.42f))),
            k(0.84, LOW_RIGHT)
    };

    // W1 Rift Enter: draw upright along right side -> vertical downward slice opening spatial seam.
    private static final Key[] KEYS_RIFT_ENTER = {
            k(0.24, guard(v(0.46f, -0.38f, -1.14f), v(-0.08f, 0.96f, -0.26f), v(-0.78f, -0.18f, -0.60f))),
            k(0.56, guard(v(0.32f, -0.76f, -1.32f), v(0.12f, 0.32f, -0.94f), v(-0.74f, -0.52f, -0.42f))),
            k(0.82, LOW_RIGHT)
    };

    // W2 Rift Return: emerge folded low -> explosive flourish outward into primed stance.
    private static final Key[] KEYS_RIFT_RETURN = {
            k(0.16, guard(v(-0.18f, -0.76f, -1.28f), v(-0.56f, 0.34f, -0.76f), v(-0.42f, -0.88f, 0.22f))),
            k(0.46, guard(v(0.58f, -0.42f, -1.26f), v(0.42f, 0.72f, -0.55f), v(-0.64f, -0.06f, -0.76f))),
            k(0.76, PRIMED_REST)
    };

    // E2 Barrier Open: horizontal brace in front-right before bursting open.
    private static final Key[] KEYS_BARRIER_OPEN = {
            k(0.28, guard(v(0.44f, -0.44f, -1.18f), v(-0.72f, 0.42f, -0.55f), v(-0.16f, -0.88f, -0.44f))),
            k(0.72, guard(v(0.50f, -0.40f, -1.22f), v(-0.64f, 0.54f, -0.55f), v(-0.26f, -0.82f, -0.51f))),
            k(0.92, PRIMED_REST)
    };

    // R1 Solitary Sky Open (DOME): majestic raised scythe channeling isolation dome (clear of crosshair).
    private static final Key[] KEYS_DUEL_OPEN = {
            k(0.24, guard(v(0.56f, -0.30f, -1.12f), v(-0.08f, 0.96f, -0.26f), v(-0.62f, -0.14f, -0.77f))),
            k(0.74, guard(v(0.52f, -0.24f, -1.16f), v(-0.04f, 0.98f, -0.18f), v(-0.74f, -0.10f, -0.66f))),
            k(0.92, PRIMED_REST)
    };

    // R1 Duel Settle (FIELD_SHIELD): decisive vertical drop locking the duel barrier.
    private static final Key[] KEYS_DUEL_SETTLE = {
            k(0.22, guard(v(0.56f, -0.68f, -1.14f), v(-0.14f, 0.88f, -0.45f), v(-0.68f, -0.22f, -0.70f))),
            k(0.65, PRIMED_REST)
    };

    // R2 Fold Heavens Ready (LINE_READY): poised right-mid coiled draw; 0.84..1.00 eases cleanly to REST if interrupted/expired.
    private static final Key[] KEYS_FOLD_READY = {
            k(0.22, guard(v(0.58f, -0.48f, -0.98f), v(0.38f, 0.68f, -0.62f), v(-0.64f, -0.22f, -0.74f))),
            k(0.84, guard(v(0.62f, -0.42f, -0.94f), v(0.50f, 0.62f, -0.60f), v(-0.66f, -0.24f, -0.71f)))
    };

    // R2 Fold Heavens Collapse (LINE, 21t): 0..12t coil-draw syncing with closing walls straight into SWEEP_FOLD_FINALE.at(0) -> explosive cleave -> settle.
    private static final Pose FOLD_COIL_A = guard(
            v(0.62f, -0.42f, -0.94f), v(0.52f, 0.60f, -0.61f), v(-0.64f, -0.24f, -0.73f));
    private static final Sweep SWEEP_FOLD_FINALE = new Sweep(
            6f, 70f, 82f, -84f,
            v(0.72f, -0.44f, -0.98f), v(0.00f, -0.44f, -1.72f), v(-0.66f, -0.62f, -1.36f),
            0.0, 4.6, 5.5, 9.5, 0.56, 0.075, 0.0, 1.0, LEFT_GUARD, true, true);
    private static final Pose FOLD_COIL_PEAK = SWEEP_FOLD_FINALE.at(0.0);

    // Armless Inspect 「听虚 · 碎月聆音」 (68 ticks):
    // 1. Lift & showcase crescent cleanly in lower-right foreground (crosshair completely clear)
    // 2. Tilt face to display obsidian spine & silver crescent arc while 24 shards detach & orbit outward
    // 3. Gentle listening cant highlighting shard resonance
    // 4. Crisp shard snap-back & subtle test-flick
    // 5. Low-right return to REST
    private static final Key[] KEYS_INSPECT = {
            k(0.14, guard(v(0.46f, -0.48f, -1.04f), v(-0.42f, 0.74f, -0.52f), v(-0.48f, -0.48f, -0.73f))),
            k(0.32, guard(v(0.36f, -0.46f, -1.08f), v(-0.68f, 0.56f, -0.47f), v(-0.24f, -0.66f, -0.71f))),
            k(0.52, guard(v(0.38f, -0.44f, -1.08f), v(-0.62f, 0.64f, -0.45f), v(0.16f, -0.56f, -0.81f))),
            k(0.68, guard(v(0.44f, -0.46f, -1.06f), v(-0.48f, 0.72f, -0.50f), v(-0.42f, -0.48f, -0.77f))),
            k(0.78, guard(v(0.52f, -0.42f, -1.12f), v(-0.20f, 0.90f, -0.39f), v(-0.76f, -0.18f, -0.62f))),
            k(0.89, LOW_RIGHT)
    };

    // -------------------------------------------------------------------------
    // Stateful timeline (one instance per local player, zero side effects during sampling)
    // -------------------------------------------------------------------------
    private Action action = null;
    private double start = Double.NEGATIVE_INFINITY;
    private double duration = 1.0;
    private double rate = 1.0;
    private Pose entry = REST;
    private Vector3f entryVel = new Vector3f();
    private Vector3f entryAngVel = new Vector3f();
    private double hermiteWindow = 2.0;

    private double equippedAt = Double.NEGATIVE_INFINITY;
    private float initialEquipDrop = 0f;
    private double inspectStart = Double.NEGATIVE_INFINITY;
    private double inspectCancelAt = Double.NEGATIVE_INFINITY;
    private Pose inspectCancelFrom = REST;

    private double lastEvalTime = Double.NEGATIVE_INFINITY;
    private float sprintBlend = 0f;
    private float primedBlend = 0f;

    public void equip(double now, float vanillaDrop) {
        if (!Double.isFinite(now)) return;
        equippedAt = now;
        initialEquipDrop = Float.isFinite(vanillaDrop) ? Math.clamp(vanillaDrop, 0f, 1f) : 0f;
    }

    public void reset() {
        action = null;
        start = Double.NEGATIVE_INFINITY;
        duration = 1.0;
        rate = 1.0;
        entry = REST;
        entryVel.zero();
        entryAngVel.zero();
        equippedAt = Double.NEGATIVE_INFINITY;
        initialEquipDrop = 0f;
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectCancelAt = Double.NEGATIVE_INFINITY;
        inspectCancelFrom = REST;
        lastEvalTime = Double.NEGATIVE_INFINITY;
        sprintBlend = 0f;
        primedBlend = 0f;
    }

    public Action currentAction() {
        return action;
    }

    public boolean active(double now) {
        if (!Double.isFinite(now) || action == null || action == Action.INSPECT) return false;
        double age = (now - start) * rate;
        return age >= 0.0 && age < totalActionTicks(action, duration);
    }

    public boolean inspecting(double now) {
        if (!Double.isFinite(now) || active(now)) return false;
        if (Double.isFinite(inspectStart) && now >= inspectStart && now < inspectStart + INSPECT_DURATION) return true;
        return Double.isFinite(inspectCancelAt) && now >= inspectCancelAt && now < inspectCancelAt + INSPECT_CANCEL_SPAN;
    }

    public double inspectProgress(double now) {
        if (!Double.isFinite(now) || active(now) || !Double.isFinite(inspectStart)
                || now < inspectStart || now >= inspectStart + INSPECT_DURATION) {
            return 0.0;
        }
        return (now - inspectStart) / INSPECT_DURATION;
    }

    public boolean startInspect(double now) {
        if (!Double.isFinite(now) || active(now) || inspecting(now)) return false;
        initialEquipDrop = 0f;
        inspectStart = now;
        inspectCancelAt = Double.NEGATIVE_INFINITY;
        inspectCancelFrom = REST;
        return true;
    }

    public void cancelInspect(double now) {
        if (!Double.isFinite(now) || !Double.isFinite(inspectStart)) return;
        if (now >= inspectStart && now < inspectStart + INSPECT_DURATION) {
            inspectCancelFrom = evaluatePose(now, false, false);
            inspectCancelAt = now;
        }
        inspectStart = Double.NEGATIVE_INFINITY;
    }

    /**
     * Trigger a new action with Hermite tangent-velocity inheritance from the current pose.
     * Returns the contact window [openAt, closeAt] in real (unwarped) ticks for JieContact.
     */
    public double[] trigger(Action next, double now, int durationTicks, double actionRate) {
        if (!Double.isFinite(now) || next == null) return new double[]{now, now};
        if (next == Action.INSPECT) {
            startInspect(now);
            return new double[]{now, now};
        }
        // Sample current pose and finite-difference velocities before overwriting timeline.
        double dt = 0.04;
        Pose prev = evaluatePose(now - dt, false, false);
        Pose curr = evaluatePose(now, false, false);
        entry = curr.copy();
        entryVel.set(curr.grip).sub(prev.grip).div((float) dt);
        clampLength(entryVel, 0.85f);
        Quaternionf dq = new Quaternionf(curr.rotation).mul(new Quaternionf(prev.rotation).conjugate()).normalize();
        if (dq.w < 0f) dq.set(-dq.x, -dq.y, -dq.z, -dq.w);
        float halfAngle = (float) Math.acos(Math.clamp(dq.w, -1f, 1f));
        float sinHalf = (float) Math.sin(halfAngle);
        if (sinHalf > 1e-4f) {
            entryAngVel.set(dq.x / sinHalf, dq.y / sinHalf, dq.z / sinHalf).mul((float) (2.0 * halfAngle / dt));
            clampLength(entryAngVel, 2.2f);
        } else {
            entryAngVel.zero();
        }

        inspectStart = Double.NEGATIVE_INFINITY;
        inspectCancelAt = Double.NEGATIVE_INFINITY;
        initialEquipDrop = 0f;

        action = next;
        start = now;
        duration = Math.max(4.0, durationTicks);
        rate = Math.clamp(Double.isFinite(actionRate) ? actionRate : 1.0, 0.15, 2.5);
        Sweep sw = sweepFor(next);
        hermiteWindow = sw != null ? Math.max(1.2, sw.windup) : 2.2;

        if (sw != null) {
            double openAge = sw.windup + sw.sweep * sw.contactStart;
            double closeAge = sw.windup + sw.sweep * sw.contactEnd + 2.5;
            return new double[]{now + openAge / rate, now + closeAge / rate};
        }
        if (next == Action.FOLD_SLASH) {
            return new double[]{now + 11.0 / rate, now + 20.0 / rate};
        }
        if (next == Action.HOOK_THROW) {
            return new double[]{now + 2.0 / rate, now + 8.5 / rate};
        }
        return new double[]{now + 1.5 / rate, now + Math.max(4.0, duration * 0.7) / rate};
    }

    /**
     * Samples the complete read-only first-person frame at {@code realNow} (for idle/springs)
     * and {@code visualNow} (warped by JieContact during hit-stop). Idempotent within the same frame.
     */
    public Frame sample(
            double realNow,
            double visualNow,
            boolean left,
            boolean sprinting,
            boolean primedStance,
            int chainTier,
            double vibration) {
        if (!Double.isFinite(realNow)) realNow = 0.0;
        if (!Double.isFinite(visualNow)) visualNow = realNow;

        // Smooth locomotion/primed blends idempotently using monotonic delta.
        boolean inCombat = active(visualNow);
        boolean inInspect = inspecting(realNow);
        if (!Double.isFinite(lastEvalTime) || realNow < lastEvalTime) {
            sprintBlend = (sprinting && !inCombat && !inInspect) ? 1f : 0f;
            primedBlend = (primedStance && !inCombat && !inInspect) ? 1f : 0f;
        } else if (realNow > lastEvalTime) {
            float dt = (float) Math.min(2.0, realNow - lastEvalTime);
            float targetSprint = (sprinting && !inCombat && !inInspect) ? 1f : 0f;
            float targetPrimed = (primedStance && !inCombat && !inInspect) ? 1f : 0f;
            float k = 1f - (float) Math.exp(-0.36 * dt);
            sprintBlend += (targetSprint - sprintBlend) * k;
            primedBlend += (targetPrimed - primedBlend) * k;
        }
        lastEvalTime = realNow;

        double poseTime = inCombat ? visualNow : realNow;
        Pose pose = evaluatePose(poseTime, sprinting, primedStance);
        var grip = new Vector3f(pose.grip);
        var q = new Quaternionf(pose.rotation);

        if (vibration != 0.0 && Double.isFinite(vibration)) {
            q.rotateZ((float) (0.032 * vibration)).rotateX((float) (0.014 * vibration));
            grip.y -= (float) (0.012 * Math.abs(vibration));
        }

        // Single-shot equip drop inherited once on equip, locked during active combat/inspect.
        if (!inCombat && !inInspect && initialEquipDrop > 0f && Double.isFinite(equippedAt)) {
            double drop = Math.max(0.0, initialEquipDrop - 0.35 * Math.max(0.0, realNow - equippedAt));
            grip.y -= (float) (0.34 * drop);
            q.rotateZ((float) (-0.24 * drop));
        }

        if (left) {
            grip.x = -grip.x;
            // Preserve positive determinant (det=+1) and keep asymmetric -X crescent edge mirrored cleanly.
            q.set(q.x, -q.y, -q.z, q.w).rotateY((float) Math.PI);
        }

        Matrix4f item = new Matrix4f()
                .translation(grip)
                .rotate(q)
                .scale(SCALE)
                .translate(0f, -MAIN_GRIP_Y, 0f);

        // Compute shard separation & blade trail envelope.
        ShardState shards = computeShards(realNow, visualNow, inCombat, inInspect, primedStance, chainTier);
        boolean trailOn = false;
        float trailAlpha = 0f;
        boolean heavyTrail = false;
        if (inCombat) {
            double age = (visualNow - start) * rate;
            Sweep sw = sweepFor(action);
            if (sw != null) {
                double sweepAge = age - sw.windup;
                if (sweepAge >= -0.25 && sweepAge <= sw.sweep + 2.2) {
                    double u = Math.clamp((sweepAge + 0.25) / (sw.sweep + 2.45), 0.0, 1.0);
                    trailOn = true;
                    trailAlpha = (float) (Math.sin(Math.PI * u) * (1.0 - 0.25 * u));
                    heavyTrail = sw.heavy;
                }
            } else if (action == Action.FOLD_SLASH) {
                if (age >= 11.2 && age <= 18.8) {
                    double u = Math.clamp((age - 11.2) / 7.6, 0.0, 1.0);
                    trailOn = true;
                    trailAlpha = (float) Math.sin(Math.PI * u);
                    heavyTrail = true;
                }
            } else if (action == Action.HOOK_THROW) {
                double u = age / Math.max(6.0, duration);
                if (u >= 0.18 && u <= 0.68) {
                    trailOn = true;
                    trailAlpha = (float) Math.sin(Math.PI * (u - 0.18) / 0.50) * 0.78f;
                }
            } else if (action == Action.RIFT_ENTER || action == Action.RIFT_RETURN) {
                double u = age / Math.max(6.0, duration);
                if (u >= 0.16 && u <= 0.76) {
                    trailOn = true;
                    trailAlpha = (float) Math.sin(Math.PI * (u - 0.16) / 0.60) * 0.85f;
                    heavyTrail = action == Action.RIFT_RETURN;
                }
            }
        }

        float microW = computeMicroWeight(visualNow, inCombat, inInspect);
        return new Frame(item, action, inCombat, inInspect, trailOn, trailAlpha, heavyTrail, microW, shards);
    }

    public static Vector3f transformModelPoint(Matrix4f itemMatrix, Vector3f modelPoint) {
        return itemMatrix.transformPosition(new Vector3f(modelPoint));
    }

    // -------------------------------------------------------------------------
    // Core pose evaluator
    // -------------------------------------------------------------------------
    private Pose evaluatePose(double now, boolean sprinting, boolean primedStance) {
        Pose base = baseRestPose();
        if (active(now)) {
            double age = (now - start) * rate;
            Sweep sw = sweepFor(action);
            if (sw != null) {
                return evaluateSweep(sw, age, base);
            }
            if (action == Action.FOLD_SLASH) {
                return evaluateFoldSlash(age, base);
            }
            Key[] keys = keysFor(action);
            if (keys != null) {
                double len = totalActionTicks(action, duration);
                Pose target = sampleKeys(base, keys, age / Math.max(1.0, len));
                return blendHermiteEntry(target, age);
            }
        }
        if (Double.isFinite(inspectStart) && now >= inspectStart && now < inspectStart + INSPECT_DURATION) {
            double u = (now - inspectStart) / INSPECT_DURATION;
            Pose p = sampleKeys(base, KEYS_INSPECT, u);
            // Subtle tactile snap-flick when shards lock back in around u = 0.74.
            if (u > 0.70 && u < 0.82) {
                double k = (u - 0.70) / 0.12;
                float kick = (float) (Math.sin(Math.PI * k) * Math.exp(-2.2 * k));
                p = new Pose(
                        new Vector3f(p.grip).add(0f, -0.015f * kick, -0.025f * kick),
                        new Quaternionf(p.rotation).rotateZ(-0.07f * kick));
            }
            return p;
        }
        if (Double.isFinite(inspectCancelAt) && now >= inspectCancelAt && now < inspectCancelAt + INSPECT_CANCEL_SPAN) {
            double u = ease((now - inspectCancelAt) / INSPECT_CANCEL_SPAN);
            return inspectCancelFrom.toward(base, u);
        }
        return base;
    }

    private Pose baseRestPose() {
        Pose rest = REST.toward(PRIMED_REST, smooth(primedBlend));
        return rest.toward(SPRINT, smooth(sprintBlend));
    }

    private Pose evaluateSweep(Sweep sw, double age, Pose rest) {
        double swEnd = sw.windup + sw.sweep;
        double gdEnd = swEnd + sw.guardTicks;
        if (age < sw.windup) {
            double t = Math.clamp(age / Math.max(0.01, sw.windup), 0.0, 1.0);
            Pose startPose = sw.at(0.0);
            // Hermite velocity carry decays smoothly to zero at windup end (t = 1).
            double carry = age * (1.0 - t) * (1.0 - t);
            Vector3f carriedGrip = new Vector3f(entry.grip).fma((float) carry, entryVel);
            Quaternionf carriedRot = integrateAngVel(entry.rotation, entryAngVel, carry);
            return new Pose(carriedGrip, carriedRot).toward(startPose, ease(t));
        }
        if (age <= swEnd) {
            double u = Math.clamp((age - sw.windup) / Math.max(0.01, sw.sweep), 0.0, 1.0);
            double split = sw.split;
            double phase = u < split
                    ? (u * u) / split
                    : 1.0 - ((1.0 - u) * (1.0 - u)) / (1.0 - split);
            return sw.at(phase);
        }
        if (age < gdEnd) {
            double overAge = age - swEnd;
            double settle = ease(overAge / Math.max(1.0, sw.guardTicks));
            Pose endPose = sw.at(1.0).toward(sw.holdGuard, settle);
            // Underdamped overshoot spring along follow-through direction.
            double over = sw.overshootAmp * Math.exp(-0.54 * overAge) * Math.sin(1.08 * overAge);
            float dirSign = Math.signum(sw.toDeg - sw.fromDeg);
            Vector3f grip = new Vector3f(endPose.grip).add((float) (dirSign * over * 0.85), (float) (-Math.abs(over) * 0.45), 0f);
            Quaternionf rot = new Quaternionf(endPose.rotation).rotateZ((float) (dirSign * over * 1.4));
            return new Pose(grip, rot);
        }
        double back = ease((age - gdEnd) / Math.max(1.0, sw.recover));
        if (sw.lowArcReturn) {
            return quad(sw.holdGuard, LOW_CENTRE, LOW_RIGHT, back).toward(rest, ease(Math.max(0.0, (back - 0.45) / 0.55)));
        }
        return quad(sw.holdGuard, LOW_RIGHT, rest, back);
    }

    private Pose evaluateFoldSlash(double age, Pose rest) {
        // Server FoldHeavens.collapse(): walls converge 0..16t, explosive centerline cleave at ~12..17t.
        if (age < 12.0) {
            double u = Math.clamp(age / 12.0, 0.0, 1.0);
            Pose coil = FOLD_COIL_A.toward(FOLD_COIL_PEAK, ease(u));
            // Building tension tremor that tapers cleanly to zero at the exact cleave release (u = 1).
            double env = Math.sin(Math.PI * u);
            float tremor = (float) (0.014 * env * Math.sin(age * 2.2));
            coil = new Pose(
                    new Vector3f(coil.grip).add(tremor, tremor * 0.6f, 0f),
                    new Quaternionf(coil.rotation).rotateZ(tremor * 2.0f));
            return blendHermiteEntry(coil, age);
        }
        double strikeAge = age - 12.0;
        if (strikeAge <= SWEEP_FOLD_FINALE.sweep) {
            double u = Math.clamp(strikeAge / SWEEP_FOLD_FINALE.sweep, 0.0, 1.0);
            double s = SWEEP_FOLD_FINALE.split;
            double phase = u < s ? (u * u) / s : 1.0 - ((1.0 - u) * (1.0 - u)) / (1.0 - s);
            return SWEEP_FOLD_FINALE.at(phase);
        }
        double postAge = strikeAge - SWEEP_FOLD_FINALE.sweep;
        if (postAge < SWEEP_FOLD_FINALE.guardTicks) {
            double settle = ease(postAge / SWEEP_FOLD_FINALE.guardTicks);
            Pose p = SWEEP_FOLD_FINALE.at(1.0).toward(LEFT_GUARD, settle);
            double over = SWEEP_FOLD_FINALE.overshootAmp * Math.exp(-0.50 * postAge) * Math.sin(1.02 * postAge);
            return new Pose(
                    new Vector3f(p.grip).add((float) (-over * 0.9), (float) (-Math.abs(over) * 0.5), 0f),
                    new Quaternionf(p.rotation).rotateZ((float) (-over * 1.5)));
        }
        double back = ease((postAge - SWEEP_FOLD_FINALE.guardTicks) / SWEEP_FOLD_FINALE.recover);
        return quad(LEFT_GUARD, LOW_CENTRE, LOW_RIGHT, back).toward(rest, ease(Math.max(0.0, (back - 0.40) / 0.60)));
    }

    private Pose blendHermiteEntry(Pose target, double age) {
        if (age >= hermiteWindow) return target;
        double t = Math.clamp(age / Math.max(0.01, hermiteWindow), 0.0, 1.0);
        double carry = age * (1.0 - t) * (1.0 - t);
        Vector3f carriedGrip = new Vector3f(entry.grip).fma((float) carry, entryVel);
        Quaternionf carriedRot = integrateAngVel(entry.rotation, entryAngVel, carry);
        return new Pose(carriedGrip, carriedRot).toward(target, ease(t));
    }

    private ShardState computeShards(
            double realNow, double visualNow, boolean inCombat, boolean inInspect,
            boolean primedStance, int chainTier) {
        int tier = Math.clamp(chainTier, 0, 5);
        float baseHover = (float) ((0.020 + 0.008 * tier + (primedStance ? 0.026 : 0.0))
                * Math.sin(realNow * (0.14 + 0.03 * tier + (primedStance ? 0.08 : 0.0))));

        if (inInspect && Double.isFinite(inspectStart)) {
            double u = Math.clamp((realNow - inspectStart) / INSPECT_DURATION, 0.0, 1.0);
            // Smooth bloom open (0.14..0.32), hover-orbit resonance (0.32..0.68), crisp lock-in (0.68..0.76).
            float open = (float) (ease((u - 0.14) / 0.18) * (1.0 - ease((u - 0.68) / 0.08)));
            float boost = 1.0f + 0.14f * tier + (primedStance ? 0.28f : 0f);
            float spread = open * 0.26f * boost;
            float lift = open * (0.20f * boost + 0.036f * (float) Math.sin(realNow * 0.26));
            float tilt = open * (0.28f * (float) Math.sin(u * Math.PI * 2.4));
            float glow = open * (0.82f + 0.05f * tier + (primedStance ? 0.18f : 0f));
            return new ShardState(spread, lift + baseHover, tilt, Math.clamp(glow, 0f, 1f));
        }

        if (inCombat) {
            double age = (visualNow - start) * rate;
            double len = totalActionTicks(action, duration);
            double u = Math.clamp(age / Math.max(1.0, len), 0.0, 1.0);
            if (action == Action.DUEL_OPEN || action == Action.FOLD_READY) {
                float charge = (float) Math.sin(Math.PI * Math.min(1.0, u * 1.15));
                float pulse = (float) Math.sin(realNow * 0.65) * 0.025f;
                return new ShardState(0.11f * charge, 0.10f * charge + pulse, 0.08f * charge, 0.78f * charge);
            }
            if (action == Action.FOLD_SLASH) {
                float build = (float) Math.clamp(age / 12.0, 0.0, 1.0);
                float snap = age >= 12.0 ? (float) Math.max(0.0, 1.0 - (age - 12.0) / 8.0) : build;
                return new ShardState(0.14f * snap, 0.12f * snap, -0.10f * snap, 0.95f * snap);
            }
            // During windup shards pull slightly outward, then snap tight on impact!
            Sweep sw = sweepFor(action);
            if (sw != null) {
                if (age < sw.windup) {
                    float w = (float) ease(age / Math.max(0.1, sw.windup));
                    return new ShardState(0.055f * w, 0.065f * w + baseHover, 0.05f * w, 0.40f * w);
                }
                if (age <= sw.windup + sw.sweep) {
                    float s = (float) ((age - sw.windup) / Math.max(0.1, sw.sweep));
                    float tight = (float) Math.sin(Math.PI * s);
                    return new ShardState(-0.025f * tight, -0.020f * tight, -0.04f * tight, 0.65f * tight);
                }
            }
        }

        return new ShardState(
                primedStance ? -0.018f : 0f,
                baseHover + (primedStance ? -0.024f : 0f),
                0f,
                primedStance ? 0.45f : (tier > 0 ? 0.12f * tier : 0f));
    }

    private float computeMicroWeight(double now, boolean inCombat, boolean inInspect) {
        if (inInspect) return 0.19f;
        if (!inCombat) return 1.0f;
        double age = (now - start) * rate;
        double len = totalActionTicks(action, duration);
        double tailStart = len * 0.68;
        if (age <= tailStart) return 0.19f;
        return (float) (0.19 + 0.81 * ease((age - tailStart) / Math.max(1.0, len - tailStart)));
    }

    public static Action mapMove(Move move) {
        if (move == null) return null;
        return switch (move) {
            case FIRST -> Action.BASIC_1;
            case SECOND -> Action.BASIC_2;
            case THIRD -> Action.BASIC_3;
            case FINAL -> Action.EMPOWERED;
            case NEEDLE -> Action.HOOK_THROW;
            case IAI_RISE -> Action.BACKSTAB;
            case STEP -> Action.RIFT_ENTER;
            case ECHO -> Action.RIFT_RETURN;
            case IAI_LOW -> Action.HUNT_PROBE;
            case IAI_DASH -> Action.HUNT_DASH;
            case IAI_FINISH -> Action.HUNT_REAP;
            case CLEAVE -> Action.BARRIER_OPEN;
            case BOUNDARY -> Action.BARRIER_BURST;
            case IAI_SWEEP -> Action.WAVE_1;
            case IAI_BACK -> Action.WAVE_2;
            case RECAST_LIFT -> Action.WAVE_3;
            case DOME -> Action.DUEL_OPEN;
            case FIELD_SHIELD -> Action.DUEL_SETTLE;
            case LINE_READY -> Action.FOLD_READY;
            case LINE -> Action.FOLD_SLASH;
            default -> null;
        };
    }

    private static Sweep sweepFor(Action a) {
        return switch (a) {
            case BASIC_1 -> SWEEP_BASIC_1;
            case BASIC_2 -> SWEEP_BASIC_2;
            case BASIC_3 -> SWEEP_BASIC_3;
            case EMPOWERED -> SWEEP_EMPOWERED;
            case BACKSTAB -> SWEEP_BACKSTAB;
            case HUNT_PROBE -> SWEEP_HUNT_PROBE;
            case HUNT_DASH -> SWEEP_HUNT_DASH;
            case HUNT_REAP -> SWEEP_HUNT_REAP;
            case BARRIER_BURST -> SWEEP_BARRIER_BURST;
            case WAVE_1 -> SWEEP_WAVE_1;
            case WAVE_2 -> SWEEP_WAVE_2;
            case WAVE_3 -> SWEEP_WAVE_3;
            default -> null;
        };
    }

    private static Key[] keysFor(Action a) {
        return switch (a) {
            case HOOK_THROW -> KEYS_HOOK_THROW;
            case RIFT_ENTER -> KEYS_RIFT_ENTER;
            case RIFT_RETURN -> KEYS_RIFT_RETURN;
            case BARRIER_OPEN -> KEYS_BARRIER_OPEN;
            case DUEL_OPEN -> KEYS_DUEL_OPEN;
            case DUEL_SETTLE -> KEYS_DUEL_SETTLE;
            case FOLD_READY -> KEYS_FOLD_READY;
            default -> null;
        };
    }

    public static double totalActionTicks(Action a, double requestedDuration) {
        Sweep sw = sweepFor(a);
        if (sw != null) return sw.windup + sw.sweep + sw.guardTicks + sw.recover;
        if (a == Action.FOLD_SLASH) return 12.0 + SWEEP_FOLD_FINALE.sweep + SWEEP_FOLD_FINALE.guardTicks + SWEEP_FOLD_FINALE.recover;
        if (a == Action.INSPECT) return INSPECT_DURATION;
        return Math.max(8.0, requestedDuration + 2.0);
    }

    private static Pose sampleKeys(Pose base, Key[] keys, double progress) {
        double u = Math.clamp(progress, 0.0, 1.0);
        double prevU = 0.0;
        Pose prevPose = base;
        for (Key key : keys) {
            if (u <= key.u) {
                double span = Math.max(1e-4, key.u - prevU);
                return prevPose.toward(key.pose, ease((u - prevU) / span));
            }
            prevU = key.u;
            prevPose = key.pose;
        }
        double tail = Math.max(1e-4, 1.0 - prevU);
        return prevPose.toward(base, ease((u - prevU) / tail));
    }

    private static Pose quad(Pose a, Pose b, Pose c, double t) {
        return a.toward(b, t).toward(b.toward(c, t), t);
    }

    private static Quaternionf integrateAngVel(Quaternionf base, Vector3f angVel, double dt) {
        float mag = angVel.length();
        if (mag < 1e-5f || dt <= 1e-6) return new Quaternionf(base);
        float angle = (float) (mag * dt);
        Quaternionf delta = new Quaternionf().fromAxisAngleRad(
                angVel.x / mag, angVel.y / mag, angVel.z / mag, angle);
        return delta.mul(base).normalize();
    }

    private static void clampLength(Vector3f v, float max) {
        float len = v.length();
        if (len > max && len > 1e-6f) v.mul(max / len);
    }

    private static Pose guard(Vector3f grip, Vector3f shaft, Vector3f bladeDir) {
        return new Pose(grip, orientation(shaft, bladeDir));
    }

    /**
     * Constructs right-handed orthogonal orientation where model +Y maps to {@code shaft}
     * and model -X (curved crescent edge) maps to {@code bladeDir}.
     */
    private static Quaternionf orientation(Vector3f shaft, Vector3f bladeDir) {
        var y = new Vector3f(shaft).normalize();
        // Model +X is opposite the -X crescent edge.
        var x = new Vector3f(bladeDir).negate();
        x.fma(-x.dot(y), y);
        if (x.lengthSquared() < 1e-6f) {
            x.set(0f, 0f, 1f).cross(y);
        }
        x.normalize();
        var z = new Vector3f(x).cross(y).normalize();
        return new Matrix3f().setColumn(0, x).setColumn(1, y).setColumn(2, z)
                .getNormalizedRotation(new Quaternionf()).normalize();
    }

    private static Key k(double u, Pose pose) {
        return new Key(u, pose);
    }

    private static double ease(double v) {
        double t = Math.clamp(v, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double smooth(float v) {
        return ease(v);
    }

    private static Vector3f v(float x, float y, float z) {
        return new Vector3f(x, y, z);
    }
}
