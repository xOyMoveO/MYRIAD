package com.myriad.character.skills.fenjue.vfx;

import com.myriad.character.skills.fenjue.FlameSlashAim;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.*;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Painted fire mapped onto the reference's upper 120-degree circle arc, not a stretched ellipse. */
public final class FlameCrossSlashVfx {
    public static final double SWEEP_DEGREES=120,RADIUS=1.05,CUT_ANGLE=25,LIFT=-.12,CHORD_CENTER=.25;
    public static final double SOURCE_TOP=184.0/512,SOURCE_BOTTOM=408.0/512;
    /** Common source contour across all phases; do not rescale/recenter each animation frame. */
    public static double sourceEdge(double t){return 260+116*Math.sqrt(Math.max(0,1-Math.pow(2*t-1,2)));}
    /** Canonical plane: X along the slash, Y convex/forward. Upper circle from 0 to 120 degrees. */
    public static Vec3 localPoint(double t,double u,double radius){
        double angle=Math.toRadians(SWEEP_DEGREES*t);
        double rho=radius*(RADIUS+(u*512-sourceEdge(t))*.0021);
        return new Vec3(rho*Math.cos(angle),rho*Math.sin(angle),0);
    }
    public static Vec3 diagonal(AbilityVfxPayload p,int cut){
        var b=FlameSlashAim.basis(p.to().subtract(p.from()),p.angle());double a=Math.toRadians(CUT_ANGLE);
        return b.side().scale(Math.cos(a)).add(b.up().scale((cut==0?1:-1)*Math.sin(a)));
    }
    /** Eye packet is not a foot position. Recenter the asymmetric 0..120-degree chord for BOTH cuts. */
    public static Vec3 center(AbilityVfxPayload p,int cut,double age){
        var b=FlameSlashAim.basis(p.to().subtract(p.from()),p.angle());var d=diagonal(p,cut);double r=Math.max(.08,p.radius());
        return p.from().add(b.forward().scale(r*(.65+.12*smooth(age/p.life())))).add(b.up().scale(LIFT))
            .subtract(d.scale(r*RADIUS*CHORD_CENTER)).add(b.forward().cross(d).scale(.025));
    }
    private FlameCrossSlashVfx(){}
    public static boolean owns(AbilityVfxPayload p){return p.valid()&&p.theme()==2&&p.variant()==2&&p.kind()==ARC;}
    public record Window(double head,double tail,double opacity){}
    public static Window window(double age,int cut,int life){
        double t=age*14.0/life-cut*3.6;
        if(t<=0||t>=10)return new Window(0,0,0);
        return new Window(smooth(t/3.2),smooth((t-5.5)/4.5),smooth(t/.5)*(1-smooth((t-7)/3)));
    }
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean low){
        if(!owns(p)||!Float.isFinite(age)||age<0||age>=p.life())return List.of();
        var basis=FlameSlashAim.basis(p.to().subtract(p.from()),p.angle());var f=basis.forward();
        double r=Math.max(.08,p.radius());var out=new ArrayList<Quad>();
        for(int cut=0;cut<2;cut++){
            var w=window(age,cut,p.life());if(w.opacity()<=0||w.head()<=w.tail())continue;
            var diagonal=diagonal(p,cut);
            // The arc plane is still spanned by the slash diagonal and forward: no broad lateral XY face.
            var center=center(p,cut,age);
            double phase=age*14.0/p.life()-cut*3.6;
            int cell=(int)Math.clamp(phase<3.2?phase/3.2*4:phase<5.5?4:5+(phase-5.5)/4.5*3,0,7);
            {
                double a=w.tail(),b=w.head();
                float opacity=(float)w.opacity();
                // A single sharp front trails into cooler fragments instead of stacking the same crescent twice.
                imageArc(out,center,f,diagonal,r,a,b,cut,0xFFFFFF,opacity,CrispFlameSlashFrames.cell(cell),low?9:18);
                if(!low)embers(out,center,f,diagonal,r,w,cut,phase);
            }
        }
        return List.copyOf(out);
    }
    /** Seen down its own plane the painted arc collapses to a hairline. Add a short
     * tapered edge on the exact sweeping contour, leaving the original side view intact. */
    public static List<Quad> forView(AbilityVfxPayload p, float age, boolean low, Vec3 camera) {
        var base = build(p, age, low);
        if (base.isEmpty()) return base;
        var out = new ArrayList<>(base);
        Vec3 f = p.to().subtract(p.from()).normalize();
        for (int cut = 0; cut < 2; cut++) {
            var w = window(age, cut, p.life());
            if (w.head() <= w.tail()) continue;
            Vec3 d = diagonal(p, cut), normal = f.cross(d).normalize();
            Vec3 center = center(p, cut, age);
            Vec3 toCam = camera.subtract(center);
            double dist = toCam.length();
            double grazing = dist < 1e-4 ? 0 : Math.abs(toCam.dot(normal)) / dist;
            double weight = 1 - Math.clamp(grazing / .52, 0, 1);
            if (!low) {
                // Peel sparks away from the leading edge in the actual cut plane, even when viewed head-on.
                for (int i=0;i<9;i++) {
                    double behind=.055+i*.068;
                    double sweep=w.head()-behind;
                    if(sweep<=w.tail())continue;
                    double u=cut==0?sweep:1-sweep;
                    double drift=behind*(.36+.22*(i%3));
                    Vec3 rim=world(center,f,d,localPoint(u,sourceEdge(u)/512,p.radius()));
                    Vec3 head=rim.add(normal.scale(drift*(i%2==0?1:-1))).subtract(f.scale(.3*behind));
                    Vec3 tail=head.add(d.scale((cut==0?1:-1)*(.08+.04*(i%3))));
                    FlameMajorVfx.spark(out,head,tail,normal.scale(.026),w.opacity()*(1-behind),i%3!=1);
                }
            }
            if (weight < .04) continue;
            double start = cut == 0 ? w.tail() : 1 - w.head();
            double end = cut == 0 ? w.head() : 1 - w.tail();
            var cell = FlameFlipbook.loop(p.started(), age, cut * 3);
            int segments = low ? 5 : 8;
            Vec3 prevA = null, prevB = null;
            for (int i = 0; i <= segments && out.size() <= 190; i++) {
                double t = start + (end - start) * i / segments;
                Vec3 at = world(center, f, d, localPoint(t, sourceEdge(t) / 512, p.radius()));
                double along = i/(double)segments;
                double taper = Math.sin(Math.PI*along);
                double curl = .08*Math.sin(13*along-age*.9+cut);
                // Keep the leading edge anchored. Let the cooling wake curl behind it.
                Vec3 a = at.subtract(normal.scale(.026 + taper*(.49+curl)));
                Vec3 b = at.add(normal.scale(.026 + taper*(.33-curl)));
                if (i > 0) {
                    float alpha = (float)(weight * w.opacity() * (.65+.33*(cut==0?along:1-along)));
                    float u0 = cell.u0() + (cell.u1() - cell.u0()) * (i - 1) / segments;
                    float u1 = cell.u0() + (cell.u1() - cell.u0()) * i / segments;
                    out.add(new Quad(prevA, a, b, prevB, 0xffe7a6, alpha, FENJUE_PIXEL_STREAM, false, u0, u1, cell.v0(), cell.v1()));
                    out.add(new Quad(prevB, b, a, prevA, 0xffe7a6, alpha, FENJUE_PIXEL_STREAM, true, u0, u1, cell.v0(), cell.v1()));
                }
                prevA = a;
                prevB = b;
            }
        }
        return out;
    }

    /** Brighter painted fire and warm inner image, preserving world sky light; other recipes are unchanged. */
    public static int sceneLight(int packed,int tint){
        int block=(packed>>4)&15,sky=(packed>>20)&15;
        return (Math.max(block,tint==0xFFFFFF?10:14)<<4)|(sky<<20);
    }
    private static double smooth(double t){t=Math.clamp(t,0,1);return t*t*(3-2*t);}
    private static void imageArc(List<Quad> out,Vec3 center,Vec3 forward,Vec3 diagonal,double radius,double start,double end,int cut,int tint,float alpha,FlameFlipbook.Cell cell,int segments){
        if(alpha<=0)return;
        double top=cut==0?start:1-end,bottom=cut==0?end:1-start;
        for(int i=0;i<segments;i++){
            double a=Math.max(top,i/(double)segments),b=Math.min(bottom,(i+1.0)/segments);if(b-a<1E-9)continue;
            var p0=world(center,forward,diagonal,localPoint(b,0,radius));var p1=world(center,forward,diagonal,localPoint(b,1,radius));
            var p2=world(center,forward,diagonal,localPoint(a,1,radius));var p3=world(center,forward,diagonal,localPoint(a,0,radius));
            float v0=cell.v0()+(cell.v1()-cell.v0())*(float)(SOURCE_TOP+(SOURCE_BOTTOM-SOURCE_TOP)*a);
            float v1=cell.v0()+(cell.v1()-cell.v0())*(float)(SOURCE_TOP+(SOURCE_BOTTOM-SOURCE_TOP)*b);
            double sweep=cut==0?(a+b)*.5:1-(a+b)*.5;
            float intensity=alpha*(float)(.56+.44*smooth(1-(end-sweep)));
            out.add(new Quad(p0,p1,p2,p3,tint,intensity,FENJUE_CRISP_SLASH,false,cell.u0(),cell.u1(),v0,v1));
            out.add(new Quad(p3,p2,p1,p0,tint,intensity,FENJUE_CRISP_SLASH,true,cell.u0(),cell.u1(),v0,v1));
        }
    }
    private static Vec3 world(Vec3 center,Vec3 forward,Vec3 diagonal,Vec3 p){return center.add(diagonal.scale(p.x)).add(forward.scale(p.y));}
    /** Sparse moving after-flame, not another offset copy of the crescent silhouette. */
    private static void embers(List<Quad> out,Vec3 center,Vec3 forward,Vec3 diagonal,double r,Window w,int cut,double phase){
        for(int i=0;i<3;i++){
            double lag=.10+i*.14;float alpha=(float)(.58*w.opacity()*smooth((w.head()-w.tail()-lag)/.12)*(1-i*.18));
            if(alpha<=0)continue;
            double t=cut==0?w.head()-lag:1-w.head()+lag;
            var at=world(center,forward,diagonal,localPoint(t,sourceEdge(t)/512-.06,r)).subtract(forward.scale(r*.10));
            var u=forward.scale(r*.25*(1-i*.12));var v=diagonal.scale(r*.12*(1-i*.12));
            var a=at.subtract(u).subtract(v);var b=at.add(u).subtract(v);var c=at.add(u).add(v);var d=at.subtract(u).add(v);
            var cell=FlameFlipbook.once(Math.clamp(phase/10,0,1),i);
            out.add(new Quad(a,b,c,d,0xFFB65D,alpha,FENJUE_PIXEL_EMBERS,false,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
            out.add(new Quad(d,c,b,a,0xFFB65D,alpha,FENJUE_PIXEL_EMBERS,true,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
        }
    }
}
