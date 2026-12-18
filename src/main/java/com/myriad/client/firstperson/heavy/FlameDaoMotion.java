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
    private int cut=-1;
    private double start=Double.NEGATIVE_INFINITY,duration,entryRight,entryLeft,anchorRight,anchorLeft;
    private Pose entry=IDLE;
    private Pose entryBefore=IDLE;
    public boolean attack(double tick,double recoveryTicks){
        return attack(tick, recoveryTicks, tick, tick - MeleeStrokeTiming.ENTRY_SAMPLE);
    }
    boolean attack(double tick, double recoveryTicks, double previousTime, double priorTime) {
        var previous=frame(previousTime);
        return attack(tick,recoveryTicks,previous.pose(),sample(priorTime),
                FlameDaoRig.turn(previous,false),FlameDaoRig.turn(previous,true));
    }
    public boolean attack(double tick,double recoveryTicks,FlameSkillMotion.Frame previous){
        return attack(tick,recoveryTicks,previous.main(),previous.main(),FlameSkillRig.turn(previous,false),FlameSkillRig.turn(previous,true));
    }
    private boolean attack(double tick,double recoveryTicks,Pose previous,Pose prior,double right,double left){
        if(!Double.isFinite(tick)||tick==start)return false;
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
        if(!Double.isFinite(tick)||cut<0||tick<start||tick>=start+duration)return IDLE;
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
    public void reset(){cut=-1;start=Double.NEGATIVE_INFINITY;duration=0;entry=entryBefore=IDLE;entryRight=entryLeft=anchorRight=anchorLeft=0;}
}
