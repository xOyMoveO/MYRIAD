package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.*;
import java.util.*;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Chronometric textured layers in world space, separate from the finite physical needle body. */
public final class KehengVfx {
    public static final int THEME=11,TEAL=0x42D9BD,GOLD=0xF1C76B,WHITE=0xF2F6EA,ECHO=0x8C7CA6;
    public static final int WARNING=300,NATURAL_END=200,INTERRUPTED_END=201,SHIELD_BREAK=202,SHIELD_EXPIRE=203,BASIC=210,
            HOVER_RING=211,GRAZE_FLASH=212,SHATTER_BURST=213,CALIBRATE_BEAM=214,NEEDLE_TIP=215,SHATTER_SPLASH=216;
    private static final RosterProjectileModels MODELS=RosterProjectileModels.load("keheng_projectiles_mesh.json");
    private KehengVfx(){}
    public static boolean persistent(AbilityVfxPayload p){return p.theme()==THEME&&p.instance()>0&&(p.kind()==SEAL||p.kind()==CHARGE);}
    public static boolean replaces(AbilityVfxPayload incoming,AbilityVfxPayload old){
        if(incoming.theme()!=THEME||old.theme()!=THEME||incoming.owner()!=old.owner()||incoming.variant()!=old.variant())return false;
        if(incoming.kind()==BURST&&(incoming.angle()==SHIELD_BREAK||incoming.angle()==SHIELD_EXPIRE))return old.kind()==SHIELD&&old.anchor()==incoming.anchor();
        return incoming.kind()==old.kind()&&incoming.anchor()==old.anchor()&&incoming.instance()==old.instance()
                &&(persistent(incoming)||incoming.kind()==SHIELD||incoming.kind()==SEAL&&incoming.variant()==0);
    }
    public static boolean obsolete(AbilityVfxPayload incoming,AbilityVfxPayload old){return replaces(incoming,old)&&incoming.started()<old.started();}
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload p){
        return p.theme()==THEME&&p.kind()==FLIGHT&&p.from().distanceToSqr(p.to())>1E-8
                ?new AbilityVfxPayload(p.owner(),-1,THEME,p.variant(),TRAIL,p.from(),p.to(),.12f,0,4,p.started(),false):null;
    }
    public static boolean usesProjectileModel(AbilityVfxPayload p){return p.theme()==THEME&&(p.kind()==FLIGHT||p.kind()==BEAM&&p.angle()!=BASIC||p.kind()==CHARGE&&p.angle()==NEEDLE_TIP);}
    public static int modelFaces(boolean low){return MODELS.faces(low?"needle_lod":"needle");}
    public static int modelParts(boolean low){return MODELS.parts(low?"needle_lod":"needle");}
    public static AABB bounds(AbilityVfxPayload p){
        double extent=p.kind()==FLIGHT?1.02*RosterVfxTuning.PROJECTILE_SCALE:p.radius()+.6;
        // Frustum bounds include the full rotating sprite canvas, including its transparent corners.
        // Visible field alpha has its own exact-radius contract and is not enlarged here.
        if(p.kind()==ARC)extent=Math.max(extent,p.radius()*.94*Math.sqrt(2)+.05);
        if(p.kind()==BURST&&(p.angle()==NATURAL_END||p.angle()==INTERRUPTED_END))
            extent=Math.max(extent,p.radius()*(p.angle()==INTERRUPTED_END?1.08:1)*Math.sqrt(2)+.05);
        return new AABB(p.from(),p.to()).inflate(extent).expandTowards(0,p.variant()==7?3:p.variant()==0?1.3:0,0);
    }
    private static double clock(AbilityVfxPayload p,float age){return (double)p.started()+age;}
    private static void stamp(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,double w,double h,int material,double alpha){g.plane(at,right,up,w,h,material,0xFFFFFF,alpha);}
    private static void flat(AbilityMeshBuilder g,Vec3 at,double size,double turn,int material,double alpha){
        var right=new Vec3(Math.cos(turn),0,Math.sin(turn));var across=new Vec3(-Math.sin(turn),0,Math.cos(turn));
        stamp(g,at,right,across,size,size,material,alpha);
    }
    private static void strip(AbilityMeshBuilder g,Vec3 from,Vec3 to,Vec3 normal,double width,int material,double alpha){
        var d=to.subtract(from);if(d.lengthSqr()<1E-10)return;var s=d.cross(normal);if(s.lengthSqr()<1E-10)s=side(d.normalize());s=s.normalize().scale(width*.5);
        if(material==KEHENG_HD_VEIL)g.quad(from.subtract(s),from.add(s),to.add(s),to.subtract(s),0xFFFFFF,alpha,material);
        else g.quad(from.subtract(s),to.subtract(s),to.add(s),from.add(s),0xFFFFFF,alpha,material);
    }
    private static void motes(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,double size,double age,double alpha){
        stamp(g,at.add(right.scale(Math.sin(age*.2)*size*.1)),right,up,size,size,KEHENG_HD_MOTES,alpha);
    }
    /** Four explicit boundary nodes remain readable before any connecting arc appears. */
    private static void boundary(AbilityMeshBuilder g,Vec3 at,double r,double time,boolean warning,double connect){
        if(connect>0)flat(g,at,r/.984,time*.002,KEHENG_HD_RING,(warning?.92:.83)*connect);
        for(int i=0;i<4;i++){
            double angle=i*Math.PI/2;var node=circle(at,r-.065,angle,.035);var tangent=new Vec3(-Math.sin(angle),0,Math.cos(angle));
            stamp(g,node.add(0,warning?.18:.09,0),tangent,UP,warning?.24:.09,warning?.36:.15,KEHENG_HD_SPARK,warning?.98:.62);
            if(warning)g.line(node,node.add(0,.38,0),tangent,.055,GOLD,.96);
            if(!g.reduced)flat(g,node,warning?.18:.105,angle,KEHENG_HD_SPARK,.88);
        }
    }
    private static void slicedArc(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,double r,double begin,double span,double width,double alpha){
        int n=g.reduced?5:8;Vec3 normal=right.cross(up);
        for(int i=0;i<n;i++){
            double a=begin+span*i/n,b=begin+span*(i+.88)/n;
            var x=at.add(right.scale(r*Math.cos(a))).add(up.scale(r*Math.sin(a)));
            var y=at.add(right.scale(r*Math.cos(b))).add(up.scale(r*Math.sin(b)));
            strip(g,x,y,normal,width,KEHENG_HD_VEIL,alpha);
        }
    }
    private static void contact(AbilityMeshBuilder g,AbilityVfxPayload p,Vec3 at,Vec3 d,Vec3 s,Vec3 up){
        double t=g.progress,small=p.angle()==BASIC?.22:.38;
        stamp(g,at,s,up,small*(1+t*.35),small*(1+t*.35),KEHENG_HD_IMPACT,.95*(1-t*.6));
        if(g.age>=.5)stamp(g,at.subtract(d.scale(.015)),s,up,small*1.8,small*1.8,KEHENG_HD_ARC,.62*(1-t));
        if(g.age>=1||!g.reduced)motes(g,at.add(up.scale(t*.12)),s,up,small*2,g.age,.78*(1-t));
    }
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced){
        if(!p.valid()||age<0||age>=p.life())return List.of();
        if(p.kind()==FLIGHT&&age>=1)return List.of();
        var g=new AbilityMeshBuilder(p,age,reduced);var at=p.from();var end=p.to();var d=direction(at,end);var s=side(d);var up=s.cross(d).normalize();
        var models=new ArrayList<Quad>();double r=p.radius(),time=clock(p,age),phase=time*.035;
        switch(p.kind()){
            case FLIGHT -> {
                var head=at.lerp(end,age);MODELS.append(models,reduced?"needle_lod":"needle",head,d,.92*RosterVfxTuning.PROJECTILE_SCALE,KEHENG_PROJECTILE_MODEL,.98f);
                // Small transverse glints cannot run past the confirmed forward endpoint.
                stamp(g,head.subtract(d.scale(.025)),s,up,.08,.08,KEHENG_HD_SPARK,.70);
                if(!reduced)motes(g,head.subtract(d.scale(.23)),s,up,.13,time,.42);
            }
            case TRAIL -> {
                if(at.distanceToSqr(end)<1E-6)break;double alpha=1-g.progress;
                if(p.variant()==2){
                    for(double sign:new double[]{-1,1})strip(g,at.add(s.scale(.035*sign)),end.add(s.scale(.018*sign)),up,.055,KEHENG_HD_STREAM,.72*alpha);
                    if(!reduced)strip(g,at.add(up.scale(.055)),end.add(up.scale(.03)),s,.035,KEHENG_HD_VEIL,.35*alpha);
                    motes(g,at.lerp(end,.35),s,up,.12,time,.45*alpha);break;
                }
                strip(g,at,end,UP,.25,KEHENG_HD_STREAM,.78*alpha);
                strip(g,at.add(0,.18,0),end.add(0,.34,0),s,.20,KEHENG_HD_VEIL,.46*alpha);
                if(!reduced)strip(g,at.add(0,.50,0),end.add(0,.62,0),s,.14,KEHENG_HD_ARC,.32*alpha);
                for(int i=0;i<(reduced?2:3);i++)flat(g,at.lerp(end,(i+.5)/3).add(0,-.25,0),.12,i*.7,KEHENG_HD_SPARK,.80*alpha);
            }
            case SEAL -> {
                if(p.variant()==0){
                    int stacks=Math.clamp((int)p.angle(),1,2);
                    Vec3 dialCenter=at.add(0,.92,0);
                    double dialR=.42;
                    for(int slot=0;slot<stacks;slot++){
                        double startAngle=slot*(Math.PI*2/3.0)+phase*.25;
                        double span=Math.toRadians(96);
                        int segs=reduced?3:5;
                        for(int i=0;i<segs;i++){
                            double a=startAngle+span*i/segs,b=startAngle+span*(i+.84)/segs;
                            var x=dialCenter.add(Math.cos(a)*dialR,0,Math.sin(a)*dialR);
                            var y=dialCenter.add(Math.cos(b)*dialR,0,Math.sin(b)*dialR);
                            strip(g,x,y,UP,.055,KEHENG_HD_VEIL,stacks==2?.92:.78);
                        }
                        double midAngle=startAngle+span*.5;
                        var pip=dialCenter.add(Math.cos(midAngle)*dialR,.06,Math.sin(midAngle)*dialR);
                        var tangent=new Vec3(-Math.sin(midAngle),0,Math.cos(midAngle));
                        stamp(g,pip,tangent,UP,.085,.13,KEHENG_HD_SPARK,stacks==2?.96:.86);
                        g.line(pip.subtract(0,.06,0),pip.add(0,.09,0),tangent,.028,stacks==2?GOLD:TEAL,.92);
                    }
                    if(stacks==2&&!reduced)motes(g,dialCenter.add(0,.08,0),X,Z,.50,time,.38);
                    break;
                }
                if(p.angle()>=WARNING){
                    double elapsed=p.angle()-WARNING+age,connect=Math.clamp((elapsed-1.5)/4.0,0,1);
                    boundary(g,at,r,0,true,connect);
                    if(connect>0)flat(g,at.add(0,.02,0),r*.86,-phase*.3,KEHENG_HD_ARC,.58*connect);
                    break;
                }
                if(p.variant()==3){
                    flat(g,at,r/.984,0,KEHENG_HD_RING,.62);
                    double remaining=Math.clamp(1.0-(p.angle()+age)/30.0,0.0,1.0);
                    int totalTicks=reduced?6:8;
                    int litTicks=Math.max(1,(int)Math.ceil(totalTicks*remaining));
                    for(int i=0;i<litTicks;i++){
                        double a=i*Math.PI*2/totalTicks;
                        var inner=circle(at,r-.24,a,.04);
                        var outer=circle(at,r-.05,a,.04);
                        g.line(inner,outer,UP,.032,GOLD,.86);
                        var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                        stamp(g,outer.add(0,.05,0),tangent,UP,.07,.11,KEHENG_HD_SPARK,.72);
                    }
                    flat(g,at.add(0,.02,0),r*.74,phase*.55,KEHENG_HD_ARC,.32);
                    if(!reduced)motes(g,at.add(0,.03,0),X,Z,r*.58,time,.32);
                    break;
                }
                boundary(g,at,r,0,false,1);double deploy=Math.clamp((p.angle()+age+1)/6,0,1);
                if(p.variant()==6){
                    for(int k=0;k<(reduced?3:4);k++){
                        double yaw=k*Math.PI/(reduced?3:4);slicedArc(g,at,new Vec3(Math.cos(yaw),0,Math.sin(yaw)),UP,r,0,deploy*Math.PI,.14,.50);
                    }
                    if(!reduced)for(int i=0;i<2;i++){
                        double a=phase+i*Math.PI;var x=circle(at,r*.34,a,.8+i*.45);
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.18,.50,KEHENG_HD_VEIL,.28);
                    }
                    motes(g,at.add(0,.4,0),X,Z,r*.62,time,.38);
                }else if(p.variant()==5){
                    for(int i=0;i<2;i++){
                        var tilt=new Vec3(0,Math.cos(i==0?.32:-.28),Math.sin(i==0?.32:-.28));
                        stamp(g,at.add(0,.14,0),X,tilt,r*.88,r*.88,KEHENG_HD_ARC,.47);
                        slicedArc(g,at.add(0,.12,0),X,tilt,r*.84,phase+i*Math.PI,.9,.11,.30);
                    }
                    if(!reduced)motes(g,at.add(0,.25,0),X,Z,r*.52,time,.36);
                }else{
                    for(int layer=0;layer<(reduced?2:3);layer++){
                        double turn=phase*(layer%2==0?1:-1)+layer*2.1;
                        flat(g,at.add(0,.28+layer*.44,0),r*(.55+layer*.10),turn,KEHENG_HD_ARC,.44-layer*.04);
                    }
                    motes(g,at.add(0,.14,0),X,Z,r*.66,time,.42);
                }
            }
            case SHIELD -> {
                for(int i=0;i<3;i++){
                    double a=i*Math.PI*2/3+phase;var radial=new Vec3(Math.cos(a),0,Math.sin(a));var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                    var center=at.add(radial.scale(.62)).add(0,.85+i*.06,0);
                    stamp(g,center,tangent,UP,.28,.35,KEHENG_HD_SHIELD,.68);
                    stamp(g,center.add(tangent.scale(.20)),tangent,UP,.06,.11,KEHENG_HD_SPARK,.88);
                    if(!reduced)motes(g,center,tangent,UP,.32,time,.25);
                }
            }
            case CHARGE -> {
                if(p.angle()==NEEDLE_TIP){
                    double focus=Math.clamp(.55+g.progress*.45,0,1);
                    MODELS.append(models,"needle_lod",end,d,.58*RosterVfxTuning.PROJECTILE_SCALE,KEHENG_PROJECTILE_MODEL,(float)(.85*focus));
                    strip(g,at,end,up,.07*focus,KEHENG_HD_STREAM,.92);
                    stamp(g,end,s,up,.22*focus,.22*focus,KEHENG_HD_SPARK,.98);
                    stamp(g,at.lerp(end,.35),s,up,.28*(1.15-focus*.35),.28*(1.15-focus*.35),KEHENG_HD_ARC,.82);
                    if(!reduced)motes(g,at.lerp(end,.70),s,up,.24,time,.60);
                    break;
                }
                double length=at.distanceTo(end);
                for(double sign:new double[]{-1,1}){
                    var offset=s.scale(r*sign);
                    g.line(at.add(offset),end.add(offset),UP,.032,GOLD,.84);
                    strip(g,at.add(offset).add(0,.04,0),end.add(offset).add(0,.04,0),UP,.10,KEHENG_HD_STREAM,.56);
                    g.line(at.add(offset).add(0,2.82,0),end.add(offset).add(0,2.82,0),UP,.022,TEAL,.48);
                    g.line(end.add(offset),end.add(offset).add(0,2.82,0),d,.028,GOLD,.72);
                    if(!reduced)g.line(at.add(offset),at.add(offset).add(0,2.82,0),d,.024,TEAL,.44);
                }
                g.line(end.subtract(s.scale(r)),end.add(s.scale(r)),UP,.036,GOLD,.86);
                g.line(end.subtract(s.scale(r)).add(0,2.82,0),end.add(s.scale(r)).add(0,2.82,0),UP,.026,GOLD,.62);
                for(int i=0;i<(reduced?4:7);i++){
                    double t=(i+1-(time*.15)%1)/(reduced?5:8);var x=at.add(d.scale(length*t));
                    stamp(g,x,s,UP,.11,.07,KEHENG_HD_SPARK,.85);
                }
                if(!reduced)strip(g,at.add(0,1.25,0),end.add(0,1.25,0),up,.10,KEHENG_HD_VEIL,.18);
            }
            case BEAM -> {
                if(p.angle()==BASIC){
                    strip(g,at,end,up,.055,KEHENG_HD_STREAM,.82);
                    stamp(g,at.lerp(end,.72),s,up,.09,.09,KEHENG_HD_SPARK,.65);
                    if(!reduced)motes(g,at.lerp(end,.3),s,up,.13,time,.40);break;
                }
                double t=g.progress,brightness=t<.2?1:Math.pow(1-t,1.5);
                MODELS.append(models,reduced?"needle_lod":"needle",end,d,at.distanceTo(end),.72,KEHENG_PROJECTILE_MODEL,(float)brightness);
                strip(g,at,end,up,.16,KEHENG_HD_STREAM,.76*brightness);
                for(double sign:new double[]{-1,1})
                    strip(g,at.add(s.scale(.12*sign)),end.add(s.scale(.12*sign)),s,.12,KEHENG_HD_VEIL,.42*brightness);
                stamp(g,end.subtract(d.scale(.025)),s,up,.25,.25,KEHENG_HD_IMPACT,.85*brightness);
                if(age>=.75)motes(g,end.subtract(d.scale(.08)),s,up,.34,time,.62*brightness);
            }
            case ARC -> {
                double t=g.progress;
                if(p.angle()==HOVER_RING){
                    int rings=reduced?2:3;
                    for(int i=0;i<rings;i++){
                        double back=i*.24;
                        double ringSize=r*(.78-i*.16);
                        var cPos=at.subtract(d.scale(back));
                        stamp(g,cPos,s,up,ringSize,ringSize,i==0?KEHENG_HD_ARC:KEHENG_HD_RING,(.86-i*.16)*(1-t*.35));
                    }
                    strip(g,at.subtract(d.scale(.56)),at.add(d.scale(.10)),up,.06,KEHENG_HD_STREAM,.78*(1-t*.30));
                    if(!reduced)strip(g,at.subtract(d.scale(.56)),at.add(d.scale(.10)),s,.045,KEHENG_HD_VEIL,.46*(1-t*.30));
                    stamp(g,at.add(d.scale(.08)),s,up,.12,.12,KEHENG_HD_SPARK,.90*(1-t*.30));
                    break;
                }
                if(p.angle()==SHATTER_SPLASH){
                    flat(g,at,r*.94*(.45+t*.55),t*Math.PI*.45,KEHENG_HD_ARC,.82*(1-t));
                    flat(g,at.add(0,.03,0),r*.92,-t*Math.PI*.25,KEHENG_HD_RING,.68*(1-t));
                    for(int i=0;i<(reduced?4:8);i++){
                        double a=i*Math.PI*2/(reduced?4:8)+t*.3;
                        var x=circle(at,r*.88*(.55+t*.45),a,.16*(1-t));
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.09,.15,KEHENG_HD_SPARK,.88*(1-t));
                    }
                    if(!reduced)motes(g,at.add(0,.12,0),X,Z,r*.78,time,.48*(1-t));
                    break;
                }
                if(p.angle()==CALIBRATE_BEAM){
                    stamp(g,at,s,up,r*.95,r*.95,KEHENG_HD_ARC,.88*(1-t));
                    stamp(g,at,s,up,r*.55,r*.55,KEHENG_HD_SPARK,.92*(1-t));
                    if(!reduced)motes(g,at,s,up,r*.95,time,.55*(1-t));break;
                }
                flat(g,at,r*.94,t*Math.PI*.35,KEHENG_HD_ARC,.66*(1-t));
                for(int i=0;i<(reduced?3:6);i++){
                    double a=t*Math.PI*2+i*Math.PI*2/(reduced?3:6);var x=circle(at,r*.88,a,.35+t*.35);
                    stamp(g,x,side(x.subtract(at).normalize()),UP,.075,.14,KEHENG_HD_SPARK,.9*(1-t));
                }
                if(!reduced)motes(g,at.add(0,.15,0),X,Z,r*.68,time,.40*(1-t));
            }
            case BURST -> {
                if(p.angle()==SHIELD_EXPIRE)break;
                double t=g.progress;
                if(p.angle()==SHIELD_BREAK){
                    for(int i=0;i<3;i++){
                        double a=i*Math.PI*2/3;var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));var center=circle(at,.62,a,.85).add(tangent.scale(t*.38));
                        stamp(g,center,tangent,UP,.23*(1-t*.4),.30,KEHENG_HD_SHIELD,.68*(1-t));
                        motes(g,center,tangent,UP,.34,time,.72*(1-t));
                    }break;
                }
                if(p.angle()==GRAZE_FLASH){
                    strip(g,at.subtract(d.scale(.32)),at.add(d.scale(.32)),up,.08,KEHENG_HD_STREAM,.92*(1-t));
                    stamp(g,at.add(s.scale(.14*(1+t*.4))),s,up,.24,.24,KEHENG_HD_SPARK,.96*(1-t));
                    stamp(g,at,s,up,.36*(1+t*.35),.36*(1+t*.35),KEHENG_HD_ARC,.76*(1-t));
                    if(!reduced)motes(g,at,s,up,.46,time,.58*(1-t));break;
                }
                if(p.angle()==SHATTER_BURST){
                    stamp(g,at,s,up,.48*(1+t*.4),.48*(1+t*.4),KEHENG_HD_IMPACT,.95*(1-t*.5));
                    stamp(g,at,s,up,.68*(1+t*.3),.68*(1+t*.3),KEHENG_HD_ARC,.75*(1-t));
                    for(int i=0;i<(reduced?3:6);i++){
                        double a=i*Math.PI*2/(reduced?3:6)+t*.4;var x=circle(at,.45*(.4+t*.6),a,.1*(1-t));
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.08,.14,KEHENG_HD_SPARK,.90*(1-t));
                    }
                    if(!reduced)motes(g,at,s,up,.72,time,.78*(1-t));break;
                }
                if(p.angle()==NATURAL_END||p.angle()==INTERRUPTED_END){
                    boolean natural=p.angle()==NATURAL_END;if(p.variant()==7)break;
                    double size=r*(natural?Math.max(.04,1-t*1.6):1+.08*t);
                    flat(g,at,size,phase,KEHENG_HD_ARC,.60*(1-t));
                    if(p.variant()==6)for(int i=0;i<(reduced?3:5);i++){
                        double a=i*Math.PI*2/(reduced?3:5);var x=circle(at,r*Math.sqrt(Math.max(0,1-(1-t)*(1-t))),a,r*(1-t));
                        stamp(g,x,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.12,.24,KEHENG_HD_VEIL,.48*(1-t));
                    }
                    if(natural&&p.variant()==5&&t>.5)stamp(g,at.add(0,.32,0),X,UP,.055,.25,KEHENG_HD_STREAM,.8*(1-t));
                    motes(g,at.add(0,.12,0),X,Z,Math.max(.2,size*.8),time,.75*(1-t));break;
                }
                if(p.variant()==0&&p.angle()==3){
                    stamp(g,at,s,up,.32,.32,KEHENG_HD_IMPACT,.95*(1-t));
                    if(age>=.5)stamp(g,at,s,up,.44,.44,KEHENG_HD_ARC,.64*(1-t));
                    for(int i=0;i<3;i++){
                        double a=i*Math.PI*2/3.0+t*.35;
                        var x=circle(at,.34*(.6+t*.5),a,0);
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.09,.14,KEHENG_HD_SPARK,.94*(1-t));
                    }
                    motes(g,at.add(up.scale(t*.1)),s,up,.46,time,.82*(1-t));break;
                }
                contact(g,p,at,d,s,up);
            }
        }
        models.addAll(g.result());return RosterVfxTuning.brighten(models);
    }
}
