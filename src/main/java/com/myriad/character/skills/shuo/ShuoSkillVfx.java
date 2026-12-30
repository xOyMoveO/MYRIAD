package com.myriad.character.skills.shuo;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.*;
import java.util.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
/** World-only, depth-tested layered painted sprites. No model entities or generic legacy recipes. */
public final class ShuoSkillVfx {
    public static final int CHARGING=301,LEFT=302,RIGHT=303,DOWN=304,TRACE=305,CHASE=306,
        GUARDING=307,MARK=308,CONTACT=309,PARRY=310,SHEATHING=311,READY=312,EMPOWER=313,RIFT=314;
    public static final int ECHO=319,CROWN=320,SPLIT=321,FINISH=322,STONE=323,SHIELD_HIT=325,CHAIN=326,ALLY_CHARGE=327,FLASH_CUT=328,SHATTER=329,HALF_MARK=330,CROSS_MARK=331,RISE=332;
    public static final int MAX_QUADS=160;
    private ShuoSkillVfx(){}
    public static boolean owns(AbilityVfxPayload p){
        if(!p.valid()||p.theme()!=10||p.angle()!=(int)p.angle())return false;
        return switch((int)p.angle()){
            case CHARGING,ALLY_CHARGE->p.kind()==CHARGE;case LEFT,RIGHT,DOWN->p.kind()==ARC;
            case TRACE,CHASE,RIFT->p.kind()==BEAM;case ShuoSilentLineVfx.SEAM,ShuoSilentLineVfx.CUT->ShuoSilentLineVfx.owns(p);case GUARDING,MARK->p.kind()==SHIELD;
            case ECHO,CROWN,SPLIT,FINISH,STONE,FLASH_CUT,SHATTER,HALF_MARK,CROSS_MARK,RISE,SHIELD_HIT,CONTACT,PARRY,SHEATHING,READY,EMPOWER,ShuoDashVfx.DEPART,ShuoDashVfx.ARRIVE->p.kind()==BURST;default->false;
        };
    }
    public static AABB bounds(AbilityVfxPayload p){return new AABB(p.from(),p.to()).inflate(Math.max(p.angle()==RISE?3:ShuoSilentLineVfx.owns(p)?2.5:2,p.radius()+1));}
    /** Only the external silhouette is suppressed inside the owner camera. */
    public static boolean ownerHidden(AbilityVfxPayload p){return p.theme()==10 && p.angle()==ECHO;}
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean low){
        if(!owns(p)||!Float.isFinite(age)||age<0||age>=p.life())return List.of();
        if(ShuoSilentLineVfx.owns(p))return ShuoSilentLineVfx.build(p,age,low);
        if(ShuoDashVfx.signal((int)p.angle()))return ShuoDashVfx.build(p,age,low);
        var g=new Mesh(low);float t=age/p.life(),fade=Math.min(1,(age+1)/1.5f)*Math.min(1,(p.life()-age)/Math.max(1,p.life()*.32f));
        Vec3 f=p.to().subtract(p.from()).multiply(1,0,1).normalize();if(f.lengthSqr()<.001)f=new Vec3(0,0,1);
        Vec3 side=new Vec3(f.z,0,-f.x),up=new Vec3(0,1,0),at=p.from();
        int signal=(int)p.angle();
        if(signal==FLASH_CUT){
            g.panel(at,side.add(up.scale(.22)),up,1.4,.07,SHUO_STREAM,0xFFE7AB,fade);
            g.panel(at,side.add(up.scale(.22)),up,1.12,.012,0,0xFFF7DC,fade);
            g.star(at,side,up,.28,fade);
        }else if(signal==HALF_MARK||signal==CROSS_MARK){
            g.panel(at,side.add(up),up,.39,.062,SHUO_STREAM,0x86CFFF,fade);
            if(signal==CROSS_MARK){
                g.panel(at,side.subtract(up),up,.41,.062,SHUO_STREAM,0xFFF7DC,fade);
                arc(g,at.add(0,-.80,0),side,f,.37+.32*t,t,0x86CFFF,fade,false);
            }
        }else if(signal==SHATTER){
            for(int i=0;i<(low?3:8);i++){
                double a=i*2.4;
                var d=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                var pos=at.add(d.scale(.13+t*.57)).add(f.scale(.21*t)).add(0,-.25*t*t,0);
                g.panel(pos,d,f.cross(d),.12,.026,0,i%2==0?0xFFE7AB:0x86CFFF,fade);
            }
        }else if(signal==ECHO){
            if(low){
                g.panel(at.add(0,.18,0),up,side,.53,.17,SHUO_STREAM,0x86CFFF,fade*.25f);
                g.panel(at.add(f.scale(.4)),f,up,.58,.022,0,0xF4FAFF,fade*.5f);
                return List.copyOf(g.quads);
            }
            // Articulated translucent volumes follow the actual dash tangent, including its hip mount.
            double phase=p.radius(),swing=(phase-.5)*2;
            float alpha=.28f*fade*(1-t);
            var hip=at.add(0,-.14,0);
            var shoulder=hip.add(f.scale(.38-.22*phase)).add(0,.52,0);
            var head=shoulder.add(f.scale(.09)).add(0,.27,0);
            var wrist=shoulder.add(f.scale(.51)).add(side.scale(swing*.46)).add(0,-.22+.14*phase,0);
            g.limb(hip,shoulder,side,.23,.12,0x334675,alpha);
            g.limb(head.add(0,-.19,0),head.add(0,.19,0),side,.19,.19,0x86CFFF,alpha);
            g.limb(shoulder.add(side.scale(.29)),wrist,side,.095,.095,0x86CFFF,alpha);
            g.limb(shoulder.subtract(side.scale(.29)),hip.subtract(side.scale(.29)),side,.09,.09,0x334675,alpha);
            for(int sign:new int[]{-1,1}){
                var thigh=hip.add(side.scale(sign*.12));
                var knee=thigh.add(f.scale(.17+sign*.24)).add(0,-.31,0);
                var foot=thigh.add(f.scale(sign*.39-.19)).add(0,-.73,0);
                g.limb(thigh,knee,side,.105,.105,0x334675,alpha);
                g.limb(knee,foot,side,.096,.096,0x86CFFF,alpha);
            }
            var mouth=hip.subtract(side.scale(.31));
            g.limb(mouth,mouth.subtract(f.scale(.94)).add(0,-.24,0),up,.035,.034,0x101322,alpha*2);
            var tip=wrist.add(f.scale(.7)).add(side.scale(.82*swing)).add(0,.45-.65*phase,0);
            g.limb(wrist,tip,up,.025,.012,0xF4FAFF,alpha*2);
        }else if(signal==CROWN||signal==SPLIT||signal==FINISH||signal==RISE){
            double split=signal==CROWN||signal==RISE?0:t*.46;
            var center=at.add(0,signal==RISE?.35+1.9*t:.56+t*.16,0);
            int n=low?12:24;
            for(int i=0;i<n;i++){
                double a=Math.TAU*i/n,b=Math.TAU*(i+1)/n;
                var o=center.add(0,(i<n/2?1:-1)*split,0);
                var x=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                var y=side.scale(Math.cos(b)).add(up.scale(Math.sin(b)));
                g.quad(o.add(x.scale(.01)),o.add(x.scale(.54)),o.add(y.scale(.54)),o.add(y.scale(.01)),0,0x101322,fade*.83f,0,1,0,1);
                double outer=i<n/2&&i%2==0?.66:.57;
                g.quad(o.add(x.scale(.54)),o.add(x.scale(outer)),o.add(y.scale(.57)),o.add(y.scale(.54)),0,0xFFE7AB,fade,0,1,0,1);
            }
            if(split>0)g.panel(center,side,up,1.7,.065,SHUO_STREAM,0xFFF7DC,fade);
        }else if(signal==SHIELD_HIT){
            for(int i=0;i<16;i++){
                double a=i*Math.TAU/16;
                var radial=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                g.panel(at.add(radial.scale(.16+.55*t)),f.cross(radial),radial,.04+.12*t,.026,0,0x86CFFF,fade);
            }
        }else if(signal==STONE||signal==CONTACT&&p.radius()<=.3f){
            for(int i=0;i<(signal==STONE?7:3);i++){
                double a=i*2.4;
                var d=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                var pos=at.add(d.scale(.08+t*.48)).add(0,signal==STONE?-.24*t*t:0,0);
                g.panel(pos,d,f.cross(d),signal==STONE?.052:.11,.024,0,signal==STONE?0xB9AA99:0x86CFFF,fade*.65f);
            }
        }else if(signal==CONTACT){
            // The star was occluded at the centre of a player. A silver edge separates into moon slivers.
            Vec3 front=at.subtract(f.scale(.36));
            double open=1-Math.pow(1-t,3);
            Vec3 edge=side.add(up.scale(-.57)).normalize(), across=f.cross(edge);
            g.star(front,side,up,p.radius()*(.52+.44*Math.sin(Math.PI*t)),fade);
            g.panel(front,edge,across,.34+.34*open,.075,SHUO_STREAM,0xEDF9FF,fade*(1-t));
            if(!low)for(int sign:new int[]{-1,1}){
                Vec3 pos=front.add(edge.scale(sign*(.16+.36*open))).add(f.scale(.18*open*sign));
                Vec3 tip=across.add(edge.scale(sign*.6));
                g.panel(pos,tip,edge,.25,.11,SHUO_SLASH,sign==1?0xFFEDB8:0xA8DFFF,fade*.91f);
                g.panel(pos,tip,f,.19,.069,SHUO_STREAM,0xC7E9FF,fade*.86f);
            }
        }else if(signal>=LEFT&&signal<=DOWN){
            double degrees=Math.clamp(p.from().distanceTo(p.to())*30,20,160),span=Math.toRadians(degrees),r=p.radius();
            // Sweep the authored image across the actual forward sector, bounded by its real reach.
            double head=Math.min(1,t/.42),tail=Math.max(0,(t-.55)/.45);int n=low?8:16;
            for(int i=0;i<n;i++){
                double u=i/(double)n,v=(i+1)/(double)n;if(v<tail||u>head)continue;
                double a=(u-.5)*span,b=(v-.5)*span;if(signal==RIGHT){a=-a;b=-b;}
                Vec3 da=f.scale(Math.cos(a)).add(side.scale(Math.sin(a))),db=f.scale(Math.cos(b)).add(side.scale(Math.sin(b)));
                double ya=signal==DOWN?.90-Math.cos(a)*.5:Math.sin(a)*(signal==RIGHT?-.50:.50);
                double yb=signal==DOWN?.90-Math.cos(b)*.5:Math.sin(b)*(signal==RIGHT?-.50:.50);
                g.quad(at.add(da.scale(r*.12)).add(0,ya,0),at.add(db.scale(r*.12)).add(0,yb,0),
                    at.add(db.scale(r)).add(0,yb,0),at.add(da.scale(r)).add(0,ya,0),SHUO_SLASH,0xFFFFFF,fade,(float)u,(float)v,0,1);
            }
            // An independently travelling silver edge rather than a second opaque crescent copy.
            double a=(head-.5)*span;if(signal==RIGHT)a=-a;
            Vec3 tip=at.add(f.scale(Math.cos(a)*r*.65)).add(side.scale(Math.sin(a)*r*.65));
            g.panel(tip.add(0,.12,0),side.add(up.scale(signal==DOWN?.9:.22)),up,r*.25,.30,SHUO_STREAM,0xDBF4FF,fade*.72f);
            if(signal==DOWN)g.star(at.add(f.scale(r*.55)),side,up,.55+.35*t,fade*.62f);
            if(signal==DOWN && p.variant()==6){
                var ground=at.add(0,-.85,0);
                for(int i=0;i<(low?3:7);i++){
                    double theta=(i/(low?2d:6d)-.5)*span;
                    var dir=f.scale(Math.cos(theta)).add(side.scale(Math.sin(theta)));
                    double reach=r*(.72+.23*Math.cos(i*3.1))*Math.min(1,t*3);
                    g.panel(ground.add(dir.scale(reach*.5)),dir,up.cross(dir),reach*.5,.056,SHUO_STREAM,0x86CFFF,fade);
                    g.panel(ground.add(dir.scale(reach)),up,dir,.35*(1-t),.11,SHUO_STREAM,0xF4FAFF,fade);
                }
            }
            // A tilted, authored blade sheet stays readable beside the player as well as above.
            // It remains within the actual forward reach; the horizontal sector still shows width.
            var ribbonSide=side.add(up.scale(signal==RIGHT?-.42:signal==DOWN?.06:.42));
            g.quads.addAll(ShuoSlashMesh.build(at.add(f.scale(r*.43)).add(0,.12,0),ribbonSide,
                f.scale(.58).add(up.scale(.82)),Math.sin(span*.5)*r*.72,r*.30,t,low));
        }else if(signal==CHARGING||signal==ALLY_CHARGE){
            if(p.variant()>=4&&p.variant()<=6){
                double length=p.from().distanceTo(p.to());
                var center=at.add(f.scale(length*.5)).add(0,.075,0);
                if(length>.02)for(int edge=-1;edge<=1;edge++){
                    g.panel(center.add(side.scale(edge*p.radius())),f,side,length*.5,edge==0?.035:.019,
                        0,edge==0?0xF4FAFF:0x86CFFF,(signal==ALLY_CHARGE?.5f:1)*(.55f+.35f*t));
                }
            }
            double rise=.20+t*.75;int n=low?2:4;
            for(int i=0;i<n;i++){
                double a=i*Math.PI*2/n+t*.55;Vec3 radial=side.scale(Math.cos(a)).add(f.scale(Math.sin(a)));
                var origin=at.add(radial.scale(.45*(1-t*.45))).add(0,.35+rise*.45,0);
                g.panel(origin,up.add(radial.scale(.18)),radial,.65+.30*t,.38,SHUO_STREAM,i%2==0?0xFFFFFF:0xB6DEFF,fade*(.32f+.40f*t));
            }
            g.star(at.add(f.scale(.25)).add(0,.85,0),side,up,.25+.28*t,fade*(.3f+.4f*t));
        }else if(signal==GUARDING){
            int n=low?6:12;double span=Math.toRadians(130);
            for(int i=0;i<n;i++){
                double u=i/(double)n,v=(i+1)/(double)n,a=(u-.5)*span,b=(v-.5)*span;
                var x=at.add(f.scale(Math.cos(a)*.95)).add(side.scale(Math.sin(a)*.95));
                var y=at.add(f.scale(Math.cos(b)*.95)).add(side.scale(Math.sin(b)*.95));
                g.quad(x.add(0,-.85,0),y.add(0,-.85,0),y.add(0,.85,0),x.add(0,.85,0),SHUO_GUARD,0xFFFFFF,fade,(float)u,(float)v,0,1);
            }
            g.panel(at.add(f.scale(1.01)),side,up,.50,.12,SHUO_STREAM,0xEAF8FF,fade*.72f);
            g.panel(at.add(f.scale(.98)),side,up,1.35,1.35,SHUO_GUARD,0xDBF0FF,fade*.85f);
        }else if(signal==RIFT){
            var delta=p.to().subtract(at);double length=delta.length();if(length<.02)return List.of();
            // A straight upright cut, not a wider generic fan; full reach is visible immediately.
            var center=at.add(delta.scale(.5));var along=delta.normalize();
            g.panel(center,along,up,length*.5,.50,SHUO_STREAM,0xFFFFFF,fade);
            g.panel(center,along,side,length*.5,p.radius(),SHUO_STREAM,0xBDDFFF,fade*.7f);
            if(!low)g.panel(center.add(up.subtract(along.scale(up.dot(along))).scale(.12)),along,up,length*.5,.18,SHUO_STREAM,0xFFFFFF,fade*.85f);
        }else if(signal==MARK){
            if(p.personal()){
                int layers=p.variant()+1;
                double scale=(p.radius()%1)*.85;
                int tint=p.radius()>=1?0xFFE7AB:0x86CFFF;
                for(int i=0;i<Math.min(3,layers);i++){
                    var axis=side.add(up.scale(i==0?.9:i==1?-.9:0));
                    g.panel(at,axis,up,scale,.12,SHUO_STREAM,tint,.95f);
                }
                if(layers==4){
                    g.panel(at,side,up,scale,scale,SHUO_GUARD,0x101322,.76f);
                    for(int i=0;i<16;i++){
                        double a=i*Math.PI/8;
                        var radial=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                        g.panel(at.add(radial.scale(scale)),side.scale(-Math.sin(a)).add(up.scale(Math.cos(a))),radial,
                                scale*.21,.025,0,tint,.96f);
                    }
                }
                return List.copyOf(g.quads);
            }
            double pulse=.65+.12*Math.sin(age*.55);
            g.panel(at,side.add(up.scale(.9)),up.subtract(side.scale(.9)),.64,.35,SHUO_STREAM,0xD9EBFF,fade*(float)pulse);
            if(!low)g.panel(at.add(f.scale(.025)),side.subtract(up.scale(.9)),up.add(side.scale(.9)),.53,.28,SHUO_STREAM,0x7C95AA,fade*.38f);
        }else if(signal==PARRY){
            g.panel(at,side,up,1.25,1.15,SHUO_GUARD,p.life()==4?0xFFE7AB:0xFFFFFF,fade);
            if(p.life()==4&&!low)for(int i=0;i<9;i++){
                double a=i*Math.TAU/9;
                var radial=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                g.panel(at.add(radial.scale(.18+t)).add(f.scale(t*.66)),radial,f,.14,.045,SHUO_STREAM,0xFFF7DC,fade);
            }
            g.star(at.add(f.scale(.05)),side,up,.35+t*.65,fade);
        }else if(signal==SHEATHING){
            // No early explosion: tighten to the throat, then a tiny metallic glint near completion.
            g.panel(at,side,up,.45*(1-t*.5),.16,SHUO_STREAM,0xD5E8F5,fade*.55f);
            if(t>.55)g.star(at,side,up,.18,fade);
        }else if(signal==READY||signal==EMPOWER){
            if(p.variant()==1 || p.variant()==3){
                for(int sign:new int[]{-1,1})g.panel(at,side.add(up.scale(sign)),up,.42,.026,0,0xFFF7DC,fade);
            }else arc(g,at,side,up,.4+.18*t,t,0xFFE7AB,fade,signal==READY);
            g.panel(at,up,side,.54,.30,SHUO_STREAM,signal==READY?0xC1DBF5:0xFFFFFF,fade*.65f);
            g.star(at.add(0,.17,0),side,up,.25+t*.16,fade*.8f);
        }else {g.star(at,side,up,p.radius()*(.50+.45*Math.sin(Math.PI*t)),fade);}
        return List.copyOf(g.quads);
    }
    private static void arc(Mesh g,Vec3 center,Vec3 a,Vec3 b,double radius,float phase,int tint,float fade,boolean full){
        int segments=g.low?10:20;
        for(int i=0;i<segments;i++){
            double theta=phase*.62+(full?Math.TAU:Math.PI*1.55)*i/segments;
            var radial=a.scale(Math.cos(theta)).add(b.scale(Math.sin(theta)));
            var tangent=b.scale(Math.cos(theta)).subtract(a.scale(Math.sin(theta)));
            g.panel(center.add(radial.scale(radius)),tangent,radial,radius*Math.PI/segments,.018,0,tint,fade*.75f);
        }
    }
    private static final class Mesh {
        final List<Quad> quads=new ArrayList<>();final boolean low;
        Mesh(boolean low){this.low=low;}
        void limb(Vec3 a,Vec3 b,Vec3 reference,double w,double h,int color,float alpha){
            var axis=b.subtract(a).normalize();
            var z=axis.cross(reference).normalize();
            var x=z.cross(axis).scale(w);
            z=z.scale(h);
            Vec3[] corners={x.add(z),z.subtract(x),x.add(z).scale(-1),x.subtract(z)};
            for(int i=0;i<4;i++){
                var p=corners[i];var q=corners[(i+1)%4];
                quad(a.add(p),b.add(p),b.add(q),a.add(q),0,color,alpha,0,1,0,1);
            }
            quad(b.add(corners[0]),b.add(corners[1]),b.add(corners[2]),b.add(corners[3]),0,color,alpha,0,1,0,1);
        }
        void panel(Vec3 at,Vec3 right,Vec3 up,double w,double h,int material,int rgb,float alpha){
            var r=right.normalize();var u=up.subtract(r.scale(up.dot(r))).normalize();if(r.lengthSqr()<.1||u.lengthSqr()<.1)return;
            r=r.scale(w);u=u.scale(h);quad(at.subtract(r).subtract(u),at.add(r).subtract(u),at.add(r).add(u),at.subtract(r).add(u),material,rgb,alpha,0,1,0,1);
        }
        void star(Vec3 at,Vec3 side,Vec3 up,double size,float alpha){
            panel(at,side,up,size,size,SHUO_IMPACT,0xFFFFFF,alpha);
            if(!low){var normal=side.cross(up).normalize();panel(at.add(normal.scale(.035)),normal,up,size*.72,size*.72,SHUO_IMPACT,0xC7E9FF,alpha*.72f);}
        }
        void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int material,int rgb,float alpha,float u,float v,float y,float z){
            if(alpha<.005||quads.size()+2>MAX_QUADS||b.subtract(a).cross(c.subtract(a)).lengthSqr()<1E-12)return;
            alpha=ShuoBrightness.opacity(alpha);rgb=ShuoBrightness.tint(rgb);quads.add(new Quad(a,b,c,d,rgb,alpha,material,false,u,v,y,z));
            quads.add(new Quad(d,c,b,a,rgb,alpha,material,true,u,v,y,z));
        }
    }
}
