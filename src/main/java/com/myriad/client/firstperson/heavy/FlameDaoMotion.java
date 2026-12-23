package com.myriad.client.firstperson.heavy;

import com.myriad.client.firstperson.MeleeStrokeTiming;
/** Fenjue's three local view-model cuts. Never schedules hits or changes attack recovery. */
public final class FlameDaoMotion {
    public record Pose(double x,double y,double z,double pitch,double yaw,double roll) {
        private double v(int i){return switch(i){case 0->x;case 1->y;case 2->z;case 3->pitch;case 4->yaw;default->roll;};}
    }
    public static final Pose IDLE=new Pose(.56,.28,-1.06,-18,-6,54);
    public record Frame(Pose pose,Pose before,Pose after,double progress,int cut,
                        double entryRight,double entryLeft,double anchorRight,double anchorLeft){}
    private record Key(double t,Pose p){}
    private static Key k(double t,double x,double y,double z,double pitch,double yaw,double roll){
        return new Key(t,new Pose(x,y,z,pitch,yaw,roll));
    }
    private static final Key[][] CUTS={
        // Right shoulder -> lower left; the wrist leads a forward descending arc.
        {new Key(0,IDLE),k(.20,.48,.01,-1.48,-10,8,18),
                k(.42,.12,-.24,-1.68,-42,0,64),k(.65,-.40,-.56,-1.49,-67,-8,128),
                k(.70,-.46,-.64,-1.52,-69,-9,132),k(.86,.04,-.85,-1.32,-50,-4,90),new Key(1,IDLE)},
        // Low left -> upper right. A rising return cut, not a second downward slap.
        {new Key(0,IDLE),k(.20,-.39,-.56,-1.48,-67,-8,128),
                k(.42,.08,-.25,-1.68,-42,0,64),k(.65,.49,.02,-1.49,-10,8,18),
                k(.70,.57,.09,-1.51,-7,10,14),k(.86,.64,-.60,-1.33,-35,5,28),new Key(1,IDLE)},
        // Mid-height right -> left, followed by a visible controlled return to low guard.
        {new Key(0,IDLE),k(.20,.53,-.29,-1.50,-70,0,-5),
                k(.42,.08,-.29,-1.72,-82,0,64),k(.65,-.43,-.29,-1.50,-70,0,135),
                k(.70,-.52,-.30,-1.53,-73,0,141),k(.86,-.03,-.81,-1.35,-52,0,101),new Key(1,IDLE)}
    };
    public static final double INSPECT_DURATION = 62.0;
    private static final double INSPECT_CANCEL_SPAN = 4.0;
    private record InspectKey(double t, Pose p, double roll) {}
    private static InspectKey ik(double t, double x, double y, double z,
                                 double pitch, double yaw, double roll, double bladeRoll) {
        return new InspectKey(t, new Pose(x, y, z, pitch, yaw, roll), bladeRoll);
    }
    // 「试炉 · 刮锋引焰」: heavy drop -> low horizontal forging-bar hold exposing +X cutting edge for molten wave -> snap ember-flick whip -> heavy rebound settle.
    private static final InspectKey[] INSPECT_KEYS = {
        new InspectKey(0.00, IDLE, 0.0),
        ik(0.10, .82, -.28, -1.04, -10, -8, 62, -.10),
        ik(0.22, .88, -.36, -1.16, -24, 14, 82, .35),
        ik(0.42, .92, -.40, -1.18, -26, 16, 84, .45),
        ik(0.58, .88, -.34, -1.16, -22, 12, 80, 1.55),
        ik(0.68, .90, .02, -1.10, -34, -16, 48, .22),
        ik(0.76, .88, -.26, -1.14, -18, -12, 70, -.18),
        ik(0.86, .60, .16, -1.09, -22, -4, 58, .05),
        ik(0.93, .59, .31, -1.06, -17, -7, 52, 0.0),
        new InspectKey(1.00, IDLE, 0.0)
    };
    private int cut=-1;
    private double start=Double.NEGATIVE_INFINITY,duration,entryRight,entryLeft,anchorRight,anchorLeft;
    private double inspectStart=Double.NEGATIVE_INFINITY,inspectCancelAt=Double.NEGATIVE_INFINITY,inspectCancelRoll;
    private Pose inspectCancelFrom=IDLE;
    private Pose entry=IDLE;
    private Pose entryBefore=IDLE;
    public boolean inspect(double tick){
        if(!Double.isFinite(tick)||activeAttack(tick)||inspecting(tick))return false;
        inspectStart=tick;inspectCancelAt=Double.NEGATIVE_INFINITY;inspectCancelFrom=IDLE;inspectCancelRoll=0;
        return true;
    }
    public void cancelInspect(double tick){
        if(!Double.isFinite(tick)||!inspecting(tick))return;
        if(Double.isFinite(inspectCancelAt)&&tick>=inspectCancelAt)return;
        inspectCancelFrom=sampleInspect(tick);inspectCancelRoll=inspectRoll(tick);
        inspectStart=Double.NEGATIVE_INFINITY;inspectCancelAt=tick;
    }
    public boolean inspecting(double tick){
        if(!Double.isFinite(tick)||activeAttack(tick))return false;
        if(Double.isFinite(inspectStart)&&tick>=inspectStart&&tick<inspectStart+INSPECT_DURATION)return true;
        return Double.isFinite(inspectCancelAt)&&tick>=inspectCancelAt&&tick<inspectCancelAt+INSPECT_CANCEL_SPAN;
    }
    /** Normalized [0..1] progress strictly during the main inspect playback (0 when cancelled/idle). */
    public double inspectProgress(double tick){
        if(!Double.isFinite(tick)||activeAttack(tick)||!Double.isFinite(inspectStart)
                ||tick<inspectStart||tick>=inspectStart+INSPECT_DURATION)return 0;
        return (tick-inspectStart)/INSPECT_DURATION;
    }
    private boolean activeAttack(double tick){
        return Double.isFinite(tick)&&cut>=0&&tick>=start&&tick<start+duration;
    }
    public double inspectRoll(double tick){
        if(!Double.isFinite(tick)||activeAttack(tick))return 0;
        if(Double.isFinite(inspectCancelAt)&&tick>=inspectCancelAt&&tick<inspectCancelAt+INSPECT_CANCEL_SPAN){
            double u=smooth((tick-inspectCancelAt)/INSPECT_CANCEL_SPAN);
            return inspectCancelRoll*(1-u);
        }
        if(!Double.isFinite(inspectStart)||tick<inspectStart||tick>=inspectStart+INSPECT_DURATION)return 0;
        double t=(tick-inspectStart)/INSPECT_DURATION;
        for(int i=1;i<INSPECT_KEYS.length;i++)if(t<=INSPECT_KEYS[i].t){
            double u=smooth((t-INSPECT_KEYS[i-1].t)/(INSPECT_KEYS[i].t-INSPECT_KEYS[i-1].t));
            return INSPECT_KEYS[i-1].roll+(INSPECT_KEYS[i].roll-INSPECT_KEYS[i-1].roll)*u;
        }
        return 0;
    }
    private Pose sampleInspect(double tick){
        if(Double.isFinite(inspectCancelAt)&&tick>=inspectCancelAt&&tick<inspectCancelAt+INSPECT_CANCEL_SPAN){
            return mixPose(inspectCancelFrom,IDLE,smooth((tick-inspectCancelAt)/INSPECT_CANCEL_SPAN));
        }
        if(!Double.isFinite(inspectStart)||tick<inspectStart||tick>=inspectStart+INSPECT_DURATION)return IDLE;
        double t=(tick-inspectStart)/INSPECT_DURATION;
        for(int i=1;i<INSPECT_KEYS.length;i++)if(t<=INSPECT_KEYS[i].t){
            double u=smooth((t-INSPECT_KEYS[i-1].t)/(INSPECT_KEYS[i].t-INSPECT_KEYS[i-1].t));
            return mixPose(INSPECT_KEYS[i-1].p,INSPECT_KEYS[i].p,u);
        }
        return IDLE;
    }
    private static Pose mixPose(Pose a,Pose b,double u){
        return new Pose(a.x+(b.x-a.x)*u,a.y+(b.y-a.y)*u,a.z+(b.z-a.z)*u,
                a.pitch+(b.pitch-a.pitch)*u,a.yaw+(b.yaw-a.yaw)*u,a.roll+(b.roll-a.roll)*u);
    }
    private static double smooth(double u){double c=Math.clamp(u,0,1);return c*c*(3-2*c);}
    public boolean attack(double tick,double recoveryTicks){
        return attack(tick, recoveryTicks, tick, tick - MeleeStrokeTiming.ENTRY_SAMPLE);
    }
    boolean attack(double tick, double recoveryTicks, double previousTime, double priorTime) {
        var previous=frame(previousTime);
        double extra=inspectRoll(previousTime);
        return attack(tick,recoveryTicks,previous.pose(),sample(priorTime),
                FlameDaoRig.turn(previous,false)+extra,FlameDaoRig.turn(previous,true)-extra);
    }
    public boolean attack(double tick,double recoveryTicks,FlameSkillMotion.Frame previous){
        return attack(tick,recoveryTicks,previous.main(),previous.main(),FlameSkillRig.turn(previous,false),FlameSkillRig.turn(previous,true));
    }
    private boolean attack(double tick,double recoveryTicks,Pose previous,Pose prior,double right,double left){
        if(!Double.isFinite(tick)||tick==start)return false;
        inspectStart=Double.NEGATIVE_INFINITY;inspectCancelAt=Double.NEGATIVE_INFINITY;inspectCancelFrom=IDLE;inspectCancelRoll=0;
        cut=cut<0||tick<start||tick-start>duration+28?0:(cut+1)%3;
        entry=previous;entryBefore=prior;start=tick;entryRight=right;entryLeft=left;
        duration=MeleeStrokeTiming.recovery(recoveryTicks);
        var anchor=frame(tickAt(.30));
        anchorRight=FlameDaoRig.target(anchor,false);anchorLeft=FlameDaoRig.target(anchor,true);
        return true;
    }
    private Pose value(Key[] keys,int i){return i==0?entry:keys[i].p;}
    private double slope(Key[] keys,int i,int axis){
        if (i==0) return (entry.v(axis) - entryBefore.v(axis)) *
                (MeleeStrokeTiming.HIT / (.42 * MeleeStrokeTiming.ENTRY_SAMPLE));
        if(i==keys.length-1)return 0;
        return (value(keys,i+1).v(axis)-value(keys,i-1).v(axis))/(keys[i+1].t-keys[i-1].t);
    }
    public Pose sample(double tick){
        if(!Double.isFinite(tick))return IDLE;
        if(!activeAttack(tick))return inspecting(tick)?sampleInspect(tick):IDLE;
        double t=path(tick);var keys=CUTS[cut];
        for(int i=1;i<keys.length;i++)if(t<=keys[i].t){
            double span=keys[i].t-keys[i-1].t,u=(t-keys[i-1].t)/span;
            double a=2*u*u*u-3*u*u+1,b=u*u*u-2*u*u+u,c=-2*u*u*u+3*u*u,d=u*u*u-u*u;
            var values=new double[6];
            for(int axis=0;axis<6;axis++)values[axis]=a*value(keys,i-1).v(axis)+b*span*slope(keys,i-1,axis)
                    +c*value(keys,i).v(axis)+d*span*slope(keys,i,axis);
            return new Pose(values[0],values[1],values[2],values[3],values[4],values[5]);
        }
        return IDLE;
    }
    public Frame frame(double tick){
        var p=sample(tick);
        if(!Double.isFinite(tick)||cut<0||tick<start||tick>=start+duration)
            return new Frame(p,p,p,-1,-1,0,0,0,0);
        double t=path(tick),at=tickAt(Math.clamp(t,.205,.645));
        return new Frame(p,sample(at-.006),sample(at+.006),t,cut,
                entryRight,entryLeft,anchorRight,anchorLeft);
    }
    public int index(){return cut;}
    public double tickAt(double path) { return start + MeleeStrokeTiming.age(path, .42, .65, duration); }
    private double path(double tick) { return MeleeStrokeTiming.path(tick-start, .42, .65, duration); }
    public double duration(){return duration;}
    public double started(){return start;}
    public void reset(){cut=-1;start=Double.NEGATIVE_INFINITY;duration=0;inspectStart=inspectCancelAt=Double.NEGATIVE_INFINITY;inspectCancelFrom=IDLE;inspectCancelRoll=0;entry=entryBefore=IDLE;entryRight=entryLeft=anchorRight=anchorLeft=0;}
}
