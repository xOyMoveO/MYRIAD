package com.myriad.character.skills.yike;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.RosterProjectileModels;
import com.myriad.character.ability.RosterVfxTuning;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static com.myriad.character.skills.yike.YikeVfx.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Three-wing photon-array stages. Swept trails and collimated rails retain confirmed endpoints. */
public final class YikeVfxGeometry {
    public static final int CORE=0xF1FCFF,PHOTON=0x5DDEFF,COBALT=0x18456B,GRAPHITE=0x15222E,ACCENT=0xA88AFF,PULSE=0xFF6AAE;
    private static final Vec3 UP=new Vec3(0,1,0),X=new Vec3(1,0,0),Z=new Vec3(0,0,1);
    // Packet classification and wake checks are shared across heroes. Only geometry needs the mesh.
    private static final class Mesh {
        static final RosterProjectileModels MODELS = RosterProjectileModels.load("yike_projectiles_mesh.json");
    }
    private final List<Quad> mesh=new ArrayList<>();
    private final float fade;private final double age,progress,time;private final boolean reduced;private final int limit;
    private YikeVfxGeometry(AbilityVfxPayload p,float age,boolean reduced){
        this.age=age;this.reduced=reduced;progress=age/p.life();time=(double)p.started()+age;
        fade=p.kind()==AbilityVfxGeometry.FLIGHT?1:(float)Math.min(1,(p.life()-age)/Math.max(1,p.life()*.25));
        limit=reduced?(p.kind()==AbilityVfxGeometry.FLIGHT?192:96):AbilityVfxGeometry.maxQuads(p);
    }
    public static boolean prismModel(AbilityVfxPayload p){
        return p.theme()==THEME&&p.kind()==AbilityVfxGeometry.BURST&&signal(p)==PRISM;
    }
    public static int signal(AbilityVfxPayload p){return (int)Math.floor(p.angle()+1E-4);}
    public static boolean continuousBeam(AbilityVfxPayload p){return p.theme()==THEME&&p.kind()==AbilityVfxGeometry.BEAM&&(signal(p)==BEAM||signal(p)==BEAM_END||signal(p)==SPLIT_BEAM);}
    /** Preparation packets carry authoritative windup progress in the fractional signal, not receipt age. */
    public static double preparation(AbilityVfxPayload p){return Math.clamp((p.angle()-signal(p))/.4,0,1);}
    public static boolean movingBody(AbilityVfxPayload p){return p.theme()==THEME&&p.kind()==AbilityVfxGeometry.FLIGHT&&p.instance()>0;}
    public static String modelKey(int signal,boolean reduced){
        String name=switch(signal){
            case BASIC -> "basic";
            case FIXED_SHELL -> "fixed";
            case MOBILE_SHELL -> "mobile";
            case SHELL_REFRACT_1 -> "refract_one";
            case SHELL_REFRACT_2 -> "refract_two";
            case HEAVY -> "heavy";
            case SHRAPNEL -> "shrapnel";
            case PRISM -> "prism";
            default -> "shell";
        };
        return reduced?name+"_lod":name;
    }
    public static int modelFaces(int signal,boolean reduced){return Mesh.MODELS.faces(modelKey(signal,reduced));}
    public static int modelParts(int signal,boolean reduced){return Mesh.MODELS.parts(modelKey(signal,reduced));}
    public static double modelLength(int signal){return (signal==BASIC?.44:signal==HEAVY?1.2:signal==SHRAPNEL?.42:.62)*RosterVfxTuning.PROJECTILE_SCALE;}
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload p){
        if(!movingBody(p)||p.from().distanceToSqr(p.to())<1E-10)return null;
        int s=signal(p);
        int wakeLife=s==BASIC?4:s==SHRAPNEL?5:s==SHELL_REFRACT_2?7:6;
        return new AbilityVfxPayload(p.owner(),-1,THEME,p.variant(),AbilityVfxGeometry.TRAIL,p.from(),p.to(),p.radius(),p.angle(),wakeLife,p.started(),false);
    }
    private static boolean markSignal(int s){return s==MARK1||s==MARK2||s==MARK_BURST;}
    private static boolean sameLane(AbilityVfxPayload a,AbilityVfxPayload b){
        if(a.theme()!=THEME||b.theme()!=THEME||a.owner()!=b.owner()||a.variant()!=b.variant()||a.anchor()!=b.anchor()||a.instance()!=b.instance())return false;
        int s=signal(a),t=signal(b);
        if(s==BEAM&&t==BEAM_CHARGE||s==MUZZLE&&t==MUZZLE_CHARGE||s==LAST_MUZZLE&&t==MUZZLE_CHARGE)return true;
        if(markSignal(s)&&markSignal(t))return true;
        return a.kind()==b.kind()&&s==t;
    }
    private static boolean refreshed(AbilityVfxPayload p){int s=signal(p);return s==HEAVY_WARNING||s==BEAM||s==SPLIT_BEAM||s==BEAM_CHARGE||s==MUZZLE_CHARGE||s==DEPLOY||s==MARK1||s==MARK2||s==PRISM||s==BARRIER||s==MOBILE_HASTE;}
    public static boolean replaces(AbilityVfxPayload incoming,AbilityVfxPayload old){return sameLane(incoming,old)&&incoming.started()>=old.started()&&(refreshed(incoming)||refreshed(old));}
    public static boolean obsolete(AbilityVfxPayload incoming,AbilityVfxPayload old){return sameLane(incoming,old)&&incoming.started()<old.started()&&(refreshed(incoming)||refreshed(old));}
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced){
        if(!p.valid()||p.theme()!=THEME||age<0||age>=p.life()||p.kind()==AbilityVfxGeometry.CANCEL)return List.of();
        if(p.kind()==AbilityVfxGeometry.FLIGHT&&age>=1)return List.of();
        var g=new YikeVfxGeometry(p,age,reduced);g.draw(p);return RosterVfxTuning.brighten(g.mesh);
    }
    private void face(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,double alpha){
        face(a,b,c,d,rgb,alpha,YIKE_HD_VEIL);
    }
    private void face(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,double alpha,int material){
        slice(a,b,c,d,rgb,alpha,material,0,1);
    }
    private void slice(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,double alpha,int material,float u0,float u1){
        if(mesh.size()+2>limit||alpha<=0)return;
        if(b.subtract(a).cross(c.subtract(a)).lengthSqr()<1E-14)return;
        float opacity=(float)Math.clamp(alpha*fade,0,1);if(opacity<=0)return;
        // Preserve the painted highlights. Only signal colours and structural shadows need modulation.
        int tint=switch(rgb){
            case PULSE -> 0xFF587A;
            case ACCENT -> 0xC692FF;
            case COBALT -> 0x6894CC;
            case PHOTON -> 0x99EAFF;
            default -> 0xFFFFFF;
        };
        mesh.add(new Quad(a,b,c,d,tint,opacity,material,false,u0,u1,0,1));
        mesh.add(new Quad(d,c,b,a,tint,opacity,material,true,u0,u1,0,1));
    }
    private static Vec3 radial(Vec3 x,Vec3 y,double angle){
        return x.scale(Math.cos(angle)).add(y.scale(Math.sin(angle)));
    }
    private void dial(Vec3 center,Vec3 x,Vec3 y,double radius,double angle,int material,double alpha){
        Vec3 a=radial(x,y,angle).scale(radius), b=radial(x,y,angle+Math.PI/2).scale(radius);
        face(center.subtract(a).subtract(b),center.add(a).subtract(b),
                center.add(a).add(b),center.subtract(a).add(b),CORE,alpha,material);
    }
    // A single painted filament wraps around the axis. Adjacent slices share vertices and U boundaries.
    private void coil(Vec3 from,Vec3 to,Vec3 x,Vec3 y,double radius,double phase,double turn,int tint,double alpha,int steps){
        if(reduced || from.distanceToSqr(to)<1E-8)return;
        Vec3 left=null,right=null;
        for(int i=0;i<=steps;i++){
            double t=(double)i/steps;
            Vec3 axis=from.lerp(to,t), normal=radial(x,y,phase+turn*t);
            Vec3 outer=axis.add(normal.scale(radius*1.26)), inner=axis.add(normal.scale(radius*.74));
            if(i>0)slice(left,outer,inner,right,tint,alpha,YIKE_HD_STREAM,(i-1f)/steps,(float)i/steps);
            left=outer;
            right=inner;
        }
    }
    // One contracting lens passes the longitudinal flash into an expanding, offset crescent.
    private void aperture(Vec3 center,Vec3 f,double radius,double phase,double energy){
        Vec3 x=side(f),y=x.cross(f).normalize();
        dial(center,x,y,radius,phase,YIKE_HD_RING,energy*.68);
        if(!reduced)dial(center.subtract(f.scale(radius*.35)),x,y,radius*1.24,-phase*1.6,YIKE_HD_ARC,energy*.48);
    }
    private void image(Vec3 center,Vec3 right,Vec3 up,double halfWidth,double halfHeight,int material,double alpha){
        Vec3 x=right.normalize().scale(halfWidth),y=up.normalize().scale(halfHeight);
        face(center.subtract(x).subtract(y),center.add(x).subtract(y),center.add(x).add(y),center.subtract(x).add(y),CORE,alpha,material);
    }
    private static Vec3 side(Vec3 f){Vec3 s=f.cross(UP);return s.lengthSqr()<1E-8?X:s.normalize();}
    /** Constant white texel, not a mostly transparent trail sprite: a visible volumetric beam. */
    private void beamFace(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,double alpha){
        if(mesh.size()+2>limit||alpha<=0||b.subtract(a).cross(c.subtract(a)).lengthSqr()<1E-14)return;
        float opacity=(float)Math.clamp(alpha*fade,0,1);if(opacity<=0)return;
        mesh.add(new Quad(a,b,c,d,rgb,opacity,0));
        mesh.add(c.equals(d)?new Quad(c,b,a,a,rgb,opacity,0,true)
                :new Quad(d,c,b,a,rgb,opacity,0,true));
    }
    private void beamTube(Vec3 from,Vec3 to,Vec3 f,double radius,int rgb,double alpha,boolean capped){
        if(from.distanceToSqr(to)<1E-10||radius<=0)return;
        var s=side(f);var v=s.cross(f).normalize();
        for(int i=0;i<6;i++){
            double a=i*Math.PI/3,b=(i+1)*Math.PI/3;
            Vec3 x=s.scale(Math.cos(a)*radius).add(v.scale(Math.sin(a)*radius));
            Vec3 y=s.scale(Math.cos(b)*radius).add(v.scale(Math.sin(b)*radius));
            // The outer prism narrows toward the target. Alternating facets pick up the spectrum
            // without hiding a white-hot central ridge behind a single flat opaque colour.
            double taper=capped?1:.56;
            int facet=capped?rgb:switch(i){
                case 0,3 -> 0xDAFCFF;
                case 1 -> 0x43CAFF;
                case 4 -> 0xFF89AB;
                default -> rgb==ACCENT?0x976BFA:0x506DFF;
            };
            beamFace(from.add(x),to.add(x.scale(taper)),to.add(y.scale(taper)),from.add(y),facet,alpha);
            if(capped){
                beamFace(from,from.add(y),from.add(x),from.add(x),rgb,alpha);
                beamFace(to,to.add(x),to.add(y),to.add(y),rgb,alpha);
            }
        }
    }
    private void ribbon(Vec3 a,Vec3 b,Vec3 normal,double width,int color,double alpha){
        Vec3 dir=b.subtract(a);if(dir.lengthSqr()<1E-10)return;Vec3 s=dir.cross(normal);
        if(s.lengthSqr()<1E-10)s=side(dir.normalize());s=s.normalize().scale(width*.5);
        // STREAM's long tail -> tip runs from low U to high U, along the real path.
        face(a.add(s),b.add(s),b.subtract(s),a.subtract(s),color,alpha,YIKE_HD_STREAM);
    }
    /** Crossed textured discharge highlights; flying solids come from the actual BBModel cache. */
    private void photonCore(Vec3 tip,Vec3 f,double length,double width,double alpha){
        Vec3 s=side(f),v=s.cross(f).normalize(),center=tip.subtract(f.scale(length*.5));
        image(center,s,f,width,length*.5,YIKE_HD_SPARK,alpha);
        if(!reduced)image(center.subtract(f.scale(length*.12)),v,f,width*1.35,length*.37,YIKE_HD_VEIL,alpha*.48);
    }
    // Three floating vanes mark the vertices of the optical sight. Keep their tips inside the blast.
    private void sight(Vec3 at,double r,double lock,double angle){
        Vec3 center=at.add(0,.018,0);
        dial(center,X,Z,.69*r,angle,YIKE_HD_RING,.86);
        if(reduced)return;
        for(int i=0;i<3;i++){
            Vec3 axis=radial(X,Z,angle-Math.PI/2+i*2*Math.PI/3);
            Vec3 tangent=axis.cross(UP);
            Vec3 star=center.add(axis.scale(r*(.72-.46*lock))).add(0,.02,0);
            image(star,tangent,axis,.095*r,.16*r,YIKE_HD_SPARK,.6+.32*lock);
            ribbon(star.subtract(axis.scale(r*.13)),star,UP,.052*r,CORE,.84);
        }
        dial(center.add(0,.036,0),X,Z,r*(.38-.22*lock),-angle,YIKE_HD_ARC,.46);
    }
    /** Three right-angle targeting strokes, inset from the authoritative radius. */
    private void bracket(Vec3 center,Vec3 axis,double radius,double angle,double span,int color,double alpha){
        bracket(center,axis,radius,angle,span,color,alpha,.035);
    }
    private void bracket(Vec3 center,Vec3 axis,double radius,double angle,double span,int color,double alpha,double stroke){
        Vec3 basis=axis.cross(Z);if(basis.lengthSqr()<1E-8)basis=axis.cross(X);basis=basis.normalize();Vec3 vertical=axis.cross(basis).normalize();
        Vec3 radial=basis.scale(Math.cos(angle)).add(vertical.scale(Math.sin(angle)));
        double halfStroke=stroke*.5,outerTangent=span*.5+halfStroke;
        double insetRadius=Math.max(0,Math.sqrt(Math.max(0,radius*radius-outerTangent*outerTangent))-halfStroke);
        Vec3 tangent=axis.cross(radial).normalize(),base=center.add(radial.scale(insetRadius));
        Vec3 a=base.subtract(tangent.scale(span*.5)),b=base.add(tangent.scale(span*.5));
        ribbon(a,b,axis,stroke,color,alpha);
        ribbon(a,a.subtract(radial.scale(.10)),axis,stroke,color,alpha);
        ribbon(b,b.subtract(radial.scale(.10)),axis,stroke,color,alpha);
    }
    // A shard opens out from its foot, then detaches and sinks as its trailing edge burns off.
    private void shard(Vec3 at,Vec3 out,double r,double open,double height,double alpha){
        Vec3 tangent=out.cross(UP);
        Vec3 foot=at.add(out.scale(r*(.12+.48*open)));
        Vec3 tip=foot.add(out.scale(r*.24)).add(0,height,0);
        Vec3 edge=tangent.scale(r*(.04+.105*open));
        face(foot.subtract(edge),foot.add(edge),tip.add(edge),tip.subtract(edge),CORE,alpha,YIKE_HD_VEIL);
        if(!reduced)image(tip,tangent,UP,r*.07,r*.115,YIKE_HD_SPARK,alpha*open);
    }
    private static Vec3 horizontalForward(Vec3 delta){
        Vec3 flat=new Vec3(delta.x,0,delta.z);
        return flat.lengthSqr()<1E-8?Z:flat.normalize();
    }
    /** Prism ground base with an explicit open front notch facing +hf. */
    private void prismBaseNotch(Vec3 at,Vec3 hf,Vec3 hs,double baseRadius,double alpha,boolean cracked){
        int segments=reduced?5:6;
        // Leave a 64-degree open aperture centered on +hf so the notch clearly marks the outbound axis.
        double gap=Math.toRadians(32),start=gap,sweep=Math.PI*2-gap*2;
        for(int i=0;i<segments;i++){
            double a0=start+sweep*i/segments,a1=start+sweep*(i+1)/segments;
            Vec3 p0=at.add(hf.scale(Math.cos(a0)*baseRadius)).add(hs.scale(Math.sin(a0)*baseRadius));
            Vec3 p1=at.add(hf.scale(Math.cos(a1)*baseRadius)).add(hs.scale(Math.sin(a1)*baseRadius));
            ribbon(p0,p1,UP,.032,cracked&&i%2==0?PULSE:PHOTON,alpha);
        }
        // Bright open-notch forward lip ticks and compact chevron along +hf.
        Vec3 leftLip=at.add(hf.scale(Math.cos(gap)*baseRadius)).add(hs.scale(Math.sin(gap)*baseRadius));
        Vec3 rightLip=at.add(hf.scale(Math.cos(gap)*baseRadius)).subtract(hs.scale(Math.sin(gap)*baseRadius));
        ribbon(leftLip,leftLip.add(hf.scale(.24)),UP,.030,CORE,alpha*.95);
        ribbon(rightLip,rightLip.add(hf.scale(.24)),UP,.030,CORE,alpha*.95);
        Vec3 tip=at.add(hf.scale(baseRadius+.58));
        Vec3 backL=at.add(hf.scale(baseRadius+.22)).add(hs.scale(.26));
        Vec3 backR=at.add(hf.scale(baseRadius+.22)).subtract(hs.scale(.26));
        ribbon(backL,tip,UP,.028,CORE,alpha*.92);
        ribbon(backR,tip,UP,.028,CORE,alpha*.92);
    }
    /** Original event envelope: core flash, exact outer blast perimeter, planar shock sectors, fragments. */
    private void impact(Vec3 at,double radius,int signal){
        boolean heavy=signal==HEAVY_IMPACT,denial=signal==DENIAL_BURST;
        double r=radius,panelT=Math.clamp((age-1)/2.6,0,1),energy=1-progress;
        if(signal==IMPACT||denial||heavy){
            int rimN=reduced?4:heavy?8:6;
            double rimAlpha=Math.min(1,energy*1.25)*(heavy?.92:.85);
            double rimSpan=Math.min(.42,r*.24);
            for(int i=0;i<rimN;i++){
                double a=i*Math.PI*2/rimN;
                bracket(at.add(0,.025,0),UP,r,a,rimSpan,heavy&&i%2==0?CORE:PHOTON,rimAlpha,heavy?.07:.05);
            }
        }
        double wave=1-Math.pow(1-progress,3);
        if(!reduced){
            dial(at.add(0,.035,0),X,Z,r*(.13+.56*wave),wave*1.6,YIKE_HD_RING,.48*energy);
            Vec3 lift=at.add(0,r*(.07+.22*wave),0);
            dial(lift,X,UP,r*(.18+.27*wave),-wave*2,YIKE_HD_ARC,.65*energy);
            image(lift,Z,UP,r*.38,r*(.14+.32*wave),YIKE_HD_VEIL,.40*energy);
        }
        if(age<1.8){double shrink=1-age/2;photonCore(at.add(0,.25*r,0),UP,Math.min(.9,r*.45)*shrink,Math.min(.28,r*.18)*shrink,.98);}
        if(age<3.5)image(at.add(0,.03,0),X,Z,r*.62,r*.62,YIKE_HD_IMPACT,(1-age/3.5)*.95);
        if(age>=1&&age<9){
            int n=reduced?3:heavy?6:4;
            double release=Math.clamp((age-3.6)/5.4,0,1);
            for(int i=0;i<n;i++){
                double open=Math.clamp(panelT*1.2-(i%2)*.2,0,1);
                double height=r*(heavy?.72:denial?.32:.45)*(i%2==0?1:.58)*open*(1-release*.82);
                shard(at,radial(X,Z,i*Math.PI*2/n+.17),r,open,height,.85*open*(1-release));
            }
        }
        if(age>=3.6){int n=reduced?4:8;double t=Math.clamp((age-3.6)/(heavy?10.4:4.4),0,1);
            for(int i=0;i<n;i++){double a=i*2.399963;Vec3 out=new Vec3(Math.cos(a),0,Math.sin(a)),from=at.add(out.scale(r*(.45+.34*t))).add(0,r*(.09+(i%3)*.05)*(1-t),0);
                ribbon(from,from.add(out.scale(r*.12*(1-t))).add(0,.04*(1-t),0),UP,.026,i%4==0?ACCENT:PHOTON,energy*.72);}
            if(!reduced)image(at.add(0,r*.13,0),X,UP,r*.66,r*.36,YIKE_HD_MOTES,energy*.65);
        }
        if(denial&&age>=1.5)dial(at.add(0,.05,0),X,Z,r*.61,-wave,YIKE_HD_SHIELD,.48*energy);
        if(heavy&&!reduced&&age<6){
            double lift=r*.56*wave;
            image(at.add(0,lift,0),X,UP,r*.32,lift,YIKE_HD_SPARK,.82*(1-age/6));
            image(at.add(0,lift*.75,0),Z,UP,r*.57,lift*.72,YIKE_HD_IMPACT,.56*(1-age/6));
        }
    }
    private void tails(Vec3 from,Vec3 to,double width,Vec3 f,double alpha){
        Vec3 s=side(f),v=s.cross(f).normalize();
        // Three continuous layers use the real swept segment. No extrapolated tail across a collision.
        // Fixed transverse axes are essential: a taper-derived line normal can protrude past an endpoint.
        tailLayer(from,to,s.scale(width*.90),s.scale(width*.70),PHOTON,.50*alpha);
        tailLayer(from.add(s.scale(width*.8)),to.add(s.scale(width*.12)),v.scale(width*.32),v.scale(width*.15),COBALT,.48*alpha);
        tailLayer(from.subtract(s.scale(width*.65)),to.subtract(s.scale(width*.10)),v.scale(width*.15),v.scale(width*.08),CORE,.62*alpha);
    }
    private void tailLayer(Vec3 from,Vec3 to,Vec3 widthFrom,Vec3 widthTo,int color,double alpha){
        face(from.add(widthFrom),to.add(widthTo),to.subtract(widthTo),from.subtract(widthFrom),color,alpha,YIKE_HD_STREAM);
    }
    private void draw(AbilityVfxPayload p){
        Vec3 at=p.from(),end=p.to(),delta=end.subtract(at),f=delta.lengthSqr()<1E-10?Z:delta.normalize(),s=side(f),v=s.cross(f).normalize();
        double segLen=delta.length();
        int signal=signal(p);double r=Math.max(.03,p.radius());
        if(p.kind()==AbilityVfxGeometry.RETICLE){
            Vec3 hf=horizontalForward(delta),hs=side(hf);
            int n=reduced?4:6;
            for(int i=0;i<n;i++)bracket(at,UP,r,i*Math.PI*2/n,.28,PHOTON,.88,.065);
            prismBaseNotch(at.add(0,.015,0),hf,hs,.56,.92,false);
            dial(at.add(0,.008,0),hs,hf,r*.64,0,YIKE_HD_RING,.36);
            if(!reduced)dial(at.add(0,.028,0),hs,hf,r*.48,time*.09,YIKE_HD_ARC,.44);
            return;
        }
        if(p.kind()==AbilityVfxGeometry.TRAIL){
            double alpha=Math.pow(1-progress,1.5);
            // Reveal only travelled distance, then extinguish from the old end of the sample.
            double travelled=Math.min(1,age);
            end=at.lerp(end,travelled);
            at=at.lerp(end,progress*progress);
            if(at.distanceToSqr(end)<1E-10)return;
            double twist=signal==SHELL_REFRACT_2?2.6:signal==SHELL_REFRACT_1?1.8:1.1;
            coil(at,end,s,v,r*(signal==BASIC?.32:.84),p.started()*twist,travelled*twist,
                    signal==SHRAPNEL||signal==SHELL_REFRACT_2?ACCENT:PHOTON,alpha*.84,5);
            if(signal==BASIC){
                Vec3 start=end.lerp(at,.22);tailLayer(start,end,s.scale(.026),s.scale(.011),PHOTON,.62*alpha);
                for(int i=0;i<2;i++){Vec3 center=start.lerp(end,.35+i*.32).add(v.scale(i==0?.042:-.042));double length=start.distanceTo(end)*.05;
                    face(center.add(f.scale(length)).add(s.scale(.013)),center.subtract(f.scale(length)).add(s.scale(.013)),center.subtract(f.scale(length)).subtract(s.scale(.013)),center.add(f.scale(length)).subtract(s.scale(.013)),ACCENT,.66*alpha);}
            }else if(signal==SHRAPNEL){
                tailLayer(at,end,s.scale(r*.58),s.scale(r*.18),ACCENT,.72*alpha);
                tailLayer(at,end,v.scale(r*.30),v.scale(r*.10),CORE,.82*alpha);
            }else if(signal==SHELL_REFRACT_2){
                // Second refraction: superheated narrow white-violet core rail along the exact trajectory.
                tails(at,end,r*.92,f,alpha);
                tailLayer(at,end,s.scale(r*.40),s.scale(r*.30),CORE,.94*alpha);
                tailLayer(at,end,v.scale(r*.36),v.scale(r*.24),ACCENT,.82*alpha);
            }else if(signal==SHELL_REFRACT_1){
                // First refraction: accelerated high-contrast photon slipstream along the exact trajectory.
                tails(at,end,r*.95,f,alpha);
                tailLayer(at,end,s.scale(r*.32),s.scale(r*.22),CORE,.84*alpha);
            }else tails(at,end,r,f,alpha);
            if(!reduced&&age>.35)for(int i=0;i<2;i++){
                Vec3 point=at.lerp(end,.22+i*.27);image(point.add(v.scale(progress*r*.45)),s,v,r*.55,r*.55,YIKE_HD_MOTES,alpha*.68*Math.min(1,age-.35));
            }
            return;
        }
        if(p.kind()==AbilityVfxGeometry.FLIGHT){
            Vec3 head=at.lerp(end,Math.clamp(age,0,1));boolean basic=signal==BASIC,heavy=signal==HEAVY;
            boolean refr1=signal==SHELL_REFRACT_1,refr2=signal==SHELL_REFRACT_2,shrapnel=signal==SHRAPNEL;
            double length=modelLength(signal);
            Mesh.MODELS.append(mesh,modelKey(signal,reduced),head,f,length,YIKE_PROJECTILE_MODEL,1);
            Vec3 rear=head.subtract(f.scale(length*.95)),front=head.subtract(f.scale(length*.08));
            tailLayer(rear,front,s.scale(r*(basic?.88:shrapnel?.85:refr2?1.12:1.05)),s.scale(r*(refr2?.32:.24)),refr2?ACCENT:PHOTON,refr2?.68:.50);
            tailLayer(rear,front,v.scale(r*(refr2?.66:.55)),v.scale(r*(refr2?.26:.15)),CORE,refr2?.78:.42);
            double spin=time*(refr2?2.6:refr1?1.8:1.1);
            double lens=r*(basic?.92:heavy?1.14:refr2?1.27:1);
            dial(head.subtract(f.scale(length*.28)),s,v,lens,spin,YIKE_HD_ARC,.72);
            if(refr1||refr2||heavy)
                dial(head.subtract(f.scale(length*.63)),s,v,lens*1.12,-spin*.6,YIKE_HD_RING,.64);
            if(!reduced){
                coil(rear,front,s,v,lens,spin,heavy?3.4:2,refr2?ACCENT:CORE,.84,6);
            }
            image(rear,s,v,lens*1.32,lens*1.32,YIKE_HD_MOTES,reduced?.25:.66);
            if(!reduced){
                Vec3 star=head.subtract(f.scale(length*.12));
                image(star,s,v,lens*1.35,lens*1.6,YIKE_HD_SPARK,.85);
            }
            return;
        }
        double clearLen=segLen>1E-4?segLen:1.0;
        switch(signal){
            case BASIC -> {
                double tipFwd=Math.min(.12,clearLen);
                photonCore(at.add(f.scale(tipFwd)),f,Math.min(.18,Math.max(.04,tipFwd+.06)),.045,.8);
                ribbon(at.subtract(f.scale(.12)),at.add(f.scale(Math.min(.04,clearLen))),f,.025,PHOTON,.55);
                dial(at,s,v,.07+.09*progress,progress*2,YIKE_HD_ARC,.65*(1-progress));if(age>.6)image(at.subtract(f.scale(.05)),s,v,.12,.12,YIKE_HD_MOTES,.65);}
            case BASIC_HIT -> {photonCore(at.add(0,.08,0),UP,.16*(1-progress),.075*(1-progress),.9);
                dial(at,X,UP,.09+.13*progress,progress,YIKE_HD_IMPACT,.78*(1-progress));
                dial(at.add(0,.02,0),Z,UP,.08+.16*progress,-progress*2,YIKE_HD_ARC,.66*(1-progress));
                if(!reduced)for(int i=0;i<2;i++){Vec3 d=new Vec3(i==0?1:-1,.5,0).scale(.11*progress);image(at.add(d),X,UP,.06,.06,YIKE_HD_MOTES,.8*(1-progress));}}
            case IMPACT,DENIAL_BURST,HEAVY_IMPACT,BEAM_HIT -> impact(at,r,signal);
            case MARK_BURST -> {
                if(age<2.4){
                    Vec3 anchor=at.add(s.scale(.48));
                    for(int i=0;i<3;i++){
                        Vec3 tickCenter=anchor.add(0,(i-1)*.20,0);
                        ribbon(tickCenter.subtract(s.scale(.14)),tickCenter.add(s.scale(.14)),f,.045,i==2?PULSE:CORE,.95*(1-age/2.4));
                    }
                }
                impact(at,r,signal);
            }
            case REFRACT_BURST -> {
                // A redirect is not a ground blast. R-A fragments have no single outgoing axis.
                if(segLen<1E-5){
                    dial(at,X,Z,r*(.2+.48*progress),progress*3,YIKE_HD_RING,1-progress);
                    dial(at.add(0,r*.15*progress,0),X,UP,r*.42,-progress*2,YIKE_HD_ARC,.6*(1-progress));
                }else{
                    Vec3 tip=at.lerp(end,.25+.7*progress);
                    aperture(at.lerp(tip,.36),f,r*(.36-.2*progress),progress*3,1-progress);
                    coil(at,tip,s,v,r*.25,progress*3,3,ACCENT,.92*(1-progress),8);
                    ribbon(at,tip,v,.14,CORE,1-progress);
                }
                if(!reduced)image(at.add(0,r*.2*progress,0),X,UP,r*.5,r*.4,YIKE_HD_MOTES,.65*(1-progress));
            }
            case PRISM_SHATTER -> {
                double energy=1-progress;
                int shards=reduced?4:8;
                for(int i=0;i<shards;i++){
                    double a=i*Math.PI*2/shards+.25;
                    Vec3 out=new Vec3(Math.cos(a),.22+(i%3)*.18,Math.sin(a)).normalize();
                    Vec3 p0=at.add(out.scale(.18+.65*progress));
                    Vec3 p1=p0.add(out.scale(.28*(1-.3*progress)));
                    ribbon(p0,p1,UP,.040,i%2==0?CORE:PULSE,energy*.92);
                }
                if(age<2.5)image(at,s,UP,r*.45,r*.45,YIKE_HD_IMPACT,(1-age/2.5)*.9);
                dial(at,horizontalForward(delta),UP,r*(.31+.42*progress),progress*2,YIKE_HD_ARC,.78*energy);
                if(!reduced)image(at,X,UP,r*.65,r*.55,YIKE_HD_MOTES,energy*.78);
            }
            case PRISM -> {
                boolean cracked=r<1;
                double intact=cracked?.78:1.0;
                Vec3 hf=horizontalForward(delta),hs=side(hf);
                // Ground pedestal with explicit open front notch facing +hf (world-locked, never tracks camera).
                prismBaseNotch(at.add(0,.02,0),hf,hs,.56,.88*intact,cracked);
                // Local Y is vertical, local +Z is the outgoing ray. The socket rests on the ground.
                double height=1.88;
                Mesh.MODELS.appendOriented(mesh,modelKey(PRISM,reduced),at.add(0,height,0),UP,hs.scale(-1),
                        height,YIKE_PROJECTILE_MODEL,fade);
                Vec3 lens=at.add(0,height*33/64,0);
                Vec3 front=lens.add(hf.scale(.20));
                Vec3 tip=lens.add(hf.scale(1.12));
                for(int sign:new int[]{-1,1})
                    ribbon(front.add(hs.scale(sign*.24)),tip,UP,.055,sign>0?CORE:ACCENT,.84*intact);
                image(lens.subtract(hf.scale(.13)),hs,UP,.39,.76,YIKE_HD_SHIELD,.44*intact);
                image(front,hs,UP,.29,.49,YIKE_HD_SPARK,.8*intact);
                if(!reduced){
                    dial(front.add(hf.scale(.03)),hs,UP,.36,-time*.08,YIKE_HD_RING,.67*intact);
                    double scan=Math.sin(time*.21);
                    Vec3 line=front.add(0,scan*.62,0);
                    Vec3 span=hs.scale(.40-.26*Math.abs(scan));
                    ribbon(line.subtract(span),line.add(span),hf,.066,cracked?PULSE:CORE,.65);
                }
                if(cracked){
                    double pulse=.75+.25*Math.sin(time*.65);
                    Vec3 fracture=front.add(hf.scale(.05));
                    for(int sign:new int[]{-1,1}){
                        Vec3 kink=fracture.add(hs.scale(sign*.15)).add(0,sign*.25,0);
                        ribbon(fracture,kink,hf,.084,PULSE,pulse);
                        ribbon(kink,fracture.add(0,sign*.61,0),hf,.055,PULSE,pulse);
                        ribbon(kink,fracture.add(hs.scale(sign*.39)),hf,.052,CORE,pulse);
                    }
                }
            }
            case DISSIPATE -> {for(int i=0;i<(reduced?3:5);i++){double a=i*2.4;Vec3 out=new Vec3(Math.cos(a),.25,Math.sin(a));ribbon(at.add(out.scale(r*.2)),at.add(out.scale(r*(.3+.5*progress))),UP,.025,i%4==0?ACCENT:PHOTON,.65*(1-progress));}
                dial(at,X,UP,r*.42*(1-progress),progress*2,YIKE_HD_ARC,.5*(1-progress));
                image(at.add(0,r*.3*progress,0),Z,UP,r*.6,r*.4,YIKE_HD_MOTES,.8*(1-progress));}
            case DENIAL_WARNING,HEAVY_WARNING -> {
                int n=signal==HEAVY_WARNING?8:6;double contraction=signal==DENIAL_WARNING?progress:(.5-.5*Math.cos(time*Math.PI/10));
                for(int i=0;i<n;i++){double a=i*Math.PI*2/n;bracket(at,UP,r,a,.28,PHOTON,.95,.085);
                    Vec3 out=new Vec3(Math.cos(a),0,Math.sin(a));double inner=r*(.78-.42*contraction);
                    ribbon(at.add(out.scale(inner)),at.add(out.scale(inner+.12)),UP,.024,PHOTON,.66);}
                double lock=signal==HEAVY_WARNING?time*.08:progress*1.7;
                sight(at,r,contraction,lock);
                if(signal==HEAVY_WARNING){ribbon(at.add(-.15,.015,0),at.add(.15,.015,0),UP,.019,CORE,.7);ribbon(at.add(0,.015,-.15),at.add(0,.015,.15),UP,.019,CORE,.7);}
            }
            case MARK1,MARK2 -> {
                int lit=signal==MARK1?1:2;double shimmer=.82+.14*Math.sin(time*.28);
                Vec3 anchor=at.add(s.scale(.48));
                // Three-segment calibration gauge on the target's side: lit segments glow cyan/white, unfilled slots stay dim.
                for(int i=0;i<3;i++){
                    Vec3 slot=anchor.add(0,(i-1)*.20,0);
                    boolean active=i<lit;
                    double half=active?.14:.10;
                    ribbon(slot.subtract(s.scale(half)),slot.add(s.scale(half)),f,active?.042:.020,active?(i==1?ACCENT:CORE):COBALT,active?shimmer:.34);
                    if(active)ribbon(slot.subtract(s.scale(half*.85)),slot.add(s.scale(half*.85)),f,.022,PHOTON,shimmer*.92);
                }
                if(!reduced){
                    dial(anchor.add(f.scale(.025)),s,UP,r*.34,time*.12,YIKE_HD_ARC,.44);
                    image(anchor.add(0,(lit-2)*.20,0),s,UP,r*.11,r*.11,YIKE_HD_SPARK,.42+.3*Math.max(0,Math.sin(time*.55)));
                }
            }
            case BARRIER -> {
                boolean boosted=r>.8;
                for(int i=0;i<3;i++){double a=i*Math.PI*2/3;Vec3 out=new Vec3(Math.cos(a),0,Math.sin(a)),base=at.add(out.scale(.5)),tangent=new Vec3(-Math.sin(a),0,Math.cos(a)).scale(.23);
                    Vec3 a0=base.add(tangent).add(0,-.4,0),b=base.subtract(tangent).add(0,-.4,0),c=base.subtract(tangent.scale(.75)).add(0,.4,0),d=base.add(tangent.scale(.75)).add(0,.4,0);
                    face(d,c,b,a0,boosted?PHOTON:COBALT,boosted?.72:.62,YIKE_HD_SHIELD);ribbon(a0,d,out,.024,PHOTON,.82);ribbon(b,c,out,.024,PHOTON,.82);ribbon(c,d,out,boosted?.030:.020,boosted?ACCENT:CORE,.88);
                    Vec3 center=base.add(0,.04,0);ribbon(center.subtract(tangent.scale(.2)),center.add(tangent.scale(.2)),out,.022,CORE,.8);
                    if(boosted){
                        Vec3 crown=base.add(0,.48,0);
                        ribbon(crown.subtract(tangent.scale(.65)),crown.add(tangent.scale(.65)),out,.026,CORE,.90);
                    }
                    if(!reduced){
                        double scan=.5+.45*Math.sin(time*.32-a);
                        ribbon(a0.lerp(d,scan),b.lerp(c,scan),out,.105,boosted?ACCENT:CORE,.68);
                        dial(center.add(out.scale(.045)),tangent.normalize(),UP,.19,scan*2,YIKE_HD_ARC,.47);
                    }
                }
            }
            case MOBILE_HASTE -> {
                Vec3 hf=horizontalForward(delta),hs=side(hf);
                double pulse=.75+.2*Math.sin(time*.45);
                for(int i=0;i<(reduced?2:3);i++){
                    double phase=(time*.08+i/3.0)%1;
                    double offset=-.22-.78*phase;
                    Vec3 apex=at.add(0,-.82+.08*i,0).add(hf.scale(offset));
                    ribbon(apex.subtract(hf.scale(.20)).add(hs.scale(.32)),apex,UP,.030,i==0?CORE:PHOTON,pulse*Math.sin(phase*Math.PI));
                    ribbon(apex.subtract(hf.scale(.20)).subtract(hs.scale(.32)),apex,UP,.030,i==0?CORE:ACCENT,pulse*Math.sin(phase*Math.PI));
                }
                Vec3 heel=at.add(0,-.76,0);
                tailLayer(heel.subtract(hf.scale(1.12)),heel,hs.scale(.32),hs.scale(.12),PHOTON,.52);
                if(!reduced)dial(heel.subtract(hf.scale(.35)),hs,UP,.28,time*.24,YIKE_HD_MOTES,.55);
            }
            case FIXED,MOBILE -> {
                boolean mobile=signal==MOBILE;double rr=mobile?.43:.65;int n=mobile?2:3;
                for(int i=0;i<n;i++){double a=i*Math.PI*2/n;Vec3 out=new Vec3(Math.cos(a),0,Math.sin(a)),base=at.add(out.scale(rr));
                    bracket(at,UP,rr,a,.20,PHOTON,.65);ribbon(base,base.add(0,mobile?.06:.16,0),out,.022,CORE,.55);
                    image(base.add(0,.012,0),out,new Vec3(-out.z,0,out.x),.11,.16,YIKE_HD_SHIELD,.65);
                    if(mobile)ribbon(base.subtract(f.scale(.13)),base.add(f.scale(.07)),UP,.025,PHOTON,.38);}
                double open=Math.min(1,age/3);
                dial(at.add(0,.015,0),X,Z,rr*(.45+.54*open),mobile?time*.16:0,YIKE_HD_RING,.83);
                if(!reduced&&!mobile)for(int i=0;i<3;i++){
                    Vec3 axis=radial(X,Z,2*Math.PI*i/3);
                    shard(at,axis,rr*1.32,open,.45*open,.58);
                }
                if(mobile){
                    Vec3 back=horizontalForward(delta).scale(-.72);
                    tailLayer(at.add(back),at,side(back).scale(.32),side(back).scale(.12),CORE,.56);
                }else if(!reduced){
                    dial(at.add(0,.04+.10*open,0),X,Z,rr*.62,-time*.08,YIKE_HD_ARC,.52);
                }
            }
            case DEPLOY -> {
                double t=preparation(p),unlock=Math.clamp(t/.16,0,1),open=Math.clamp((t-.15)/.57,0,1),ready=Math.clamp((t-.78)/.22,0,1);
                for(int i=0;i<3;i++){double a=i*Math.PI*2/3;Vec3 out=s.scale(Math.cos(a)).add(v.scale(Math.sin(a))),base=at.add(out.scale(.08+.22*open));
                    ribbon(base,base.add(f.scale(Math.min(clearLen,.20+.18*ready))),v,.018,PHOTON,(.3+.6*ready)*unlock);}
                aperture(at.add(f.scale(Math.min(clearLen,.15))),f,.12+.15*open,open*2,unlock);
                if(open>0)image(at.add(f.scale(Math.min(.21,clearLen))),s,v,.18,.18,YIKE_HD_VEIL,.4*open);
                if(ready>0)photonCore(at.add(f.scale(Math.min(.35,clearLen))),f,.2,.045,ready*.8);
            }
            case MUZZLE_CHARGE,BEAM_CHARGE -> {
                double t=preparation(p),rr=(signal==BEAM_CHARGE?.34:.2)*(1-t*.65);
                double f16=Math.min(.16,clearLen),f19=Math.min(.19,clearLen),f20=Math.min(.20,clearLen),f24=Math.min(.24,clearLen);
                for(int i=0;i<3;i++){double a=i*Math.PI*2/3;Vec3 out=s.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
                    Vec3 tangent=f.cross(out);
                    tailLayer(at.add(out.scale(rr)).subtract(f.scale(.08)),at.add(out.scale(rr*.32)).add(f.scale(f20)),
                            tangent.scale(.022),tangent.scale(.009),PHOTON,.62);
                    bracket(at.add(f.scale(f16)),f,rr+.07,a,.10,PHOTON,.65);}
                aperture(at.add(f.scale(f16)),f,rr,t*3,.86);
                coil(at,at.add(f.scale(f24)),s,v,rr,t*3,2,CORE,.35+.5*t,6);
                image(at.add(f.scale(f19)),s,v,rr*.85,rr*.85,YIKE_HD_VEIL,.36);
                if(t>.55)photonCore(at.add(f.scale(f24)),f,Math.min(.11,f24),.025,.5+t*.35);
            }
            case MUZZLE,LAST_MUZZLE -> {
                double f15=Math.min(.15,clearLen),f18=Math.min(.18,clearLen),f35=Math.min(.35,clearLen);
                if(age<1.4)photonCore(at.add(f.scale(f35)),f,Math.min(signal==LAST_MUZZLE?.4:.27,f35+.05),.045,.95);
                if(age<2)image(at.add(f.scale(f15)),s,v,.21,.21,YIKE_HD_IMPACT,.75*(1-age/2));
                if(!reduced)dial(at.add(f.scale(f18)),s,v,.11+.21*progress,progress*3,YIKE_HD_ARC,.66*(1-progress));
                double t=Math.clamp(age/5,0,1);
                for(int i=0;i<3;i++){double a=i*Math.PI*2/3;Vec3 out=s.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
                    // Keep both edges in planes perpendicular to the firing axis, even for a tapered flare.
                    Vec3 tangent=f.cross(out);
                    tailLayer(at.add(out.scale(.08)).subtract(f.scale(.16+t*.3)),at.add(f.scale(f18)).add(out.scale(.06)),
                            tangent.scale(.018),tangent.scale(.035),signal==LAST_MUZZLE&&i==0?PULSE:PHOTON,(1-t)*.65);}
                if(age>.7)image(at.subtract(f.scale(.05+t*.12)),s,v,.23,.23,YIKE_HD_MOTES,.8*(1-t));
            }
            case SPLIT_BEAM -> {
                double length=at.distanceTo(end);
                Vec3 coreStart=at.add(f.scale(Math.min(.15,length*.20)));
                // Slim high-contrast prismatic core: readable on bright walls and preserved intact in reduced/low-particle mode.
                beamTube(coreStart,end,f,.075,CORE,.94,true);
                beamTube(coreStart,end,f,.135,ACCENT,.52,false);
                spectrum(coreStart,end,s,v,.64,true);
            }
            case BEAM,BEAM_END -> {
                double power=signal==BEAM_END?1-progress:1;
                Vec3 tip=at.lerp(end,Math.pow(power,1.7));
                Vec3 start=at.add(f.scale(Math.min(.5,at.distanceTo(tip)*.25)));
                beamTube(start,tip,f,.095*power,CORE,.96*power,true);
                beamTube(start,tip,f,.21*power,PHOTON,.52*power,false);
                spectrum(start,tip,s,v,power,false);
            }
            default -> {}
        }
    }

    /** Spectral rails diverge at the prism, then converge toward the clipped endpoint. */
    private void spectrum(Vec3 start,Vec3 end,Vec3 s,Vec3 v,double scale,boolean split){
        double span=start.distanceTo(end);
        if(span<1E-5)return;
        double radius=.38*scale;
        for(int i=0;i<3;i++){
            double angle=i*Math.PI*2/3+(split?.45:0);
            Vec3 out=radial(s,v,angle);
            Vec3 a=start.add(out.scale(radius)),b=end.add(out.scale(radius*.42));
            tailLayer(a,b,out.scale(.09*scale),out.scale(.038*scale),i==1?ACCENT:CORE,.86*scale);
        }
        if(reduced)return;
        double phase=time*(split?-.36:.32);
        double turn=Math.min(10,span*1.1);
        coil(start,end,s,v,radius,phase,-turn,CORE,.82*scale,18);
        coil(start,end,s,v,radius*.82,-phase,turn,ACCENT,.62*scale,14);
        int count=split?2:4;
        for(int i=0;i<count;i++){
            double t=(time*.085+(double)i/count)%1;
            double pulse=Math.sin(t*Math.PI)*scale;
            double angle=i*2*Math.PI/3+(split?.45:0);
            Vec3 out=radial(s,v,angle);
            Vec3 tangent=radial(s,v,angle+Math.PI/2);
            Vec3 edge=start.lerp(end,t).add(out.scale(radius*(1-.58*t)));
            Vec3 back=start.lerp(end,Math.max(0,t-1.6/span)).add(out.scale(radius*1.16));
            tailLayer(back,edge,out.scale(.045*scale),out.scale(.15*scale),CORE,.96*pulse);
            image(edge,tangent,out,.105*scale,.19*scale,YIKE_HD_SPARK,pulse);
        }
        dial(start,s,v,.42*scale,phase,YIKE_HD_RING,.66*scale);
    }
}
