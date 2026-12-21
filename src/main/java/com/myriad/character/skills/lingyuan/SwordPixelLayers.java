package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Rich pixel-painted transparent sprites, layered in 3D. No block/cube ornaments. */
final class SwordPixelLayers {
    private final List<Quad> out;private final float fade;private final boolean low;private int count;
    private final long started;private final float age;
    SwordPixelLayers(List<Quad> out,float fade,boolean low,long started,float age){
        this.out=out;this.fade=fade;this.low=low;this.started=started;this.age=age;
    }
    private void plane(Vec3 at,Vec3 right,Vec3 up,double width,double height,int material,double alpha){
        plane(at,right,up,width,height,material,alpha,SwordFlipbook.sample(material,started,age,0));
    }
    private void plane(Vec3 at,Vec3 right,Vec3 up,double width,double height,int material,double alpha,SwordFlipbook.Blend frames){
        double mix=low?0:frames.mix();
        int cost=mix>0?4:2;
        // Reserve room for simultaneous impacts and the terminal seal.
        if(count+cost>(low?32:128)||out.size()+cost>4096||alpha*fade<=0)return;
        Vec3 r=right.normalize().scale(width),u=up.normalize().scale(height);
        Vec3 a=at.subtract(r).subtract(u),b=at.add(r).subtract(u),c=at.add(r).add(u),d=at.subtract(r).add(u);
        double opacity=Math.clamp(alpha*fade,0,1);
        faces(a,b,c,d,material,(float)(opacity*(1-mix)),frames.current());
        if(mix>0)faces(a,b,c,d,material,(float)(opacity*mix),frames.next());
        count+=cost;
    }
    private void faces(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int material,float opacity,SwordFlipbook.Cell cell){
        int tint=switch(material){
            case LINGYUAN_PIXEL_SEAL -> 0xFFF4DD;
            case LINGYUAN_PIXEL_IMPACT -> 0xC6F7FF;
            default -> 0x8CFFFA;
        };
        out.add(new Quad(a,b,c,d,tint,opacity,material,false,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
        out.add(new Quad(d,c,b,a,tint,opacity,material,true,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
    }
    // Separate axial depth and roll give the rings parallax from oblique viewpoints.
    private void orbit(Vec3 at,Vec3 s,Vec3 u,double angle,double radius,int material,double alpha,int offset){
        Vec3 x=s.scale(Math.cos(angle)).add(u.scale(Math.sin(angle)));
        Vec3 y=u.scale(Math.cos(angle)).subtract(s.scale(Math.sin(angle)));
        plane(at,x,y,radius,radius,material,alpha,SwordFlipbook.sample(material,started,age,offset));
    }
    /** Narrow crossed energy ribbon; preserves footprint, not the discarded cuboid. */
    void bar(Vec3 at,Vec3 forward,double length,double width,double depth,int ignored,double alpha){
        Vec3 f=forward.lengthSqr()<1E-8?Z:forward.normalize(),s=side(f),u=s.cross(f).normalize();
        plane(at,f,s,length*.8,Math.max(width,depth)*2.5,LINGYUAN_PIXEL_STREAM,alpha);
        if(!low)plane(at,f,u,length*.8,Math.max(width,depth)*2.1,LINGYUAN_PIXEL_STREAM,alpha*.7,SwordFlipbook.sample(LINGYUAN_PIXEL_STREAM,started,age,3));
    }
    void chip(Vec3 at,double size,int ignored,double alpha){
        plane(at,X,UP,size*2,size*2,LINGYUAN_PIXEL_MOTES,alpha);
        if(!low)plane(at,Z,UP,size*1.6,size*1.6,LINGYUAN_PIXEL_MOTES,alpha*.65,SwordFlipbook.sample(LINGYUAN_PIXEL_MOTES,started,age,4));
    }
    void ring(Vec3 at,double radius,double phase,int ignored){
        // Small accents only. Sustained sword arrays draw a separate open rim.
        orbit(at,X,Z,phase,radius*.53,LINGYUAN_PIXEL_SEAL,.26,0);
        if(!low)orbit(at.add(0,.05,0),X,Z,phase,radius,LINGYUAN_PIXEL_FILAMENT,.54,2);
    }
    void halo(Vec3 at,Vec3 forward,double radius,double phase){
        Vec3 f=forward.lengthSqr()<1E-8?Z:forward.normalize(),s=side(f),u=s.cross(f).normalize();
        orbit(at,s,u,phase,radius,LINGYUAN_PIXEL_FILAMENT,.72,0);
    }
    void crown(Vec3 at,Vec3 forward,double radius,double phase){
        // One pair of aligned crescents replaces the independent satellite rings.
        int blades=low?1:2;
        for(int i=0;i<blades;i++){
            double a=phase+i*Math.PI;
            Vec3 p=circle(at,radius,a,.12);
            crescent(p,forward,.24,.34,a,.68);
        }
    }
    void wake(Vec3 from,Vec3 to,double width,double phase){
        wake(from,to,width,phase,.65);
    }
    void clippedWake(Vec3 from,Vec3 to,double width,double phase){
        wake(from,to,width,phase,.5);
    }
    private void wake(Vec3 from,Vec3 to,double width,double phase,double coverage){
        if(from.distanceToSqr(to)<1E-8)return;
        Vec3 f=direction(from,to),s=side(f),u=s.cross(f).normalize(),center=from.lerp(to,.5);
        double half=from.distanceTo(to)*coverage;
        for(int i=0;i<(low?1:2);i++){
            double a=phase*.25+i*Math.PI/3;Vec3 up=s.scale(Math.cos(a)).add(u.scale(Math.sin(a)));
            plane(center.add(up.scale(i==0?0:width*.25)),f,up,half,width*(i==0?2.05:1.45),LINGYUAN_PIXEL_STREAM,i==0?.9:.45,SwordFlipbook.sample(LINGYUAN_PIXEL_STREAM,started,age,i*3));
        }
    }
    void impact(Vec3 at,Vec3 forward,double radius,double progress){
        Vec3 f=forward.lengthSqr()<1E-8?Z:forward.normalize(),s=side(f),u=s.cross(f).normalize();
        double t=Math.clamp(progress,0,1);
        double bloom=1-Math.pow(1-t,3);
        double size=radius*(.48+.72*bloom);
        plane(at,s,u,size,size,LINGYUAN_PIXEL_IMPACT,.96,SwordFlipbook.impact(progress));
        if(!low){
            // Keep one edge-on wave. The painted burst already contains the scatter.
            orbit(at,s,f,t*.8,radius*(.19+1.04*bloom),LINGYUAN_PIXEL_FILAMENT,.58*(1-t),6);
        }
    }
    void slash(Vec3 at,Vec3 forward,double size,double phase){
        Vec3 f=forward.lengthSqr()<1E-8?Z:forward.normalize();
        crescent(at,f,size,size,phase,.97);
        if(!low){
            crescent(at.add(f.scale(.06)),f,size*.82,size*.82,phase+Math.PI/2,.65);
        }
    }
    /** The texture's convex front is -U (left), and its opening/tips are +U.
     * Map -U to true travel, not the plane normal. Roll only around that axis,
     * so crossing layers never turn the crescent's front sideways or backward. */
    private void crescent(Vec3 at,Vec3 forward,double width,double height,double roll,double alpha){
        Vec3 f=forward.lengthSqr()<1E-8?Z:forward.normalize(),s=side(f),u=s.cross(f).normalize();
        Vec3 across=u.scale(Math.cos(roll)).add(s.scale(Math.sin(roll)));
        plane(at,f.scale(-1),across,width,height,LINGYUAN_PIXEL_SLASH,alpha);
    }
}
