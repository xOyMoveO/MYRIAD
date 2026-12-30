package com.myriad.character.skills.sulan;

import com.myriad.character.ability.*;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Solid flight body and layered, directional celadon sprite animation. */
public final class WindVfxGeometry {
    private WindVfxGeometry(){}
    private static void rotor(AbilityMeshBuilder g,Vec3 at,double radius,double spin){
        g.bladeArc(at,radius,spin,Math.PI*.8,radius*.3,.14,0xECFFF6,0x387F72);
        g.bladeArc(at.add(0,.015,0),radius,spin+Math.PI,Math.PI*.8,radius*.25,.14,0xA3D6C3,0x245B56);
    }
    private static void feather(AbilityMeshBuilder g,Vec3 at,Vec3 forward,Vec3 across,double length,double width){
        g.frame(at,forward,across,length,width*1.8,WIND_HD_FEATHER,(int)(g.clock/2%4),.98);
        Vec3 airy=at.subtract(forward.scale(length*.31)).add(forward.cross(across).normalize().scale(.018));
        g.frame(airy,forward,across,length*1.15,width*1.97,
                WIND_HD_FILAMENTS,(int)(g.clock*.62%4)+1,.82);
    }
    private static void cut(AbilityMeshBuilder g,Vec3 at,Vec3 d,Vec3 across,double length,double width,double phase){
        Vec3 normal=d.cross(across).normalize();
        int frame=(int)(phase*3.99);
        g.frame(at,d,across,length,width,WIND_HD_CUT,frame,.99);
        g.frame(at.add(normal.scale(.025)).add(d.scale(length*.07)),d,across,length*1.07,width*1.03,
                WIND_HD_SWEEP_EDGE,(frame+1)%4,.90);
        if(!g.reduced){
            g.frame(at.subtract(normal.scale(.085)).subtract(d.scale(length*.21)),d,across,length*1.03,width*1.17,
                    WIND_HD_VAPOR,(int)(g.age*.73)+3,.75);
            if(phase>.18)g.frame(at.add(normal.scale(.09+phase*.08)).subtract(d.scale(length*.33)),d,across,
                    length*.85,width*1.07,WIND_HD_SHARDS,(int)(g.age*.88),.73);
        }
    }
    private static void ribbon(AbilityMeshBuilder g,Vec3 from,Vec3 to,Vec3 across,double width,int material,int frame,double alpha){
        if(from.distanceToSqr(to)<1E-8)return;
        g.frame(from.lerp(to,.5),direction(from,to),across,from.distanceTo(to)*.55,width,
                material,frame,alpha);
    }
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload p){
        if(p.theme()!=4||p.kind()!=FLIGHT||p.variant()!=5||p.from().distanceToSqr(p.to())<.016)return null;
        boolean returning=p.angle()==180;
        return new AbilityVfxPayload(p.owner(),-1,4,p.variant(),TRAIL,p.from(),p.to(),
                returning?.14f:.23f,returning?43:42,4,p.started(),false);
    }
    private static void foldback(AbilityMeshBuilder g,Vec3 at,Vec3 d,Vec3 s,double r){
        double reach=r*.63;
        Vec3 outward=at.subtract(s.scale(r*.38)),inward=at.add(s.scale(r*.38));
        ribbon(g,outward.subtract(d.scale(r*1.65)),outward,s,.25,WIND_HD_FLOW,(int)g.age,.94);
        ribbon(g,inward,inward.subtract(d.scale(r*1.65)),s,.14,WIND_HD_FLOW,(int)g.age,.94);
        int segments=g.reduced?5:9;
        for(int i=0;i<segments;i++){
            double a=Math.PI*i/segments,b=Math.PI*(i+1)/segments;
            Vec3 start=at.subtract(s.scale(Math.cos(a)*r*.38)).add(d.scale(Math.sin(a)*reach));
            Vec3 end=at.subtract(s.scale(Math.cos(b)*r*.38)).add(d.scale(Math.sin(b)*reach));
            Vec3 center=start.lerp(end,.5);
            Vec3 axis=direction(start,end);
            g.frame(center,axis,side(axis),start.distanceTo(end)*1.04,.13-i*.065/segments,
                    WIND_HD_FLOW,(int)g.age+i,.98);
            if(!g.reduced)g.frame(center.add(0,.015,0),axis,side(axis),start.distanceTo(end)*1.03,.16,
                    WIND_HD_FILAMENTS,(int)(g.age*.72)+i,.74);
        }
        if(!g.reduced)g.frame(at.add(d.scale(reach*.64)).add(0,.14,0),d,s,.44,.41,
                WIND_HD_SHARDS,(int)(g.progress*4),.83);
    }
    private static void dashedRing(AbilityMeshBuilder g,Vec3 at,double radius,double width,int dashes,double fill,int rgbA,int rgbB,double alpha,double phase){
        double step=Math.PI*2/dashes;
        for(int i=0;i<dashes;i++){
            double a=phase+i*step,b=a+step*fill;
            int color=i%2==0?rgbA:rgbB;
            g.quad(circle(at,Math.max(0,radius-width),a,0),circle(at,Math.max(0,radius-width),b,0),
                    circle(at,radius,b,0),circle(at,radius,a,0),color,alpha,0);
        }
    }
    private static void thinRing(AbilityMeshBuilder g,Vec3 at,double radius,double width,int segs,int rgb,double alpha){
        for(int i=0;i<segs;i++){
            double a=i*Math.PI*2/segs,b=(i+1)*Math.PI*2/segs;
            g.quad(circle(at,Math.max(0,radius-width),a,0),circle(at,Math.max(0,radius-width),b,0),
                    circle(at,radius,b,0),circle(at,radius,a,0),rgb,alpha,0);
        }
    }
    private static void chevron(AbilityMeshBuilder g,Vec3 tip,Vec3 dir,Vec3 side,double halfWidth,double depth,double stroke,int rgb,double alpha){
        Vec3 left=tip.subtract(dir.scale(depth)).subtract(side.scale(halfWidth));
        Vec3 right=tip.subtract(dir.scale(depth)).add(side.scale(halfWidth));
        g.line(left,tip,UP,stroke,rgb,alpha);
        g.line(right,tip,UP,stroke,rgb,alpha);
    }
    private static void warningCorridor(AbilityMeshBuilder g,Vec3 at,Vec3 end,Vec3 d,Vec3 s,double r,boolean reduced,boolean celadonAccent,double progress){
        double len=at.distanceTo(end);
        Vec3 baseA=at.add(0,.07,0),baseB=end.add(0,.07,0);
        if(len<.08){
            dashedRing(g,baseA,Math.max(.5,r),.10,reduced?8:12,.58,0xE5CB8A,celadonAccent?0x8BDAC5:0xF7D794,.92,0);
            return;
        }
        int dashes=Math.clamp((int)Math.round(len/(celadonAccent?1.35:1.10)),2,reduced?4:7);
        for(int sideSign:new int[]{-1,1}){
            Vec3 offset=s.scale(sideSign*r);
            for(int i=0;i<dashes;i++){
                double t0=i/(double)dashes;
                double t1=Math.min(1.0,t0+.62/dashes);
                int col=celadonAccent&&i%2==1?0x8BDAC5:0xE5CB8A;
                g.line(baseA.lerp(baseB,t0).add(offset),baseA.lerp(baseB,t1).add(offset),UP,.11,col,.94);
            }
        }
        // Crisp end cap so players read exact corridor stop / arrival edge
        g.line(baseB.subtract(s.scale(r)),baseB.add(s.scale(r)),UP,.11,0xF5D28C,.90);
        if(celadonAccent){
            Vec3 mid=baseA.lerp(baseB,.52).add(0,.02,0);
            double depth=Math.min(1.15,Math.max(.45,r*.72));
            chevron(g,mid,d,s,r*.76,depth,.13,0xF6D68E,.95);
            if(!reduced){
                chevron(g,mid.subtract(d.scale(.38)),d,s,r*.58,depth*.75,.09,0x8BDAC5,.82);
            }
        }else{
            int count=reduced?1:(len>5.5?2:1);
            for(int i=0;i<count;i++){
                double t=Math.clamp((i+.40+progress*.25)/count,.18,.90);
                Vec3 tip=baseA.lerp(baseB,t).add(0,.02,0);
                chevron(g,tip,d,s,r*.68,Math.min(.95,r*.60),.13,0xF7D794,.94);
            }
        }
    }
    private static void followingWind(AbilityMeshBuilder g,Vec3 at,Vec3 forward,Vec3 side,double radius,boolean adverse){
        double t=(g.progress+.15)%1;
        double signed=adverse?-1:1;
        for(int wing:new int[]{-1,1}){
            Vec3 start=at.add(side.scale(wing*radius)).add(0,.18+t*.18,0)
                    .add(forward.scale(signed*(t-.55)*.8));
            Vec3 end=start.add(forward.scale(signed*(adverse?.42:.85)))
                    .subtract(side.scale(wing*(adverse?.22:.065))).add(0,.07,0);
            ribbon(g,start,end,side,.12,WIND_HD_FLOW,(int)(g.age+wing),.92);
            ribbon(g,start.add(0,.025,0),end.add(0,.025,0),side,.17,WIND_HD_FILAMENTS,
                    (int)(g.age*.58)+wing,adverse?.82:.91);
        }
    }
    public static List<AbilityVfxGeometry.Quad> build(AbilityVfxPayload p,float age,boolean reduced){
        var g=new AbilityMeshBuilder(p,age,reduced);Vec3 at=p.from(),end=p.to(),d=direction(at,end),s=side(d),v=s.cross(d).normalize();
        double r=Math.max(.08,p.radius()),yaw=Math.atan2(d.z,d.x);
        double clock=g.clock;
        switch(p.kind()){
            case FLIGHT -> {
                if(at.distanceToSqr(end)<1E-8)break;
                Vec3 head=at.lerp(end,Math.clamp(age,0,1));
                boolean returning=p.angle()==180;
                // 16 ticks per revolution, so modulo wrapping has the same pose.
                double phase=(p.started()%16+age)*Math.PI/8*(returning?-1:1);
                WindBladeModel.draw(g,head,d,s.scale(-1),phase,r*.10);
                Vec3 tail=at.subtract(d.scale(returning?.53:.86));
                Vec3 trailEnd=head.subtract(d.scale(r*.47));
                ribbon(g,tail,trailEnd,s,returning?.17:.28,WIND_HD_FLOW,(int)clock,.97);
                ribbon(g,tail.add(v.scale(.027)),trailEnd.add(v.scale(.027)),s,returning?.22:.38,
                        WIND_HD_FILAMENTS,(int)(clock*.71)+2,.88);
                if(!reduced){
                    ribbon(g,tail,trailEnd,v,returning?.16:.29,WIND_HD_VAPOR,(int)(clock*.57)+1,.78);
                    g.frame(trailEnd.subtract(d.scale(.33)),d,v,returning?.42:.61,returning?.22:.37,
                            WIND_HD_SHARDS,(int)(clock*.83),.78);
                }
            }
            case ARC -> {
                if(p.variant()==0||p.variant()==1||p.variant()==2){
                    double scale=p.variant()==1?.78:1;
                    if(p.variant()==2){
                        double travel=Math.min(.24,g.progress*.53);
                        Vec3 point=at.add(d.scale(r*(.59+travel)));
                        g.frame(point,d,s,r*.63,.46,WIND_HD_NEEDLE,(int)(g.progress*4),.99);
                        g.frame(point.add(0,.032,0),d,s,r*.74,.52,WIND_HD_FILAMENTS,(int)(g.age*.72),.93);
                        if(!reduced){
                            g.frame(point,d,UP,r*.63,.30,WIND_HD_NEEDLE,(int)(g.progress*4),.82);
                            g.frame(point.subtract(d.scale(r*.22)).add(0,.12,0),d,s,r*.78,.55,
                                    WIND_HD_SHARDS,(int)(g.age*.91),.70);
                        }
                        break;
                    }
                    cut(g,at.add(d.scale(r*.32)).add(0,.02,0),d,s.add(UP.scale(.88)).normalize(),
                            r*scale,.66,g.progress);
                    if(p.variant()==1&&age>1.25){
                        double follow=Math.clamp((age-1.25)/4,0,1);
                        cut(g,at.add(d.scale(r*.15)).add(0,.2+follow*.25,0),
                                d,s.subtract(UP.scale(.78)).normalize(),r*.80,.61,follow);
                    }
                    break;
                }
                if(p.variant()==4){
                    for(int i=-1;i<=1;i++){
                        Vec3 foot=at.add(s.scale(i*.45));
                        feather(g,foot.add(0,.32+i*.08,0),s,UP,.39,.115);
                    }
                    break;
                }
                cut(g,at.add(d.scale(r*.38)),d,s.add(UP.scale(.68)).normalize(),r*.94,r*.51,g.progress);
            }
            case BEAM,TRAIL -> {
                if(p.kind()==TRAIL&&p.variant()==5&&(p.angle()==42||p.angle()==43)){
                    ribbon(g,at,end,s,r,WIND_HD_FLOW,(int)clock,.69);
                    if(!reduced)ribbon(g,at.add(v.scale(.02)),end.add(v.scale(.02)),v,r*.76,
                            WIND_HD_FILAMENTS,(int)(clock*.7)+2,.53);
                    break;
                }
                if(at.distanceToSqr(end)<1E-8)break;
                if(p.kind()==BEAM&&p.variant()==6&&p.angle()==359){
                    warningCorridor(g,at,end,d,s,r,reduced,true,g.progress);
                    break;
                }
                if(p.variant()==7&&p.angle()==272){
                    // Sleek inward eye-recall inflow filaments from eye (or occlusion-clipped edge) to domain center
                    ribbon(g,at,end,s,Math.max(.14,r*.75),WIND_HD_FLOW,(int)clock,.94);
                    ribbon(g,at.add(v.scale(.018)),end.add(v.scale(.018)),v,Math.max(.12,r*.65),
                            WIND_HD_FILAMENTS,(int)(clock*.8)+1,.88);
                    double headT=Math.clamp(g.progress*1.15,0,1);
                    double tailT=Math.max(0,headT-.38);
                    Vec3 pulseHead=at.lerp(end,headT);
                    Vec3 pulseTail=at.lerp(end,tailT);
                    g.line(pulseTail,pulseHead,UP,.085,0xF1F5EA,.95);
                    if(!reduced){
                        Vec3 mid=at.lerp(end,.5).add(s.scale(.14*Math.sin(clock*.45)));
                        ribbon(g,at,mid,s,.11,WIND_HD_FILAMENTS,(int)clock+2,.76);
                        ribbon(g,mid,end,s,.09,WIND_HD_FILAMENTS,(int)clock+3,.76);
                        feather(g,pulseHead,d,s,.36,.12);
                    }
                    break;
                }
                if(p.variant()==7&&p.anchor()>=0){
                    followingWind(g,at,d,s,r,p.angle()==180);
                    break;
                }
                if(p.kind()==TRAIL&&(p.variant()==2||p.variant()==6)){
                    boolean longDash=p.variant()==6;
                    for(int wing:new int[]{-1,1}){
                        Vec3 left=at.add(s.scale(wing*(longDash?.54:.34)));
                        Vec3 right=end.add(s.scale(wing*(longDash?.33:.19))).add(0,longDash?.22:.105,0);
                        ribbon(g,left.subtract(d.scale(longDash?.63:.4)),right.add(d.scale(.18)),
                                s,longDash?.19:.16,WIND_HD_FLOW,(int)clock+wing,.97);
                        ribbon(g,left.add(0,.055,0).subtract(d.scale(.41)),right.add(0,.08,0),
                                s,longDash?.27:.21,WIND_HD_FILAMENTS,(int)(clock*.79)+wing,.86);
                        if(!reduced)ribbon(g,left.subtract(d.scale(.35)),right,v,longDash?.27:.21,
                                WIND_HD_VAPOR,(int)(clock*.48)+1,.74);
                    }
                    if(longDash&&age<2.2){
                        Vec3 point=at.lerp(end,Math.clamp(age,0,1)).add(0,.53,0);
                        g.frame(point,d,UP,1.18,.75,WIND_HD_SPINDLE,(int)clock,.88*(1-age/2.2));
                        g.frame(point.add(0,.016,0),d,s,1.14,.68,WIND_HD_SPINDLE,(int)clock,.74*(1-age/2.2));
                        if(!reduced)g.frame(point.subtract(d.scale(.39)),d,UP,1.24,.78,WIND_HD_SHARDS,
                                (int)(clock*.83),.73*(1-age/2.2));
                    }
                    break;
                }
                ribbon(g,at,end,v,.42,WIND_HD_FLOW,(int)clock,.96);
                if(!reduced)ribbon(g,at,end,s,.31,WIND_HD_FLOW,(int)clock+1,.86);
                int n=reduced?2:3;for(int i=0;i<n;i++){
                    Vec3 point=at.lerp(end,(i+.65)/n);
                    feather(g,point,d,s,.42,.22);
                }
            }
            case BURST -> {
                if(p.variant()==0 && p.angle()==0) {
                    // Two peeled feather tips follow one confirmed cut. Leave the central slit open.
                    double t=g.progress, release=1-Math.pow(1-t,3);
                    Vec3 hit=at.subtract(d.scale(.36));
                    Vec3 tangent=s.add(v.scale(.52)).normalize();
                    Vec3 normal=d.cross(tangent);
                    cut(g,hit,tangent,normal,r*(.88+.45*release),.24*(1-.4*t),t);
                    for (int sign : new int[]{-1,1}) {
                        Vec3 wing=normal.scale(sign).add(tangent.scale(.47)).normalize();
                        Vec3 tip=hit.add(wing.scale(.12+.4*release)).add(d.scale(.17*release*sign));
                        g.frame(tip,wing,tangent,.29,.14,WIND_HD_FEATHER,(int)(t*4),.95);
                        if(!reduced)g.frame(tip,wing,tangent.add(d.scale(sign*.49)),.40,.21,
                                WIND_HD_FILAMENTS,(int)(t*4)+sign,.85*(1-t));
                    }
                    break;
                }
                if(p.variant()==5&&p.angle()==180){
                    foldback(g,at.subtract(d.scale(r*.63)).add(0,.045,0),d,s,r);
                    break;
                }
                if(p.variant()==3&&p.anchor()>=0){
                    double gap=r*(.7-.49*g.progress);
                    for(int wing:new int[]{-1,1})feather(g,at.add(s.scale(wing*gap)).add(0,1.2,0),
                            d,s.add(UP.scale(wing*.72)).normalize(),.38,.12);
                    g.frame(at.add(0,1.18+g.progress*.11,0),s,UP,.43,.25,
                            WIND_HD_SHARDS,(int)(g.progress*4),.85);
                    break;
                }
                if(p.variant()==4&&(p.angle()==270||p.angle()==271)){
                    boolean firstEye = p.angle() == 271;
                    // Concave wall impact ripple; first valid eye-spawning intercept adds downward spiral + porcelain flash.
                    for(int wing:new int[]{-1,1}){
                        Vec3 edge=at.add(s.scale(wing*r*(.45+g.progress))).add(0,.2+g.progress*(firstEye?.35:.5),0);
                        ribbon(g,edge,at.add(0,.04,0),UP,firstEye?.24:.18,WIND_HD_WALL,(int)(g.progress*4),.98);
                    }
                    g.frame(at.add(d.scale(.043)).add(0,.25,0),s,UP,firstEye?.78:.56,firstEye?.54:.38,
                            WIND_HD_SHARDS,(int)(g.progress*4),firstEye?.94:.78);
                    if (firstEye) {
                        // Downward celadon spiral toward newly formed Wind Eye below intercept point
                        int steps = reduced ? 3 : 6;
                        for (int i = 0; i < steps; i++) {
                            double u = i / (double) steps;
                            double a = u * Math.PI * 2.5 + g.progress * 4.0;
                            double sr = 0.42 * (1.0 - u * 0.65);
                            Vec3 p0 = at.add(Math.cos(a) * sr, -u * 1.1, Math.sin(a) * sr);
                            Vec3 p1 = at.add(Math.cos(a + 0.7) * sr * 0.85, -(u + 0.18) * 1.1, Math.sin(a + 0.7) * sr * 0.85);
                            ribbon(g, p0, p1, UP, 0.14, WIND_HD_FILAMENTS, (int) (g.age + i), 0.92 * (1.0 - g.progress * 0.5));
                        }
                        g.ring(at.add(0, -Math.min(1.0, g.progress * 1.1), 0), 0.75 * (1.0 - 0.3 * g.progress), 0.08, 0xE5CB8A, 0.92);
                    }
                    break;
                }
                if(p.variant()==6){
                    boolean finalEye=Math.round(p.angle())==361;
                    g.ring(at.add(0,.07,0),r*(.42+.58*g.progress),finalEye?.13:.09,finalEye?0xF1F5EA:0x8BDAC5,.94);
                    g.frame(at.add(0,.09,0),X,Z,r*(.55+.52*g.progress),r*(.55+.52*g.progress),
                            WIND_HD_RING_FLECKS,(int)(g.progress*4),.85);
                    if(finalEye){
                        // Planned final eye: symmetrical swept twin celadon wings + upward feather-shard dissipation
                        double open=.35+.65*g.progress;
                        for(int wing:new int[]{-1,1}){
                            Vec3 root=at.add(s.scale(wing*.32)).add(0,.34+g.progress*.28,0);
                            Vec3 mid=at.add(s.scale(wing*r*.54*open)).subtract(d.scale(r*.24*open)).add(0,.92+g.progress*.48,0);
                            Vec3 tip=at.add(s.scale(wing*r*.95*open)).subtract(d.scale(r*.52*open)).add(0,1.48+g.progress*.68,0);
                            ribbon(g,root,mid,UP,.34,WIND_HD_FLOW,(int)clock+wing,.96);
                            ribbon(g,mid,tip,UP,.26,WIND_HD_FLOW,(int)clock+wing+1,.92);
                            g.line(root.add(0,.06,0),mid.add(0,.08,0),UP,.09,0xF1F5EA,.95);
                            g.line(mid.add(0,.08,0),tip.add(0,.08,0),UP,.07,0xE5CB8A,.92);
                            if(!reduced){
                                feather(g,mid,direction(root,mid),UP,.56,.20);
                                feather(g,tip,direction(mid,tip),UP,.48,.16);
                            }
                        }
                        int shards=reduced?3:6;
                        for(int i=0;i<shards;i++){
                            double a=i*Math.PI*2/shards+g.progress*1.6;
                            double rise=.42+g.progress*(1.85+.30*(i%3));
                            Vec3 pt=circle(at,r*(.25+.42*g.progress),a,rise);
                            g.frame(pt,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.36,.28,
                                    WIND_HD_SHARDS,(int)(g.age+i),.86*(1-g.progress*.35));
                        }
                    }else{
                        int spokes=reduced?3:6;
                        for(int i=0;i<spokes;i++){
                            double a=i*Math.PI*2/spokes;
                            Vec3 start=circle(at,r*(.16+.45*g.progress),a,.15);
                            Vec3 endPoint=circle(at,r*(.42+.54*g.progress),a,.26+g.progress*.28);
                            ribbon(g,start,endPoint,UP,.19,WIND_HD_FLOW,(int)(g.progress*4),.95);
                            if(!reduced){
                                ribbon(g,start.add(0,.04,0),endPoint.add(0,.10,0),UP,.22,
                                        WIND_HD_FILAMENTS,(int)(g.age*.73)+i,.78);
                                if(i%2==0)g.frame(endPoint.add(0,.14,0),new Vec3(-Math.sin(a),0,Math.cos(a)),UP,
                                        .34,.24,WIND_HD_SHARDS,(int)(g.age+i),.82);
                            }
                        }
                    }
                    break;
                }
                if(p.variant()==7){
                    int eyeCount=p.angle()>=360?Math.clamp(Math.round(p.angle())-360,0,3):0;
                    if(age<1.5f){
                        // Purely visual ~1.5-tick inward vacuum-hush ring contraction before burst rings expand
                        double hushT=Math.clamp(age/1.5,0,1);
                        double hushR=r*(1.12-.78*hushT);
                        thinRing(g,at.add(0,.10+.08*hushT,0),hushR,.11,reduced?12:18,0xE6FFF6,.93);
                        int spokes=reduced?4:6;
                        for(int i=0;i<spokes;i++){
                            double a=i*Math.PI*2/spokes+hushT*.35;
                            Vec3 start=circle(at,r*(1.05-.52*hushT),a,.22);
                            Vec3 endPoint=circle(at,r*(.45-.25*hushT),a+.24,.12);
                            ribbon(g,start,endPoint,UP,.15,WIND_HD_FILAMENTS,(int)clock+i,.88);
                        }
                    }else{
                        double burstT=Math.clamp((age-1.5)/Math.max(1.0,p.life()-1.5),0,1);
                        if(eyeCount==0){
                            // Clean pull-release swirl without eye-burst rings
                            g.ring(at.add(0,.08,0),r*(.34+.56*burstT),.085,0x8BDAC5,.90);
                            int spokes=reduced?3:6;
                            for(int i=0;i<spokes;i++){
                                double a=i*Math.PI*2/spokes+burstT*.9;
                                Vec3 start=circle(at,r*(.20+.42*burstT),a,.14);
                                Vec3 endPoint=circle(at,r*(.46+.48*burstT),a+.42,.22+burstT*.16);
                                ribbon(g,start,endPoint,UP,.17,WIND_HD_FLOW,(int)(burstT*4),.90);
                                if(!reduced)ribbon(g,start.add(0,.03,0),endPoint.add(0,.08,0),UP,.20,
                                        WIND_HD_FILAMENTS,(int)(g.age*.7)+i,.74);
                            }
                            g.frame(at.add(0,.09,0),X,Z,r*(.50+.45*burstT),r*(.50+.45*burstT),
                                    WIND_HD_RING_FLECKS,(int)(burstT*4),.78);
                        }else{
                            // Stacked expanding porcelain-feather rings (1..3 tiers by detonated eye count)
                            int ringSegs=reduced?10:14;
                            for(int tier=0;tier<eyeCount;tier++){
                                double tierT=Math.clamp(burstT*1.18-tier*.10,0,1);
                                if(tierT<=.01)tierT=.08;
                                double tierY=.12+tier*.44+tierT*.24;
                                double tierR=r*(.28+(.74+tier*.08)*tierT);
                                int col=tier==0?0xF1F5EA:(tier==1?0x8BDAC5:0xE5CB8A);
                                thinRing(g,at.add(0,tierY,0),tierR,.11-tier*.012,ringSegs,col,.94*(1-tierT*.30));
                                g.frame(at.add(0,tierY+.02,0),X,Z,tierR*1.03,tierR*1.03,
                                        WIND_HD_RING_FLECKS,(int)(tierT*4)+tier,.76);
                                if(!reduced){
                                    for(int j=0;j<4;j++){
                                        double a=j*Math.PI*.5+tier*.55+tierT*1.1;
                                        Vec3 pt=circle(at,tierR*.96,a,tierY+.12);
                                        g.frame(pt,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.40,.22,
                                                WIND_HD_FEATHER,(int)(g.age+j+tier),.86*(1-tierT*.25));
                                    }
                                }
                            }
                        }
                    }
                    break;
                }
                if(p.variant()==2){
                    int spokes=reduced?3:6;
                    for(int i=0;i<spokes;i++){
                        double a=yaw-.65+i*1.3/Math.max(1,spokes-1);
                        Vec3 start=circle(at,r*(.14+.48*g.progress),a,.16);
                        Vec3 endPoint=circle(at,r*(.38+.58*g.progress),a,.25+g.progress*.31);
                        ribbon(g,start,endPoint,UP,.20,WIND_HD_FLOW,(int)(g.progress*4),.96);
                        if(!reduced)ribbon(g,start.add(0,.04,0),endPoint.add(0,.10,0),UP,.24,
                                WIND_HD_FILAMENTS,(int)(g.age*.73)+i,.78);
                    }
                    break;
                }
                if(p.angle()==1){rotor(g,at,.3*(1-g.progress*.5),age*.15);break;}
                g.frame(at.add(0,.015,0),X,Z,r,r,WIND_HD_RING,(int)(g.progress*4),.93);
                rotor(g,at.add(0,.12,0),r*(.35+.5*g.progress),age*.06);
                g.sparks(at,r,0xD5F6E4);
            }
            case SEAL -> {
                boolean warning=p.angle()==359;
                if(p.variant()==3&&p.anchor()>=0){
                    for(int wing:new int[]{-1,1})feather(g,at.add(s.scale(wing*r)).add(0,1.18+.06*Math.sin(clock*.32),0),
                            d,s.add(UP.scale(wing*.65)).normalize(),.39,.15);
                    break;
                }
                if(p.personal()&&(p.variant()==0||p.variant()==1)){
                    double height=p.variant()==0?.16:.72;
                    for(int wing:new int[]{-1,1}){
                        Vec3 point=at.add(s.scale(wing*r)).subtract(d.scale(.22)).add(0,height,0);
                        feather(g,point,d,p.variant()==0?s:UP,p.variant()==0?.31:.22,.087);
                    }
                    break;
                }
                if(p.variant()==7&&p.anchor()>=0){
                    int phase=Math.clamp(Math.round(p.angle()),0,2);
                    boolean collapsible=phase>=1;
                    boolean autoImminent=phase==2;
                    double pulse=.5+.5*Math.sin(clock*.55);
                    int outerColor=autoImminent?(pulse>.5?0xF7C96E:0xFFE5A3):(collapsible?0x8BDAC5:0x6BC4B3);
                    int burstColor=autoImminent?0xF5D28C:0xCBEFE2;
                    double burstR=r*(4.5/7.0);
                    double pullR=r*(5.5/7.0);
                    // Crisp 7.0b outer ring and 4.5b inner burst ring — preserved in full AND reduced!
                    g.ring(at.add(0,.08,0),r,.13,outerColor,.94);
                    g.ring(at.add(0,.07,0),burstR,.095,burstColor,.88);
                    // When collapsible (angle>=1), draw crisp inward pull chevrons along the 5.5b pull ring
                    if(collapsible){
                        int arrows=reduced?6:8;
                        int arrowColor=autoImminent?(pulse>.5?0xFFD27D:0xFFF0B8):0xE5CB8A;
                        double shift=autoImminent?.22*pulse:.10*(.5+.5*Math.sin(clock*.28));
                        for(int i=0;i<arrows;i++){
                            double a=i*Math.PI*2/arrows+clock*.015;
                            Vec3 inward=new Vec3(-Math.cos(a),0,-Math.sin(a));
                            Vec3 tang=new Vec3(-Math.sin(a),0,Math.cos(a));
                            Vec3 tip=circle(at,pullR-.28-shift,a,.11);
                            chevron(g,tip,inward,tang,.34,.34,.095,arrowColor,autoImminent?.96:.90);
                        }
                    }
                    // Decorative low counter-rotating celadon cloud bands & jade leaves strictly near ground (y=0.08..0.42)
                    // and outer perimeter so center & head-height sightline remain 100% open/clear; stripped in reduced!
                    if(!reduced){
                        for(int i=0;i<6;i++){
                            double a=i*(Math.PI*2/6.0)+clock*.045;
                            Vec3 tang=new Vec3(-Math.sin(a),0,Math.cos(a));
                            Vec3 radial=new Vec3(Math.cos(a),0,Math.sin(a));
                            double bandY=.14+.10*(i%2)+.03*Math.sin(clock*.2+i);
                            Vec3 pt=circle(at,r*.92,a,bandY);
                            g.frame(pt,tang,radial,1.35,.32,WIND_HD_FLOW,(int)(clock/2)+i,.60);
                        }
                        for(int i=0;i<4;i++){
                            double a=i*(Math.PI*2/4.0)-clock*.062;
                            Vec3 tang=new Vec3(Math.sin(a),0,-Math.cos(a));
                            Vec3 radial=new Vec3(Math.cos(a),0,Math.sin(a));
                            double bandY=.22+.08*(i%2);
                            Vec3 pt=circle(at,r*.76,a,bandY);
                            g.frame(pt,tang,radial,.95,.24,WIND_HD_FILAMENTS,(int)(clock*.6)+i,.54);
                        }
                        for(int i=0;i<6;i++){
                            double a=i*(Math.PI*2/6.0)+clock*.085+.4;
                            Vec3 tang=new Vec3(-Math.sin(a),0,Math.cos(a));
                            double leafR=burstR+.35+(i%3)*(r-burstR-.55)/3.0;
                            double leafY=.18+.06*(i%3)+.02*Math.sin(clock*.3+i);
                            Vec3 pt=circle(at,leafR,a,leafY);
                            g.frame(pt,tang,UP,.34,.09,i%2==0?WIND_HD_FEATHER:WIND_HD_SHARDS,(int)(clock*.5)+i,.78);
                        }
                    }
                    break;
                }
                if(p.variant()==6&&warning){
                    // Crisp dashed warning circle at target Wind Eye (r=3.5) with subtle inner cross-notch
                    dashedRing(g,at.add(0,.06,0),r,.12,reduced?10:16,.58,0xE5CB8A,0xF6DE9F,.95,clock*.02);
                    for(int i=0;i<4;i++){
                        double a=i*Math.PI*.5;
                        g.line(circle(at,r*.12,a,.07),circle(at,r*.34,a,.07),UP,.08,0xE5CB8A,.88);
                        g.line(circle(at,r*.84,a,.07),circle(at,r*.98,a,.07),UP,.08,0x8BDAC5,.86);
                    }
                    if(!reduced){
                        dashedRing(g,at.add(0,.07,0),r*.26,.055,8,.55,0xCBEFE2,0xE5CB8A,.78,-clock*.03);
                    }
                    break;
                }
                if(p.variant()==6&&!warning){
                    g.frame(at.add(0,.04,0),X,Z,r,r,WIND_HD_RING,(int)(g.progress*4),.90);
                    g.frame(at.add(0,.065,0),X,Z,r*1.07,r*1.07,WIND_HD_RING_FLECKS,(int)(g.progress*4)+2,.78);
                    break;
                }
                g.ring(at,r,p.personal()?.12:.07,warning?0xE5CB8A:(p.personal()?0x7CFFE0:0x8BDAC5),p.personal()?.98:.94);
                if(p.personal()){
                    // Owner-only highlighted Wind Eye: luminous dual ground rings, vertical spire & floating eye sigil.
                    g.ring(at.add(0,.025,0),r*.80,.065,0xFFF6D2,.92);
                    for(int i=0;i<3;i++){
                        double a=i*(Math.PI*2/3.0)+clock*.065;
                        g.bladeArc(at.add(0,.045,0),r*1.05,a,Math.PI*.22,.14,.08,0xFFFBF0,0x4BE3C2);
                        Vec3 base=circle(at,r*.30,a,.08);
                        Vec3 top=circle(at,r*.14,a+.45,1.48);
                        g.line(base,top,UP,.065,i==0?0xFFF6D2:0x86FFE4,.86);
                    }
                    double bob=1.18+.08*Math.sin(clock*.20);
                    g.ring(at.add(0,bob,0),.28,.055,0xFFF6D2,.95);
                    if(!reduced){
                        for(int i=0;i<3;i++){
                            double a=i*(Math.PI*2/3.0)-clock*.08;
                            Vec3 pt=circle(at,r*.94,a,.42+.18*Math.sin(clock*.22+i));
                            feather(g,pt,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.44,.14);
                        }
                    }
                    break;
                }
                if(warning){g.decal(at.add(0,.015,0),r*.75,WIND_COMPASS,0xFFFFFF,.5);break;}
                if(p.variant()==3){ // Enemy mark is above the feet, not an implied large damage field.
                    g.plane(at.add(0,.8,0),s,UP,.3,.4,WIND_COMPASS,0xFFFFFF,.96);
                    rotor(g,at.add(0,.12,0),Math.min(r,.6),clock*.035);
                }else if(p.variant()==4&&p.angle()==360){
                    // Battlefield Wind Eye: hollow ring exposing floor; subtle rotating feather shards (reduced keeps clean ring)
                    g.ring(at.add(0,.02,0),r*.88,.045,0xF1F5EA,.75);
                    if(!reduced){
                        for(int i=0;i<3;i++){
                            double a=i*(Math.PI*2/3.0)+clock*.06;
                            Vec3 pt=circle(at,r*.96,a,.22+.08*Math.sin(clock*.18+i));
                            feather(g,pt,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.38,.12);
                        }
                    }
                }else{
                    int n=reduced?3:4;
                    for(int i=0;i<n;i++){
                        double a=i*Math.PI*2/n+clock*.012;Vec3 point=circle(at,r*.82,a,.55+.12*Math.sin(clock*.15+i));
                        feather(g,point,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.60,.20);
                    }
                    for(int i=0;i<2;i++)g.bladeArc(at.add(0,.22,0),r*.83,clock*.014+i*Math.PI,Math.PI*.25,Math.min(.18,r*.15),.12,0xD6F3E3,0x3A7C69);
                    g.decal(at.add(0,.025,0),Math.min(r*.55,.8),WIND_COMPASS,0xFFFFFF,.85);
                }
            }
            case SHIELD -> {
                for(int i=0;i<(reduced?3:4);i++){
                    double a=i*Math.PI*2/(reduced?3:4)+clock*.05;
                    Vec3 point=circle(at,r,a,.65+.15*Math.sin(a));
                    feather(g,point,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.48,.17);
                }
                rotor(g,at.add(0,.12,0),r,clock*.035);
            }
            case CHARGE -> {
                if(p.variant()==2&&p.angle()==359){
                    warningCorridor(g,at,end,d,s,r,reduced,false,g.progress);
                    break;
                }
                if(p.variant()==6){
                    for(int wing:new int[]{-1,1})for(int i=0;i<3;i++){
                        double t=(clock*.09+i/3.0)%1;
                        Vec3 start=at.subtract(d.scale(.35+t*1.15)).add(s.scale(wing*(.22+t*.86))).add(0,.11+t*.21,0);
                        Vec3 endPoint=start.lerp(at.add(0,.16,0),.48);
                        ribbon(g,start,endPoint,s,.14,WIND_HD_FLOW,(int)clock+i,.97);
                        if(!reduced)ribbon(g,start.add(0,.03,0),endPoint.add(0,.03,0),s,.21,
                                WIND_HD_FILAMENTS,(int)(clock*.66)+i,.83);
                    }
                    break;
                }
                rotor(g,at.add(0,.12,0),.65,age*.12);
                for(int i=0;i<4;i++){
                    Vec3 point=at.lerp(end,(i+.4)/4);
                    g.plane(point.add(0,.035,0),s,d,Math.max(.15,r),.35,WIND_COMPASS,0xFFFFFF,.62);
                }
            }
            case WALL -> {
                // Crisp vertical side pillars + ground wind line marking exact 6x4 boundary; open transparent center!
                for(int sideSign:new int[]{-1,1}){
                    Vec3 pillarMid=at.add(s.scale(sideSign*r)).add(0,1.98,0);
                    g.frame(pillarMid,UP,s,1.94,.16,WIND_HD_FLOW,(int)clock+sideSign,.96);
                    g.frame(pillarMid,UP,d,1.94,.12,WIND_HD_FILAMENTS,(int)(clock*.7)+sideSign,.88);
                }
                ribbon(g,at.subtract(s.scale(r)).add(0,.08,0),at.add(s.scale(r)).add(0,.08,0),d,.14,WIND_HD_FLOW,(int)clock,.94);
                ribbon(g,at.subtract(s.scale(r)).add(0,3.88,0),at.add(s.scale(r)).add(0,3.88,0),d,.10,WIND_HD_FILAMENTS,(int)(clock*.6),.72);
                int n=reduced?2:5;
                for(int i=0;i<n;i++){
                    double t=(clock*.055+i/(double)n)%1;
                    // Keep middle eye-level sightline (y ~ 1.65..2.25) light & translucent while staying within 4.0-block wall height
                    double y=i%2==0?(.32+t*1.02):(2.55+t*1.02);
                    double wave=Math.sin(clock*.24+i)*.10;
                    Vec3 centre=at.add(0,y,0).add(d.scale(wave));
                    g.frame(centre,s.scale(i%2==0?1:-1),UP,r*.92,.32,WIND_HD_WALL,(int)(clock/2)+i,reduced?.42:.58);
                    if(!reduced)
                        g.frame(centre.subtract(d.scale(.05)).add(0,.03,0),s,UP,r*.88,.22,
                                WIND_HD_FILAMENTS,(int)(clock*.73)+i,.62);
                }
            }
            case PILLAR -> {ribbon(g,at,end,s,.35,WIND_HD_FLOW,(int)clock,.96);rotor(g,at.add(0,.12,0),r,clock*.08);}
        }
        return g.result();
    }
}
