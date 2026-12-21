package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.AttackTrailMesh;
import com.myriad.client.firstperson.blade.TianxingSwordPrototype;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.tianxing.ThunderFlipbook;
import java.util.List;
import org.joml.Vector3f;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Staggered electric filaments along the actual sword sweep. */
public final class ThunderBasicTrail {
    private static final AttackTrailMesh.Style STYLE=new AttackTrailMesh.Style(THUNDER_PIXEL_SEAL,THUNDER_PIXEL_BOLT,0x68CFFF,0xB5F5FF,.82f,.018);
    private ThunderBasicTrail(){}
    static List<Quad> prototype(TianxingSwordPrototype motion, double now, boolean left) {
        double length = motion.sweepEnd() - motion.sweepStart();
        if (!motion.active(now) || length <= 0 || now <= motion.sweepStart()) return List.of();
        var samples = AttackTrailMesh.samples(now, motion.sweepStart(), length + AttackTrailMesh.LIFE,
                0, length / (length + AttackTrailMesh.LIFE), t ->
                        AttackTrailMesh.slice(motion.sword(t, left),
                                new Vector3f(0, .40f, 0), new Vector3f(0, 1.40625f, 0), t));
        return paint(samples, now);
    }

    public static List<Quad> mesh(ThunderSwordMotion motion,double now,boolean left){
        return mesh(motion,now,left,0);
    }
    public static List<Quad> mesh(ThunderSwordMotion motion,double now,boolean left,float equip){
        if(motion.progress(now)<0)return List.of();
        var samples=AttackTrailMesh.samples(now,motion.started(),motion.duration(),
                (motion.tickAt(.22)-motion.started())/motion.duration(),
                (motion.tickAt(.62)-motion.started())/motion.duration(),t->{
            var f=motion.frame(t);var m=ThunderSwordRig.wrist(f.pose(),equip,left).mul(ThunderSwordRig.blade(f,left));
            return AttackTrailMesh.slice(m,new Vector3f(0,.40f,0),new Vector3f(0,1.40625f,0),t);
        });
        return paint(samples, now);
    }

    private static List<Quad> paint(List<AttackTrailMesh.Slice> samples, double now) {
        if (samples.isEmpty()) return List.of();
        var a=ThunderFlipbook.loop(0,now,0,true);var b=ThunderFlipbook.loop(0,now,3,false);
        var arcs = new java.util.ArrayList<AttackTrailMesh.Slice>();
        for (int i = 0; i < samples.size(); i++) {
            var sample = samples.get(i);
            // Shift only the inner edge. The bright leading edge stays locked to the sword tip.
            double inset = i % 3 == 0 ? .44 : i % 3 == 1 ? .78 : .63;
            arcs.add(new AttackTrailMesh.Slice(sample.inner().lerp(sample.outer(), inset), sample.outer(), sample.tick()));
        }
        return AttackTrailMesh.build(arcs,now,STYLE,new AttackTrailMesh.Cell(a.u0(),a.u1(),a.v0(),a.v1()),new AttackTrailMesh.Cell(b.u0(),b.u1(),b.v0(),b.v1()));
    }
}
