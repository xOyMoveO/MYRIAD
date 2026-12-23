package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.MeleeStrokeTiming;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.WarSpiritHandCues.*;

/** Camera-space keyframes; a pose has exactly one grip shared by weapon and hand. */
public final class WarSpiritHandMotion {
    private static final Vec3 HIDDEN = new Vec3(-.78, -1.16, -.70);
    public record Pose(Vec3 grip, Vec3 axis, double roll, Vec3 palm, double palmRoll, double edge) {
        Pose toward(Pose to, double u) {
            return new Pose(grip.lerp(to.grip,u), axis.lerp(to.axis,u).normalize(), mix(roll,to.roll,u),
                    palm.lerp(to.palm,u), mix(palmRoll,to.palmRoll,u), mix(edge,to.edge,u));
        }
    }
    private record Clip(Pose contact, Pose follow, double hit, double sweep, double duration) {}

    private static final Pose WAR_IDLE = p(.485,-.520,-1.025, .15,.93,-.34, -.10);
    private static final Pose SPIRIT_IDLE = p(.58,-.66,-.86, .12,.97,-.22, .06);
    private static final Pose WAR_BRACE = two(p(.50,-.57,-.99, -.95,.16,-.25, -.92), -.22,-.63,-1.02, -.52);
    private static final Pose WAR_DASH = p(.58,-.77,-1.03, .29,.18,-.94, -.60);
    private static final Pose WAR_RETURN = p(.67,-.75,-.71, .60,.50,-.55, -1.30);
    private static final Pose WAR_ASCEND = two(p(.68,-.42,-.82, .35,.90,-.24,-.93), -.44,-.53,-.91,-.34);
    private static final Pose WAR_DESCEND = two(p(.69,-.47,-1.01, .29,.55,-.79,-.58), -.36,-.54,-1.03,-.42);
    private static final Pose SPIRIT_GATHER = two(p(.30,-.65,-.95, .10,.98,-.19,-.23), -.24,-.66,-.98, .63);
    private static final Pose SPIRIT_DASH = p(.60,-.72,-.85, .37,.82,.44, .41);
    private static final Pose SPIRIT_GUIDE = two(p(.62,-.70,-.82, .26,.94,-.21,.15), -.45,-.54,-1.14,.30);

    public static final double WAR_INSPECT_DURATION = 64.0;
    public static final double SPIRIT_INSPECT_DURATION = 62.0;
    private record InspectKey(double t, Pose pose) {}
    // 「点兵 · 逐格燃势」: heavy canted spine reveal (copper_lock_0..3 facing camera) -> lock-by-lock hold -> sharp downward heft drop -> heave rebound settle.
    private static final InspectKey[] WAR_INSPECT = {
            new InspectKey(0.00, WAR_IDLE),
            new InspectKey(0.11, p(.54, -.60, -.98, .26, .88, -.39, -.18)),
            new InspectKey(0.22, p(.62, -.46, -1.06, -.10, .70, -.70, 2.35)),
            new InspectKey(0.46, p(.60, -.44, -1.09, -.14, .64, -.75, 2.52)),
            new InspectKey(0.60, p(.62, -.46, -1.07, -.06, .72, -.69, 2.32)),
            new InspectKey(0.71, p(.58, -.74, -1.10, .14, .34, -.93, -.42)),
            new InspectKey(0.78, p(.56, -.78, -1.07, .16, .42, -.89, -.36)),
            new InspectKey(0.88, p(.50, -.44, -1.05, .18, .94, -.29, -.06)),
            new InspectKey(1.00, WAR_IDLE)
    };
    // 「听铃 · 唤鹤」: graceful lift of celadon gold-ribbed bell -> gentle chime sway & rib rotation -> listening pause with soft palm framing -> serene settle.
    private static final InspectKey[] SPIRIT_INSPECT = {
            new InspectKey(0.00, SPIRIT_IDLE),
            new InspectKey(0.14, two(p(.46, -.54, -.74, .22, .94, -.26, .34), -.34, -.72, -1.06, .35)),
            new InspectKey(0.28, two(p(.35, -.49, -.78, -.12, .95, -.28, 1.28), -.26, -.66, -1.02, .52)),
            new InspectKey(0.44, two(p(.52, -.46, -.74, .28, .92, -.27, 2.48), -.30, -.64, -1.04, .44)),
            new InspectKey(0.60, two(p(.42, -.43, -.82, .08, .97, -.22, 1.52), -.28, -.68, -1.05, .48)),
            new InspectKey(0.76, two(p(.54, -.56, -.84, .18, .96, -.20, .38), -.44, -.82, -1.02, .22)),
            new InspectKey(0.89, p(.60, -.68, -.88, .14, .97, -.21, .12)),
            new InspectKey(1.00, SPIRIT_IDLE)
    };

    private final boolean war;
    private final Pose idle;
    private Pose start, startBefore, target;
    private Clip clip;
    private int skill = -1, phase = STOP, combo = -1;
    private double at, expires, lastBasic = Double.NEGATIVE_INFINITY;
    private double inspectStart = Double.NEGATIVE_INFINITY;

    public WarSpiritHandMotion(boolean war) {
        this.war=war;
        idle=war?WAR_IDLE:SPIRIT_IDLE;
        start=startBefore=target=idle;
    }

    public void reset() {
        start=startBefore=target=idle;clip=null;skill=-1;phase=STOP;combo=-1;at=expires=0;
        lastBasic=Double.NEGATIVE_INFINITY;inspectStart=Double.NEGATIVE_INFINITY;
    }

    public double inspectDuration() {
        return war ? WAR_INSPECT_DURATION : SPIRIT_INSPECT_DURATION;
    }

    public boolean inspect(double now) {
        if (!Double.isFinite(now) || active(now)) return false;
        inspectStart = now;
        return true;
    }

    public boolean inspecting(double now) {
        return Double.isFinite(now) && Double.isFinite(inspectStart)
                && now >= inspectStart && now < inspectStart + inspectDuration();
    }

    public double inspectProgress(double now) {
        if (!inspecting(now)) return 0;
        return (now - inspectStart) / inspectDuration();
    }

    public void cancelInspect(double now) {
        if (!inspecting(now)) return;
        var from = pose(now);
        startBefore = pose(now - MeleeStrokeTiming.ENTRY_SAMPLE);
        inspectStart = Double.NEGATIVE_INFINITY;
        start = from; target = idle; at = now; expires = now + 3; clip = null; skill = -1; phase = STOP;
    }

    public void abort(double now) {
        if (inspecting(now)) { cancelInspect(now); combo=-1; lastBasic=Double.NEGATIVE_INFINITY; return; }
        if (skill!=-1) stop(now);
        combo=-1;lastBasic=Double.NEGATIVE_INFINITY;
    }

    public void cancel(int variant, double now) { if(skill==variant)abort(now); }

    Vec3 strikeTravel(double tipDistance) {
        if(clip==null || clip.contact.edge()==0)return Vec3.ZERO;
        return clip.follow.grip().subtract(clip.contact.grip())
                .add(clip.follow.axis().subtract(clip.contact.axis()).scale(tipDistance));
    }

    public Pose pose(double now) {
        if (inspecting(now)) {
            InspectKey[] keys = war ? WAR_INSPECT : SPIRIT_INSPECT;
            double u = (now - inspectStart) / inspectDuration();
            for (int i = 1; i < keys.length; i++) {
                if (u <= keys[i].t) {
                    double frac = (u - keys[i - 1].t) / (keys[i].t - keys[i - 1].t);
                    return keys[i - 1].pose.toward(keys[i].pose, smooth(frac));
                }
            }
            return idle;
        }
        double time=Math.max(0,now-at);
        if (clip!=null) {
            if (!war && phase == BASIC && time < clip.hit) {
                double lift = clip.hit * .46;
                if (time < lift) return carry(start.toward(BELL_READY, smooth(time/lift)), time, lift);
                return BELL_READY.toward(clip.contact, smooth((time-lift)/(clip.hit-lift)));
            }
            if (phase == BASIC && war) {
                Pose ready = WAR_READY[combo];
                if (time < .36) return carry(start.toward(ready,smooth(time/.36)),time,.36);
                if (time < clip.hit) return ready.toward(clip.contact,smooth((time-.36)/(clip.hit-.36)));
            }
            if (time<clip.hit) return carry(start.toward(clip.contact,smooth(time/clip.hit)),time,clip.hit);
            if (time<clip.sweep) return clip.contact.toward(clip.follow,smooth((time-clip.hit)/(clip.sweep-clip.hit)));
            double returning = (time-clip.sweep)/(clip.duration-clip.sweep);
            if (phase == BASIC && war) {
                Pose low = combo == 1 ? p(.73,-.74,-1.28,.56,.25,-.79,-.55)
                        : p(-.20,-.86,-1.29,-.65,-.22,-.73,-.65);
                if (returning < .44) return clip.follow.toward(low,smooth(returning/.44));
                return low.toward(idle,smooth((returning-.44)/.56));
            }
            return clip.follow.toward(idle,smooth(returning));
        }
        if (now>=expires) return target.toward(idle,smooth((now-expires)/3));
        double span = phase == STOP ? 2.7 : 1.6;
        return carry(start.toward(target,smooth(time/span)),time,span);
    }

    public void cue(int variant,int signal,double now,int life,double value) {
        if (signal==STOP) {
            if (variant==skill && clip==null) stop(now);
            return;
        }
        if (signal==BASIC) {
            Pose from = pose(now), prior = pose(now-MeleeStrokeTiming.ENTRY_SAMPLE);
            inspectStart = Double.NEGATIVE_INFINITY;
            combo=now-lastBasic>Math.max(13,Math.min(36,value+8))?0:(combo+1)%3;
            lastBasic=now;
            Clip form=(war?WAR_BASIC:SPIRIT_BASIC)[combo];
            double speed=Math.clamp(value/8,.62,1);
            play(0,signal,now,new Clip(form.contact,form.follow,war ? MeleeStrokeTiming.HIT : form.hit*speed,
                    war ? 2.8 : form.sweep*speed, war ? MeleeStrokeTiming.recovery(value) : form.duration*speed),from,prior);
            return;
        }
        if (signal==FOLLOW && !war && clip!=null && skill!=variant && now<at+clip.duration) return;
        if (signal==AIM || signal==HOLD || signal==MOVE || signal==RETURN) {
            Pose next=hold(variant,signal,Math.clamp(value,0,1));
            if (next==null) return;
            if(skill!=variant || phase!=signal || !target.equals(next) || now>=expires) {
                var from = pose(now);
                startBefore=pose(now-MeleeStrokeTiming.ENTRY_SAMPLE);
                inspectStart = Double.NEGATIVE_INFINITY;
                start=from;target=next;at=now;skill=variant;phase=signal;clip=null;
            }
            expires=now+life;
            return;
        }
        Clip form=switch(signal) {
            case CAST -> (war?WAR_CAST:SPIRIT_CAST)[variant];
            case FOLLOW -> war?WAR_COUNTER:SPIRIT_TUG;
            case FINISH -> war?(variant==6?WAR_LAND:WAR_BRAKE):SPIRIT_ARRIVE;
            default -> null;
        };
        if (form!=null) play(variant,signal,now,form);
    }

    private void play(int variant,int signal,double now,Clip next) {
        play(variant,signal,now,next,pose(now),pose(now-MeleeStrokeTiming.ENTRY_SAMPLE));
    }

    private void play(int variant,int signal,double now,Clip next,Pose from,Pose prior) {
        inspectStart = Double.NEGATIVE_INFINITY;
        start=from;startBefore=prior;at=now;skill=variant;phase=signal;clip=next;
    }

    private void stop(double now) {
        var from = pose(now);
        startBefore=pose(now-MeleeStrokeTiming.ENTRY_SAMPLE);
        start=from;target=idle;at=now;expires=now+3;clip=null;skill=-1;phase=STOP;
    }

    private Pose carry(Pose pose, double time, double span) {
        double f = MeleeStrokeTiming.carry(time,span);
        return new Pose(pose.grip.add(start.grip.subtract(startBefore.grip).scale(f)),
                pose.axis.add(start.axis.subtract(startBefore.axis).scale(f)).normalize(),
                pose.roll + (start.roll-startBefore.roll)*f,pose.palm,pose.palmRoll,pose.edge);
    }

    private Pose hold(int variant,int signal,double value) {
        if (war) return switch(signal) {
            case AIM -> p(.65,-.70,-.82, .48,.60,-.64,-.63);
            case HOLD -> variant == 2 ? p(.60,-.39,-.87, .65,.71,-.27,-.81) : WAR_BRACE;
            case RETURN -> WAR_RETURN;
            case MOVE -> variant==6?WAR_ASCEND.toward(WAR_DESCEND,smooth((value-.24)/.65)):WAR_DASH;
            default -> null;
        };
        return switch(signal) {
            case AIM -> SPIRIT_GUIDE;
            case HOLD -> SPIRIT_GUIDE.toward(SPIRIT_GATHER,.38+.62*smooth(value));
            case MOVE -> SPIRIT_DASH;
            default -> null;
        };
    }

    private static final Clip[] WAR_CAST = {null,null,
            cut(p(.42,-.45,-1.04, -.26,.57,-.78,-.71),p(-.28,-.83,-1.13, -.88,.02,-.47,-.70)),
            null,null,
            cut(p(.43,-.57,-1.16, -.48,.42,-.76,-.54),p(.15,-.44,-1.05, -.52,.83,-.21,-.7)),
            null,
            beat(two(p(.35,-.57,-.91,-.90,.25,-.31,-.82), -.31,-.67,-1.05,.6),
                    two(p(.52,-.64,-.93,-.56,.63,-.54,-.73),-.43,-.69,-.96,.36))};

    private static final Clip[] SPIRIT_CAST = {null,null,
            beat(two(p(.50,-.59,-1.19,.15,.89,-.42,.24),-.30,-.51,-1.23,.32),
                    two(p(.59,-.64,-1.02,.29,.92,.20,-.38),-.59,-.62,-1.03,-.33)),
            beat(two(p(.61,-.65,-.87,.21,.97,-.10,-.11),-.35,-.53,-1.27,-.23),
                    two(p(.62,-.68,-.85,.32,.94,-.11,.21),-.24,-.61,-.94,.83)),
            beat(two(p(.50,-.74,-1.07,.21,.74,-.64,.41),-.41,-.64,-1.25,.90),
                    two(p(.56,-.78,-.95,.30,.91,-.29,-.17),-.48,-.76,-1.11,1.17)),
            null,
            beat(two(p(.51,-.45,-1.09,.41,.89,-.14,.47),-.48,-.50,-1.15,.36),
                    two(p(.65,-.56,-1.02,.42,.85,.24,-.34),-.75,-.59,-1.00,-.52)),
            beat(two(p(.29,-.51,-.97,.19,.98,-.07,.28),-.16,-.66,-1.03,.48),
                    two(p(.69,-.63,-1.04,.41,.90,.14,-.26),-.70,-.64,-1.07,-.45))};

    private static final Clip WAR_COUNTER = cut(p(.18,-.62,-1.09,-.86,.20,-.46,-.85),p(.66,-.43,-1.06,.57,.70,-.41,-.63));
    private static final Clip WAR_BRAKE = beat(p(.58,-.71,-.97,.45,.46,-.76,-.55),WAR_IDLE);
    private static final Clip WAR_LAND = cut(two(p(.45,-.44,-1.11,.18,.55,-.82,-.62),-.27,-.49,-1.13,.18),
            two(p(.34,-.68,-1.21,.17,-.17,-.97,-.70),-.38,-.80,-1.13,.33));
    private static final Clip SPIRIT_ARRIVE = beat(two(p(.57,-.58,-1.00,.32,.94,-.12,.21),-.50,-.54,-1.12,-.30),
            two(p(.68,-.61,-.96,.27,.95,.17,-.23),-.67,-.62,-1.03,-.57));
    private static final Clip SPIRIT_TUG = beat(two(p(.58,-.65,-.92,.18,.97,-.13,-.14),-.36,-.57,-1.12,.64),
            two(p(.63,-.70,-.81,.30,.94,.12,.27),-.39,-.71,-.85,.85));

    double basicStart(double now) {
        return war && phase == BASIC && clip != null && now < at+clip.duration ? at : Double.NaN;
    }

    boolean active(double now) {
        if (inspecting(now)) return true;
        return clip == null ? now < expires + 3 && (skill >= 0 || !start.equals(idle)) : now < at + clip.duration;
    }

    double releaseAge(double now) {
        return clip != null && now < at + clip.sweep ? now - at : Double.POSITIVE_INFINITY;
    }

    private static final Pose[] WAR_READY = {
        p(.68,-.25,-1.18,.55,.73,-.42,-.22),
        p(-.32,-.77,-1.09,-.87,.01,-.49,-.77),
        p(.70,-.64,-1.22,.81,.10,-.57,-.42)
    };
    private static final Clip[] WAR_BASIC = {
            cut(p(.45,-.48,-1.05,-.37,.53,-.77,-.64),p(-.32,-.77,-1.07,-.87,.01,-.49,-.77)),
            cut(p(.08,-.66,-1.11,-.31,.13,-.94,-.66),p(.68,-.43,-1.06,.50,.73,-.46,-.75)),
            cut(p(.36,-.65,-1.16,-.49,.06,-.87,-.60),p(-.37,-.67,-1.06,-.90,.07,-.43,-.74))};
    private static final Pose BELL_READY = p(.64,-.43,-1.02,.39,.90,.16,-.46);
    private static final Clip[] SPIRIT_BASIC = {
            beat(p(.54,-.59,-1.19,.07,.81,-.58,.31),p(.59,-.67,-.99,.20,.95,.23,-.30)),
            beat(p(.44,-.62,-1.06,-.31,.93,-.19,-.44),p(.30,-.71,-.93,-.44,.88,-.18,.14)),
            beat(p(.59,-.44,-1.01,.26,.95,-.18,.48),p(.68,-.57,-.92,.32,.91,.24,-.32))};

    private static Clip cut(Pose contact,Pose follow) { return new Clip(edge(contact,1),edge(follow,.78),.85,3.4,8); }
    private static Clip beat(Pose contact,Pose follow) { return new Clip(contact,follow,1.65,3.5,7); }
    private static Pose edge(Pose p,double e) { return new Pose(p.grip,p.axis,p.roll,p.palm,p.palmRoll,e); }
    private static Pose p(double x,double y,double z,double dx,double dy,double dz,double roll) {
        return new Pose(new Vec3(x,y,z),new Vec3(dx,dy,dz).normalize(),roll,HIDDEN,0,0);
    }
    private static Pose two(Pose p,double x,double y,double z,double roll) {
        return new Pose(p.grip,p.axis,p.roll,new Vec3(x,y,z),roll,p.edge);
    }
    private static double mix(double a,double b,double u) { return a+(b-a)*u; }
    private static double smooth(double x) { x=Math.clamp(x,0,1);return x*x*(3-2*x); }
}
