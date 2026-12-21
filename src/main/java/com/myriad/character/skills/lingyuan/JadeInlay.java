package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.AbilityMeshBuilder;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityMeshBuilder.*;

/** The array's cut jade, open linework and moving white edge in any local plane. */
final class JadeInlay {
    static final int JADE=0x4DDED3, ICE=0xE2FCFF;
    private JadeInlay(){}

    static void diamond(AbilityMeshBuilder b,Vec3 center,Vec3 radial,Vec3 tangent,double width,double alpha){
        Vec3 left=center.subtract(tangent),right=center.add(tangent);
        Vec3 normal=radial.cross(tangent);
        for(int sign=-1;sign<=1;sign+=2){
            Vec3 tip=center.add(radial.scale(sign));
            b.line(tip,left,normal,width,JADE,alpha);
            b.line(tip,right,normal,width,JADE,alpha);
        }
    }

    static void gem(AbilityMeshBuilder b,Vec3 center,Vec3 axis,Vec3 across,double size,double alpha){
        Vec3 x=axis.scale(size),y=across.scale(size*.52);
        if(!b.reduced)diamond(b,center,x,y,size*.105,alpha);
        double k=b.reduced?1:.55;
        b.quad(center.add(x.scale(k)),center.add(y.scale(k)),center.subtract(x.scale(k)),
                center.subtract(y.scale(k)),ICE,alpha,0);
    }

    /** Two ribbons form a single moving highlight, tapering away from its head. */
    static void stroke(AbilityMeshBuilder b,Vec3 start,Vec3 end,Vec3 across,double width,double alpha){
        if(start.distanceToSqr(end)<1e-7)return;
        Vec3 core=end.lerp(start,.18);
        Vec3 w=across.scale(width);
        if(!b.reduced)b.quad(start,core.add(w),end,core.subtract(w),JADE,.44*alpha,0);
        b.quad(start,core.add(w.scale(.31)),end,core.subtract(w.scale(.31)),ICE,alpha,0);
    }

    static void gate(AbilityMeshBuilder b,Vec3 at,Vec3 forward,double radius,double phase){
        Vec3 x=side(forward),y=x.cross(forward).normalize();
        int steps=b.reduced?4:8;
        for(int i=0;i<4;i++){
            double a=i*Math.PI/2+phase*.2;
            Vec3 radial=x.scale(Math.cos(a)).add(y.scale(Math.sin(a)));
            Vec3 tangent=y.scale(Math.cos(a)).subtract(x.scale(Math.sin(a)));
            gem(b,at.add(radial.scale(radius*.91)),radial,tangent,radius*.18,.95);
            for(int j=0;j<steps;j++){
                double z=a+.12+(Math.PI/2-.24)*j/steps;
                double next=z+(Math.PI/2-.24)/steps;
                Vec3 u=x.scale(Math.cos(z)).add(y.scale(Math.sin(z)));
                Vec3 v=x.scale(Math.cos(next)).add(y.scale(Math.sin(next)));
                double light=Math.pow(.5+.5*Math.cos(2*z-phase*2),5);
                double inner=radius*(.97-.04*light);
                b.quad(at.add(u.scale(inner)),at.add(v.scale(inner)),at.add(v.scale(radius)),
                        at.add(u.scale(radius)),light>.6?ICE:JADE,.65+.32*light,0);
            }
        }
    }
}
