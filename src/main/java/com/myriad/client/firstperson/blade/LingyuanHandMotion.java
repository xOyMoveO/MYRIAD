package com.myriad.client.firstperson.blade;

import com.myriad.client.firstperson.MeleeStrokeTiming;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.skills.lingyuan.LingyuanHandCues.*;

/** Authored local poses; only server cues choose a move or advance a held phase. */
public final class LingyuanHandMotion {
    public record Pose(Vec3 grip, Vec3 axis, Vec3 palm, double palmRoll, double point) {
        Pose mix(Pose to, double t) {
            return new Pose(grip.lerp(to.grip, t), axis.lerp(to.axis, t), palm.lerp(to.palm, t),
                    palmRoll + (to.palmRoll - palmRoll) * t, point + (to.point - point) * t);
        }
    }
    private record Move(Pose ready, Pose beat, Pose follow, double peak, double drift, double length) {}
    private record Clip(int skill, int phase, double start, double until, Pose from,
                        double sampledAt, double previous, double progress, Move move) {}
    private static final Vec3 HIDDEN = new Vec3(-.69, -1.34, -.91);
    public static final Pose IDLE = sword(.55,-.56,-1.03,.08,.80,-.59);
    private static final Pose THRUST = p(.40,-.56,-1.66,.06,.19,-.98, -.78,-.80,-.99,-.3,0);
    private static final Pose DASH_READY = sword(.68,-.65,-1.04,.16,.25,-.95);
    private static final Pose DASH_DOWN = sword(.54,-.70,-1.43,.21,.07,-.97);
    private static final Pose MANTLE_IN = p(.62,-.68,-1.25,-.59,.16,-.79, -.53,-.65,-1.26,.21,.85);
    private static final Pose MANTLE_OUT = p(.54,-.60,-1.35,-.53,.26,-.81, -.18,-.46,-1.51,1.0,1);
    private static final Pose MANTLE_HOOK = p(.65,-.57,-1.33,-.36,.43,-.83, -.54,-.49,-1.32,1.4,.8);
    private static final Pose ARRAY_AIM = p(.61,-.66,-1.09,.31,.33,-.89, -.39,-.48,-1.36,.40,1);
    private static final Pose ARRAY_PRESS = p(.60,-.77,-1.34,.20,.20,-.95, -.28,-.72,-1.63,-.43,1);
    private static final Pose RAIN_AIM = p(.63,-.61,-1.08,.42,.53,-.73, -.48,-.53,-1.25,1.6,0);
    private static final Pose RAIN_RISE = p(.71,-.55,-1.26,.44,.68,-.58, -.37,-.36,-1.48,1.88,.6);
    private static final Pose RAIN_PRESS = p(.70,-.66,-1.31,.43,.48,-.77, -.34,-.60,-1.60,-.68,1);
    private static final Pose HEAVEN_UP = p(.65,-.36,-1.10,.26,.93,-.25, -.54,-.38,-1.34,.58,1);
    private static final Pose HEAVEN_DOWN = p(.40,-.70,-1.51,.15,-.50,-.86, -.49,-.71,-1.42,-.64,.45);
    private static final Pose HEAVEN_SETTLE = sword(.52,-.75,-1.40,.19,-.35,-.92);

    private static final Move SHEATHE_GUARD = new Move(MANTLE_IN,MANTLE_OUT,MANTLE_HOOK,2,5,10);
    private static final Move STAMP = new Move(ARRAY_AIM,ARRAY_PRESS,ARRAY_PRESS,1.55,4,9);
    private static final Move RAIN = new Move(RAIN_RISE,RAIN_PRESS,RAIN_PRESS,3,5,11);
    private static final Move DASH_END = new Move(DASH_DOWN,DASH_DOWN,DASH_DOWN,1.3,2.4,6);
    private static final Move LAND = new Move(HEAVEN_DOWN,HEAVEN_SETTLE,HEAVEN_SETTLE,1.2,3.4,9);

    // A point-led thrust, a compact lift, then a short descending cut.
    private static final Pose POINT_READY = sword(.52,-.59,-.96,-.10,.21,-.97);
    private static final Pose POINT_HIT = sword(.37,-.55,-1.41,-.13,.12,-.98);
    private static final Pose POINT_FOLLOW = sword(.35,-.56,-1.51,-.13,.11,-.98);
    private static final Pose CUT_RIGHT = sword(.80,-.46,-1.23,.58,.63,-.62);
    private static final Pose CUT_UP = sword(.56,-.48,-1.36,.37,.61,-.70);
    private static final Pose CUT_OUT = sword(-.24,-.74,-1.42,-.48,-.09,-.87);
    private static final Move[] BASIC_MOVES = {
        new Move(POINT_READY,POINT_HIT,POINT_FOLLOW,.85,2.35,8),
        new Move(sword(.19,-.70,-1.20,-.28,.07,-.96),sword(.32,-.59,-1.39,.14,.43,-.89),CUT_UP,.85,2.35,8),
        new Move(CUT_RIGHT,sword(.21,-.62,-1.44,-.20,.11,-.97),CUT_OUT,.85,2.35,9)
    };

    public static final double INSPECT_DURATION = 68.0;
    private static final double INSPECT_CANCEL_SPAN = 4.0;
    private record InspectKey(double t, Pose pose, double roll) {}
    // 「脱手 · 御剑环身」: detach forward-right -> hover horizontally inverted -> telekinetic figure-8 orbit & 360° qi spin -> scouting dart -> snap recall catch!
    private static final InspectKey[] INSPECT_KEYS = {
            new InspectKey(0.00, IDLE, 0.0),
            new InspectKey(0.11, sword(.68, -.44, -1.06, .34, .68, -.65), -.25),
            new InspectKey(0.24, sword(.94, -.20, -1.32, -.10, .20, -.97), 1.10),
            new InspectKey(0.39, sword(.98, -.02, -1.48, -.42, -.16, -.89), Math.PI),
            new InspectKey(0.55, sword(.84, -.18, -1.56, -.08, -.10, -.99), 1.62 * Math.PI),
            new InspectKey(0.68, sword(.98, -.42, -1.42, .42, .12, -.90), 2.0 * Math.PI),
            new InspectKey(0.79, sword(.74, -.48, -1.78, .06, .16, -.98), 2.0 * Math.PI),
            new InspectKey(0.90, sword(.55, -.58, -1.01, .10, .82, -.56), 2.0 * Math.PI + .10),
            new InspectKey(1.00, IDLE, 2.0 * Math.PI)
    };

    private Clip clip;
    private Pose prior = IDLE;
    private int combo = -1;
    private double lastBasic = Double.NEGATIVE_INFINITY;
    private double inspectStart = Double.NEGATIVE_INFINITY;
    private double inspectCancelAt = Double.NEGATIVE_INFINITY;
    private Pose inspectCancelFrom = IDLE;
    private double inspectCancelRoll = 0.0;
    private double rollFadeStart = Double.NEGATIVE_INFINITY;
    private double rollFadeFrom = 0.0;
    private static final double ROLL_FADE_SPAN = 1.2;

    private static Pose p(double x, double y, double z, double ax, double ay, double az,
                          double lx, double ly, double lz, double palmRoll, double point) {
        return new Pose(new Vec3(x,y,z), new Vec3(ax,ay,az), new Vec3(lx,ly,lz), palmRoll, point);
    }
    private static Pose sword(double x,double y,double z,double ax,double ay,double az) {
        return new Pose(new Vec3(x,y,z), new Vec3(ax,ay,az), HIDDEN, 0, 0);
    }

    public void reset() {
        clip = null; prior = IDLE; combo = -1; lastBasic = Double.NEGATIVE_INFINITY;
        inspectStart = Double.NEGATIVE_INFINITY; inspectCancelAt = Double.NEGATIVE_INFINITY;
        inspectCancelFrom = IDLE; inspectCancelRoll = 0.0;
        rollFadeStart = Double.NEGATIVE_INFINITY; rollFadeFrom = 0.0;
    }
    public boolean inspecting(double now) {
        if (!Double.isFinite(now) || (clip != null && now < clip.until)) return false;
        if (Double.isFinite(inspectStart) && now >= inspectStart && now < inspectStart + INSPECT_DURATION) return true;
        return Double.isFinite(inspectCancelAt) && now >= inspectCancelAt && now < inspectCancelAt + INSPECT_CANCEL_SPAN;
    }
    public boolean inspect(double now) {
        if (!Double.isFinite(now) || active(now)) return false;
        inspectStart = now;
        inspectCancelAt = Double.NEGATIVE_INFINITY;
        inspectCancelFrom = IDLE;
        inspectCancelRoll = 0.0;
        rollFadeStart = Double.NEGATIVE_INFINITY;
        rollFadeFrom = 0.0;
        return true;
    }
    public void cancelInspect(double now) {
        if (!Double.isFinite(now) || !inspecting(now)) return;
        if (Double.isFinite(inspectCancelAt) && now >= inspectCancelAt) return;
        inspectCancelFrom = sampleInspectPose(now);
        inspectCancelRoll = Math.IEEEremainder(inspectRoll(now), 2.0 * Math.PI);
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectCancelAt = now;
    }
    public double inspectRoll(double now) {
        if (!Double.isFinite(now)) return 0.0;
        if (clip != null && now < clip.until) {
            if (Double.isFinite(rollFadeStart) && now >= rollFadeStart && now < rollFadeStart + ROLL_FADE_SPAN) {
                return rollFadeFrom * (1.0 - smooth((now - rollFadeStart) / ROLL_FADE_SPAN));
            }
            return 0.0;
        }
        if (Double.isFinite(inspectCancelAt) && now >= inspectCancelAt && now < inspectCancelAt + INSPECT_CANCEL_SPAN) {
            double u = smooth((now - inspectCancelAt) / INSPECT_CANCEL_SPAN);
            return inspectCancelRoll * (1.0 - u);
        }
        if (!Double.isFinite(inspectStart) || now < inspectStart || now >= inspectStart + INSPECT_DURATION) return 0.0;
        double u = (now - inspectStart) / INSPECT_DURATION;
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (u <= INSPECT_KEYS[i].t) {
                double frac = smooth((u - INSPECT_KEYS[i - 1].t) / (INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t));
                return INSPECT_KEYS[i - 1].roll + (INSPECT_KEYS[i].roll - INSPECT_KEYS[i - 1].roll) * frac;
            }
        }
        return 0.0;
    }
    public double basicStart(double now) { return clip != null && now < clip.until && clip.phase == BASIC ? clip.start : Double.NaN; }
    /** Orbit trail anchor start time strictly during main inspect playback (NaN otherwise). */
    public double inspectTrailStart(double now) {
        if (!Double.isFinite(now) || (clip != null && now < clip.until)) return Double.NaN;
        return Double.isFinite(inspectStart) && now >= inspectStart && now < inspectStart + INSPECT_DURATION
                ? inspectStart : Double.NaN;
    }
    public double inspectProgress(double now) {
        if (!Double.isFinite(now) || (clip != null && now < clip.until)) return 0.0;
        if (!Double.isFinite(inspectStart) || now < inspectStart || now >= inspectStart + INSPECT_DURATION) return 0.0;
        return (now - inspectStart) / INSPECT_DURATION;
    }
    public int combo() { return combo; }
    private static boolean held(int phase) { return phase == AIM || phase == DASH || phase == GATHER || phase == CHOP; }

    public void abort(double now) {
        if (inspecting(now)) { cancelInspect(now); return; }
        if (clip != null && now < clip.until && clip.phase != STOP) {
            var from = pose(now);
            prior = pose(now - MeleeStrokeTiming.ENTRY_SAMPLE);
            clip = new Clip(clip.skill, STOP, now, now+3.5, from, now, 0, 0, null);
        }
    }

    public void cue(int skill, int phase, double now, int life, double value) {
        if (phase == STOP) {
            if (clip != null && now < clip.until && clip.skill == skill && held(clip.phase)) abort(now);
            return;
        }
        if (phase == FINISH && (clip == null || now >= clip.until || clip.phase != DASH)) return;
        Pose from = pose(now);
        Pose before = pose(now - MeleeStrokeTiming.ENTRY_SAMPLE);
        double residualRoll = inspecting(now) ? Math.IEEEremainder(inspectRoll(now), 2.0 * Math.PI) : 0.0;
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectCancelAt = Double.NEGATIVE_INFINITY;
        inspectCancelFrom = IDLE;
        inspectCancelRoll = 0.0;
        if (Math.abs(residualRoll) > 1e-6) {
            rollFadeStart = now;
            rollFadeFrom = residualRoll;
        } else {
            rollFadeStart = Double.NEGATIVE_INFINITY;
            rollFadeFrom = 0.0;
        }
        if (phase == BASIC) {
            combo = now - lastBasic > Math.max(22, value * 1.6) ? 0 : (combo+1)%3;
            lastBasic = now;
        }
        if (held(phase)) {
            boolean same = active(now) && clip.phase == phase && clip.skill == skill;
            clip = new Clip(skill,phase,same?clip.start:now,now+life,same?clip.from:from,
                    now,same?progress(now):0,Math.clamp(value,0,1),null);
            return;
        }
        Move move = phase == BASIC ? BASIC_MOVES[combo] : phase == FINISH ? DASH_END : phase == IMPACT ? LAND :
                switch (skill) { case 3 -> SHEATHE_GUARD; case 4 -> volley((int)value); case 5 -> STAMP;
                    case 6 -> RAIN; default -> null; };
        if (phase == BASIC) move = new Move(guide(move.ready, MANTLE_IN), guide(move.beat, MANTLE_OUT),
                guide(move.follow, MANTLE_HOOK),
                MeleeStrokeTiming.HIT, MeleeStrokeTiming.END_OF_CUT, MeleeStrokeTiming.recovery(value));
        if (move != null) {
            prior = before;
            clip = new Clip(skill,phase,now,now+move.length,from,now,0,0,move);
        }
    }

    private static Pose guide(Pose sword, Pose fingers) {
        return new Pose(sword.grip, sword.axis, fingers.palm, fingers.palmRoll, fingers.point);
    }

    private static Move volley(int shot) {
        double y = shot == 1 ? -.42 : shot == 2 ? -.60 : -.50;
        var ready = p(.64,-.60,-1.23,.31,.66,-.72, -.53,-.61,-1.25,.32,1);
        var flick = p(.50,y-.12,-1.39,.15,.28+shot*.16,-.93, -.25,y,-1.61,shot==1?.93:shot==2?-.44:.35,1);
        var follow = p(.64,-.61,-1.27,.30,.62,-.75, -.39,y-.07,-1.39,.33,.88);
        return new Move(ready,flick,follow,1,2.45,shot==2?7:5.5);
    }

    public boolean active(double now) { return (clip != null && now < clip.until) || inspecting(now); }

    private Pose sampleInspectPose(double now) {
        if (Double.isFinite(inspectCancelAt) && now >= inspectCancelAt && now < inspectCancelAt + INSPECT_CANCEL_SPAN) {
            return ease(inspectCancelFrom, IDLE, (now - inspectCancelAt) / INSPECT_CANCEL_SPAN);
        }
        if (!Double.isFinite(inspectStart) || now < inspectStart || now >= inspectStart + INSPECT_DURATION) return IDLE;
        double u = (now - inspectStart) / INSPECT_DURATION;
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (u <= INSPECT_KEYS[i].t) {
                return ease(INSPECT_KEYS[i - 1].pose, INSPECT_KEYS[i].pose,
                        (u - INSPECT_KEYS[i - 1].t) / (INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t));
            }
        }
        return IDLE;
    }

    private double progress(double now) {
        double span = clip.phase == CHOP ? 1 : 2;
        return clip.previous + (clip.progress-clip.previous)*Math.clamp((now-clip.sampledAt)/span,0,1);
    }

    public Pose pose(double now) {
        if (clip == null || now >= clip.until) return inspecting(now) ? sampleInspectPose(now) : IDLE;
        double age = Math.max(0,now-clip.start);
        if (clip.phase == STOP) return carry(ease(clip.from,IDLE,age/3.5),age,3.5);
        if (held(clip.phase)) {
            double phase = progress(now);
            Pose target = switch (clip.phase) {
                case AIM -> clip.skill == 5 ? ARRAY_AIM : RAIN_AIM;
                case DASH -> ease(DASH_READY,THRUST,age/1.5);
                case GATHER -> ease(IDLE,HEAVEN_UP,.22+.78*phase);
                case CHOP -> HEAVEN_UP.mix(HEAVEN_DOWN,phase*phase);
                default -> IDLE;
            };
            return ease(ease(clip.from,target,age/(clip.phase==CHOP?1:2.1)),IDLE,(now-clip.until+1.4)/1.4);
        }
        Move m = clip.move;
        if (age <= m.peak) {
            double t = age/m.peak;
            // Ease through the preparatory pose before the contact frame.
            double u = t*t*(3-2*t);
            return carry(clip.from.mix(m.ready,u).mix(m.ready.mix(m.beat,u),u),age,m.peak);
        }
        if (age < m.drift) return ease(m.beat,m.follow,(age-m.peak)/(m.drift-m.peak));
        double returning = (age-m.drift)/(m.length-m.drift);
        if (clip.phase == BASIC) {
            Pose low = combo == 0 ? POINT_READY
                    : combo == 1 ? sword(.63,-.67,-1.32,.44,.27,-.86)
                    : sword(-.20,-.80,-1.37,-.52,-.16,-.84);
            if (returning < .40) return ease(m.follow,low,returning/.40);
            return ease(low,IDLE,(returning-.40)/.60);
        }
        return ease(m.follow,IDLE,returning);
    }

    public double edgeWeight(double now) {
        if (clip == null || now >= clip.until) return 0;
        double age = Math.max(0,now-clip.start);
        if (clip.phase == CHOP) return Math.clamp(progress(now)*5,0,1);
        if (clip.phase != BASIC || combo == 0) return 0;
        return Math.clamp(age/.75,0,1)*Math.clamp((clip.move.drift+.5-age)/.85,0,1);
    }

    public double edgeSample(double now) {
        if (edgeWeight(now)==0 || clip.phase!=BASIC) return now;
        return Math.clamp(now,clip.start+.85,clip.start+clip.move.drift-.14);
    }

    private static double smooth(double fraction) {
        double t=Math.clamp(fraction,0,1);
        return t*t*(3-2*t);
    }

    private static Pose ease(Pose from,Pose to,double fraction) {
        return from.mix(to,smooth(fraction));
    }

    private Pose carry(Pose p, double age, double span) {
        double f = MeleeStrokeTiming.carry(age,span);
        return new Pose(p.grip.add(clip.from.grip.subtract(prior.grip).scale(f)),
                p.axis.add(clip.from.axis.subtract(prior.axis).scale(f)),p.palm,p.palmRoll,p.point);
    }
}
