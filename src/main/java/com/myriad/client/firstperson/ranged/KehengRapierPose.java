package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.MeleeStrokeTiming;
import com.myriad.client.firstperson.blade.ShuoRig;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Pure camera-space kinematics for Keheng's rapier (恒刻):
 * low-guard gather -> crisp forward lunge -> blade-tip pause -> wrist-roll recovery.
 * Authored for right main hand (+X right, +Y up, -Z forward) and mirrored sagittally for left hand.
 */
public final class KehengRapierPose {
    public static final float GRIP_Y = (5.7f - 8f) / 16f;
    public static final float SWORD_SCALE = 1.18f;
    public static final float ARM_ROLL = (float) Math.toRadians(22);
    public static final float BLADE_ROLL = (float) Math.toRadians(142);
    public static final float TIP_Y = (30f - 8f) / 16f;

    public static final double READY_END = 0.40;
    public static final double HIT_END = MeleeStrokeTiming.HIT;
    public static final double PAUSE_END = 2.15;
    public static final double HIT_STOP_TICKS = 1.2;
    public static final double CONTACT_OPEN = 0.35;
    public static final double CONTACT_CLOSE = 2.60;
    public static final double CANCEL_RECOVERY = 3.0;

    public record Stroke(float x, float y, float z, float aim, float roll) {
        public Stroke mix(Stroke b, double v) {
            float t = (float) Math.clamp(v, 0, 1);
            t = t * t * (3 - 2 * t);
            return new Stroke(
                    x + (b.x - x) * t,
                    y + (b.y - y) * t,
                    z + (b.z - z) * t,
                    aim + (b.aim - aim) * t,
                    roll + (b.roll - roll) * t);
        }
    }

    public static final Stroke REST = new Stroke(0f, 0f, 0f, 0f, 0f);
    /** Low-guard gather before thrusting upward into the sight line. */
    public static final Stroke READY = new Stroke(0.025f, -0.045f, 0.075f, 0.38f, -0.10f);
    /** Peak forward rapier contact point aligned toward the crosshair. */
    public static final Stroke HIT = new Stroke(-0.095f, 0.022f, -0.270f, 0.96f, 0.04f);
    /** Deliberate blade-tip pause holding the rapier point on target before retracting. */
    public static final Stroke PAUSE = new Stroke(-0.110f, 0.024f, -0.305f, 1.00f, 0.06f);
    /** Wrist-roll drop-and-clear recovery avoiding the center crosshair. */
    public static final Stroke WRIST_TURN = new Stroke(0.055f, -0.095f, -0.075f, 0.18f, -0.52f);

    public static final class Controller {
        private double start = Double.NEGATIVE_INFINITY;
        private double duration = 10.0;
        private Stroke entry = REST;
        private Stroke entryVelocity = REST;
        private double cancelAt = Double.NEGATIVE_INFINITY;
        private Stroke cancelPose = REST;

        private double hitStopStart = Double.NEGATIVE_INFINITY;
        private boolean hitStopConsumed;
        private long latestContactStamp = Long.MIN_VALUE;
        private long pendingContactStamp = Long.MIN_VALUE;

        public void clear() {
            start = cancelAt = hitStopStart = Double.NEGATIVE_INFINITY;
            entry = entryVelocity = cancelPose = REST;
            hitStopConsumed = false;
            pendingContactStamp = Long.MIN_VALUE;
        }

        public void resetAll() {
            clear();
            latestContactStamp = Long.MIN_VALUE;
        }

        public void attack(double now, float attackStrengthDelay) {
            entry = sample(now);
            Stroke prior = sample(now - 0.02);
            entryVelocity = new Stroke(
                    (entry.x - prior.x) * 50f,
                    (entry.y - prior.y) * 50f,
                    (entry.z - prior.z) * 50f,
                    (entry.aim - prior.aim) * 50f,
                    (entry.roll - prior.roll) * 50f);
            start = now;
            cancelAt = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopConsumed = false;
            pendingContactStamp = Long.MIN_VALUE;
            duration = MeleeStrokeTiming.recovery(attackStrengthDelay);
        }

        public void interrupt(double now) {
            if (!isStrokeActive(now)) return;
            cancelPose = sample(now);
            cancelAt = now;
            start = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopConsumed = false;
            pendingContactStamp = Long.MIN_VALUE;
            if (latestContactStamp < Long.MAX_VALUE / 2) {
                latestContactStamp = Math.max(latestContactStamp, (long) Math.floor(now));
            }
        }

        /** Confirmed server basic-hit receipt; strictly fenced to the active stroke window. */
        public boolean contact(long serverTick, double now) {
            if (serverTick <= latestContactStamp || !Double.isFinite(start)) return false;
            double rawAge = now - start;
            if (rawAge < 0 || rawAge > CONTACT_CLOSE + HIT_STOP_TICKS) return false;
            if (hitStopConsumed) return false;
            if (rawAge < CONTACT_OPEN) {
                pendingContactStamp = Math.max(pendingContactStamp, serverTick);
                return true;
            }
            latestContactStamp = serverTick;
            hitStopStart = now;
            hitStopConsumed = true;
            pendingContactStamp = Long.MIN_VALUE;
            return true;
        }

        public boolean isStrokeActive(double now) {
            return Double.isFinite(start) && now >= start && effectiveAge(now) < duration;
        }

        public boolean isActive(double now) {
            return isStrokeActive(now) || (Double.isFinite(cancelAt) && now >= cancelAt && now < cancelAt + CANCEL_RECOVERY);
        }

        public boolean isHitStopped(double now) {
            return Double.isFinite(hitStopStart) && now >= hitStopStart && now < hitStopStart + HIT_STOP_TICKS;
        }

        public double effectiveAge(double now) {
            if (!Double.isFinite(start)) return Double.POSITIVE_INFINITY;
            double rawAge = now - start;
            if (rawAge < 0) return rawAge;
            if (!hitStopConsumed && pendingContactStamp > latestContactStamp && rawAge >= CONTACT_OPEN && rawAge <= CONTACT_CLOSE) {
                latestContactStamp = pendingContactStamp;
                hitStopStart = now;
                hitStopConsumed = true;
                pendingContactStamp = Long.MIN_VALUE;
            }
            if (!Double.isFinite(hitStopStart) || now <= hitStopStart) return rawAge;
            double frozen = Math.min(HIT_STOP_TICKS, now - hitStopStart);
            return rawAge - frozen;
        }

        public Stroke sample(double now) {
            if (Double.isFinite(cancelAt) && now >= cancelAt && now < cancelAt + CANCEL_RECOVERY) {
                return cancelPose.mix(REST, (now - cancelAt) / CANCEL_RECOVERY);
            }
            double age = effectiveAge(now);
            if (!Double.isFinite(age) || age < 0 || age >= duration) return REST;
            if (age < READY_END) {
                double t = age / READY_END;
                double carry = READY_END * t * (1 - t) * (1 - t);
                Stroke base = entry.mix(READY, t);
                return new Stroke(
                        (float) (base.x + entryVelocity.x * carry),
                        (float) (base.y + entryVelocity.y * carry),
                        (float) (base.z + entryVelocity.z * carry),
                        (float) (base.aim + entryVelocity.aim * carry),
                        (float) (base.roll + entryVelocity.roll * carry));
            }
            if (age < HIT_END) {
                return READY.mix(HIT, (age - READY_END) / (HIT_END - READY_END));
            }
            if (age < PAUSE_END) {
                return HIT.mix(PAUSE, (age - HIT_END) / (PAUSE_END - HIT_END));
            }
            double recoverySpan = Math.max(0.5, duration - PAUSE_END);
            double t = (age - PAUSE_END) / recoverySpan;
            return t < 0.34
                    ? PAUSE.mix(WRIST_TURN, t / 0.34)
                    : WRIST_TURN.mix(REST, (t - 0.34) / 0.66);
        }
    }

    private KehengRapierPose() {}

    public static Matrix4f wristMatrix(boolean left, Stroke stab, Matrix4f bodyWrist, float thrust, float aimingTurn) {
        int side = left ? -1 : 1;
        return new Matrix4f()
                .translation(
                        side * (0.56f + stab.x - 0.14f * thrust),
                        -0.42f + stab.y + 0.04f * thrust,
                        -1.22f + stab.z - 0.15f * thrust)
                .mul(bodyWrist)
                .rotateY(-aimingTurn)
                .rotateZ(side * stab.roll);
    }

    public static Matrix4f itemMatrix(boolean left, Stroke stab, Matrix4f wrist, float thrust) {
        int side = left ? -1 : 1;
        Vector3f axis = new Vector3f(-side * 0.13f, 0.25f, -0.96f)
                .lerp(new Vector3f(-side * 0.23f, 0.13f, -0.96f), Math.max(thrust, stab.aim));
        Matrix4f blade = ShuoRig.basis(new Vector3f(), axis, new Vector3f(1, 0, 0), false)
                .rotateY(side * BLADE_ROLL)
                .scale(SWORD_SCALE)
                .translate(0, -GRIP_Y, 0);
        return new Matrix4f(wrist).mul(blade);
    }

    public static Vector3f tipPosition(Matrix4f item) {
        return item.transformPosition(new Vector3f(0, TIP_Y, 0));
    }

    public static Vector3f gripPosition(Matrix4f wrist) {
        return wrist.transformPosition(new Vector3f());
    }

    // =========================================================================
    // Extended ADR 0009 first-person kinematics: sprint low-carry, true draw-equip,
    // and full-kit skill poses driven by KehengRapierPoseTracker.
    // =========================================================================

    public static final double DRAW_DURATION = 5.5;

    public record SkillOverlay(
            float dx, float dy, float dz,
            float axisX, float axisY, float axisZ,
            float rollRad, float bladeRollDeltaRad, float support) {
        public static final SkillOverlay ZERO = new SkillOverlay(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);

        public SkillOverlay scale(float w) {
            return new SkillOverlay(dx * w, dy * w, dz * w, axisX * w, axisY * w, axisZ * w,
                    rollRad * w, bladeRollDeltaRad * w, support * w);
        }

        public SkillOverlay lerp(SkillOverlay b, float t) {
            float u = Math.clamp(t, 0f, 1f);
            return new SkillOverlay(
                    dx + (b.dx - dx) * u,
                    dy + (b.dy - dy) * u,
                    dz + (b.dz - dz) * u,
                    axisX + (b.axisX - axisX) * u,
                    axisY + (b.axisY - axisY) * u,
                    axisZ + (b.axisZ - axisZ) * u,
                    rollRad + (b.rollRad - rollRad) * u,
                    bladeRollDeltaRad + (b.bladeRollDeltaRad - bladeRollDeltaRad) * u,
                    support + (b.support - support) * u);
        }
    }

    /** Shared 16-tick FOLLOW clock. Five alternating wrists, draw back, then drop on tick 15.
     * Only the server contact draws a blade on the target. This pose never predicts damage. */
    record Cuts(float sweep, float reach, float gather, float finish) {}
    static Cuts cuts(double u) {
        double tick = 16 * Math.clamp(u, 0, 1);
        float early = (float)(KehengRapierPoseTracker.smooth(tick / .85)
                * (1 - KehengRapierPoseTracker.smooth((tick - 8.6) / 2.4)));
        float side = (float)Math.cos((tick - .65) * Math.PI / 2) * early;
        float draw = (float)(KehengRapierPoseTracker.smooth((tick - 8.5) / 4)
                * (1 - KehengRapierPoseTracker.smooth((tick - 12.5) / 2.5)));
        float last = (float)KehengRapierPoseTracker.smooth((tick - 12.5) / 2.5);
        return new Cuts(side, early, draw, last);
    }

    /** Same handedness and phase as the rapier. Preserve the existing inspect approach. */
    static Matrix4f watchFrame(int side, KehengRapierPoseTracker.Snapshot snap, float bring,
                               double sprint, boolean reduced) {
        double u = snap.active() ? snap.actionProgress() : 0;
        float beat = (float)Math.sin(Math.PI*u);
        float lift=0, turn=0, roll=0;
        switch(snap.action()) {
            case Q_THRUST -> { lift=.08f*beat; turn=.8f*beat; }
            case EA_BOUNDARY -> {
                var cuts=cuts(u);
                lift=.09f*cuts.reach+.15f*cuts.gather+.045f*cuts.finish;
                roll=.12f*cuts.sweep-.36f*cuts.gather+.19f*cuts.finish;
                turn=.24f*cuts.reach;
            }
            case EB_CLOSE -> { lift=.1f*beat; roll=-.44f*beat; }
            case RA_DOME -> { bring=Math.max(bring,beat); roll=-.57f*beat; }
            case RB_WINDUP -> lift=.19f*(float)KehengRapierPoseTracker.smooth(u);
            case RB_LINE -> lift=.19f*(float)(1-KehengRapierPoseTracker.smooth(u/.3));
            default -> {}
        }
        float weight=reduced?.4f:1;
        float sway=reduced?0:(float)Math.sin(snap.clockTicks()*.13)*.009f;
        float scale=.175f+.093f*bring+.10f*lift*weight;
        return new Matrix4f().translation(-side*(.355f-.125f*bring-.51f*lift*weight),
                        -.167f+.135f*bring+sway+lift*weight,-.73f)
                .rotateY(side*(.22f+turn*weight)).rotateX(-.18f-(float)sprint*.35f)
                .rotateZ(side*roll*weight).scale(scale);
    }

    public record FirstPersonFrame(Matrix4f wrist, Matrix4f item, Vector3f palm, float supportWeight) {}

    /**
     * Pure-math equip raise envelope: only eases on an actual slot/arm/owner/world switch,
     * never on vanilla attack/use cooldown recovery (preventing post-attack sinking &amp; float-up).
     */
    public static float computeDrawEquip(double now, double startTick, float initialDrop, boolean active) {
        if (active || !Double.isFinite(startTick) || initialDrop <= 1e-4f) return 0f;
        double age = now - startTick;
        if (age < 0.0) return Math.clamp(initialDrop, 0f, 1f);
        if (age >= DRAW_DURATION) return 0f;
        double u = age / DRAW_DURATION;
        double eased = u * u * (3.0 - 2.0 * u);
        return (float) (Math.clamp(initialDrop, 0f, 1f) * (1.0 - eased));
    }

    /** Pure-math skill overlay authored in right-hand camera space (+X right, +Y up, -Z forward). */
    public static SkillOverlay sampleSkillOverlay(KehengRapierPoseTracker.Action action, double p, double clock, boolean reduced) {
        double u = Math.clamp(p, 0.0, 1.0);
        return switch (action) {
            case Q_WINDUP -> {
                float w = (float) KehengRapierPoseTracker.smooth(u / 0.55);
                yield new SkillOverlay(0.05f, -0.06f, 0.14f, 0.08f, -0.10f, 0.02f, -0.20f, -0.14f, 0.36f).scale(w);
            }
            case Q_THRUST -> threeBeatSkill(
                    new SkillOverlay(.08f, -.025f, .06f, .28f, -.06f, .02f, -.22f, -.10f, .42f),
                    new SkillOverlay(-.24f, .015f, -.16f, -.42f, -.12f, .04f, .28f, .30f, .62f),
                    u, .10, .52);
            case Q_CALIBRATE -> threeBeatSkill(
                    new SkillOverlay(0.02f, 0.04f, -0.04f, 0.06f, 0.14f, 0.06f, -0.24f, 0.38f, 0.22f),
                    new SkillOverlay(0.06f, -0.04f, -0.02f, 0.12f, 0.08f, 0.04f, -0.40f, 0.62f, 0.16f),
                    u, 0.24, 0.58);
            case W_STEP -> {
                float env = (float) (KehengRapierPoseTracker.smooth(u / 0.20)
                        * (1.0 - KehengRapierPoseTracker.smooth((u - 0.68) / 0.32)));
                yield new SkillOverlay(0.16f, -0.14f, 0.16f, -0.26f, -0.22f, 0.08f, -0.36f, -0.22f, 0.12f).scale(env);
            }
            case W_RELAX -> new SkillOverlay(0.08f, -0.06f, 0.06f, -0.10f, -0.08f, 0.04f, -0.16f, -0.10f, 0.08f)
                    .scale((float) (1.0 - KehengRapierPoseTracker.smooth(u)));
            case EA_AIM -> {
                float w = (float) KehengRapierPoseTracker.smooth(Math.min(1.0, u / 0.22));
                yield new SkillOverlay(-0.04f, -0.07f, -0.06f, 0.06f, -0.12f, 0.02f, 0.14f, -0.12f, 0.54f).scale(w);
            }
            case EA_BOUNDARY -> {
                var k=cuts(u);
                float cross=k.sweep*(reduced?.42f:1);
                yield new SkillOverlay(.09f*cross-.10f*k.reach-.16f*k.finish,
                        .055f*cross+.15f*k.gather-.08f*k.finish, -.16f*k.reach+.08f*k.gather-.25f*k.finish,
                        .23f*cross-.09f*k.reach-.21f*k.finish, -.12f*cross+.34f*k.gather-.36f*k.finish,
                        .05f*k.reach, -.22f*cross+.30f*k.finish, .38f*cross-.4f*k.gather, .6f*k.reach+.82f*k.gather);
            }
            case EB_WINDUP -> {
                float w = (float) KehengRapierPoseTracker.smooth(u / 0.50);
                yield new SkillOverlay(-0.05f, 0.10f, 0.02f, 0.12f, 0.38f, 0.18f, -0.22f, 0.28f, 0.58f).scale(w);
            }
            case EB_CLOSE -> threeBeatSkill(
                    new SkillOverlay(-0.04f, 0.08f, -0.04f, 0.10f, 0.22f, 0.10f, -0.18f, 0.22f, 0.52f),
                    new SkillOverlay(-0.14f, -0.06f, -0.16f, -0.22f, -0.14f, 0.08f, 0.38f, 0.52f, 0.42f),
                    u, 0.22, 0.58);
            case RA_AIM -> {
                float w = (float) KehengRapierPoseTracker.smooth(Math.min(1.0, u / 0.22));
                yield new SkillOverlay(-0.04f, 0.06f, -0.05f, 0.08f, 0.24f, 0.10f, -0.12f, -0.10f, 0.62f).scale(w);
            }
            case RA_DOME -> threeBeatSkill(
                    new SkillOverlay(0.02f, -0.04f, 0.06f, 0.10f, 0.12f, 0.06f, -0.16f, -0.12f, 0.60f),
                    new SkillOverlay(-0.06f, 0.22f, -0.14f, 0.10f, 0.58f, 0.34f, -0.28f, 0.30f, 0.96f),
                    u, 0.22, 0.62);
            case RB_WINDUP -> {
                float lock = (float) KehengRapierPoseTracker.smooth(u / 0.28);
                float tension = (float) KehengRapierPoseTracker.smooth(u);
                float microVib = reduced ? 0f : (float) (Math.sin(clock * 1.9) * 0.005 * tension);
                yield new SkillOverlay(
                        -0.11f - 0.02f * tension + microVib,
                        0.09f + 0.03f * tension,
                        0.12f + 0.04f * tension,
                        -0.12f,
                        -0.14f,
                        -0.02f,
                        -0.12f + 0.04f * tension,
                        -0.28f + 0.08f * tension,
                        0.82f + 0.14f * tension).scale(lock);
            }
            case RB_LINE -> new SkillOverlay(-.13f,.12f,.16f,-.12f,-.14f,-.02f,-.08f,-.20f,.96f)
                    .scale(1-(float)KehengRapierPoseTracker.smooth(u/.3));
            case ACCENT_ECHO -> threeBeatSkill(
                    SkillOverlay.ZERO,
                    new SkillOverlay(0.01f, 0.03f, -0.04f, 0.04f, 0.08f, 0.02f, -0.14f, 0.24f, 0.18f),
                    u, 0.20, 0.55);
            case ACCENT_SHIELD -> threeBeatSkill(
                    SkillOverlay.ZERO,
                    new SkillOverlay(-0.04f, 0.05f, -0.02f, 0.06f, 0.10f, 0.04f, -0.18f, -0.10f, 0.56f),
                    u, 0.20, 0.56);
            default -> SkillOverlay.ZERO;
        };
    }

    private static SkillOverlay threeBeatSkill(SkillOverlay windup, SkillOverlay peak, double u, double tWind, double tPeak) {
        if (u < tWind) {
            return SkillOverlay.ZERO.lerp(windup, (float) KehengRapierPoseTracker.smooth(u / tWind));
        }
        if (u < tPeak) {
            return windup.lerp(peak, (float) KehengRapierPoseTracker.smooth((u - tWind) / (tPeak - tWind)));
        }
        return peak.lerp(SkillOverlay.ZERO, (float) KehengRapierPoseTracker.smooth((u - tPeak) / (1.0 - tPeak)));
    }

    /**
     * Pure-math complete first-person rapier frame composer combining:
     * base stroke ({@link Stroke}), full-kit skill overlay, smooth low-carry sprint stance,
     * true switch draw-equip drop, echo resonance, and sagittal left-hand mirroring.
     */
    public static FirstPersonFrame sampleFirstPerson(
            boolean left,
            Stroke stab,
            KehengRapierPoseTracker.Snapshot snap,
            double sprintWeight,
            float drawEquip,
            boolean reduced) {
        int side = left ? -1 : 1;

        // Resolve smooth skill overlay (excluding BASIC_THRUST which is driven by Controller's Stroke).
        SkillOverlay skill = SkillOverlay.ZERO;
        if (snap != null) {
            SkillOverlay cur = (snap.active() && snap.action() != KehengRapierPoseTracker.Action.BASIC_THRUST)
                    ? sampleSkillOverlay(snap.action(), snap.actionProgress(), snap.clockTicks(), reduced)
                    : SkillOverlay.ZERO;
            if (snap.blendAlpha() < 0.999
                    && snap.previousAction() != KehengRapierPoseTracker.Action.NONE
                    && snap.previousAction() != KehengRapierPoseTracker.Action.BASIC_THRUST) {
                SkillOverlay prev = sampleSkillOverlay(snap.previousAction(), snap.previousProgress(), snap.clockTicks(), reduced);
                skill = prev.lerp(cur, (float) snap.blendAlpha());
            } else {
                skill = cur;
            }
        }

        // Smooth streamlined low-carry sprint stance: drops grip outward-right & angles needle low-forward
        // so the center sightline stays wide open and sprint-to-attack blends seamlessly.
        float sw = (float) KehengRapierPoseTracker.smooth(Math.clamp(sprintWeight, 0.0, 1.0));
        float stride = (snap != null && !reduced) ? (float) Math.sin(snap.walkPos() * 0.6662f) * Math.min(1f, snap.walkSpeed()) : 0f;
        float sprintDx = (0.14f + 0.016f * stride) * sw;
        float sprintDy = (-0.15f + 0.014f * Math.abs(stride)) * sw;
        float sprintDz = (0.10f - 0.018f * stride) * sw;
        float sprintRoll = (-0.28f - 0.04f * stride) * sw;

        // A pending echo adds a subtle horological resonance lift when not sprinting.
        float followLift = (snap != null && snap.followField())
                ? (1f - sw) * (0.022f + (reduced ? 0f : 0.008f * (float) Math.sin(snap.clockTicks() * 0.24)))
                : 0f;

        // True switch draw-equip drop (zero after attack/skill recovery).
        float dropY = -0.34f * drawEquip;
        float dropZ = 0.14f * drawEquip;
        float dropRoll = -0.32f * drawEquip;

        float aimTurn = snap != null ? snap.aimTurnRad() : 0f;

        Matrix4f wrist = new Matrix4f()
                .translation(
                        side * (0.56f + stab.x + skill.dx + sprintDx),
                        -0.42f + stab.y + skill.dy + sprintDy + followLift + dropY,
                        -1.22f + stab.z + skill.dz + sprintDz + dropZ)
                .rotateY(-aimTurn)
                .rotateZ(side * (stab.roll + skill.rollRad + sprintRoll + dropRoll));

        // Base rapier axis -> attack aim -> sprint low-angle -> skill axis.
        Vector3f baseAxis = new Vector3f(-side * 0.13f, 0.25f, -0.96f)
                .lerp(new Vector3f(-side * 0.23f, 0.13f, -0.96f), stab.aim);
        if (sw > 1e-4f) {
            baseAxis.lerp(new Vector3f(-side * 0.34f, -0.05f, -0.93f), sw);
        }
        baseAxis.add(side * skill.axisX, skill.axisY, skill.axisZ);
        if (baseAxis.lengthSquared() < 1e-6f) {
            baseAxis.set(-side * 0.13f, 0.25f, -0.96f);
        } else {
            baseAxis.normalize();
        }

        Matrix4f blade = ShuoRig.basis(new Vector3f(), baseAxis, new Vector3f(1, 0, 0), false)
                .rotateY(side * (BLADE_ROLL + skill.bladeRollDeltaRad - 0.22f * sw))
                .scale(SWORD_SCALE)
                .translate(0, -GRIP_Y, 0);
        Matrix4f item = new Matrix4f(wrist).mul(blade);
        Vector3f palm = gripPosition(wrist);
        return new FirstPersonFrame(wrist, item, palm, Math.clamp(skill.support, 0f, 1f));
    }
}
