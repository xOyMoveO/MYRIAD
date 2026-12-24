package com.myriad.client.firstperson.hand;

import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.StaffHandCues.*;

/** Camera-space choreography. Timelines never advance a combat action. */
public final class StaffHandMotion {
    public record Pose(Vec3 grip, Vec3 axis, Vec3 palm, double roll, double palmRoll) {
        Pose toward(Pose to, double w) {
            return new Pose(grip.lerp(to.grip, w), axis.lerp(to.axis, w), palm.lerp(to.palm, w),
                    roll + (to.roll - roll) * w, palmRoll + (to.palmRoll - palmRoll) * w);
        }
    }

    private record Move(Pose ready, Pose beat, Pose follow, double snap, double drift, double length) {}

    private static Pose p(double x, double y, double z, double ax, double ay, double az,
                          double lx, double ly, double lz, double roll, double palmRoll) {
        return new Pose(new Vec3(x,y,z), new Vec3(ax,ay,az), new Vec3(lx,ly,lz), roll, palmRoll);
    }

    public static final double FROST_LIGHT_Y = 0.16;
    public static final double FROST_LIGHT_LEN = 0.16;

    public static final Pose FROST_IDLE = p(.54,-.54,-1.09, .12,.94,-.32, -.67,-1.32,-.91, -.24,0);
    public static final Pose HERB_IDLE = p(.57,-.57,-1.08, .49,.78,-.39, -.67,-1.32,-.91, -.30,0);

    private static final Pose LOCK = p(.52,-.56,-1.10, .16,.78,-.60, -.37,-.47,-1.38, -.08,.12);
    private static final Pose COMPRESS = p(.36,-.64,-1.18, -.22,.56,-.80, -.19,-.50,-1.22, .32,.46);
    private static final Pose PLANT = p(.40,-.74,-1.40, -.06,.68,-.73, -.30,-.62,-1.44, -.08,-.54);
    private static final Pose ICE_AIM = p(.60,-.62,-1.06, .35,.66,-.66, -.53,-.53,-1.38, -.16,.85);
    private static final Pose SEED_AIM = p(.62,-.60,-1.10, .30,.72,-.62, -.45,-.49,-1.38, -.32,-.85);
    private static final Pose GROVE_AIM = p(.66,-.66,-1.06, .38,.62,-.68, -.48,-.55,-1.37, -.38,.42);

    private static final Move BRACE = frost(
            p(.44,-.66,-1.04, -.18,.66,-.73, -.50,-.55,-1.18, .06,.40),
            p(.56,-.43,-1.22, -.36,.91,-.20, -.31,-.43,-1.41, .40,1.16),
            p(.54,-.46,-1.20, -.28,.92,-.27, -.33,-.50,-1.39, .28,1.06), 10.5);
    private static final Move ZERO = frost(
            p(.37,-.50,-1.14, -.14,.82,-.55, -.21,-.46,-1.22, .20,.26), PLANT, PLANT, 10);
    private static final Move LANCE = frost(
            p(.66,-.64,-.96, .11,.24,-.96, -.52,-.66,-1.18, -.06,-.50),
            p(.34,-.57,-1.50, .02,.22,-.97, -.61,-.68,-1.30, -.30,.20),
            p(.41,-.55,-1.26, .07,.38,-.92, -.60,-.70,-1.23, -.20,.14), 9);
    private static final Move EXPANSE = frost(ICE_AIM,
            p(.54,-.65,-1.38, .31,.46,-.83, -.76,-.56,-1.44, .46,-.45),
            p(.72,-.60,-1.15, .49,.61,-.62, -.82,-.60,-1.24, .28,-.15), 11);
    private static final Move BASTION = frost(
            p(.35,-.55,-1.16, -.16,.86,-.48, -.24,-.54,-1.25, .14,.28),
            p(.74,-.45,-1.25, .26,.87,-.42, -.76,-.39,-1.32, -.34,1.57),
            p(.71,-.49,-1.26, .27,.83,-.49, -.72,-.45,-1.29, -.28,1.34), 12);

    private static final Move DEW = herb(
            p(.62,-.55,-1.04, .34,.82,-.46, -.46,-.60,-1.18, -.32,1.10),
            p(.54,-.54,-1.32, .06,.24,-.97, -.30,-.44,-1.56, -.12,1.72),
            p(.56,-.56,-1.22, .16,.44,-.88, -.38,-.48,-1.44, -.18,1.26), 9);
    private static final Move DEW_IN = herb(DEW.ready,
            p(.46,-.56,-1.02, -.22,.94,-.26, -.16,-.54,-1.02, -.34,1.52),
            p(.52,-.57,-1.05, .04,.86,-.51, -.32,-.64,-1.02, -.30,1.10), 9);
    private static final Move SEED = herb(
            p(.66,-.50,-1.00, .42,.78,-.46, -.52,-.52,-1.14, -.46,-.30),
            p(.44,-.74,-1.32, .22,-.46,-.86, -.36,-.76,-1.38, .28,1.35),
            p(.52,-.68,-1.24, .32,.08,-.94, -.46,-.66,-1.28, .12,1.18), 9);
    private static final Move ARRAY = herb(SEED_AIM,
            p(.69,-.60,-1.20, .42,.72,-.55, -.38,-.66,-1.52, -.34,-1.02),
            p(.67,-.61,-1.17, .38,.71,-.59, -.43,-.67,-1.42, -.32,-.82), 10);
    private static final Move THREAD = herb(
            p(.72,-.48,-1.14, .58,.80,-.15, -.28,-.52,-1.30, -.18,.62),
            p(.68,-.48,-1.22, .48,.82,-.31, -.22,-.44,-1.52, -.10,.88),
            p(.71,-.49,-1.16, .54,.81,-.23, -.32,-.53,-1.28, -.18,.48), 10);
    private static final Move THREAD_IN = herb(THREAD.ready,
            p(.60,-.57,-1.10, .32,.74,-.59, -.22,-.55,-1.14, -.10,.93),
            p(.61,-.60,-1.10, .35,.70,-.62, -.39,-.66,-1.02, -.30,.21), 10);
    private static final Move GROVE = herb(GROVE_AIM,
            p(.69,-.50,-1.22, .38,.74,-.55, -.39,-.36,-1.50, -.02,1.92),
            p(.70,-.49,-1.22, .45,.74,-.50, -.59,-.40,-1.44, .16,1.61), 12);
    private static final Move CANOPY = herb(
            p(.45,-.59,-1.17, -.16,.63,-.76, -.34,-.56,-1.24, -.58,1.03),
            p(.75,-.47,-1.26, .47,.73,-.49, -.74,-.39,-1.41, .30,1.80),
            p(.77,-.52,-1.25, .53,.70,-.48, -.77,-.45,-1.37, .42,1.45), 12);

    private static final Move[] ICE_BASICS = {
        frost(FROST_IDLE, p(.48,-.57,-1.34, .15,.63,-.76, -.67,-1.32,-.91, -.04,0),
                p(.51,-.57,-1.22, .20,.70,-.68, -.67,-1.32,-.91, -.14,0), 6),
        frost(FROST_IDLE, p(.65,-.55,-1.33, .36,.66,-.66, -.67,-1.32,-.91, -.52,0),
                p(.69,-.57,-1.24, .48,.68,-.55, -.67,-1.32,-.91, -.62,0), 7),
        frost(FROST_IDLE, p(.46,-.45,-1.27, .14,.85,-.51, -.67,-1.32,-.91, -.08,0),
                p(.46,-.67,-1.30, .12,.60,-.79, -.67,-1.32,-.91, .12,0), 8)
    };

    private static final Move[] HERB_BASICS = {
        herb(p(.57,-.68,-1.05,.44,.62,-.65, -.67,-1.32,-.91,-.42,0),
                p(.46,-.60,-1.28,.21,.57,-.80, -.35,-.49,-1.38,-.16,1.55),
                p(.51,-.55,-1.23,.34,.72,-.60, -.42,-.56,-1.30,-.26,1.34), 7),
        herb(p(.47,-.67,-1.12,.29,.66,-.68, -.67,-1.32,-.91,-.08,0),
                p(.65,-.59,-1.26,.53,.57,-.63, -.52,-.47,-1.42,-.48,.41),
                p(.70,-.61,-1.15,.61,.62,-.49, -.32,-.54,-1.40,-.62,.90), 8),
        herb(p(.60,-.71,-1.08,.43,.56,-.70, -.67,-1.32,-.91,-.28,0),
                p(.50,-.52,-1.24,.24,.86,-.46, -.30,-.54,-1.35,.10,1.45),
                p(.55,-.48,-1.18,.32,.90,-.29, -.36,-.39,-1.41,.24,1.85), 9)
    };

    private static Move frost(Pose ready, Pose beat, Pose follow, double length) {
        return new Move(ready, beat, follow, .95, Math.min(3.3, length * .48), length);
    }

    private static Move herb(Pose ready, Pose beat, Pose follow, double length) {
        return new Move(ready, beat, follow, 1.4, Math.min(5, length * .56), length);
    }

    private static Move volley(int shot) {
        if (shot == 2) {
            // Heavy 3rd icicle: drawback anticipation -> deep low forward spear thrust.
            Pose ready = p(.62,-.60,-.96, .30,.78,-.55, -.46,-.56,-1.24, -.42,.10);
            Pose beat = p(.48,-.63,-1.42, -.06,.46,-.89, -.44,-.52,-1.38, .44,.28);
            Pose follow = p(.51,-.65,-1.27, .02,.56,-.83, -.48,-.58,-1.28, .26,.08);
            return frost(ready, beat, follow, 8.5);
        }
        boolean second = shot == 1;
        Pose beat = p(second?.46:.56, second?-.52:-.54, second?-1.35:-1.34,
                second?-.04:.24, second?.76:.74, second?-.65:-.63, -.44, -.45, -1.34, second?.06:-.14, .18);
        Pose follow = p(second?.50:.58, -.56, -1.21,
                second?.04:.26, second?.80:.78, second?-.60:-.57, -.48, -.52, -1.24, second?-.04:-.18, .04);
        return frost(FROST_IDLE, beat, follow, second ? 5.5 : 5.2);
    }

    public static final double FROST_INSPECT_DURATION = 64.0;
    public static final double HERB_INSPECT_DURATION = 66.0;
    private record InspectKey(double t, Pose pose) {}
    // 「凝霜 · 倾杖落雪」: lean staff forward-diagonal bringing crystal crown close in lower-right foreground -> serene spin & frost bloom -> baton roll -> crisp double tap-plant -> settle.
    private static final InspectKey[] FROST_INSPECT = {
            new InspectKey(0.00, FROST_IDLE),
            new InspectKey(0.11, p(.58, -.60, -1.04, .22, .90, -.38, -.32, -1.32, -.91, -.26, 0)),
            new InspectKey(0.26, p(.62, -.54, -1.02, -.10, .42, -.90, -.67, -1.32, -.91, .72, 0)),
            new InspectKey(0.50, p(.60, -.52, -1.04, -.12, .38, -.92, -.67, -1.32, -.91, 2.55, 0)),
            new InspectKey(0.64, p(.58, -.54, -1.06, .08, .72, -.69, -.67, -1.32, -.91, 4.95, 0)),
            new InspectKey(0.73, p(.53, -.66, -1.08, .10, .97, -.22, -.67, -1.32, -.91, -.22, 0)),
            new InspectKey(0.79, p(.53, -.56, -1.08, .11, .95, -.28, -.67, -1.32, -.91, -.24, 0)),
            new InspectKey(0.85, p(.53, -.65, -1.08, .10, .97, -.22, -.67, -1.32, -.91, -.22, 0)),
            new InspectKey(0.92, p(.54, -.52, -1.09, .12, .94, -.31, -.67, -1.32, -.91, -.24, 0)),
            new InspectKey(1.00, FROST_IDLE)
    };
    // 「丹心 · 倾叶承露」: cradle leaf-cup high in mid-right view -> weigh & bloom spirit dew -> graceful botanical twirl -> soft rooted tap-plant -> settle.
    private static final InspectKey[] HERB_INSPECT = {
            new InspectKey(0.00, HERB_IDLE),
            new InspectKey(0.13, p(.47, -.44, -.95, .18, .66, -.73, -.67, -1.32, -.91, -.42, 0)),
            new InspectKey(0.26, p(.44, -.40, -.92, .08, .50, -.86, -.67, -1.32, -.91, .32, 0)),
            new InspectKey(0.42, p(.46, -.39, -.93, .16, .56, -.81, -.67, -1.32, -.91, 1.18, 0)),
            new InspectKey(0.62, p(.52, -.44, -1.00, .26, .80, -.54, -.67, -1.32, -.91, 4.78, 0)),
            new InspectKey(0.73, p(.53, -.62, -1.06, .24, .93, -.28, -.67, -1.32, -.91, -.18, 0)),
            new InspectKey(0.81, p(.55, -.52, -1.07, .36, .87, -.34, -.67, -1.32, -.91, -.26, 0)),
            new InspectKey(0.90, p(.56, -.58, -1.08, .44, .82, -.38, -.67, -1.32, -.91, -.30, 0)),
            new InspectKey(1.00, HERB_IDLE)
    };

    private record Clip(int ability, int signal, double start, double until, Pose from,
                        Move move, double sample, double oldProgress, double progress) {}
    private Clip clip;
    private int combo = -1;
    private double fired = Double.NEGATIVE_INFINITY;
    private double inspectStart = Double.NEGATIVE_INFINITY;
    private final boolean frost;
    private final Pose idle;

    public StaffHandMotion(boolean frost) {
        this.frost = frost;
        idle = frost ? FROST_IDLE : HERB_IDLE;
    }

    public void reset() {
        clip = null;
        combo = -1;
        fired = Double.NEGATIVE_INFINITY;
        inspectStart = Double.NEGATIVE_INFINITY;
    }

    public int combo() { return combo; }

    public double inspectDuration() { return frost ? FROST_INSPECT_DURATION : HERB_INSPECT_DURATION; }

    public boolean inspecting(double now) {
        return Double.isFinite(now) && Double.isFinite(inspectStart)
                && now >= inspectStart && now < inspectStart + inspectDuration()
                && (clip == null || now >= clip.until);
    }

    public double inspectProgress(double now) {
        if (!inspecting(now)) return 0.0;
        return (now - inspectStart) / inspectDuration();
    }

    public boolean inspect(double now) {
        if (!Double.isFinite(now) || active(now)) return false;
        inspectStart = now;
        return true;
    }

    public void cancelInspect(double now) {
        if (!inspecting(now)) return;
        Pose from = pose(now);
        inspectStart = Double.NEGATIVE_INFINITY;
        clip = new Clip(0, STOP, now, now + 3.5, from, null, now, 0, 0);
    }

    public boolean active(double now) { return (clip != null && now >= clip.start && now < clip.until) || inspecting(now); }

    public double releaseAge(double now) {
        if (clip == null || now < clip.start || now >= clip.until) return Double.POSITIVE_INFINITY;
        return switch (clip.signal) {
            case BASIC, CAST, SELF -> now - clip.start;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    public void cue(int ability, int signal, double now, int life, double value, double cooldown) {
        if (signal == STOP) {
            if (clip != null && clip.ability == ability && held(clip.signal)) abort(now);
            return;
        }
        // A periodic tether refresh must never preempt an attack, another cast or a point preview.
        if (!frost && ability == 5 && signal == AIM && active(now) && clip.ability != 5) return;
        if (signal == BASIC) {
            combo = now - fired > Math.max(22, cooldown * 1.6) ? 0 : (combo + 1) % 3;
            fired = now;
        }
        Move move = getMove(ability, signal, value);
        if (move == null) return;
        Pose from = pose(now);
        inspectStart = Double.NEGATIVE_INFINITY;
        if (held(signal)) {
            boolean refresh = clip != null && clip.ability == ability && clip.signal == signal && now < clip.until;
            double progress = refresh ? progress(now) : 0;
            clip = new Clip(ability, signal, refresh ? clip.start : now, now + life,
                    refresh ? clip.from : from, move, now, progress, Math.clamp(value, 0, 1));
        } else {
            clip = new Clip(ability, signal, now, now + move.length, from, move, now, 0, 0);
        }
    }

    public void abort(double now) {
        if (inspecting(now)) { cancelInspect(now); return; }
        if (clip == null || clip.signal == STOP || now >= clip.until) return;
        clip = new Clip(clip.ability, STOP, now, now + 3.5, pose(now), null, now, 0, 0);
    }

    public Pose pose(double now) {
        if (inspecting(now)) {
            var keys = frost ? FROST_INSPECT : HERB_INSPECT;
            double u = (now - inspectStart) / inspectDuration();
            for (int i = 1; i < keys.length; i++) {
                if (u <= keys[i].t) {
                    return ease(keys[i - 1].pose, keys[i].pose,
                            (u - keys[i - 1].t) / (keys[i].t - keys[i - 1].t));
                }
            }
            return idle;
        }
        if (clip == null || now >= clip.until) return idle;
        double age = Math.max(0, now - clip.start);
        if (clip.signal == STOP) return ease(clip.from, idle, age / 3.5);
        Move m = clip.move;
        if (held(clip.signal)) {
            Pose target = clip.signal == HOLD ? ease(LOCK, COMPRESS, progress(now)) : m.ready;
            return ease(ease(clip.from, target, age / 2.5), idle, (now - clip.until + 1.75) / 1.75);
        }
        if (age <= m.snap) {
            double t = Math.clamp(age / m.snap, 0, 1);
            // Quadratic through a short anticipation pose; no client-side fake release on click.
            return clip.from.toward(m.ready, t).toward(m.ready.toward(m.beat, t), t);
        }
        if (age < m.drift) return ease(m.beat, m.follow, (age - m.snap) / (m.drift - m.snap));
        return ease(m.follow, idle, (age - m.drift) / (m.length - m.drift));
    }

    private static boolean held(int signal) { return signal == AIM || signal == HOLD; }

    private double progress(double now) {
        return clip.oldProgress + (clip.progress - clip.oldProgress) * Math.clamp((now - clip.sample) / 2, 0, 1);
    }

    private Move getMove(int ability, int signal, double value) {
        if (signal == BASIC) return (frost ? ICE_BASICS : HERB_BASICS)[combo];
        if (frost) return switch (ability) {
            case 2 -> volley((int) Math.clamp(value, 0, 2));
            case 3 -> BRACE;
            case 4 -> signal == AIM ? frost(LOCK, LOCK, LOCK, 8) : ZERO;
            case 5 -> LANCE;
            case 6 -> EXPANSE;
            case 7 -> BASTION;
            default -> null;
        };
        return switch (ability) {
            case 2 -> signal == SELF ? DEW_IN : DEW;
            case 3 -> SEED;
            case 4 -> ARRAY;
            case 5 -> signal == SELF ? THREAD_IN : THREAD;
            case 6 -> GROVE;
            case 7 -> CANOPY;
            default -> null;
        };
    }

    private static Pose ease(Pose from, Pose to, double fraction) {
        double t = Math.clamp(fraction, 0, 1);
        return from.toward(to, t * t * (3 - 2 * t));
    }
}
