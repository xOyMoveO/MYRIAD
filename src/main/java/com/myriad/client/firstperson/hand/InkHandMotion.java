package com.myriad.client.firstperson.hand;

import net.minecraft.world.phys.Vec3;

import static com.myriad.character.skills.xuanchen.InkCastAnimation.*;

public final class InkHandMotion {
    public record Pose(Vec3 grip, Vec3 axis, Vec3 palm, double twist, double palmRoll) {
        Pose mix(Pose next, double t) {
            return new Pose(grip.lerp(next.grip, t), axis.lerp(next.axis, t), palm.lerp(next.palm, t),
                    twist + (next.twist - twist) * t, palmRoll + (next.palmRoll - palmRoll) * t);
        }
    }

    private record Action(Pose ready, Pose cast, Pose end, double wind, double hold, double duration) {}
    private record Clip(int ability, int phase, double start, double expires, Pose from,
                        double sampledAt, double prior, double progress) {}

    private static final Vec3 HIDDEN = new Vec3(-.67, -1.31, -.89);
    private static final double SETTLE = 3.6;
    public static final Pose IDLE = new Pose(new Vec3(.56, -.58, -1.11), new Vec3(.29, .78, -.55), HIDDEN, -.28, 0);
    /** Scholarly brisk sprint low-carry: angled cleanly outward-right so the crosshair & lane sightlines stay wide open. */
    public static final Pose SPRINT_POSE = new Pose(new Vec3(.69, -.72, -1.00), new Vec3(.48, .66, -.58), HIDDEN, -.50, 0);

    private static Pose p(double x, double y, double z, double sx, double sy, double sz,
                          double lx, double ly, double lz, double turn, double palm) {
        return new Pose(new Vec3(x, y, z), new Vec3(sx, sy, sz), new Vec3(lx, ly, lz), turn, palm);
    }

    private static final Pose BIND_DRAW = p(.62,-.61,-1.02,.30,.63,-.71, -.46,-.54,-1.02, -.52,-.3);
    private static final Pose BIND_CAST = p(.46,-.57,-1.37,.27,.43,-.86, -.18,-.36,-1.56, -.44,.2);

    private static final Pose SHIELD_HOLD = p(.55,-.46,-1.14,.22,.89,-.40, -.39,-.45,-1.16, -.20,1.1);
    private static final Pose SHIELD_SEND = p(.53,-.45,-1.17,.23,.88,-.41, -.26,-.32,-1.56, -.26,1.75);
    private static final Pose SHIELD_SELF = p(.54,-.47,-1.08,.27,.84,-.47, -.08,-.57,-.94, -.44,-.55);

    private static final Pose GATE_AIM = p(.52,-.43,-1.14,.14,.94,-.31, -.35,-.39,-1.38, -.42,.65);
    private static final Pose GATE_PUSH = p(.66,-.41,-1.19,.28,.92,-.27, -.58,-.33,-1.48, -.40,1.7);

    private static final Pose GUARD_AIM = p(.54,-.59,-1.03,.30,.67,-.68, -.44,-.43,-1.36, -.56,1.6);
    private static final Pose GUARD_PRESS = p(.54,-.65,-1.10,.32,.60,-.73, -.31,-.63,-1.36, -.62,-.75);

    private static final Pose ARRAY_BEGIN = p(.56,-.52,-1.11,-.20,.58,-.79, -.40,-.57,-1.16, -.58,.4);
    private static final Pose ARRAY_GATHER = p(.38,-.49,-1.19,-.35,.44,-.83, -.14,-.46,-1.30, -.74,.92);
    private static final Pose ARRAY_OPEN = p(.70,-.41,-1.20,.50,.77,-.40, -.68,-.38,-1.45, -.12,1.8);

    private static final Pose LOCK_AIM = p(.61,-.60,-1.05,.33,.58,-.74, -.59,-.42,-1.38, -.62,.1);
    private static final Pose LOCK_BAR = p(.61,-.61,-1.09,.33,.55,-.77, -.16,-.44,-1.40, -.60,.15);
    private static final Pose LOCK_FOLD = p(.60,-.62,-1.07,.35,.54,-.76, -.26,-.63,-1.16, -.68,-.9);

    private static final Action BIND = new Action(BIND_DRAW, BIND_CAST, BIND_CAST, 1.15, 2.25, 8);
    private static final Action SEND = new Action(SHIELD_HOLD, SHIELD_SEND, SHIELD_SEND, 1.35, 3.4, 8.5);
    private static final Action SELF_SEND = new Action(SHIELD_HOLD, SHIELD_SELF, SHIELD_SELF, 1.25, 3.15, 8);
    private static final Action GATE = new Action(GATE_AIM, GATE_PUSH, GATE_PUSH, 1.25, 3.65, 9);
    private static final Action GUARD = new Action(GUARD_AIM, GUARD_PRESS, GUARD_PRESS, 1.30, 3.35, 10);
    private static final Action ARRAY = new Action(ARRAY_GATHER, ARRAY_OPEN, ARRAY_OPEN, 1.40, 4, 10);
    private static final Action LOCK = new Action(LOCK_AIM, LOCK_BAR, LOCK_FOLD, 1.15, 3.85, 11);

    private static final Action[] BASICS = {
        new Action(
            p(.58,-.46,-1.05,.28,.85,-.45, -.43,-.54,-1.09, -.32,-.2),
            p(.52,-.55,-1.35,.22,.56,-.80, -.29,-.42,-1.46, -.28,.36),
            p(.57,-.51,-1.08,.28,.79,-.55, -.37,-.50,-1.32, -.32,.55), 1.25, 2.65, 6.2),
        new Action(
            p(.61,-.46,-1.04,.32,.84,-.44, -.60,-.46,-1.16, -.52,.32),
            p(.47,-.62,-1.24,.04,.55,-.83, -.18,-.44,-1.46, -.64,.54),
            p(.59,-.50,-1.07,.29,.80,-.52, -.24,-.50,-1.37, -.52,-.15), 1.35, 2.80, 6.8),
        new Action(
            p(.58,-.47,-1.04,.30,.83,-.47, -.46,-.67,-1.16, -.36,1.30),
            p(.62,-.63,-1.26,.45,.51,-.73, -.28,-.40,-1.54, -.62,1.88),
            p(.59,-.66,-1.16,.36,.64,-.68, -.34,-.45,-1.41, -.44,1.32), 1.40, 3.05, 7.5)
    };
    private static final int PREPARE = -1;
    public static final double INSPECT_DURATION = 68.0;
    private record InspectKey(double t, Pose pose) {}
    // 「玄阵 · 展幡点印」: present talisman face -> twin calligraphy arcs & seal inscription -> scholarly 360 twirl -> crisp stamp settle.
    private static final InspectKey[] INSPECT_KEYS = {
            new InspectKey(0.00, IDLE),
            new InspectKey(0.14, p(.49, -.44, -1.00, .14, .88, -.45, -.67, -1.31, -.89, .14, 0)),
            new InspectKey(0.28, p(.45, -.42, -.98, .06, .86, -.51, -.67, -1.31, -.89, .38, 0)),
            new InspectKey(0.42, p(.53, -.42, -1.01, .22, .87, -.44, -.67, -1.31, -.89, -.18, 0)),
            new InspectKey(0.52, p(.49, -.46, -1.04, .32, .84, -.44, -.67, -1.31, -.89, 2.75, 0)),
            new InspectKey(0.64, p(.54, -.49, -1.08, .18, .90, -.39, -.67, -1.31, -.89, 5.95, 0)),
            new InspectKey(0.75, p(.54, -.64, -1.12, .14, .95, -.28, -.67, -1.31, -.89, -.24, 0)),
            new InspectKey(0.86, p(.55, -.54, -1.11, .24, .84, -.49, -.67, -1.31, -.89, -.30, 0)),
            new InspectKey(1.00, IDLE)
    };

    private Clip clip;
    private int combo = -1;
    private double fired = Double.NEGATIVE_INFINITY;
    private double notified = Double.NEGATIVE_INFINITY;
    private double inspectStart = Double.NEGATIVE_INFINITY;
    private int flashAbility = -1;

    public void reset() {
        clip = null;
        combo = -1;
        fired = notified = inspectStart = Double.NEGATIVE_INFINITY;
        flashAbility = -1;
    }

    public boolean inspecting(double now) {
        return Double.isFinite(now) && Double.isFinite(inspectStart)
                && now >= inspectStart && now < inspectStart + INSPECT_DURATION
                && (clip == null || now >= clip.expires);
    }

    public double inspectProgress(double now) {
        if (!inspecting(now)) return 0.0;
        return (now - inspectStart) / INSPECT_DURATION;
    }

    public boolean inspect(double now) {
        if (!Double.isFinite(now) || active(now) || expiredHold(now)) return false;
        inspectStart = now;
        return true;
    }

    public void cancelInspect(double now) {
        if (!inspecting(now)) return;
        Pose from = pose(now);
        inspectStart = Double.NEGATIVE_INFINITY;
        clip = new Clip(0, STOP, now, now + SETTLE, from, now, 0, 0);
    }

    public void prepare(int ability, double now, double cadence) {
        if (active(now) && !inspecting(now) && clip != null && clip.phase != STOP) return;
        int slot = ability == 0 ? 8 + next(now, cadence) : ability;
        if (slot != 2 && slot != 3 && slot < 8) return;
        Pose entry = pose(now);
        inspectStart = Double.NEGATIVE_INFINITY;
        clip = new Clip(slot, PREPARE, now, now + 4.5, entry, now, 0, 0);
    }

    public void cue(int ability, int phase, double now, int life, double progress, double cadence) {
        if (phase == ACTIVATE) {
            if (!active(now) || clip.ability == ability) {
                notified = now;
                flashAbility = ability;
            }
            return;
        }
        if (phase == STOP) {
            if (active(now) && clip.ability == ability && (clip.phase == AIM || clip.phase == WINDUP)) settle(now);
            return;
        }
        if (phase == BASIC) {
            combo = next(now, cadence);
            fired = now;
            ability = 8 + combo;
        }
        Pose entry = pose(now);
        inspectStart = Double.NEGATIVE_INFINITY;
        if (phase == AIM || phase == WINDUP) {
            boolean refreshing = active(now) && clip.phase == phase && clip.ability == ability;
            double begin = refreshing ? clip.start : now;
            double prior = refreshing ? progress(now) : 0;
            clip = new Clip(ability, phase, begin, now + life, refreshing ? clip.from : entry, now, prior, progress);
            return;
        }
        var action = action(ability, phase);
        if (action == null) return;
        boolean fromCurrent = active(now) && (clip.ability == ability || clip.phase == STOP) || expiredHold(now);
        if (!fromCurrent && phase != BASIC) entry = entry.mix(action.ready, .80);
        clip = new Clip(ability, phase, now, now + action.duration, entry, now, 0, 0);
    }

    public void abort(double now) {
        if (inspecting(now)) {
            cancelInspect(now);
            flashAbility = -1;
            notified = Double.NEGATIVE_INFINITY;
            return;
        }
        if (active(now) && clip != null && clip.phase != STOP) settle(now);
        flashAbility = -1;
        notified = Double.NEGATIVE_INFINITY;
    }

    private void settle(double now) {
        clip = new Clip(clip.ability, STOP, now, now + SETTLE, pose(now), now, 0, 0);
    }

    public boolean active(double now) { return (clip != null && now >= clip.start && now < clip.expires) || inspecting(now); }
    public int phase(double now) { return clip != null && now >= clip.start && now < clip.expires ? clip.phase : STOP; }
    public int ability(double now) { return clip != null && now >= clip.start && now < clip.expires ? clip.ability : -1; }
    public int combo() { return combo; }
    public int flashAbility() { return flashAbility; }
    public double age(double now) { return clip != null && now >= clip.start && now < clip.expires ? now - clip.start : -1; }
    public double flashAge(double now) { return now - notified; }

    public double progress(double now) {
        if (clip == null || now < clip.start || now >= clip.expires || clip.phase != WINDUP) return 0;
        return sampledProgress(now);
    }

    private double sampledProgress(double now) {
        double sinceLast = now - clip.sampledAt;
        return clip.prior + (clip.progress - clip.prior) * Math.clamp(sinceLast * .5, 0, 1);
    }

    private boolean expiredHold(double now) {
        return clip != null && now >= clip.expires && now < clip.expires + SETTLE
                && (clip.phase == AIM || clip.phase == WINDUP);
    }

    private Pose heldPose(double now) {
        double age = now - clip.start;
        if (clip.phase == AIM) return ease(clip.from, action(clip.ability, RELEASE).ready, age / 2.4);
        Pose gather = ease(ARRAY_BEGIN, ARRAY_GATHER, sampledProgress(now));
        return ease(clip.from, gather, age / 2);
    }

    public Pose pose(double now) {
        if (inspecting(now)) {
            double u = (now - inspectStart) / INSPECT_DURATION;
            for (int i = 1; i < INSPECT_KEYS.length; i++) {
                if (u <= INSPECT_KEYS[i].t) {
                    return ease(INSPECT_KEYS[i - 1].pose, INSPECT_KEYS[i].pose,
                            (u - INSPECT_KEYS[i - 1].t) / (INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t));
                }
            }
            return IDLE;
        }
        if (expiredHold(now)) return ease(heldPose(clip.expires), IDLE, (now - clip.expires) / SETTLE);
        if (clip == null || now < clip.start || now >= clip.expires) return IDLE;
        double age = now - clip.start;
        if (clip.phase == AIM || clip.phase == WINDUP) return heldPose(now);
        if (clip.phase == STOP) return ease(clip.from, IDLE, age / SETTLE);
        var action = action(clip.ability, clip.phase);
        if (clip.phase == PREPARE) {
            Pose ready = ease(clip.from, action.ready, age / 1.15);
            return ease(ready, IDLE, (age - 2.4) / 2.1);
        }
        if (clip.phase == BASIC) {
            double lift = action.wind * .38;
            if (age <= lift) return ease(clip.from, action.ready, age / lift);
            if (age <= action.wind) return ease(action.ready, action.cast, (age - lift) / (action.wind - lift));
        } else if (age <= action.wind) {
            return ease(clip.from, action.cast, age / action.wind);
        }
        if (age <= action.hold) return ease(action.cast, action.end, (age - action.wind) / (action.hold - action.wind));
        return ease(action.end, IDLE, (age - action.hold) / (action.duration - action.hold));
    }

    private int next(double now, double cadence) {
        return now - fired > Math.max(28, cadence + 14) ? 0 : (combo + 1) % 3;
    }

    private static Pose ease(Pose from, Pose to, double amount) {
        double t = Math.clamp(amount, 0, 1);
        return from.mix(to, t * t * (3 - 2 * t));
    }

    /**
     * Pure-math sprint low-carry & sprint-to-action smooth blend overlay for live first-person rendering.
     * Preserves exact {@link #pose(double)} behavior when {@code sprintWeight == 0} and {@code sprintEntryResidual == 0}.
     */
    public static Pose applySprintOverlay(
            Pose basePose, double sprintWeight, double sprintEntryResidual,
            double walkPhase, double walkSpeed, boolean reduced) {
        double w = Math.clamp(Math.max(sprintWeight, sprintEntryResidual), 0.0, 1.0);
        if (w <= 1e-4) return basePose;
        double sw = w * w * (3.0 - 2.0 * w);
        double cadence = reduced ? 0.0 : Math.min(1.0, Math.max(0.0, walkSpeed));
        double bobX = Math.sin(walkPhase) * 0.022 * cadence * sw;
        double bobY = -Math.abs(Math.cos(walkPhase)) * 0.026 * cadence * sw;
        double tiltRoll = Math.sin(walkPhase) * 0.055 * cadence * sw;
        Pose sprintFrame = new Pose(
                SPRINT_POSE.grip().add(bobX, bobY, 0.0),
                SPRINT_POSE.axis().add(bobX * 0.6, 0.0, 0.0),
                HIDDEN,
                SPRINT_POSE.twist() + tiltRoll,
                0.0);
        // Blend only when non-active (sprintWeight) or decaying out of sprint into an immediate cast (residual).
        Pose mixed = basePose.mix(sprintFrame, sw);
        // Never allow sprint overlay to hide an actively raised offhand seal palm during a cast.
        return basePose.palm().y > -1.14
                ? new Pose(mixed.grip(), mixed.axis(), basePose.palm(), mixed.twist(), basePose.palmRoll())
                : mixed;
    }

    private static Action action(int ability, int phase) {
        return switch (ability) {
            case 2 -> BIND;
            case 3 -> GATE;
            case 4 -> phase == SELF ? SELF_SEND : SEND;
            case 5 -> GUARD;
            case 6 -> ARRAY;
            case 7 -> LOCK;
            case 8, 9, 10 -> BASICS[ability - 8];
            default -> null;
        };
    }
}
