package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.MeleeStrokeTiming;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.skills.sulan.WindCastAnimation.*;

/**
 * Armless first-person kinematics for Sulan's Celadon Feather Blade (ADR 0009).
 * All poses are authored in right-handed camera space (+X right, +Y up, -Z forward);
 * left-hand mirroring happens once at the output layer via HandedView.
 */
public final class WindHandMotion {
    public record Pose(Vec3 grip, Vec3 shaft, Vec3 free, double palmUp, double point) {
        Pose mix(Pose next, double t) {
            double c = Math.clamp(t, 0, 1);
            if (c <= 0.0) return this;
            if (c >= 1.0) return next;
            // Explicitly interpolate and normalize the shaft axis so low recoveries never roll across the crosshair.
            Vec3 blendedShaft = shaft.normalize().lerp(next.shaft.normalize(), c);
            if (blendedShaft.lengthSqr() < 1e-8) blendedShaft = next.shaft.normalize();
            else blendedShaft = blendedShaft.normalize();
            return new Pose(grip.lerp(next.grip, c), blendedShaft, free.lerp(next.free, c),
                    palmUp + (next.palmUp - palmUp) * c, point + (next.point - point) * c);
        }
    }

    private static final Vec3 HIDDEN = new Vec3(-.65, -1.27, -.90);
    private static final Vec3 SHOULDER = new Vec3(.64, -.86, -.22);

    // Lower-right diagonal idle (~35.5 deg depth angle, ~32.7 deg screen tilt, tip cleanly below horizon y < 0).
    public static final Pose IDLE = pose(.42, -.58, -.96, .685, .440, -.580);
    public static final Pose RUN_IDLE = pose(.52, -.63, -1.04, .850, .060, -.523);
    public static final Pose DOMAIN_FLOAT = pose(.46, -.51, -1.03, .650, .400, -.646);
    public static final Pose BOOMERANG_HOLD_POSE = pose(.32, -.44, -1.10, .380, .420, -.824);

    // Basic 3-cut combo: upper-right -> lower-left slash, lower-left -> upper-right rising cut, wide tilted sweep.
    // Left-end grips stop around x=-0.24..-0.28 so the guard remains visible beside the left combat HUD panel.
    private static final Pose CUT_1_READY = pose(.56, -.18, -1.12, .54, .72, -.43);
    private static final Pose CUT_1_HIT   = pose(.04, -.30, -1.46, -.14, .14, -.98);
    private static final Pose CUT_1_END   = pose(-.24, -.50, -1.30, -.76, -.40, -.51);

    private static final Pose CUT_2_READY = pose(-.30, -.50, -1.24, -.72, -.38, -.58);
    private static final Pose CUT_2_HIT   = pose(-.04, -.26, -1.48, .12, .24, -.96);
    private static final Pose CUT_2_END   = pose(.54, -.14, -1.26, .68, .56, -.47);

    private static final Pose CUT_3_READY = pose(.64, -.20, -1.16, .82, .34, -.46);
    private static final Pose CUT_3_HIT   = pose(.02, -.28, -1.50, -.08, .12, -.99);
    private static final Pose CUT_3_END   = pose(-.28, -.38, -1.28, -.82, -.16, -.55);

    // Empowered basic attacks: PA (Wind-Walking lunge thrust-flick) & PB (Combo-Blade sweeping rising-cross heavy slash).
    private static final Pose PA_READY = pose(.54, -.34, -.94, .22, .10, -.97);
    private static final Pose PA_HIT   = pose(.08, -.22, -2.06, -.05, .16, -.98);
    private static final Pose PA_END   = pose(-.22, -.16, -1.34, -.60, .52, -.61);

    private static final Pose PB_READY = pose(-.34, -.52, -1.16, -.78, -.46, -.42);
    private static final Pose PB_HIT   = pose(.02, -.18, -1.62, .12, .38, -.92);
    private static final Pose PB_END   = pose(.60, -.06, -1.20, .74, .64, -.21);

    private static final Pose[] CUT_START   = {CUT_1_READY, CUT_2_READY, CUT_3_READY, PA_READY, PB_READY};
    private static final Pose[] CUT_CONTACT = {CUT_1_HIT,   CUT_2_HIT,   CUT_3_HIT,   PA_HIT,   PB_HIT};
    private static final Pose[] CUT_END     = {CUT_1_END,   CUT_2_END,   CUT_3_END,   PA_END,   PB_END};

    // Q: 3-stage Gale Thrust (1=streamlined thrust, 2=wrist-turn side slice, 3=wide cross-wing slash) + buffered stops.
    private static final Pose THRUST_READY  = pose(.56, -.50, -.98, .12, .10, -.99);
    private static final Pose THRUST_1      = pose(.32, -.36, -1.52, -.10, .06, -.99);
    private static final Pose THRUST_1_STOP = pose(.36, -.48, -1.26, .18, -.16, -.97);
    private static final Pose THRUST_2      = pose(-.16, -.36, -1.48, .68, -.12, -.72);
    private static final Pose THRUST_2_STOP = pose(.44, -.46, -1.26, .74, .22, -.64);
    private static final Pose THRUST_3      = pose(.44, -.24, -1.42, -.72, .30, -.63);
    private static final Pose THRUST_3_STOP = pose(.58, -.40, -1.22, .76, .28, -.59);

    // W: Spirit Wind Throw — always keeps celadon core visibly in-frame while peeling 3 feathers forward.
    private static final Pose MARK_READY  = pose(.50, -.30, -1.04, .28, .62, -.73);
    private static final Pose MARK_THROW  = pose(.22, -.32, -1.44, -.08, -.04, -.99);
    private static final Pose MARK_FOLLOW = pose(.32, -.42, -1.24, .14, .16, -.98);

    // E-A: Wind Wall — low-left gather to wide right sweeping screen pull, core always in-frame.
    private static final Pose WALL_READY = pose(-.34, -.42, -1.20, -.74, -.16, -.65);
    private static final Pose WALL_MID   = pose(.04, -.32, -1.46, .06, .24, -.97);
    private static final Pose WALL_END   = pose(.60, -.26, -1.24, .76, .34, -.55);

    // E-B: Returning Wind Blade — outward fling, in-flight airy core hold, crisp catch recoil vs light dissipate shake.
    private static final Pose THROW_READY    = pose(.60, -.26, -1.14, .76, .26, -.59);
    private static final Pose THROW_MID      = pose(.06, -.30, -1.48, -.06, .16, -.98);
    private static final Pose THROW_END      = pose(-.38, -.38, -1.36, -.74, .08, -.67);
    private static final Pose CATCH_MEET     = pose(.30, -.44, -1.16, .40, .38, -.83);
    private static final Pose CATCH_RECOIL   = pose(.46, -.56, -.92, .62, .26, -.74);

    // R-A: Thousand Wind Dash — tucked windup, low streamlined dash, planned-final-eye spin-sheathe vs clean stop.
    private static final Pose CHARGE_READY   = pose(.54, -.50, -1.06, .52, .22, -.82);
    private static final Pose CHARGE_TUCK    = pose(.58, -.54, -1.00, .48, .12, -.87);
    private static final Pose ULT_DASH_POSE  = pose(.50, -.44, -1.26, .32, .12, -.94);
    private static final Pose ULT_FINAL_CUT  = pose(-.24, -.34, -1.44, -.64, .18, -.75);
    private static final Pose ULT_FINAL_HOLD = pose(.56, -.32, -1.16, .74, .34, -.58);
    private static final Pose ULT_CLEAN_STOP = pose(.48, -.50, -1.12, .56, .26, -.78);

    // R-B: Wind Domain — outward rotational open -> gentle float -> flare-then-centripetal collapse.
    private static final Pose DOMAIN_READY    = pose(.18, -.46, -1.16, -.44, .16, -.88);
    private static final Pose DOMAIN_OPEN     = pose(.58, -.30, -1.26, .80, .32, -.50);
    private static final Pose DOMAIN_FLARE    = pose(.56, -.34, -1.26, .76, .28, -.59);
    private static final Pose DOMAIN_COLLAPSE = pose(.16, -.42, -1.30, -.22, .36, -.91);

    public static final double CUT_FROM = .44, HIT = MeleeStrokeTiming.HIT, CUT_TO = 2.60;
    private static final int PREPARE = -1;
    private static final double SETTLE = 4.5;

    private record Gesture(int ability, int signal, double start, double end, Pose entry,
                           double fromProgress, double progress, Vec3 aim, int stage) {}

    private Gesture skill;
    private int combo = -1;
    private int empoweredKind = 0; // 0=normal, 1=PA Wind-Walking, 2=PB Combo-Blade
    private double attack = Double.NEGATIVE_INFINITY;
    private double recovery;
    private double chargeBegan;
    private Pose attackEntry = IDLE, attackBefore = IDLE;
    private double rollStart = Double.NEGATIVE_INFINITY, canceledRoll;

    // Independent boomerang feather-detachment state so mid-flight basic attacks never regrow feathers.
    private double boomerangFlightStart = Double.NEGATIVE_INFINITY;
    private double boomerangFlightUntil = Double.NEGATIVE_INFINITY;
    private boolean boomerangReturning;
    private boolean boomerangBoosted;
    private double boomerangEndedAt = Double.NEGATIVE_INFINITY;
    private boolean boomerangLastCaught;

    public void reset() {
        skill = null;
        combo = -1;
        empoweredKind = 0;
        attack = Double.NEGATIVE_INFINITY;
        attackEntry = attackBefore = IDLE;
        rollStart = Double.NEGATIVE_INFINITY;
        canceledRoll = 0;
        clearBoomerang();
    }

    private void clearBoomerang() {
        boomerangFlightStart = Double.NEGATIVE_INFINITY;
        boomerangFlightUntil = Double.NEGATIVE_INFINITY;
        boomerangReturning = false;
        boomerangBoosted = false;
        boomerangEndedAt = Double.NEGATIVE_INFINITY;
        boomerangLastCaught = false;
    }

    public void attack(double now, double delay) {
        attack(now, delay, 0);
    }

    public void attack(double now, double delay, int empowered) {
        if (now == attack) return;
        if (hasSkill(now) && skill.signal != CANCEL && skill.signal != BOOMERANG_HOLD
                && skill.signal != BOOMERANG_CATCH && skill.signal != BOOMERANG_DISSIPATE) {
            return;
        }
        attackBefore = poseAt(now - MeleeStrokeTiming.ENTRY_SAMPLE);
        attackEntry = poseAt(now);
        if (hasSkill(now) && skill.signal == BOOMERANG_HOLD) {
            skill = null;
        } else if (hasSkill(now) && (skill.signal == CANCEL || skill.signal == BOOMERANG_CATCH || skill.signal == BOOMERANG_DISSIPATE)) {
            skill = null;
        }
        combo = now - attack > recovery + 23 ? 0 : (combo + 1) % 3;
        empoweredKind = Math.clamp(empowered, 0, 2);
        attack = now;
        recovery = MeleeStrokeTiming.recovery(delay) + (empoweredKind > 0 ? 1.5 : 0.0);
    }

    public void upgradeActiveBasic(double now, int empowered) {
        if (empowered <= 0 || combo < 0 || now < attack || now - attack > 2.2) return;
        empoweredKind = Math.clamp(empowered, 0, 2);
    }

    public void prepare(int ability, double now) {
        if (hasSkill(now) && skill.signal != CANCEL && skill.signal != BOOMERANG_HOLD) return;
        var ready = ready(ability);
        if (ready == null) return;
        skill = new Gesture(ability, PREPARE, now, now + 5, poseAt(now), 0, 0, Vec3.ZERO, ability == 2 ? 1 : 0);
        combo = -1;
        empoweredKind = 0;
    }

    public void cue(int ability, int signal, double now, int life, double progress, Vec3 aim) {
        int defaultStage = ability == 2 ? (hasSkill(now) && skill.ability == 2 && skill.stage >= 1 ? skill.stage : 1) : 0;
        cue(ability, signal, now, life, progress, aim, defaultStage);
    }

    public void cue(int ability, int signal, double now, int life, double progress, Vec3 aim, int stage) {
        if (signal == CANCEL) {
            if (ability == 5) clearBoomerang();
            if (hasSkill(now) && skill.ability == ability && skill.signal != CANCEL) settle(now, ability);
            return;
        }
        if (signal == BOOMERANG_HOLD) {
            if (!Double.isFinite(boomerangFlightStart) || now > boomerangFlightUntil + 2.0) {
                boomerangFlightStart = now;
            }
            boomerangFlightUntil = now + Math.max(8, life + 2);
            boomerangReturning = stage >= 1;
            boomerangBoosted = stage >= 2;
            // Only enter explicit BOOMERANG_HOLD skill pose when not currently swinging or executing another skill.
            boolean busyAttack = combo >= 0 && now >= attack && now < attack + recovery;
            boolean busySkill = hasSkill(now) && skill.signal != BOOMERANG_HOLD && skill.signal != CANCEL;
            if (!busyAttack && !busySkill) {
                Pose entry = hasSkill(now) && skill.signal == BOOMERANG_HOLD ? skill.entry : poseAt(now);
                double started = hasSkill(now) && skill.signal == BOOMERANG_HOLD ? skill.start : now;
                skill = new Gesture(5, BOOMERANG_HOLD, started, boomerangFlightUntil, entry, 0, 0, Vec3.ZERO, stage);
            }
            return;
        }
        if (signal == BOOMERANG_CATCH || signal == BOOMERANG_DISSIPATE) {
            boolean wasBoosted = boomerangBoosted || stage >= 1;
            boomerangFlightUntil = Double.NEGATIVE_INFINITY;
            boomerangReturning = false;
            boomerangBoosted = false;
            boomerangEndedAt = now;
            boomerangLastCaught = signal == BOOMERANG_CATCH;
            Pose entry = poseAt(now);
            double dur = signal == BOOMERANG_CATCH ? 9.5 : 9.0;
            skill = new Gesture(5, signal, now, now + dur, entry, 0, 0, Vec3.ZERO, wasBoosted ? 1 : 0);
            combo = -1;
            empoweredKind = 0;
            return;
        }
        int resolvedStage = ability == 2
                ? (stage >= 1 ? Math.clamp(stage, 1, 3) : (hasSkill(now) && skill.ability == 2 && skill.stage >= 1 ? skill.stage : 1))
                : (ability == 6 && signal == DASH_STOP ? (stage >= 1 ? 1 : 0)
                : (ability == 7 && signal == CAST ? (stage > 0 ? 1 : 0) : Math.max(0, stage)));
        if (ability == 5 && signal == CAST) {
            boomerangFlightStart = now;
            boomerangFlightUntil = now + 14.0;
            boomerangReturning = false;
            boomerangBoosted = false;
            boomerangEndedAt = Double.NEGATIVE_INFINITY;
        }
        if (signal == WINDUP && hasSkill(now) && skill.ability == ability && skill.signal == WINDUP) {
            skill = new Gesture(ability, signal, now, now + life, skill.entry, chargeProgress(now), progress, aim, resolvedStage);
        } else if (signal == DASH_HOLD && hasSkill(now) && skill.ability == ability && inMotion(skill.signal)
                && skill.stage == resolvedStage) {
            skill = new Gesture(ability, DASH_START, skill.start, now + life, skill.entry, 0, 0, aim, resolvedStage);
        } else {
            Pose entry = poseAt(now);
            if (signal == CAST && !settling(now) && (!hasSkill(now) || skill.signal != PREPARE || skill.ability != ability)) {
                Pose readyPose = ability == 7 && resolvedStage >= 1 ? DOMAIN_FLARE : ready(ability);
                if (readyPose != null) entry = entry.mix(readyPose, .58);
            }
            if (signal == DASH_HOLD) {
                if (!settling(now)) entry = ability == 2 ? thrustPose(resolvedStage) : ULT_DASH_POSE;
                signal = DASH_START;
            }
            double duration = switch (signal) {
                case CAST -> ability == 5 ? 6.5 : (ability == 4 || ability == 7 ? 10.5 : 9.5);
                case DASH_STOP -> (ability == 6 && resolvedStage >= 1) ? 12.0 : 9.5;
                default -> life;
            };
            if (signal == WINDUP) chargeBegan = now;
            skill = new Gesture(ability, signal, now, now + duration, entry, 0, progress, aim, resolvedStage);
        }
        combo = -1;
        empoweredKind = 0;
    }

    public void interrupt(double now) {
        clearBoomerang();
        if (hasSkill(now)) {
            if (skill.signal != CANCEL) settle(now, skill.ability);
        } else if (combo >= 0 && now >= attack && now < attack + recovery) {
            settle(now, -1);
        } else {
            combo = -1;
            empoweredKind = 0;
        }
    }

    private void settle(double now, int ability) {
        Pose entry = poseAt(now);
        canceledRoll = WindHandRig.rollOffset(this, now);
        rollStart = now;
        skill = new Gesture(ability, CANCEL, now, now + SETTLE, entry, 0, 0, Vec3.ZERO, 0);
        combo = -1;
        empoweredKind = 0;
    }

    public double returningRoll(double now) {
        return now >= rollStart ? canceledRoll * (1 - smooth((now - rollStart) / SETTLE)) : 0;
    }

    private boolean settling(double now) {
        return hasSkill(now) && skill.signal == CANCEL || expiredHold(now);
    }

    private boolean expiredHold(double now) {
        return skill != null && now >= skill.end && now < skill.end + SETTLE
                && (skill.signal == WINDUP || inMotion(skill.signal) || skill.signal == BOOMERANG_HOLD);
    }

    public boolean hasSkill(double now) { return skill != null && now >= skill.start && now < skill.end; }
    public int ability(double now) { return hasSkill(now) ? skill.ability : -1; }
    public int signal(double now) { return hasSkill(now) ? skill.signal : PREPARE; }
    public int stage(double now) { return hasSkill(now) ? skill.stage : 0; }
    public double skillStart() { return skill == null ? Double.NEGATIVE_INFINITY : skill.start; }
    public double skillDuration() { return skill == null ? 1.0 : Math.max(1.0, skill.end - skill.start); }
    public double attackStart() { return attack; }
    public int combo() { return combo; }
    public int empoweredKind() { return empoweredKind; }
    public int activeCutSlot() { return empoweredKind == 1 ? 3 : (empoweredKind == 2 ? 4 : combo); }
    public double recovery() { return recovery; }

    public boolean boomerangDetached(double now) {
        if (Double.isFinite(boomerangFlightUntil) && now >= boomerangFlightStart && now < boomerangFlightUntil) {
            // Detach right after the fling apex (~1.5t into the throw).
            return now >= boomerangFlightStart + 1.5;
        }
        return false;
    }

    public boolean boomerangReturning(double now) {
        return boomerangDetached(now) && boomerangReturning;
    }

    public boolean boomerangBoosted(double now) {
        return boomerangDetached(now) && boomerangBoosted;
    }

    public double boomerangEndedAt() { return boomerangEndedAt; }
    public boolean boomerangLastCaught() { return boomerangLastCaught; }

    public double chargeProgress(double now) {
        if (!hasSkill(now) || skill.signal != WINDUP) return 0;
        return sampledProgress(now);
    }

    private double sampledProgress(double now) {
        double blend = Math.clamp((now - skill.start) * .5, 0, 1);
        return skill.fromProgress + (skill.progress - skill.fromProgress) * blend;
    }

    public Pose poseAt(double now) {
        return poseAt(now, 0.0, false);
    }

    /** Single-frame idempotent sampling with smooth run-blade tilt and domain hover overlay. */
    public Pose poseAt(double now, double runBlend, boolean domainActive) {
        Pose base = restingPose(now, runBlend, domainActive);
        if (hasSkill(now)) return skillPose(now, base);
        if (expiredHold(now)) return move(skillPose(skill.end, base), base, now - skill.end, SETTLE);
        if (combo < 0 || now < attack || now - attack >= recovery) return base;
        int slot = activeCutSlot();
        double age = now - attack;
        if (age < CUT_FROM) {
            var pose = move(attackEntry, CUT_START[slot], age, CUT_FROM);
            double f = MeleeStrokeTiming.carry(age, CUT_FROM);
            if (f == 0.0) return pose;
            Vec3 shaftCarry = pose.shaft.add(attackEntry.shaft.subtract(attackBefore.shaft).scale(f));
            if (shaftCarry.lengthSqr() > 1e-8) shaftCarry = shaftCarry.normalize();
            return new Pose(pose.grip.add(attackEntry.grip.subtract(attackBefore.grip).scale(f)),
                    shaftCarry, pose.free, pose.palmUp, pose.point);
        }
        if (age < CUT_TO) return swing(slot, age);
        Pose end = CUT_END[slot];
        double returning = (age - CUT_TO) / Math.max(0.5, recovery - CUT_TO);
        Pose coast = end.mix(CUT_CONTACT[slot], -.10);
        // Low outer recovery waypoint keeps the blade cleanly below the reticle while returning to base.
        Pose low = slot == 1
                ? pose(.54, -.58, -1.24, .66, .16, -.73)
                : pose(-.14, -.64, -1.26, -.36, -.16, -.92);
        if (returning < .16) return move(end, coast, returning, .16);
        if (returning < .44) return move(coast, low, returning - .16, .28);
        return move(low, base, returning - .44, .56);
    }

    private Pose restingPose(double now, double runBlend, boolean domainActive) {
        Pose base = IDLE;
        double rb = Math.clamp(runBlend, 0, 1);
        if (rb > 1e-4) {
            base = base.mix(RUN_IDLE, smooth(rb));
        }
        if (boomerangDetached(now)) {
            double sway = Math.sin(now * 0.24) * 0.012;
            double boostPulse = boomerangBoosted ? Math.sin(now * 0.60) * 0.016 : 0.0;
            Pose hold = new Pose(
                    BOOMERANG_HOLD_POSE.grip.add(0, sway + boostPulse * 0.5, boomerangReturning ? -0.04 : 0.0),
                    BOOMERANG_HOLD_POSE.shaft, HIDDEN, 0, 0);
            return base.mix(hold, 0.85);
        }
        if (domainActive) {
            double hover = Math.sin(now * 0.20) * 0.014;
            Pose hovered = new Pose(DOMAIN_FLOAT.grip.add(0, hover, 0), DOMAIN_FLOAT.shaft, HIDDEN, 0, 0);
            base = base.mix(hovered, 1.0 - 0.35 * rb);
        }
        return base;
    }

    private Pose skillPose(double now, Pose base) {
        double age = now - skill.start;
        double dur = Math.max(1.0, skill.end - skill.start);
        if (skill.signal == PREPARE) {
            Pose prep = move(skill.entry, ready(skill.ability), age, 1.4);
            return prep.mix(base, smooth((age - 2.5) / 2.5));
        }
        if (skill.signal == CANCEL) return move(skill.entry, base, age, SETTLE);
        if (skill.signal == WINDUP) {
            if (skill.ability == 2) {
                return move(skill.entry, THRUST_READY.mix(THRUST_1_STOP, smooth(sampledProgress(now))), now - chargeBegan, 1.4);
            }
            return move(skill.entry, CHARGE_READY.mix(CHARGE_TUCK, smooth(sampledProgress(now))), now - chargeBegan, 1.8);
        }
        if (inMotion(skill.signal)) {
            return move(skill.entry, skill.ability == 2 ? thrustPose(skill.stage) : ULT_DASH_POSE, age, 1.5);
        }
        if (skill.signal == DASH_STOP) {
            if (skill.ability == 6) {
                if (skill.stage >= 1) {
                    // Planned final eye detonated: brisk reverse cut -> crisp spin-sheathe freeze -> smooth return.
                    if (age < 1.8) return orbitCut(skill.entry, ULT_FINAL_CUT, age / 1.8);
                    if (age < 4.4) return move(ULT_FINAL_CUT, ULT_FINAL_HOLD, age - 1.8, 2.6);
                    if (age < 6.8) return ULT_FINAL_HOLD;
                    return move(ULT_FINAL_HOLD, base, age - 6.8, dur - 6.8);
                }
                // Aborted / stopped early: clean withdrawal without flourish.
                if (age < 2.2) return move(skill.entry, ULT_CLEAN_STOP, age, 2.2);
                return move(ULT_CLEAN_STOP, base, age - 2.2, dur - 2.2);
            }
            Pose stopPose = thrustStopPose(skill.stage);
            if (age < 1.8) return move(skill.entry, stopPose, age, 1.8);
            if (age < 3.4) return stopPose;
            return move(stopPose, base, age - 3.4, dur - 3.4);
        }
        if (skill.signal == BOOMERANG_HOLD) {
            double sway = Math.sin(now * 0.24) * 0.012;
            double boostPulse = boomerangBoosted ? Math.sin(now * 0.60) * 0.018 : 0.0;
            Pose hold = new Pose(
                    BOOMERANG_HOLD_POSE.grip.add(0, sway + boostPulse * 0.5, boomerangReturning ? -0.045 : 0.0),
                    BOOMERANG_HOLD_POSE.shaft, HIDDEN, 0, 0);
            return move(skill.entry, hold, age, 2.6);
        }
        if (skill.signal == BOOMERANG_CATCH) {
            // Distinct crisp catch-and-recoil impulse (clear backward -Z -> +Z snap + damped bounce).
            if (age < 1.2) return move(skill.entry, CATCH_MEET, age, 1.2);
            if (age < 2.8) return move(CATCH_MEET, CATCH_RECOIL, age - 1.2, 1.6);
            double t = Math.clamp((age - 2.8) / (dur - 2.8), 0, 1);
            double spring = Math.exp(-3.4 * t) * Math.sin(Math.PI * 1.6 * t) * 0.035;
            Pose eased = CATCH_RECOIL.mix(base, smooth(t));
            return new Pose(eased.grip.add(0, -spring * 0.4, spring), eased.shaft, HIDDEN, 0, 0);
        }
        if (skill.signal == BOOMERANG_DISSIPATE) {
            // Light horizontal shake-off recovery (no fake catch recoil impulse!).
            double shake = Math.sin(age * 1.9) * Math.exp(-age * 0.42) * 0.055;
            double t = smooth(age / dur);
            Pose eased = skill.entry.mix(base, t);
            return new Pose(eased.grip.add(shake, 0, 0), eased.shaft, HIDDEN, 0, 0);
        }
        // CAST signals
        return switch (skill.ability) {
            case 3 -> {
                // W: wrist lift -> crisp forward fling -> stay in-frame as core while feathers recondense.
                Vec3 aimedGrip = MARK_THROW.grip.add(skill.aim.x * 0.22, skill.aim.y * 0.18, 0);
                Vec3 aimedShaft = MARK_THROW.shaft.add(skill.aim.x * 0.25, skill.aim.y * 0.22, 0).normalize();
                Pose thrown = new Pose(aimedGrip, aimedShaft, HIDDEN, 0, 0);
                if (age < 1.2) yield move(skill.entry, MARK_READY, age, 1.2);
                if (age < 2.8) yield orbitCut(MARK_READY, thrown, (age - 1.2) / 1.6);
                if (age < 4.8) yield move(thrown, MARK_FOLLOW, age - 2.8, 2.0);
                yield move(MARK_FOLLOW, base, age - 4.8, dur - 4.8);
            }
            case 4 -> {
                // E-A: low-left gather -> wide sweeping right screen pull -> smooth return.
                if (age < 1.4) yield move(skill.entry, WALL_READY, age, 1.4);
                if (age < 2.7) yield orbitCut(WALL_READY, WALL_MID, (age - 1.4) / 1.3);
                if (age < 4.2) yield orbitCut(WALL_MID, WALL_END, (age - 2.7) / 1.5);
                if (age < 5.6) yield WALL_END;
                yield move(WALL_END, base, age - 5.6, dur - 5.6);
            }
            case 5 -> {
                // E-B release: outward fling -> smoothly enter BOOMERANG_HOLD_POSE (never snaps back to IDLE mid-flight).
                if (age < 1.1) yield move(skill.entry, THROW_READY, age, 1.1);
                if (age < 2.1) yield orbitCut(THROW_READY, THROW_MID, (age - 1.1) / 1.0);
                if (age < 3.4) yield orbitCut(THROW_MID, THROW_END, (age - 2.1) / 1.3);
                yield move(THROW_END, BOOMERANG_HOLD_POSE, age - 3.4, dur - 3.4);
            }
            case 7 -> {
                if (skill.stage >= 1) {
                    // R-B collapse: brief outward flare -> crisp centripetal gather -> smooth return.
                    if (age < 1.6) yield move(skill.entry, DOMAIN_FLARE, age, 1.6);
                    if (age < 3.8) yield orbitCut(DOMAIN_FLARE, DOMAIN_COLLAPSE, (age - 1.6) / 2.2);
                    if (age < 5.6) yield DOMAIN_COLLAPSE;
                    yield move(DOMAIN_COLLAPSE, base, age - 5.6, dur - 5.6);
                }
                // R-B open: gather -> rotational outward push -> settle directly into base (domain float when active).
                if (age < 1.3) yield move(skill.entry, DOMAIN_READY, age, 1.3);
                if (age < 3.6) yield orbitCut(DOMAIN_READY, DOMAIN_OPEN, (age - 1.3) / 2.3);
                if (age < 5.4) yield DOMAIN_OPEN;
                yield move(DOMAIN_OPEN, base, age - 5.4, dur - 5.4);
            }
            default -> base;
        };
    }

    private static Pose thrustPose(int stage) {
        return switch (stage) {
            case 2 -> THRUST_2;
            case 3 -> THRUST_3;
            default -> THRUST_1;
        };
    }

    private static Pose thrustStopPose(int stage) {
        return switch (stage) {
            case 2 -> THRUST_2_STOP;
            case 3 -> THRUST_3_STOP;
            default -> THRUST_1_STOP;
        };
    }

    private static Pose ready(int ability) {
        return switch (ability) {
            case 2 -> THRUST_READY;
            case 3 -> MARK_READY;
            case 4 -> WALL_READY;
            case 5 -> THROW_READY;
            case 7 -> DOMAIN_READY;
            default -> null;
        };
    }

    private static Pose pose(double x, double y, double z, double sx, double sy, double sz) {
        return new Pose(new Vec3(x, y, z), new Vec3(sx, sy, sz).normalize(), HIDDEN, 0, 0);
    }

    private static Pose move(Pose a, Pose b, double time, double duration) {
        return a.mix(b, smooth(time / Math.max(0.05, duration)));
    }

    /** Shoulder-pivot orbital arc between two poses (ADR 0009 implied shoulder pivot). */
    private static Pose orbitCut(Pose a, Pose b, double t) {
        double u = smooth(t);
        Vec3 r0 = a.grip.subtract(SHOULDER);
        Vec3 r1 = b.grip.subtract(SHOULDER);
        double rad = r0.length() + (r1.length() - r0.length()) * u + 0.14 * Math.sin(Math.PI * u);
        Vec3 dir = r0.normalize().lerp(r1.normalize(), u);
        dir = dir.lengthSqr() < 1e-8 ? r1.normalize() : dir.normalize();
        Vec3 grip = SHOULDER.add(dir.scale(rad));
        Vec3 shaft = a.shaft.normalize().lerp(b.shaft.normalize(), u);
        shaft = shaft.lengthSqr() < 1e-8 ? b.shaft.normalize() : shaft.normalize();
        return new Pose(grip, shaft, HIDDEN, 0, 0);
    }

    /** Quadratic shoulder-orbit Bezier for basic and empowered attacks: fast acceleration into HIT, smooth follow-through. */
    private static Pose swing(int slot, double age) {
        double phase;
        if (age < HIT) {
            double u = Math.clamp((age - CUT_FROM) / (HIT - CUT_FROM), 0, 1);
            phase = 0.5 * (u * u);
        } else {
            double u = Math.clamp((age - HIT) / (CUT_TO - HIT), 0, 1);
            phase = 0.5 + 0.5 * (1.0 - Math.pow(1.0 - u, 2.6));
        }
        Pose p0 = CUT_START[slot], p1 = CUT_CONTACT[slot], p2 = CUT_END[slot];
        double a = (1 - phase) * (1 - phase), b = 2 * phase * (1 - phase), c = phase * phase;
        Vec3 r0 = p0.grip.subtract(SHOULDER);
        Vec3 r1 = p1.grip.subtract(SHOULDER);
        Vec3 r2 = p2.grip.subtract(SHOULDER);
        double radius = a * r0.length() + b * r1.length() + c * r2.length();
        Vec3 dir = r0.normalize().scale(a).add(r1.normalize().scale(b)).add(r2.normalize().scale(c));
        dir = dir.lengthSqr() < 1e-8 ? r1.normalize() : dir.normalize();
        Vec3 grip = SHOULDER.add(dir.scale(radius));

        Vec3 shaft;
        if (phase < 0.5) {
            double k = phase * 2.0;
            shaft = p0.shaft.normalize().lerp(p1.shaft.normalize(), k);
        } else {
            double k = (phase - 0.5) * 2.0;
            shaft = p1.shaft.normalize().lerp(p2.shaft.normalize(), k);
        }
        shaft = shaft.lengthSqr() < 1e-8 ? p1.shaft.normalize() : shaft.normalize();
        return new Pose(grip, shaft, HIDDEN, 0, 0);
    }

    private static double smooth(double value) {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
