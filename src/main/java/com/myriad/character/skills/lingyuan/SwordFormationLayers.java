package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.skills.lingyuan.JadeInlay.*;

/** Role-specific silhouettes using the existing animated, transparent sword atlases. */
final class SwordFormationLayers {
    private static final int CYAN=0x64DFFF, GOLD=0xFFD987;
    private SwordFormationLayers(){}

    static boolean append(AbilityVfxPayload p,AbilityMeshBuilder b,SwordPixelLayers px,List<Quad> out,double phase){
        Vec3 at=p.from(),f=direction(at,p.to());
        if ((p.variant()==3 || p.variant()==6) && p.kind()==BURST && p.anchor()>=0
                && p.angle()==EmbeddedSwords.SWORD_LOCK_MIN_HITS) {
            double radius = .48 + .55 * Math.max(0,1-b.age/3);
            Vec3 feet = at.add(0,.16,0);
            for (int i=0;i<3;i++) {
                double angle = i*2*Math.PI/3;
                Vec3 joint = circle(feet,radius,angle,0);
                Vec3 next = circle(feet,radius,angle+2*Math.PI/3,0);
                b.line(joint,next,UP,.055,JADE,1);
                b.line(joint,joint.add(0,.67,0),side(joint.subtract(feet)),.065,ICE,1);
                gem(b,joint.add(0,.67,0),UP,side(joint.subtract(feet)),.15,.98);
            }
            return true;
        }
        if ((p.variant()==3 || p.variant()==6) && p.kind()==FLIGHT && p.angle()==SwordVisuals.RETURNING) {
            double travel = p.variant()==3 ? b.progress : Math.min(1,b.progress*1.2);
            Vec3 tip = at.lerp(p.to(),travel);
            double length = Math.min(1.45,at.distanceTo(p.to()));
            if (travel<1) SwordModelAsset.append(out,"body_lod",SwordModelAsset.centerAtTip(tip,f,length),f,length,0,b.fade);
            Vec3 tail = at.distanceToSqr(tip)>4 ? tip.subtract(f.scale(2)) : at;
            px.clippedWake(tail,tip,.12,phase);
            stroke(b,tail,tip,side(f),.095,.96);
            px.chip(tip,.13,ICE,1);
            return true;
        }
        switch(p.variant()){
            case 0 -> {
                if(p.kind()!=SHIELD||p.angle()<1||p.angle()>4)return false;
                for(int i=0;i<(int)p.angle();i++){
                    Vec3 slot=at.add(SwordVisuals.passiveSlot(i));
                    SwordModelAsset.append(out,"body_lod",slot,UP,.61,0,b.fade);
                    px.chip(slot.add(0,-.30,0),.065,CYAN,.8);
                    gem(b,slot.add(0,-.38,0),UP,side(horizontal(f)),.105,.95);
                }
            }
            case 1 -> {
                if(p.kind()!=SHIELD)return false;
                Vec3 flat=horizontal(f),right=side(flat),base=at.add(right.scale(.63)).add(flat.scale(.23)).add(0,1.04,0);
                if(p.angle()==360||p.angle()==0&&p.life()>1){
                    // The shield from the empowered attack is separate from the three charge pips.
                    for(int i=0;i<3;i++){
                        Vec3 edge=base.add(right.scale(-.16*i)).add(0,.12*i,0);
                        px.bar(edge,UP.add(right.scale(.8)),.21,.035,.025,GOLD,.7);
                    }
                }else{
                    int count=Math.clamp((int)p.angle(),0,3);
                    for(int i=0;i<count;i++){
                        Vec3 pip=base.add(0,i*.14,0);
                        gem(b,pip,UP,right,.066,.96);
                        b.line(pip.subtract(flat.scale(.09)).add(0,.018,0),pip.add(flat.scale(.09)).add(0,.018,0),UP,.018,ICE,.9);
                    }
                    if(count==3)px.wake(base.add(0,-.13,0),base.add(0,.57,0),.065,phase);
                }
            }
            case 2 -> {
                if (p.kind()==SEAL && !p.personal() && (p.angle()==SwordVisuals.DASH_START || p.angle()==SwordVisuals.DASH_BEHIND)) {
                    Vec3 root = at.add(0,.035,0);
                    double radius = p.radius()*(.35+.65*b.progress);
                    gate(b,root,UP,radius,phase);
                    if (p.angle()==SwordVisuals.DASH_BEHIND) b.ring(root,radius*.62,.035,ICE,.9);
                    break;
                }
                if(p.kind()!=TRAIL&&p.kind()!=ARC)return false;
                if(p.kind()==ARC){
                    px.slash(at.add(f.scale(.24)),f,.56,Math.PI/2);
                    gate(b,at,f,.34+.42*b.progress,phase);
                    break;
                }
                Vec3 to=p.to(),right=side(f);
                Vec3 from=at.lerp(to,Math.clamp(b.progress*.8,0,.8));
                px.clippedWake(from,to,.14,phase);
                Vec3 lift=right.cross(f).normalize().scale(.07);
                stroke(b,from,to,right,.105,.99);
                b.line(from.add(lift).add(right.scale(.06)),to.add(lift).add(right.scale(.06)),UP,.045,JADE,.73);
                if(!b.reduced){
                    double size=Math.min(.24,from.distanceTo(to)*.43);
                    // The highlight's second image is slightly offset; leave that margin too.
                    if(size>.08)px.slash(to.subtract(f.scale(size+.06)),f,size,Math.PI/2);
                }
            }
            case 3 -> {
                if(p.kind()==SHIELD&&p.anchor()>=0)return true; // Replaced by the timed shield fan.
                if(p.kind()!=WALL)return false;
                Vec3 flat=horizontal(f),right=side(flat);
                boolean guarding=p.angle()<2;
                double opening=p.angle()==0?.3+.7*Math.min(1,b.age/3):1;
                for(int i=-2;i<=2;i++){
                    if((!guarding||b.reduced)&&i%2!=0)continue;
                    double angle=i*opening*.43;
                    Vec3 rim=flat.scale(Math.cos(angle)).add(right.scale(Math.sin(angle)));
                    Vec3 position=at.add(rim.scale(.78+Math.abs(i)*.105)).add(0,.87-Math.abs(i)*.045,0);
                    Vec3 blade=UP.add(right.scale(i*.31*opening)).add(flat.scale(.22)).normalize();
                    SwordModelAsset.appendOriented(out,"body_lod",position,blade,rim.cross(UP),i==0?.94:.78,
                            b.fade*(guarding?.92f:.42f));
                    if(guarding){
                        Vec3 front=position.add(rim.scale(.105));
                        gem(b,front,blade,right,.135,.88+.11*Math.cos(phase*2-i));
                        Vec3 heel=position.subtract(blade.scale(.37)),tip=position.add(blade.scale(.4));
                        px.wake(heel,tip,.07,phase);
                        b.line(heel.add(rim.scale(.065)),tip.add(rim.scale(.065)),rim,.021,ICE,.93);
                    }else if(!b.reduced)px.chip(position.subtract(UP.scale(.34)),.08,JADE,.6);
                }
            }
            case 5 -> {
                if (p.kind()==TRAIL) {
                    Vec3 start = at.add(0,.045,0), end = p.to().add(0,.045,0);
                    b.line(start,end,UP,.029,JADE,.42);
                    for (var foot : p.angle()==SwordVisuals.BOTH_CAPS ? List.of(start,end) : List.of(start)) {
                        b.ring(foot,.31,.035,b.reduced?GOLD:ICE,.8);
                        Vec3 cap = foot.add(0,1.15,0);
                        b.line(cap.subtract(X.scale(.23)),cap.add(X.scale(.23)),Z,.052,b.reduced?GOLD:ICE,.9);
                        b.line(cap.subtract(Z.scale(.23)),cap.add(Z.scale(.23)),X,.052,b.reduced?GOLD:ICE,.9);
                    }
                } else if(p.kind()==SEAL&&p.angle()!=359&&p.life()>=20){
                    // Live swords come from individually renewed markers, including partial arrays.
                    double yaw=p.instance()>0?Math.atan2(f.z,f.x):Math.PI/4;
                    double opening=b.reduced?1:1-Math.pow(1-Math.min(1,b.age/5),2);
                    swordRim(b,at.add(0,.055,0),p.radius(),phase,opening,yaw);
                    if(p.instance()>0)return true;
                    for(int i=0;i<4;i++){
                        Vec3 end=stake(at,p.radius(),i),rim=direction(at,end);
                        Vec3 tip=end.add(0,.9*(1-opening),0);
                        Vec3 blade=UP.scale(-1);
                        SwordModelAsset.appendOriented(out,"body_lod",SwordModelAsset.centerAtTip(tip,blade,.96),
                                blade,side(rim),.96,b.fade);
                        // Two facets form a single jade point beneath each blade.
                        Vec3 cross=side(rim).scale(.13);
                        Vec3 point=end.subtract(rim.scale(.69*opening));
                        Vec3 heel=end.add(rim.scale(.36));
                        b.triangle(point,end.add(cross),heel,ICE,.78);
                        b.triangle(point,heel,end.subtract(cross),JADE,.68);
                        if(!b.reduced){
                            Vec3 glint=end.lerp(point,.72);
                            b.line(end.add(0,.012,0),glint.add(0,.012,0),UP,.026,ICE,.95);
                        }
                        if(!b.reduced||i%2==0)px.chip(tip.add(0,.12,0),.09,CYAN,.52);
                    }
                } else if (p.kind()==BURST && p.radius()>3) {
                    // The persistent field already draws the boundary during a pulse.
                    double spread=1-Math.pow(1-b.progress,2);
                    b.ring(at.add(0,.08,0),p.radius()*(.18+.82*spread),.085,ICE,.88*(1-.65*spread));
                }else return false;
            }
            case 6 -> {
                if(p.kind()==SEAL&&p.angle()!=359&&p.life()>=20){
                    gate(b,at,UP,.48,phase);
                    if(!b.reduced)rainEdge(b,at,p.radius(),phase);
                    // Broken edge only: never fill the playable area with a decal.
                    for(int i=0;i<16;i++){
                        double a=i*Math.PI/8;
                        Vec3 left=circle(at,p.radius(),a,0),right=circle(at,p.radius(),a+.19,0);
                        b.line(left,right,UP,.069,i%4==0?ICE:JADE,.86);
                        if(i%2==0)b.line(left,circle(at,p.radius()-.52,a,0),UP,.044,ICE,.86);
                        if(i%(b.reduced?8:4)==0)px.chip(left.add(0,.1,0),.15,CYAN,.62);
                    }
                }else if(p.kind()==PILLAR){
                    double fall=Math.clamp(.56+b.age*.20,0,1);
                    Vec3 tip=at.lerp(p.to(),fall);
                    if(fall<1)SwordModelAsset.append(out,"body_lod",SwordModelAsset.centerAtTip(tip,f,1.45),f,1.45,0,b.fade);
                    px.wake(at.lerp(tip,.29),tip,.22,phase);
                    stroke(b,at.lerp(tip,.22),tip,side(f),.12,.95);
                    if(fall>=1)gate(b,p.to().add(0,.045,0),UP,.23+.48*b.progress,phase);
                    px.impact(p.to(),f,p.radius(),b.progress);
                    if(!b.reduced)px.chip(p.to().add(0,.2+.5*b.progress,0),.19,CYAN,.8);
                }else if(p.kind()==BEAM){
                    px.impact(p.to(),f,.46,b.progress);
                }else return false;
            }
            default -> {return false;}
        }
        return true;
    }

    private static void rainEdge(AbilityMeshBuilder b,Vec3 at,double radius,double phase){
        for(int i=0;i<4;i++){
            double a=i*Math.PI/2+.095;
            Vec3 radial=new Vec3(Math.cos(a),0,Math.sin(a));
            Vec3 center=circle(at,radius-.69,a,.08);
            diamond(b,center,radial.scale(.46),side(radial).scale(.68),.048,.95);
            gem(b,center,radial,side(radial),.26,.89);
            double head=phase*.5+i*Math.PI/2;
            for(int j=0;j<8;j++){
                double t=(j+.5)/8,z=head-.56+j*.07;
                band(b,at,z,z+.07,radius-.35-.085*t,radius-.35+.085*t,.055,JADE,.28+.64*t);
            }
        }
    }

    /** Fixed jade inlay with one continuous sweep above it. Keep the centre clear. */
    private static void swordRim(AbilityMeshBuilder b,Vec3 at,double radius,double phase,double open,double yaw){
        int steps=b.reduced?8:16;
        double span=.73*(.12+.88*open);
        for(int i=0;i<4;i++){
            double center=yaw+(i+.5)*Math.PI/2;
            for(int j=0;j<steps;j++){
                double a=center+span*(2.0*j/steps-1);
                double z=center+span*(2.0*(j+1)/steps-1);
                double shine=b.reduced?0:Math.pow(.5+.5*Math.cos(a+z-phase),12);
                double w=.045+.055*shine;
                band(b,at,a,z,radius-w,radius,0,(int)(77+149*shine)<<16 | 0xEEF0,.65+.32*shine);
                if(b.reduced)continue;
                // A soft wash under the rim and a broken, finer inner engraving.
                band(b,at,a,z,.952*radius,radius-w,0,JADE,(.14+.22*shine)*open);
                if(j>=2&&j<14&&j!=7&&j!=8){
                    band(b,at,a,z,.881*radius,.89*radius,.012,ICE,.68*open);
                    if(j==3||j==6||j==9||j==12)
                        band(b,at,a,z,.906*radius,.923*radius,.012,JADE,.7*open);
                }
            }
            if(b.reduced)continue;
            Vec3 radial=new Vec3(Math.cos(center),0,Math.sin(center));
            Vec3 tangent=side(radial);
            Vec3 gem=at.add(radial.scale(radius*.878)).add(0,.02,0);
            double light=Math.pow(.5+.5*Math.cos(2*center-phase),6);
            diamond(b,gem,radial.scale(radius*.077),tangent.scale(radius*.126),.032,open);
            diamond(b,gem,radial.scale(radius*.041),tangent.scale(radius*.064),.025,open);
            b.quad(gem.add(radial.scale(.105)),gem.add(tangent.scale(.12)),
                    gem.subtract(radial.scale(.105)),gem.subtract(tangent.scale(.12)),ICE,open*(.6+.4*light),0);
        }
        if(b.reduced)return;
        // Two ends of the same glint, phase-locked to the brighter parts of the outer rim.
        for(int i=0;i<2;i++){
            double head=phase*.5+i*Math.PI;
            for(int j=0;j<16;j++){
                double t=(j+.5)/16, a=head-.8+j*.05;
                double r=radius*(.808+.031*t);
                double y=.035+.10*t*t;
                band(b,at,a,a+.05,r-.07*t,r+.07*t,y,JADE,.26*t*open);
                band(b,at,a,a+.05,r-.022*t,r+.022*t,y+.006,ICE,t*open);
            }
        }
    }
    private static void band(AbilityMeshBuilder b,Vec3 at,double a,double z,double inner,double outer,
                             double height,int color,double alpha){
        b.quad(circle(at,inner,a,height),circle(at,inner,z,height),
                circle(at,outer,z,height),circle(at,outer,a,height),color,alpha,0);
    }
    private static Vec3 stake(Vec3 at,double r,int i){return circle(at,r*.85,Math.PI/4+i*Math.PI/2,.047);}
    private static Vec3 horizontal(Vec3 direction){
        Vec3 f=direction.multiply(1,0,1).normalize();return f.lengthSqr()<1E-8?Z:f;
    }
}
