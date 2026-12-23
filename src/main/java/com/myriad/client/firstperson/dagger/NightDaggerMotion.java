package com.myriad.client.firstperson.dagger;

import com.myriad.client.firstperson.MeleeStrokeTiming;
/** Client cosmetic timeline only. No entity, combat, animation packet or game-state dependencies. */
public final class NightDaggerMotion {
    public record Pose(double x, double y, double z, double pitch, double yaw, double roll, double wrist, double grip) {
        Pose blend(Pose to, double t) {
            return new Pose(mix(x,to.x,t), mix(y,to.y,t), mix(z,to.z,t),
                    mix(pitch,to.pitch,t), mix(yaw,to.yaw,t), mix(roll,to.roll,t), mix(wrist,to.wrist,t), mix(grip,to.grip,t));
        }
    }
    public static final Pose IDLE = new Pose(.585,-.18,-.93,-11,-16,11,-6,0);
    public static final double INSPECT_DURATION = 60.0;
    private record Key(double time, Pose pose) { }
    private static Key k(double t, double x,double y,double z,double pitch,double yaw,double roll,double wrist) {
        return k(t,x,y,z,pitch,yaw,roll,wrist,0);
    }
    private static Key k(double t, double x,double y,double z,double pitch,double yaw,double roll,double wrist,double grip) {
        return new Key(t,new Pose(x,y,z,pitch,yaw,roll,wrist,grip));
    }
    private static final Key[][] ATTACKS = {
        {new Key(0,IDLE), k(.16,.62,-.32,-.83,-18,-28,42,-9),
            k(.40,.27,-.13,-1.22,62,5,82,0), k(.55,.23,-.12,-1.28,65,6,82,0), k(.78,.48,-.34,-1.02,24,-7,48,0), new Key(1,IDLE)},
        // The reverse grip drops from above the sight line while the tip drives into the target.
        {new Key(0,IDLE), k(.18,.53,.12,-.97,12,-8,64,0),
            k(.30,.46,.43,-1.04,28,-4,58,0), k(.47,.25,.055,-1.48,64,-2,64,0),
            k(.56,.23,.035,-1.57,70,-3,67,0), k(.70,.21,-.015,-1.62,75,-3,70,0),
            k(.84,.39,-.20,-1.24,54,-11,53,0), new Key(1,IDLE)},
        // Rotate the KNIFE around the palm into a forward grip, slash, then restore reverse idle.
        {new Key(0,IDLE), k(.18,.57,-.23,-1.05,0,-12,70,20),
            k(.34,.48,-.20,-1.02,8,-12,72,-20,180),
            k(.62,-.12,-.22,-1.12,8,-5,92,-20,180),
            k(.69,-.19,-.25,-1.15,8,-4,94,-20,180), k(.83,.15,-.45,-1.05,0,-10,77,-8,139), new Key(1,IDLE)}
    };
    // "影刺 · 翻刃观锋": reverse-grip lift -> crisp 180° palm flip -> forward-grip edge showcase -> reverse catch.
    private static final Key[] INSPECT_KEYS = {
        new Key(0, IDLE),
        k(.16, .38, -.15, -.96, 14, -32, 34, -10, 0),
        k(.28, .33, -.11, -.98, 18, -24, 42, 18, 12),
        k(.42, .28, -.10, -.96, 20, 36, 26, -18, 180),
        k(.56, .34, -.13, -.94, 24, 64, 14, -8, 180),
        k(.68, .27, -.15, -.98, 16, 46, 32, 14, 180),
        k(.82, .42, -.18, -.94, 6, -18, 52, -16, 0),
        new Key(1, IDLE)
    };
    private int index = -1;
    private double start = Double.NEGATIVE_INFINITY;
    private double duration;
    private double lastPress=Double.NEGATIVE_INFINITY;
    private Pose entry = IDLE, entryBefore = IDLE;
    private boolean inspecting;
    private double inspectStart = Double.NEGATIVE_INFINITY;
    private Pose inspectEntry = IDLE;

    /** Call only for an unconsumed, fully recovered vanilla left-click. */
    public void attack(double tick, double recoveryTicks) {
        attack(tick,tick,recoveryTicks,sample(tick));
    }
    void attack(double tick,double firstRenderTick,double recoveryTicks,Pose previous) {
        if(!Double.isFinite(tick)||tick==lastPress)return;
        entryBefore = previous.equals(sample(tick)) ? sample(tick - MeleeStrokeTiming.ENTRY_SAMPLE) : previous;
        inspecting = false;
        inspectStart = Double.NEGATIVE_INFINITY;
        lastPress=tick;
        boolean restart = index < 0 || tick < start || tick - start > duration + 28;
        index = restart ? 0 : (index + 1) % 3;
        entry = previous; // Fast follow-ups never snap the hand back to its idle position.
        start = index==1 ? firstRenderTick : tick;
        duration = durationFor(recoveryTicks);
    }
    public static double durationFor(double recoveryTicks) {
        return MeleeStrokeTiming.recovery(recoveryTicks);
    }
    public boolean inspect(double tick) {
        if (!Double.isFinite(tick) || inspecting(tick)) return false;
        if (index >= 0 && hasAttackPose(tick)) return false;
        inspectEntry = sample(tick);
        inspecting = true;
        inspectStart = tick;
        index = -1;
        start = Double.NEGATIVE_INFINITY;
        duration = 0;
        return true;
    }
    public boolean inspecting(double tick) {
        return Double.isFinite(tick) && inspecting && tick >= inspectStart && tick < inspectStart + INSPECT_DURATION;
    }
    public double inspectProgress(double tick) {
        return inspecting(tick) ? (tick - inspectStart) / INSPECT_DURATION : -1;
    }
    public void cancelInspect(double tick) {
        if (!inspecting(tick)) { inspecting = false; return; }
        entryBefore = sample(tick - MeleeStrokeTiming.ENTRY_SAMPLE);
        entry = sample(tick);
        inspecting = false;
        inspectStart = Double.NEGATIVE_INFINITY;
        index = -1;
        start = tick;
        duration = 4;
    }
    private boolean hasAttackPose(double tick) {
        return (tick >= start || index == 1 && tick >= lastPress) && tick < start + duration;
    }
    public Pose sample(double tick) {
        if (inspecting(tick)) {
            double progress = (tick - inspectStart) / INSPECT_DURATION;
            for (int i = 1; i < INSPECT_KEYS.length; i++) {
                if (progress <= INSPECT_KEYS[i].time) {
                    Key a = INSPECT_KEYS[i - 1], b = INSPECT_KEYS[i];
                    double u = (progress - a.time) / (b.time - a.time);
                    u = u * u * (3 - 2 * u);
                    return (i == 1 ? inspectEntry : a.pose).blend(b.pose, u);
                }
            }
            return IDLE;
        }
        if (!hasAttackPose(tick)) return IDLE;
        if (tick < start) return entry;
        double progress = (tick-start)/duration;
        if(index<0) {
            var rest = entry.blend(IDLE,progress*progress*(3-2*progress));
            return carry(rest, tick - start, duration);
        }
        progress = path(tick);
        Key[] keys = ATTACKS[index];
        for (int i=1;i<keys.length;i++) {
            if (progress <= keys[i].time) {
                Key a = keys[i-1], b=keys[i];
                double u = (progress-a.time)/(b.time-a.time);
                u = u*u*(3-2*u);
                var pose = (i==1 ? entry : a.pose).blend(b.pose,u);
                return i==1 ? carry(pose,tick-start,tickAt(b.time)-start) : pose;
            }
        }
        return IDLE;
    }
    // Mirrored at the wrist just like the striking blade. Never advance the combo when sampling the guard.
    private static final Pose GUARD = new Pose(.64,-.44,-.84,-18,-24,40,-10,0);
    public Pose guard(double tick) {
        double u = progress(tick);
        return u < 0 ? IDLE : IDLE.blend(GUARD, Math.pow(Math.sin(Math.PI*u), 2));
    }
    public boolean offStrike(double tick) { return index == 1 && hasAttackPose(tick); }

    private double hitPath() { return index == 0 ? .40 : index == 1 ? .47 : .49; }
    private double endPath() { return index == 0 ? .55 : index == 1 ? .70 : .62; }
    public int index() { return index; }
    boolean hasPose(double tick) {
        return inspecting(tick) || hasAttackPose(tick);
    }
    public void interrupt(double tick) {
        if (inspecting(tick)) { cancelInspect(tick); return; }
        if(index<0)return;
        if(!hasAttackPose(tick)){reset();return;}
        entryBefore=sample(tick - MeleeStrokeTiming.ENTRY_SAMPLE);
        entry=sample(tick);index=-1;start=tick;duration=3;
    }
    public double tickAt(double path) { return start + MeleeStrokeTiming.age(path, hitPath(), endPath(), duration); }
    private double path(double tick) { return MeleeStrokeTiming.path(tick-start, hitPath(), endPath(), duration); }
    public double duration() { return duration; }
    public double started() { return start; }
    public double progress(double tick) { return Double.isFinite(tick)&&index>=0&&tick>=start&&tick<start+duration?(tick-start)/duration:-1; }
    public void reset() {
        lastPress=Double.NEGATIVE_INFINITY; index=-1; start=Double.NEGATIVE_INFINITY; duration=0;
        entry=entryBefore=IDLE; inspecting=false; inspectStart=Double.NEGATIVE_INFINITY; inspectEntry=IDLE;
    }
    private Pose carry(Pose pose, double elapsed, double span) {
        double f = MeleeStrokeTiming.carry(elapsed,span);
        return new Pose(pose.x + (entry.x-entryBefore.x)*f, pose.y + (entry.y-entryBefore.y)*f,
                pose.z + (entry.z-entryBefore.z)*f, pose.pitch + (entry.pitch-entryBefore.pitch)*f,
                pose.yaw + (entry.yaw-entryBefore.yaw)*f, pose.roll + (entry.roll-entryBefore.roll)*f,
                pose.wrist + (entry.wrist-entryBefore.wrist)*f, pose.grip + (entry.grip-entryBefore.grip)*f);
    }
    private static double mix(double a,double b,double t) { return a+(b-a)*t; }
}
