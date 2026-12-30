package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.WarSpiritModels;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.skills.yunsheng.SpiritCues.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Folded ivory paper, celadon glaze, and champagne-gold silk with sparse ground coverage. */
public final class SpiritVfxGeometry {
    static final int LINKED = 11, DORMANT = 12;
    private static final int IVORY=0xFFF9E0, JADE=0xA6EDD7, GOLD=0xF1C982;

    public static AbilityVfxPayload chimeWake(AbilityVfxPayload p) {
        if (p.theme()!=9 || p.variant()!=0 || !WarSpiritModels.flight(p) || p.from().distanceToSqr(p.to())<1e-8)
            return null;
        return new AbilityVfxPayload(p.owner(),-1,9,0,TRAIL,p.from(),p.to(),.12f,0,5,p.started(),false);
    }

    /** A ring seen down the shaft stays open. Folded papers separate in depth, then drift away. */
    private static void resonance(AbilityMeshBuilder b, Vec3 at, Vec3 f, Vec3 side, Vec3 up, boolean direct) {
        double t=b.progress, open=1-Math.pow(1-t,3);
        int frame=b.reduced ? 0 : (int)(t*4);
        if (direct) {
            b.frame(at,side.add(up.scale(.34)),up,.35,.16,SPIRIT_HD_RIBBON,frame,IVORY,.96*(1-t));
            b.frame(at,side,up,.26+.29*open,.24+.28*open,SPIRIT_HD_FLAKES,frame,.98);
            return;
        }
        Vec3 center=at.subtract(f.scale(.36));
        double extent=.21+.44*open;
        b.frame(center,side,up.add(f.scale(.48)),extent,extent,SPIRIT_HD_RIM,frame,.95);
        if (!b.reduced && t>.12)
            b.frame(at,side.add(f.scale(-.61)),up,extent*1.26,extent*1.24,SPIRIT_HD_RIM,frame+1,JADE,.76*(1-t));
        for (int sign : new int[]{-1,1}) {
            Vec3 fold=side.scale(sign*.92).add(up.scale(.42));
            Vec3 point=center.add(fold.scale(extent)).add(up.scale(.17*t-.17)).add(f.scale(sign*.15*open));
            b.frame(point,fold,up,.18,.23,SPIRIT_HD_SIGIL,frame+sign,sign==1?GOLD:IVORY,.98);
            if (!b.reduced) {
                b.frame(point,fold,up,.31,.38,SPIRIT_HD_FLAKES,frame,.88);
                b.frame(point.subtract(up.scale(.14*t)),up.add(fold.scale(.5)),fold,.37,.09,SPIRIT_HD_RIBBON,frame,.94);
            }
        }
    }

    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced) {
        var b=new AbilityMeshBuilder(p,age,reduced,maxQuads(p));
        Vec3 at=p.from(),end=p.to(),f=direction(at,end),s=side(f),up=s.cross(f).normalize();
        double r=Math.max(.12,p.radius()),t=b.progress,clock=b.clock;
        // Four cells at three quarters of a frame per tick. A 120-tick wrap would skip two cells.
        int k=reduced ? 0 : (int)Math.floor(clock*.75 % 4);
        switch(p.kind()) {
            case ARC -> {
                // Fold out toward the cast, leaving the first-person sightline clear.
                Vec3 pos=at.add(f.scale(.28+.68*t)).add(0,-.24,0);
                for(int sign:new int[]{-1,1}) {
                    Vec3 wing=pos.add(s.scale(sign*r*(1-t*.6)));
                    b.frame(wing,s,up,r*.47,r*.64,SPIRIT_HD_SIGIL,k,p.angle()==MAIN?IVORY:JADE,.87);
                }
            }
            case FLIGHT -> {
                if(at.distanceToSqr(end)<1e-8)break;
                Vec3 head=at.lerp(end,Math.clamp(age,0,1));
                if (p.variant()==0 && WarSpiritModels.flight(p)) {
                    if (age<1) {
                        WarSpiritModels.chime(b,head,f,s.scale(-1));
                        b.frame(head,s,up,.19,.19,SPIRIT_HD_RIM,k,.94);
                        if(!reduced)b.frame(head,s,up,.25,.25,SPIRIT_HD_FLAKES,k,.92);
                    }
                    break;
                }
                boolean hollow=p.angle()==MIRROR || p.angle()==ECHO;
                if(WarSpiritModels.flight(p))WarSpiritModels.crane(b,head,f,s.scale(-1),clock,hollow);
                Vec3 tail=at.subtract(f.scale(.64)),tip=head.subtract(f.scale(.26));
                if (p.angle()==RETURN || hollow) {
                    for(int sign:new int[]{-1,1}) {
                        Vec3 off=s.scale(sign*.11);
                        ribbon(b,tail.add(off),tip.add(off),up,.075,k+sign,.9);
                    }
                } else ribbon(b,tail,tip,s,.19,k,.96);
                if(!reduced) {
                    ribbon(b,tail.add(up.scale(.075)),tip.add(up.scale(.075)),up,.15,k+2,.79);
                    b.frame(head.subtract(f.scale(.49)),s,up,.72,.29,SPIRIT_HD_FLAKES,k,.84);
                }
            }
            case BEAM -> {
                if(at.distanceToSqr(end)<1e-8)break;
                if (p.variant()==2) {
                    ribbon(b,at,end,s,.052,k,p.angle()==2?.14:.36);
                    break;
                }
                boolean closing=p.angle()==1;
                b.rod(at,end,closing?.034:.021,IVORY,JADE,GOLD,.98);
                ribbon(b,at.add(up.scale(.033)),end.add(up.scale(.033)),s,closing?.22:.13,k,.93);
                int n=reduced?1:3;
                for(int i=0;i<n;i++) {
                    double fraction=(i+1.0)/(n+1);
                    double tension=closing?1:Math.min(1,p.angle()+age/SpiritTetherSkill.TETHER_TICKS);
                    double slide=closing?t*(1-fraction)*.9:
                            tension*(1-fraction)*.48+.07*(1-tension)*Math.sin(clock*.46+i);
                    Vec3 pos=at.lerp(end,fraction+slide);
                    b.frame(pos,f,up,.26,.18,SPIRIT_HD_SIGIL,k+i,.96);
                    b.frame(pos,s,up,.13,.16,SPIRIT_HD_SIGIL,k+i,GOLD,.94);
                }
            }
            case TRAIL -> {
                if(at.distanceToSqr(end)<1e-8)break;
                if (p.variant()==0) {
                    // Keep both edges within the received segment, including the very last clipped one.
                    double half=at.distanceTo(end)*.5;
                    Vec3 mid=at.lerp(end,.5);
                    b.frame(mid,f,up,half,.084*(1-t),SPIRIT_HD_RIBBON,k,.82);
                    if (!reduced) {
                        b.frame(mid,f,s,half,.10*(1-t),SPIRIT_HD_RIBBON,k+2,GOLD,.79);
                        b.frame(mid,s,up,.13+.11*t,.13+.11*t,SPIRIT_HD_RIM,k,JADE,.77*(1-t));
                    }
                    break;
                }
                if(p.angle()==EXTENDED) {
                    ribbon(b,at,end,s,.31,k,.98);
                    b.frame(at.lerp(end,.5),s,up,.24,.22,SPIRIT_HD_SIGIL,k,GOLD,.86);
                    break;
                }
                for(int sign:new int[]{-1,1}) {
                    Vec3 off=s.scale(sign*.40).add(0,.10*sign,0);
                    ribbon(b,at.add(off),end.add(off),up,.20,k+sign,.94);
                }
                if(!reduced)b.frame(at.lerp(end,.5),s,up,.53,.32,SPIRIT_HD_FLAKES,k,.83);
            }
            case SHIELD -> {
                int n=p.variant()==7&&!reduced?4:2;
                double opening=p.angle()==360?Math.min(1,(age+1)*.42):1;
                for(int i=0;i<n;i++) {
                    // Fixed sides read as contract pages, not an opaque rotating shell.
                    double a=(i+(n==2?.5:0))*Math.PI*2/n+.29;
                    Vec3 pos=circle(at,(r+.17)*opening,a,.83+i%2*.18);
                    Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                    double height=p.variant()==7?.65:p.variant()==0?.46:.37;
                    b.frame(pos,tangent,UP,.31,height,SPIRIT_HD_SIGIL,k+i,.94);
                    if(p.angle()==360&&!reduced)b.frame(pos.add(0,.08,.025),tangent,UP,.40,height*.78,SPIRIT_HD_FLAKES,k+i,.67);
                }
                rim(b,at,r+.23,k,.79);
            }
            case SEAL -> {
                if (p.angle()==ENTRY) {
                    for(int i=0;i<4;i++) {
                        double a=i*Math.PI/2;
                        b.frame(circle(at,r,a,.20+.72*t),new Vec3(-Math.sin(a),0,Math.cos(a)),UP,
                                .15,.33,SPIRIT_HD_FLAKES,k,GOLD,.96);
                    }
                    rim(b,at,r*(1-.4*t),k,.95);
                } else if (p.angle()==SUBFIELD) {
                    int count=reduced?8:16;
                    for(int i=0;i<count;i++) {
                        double a=(i/(double)count+clock%120/120)*Math.PI*2;
                        Vec3 dot=circle(at,r,a,.22+.09*Math.sin(4*a));
                        Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                        b.frame(dot,tangent,UP,.22,.26,SPIRIT_HD_SIGIL,k+i,JADE,.96);
                        b.frame(dot,tangent,new Vec3(Math.cos(a),0,Math.sin(a)),.32,.17,SPIRIT_HD_FLAKES,k,.86);
                    }
                } else if (p.angle()==LAND) {
                    rim(b,at,r,k,.98);
                    if(!reduced)rim(b,at.add(0,.06,0),r*(.45+.55*t),k+1,.75);
                } else if (p.angle()==CLEANSE || p.angle()==OVERLAP || p.angle()==REFRESH) {
                    int color=p.angle()==OVERLAP?GOLD:JADE;
                    rim(b,at,r,k,.93);
                    for(int i=0;i<3;i++) {
                        double a=i*2*Math.PI/3+t*1.3;
                        Vec3 pos=circle(at,r*.79,a,.18+(p.angle()==REFRESH?.55:1.18*t));
                        b.frame(pos,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.19,.3,SPIRIT_HD_SIGIL,k+i,color,.93);
                    }
                } else if (p.angle()==BELL) {
                    Vec3 bell=at.add(0,.72+.055*Math.sin(clock*Math.PI/10),0);
                    rim(b,at,.49,k,.93);
                    b.frame(bell,X,UP,.23,.36,SPIRIT_HD_SIGIL,k,.95);
                    b.frame(bell,Z,UP,.23,.36,SPIRIT_HD_SIGIL,k,.95);
                    b.rod(bell.add(0,-.42,0),bell.add(0,-.31,0),.044,GOLD,IVORY,GOLD,.94);
                } else if (p.angle()==LINKED || p.angle()==DORMANT) {
                    boolean active=p.angle()==LINKED;
                    double a=clock*Math.PI/60;
                    Vec3 pos=circle(at,r,a,.76+.045*Math.sin(a*4));
                    b.frame(pos,X,UP,.15,.21,SPIRIT_HD_SIGIL,k,active?JADE:GOLD,active?.96:.56);
                    b.frame(pos,Z,UP,.15,.21,SPIRIT_HD_SIGIL,k,active?JADE:GOLD,active?.96:.56);
                } else if(WarSpiritModels.owns(p)) {
                    WarSpiritModels.beacon(b,at,f,s.scale(-1));
                    rim(b,at,r,k,.89);
                    b.frame(at.add(0,1.47,.014),s,UP,.26,.29,SPIRIT_HD_SIGIL,k,.92);
                    if(!reduced)b.frame(at.add(0,.061,0),X,Z,r*.84,r*.84,SPIRIT_HD_FLAKES,k,.52);
                } else if(p.variant()==1) {
                    double expanding=r*(.55+.45*t);
                    rim(b,at,expanding,k,.98);
                    rim(b,at.add(0,.065,0),expanding*.69,k+2,.78);
                } else if(p.variant()==6&&p.angle()==359) {
                    rim(b,at,r,k,.90);
                    b.frame(at.add(0,.12,0),X,Z,r*.52,r*.52,SPIRIT_HD_FLAKES,k,.83);
                } else if(p.variant()==6&&p.life()>20) {
                    rim(b,at,r,k,.84);
                    int n=reduced?3:6;
                    for(int i=0;i<n;i++) {
                        double a=i*Math.PI*2/n;
                        b.frame(circle(at,r*.94,a,.51),new Vec3(-Math.sin(a),0,Math.cos(a)),UP,
                                .25,.35,SPIRIT_HD_SIGIL,k+i,.80);
                    }
                } else if(p.variant()==6) {
                    double size=r*(.18+t*.82);
                    rim(b,at,size,k,.98);
                    rim(b,at.add(0,.058,0),size*.74,k+2,.80);
                    int n=reduced?3:6;
                    for(int i=0;i<n;i++) {
                        double a=(i+.25)*Math.PI*2/n;
                        Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                        Vec3 pos=circle(at,size*.91,a,.12+Math.sin(t*Math.PI)*.46);
                        b.frame(pos,tangent,UP,.33,.21,SPIRIT_HD_FLAKES,k+i,.86);
                    }
                } else {
                    double size=r*(.61+t*.39);
                    rim(b,at,size,k,.94);
                    if(p.variant()==2||p.variant()==7)b.frame(at.add(0,.057,0),s,f,size*.55,size*.55,SPIRIT_HD_SIGIL,k,.83);
                }
            }
            case BURST -> {
                if (p.variant()==0 && (p.angle()==0 || p.angle()==41)) {
                    resonance(b,at,f,s,up,p.angle()==41);
                    break;
                }
                if (p.angle()==SILENCE || p.angle()==SLOW || p.angle()==ROOT || p.angle()==LOCK) {
                    boolean low=p.angle()==SLOW;
                    boolean root=p.angle()==ROOT || p.angle()==LOCK;
                    double squeeze=Math.max(0,1-t*3);
                    double extent=.44+squeeze*r*.55;
                    double height=low?.12:root?.48:.99;
                    int tint=low?JADE:GOLD;
                    rim(b,at,low?r*(.45+.55*t):extent,k,.95);
                    if(p.angle()==LOCK || low)rim(b,at.add(0,.15,0),extent*.84,k+1,.87);
                    for(int i=0;i<4;i++) {
                        double a=i*Math.PI/2+(low?t:0);
                        Vec3 pos=circle(at,extent,a,height+(low?squeeze*.38:0));
                        Vec3 axis=new Vec3(-Math.sin(a),0,Math.cos(a));
                        b.frame(pos,axis,UP,.24,low?.12:.33,SPIRIT_HD_SIGIL,k,tint,.98);
                        if(p.angle()==SILENCE) {
                            Vec3 slash=axis.scale(.24).add(0,.22,0);
                            b.rod(pos.subtract(slash),pos.add(slash),.026,IVORY,GOLD,GOLD,1);
                        }
                    }
                    break;
                }
                double radius=p.variant()==6||p.variant()==4&&r>2.5?r*(.14+t*.86):r*(.53+t*.47);
                rim(b,at,radius,k,.96);
                if(p.variant()==6||p.variant()==4&&r>2.5) {
                    rim(b,at.add(0,.06,0),radius*.82,k+1,.78);
                    if(!reduced)b.frame(at.add(0,.14,0),X,Z,radius*.9,radius*.9,SPIRIT_HD_FLAKES,k,.70);
                } else {
                    Vec3 pos=at.add(0,p.angle()==1?0:.38+t*.19,0);
                    b.frame(pos,s,up,r*.76,r*.45,SPIRIT_HD_FLAKES,k,.98);
                    if(p.variant()==2&&p.angle()!=1)
                        b.frame(pos.add(0,.074,.017),s,up,r*.44,r*.51,SPIRIT_HD_SIGIL,k+1,.86);
                    else if(p.variant()==3)b.frame(pos,s,up,r*.38,r*.64,SPIRIT_HD_SIGIL,k+1,.91);
                }
            }
            default -> {
                b.frame(at.add(0,.15,0),s,UP,r*.67,r*.45,SPIRIT_HD_SIGIL,k,.94);
                b.frame(at.add(0,.022,0),X,Z,r,r,SPIRIT_HD_RIM,k,.87);
            }
        }
        return b.result();
    }

    private static void rim(AbilityMeshBuilder b,Vec3 at,double size,int frame,double alpha) {
        b.frame(at.add(0,.026,0),X,Z,size,size,SPIRIT_HD_RIM,frame,alpha);
    }

    private static void ribbon(AbilityMeshBuilder b,Vec3 a,Vec3 z,Vec3 normal,double h,int frame,double alpha) {
        double length=a.distanceTo(z);
        if(length>.015)b.frame(a.lerp(z,.5),direction(a,z),normal,length*.53,h,SPIRIT_HD_RIBBON,frame,alpha);
    }
}
