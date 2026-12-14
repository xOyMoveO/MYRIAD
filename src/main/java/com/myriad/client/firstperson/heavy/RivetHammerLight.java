package com.myriad.client.firstperson.heavy;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.platform.HandRenderContext;
import java.util.ArrayList;
import org.joml.Vector3f;
import net.minecraft.world.phys.Vec3;

/** Rivet impact-hammer impact sparks and shock rings in first person. */
public final class RivetHammerLight {
    private RivetHammerLight() {}

    public static void render(HandRenderContext event, Vector3f head, int side, double age, int surface, boolean smash) {
        var origin = new Vec3(head.x,head.y,head.z);
        var quads = new ArrayList<Quad>();
        boolean shield = surface==RivetVfx.ARMOR;
        boolean stone = surface==RivetVfx.TOWER;
        double r = .04 + age*.055;
        for (int i=0;i<12;i++) {
            double a = i*Math.PI/6;
            var ray = new Vec3(Math.cos(a),Math.sin(a),0);
            var next = new Vec3(Math.cos(a+Math.PI/6),Math.sin(a+Math.PI/6),0);
            if (shield || age>1.4) MeleeBladeLight.line(quads,origin.add(ray.scale(r)),origin.add(next.scale(r)),
                    .006,shield?0x70D8E0:0xFFF4D6,(4-age)*.17);
            if (age<2 && i%2==0) {
                var chip = origin.add(ray.scale(r)).add(0,stone?-.025*age*age:0,0);
                MeleeBladeLight.line(quads,chip,chip.add(ray.scale(.035)),stone?.016:.008,stone?0x9CAFB5:0xFFF4D6,1-age/2);
            }
        }
        AttackTrailRenderer.submit(event,quads);
        if (smash && age<1.5) sparks(event,head,side,age);
    }

    private static void sparks(HandRenderContext event,Vector3f head,int side,double age) {
        var origin=new Vec3(head.x,head.y,head.z);
        var quads=new ArrayList<Quad>();
        for (int i=0;i<4;i++) {
            double angle=.38+i*1.72;
            var ray=new Vec3(side*Math.cos(angle),Math.sin(angle),-.25).scale(.038);
            MeleeBladeLight.line(quads,origin.add(ray.scale(age)),origin.add(ray.scale(age+1.4)),.007,
                    i%2==0?0xFFBD64:0xFFF1C3,1-age/2.5);
        }
        AttackTrailRenderer.submit(event,quads);
    }
}
