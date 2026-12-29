package com.myriad.client.firstperson.dagger;

import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Action;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Snapshot;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * ADR 0009 armless 6-DOF first-person kinematics for Yingxiao's curved shadow dagger
 * ({@code yingxiao_shadow_dagger}).
 *
 * <p>Model-local coordinates (centred at grip [8, 8, 8] in 16-px block units):
 * <ul>
 *   <li>Pommel: {@code (0, -0.12, 0)} (6.08 px)</li>
 *   <li>Guard: {@code (0, +0.10, 0)} (9.60 px)</li>
 *   <li>Curved tip: {@code (+0.064, +0.593, 0)} (17.48 px, cutting curve toward local {@code +X})</li>
 *   <li>Blade thickness: {@code ±0.026} along local {@code Z}</li>
 * </ul>
 *
 * <p>All poses are authored in right-handed camera space ({@code +X} right, {@code +Y} up,
 * {@code -Z} forward) using explicit orthonormal {@code (edge, shaft)} frames and {@link #slerpDir}
 * shaft interpolation so low-arc recoveries and palm flips never sweep vertically across the crosshair.
 */
public final class ShadowDaggerKinematics {
    public static final float VIEW_SCALE = 0.84f;
    public static final Vector3f POMMEL_LOCAL = new Vector3f(0.0f, -0.12f, 0.0f);
    public static final Vector3f GUARD_LOCAL = new Vector3f(0.0f, 0.11f, 0.0f);
    public static final Vector3f MID_BLADE_LOCAL = new Vector3f(0.028f, 0.34f, 0.0f);
    public static final Vector3f TIP_LOCAL = new Vector3f(0.064f, 0.593f, 0.0f);

    /**
     * Authoritative armless first-person weapon pose in right-hand camera coordinates.
     *
     * @param pos        grip centre in camera space (right-hand authored)
     * @param shaft      unit blade axis (model local {@code +Y}) in camera space
     * @param edge       blade cutting-curve normal hint (model local {@code +X}) in camera space
     * @param visibility [0, 1] alpha/presence scale (0 hides dagger during Q mid-flight)
     * @param sheen      [0, 1] shadow-edge glow intensity
     */
    public record Pose(Vector3f pos, Vector3f shaft, Vector3f edge, float visibility, float sheen) {}

    /** Real-time decaying camera feedback (degrees, strictly bounded <= 0.68 deg). */
    public record CameraFeedback(float pitchDeg, float yawDeg, float rollDeg) {
        public static final CameraFeedback ZERO = new CameraFeedback(0f, 0f, 0f);
    }

    // Reverse-grip ready idle: poised low-right, curved tip swept cleanly inward-forward-downward
    // below the crosshair and safely above the combat hotbar.
    private static final Pose IDLE = pose(
            0.49f, -0.30f, -0.84f,
            -0.84f, 0.14f, -0.52f,
            0.22f, 0.94f, -0.26f,
            1.0f, 0.16f);

    // Assassin low-slung sprint: tucked forward-low along right flank with crisp downward-inward
    // stealth tilt (~50 deg blade drop) so the full curved blade stays readable and distinct from idle.
    private static final Pose SPRINT_BASE = pose(
            0.44f, -0.37f, -0.74f,
            -0.42f, -0.58f, -0.70f,
            0.44f, 0.78f, -0.44f,
            1.0f, 0.28f);

    private ShadowDaggerKinematics() {}

    public static Pose samplePose(Snapshot snap, double now, boolean reduced) {
        if (snap == null) return IDLE;
        double s = smooth(Math.clamp(snap.sprintWeight(), 0.0, 1.0));
        Pose base = lerpPose(IDLE, sprintPose(snap, now, reduced), (float) s);

        Pose activePose;
        if (!snap.active()) {
            activePose = base;
        } else {
            activePose = sampleAction(snap.action(), snap.progress(), base, snap, now, reduced);
            // Smooth entry blend from prior action or sprint stance so sprint->attack never snaps
            if (snap.blendAlpha() < 0.999) {
                Pose fromPose;
                if (snap.prevAction() == Action.IDLE) {
                    Pose fromSprint = lerpPose(IDLE, SPRINT_BASE, (float) smooth(snap.sprintEntry()));
                    fromPose = fromSprint;
                } else {
                    fromPose = sampleAction(snap.prevAction(), snap.prevProgress(), IDLE, snap, now, reduced);
                }
                activePose = lerpPose(fromPose, activePose, (float) snap.blendAlpha());
            }
        }

        // Blend smooth relax when returning from a canceled or interrupted action
        if (!snap.active() && snap.prevAction() != Action.IDLE && snap.blendAlpha() < 0.999) {
            Pose fromPose = sampleAction(snap.prevAction(), snap.prevProgress(), IDLE, snap, now, reduced);
            activePose = lerpPose(fromPose, base, (float) snap.blendAlpha());
        }

        // Add subtle organic micro-motion (attenuated during active moves, respects reducedMotion)
        if (!reduced) {
            float activityAtten = snap.active() ? 0.18f : 1.0f;
            float breath = (float) Math.sin(now * 0.105);
            float sway = (float) Math.cos(now * 0.072);
            float walkBob = snap.active() ? 0f
                    : (float) Math.sin(snap.walkPos() * 0.6662f * 2.0f) * Math.min(1f, snap.walkSpeed()) * 0.016f;
            float walkSway = snap.active() ? 0f
                    : (float) Math.cos(snap.walkPos() * 0.6662f) * Math.min(1f, snap.walkSpeed()) * 0.014f;
            Vector3f pos = new Vector3f(activePose.pos()).add(
                    (sway * 0.004f + walkSway) * activityAtten,
                    (breath * 0.0055f + walkBob) * activityAtten,
                    (breath * 0.003f) * activityAtten);

            // Crisp micro-vibration on authoritative hit-stop contact
            if (snap.hitStopRemaining() > 0.01) {
                float vib = (float) (snap.hitStopRemaining() * 0.011 * Math.sin(now * 3.8));
                pos.add(vib, -Math.abs(vib) * 0.4f, vib * 0.5f);
            }
            activePose = new Pose(pos, activePose.shaft(), activePose.edge(), activePose.visibility(), activePose.sheen());
        }
        return activePose;
    }

    private static Pose sprintPose(Snapshot snap, double now, boolean reduced) {
        if (reduced) return SPRINT_BASE;
        double phase = snap.walkSpeed() > 0.04f ? snap.walkPos() * 0.6662 : now * 0.42;
        float swing = (float) Math.sin(phase);
        float lift = (float) Math.cos(phase * 2.0);
        return pose(
                SPRINT_BASE.pos().x + swing * 0.032f,
                SPRINT_BASE.pos().y + lift * 0.022f,
                SPRINT_BASE.pos().z + swing * 0.036f,
                SPRINT_BASE.shaft().x - swing * 0.08f,
                SPRINT_BASE.shaft().y + lift * 0.06f,
                SPRINT_BASE.shaft().z,
                SPRINT_BASE.edge().x,
                SPRINT_BASE.edge().y,
                SPRINT_BASE.edge().z,
                1.0f, 0.24f);
    }

    private static Pose sampleAction(Action action, double p, Pose rest, Snapshot snap, double now, boolean reduced) {
        return switch (action) {
            case BASIC_1 -> sampleBasic1(p, rest);
            case BASIC_2 -> sampleBasic2(p, rest);
            case BASIC_3 -> sampleBasic3(p, rest);
            case Q_THROW -> sampleQThrow(p, rest);
            case W_VANISH -> sampleWVanish(p, rest);
            case EA_DASH -> sampleEADash(p, rest);
            case EB_DASH -> sampleEBDash(p, rest);
            case EB_RECAST -> sampleEBRecast(p, rest);
            case RA_READY -> sampleRAReady(p, rest, now, reduced);
            case RA_STRIKE -> sampleRAStrike(p, rest);
            case RB_SPIN -> sampleRBSpin(p, rest);
            case INSPECT -> sampleInspect(p, rest, snap, now, reduced);
            case IDLE -> rest;
        };
    }

    /** BASIC 1: Snappy reverse-grip low diagonal slash (right-low coil -> swift cross-cut -> low arc return). */
    private static Pose sampleBasic1(double p, Pose rest) {
        Pose wind = pose(0.58f, -0.31f, -0.76f,  -0.66f, 0.10f, -0.74f,   0.18f, 0.96f, -0.22f, 1.0f, 0.42f);
        Pose cut  = pose(0.08f, -0.17f, -1.14f,  -0.92f, -0.06f, -0.38f,  -0.28f, 0.88f, 0.38f, 1.0f, 0.92f);
        Pose follow = pose(-0.16f, -0.24f, -1.02f, -0.96f, -0.14f, 0.24f, -0.20f, 0.94f, 0.28f, 1.0f, 0.56f);
        Pose lowRet = pose(0.28f, -0.36f, -0.88f, -0.88f, -0.08f, -0.46f,  0.16f, 0.96f, -0.22f, 1.0f, 0.26f);
        if (p < 0.20) return lerpPose(rest, wind, (float) smooth(p / 0.20));
        if (p < 0.44) return lerpPose(wind, cut, (float) snapOut((p - 0.20) / 0.24));
        if (p < 0.62) return lerpPose(cut, follow, (float) smooth((p - 0.44) / 0.18));
        if (p < 0.82) return lerpPose(follow, lowRet, (float) smooth((p - 0.62) / 0.20));
        return lerpPose(lowRet, rest, (float) smooth((p - 0.82) / 0.18));
    }

    /** BASIC 2: Reverse-grip elevated high-to-low assassin drop stab (clear right-high poise -> plunging drive). */
    private static Pose sampleBasic2(double p, Pose rest) {
        Pose lift = pose(0.52f, 0.10f, -0.84f,   -0.55f, -0.60f, -0.58f,  0.58f, 0.56f, -0.59f, 1.0f, 0.52f);
        Pose drive = pose(0.18f, -0.14f, -1.24f, -0.28f, -0.42f, -0.86f,  0.42f, 0.78f, -0.46f, 1.0f, 0.96f);
        Pose sink  = pose(0.12f, -0.26f, -1.16f, -0.46f, -0.44f, -0.77f,  0.34f, 0.84f, -0.42f, 1.0f, 0.62f);
        Pose lowRet = pose(0.36f, -0.36f, -0.88f, -0.78f, -0.08f, -0.62f,  0.22f, 0.95f, -0.20f, 1.0f, 0.24f);
        if (p < 0.26) return lerpPose(rest, lift, (float) smooth(p / 0.26));
        if (p < 0.50) return lerpPose(lift, drive, (float) snapOut((p - 0.26) / 0.24));
        if (p < 0.68) return lerpPose(drive, sink, (float) smooth((p - 0.50) / 0.18));
        if (p < 0.85) return lerpPose(sink, lowRet, (float) smooth((p - 0.68) / 0.17));
        return lerpPose(lowRet, rest, (float) smooth((p - 0.85) / 0.15));
    }

    /**
     * BASIC 3: Signature palm flip into forward-grip horizontal backhand sweep, then crisp low-arc flip
     * back to reverse idle (explicit horizontal shaft interpolation; full blade stays inside viewport).
     */
    private static Pose sampleBasic3(double p, Pose rest) {
        Pose flipMid = pose(0.38f, -0.28f, -0.86f,  0.04f, -0.02f, -0.99f,  0.96f, 0.24f, 0.04f, 1.0f, 0.62f);
        Pose coilFwd = pose(-0.08f, -0.24f, -1.02f, 0.86f, 0.04f, -0.51f,   0.14f, 0.96f, 0.24f, 1.0f, 0.78f);
        Pose sweep   = pose(0.28f, -0.23f, -1.02f,  0.76f, 0.08f, -0.64f,   0.20f, 0.96f, 0.18f, 1.0f, 1.00f);
        Pose flipRet = pose(0.46f, -0.33f, -0.86f,  0.02f, -0.06f, -0.99f,  0.34f, 0.92f, -0.16f, 1.0f, 0.48f);
        if (p < 0.18) return lerpPose(rest, flipMid, (float) smooth(p / 0.18));
        if (p < 0.34) return lerpPose(flipMid, coilFwd, (float) smooth((p - 0.18) / 0.16));
        if (p < 0.58) return lerpPose(coilFwd, sweep, (float) snapOut((p - 0.34) / 0.24));
        if (p < 0.78) return lerpPose(sweep, flipRet, (float) smooth((p - 0.58) / 0.20));
        return lerpPose(flipRet, rest, (float) smooth((p - 0.78) / 0.22));
    }

    /** Q Shadow Dagger: crisp rear-elbow cock -> forward flick release -> shadow-reformed blade catch. */
    private static Pose sampleQThrow(double p, Pose rest) {
        Pose cock   = pose(0.62f, -0.22f, -0.74f,  -0.25f, 0.18f, -0.95f,  0.42f, 0.88f, -0.18f, 1.0f, 0.65f);
        Pose flick  = pose(0.28f, -0.24f, -1.24f,  -0.14f, -0.06f, -0.98f, 0.26f, 0.95f, -0.10f, 1.0f, 0.95f);
        Pose away   = pose(0.32f, -0.36f, -1.10f,  -0.42f, -0.10f, -0.90f, 0.24f, 0.95f, -0.12f, 0.0f, 0.0f);
        Pose reform = pose(0.56f, -0.44f, -0.82f,  -0.78f, 0.04f, -0.62f,  0.22f, 0.95f, -0.20f, 0.85f, 0.90f);
        if (p < 0.18) return lerpPose(rest, cock, (float) smooth(p / 0.18));
        if (p < 0.34) return lerpPose(cock, flick, (float) snapOut((p - 0.18) / 0.16));
        if (p < 0.64) return away;
        if (p < 0.82) return lerpPose(away, reform, (float) smooth((p - 0.64) / 0.18));
        return lerpPose(reform, rest, (float) smooth((p - 0.82) / 0.18));
    }

    /**
     * W Shadow Vanish: blade tucks across low-chest right as shadow mist veils it smoothly to a ghostly
     * silhouette (never abruptly popping out of existence), then glides back to reverse guard.
     */
    private static Pose sampleWVanish(double p, Pose rest) {
        Pose tuck = pose(0.22f, -0.34f, -0.96f,  -0.94f, -0.12f, -0.32f,  0.18f, 0.96f, -0.22f, 0.92f, 0.78f);
        Pose veil = pose(0.14f, -0.39f, -1.00f,  -0.96f, -0.20f, -0.18f,  0.12f, 0.98f, -0.14f, 0.32f, 1.00f);
        Pose rise = pose(0.42f, -0.38f, -0.88f,  -0.88f, 0.04f, -0.47f,   0.20f, 0.95f, -0.24f, 0.88f, 0.56f);
        if (p < 0.24) return lerpPose(rest, tuck, (float) smooth(p / 0.24));
        if (p < 0.58) return lerpPose(tuck, veil, (float) smooth((p - 0.24) / 0.34));
        if (p < 0.82) return lerpPose(veil, rise, (float) smooth((p - 0.58) / 0.24));
        return lerpPose(rise, rest, (float) smooth((p - 0.82) / 0.18));
    }

    /** E-A Shadow Assault: low forward-grip predator lunge spearhead thrust through target. */
    private static Pose sampleEADash(double p, Pose rest) {
        Pose flip   = pose(0.44f, -0.27f, -0.86f,  0.08f, 0.02f, -0.99f,  0.48f, 0.86f, -0.14f, 1.0f, 0.78f);
        Pose lunge  = pose(0.28f, -0.20f, -1.24f, -0.12f, 0.08f, -0.99f,  0.38f, 0.91f, -0.14f, 1.0f, 1.00f);
        Pose cleave = pose(0.06f, -0.24f, -1.12f, -0.68f, -0.02f, -0.73f, 0.22f, 0.95f, -0.20f, 1.0f, 0.78f);
        if (p < 0.18) return lerpPose(rest, flip, (float) smooth(p / 0.18));
        if (p < 0.56) return lerpPose(flip, lunge, (float) snapOut((p - 0.18) / 0.38));
        if (p < 0.78) return lerpPose(lunge, cleave, (float) smooth((p - 0.56) / 0.22));
        return lerpPose(cleave, rest, (float) smooth((p - 0.78) / 0.22));
    }

    /** E-B Shadow Return (dash 1): low skimming reverse-grip diagonal glide. */
    private static Pose sampleEBDash(double p, Pose rest) {
        Pose skim = pose(0.50f, -0.29f, -1.08f,  -0.62f, -0.04f, -0.78f,  0.26f, 0.94f, -0.22f, 1.0f, 0.88f);
        Pose flick = pose(0.22f, -0.25f, -1.14f, -0.86f, -0.06f, -0.50f,  0.18f, 0.96f, -0.20f, 1.0f, 0.76f);
        if (p < 0.22) return lerpPose(rest, skim, (float) snapOut(p / 0.22));
        if (p < 0.62) return lerpPose(skim, flick, (float) smooth((p - 0.22) / 0.40));
        return lerpPose(flick, rest, (float) smooth((p - 0.62) / 0.38));
    }

    /** E-B / R-A Recast: crisp reverse-wrist flick withdrawal back to shadow anchor. */
    private static Pose sampleEBRecast(double p, Pose rest) {
        Pose snap = pose(0.28f, -0.20f, -1.00f,  -0.92f, 0.18f, -0.35f,   0.26f, 0.94f, -0.22f, 0.76f, 0.96f);
        Pose settle = pose(0.52f, -0.30f, -0.82f, -0.78f, 0.10f, -0.62f,  0.24f, 0.94f, -0.22f, 1.0f, 0.52f);
        if (p < 0.30) return lerpPose(rest, snap, (float) snapOut(p / 0.30));
        if (p < 0.68) return lerpPose(snap, settle, (float) smooth((p - 0.30) / 0.38));
        return lerpPose(settle, rest, (float) smooth((p - 0.68) / 0.32));
    }

    /** R-A Shadow Execution windup (16t): coiled forward-grip lock-on pointing cleanly toward target. */
    private static Pose sampleRAReady(double p, Pose rest, double now, boolean reduced) {
        Pose coil = pose(0.44f, -0.31f, -0.92f,  -0.16f, 0.06f, -0.98f,   0.46f, 0.87f, -0.16f, 1.0f, 0.72f);
        Pose taut = pose(0.48f, -0.33f, -0.84f,  -0.14f, 0.04f, -0.99f,   0.42f, 0.89f, -0.16f, 1.0f, 1.00f);
        Pose out = p < 0.30
                ? lerpPose(rest, coil, (float) smooth(p / 0.30))
                : lerpPose(coil, taut, (float) smooth((p - 0.30) / 0.70));
        if (!reduced && p > 0.25) {
            float amp = (float) (0.0055 * smooth((p - 0.25) / 0.75));
            Vector3f jitter = new Vector3f(
                    (float) Math.sin(now * 2.9) * amp,
                    (float) Math.cos(now * 3.4) * amp * 0.7f,
                    0f);
            out = new Pose(new Vector3f(out.pos()).add(jitter), out.shaft(), out.edge(), out.visibility(), out.sheen());
        }
        return out;
    }

    /** R-A Shadow Execution arrival strike: lethal deep backstab thrust + ripping lateral pull-out. */
    private static Pose sampleRAStrike(double p, Pose rest) {
        Pose entry  = pose(0.46f, -0.32f, -0.86f,  -0.14f, 0.04f, -0.99f,  0.42f, 0.89f, -0.16f, 1.0f, 0.96f);
        Pose pierce = pose(0.14f, -0.24f, -1.34f,  -0.18f, -0.02f, -0.98f, 0.34f, 0.93f, -0.12f, 1.0f, 1.00f);
        Pose ripOut = pose(0.48f, -0.36f, -1.04f,  -0.78f, -0.10f, -0.62f, 0.24f, 0.94f, -0.22f, 1.0f, 0.82f);
        if (p < 0.26) return lerpPose(entry, pierce, (float) snapOut(p / 0.26));
        if (p < 0.58) return lerpPose(pierce, ripOut, (float) smooth((p - 0.26) / 0.32));
        return lerpPose(ripOut, rest, (float) smooth((p - 0.58) / 0.42));
    }

    /** R-B Shadow Shield: cleanse-break + sweeping 360 twin-shadow spin slash across low-mid plane. */
    private static Pose sampleRBSpin(double p, Pose rest) {
        Pose guard = pose(0.16f, -0.24f, -0.96f,  -0.90f, 0.16f, -0.40f,   0.18f, 0.96f, -0.22f, 1.0f, 0.94f);
        Pose spinA = pose(-0.16f, -0.22f, -1.08f, -0.45f, -0.02f, -0.89f,  0.24f, 0.96f, -0.14f, 1.0f, 1.00f);
        Pose spinB = pose(0.28f, -0.24f, -1.02f,   0.74f, 0.06f, -0.67f,   0.22f, 0.96f, 0.14f,  1.0f, 0.98f);
        Pose reset = pose(0.46f, -0.32f, -0.88f,  -0.44f, -0.06f, -0.89f,  0.24f, 0.95f, -0.18f, 1.0f, 0.54f);
        if (p < 0.20) return lerpPose(rest, guard, (float) snapOut(p / 0.20));
        if (p < 0.42) return lerpPose(guard, spinA, (float) snapOut((p - 0.20) / 0.22));
        if (p < 0.68) return lerpPose(spinA, spinB, (float) snapOut((p - 0.42) / 0.26));
        if (p < 0.84) return lerpPose(spinB, reset, (float) smooth((p - 0.68) / 0.16));
        return lerpPose(reset, rest, (float) smooth((p - 0.84) / 0.16));
    }

    /**
     * Mechanism-linked weapon inspect ("影刺·翻锋召影", 72 ticks):
     * Low-right reverse lift -> crisp horizontal palm flip -> broad curved-edge showcase with
     * clone/mark/stealth resonance shimmer -> nimble catch back to reverse guard.
     * Never lifts vertically across the centre crosshair.
     */
    private static Pose sampleInspect(double p, Pose rest, Snapshot snap, double now, boolean reduced) {
        float mechBoost = Math.min(1.0f, 0.34f + 0.18f * snap.clones()
                + (snap.markActive() ? 0.30f : 0f) + (snap.stealthActive() ? 0.18f : 0f));
        float pulse = reduced ? 0.50f : (float) (0.5 + 0.5 * Math.sin(now * (0.35 + 0.12 * snap.clones())));
        float sheenMid = Math.clamp(0.52f + mechBoost * (0.28f + 0.28f * pulse), 0.32f, 1.0f);

        Pose raise    = pose(0.36f, -0.22f, -0.84f,  -0.86f, 0.26f, -0.44f,  0.22f, 0.92f, -0.32f, 1.0f, 0.48f);
        Pose flipHalf = pose(0.28f, -0.18f, -0.86f,  -0.06f, 0.18f, -0.98f,  0.94f, 0.30f, -0.10f, 1.0f, 0.86f);
        Pose showA    = pose(0.10f, -0.15f, -0.78f,   0.88f, 0.22f, -0.42f, -0.16f, 0.96f, 0.22f,  1.0f, sheenMid);
        Pose showB    = pose(0.14f, -0.17f, -0.76f,   0.92f, 0.12f, -0.37f,  0.14f, 0.94f, 0.32f,  1.0f, sheenMid);
        Pose catchMid = pose(0.34f, -0.25f, -0.86f,   0.04f, -0.06f, -0.99f, 0.36f, 0.92f, -0.14f, 1.0f, 0.82f);
        Pose settle   = pose(0.46f, -0.31f, -0.85f,  -0.80f, 0.10f, -0.59f,  0.22f, 0.95f, -0.22f, 1.0f, 0.40f);

        if (p < 0.16) return lerpPose(rest, raise, (float) smooth(p / 0.16));
        if (p < 0.30) return lerpPose(raise, flipHalf, (float) smooth((p - 0.16) / 0.14));
        if (p < 0.44) return lerpPose(flipHalf, showA, (float) smooth((p - 0.30) / 0.14));
        if (p < 0.64) return lerpPose(showA, showB, (float) smooth((p - 0.44) / 0.20));
        if (p < 0.78) return lerpPose(showB, catchMid, (float) smooth((p - 0.64) / 0.14));
        if (p < 0.90) return lerpPose(catchMid, settle, (float) smooth((p - 0.78) / 0.12));
        return lerpPose(settle, rest, (float) smooth((p - 0.90) / 0.10));
    }

    /**
     * Converts a right-hand authored {@link Pose} into a positive-determinant model matrix in camera
     * space with exact sagittal L/R mirroring ({@code X -> -X}, orthonormal basis preserved).
     */
    public static Matrix4f modelMatrix(Pose pose, boolean left, float drawEquip) {
        float side = left ? -1f : 1f;
        Vector3f pos = new Vector3f(pose.pos().x * side, pose.pos().y, pose.pos().z);
        if (drawEquip > 1e-4f) {
            pos.y -= drawEquip * 0.48f;
            pos.z += drawEquip * 0.14f;
        }
        Vector3f shaft = new Vector3f(pose.shaft().x * side, pose.shaft().y, pose.shaft().z).normalize();
        Vector3f edgeHint = new Vector3f(pose.edge().x * side, pose.edge().y, pose.edge().z);
        // Project edgeHint orthogonal to shaft so basis is strictly orthonormal
        float dot = edgeHint.dot(shaft);
        Vector3f xAxis = edgeHint.sub(new Vector3f(shaft).mul(dot));
        if (xAxis.lengthSquared() < 1e-6f) {
            xAxis.set(Math.abs(shaft.y) < 0.9f ? new Vector3f(0, 1, 0) : new Vector3f(1, 0, 0)).cross(shaft);
        }
        xAxis.normalize();
        // Right-handed zAxis = xAxis x yAxis (det = +1 on both hands; no face culling inversion!)
        Vector3f zAxis = new Vector3f(xAxis).cross(shaft).normalize();

        return new Matrix4f(
                xAxis.x * VIEW_SCALE, xAxis.y * VIEW_SCALE, xAxis.z * VIEW_SCALE, 0f,
                shaft.x * VIEW_SCALE, shaft.y * VIEW_SCALE, shaft.z * VIEW_SCALE, 0f,
                zAxis.x * VIEW_SCALE, zAxis.y * VIEW_SCALE, zAxis.z * VIEW_SCALE, 0f,
                pos.x, pos.y, pos.z, 1f);
    }

    /** Real-time decaying camera feedback (bounded <= 0.68 deg; never freezes on hit-stop). */
    public static CameraFeedback cameraFeedback(Snapshot snap, boolean left, boolean reduced) {
        if (snap == null || reduced) return CameraFeedback.ZERO;
        float side = left ? -1f : 1f;
        float pitch = 0f, yaw = 0f, roll = 0f;
        double u = snap.progress();
        switch (snap.action()) {
            case BASIC_1 -> {
                float k = (float) pulse(u, 0.22, 0.56);
                pitch += 0.22f * k;
                yaw -= 0.26f * side * k;
                roll -= 0.30f * side * k;
            }
            case BASIC_2 -> {
                float k = (float) pulse(u, 0.28, 0.64);
                pitch += 0.38f * k;
                roll -= 0.22f * side * k;
            }
            case BASIC_3 -> {
                float k = (float) pulse(u, 0.34, 0.68);
                pitch += 0.24f * k;
                yaw += 0.34f * side * k;
                roll += 0.36f * side * k;
            }
            case Q_THROW -> {
                float k = (float) pulse(u, 0.16, 0.44);
                pitch -= 0.20f * k;
                roll -= 0.24f * side * k;
            }
            case EA_DASH, EB_DASH -> {
                float k = (float) pulse(u, 0.10, 0.60);
                pitch += 0.30f * k;
                roll += 0.34f * side * k;
            }
            case EB_RECAST -> {
                float k = (float) pulse(u, 0.08, 0.52);
                pitch -= 0.22f * k;
                roll -= 0.32f * side * k;
            }
            case RA_STRIKE -> {
                float k = (float) pulse(u, 0.04, 0.58);
                pitch += 0.52f * k;
                yaw -= 0.28f * side * k;
                roll -= 0.44f * side * k;
            }
            case RB_SPIN -> {
                float k = (float) pulse(u, 0.14, 0.72);
                roll += 0.48f * side * (float) Math.sin(u * Math.PI * 2.0) * k;
                pitch += 0.20f * k;
            }
            default -> {}
        }
        // Subtle crisp punch on authoritative melee contact
        if (snap.contactShock() > 0.01) {
            float c = (float) snap.contactShock();
            pitch += 0.22f * c;
            roll -= 0.18f * side * c;
        }
        return new CameraFeedback(
                Math.clamp(pitch, -0.68f, 0.68f),
                Math.clamp(yaw, -0.68f, 0.68f),
                Math.clamp(roll, -0.68f, 0.68f));
    }

    private static Pose pose(float px, float py, float pz,
                             float sx, float sy, float sz,
                             float ex, float ey, float ez,
                             float visibility, float sheen) {
        Vector3f shaft = new Vector3f(sx, sy, sz).normalize();
        Vector3f edge = new Vector3f(ex, ey, ez).normalize();
        return new Pose(new Vector3f(px, py, pz), shaft, edge, visibility, sheen);
    }

    public static Pose lerpPose(Pose a, Pose b, float w) {
        float t = Math.clamp(w, 0f, 1f);
        Vector3f pos = new Vector3f(a.pos()).lerp(b.pos(), t);
        Vector3f shaft = slerpDir(a.shaft(), b.shaft(), t);
        Vector3f edge = slerpDir(a.edge(), b.edge(), t);
        float vis = a.visibility() + (b.visibility() - a.visibility()) * t;
        float sheen = a.sheen() + (b.sheen() - a.sheen()) * t;
        return new Pose(pos, shaft, edge, vis, sheen);
    }

    /** Explicit spherical direction interpolation avoiding antipodal flip across the crosshair. */
    public static Vector3f slerpDir(Vector3f a, Vector3f b, float t) {
        Vector3f na = new Vector3f(a).normalize();
        Vector3f nb = new Vector3f(b).normalize();
        float dot = Math.clamp(na.dot(nb), -1f, 1f);
        if (dot > 0.9995f) {
            return na.lerp(nb, t).normalize();
        }
        if (dot < -0.995f) {
            // Antipodal: detour cleanly via forward (-Z) rather than sweeping vertically through +Y!
            Vector3f pivot = new Vector3f(0f, -0.12f, -1f).normalize();
            return t < 0.5f ? slerpDir(na, pivot, t * 2f) : slerpDir(pivot, nb, (t - 0.5f) * 2f);
        }
        float theta = (float) Math.acos(dot);
        float sinT = (float) Math.sin(theta);
        float wa = (float) Math.sin((1f - t) * theta) / sinT;
        float wb = (float) Math.sin(t * theta) / sinT;
        return na.mul(wa).add(nb.mul(wb)).normalize();
    }

    public static double smooth(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return u * u * (3.0 - 2.0 * u);
    }

    public static double snapOut(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return 1.0 - Math.pow(1.0 - u, 3.0);
    }

    public static double pulse(double u, double start, double end) {
        if (u <= start || u >= end) return 0.0;
        return Math.sin((u - start) / (end - start) * Math.PI);
    }
}
