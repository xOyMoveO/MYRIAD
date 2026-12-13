package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.platform.HandRenderContext;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** All attachment positions come from the same item transform used to draw the current blade. */
public final class MeleeBladeLight {
    public static final AttackTrailMesh.Style SILVER = new AttackTrailMesh.Style(
            LINGYUAN_PIXEL_STREAM,LINGYUAN_PIXEL_SLASH,0xAAA3EC,0xDDF6FF,.60f,.009);
    public static final AttackTrailMesh.Style COPPER = new AttackTrailMesh.Style(
            WAR_HD_RIBBON,WAR_HD_EDGE,0x982D29,0xFFD794,.70f,.015);
    public static final AttackTrailMesh.Style MOON = new AttackTrailMesh.Style(
            SHUO_STREAM,SHUO_SLASH,0x829CC8,0xF0FAFF,.66f,.012);
    private static final AttackTrailMesh.Cell CELL = new AttackTrailMesh.Cell(.005f,.245f,.005f,.995f);
    private MeleeBladeLight() {}

    public static List<Quad> swept(double now,double start,double from,double end,AttackTrailMesh.Style style,
                            Vector3f root,Vector3f tip,DoubleFunction<Matrix4f> weapon) {
        if (!Double.isFinite(start) || now<=start+from || now>=start+end+AttackTrailMesh.LIFE) return List.of();
        double duration=end+AttackTrailMesh.LIFE;
        var slices=AttackTrailMesh.samples(now,start,duration,from/duration,end/duration,
                tick->AttackTrailMesh.slice(weapon.apply(tick),root,tip,tick));
        return AttackTrailMesh.build(slices,now,style,CELL,CELL);
    }

    public static void needle(HandRenderContext event,Vector3f tip,int side,double age) {
        var at=new Vec3(tip.x,tip.y,tip.z);
        var quads=new ArrayList<Quad>();
        line(quads,at,at.add(.033*side,-.011,.19),.005,0xE4F8FF,Math.min(1,(age-.35)*3)*(2.4-age)/2.05);
        AttackTrailRenderer.submit(event,quads);
    }

    public static void hammer(HandRenderContext event, Vector3f head, int side, double age, int surface, boolean smash) {
        var origin = new Vec3(head.x,head.y,head.z);
        var quads = new ArrayList<Quad>();
        boolean shield = surface==com.myriad.character.skills.rivet.RivetVfx.ARMOR;
        boolean stone = surface==com.myriad.character.skills.rivet.RivetVfx.TOWER;
        double r = .04 + age*.055;
        for (int i=0;i<12;i++) {
            double a = i*Math.PI/6;
            var ray = new Vec3(Math.cos(a),Math.sin(a),0);
            var next = new Vec3(Math.cos(a+Math.PI/6),Math.sin(a+Math.PI/6),0);
            if (shield || age>1.4) line(quads,origin.add(ray.scale(r)),origin.add(next.scale(r)),
                    .006,shield?0x70D8E0:0xFFF4D6,(4-age)*.17);
            if (age<2 && i%2==0) {
                var chip = origin.add(ray.scale(r)).add(0,stone?-.025*age*age:0,0);
                line(quads,chip,chip.add(ray.scale(.035)),stone?.016:.008,stone?0x9CAFB5:0xFFF4D6,1-age/2);
            }
        }
        AttackTrailRenderer.submit(event,quads);
        if (smash && age<1.5) sparks(event,head,side,age);
    }

    public static void sparks(HandRenderContext event,Vector3f head,int side,double age) {
        var origin=new Vec3(head.x,head.y,head.z);
        var quads=new ArrayList<Quad>();
        for (int i=0;i<4;i++) {
            double angle=.38+i*1.72;
            var ray=new Vec3(side*Math.cos(angle),Math.sin(angle),-.25).scale(.038);
            line(quads,origin.add(ray.scale(age)),origin.add(ray.scale(age+1.4)),.007,
                    i%2==0?0xFFBD64:0xFFF1C3,1-age/2.5);
        }
        AttackTrailRenderer.submit(event,quads);
    }

    private static void line(List<Quad> out,Vec3 a,Vec3 b,double width,int color,double alpha) {
        var side=b.subtract(a).cross(new Vec3(0,0,1)).normalize().scale(width);
        var q=new Quad(a.subtract(side),b.subtract(side),b.add(side),a.add(side),
                color,(float)alpha,0,false,.45f,.55f,.45f,.55f);
        out.add(q);
        out.add(new Quad(q.d(),q.c(),q.b(),q.a(),color,(float)alpha,0,true,.45f,.55f,.45f,.55f));
    }
}
