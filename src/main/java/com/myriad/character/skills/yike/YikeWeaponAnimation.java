package com.myriad.character.skills.yike;

/** Pure presentation math. Windups interpolate confirmed samples, never extrapolate time. */
public final class YikeWeaponAnimation {
    public static final double CLOSE_TICKS=4, RECOIL_TICKS=4, SNAPSHOT_TTL=5, BASIC_CYCLE_TICKS=5, MUZZLE_LOCAL_Y=14.68/16.0;
    public record Snapshot(int mode,int windup,double progress,long tick) {}
    /** Four-stage basic attack envelope: focus -> muzzle discharge -> axial recoil -> smooth settle. */
    public record BasicFrame(double focus,double muzzleFlash,double recoil,double settle) {}
    public static final BasicFrame BASIC_IDLE=new BasicFrame(0,0,0,0);
    /** Camera-space (+X right, +Y up, -Z forward) grip, normalized barrel axis and muzzle coordinates. */
    public record FirstPersonLayout(double palmX,double palmY,double palmZ,
                                    double axisX,double axisY,double axisZ,
                                    double muzzleX,double muzzleY,double muzzleZ) {}
    /** Angles are degrees; translations use model pixels, preserving the (8,8,8) grip. */
    public record Pose(double petal0,double petal1,double petal2,double ringSlide,
                       double latch,double ringTwist,double coreReady,double aimBlend,
                       double idleMobile,double recoil) {
        public double petal(int index){return index==0?petal0:index==1?petal1:petal2;}
        public double petalSway(int index,double time){return index==0?0:Math.sin(time*.5+index)*.10*idleMobile;}
        public Pose mix(Pose other,double weight){
            return new Pose(lerp(petal0,other.petal0,weight),lerp(petal1,other.petal1,weight),lerp(petal2,other.petal2,weight),
                    lerp(ringSlide,other.ringSlide,weight),lerp(latch,other.latch,weight),lerp(ringTwist,other.ringTwist,weight),
                    lerp(coreReady,other.coreReady,weight),lerp(aimBlend,other.aimBlend,weight),lerp(idleMobile,other.idleMobile,weight),0);
        }
    }
    public static final Pose CLOSED=new Pose(0,0,0,0,0,0,0,0,0,0);
    private YikeWeaponAnimation(){}
    private static double clamp(double value){return Math.max(0,Math.min(1,value));}
    private static double lerp(double a,double b,double weight){return a+(b-a)*clamp(weight);}
    private static double smooth(double value){double t=clamp(value);return t*t*(3-2*t);}
    private static double stage(double progress,double start,double end){return smooth((progress-start)/(end-start));}

    /** The current camera basis remains defined at straight-up/down pitch. */
    public static double[] screenRight(double lookX,double lookZ,double yawDegrees){
        double length=Math.hypot(lookX,lookZ);
        if(length<1E-4){double yaw=Math.toRadians(yawDegrees);return new double[]{-Math.cos(yaw),0,-Math.sin(yaw)};}
        return new double[]{-lookZ/length,0,lookX/length};
    }
    /** The grip's projected edge remains defined when the approved aim points sideways. */
    public static double[] gripRight(double x,double y,double z){
        double length=Math.sqrt(x*x+y*y+z*z);x/=length;y/=length;z/=length;
        boolean side=Math.abs(x)>.95;
        double projection=side?y:x;
        double rx=(side?0:1)-projection*x,ry=(side?1:0)-projection*y,rz=-projection*z;
        double norm=Math.sqrt(rx*rx+ry*ry+rz*rz);
        return new double[]{rx/norm,ry/norm,rz/norm};
    }

    public static BasicFrame basicMotion(double age){
        if(!Double.isFinite(age)||age<0||age>=BASIC_CYCLE_TICKS)return BASIC_IDLE;
        double focus=age<.65?smooth(age/.28)*(1-smooth((age-.32)/.33)):0;
        double muzzle=age>=.30&&age<1.15?smooth((age-.30)/.22)*(1-smooth((age-.55)/.60)):0;
        double recoil=age>=.45&&age<3.40?smooth((age-.45)/.38)*(1-smooth((age-.95)/2.45)):0;
        double settle=age>=1.60?smooth((age-1.60)/(BASIC_CYCLE_TICKS-1.60)):0;
        return new BasicFrame(focus,muzzle,recoil,settle);
    }

    /** Pure camera-space placement for idle, E-A lowered brace, E-B stabilized mobile, R-B beam and basic cycle. */
    public static FirstPersonLayout firstPersonLayout(int mode,double aimBlend,boolean left,double basicAge){
        double mirror=left?-1:1;
        double blend=clamp(aimBlend);
        double targetPalmX=(mode==1?.50:mode==2?.51:.49)*mirror;
        double targetPalmY=mode==1?-.42:mode==2?-.35:-.36;
        double targetPalmZ=mode==1?-1.02:mode==2?-1.05:-1.04;
        double palmX=lerp(.56*mirror,targetPalmX,blend);
        double palmY=lerp(-.46,targetPalmY,blend);
        double palmZ=lerp(-1.06,targetPalmZ,blend);
        double ax=-.16*mirror,ay=.26,az=-.95;
        double norm=Math.sqrt(ax*ax+ay*ay+az*az);
        ax/=norm;ay/=norm;az/=norm;
        // Blend toward forward camera axis (-Z) when aiming in stance/beam/windup.
        ax=lerp(ax,0,blend);ay=lerp(ay,0,blend);az=lerp(az,-1,blend);
        var basic=basicMotion(basicAge);
        double axial=.014*basic.focus()-.052*basic.recoil();
        ay+=.045*basic.recoil();
        norm=Math.sqrt(ax*ax+ay*ay+az*az);
        ax/=norm;ay/=norm;az/=norm;
        palmX+=ax*axial;palmY+=ay*axial;palmZ+=az*axial;
        double mx=palmX+ax*MUZZLE_LOCAL_Y,my=palmY+ay*MUZZLE_LOCAL_Y,mz=palmZ+az*MUZZLE_LOCAL_Y;
        return new FirstPersonLayout(palmX,palmY,palmZ,ax,ay,az,mx,my,mz);
    }

    public static Pose target(Snapshot snapshot){
        boolean mobile=snapshot.mode==2||snapshot.mode==0&&snapshot.windup==5;
        boolean active=snapshot.mode>0;
        boolean preparing=snapshot.windup==4||snapshot.windup==5||snapshot.windup==7;
        if(!active&&!preparing)return CLOSED;
        double progress=active?1:clamp(snapshot.progress);
        double unlocked=stage(progress,0,.16), petals=stage(progress,.15,.72);
        double focus=stage(progress,.58,1), core=stage(progress,.78,1);
        double angle=(mobile?16.5:30)*petals;
        return new Pose(mobile?0:angle,angle,angle,(mobile?.7425:1.35)*focus,
                .10*unlocked*(1-petals),7*unlocked*(1-stage(progress,.18,.52)),
                core,stage(progress,0,.6),snapshot.mode==2?1:0,0);
    }

    public static final class Controller {
        private Pose from=CLOSED,to=CLOSED;
        private double changed,span=1,received=Double.NEGATIVE_INFINITY,recoilStart=Double.NEGATIVE_INFINITY;
        private long lastTick=Long.MIN_VALUE,lastShot=Long.MIN_VALUE;
        private Snapshot latest;
        public void accept(Snapshot snapshot,double now){
            if(snapshot.tick<lastTick)return;
            if(snapshot.equals(latest)){received=now;return;}
            Pose target=target(snapshot);
            if(!target.equals(to)){
                from=base(now);to=target;changed=now;
                // The one-tick blend connects already acknowledged endpoints only.
                span=target.equals(CLOSED)?CLOSE_TICKS:1;
            }
            latest=snapshot;lastTick=snapshot.tick;received=now;
        }
        /** Called once for a visibility-validated, actual muzzle event; duplicate packets do not replay it. */
        public void fire(long started,double now){
            if(started<=lastShot)return;
            lastShot=started;recoilStart=now;
        }
        private Pose base(double now){return from.mix(to,smooth((now-changed)/span));}
        public Pose pose(double now){
            if(now-received>SNAPSHOT_TTL)return CLOSED;
            Pose pose=base(now);
            double age=now-recoilStart;
            double kick=age<0||age>=RECOIL_TICKS?0:smooth(age/.6)*(1-smooth((age-.6)/(RECOIL_TICKS-.6)));
            return new Pose(pose.petal0+1.8*kick*clamp(pose.petal0/10),
                    pose.petal1+1.8*kick*clamp(pose.petal1/10),pose.petal2+1.8*kick*clamp(pose.petal2/10),
                    pose.ringSlide-.20*kick,pose.latch,pose.ringTwist,pose.coreReady,pose.aimBlend,pose.idleMobile,kick==0?0:-.32*kick);
        }
        public void clear(){from=CLOSED;to=CLOSED;latest=null;lastTick=Long.MIN_VALUE;lastShot=Long.MIN_VALUE;
            received=Double.NEGATIVE_INFINITY;recoilStart=Double.NEGATIVE_INFINITY;}
    }
}
