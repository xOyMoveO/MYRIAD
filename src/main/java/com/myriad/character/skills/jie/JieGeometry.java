package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** World-oriented decals. All points and timing come from the original combat event. */
public final class JieGeometry {
    private static final Vec3 UP=new Vec3(0,1,0);
    private final List<Quad> planes=new ArrayList<>();
    private final boolean reduced;
    private final float fade;
    private final double t;
    private final Vec3 origin,forward,side;

    private JieGeometry(AbilityVfxPayload p,float age,boolean reduced) {
        this.reduced=reduced;
        t=Math.clamp(age/p.life(),0,1);
        fade=(float)Math.min(1,(1-t)*3);
        origin=p.from();
        Vec3 flat=p.to().subtract(origin).multiply(1,0,1);
        forward=flat.lengthSqr()<.0001 ? new Vec3(0,0,1) : flat.normalize();
        side=JieCombat.side(forward);
    }

    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced) {
        var g=new JieGeometry(p,age,reduced);
        g.compose(p);
        return g.planes;
    }

    private void plane(Vec3 at,Vec3 u,Vec3 v,int texture,int color,float alpha) {
        if(planes.size()+2>192 || alpha<=0 || fade<=0)return;
        float op=Math.clamp(alpha*fade,0,1);
        Vec3 a=at.subtract(u).add(v), b=at.add(u).add(v), c=at.add(u).subtract(v), d=at.subtract(u).subtract(v);
        planes.add(new Quad(a,b,c,d,color,op,texture));
        planes.add(new Quad(d,c,b,a,color,op,texture,true));
    }

    private void crescentWave3D(Vec3 head,double halfW,double tiltRad,boolean primary,Vec3 dir3,Vec3 right3,Vec3 up3) {
        Vec3 axis=right3.scale(Math.cos(tiltRad)).add(up3.scale(Math.sin(tiltRad)));
        Vec3 normal=right3.scale(-Math.sin(tiltRad)).add(up3.scale(Math.cos(tiltRad)));
        double depthLen=halfW*.88;
        // Dark void belly tear inside the crescent curve (space-ripping contrast).
        plane(head.subtract(dir3.scale(.18)),axis.scale(halfW*.90),
                dir3.scale(depthLen*.72).add(normal.scale(.08)),JIE_ARC,0x180736,primary?.90f:.72f);
        // Blazing silver-violet leading crescent blade aligned strictly along 3D aim dir3.
        plane(head,axis.scale(halfW),dir3.scale(depthLen).add(normal.scale(.16)),
                JIE_ARC,primary?0xFAF4FF:0xE9D6FF,primary?.99f:.88f);
        // Upper & lower dihedral volumetric rims so the crescent never looks paper-thin edge-on.
        plane(head.subtract(dir3.scale(.10)).add(normal.scale(.13)),axis.scale(halfW*1.06),
                dir3.scale(depthLen*.94).add(normal.scale(.34)),JIE_ARC,primary?0xAE7BFF:0x9B6BFF,primary?.82f:.66f);
        if(!reduced) {
            plane(head.subtract(dir3.scale(.10)).subtract(normal.scale(.13)),axis.scale(halfW*1.06),
                    dir3.scale(depthLen*.94).subtract(normal.scale(.34)),JIE_ARC,0x6C3AE6,primary?.74f:.56f);
            if(primary) {
                // Symmetrical swept space-rift ribbons trailing off BOTH left and right crescent horns (v = dir3).
                for(int sgn:new int[]{-1,1}) {
                    Vec3 tip=head.add(axis.scale(sgn*halfW*.76)).subtract(dir3.scale(depthLen*.52));
                    plane(tip,axis.scale(.28).add(normal.scale(.14)),dir3.scale(.92),JIE_RIFT,0xD4B8FF,.74f);
                }
            }
        }
    }

    private void flares(Vec3 center,double radius,int count) {
        if(reduced)return;
        for(int i=0;i<count;i++){
            double a=2.4*i+t*1.6;
            Vec3 pos=center.add(side.scale(Math.cos(a)*radius*(.35+.65*t)))
                    .add(forward.scale(Math.sin(a)*radius*(.35+.65*t)))
                    .add(0,.15+t*(i%3)*.35,0);
            plane(pos,side.scale(.14),UP.scale(.24),JIE_BURST,0xF2E4FF,.78f);
        }
    }

    private static double smooth(double v) {
        v=Math.clamp(v,0,1);
        return v*v*(3-2*v);
    }

    private static double snapOut(double v) {
        v=Math.clamp(v,0,1);
        double inv=1-v;
        return 1-inv*inv*inv;
    }

    private void riftDoor(Vec3 center,Vec3 axisA,Vec3 axisB,Vec3 upAxis,double halfW,double halfH,
            int coreColor,int edgeColor,int auraColor,float boost) {
        if(halfW<.015 || halfH<.05)return;
        // Primary front-facing rift aperture: deep abyssal void core -> blazing silver seam -> violet fracture aura.
        plane(center,axisA.scale(halfW*.58),upAxis.scale(halfH*.96),JIE_RIFT,coreColor,.95f*boost);
        plane(center.add(axisB.scale(.03)),axisA.scale(halfW*.86),upAxis.scale(halfH*1.04),JIE_RIFT,edgeColor,.99f*boost);
        plane(center.subtract(axisB.scale(.03)),axisA.scale(halfW*1.12),upAxis.scale(halfH*1.08),JIE_RIFT,auraColor,.84f*boost);
        if(!reduced) {
            // Crossed 60-degree secondary aperture so the spatial tear reads volumetrically from every camera angle.
            Vec3 crossAxis=axisA.scale(.45).add(axisB.scale(.89));
            plane(center,crossAxis.scale(halfW*.52),upAxis.scale(halfH*.92),JIE_RIFT,coreColor,.88f*boost);
            plane(center,crossAxis.scale(halfW*.82),upAxis.scale(halfH*1.01),JIE_RIFT,edgeColor,.88f*boost);
            plane(center,crossAxis.scale(halfW*1.04),upAxis.scale(halfH*1.04),JIE_RIFT,auraColor,.74f*boost);
        }
    }

    private void riftRay(Vec3 start,Vec3 end,double width,int coreColor,int edgeColor,float alpha) {
        Vec3 diff=end.subtract(start);
        double len=diff.length();
        if(len<.08)return;
        Vec3 dir=diff.scale(1.0/len);
        Vec3 perp=dir.cross(UP);
        perp=perp.lengthSqr()<1e-4 ? side : perp.normalize();
        Vec3 perp2=dir.cross(perp).normalize();
        Vec3 mid=start.lerp(end,.5);
        // JIE_RIFT is tall along v, so pass ray direction as v and narrow width as u.
        plane(mid,perp.scale(width*1.15),dir.scale(len*.5),JIE_RIFT,coreColor,alpha*.88f);
        plane(mid.add(perp2.scale(.02)),perp.scale(width*.56),dir.scale(len*.52),JIE_RIFT,edgeColor,alpha);
    }

    private void riftPillar(double r,int mode) {
        if(mode==11) {
            // RIFT ENTER OPEN: diagonal scythe-carved dimensional doorway opening & pulling space inward.
            double open=snapOut(t*2.6)*(1-.36*smooth((t-.72)/.28));
            Vec3 riftUp=UP.add(side.scale(.18)).normalize();
            Vec3 riftSide=side.subtract(UP.scale(.18)).normalize();
            Vec3 center=origin.add(0,r*.96,0);
            riftDoor(center,riftSide,forward,riftUp,r*.58*open,r*(.92+.34*open),0x0D0220,0xFAF6FF,0x9B66FF,1.0f);
            // Twin diagonal spatial zipper scars slicing across the doorway.
            if(!reduced) {
                for(int sgn:new int[]{-1,1}) {
                    Vec3 cAt=center.add(riftUp.scale(sgn*.44*r));
                    Vec3 diag=riftSide.scale(.82).add(riftUp.scale(-.57*sgn)).normalize();
                    double span=r*(.55+.55*open);
                    riftRay(cAt.subtract(diag.scale(span*.55)),cAt.add(diag.scale(span*.55)),
                            .16*r*Math.max(.35,open),0x14042C,0xEFE6FF,.86f);
                }
                // 6 void motes spiraling inward toward the rift core.
                for(int i=0;i<6;i++) {
                    double a=i*(Math.PI/3)+t*3.2;
                    double pull=Math.pow(1-t,1.35);
                    double rad=r*(.20+1.25*pull);
                    Vec3 pos=center.add(side.scale(Math.cos(a)*rad)).add(forward.scale(Math.sin(a)*rad))
                            .add(0,(i%2==0?.45:-.45)*pull,0);
                    plane(pos,side.scale(.18),UP.scale(.22),JIE_BURST,i%2==0?0xF6EEFF:0xA874FF,.88f);
                }
            }
            // Contracting lunar seal beneath feet as Jie slips into the seam.
            double rot=reduced?0:t*2.6;
            Vec3 sa=side.scale(Math.cos(rot)).add(forward.scale(Math.sin(rot)));
            double sr=r*(1.18-.62*smooth(t));
            plane(origin.add(0,.05,0),sa.scale(sr),JieCombat.side(sa).scale(sr),JIE_SEAL,0xB284FF,.82f);
            plane(origin.add(0,.07,0),sa.scale(sr*.68),JieCombat.side(sa).scale(sr*.68),JIE_SEAL,0xF4ECFF,.78f);
            return;
        }
        if(mode==12) {
            // RIFT ENTER CLOSE: crisp black-hole zipper pinch as Jie vanishes into the void.
            double pinch=Math.pow(1-t,1.85);
            double stretch=1.0+.48*t;
            Vec3 center=origin.add(0,r*1.02,0);
            riftDoor(center,side,forward,UP,Math.max(.04,r*.48*pinch),r*1.12*stretch,0x0B011C,0xFFFFFF,0x945BFF,1.0f);
            double ringR=r*(.46+.92*snapOut(t));
            plane(origin.add(0,.06,0),side.scale(ringR),forward.scale(ringR),JIE_SEAL,0xDCC4FF,.74f);
            if(!reduced) {
                for(int i=0;i<4;i++) {
                    double a=i*Math.PI*.5+t*1.8;
                    Vec3 pAt=center.add(side.scale(Math.cos(a)*r*.28*(1-t))).add(forward.scale(Math.sin(a)*r*.28*(1-t)))
                            .add(0,(t-.3)*r*.85*(i%2==0?1:-1),0);
                    plane(pAt,side.scale(.10),UP.scale(.34),JIE_RIFT,0xF6EEFF,.82f);
                }
            }
            return;
        }
        if(mode==22) {
            // RIFT EXIT WARN: escalating dimensional tear & inward implosion telegraph before emerging.
            double charge=smooth(t);
            double tremor=reduced?0:.045*Math.sin(t*30.0)*charge;
            double rotOuter=reduced?0:t*1.65;
            double rotInner=reduced?0:-t*3.8;
            Vec3 oa=side.scale(Math.cos(rotOuter)).add(forward.scale(Math.sin(rotOuter)));
            Vec3 ia=side.scale(Math.cos(rotInner)).add(forward.scale(Math.sin(rotInner)));
            // Ground eclipse countdown seal: steady outer boundary + rapidly tightening bright silver inner ring.
            plane(origin.add(0,.05,0),oa.scale(r),JieCombat.side(oa).scale(r),JIE_SEAL,0x9D6BFF,.84f);
            double innerR=r*(1.04-.74*charge);
            plane(origin.add(0,.08,0),ia.scale(innerR),JieCombat.side(ia).scale(innerR),JIE_SEAL,0xFAF4FF,.68f+.30f*(float)charge);
            // Mid-air vertical void seam being pried open from inside the rift.
            Vec3 center=origin.add(0,r*(.68+.34*charge),0).add(side.scale(tremor));
            double halfW=r*(.09+.36*charge)+Math.abs(tremor);
            double halfH=r*(.58+.92*charge);
            riftDoor(center,side,forward,UP,halfW,halfH,0x0D0220,0xF8F2FF,0xA470FF,.72f+.28f*(float)charge);
            // 6 spatial suction filaments collapsing violently into the forming tear.
            if(!reduced) {
                for(int i=0;i<6;i++) {
                    double a=i*(Math.PI/3)+t*1.4;
                    double phase=(t*1.8+i*.17)%1.0;
                    double outerDist=r*(1.55-.85*phase);
                    double innerDist=r*(.55-.38*phase);
                    double yOff=(i%2==0?.62:-.42)*r*(1-.65*phase);
                    Vec3 radial=side.scale(Math.cos(a)).add(forward.scale(Math.sin(a)));
                    Vec3 fromPt=center.add(radial.scale(outerDist)).add(0,yOff,0);
                    Vec3 toPt=center.add(radial.scale(innerDist)).add(0,yOff*.25,0);
                    riftRay(fromPt,toPt,.12*r*(.65+.55*charge),0x160530,0xE8D8FF,.84f);
                }
            }
            return;
        }
        if(mode==33) {
            // RIFT EXIT BURST: dramatic void-assassin emergence — towering doorway snap-open + twin 3D crescent shockwaves + shattered space fractures.
            double burst=snapOut(Math.min(1.0,t*4.2));
            double closeW=t<.24 ? burst : Math.pow(Math.max(0,1-(t-.24)/.76),1.35);
            double stretchH=.88+.58*burst+.28*t;
            Vec3 center=origin.add(0,r*1.04,0);
            // Layer 1: Towering black-silver dimensional rift gate ripping wide then snapping shut into a razor thread.
            riftDoor(center,side,forward,UP,Math.max(.05,r*.82*closeW),r*1.28*stretchH,
                    0x0A011A,t<.30?0xFFFFFF:0xF4ECFF,0x9C66FF,1.0f);
            // Layer 2: Twin opposing tilted 3D silver-void crescent shockwave wings sweeping outward 360 deg.
            double waveR=r*(.76+1.26*burst);
            double waveDepth=r*(.52+.46*burst);
            float waveAlpha=(float)Math.clamp(1.05-t*1.12,0,1);
            if(waveAlpha>.02f) {
                for(int dirSign:new int[]{1,-1}) {
                    Vec3 fDir=forward.scale(dirSign);
                    Vec3 tiltAxis=side.scale(.93).add(UP.scale(.36*dirSign)).normalize();
                    Vec3 tiltNorm=side.scale(-.36*dirSign).add(UP.scale(.93)).normalize();
                    Vec3 wingAt=origin.add(0,.98,0).add(fDir.scale(r*(.28+.62*burst)));
                    // Dark void belly behind the blade.
                    plane(wingAt.subtract(fDir.scale(.14)),tiltAxis.scale(waveR*.92),
                            fDir.scale(waveDepth*.76).add(tiltNorm.scale(.08)),JIE_ARC,0x14042E,.88f*waveAlpha);
                    // Blazing silver-white razor crescent edge (v1 = +fDir).
                    plane(wingAt,tiltAxis.scale(waveR),
                            fDir.scale(waveDepth).add(tiltNorm.scale(.14)),JIE_ARC,0xFFFFFF,.99f*waveAlpha);
                    if(!reduced) {
                        plane(wingAt.add(tiltNorm.scale(.11)),tiltAxis.scale(waveR*1.06),
                                fDir.scale(waveDepth*.94).add(tiltNorm.scale(.28)),JIE_ARC,0xA874FF,.80f*waveAlpha);
                    }
                }
            }
            // Layer 3: Four shattered-glass dimensional fracture rays bursting outward in an X-star.
            if(!reduced) {
                double rayReach=r*(.55+1.45*burst);
                double rayInner=r*(.14+.42*t);
                Vec3[] dirs={
                        side.scale(.78).add(UP.scale(.62)).normalize(),
                        side.scale(-.78).add(UP.scale(.62)).normalize(),
                        side.scale(.72).add(forward.scale(.45)).add(UP.scale(-.52)).normalize(),
                        side.scale(-.72).add(forward.scale(-.45)).add(UP.scale(-.52)).normalize()
                };
                for(int i=0;i<dirs.length;i++) {
                    Vec3 d=dirs[i];
                    riftRay(center.add(d.scale(rayInner)),center.add(d.scale(rayReach)),
                            .19*r*(1-.45*t),0x14042C,i<2?0xFFFFFF:0xE4CEFF,.94f);
                }
                // 8 lunar-violet prism sparks scattering & ascending from the shattered rift.
                for(int i=0;i<8;i++) {
                    double a=i*(Math.PI/4)+t*2.1;
                    double rad=r*(.35+1.65*burst);
                    Vec3 pos=origin.add(side.scale(Math.cos(a)*rad)).add(forward.scale(Math.sin(a)*rad))
                            .add(0,.30+t*(.85+(i%3)*.42),0);
                    plane(pos,side.scale(.19),UP.scale(.26),JIE_BURST,i%2==0?0xFFFFFF:0xC89EFF,.88f);
                }
            }
            // Layer 4: Rapidly expanding lunar emergence shockwave ring on the ground.
            double ringR=r*(.62+1.38*burst);
            double rot=reduced?0:-t*1.9;
            Vec3 sa=side.scale(Math.cos(rot)).add(forward.scale(Math.sin(rot)));
            plane(origin.add(0,.05,0),sa.scale(ringR),JieCombat.side(sa).scale(ringR),JIE_SEAL,0xD2B4FF,.86f);
            if(t<.42) {
                float flash=(float)(1-t/.42);
                plane(origin.add(0,.08,0),sa.scale(ringR*.76),JieCombat.side(sa).scale(ringR*.76),JIE_SEAL,0xFFFFFF,.90f*flash);
            }
            return;
        }
        // Default dimensional rift slash (MoonHunt / MoonHook): sharp volumetric dark-silver tear.
        Vec3 point=origin.add(0,r*.98,0);
        double swell=.38+.56*Math.sin(t*Math.PI);
        riftDoor(point,side,forward,UP,r*.48*swell,r*1.12,0x160530,0xF4ECFF,0xA46EFF,1.0f);
        plane(origin.add(0,.06,0),side.scale(r*1.02),forward.scale(r*1.02),JIE_SEAL,0xCDBBFF,.76f);
    }

    private void stroke(Vec3 a, Vec3 b, double thickness, int color, float opacity) {
        Vec3 span = b.subtract(a);
        if (span.lengthSqr() < .00001) return;
        Vec3 normal = span.cross(UP);
        if (normal.lengthSqr() < .00001) normal = side;
        plane(a.lerp(b,.5), span.scale(.5), normal.normalize().scale(thickness), 0, color, opacity);
    }

    private void sector(Vec3 center, Vec3 facing, double radius, double degrees, int color) {
        Vec3 last = null;
        int divisions = degrees == 360 ? 24 : 28;
        for (int i = 0; i <= divisions; i++) {
            double a = Math.toRadians(degrees * (i / (double) divisions - .5));
            Vec3 radial = facing.scale(Math.cos(a)).add(JieCombat.side(facing).scale(Math.sin(a)));
            Vec3 edge = center.add(radial.scale(radius));
            if (last != null) stroke(last, edge, .026, color, .88f);
            if (degrees < 360 && (i == 0 || i == divisions)) stroke(center, edge, .018, color, .6f);
            if (i % 7 == 0 && degrees < 360) stroke(edge, edge.subtract(radial.scale(.19)), .036, 0xFFFFFF, .95f);
            last = edge;
        }
    }

    private void guide(AbilityVfxPayload p) {
        if (p.variant() == 6) {
            sector(origin.add(0,.07,0),forward,4,360,0xDEB9FF);
            return;
        }
        if (p.variant() == 4 && p.radius() == 3.5f) {
            Vec3 base = origin.add(0,.07,0);
            sector(base,forward,3.5,85,0xC8B0FF);
            for (int i=-3; i<=3; i++) {
                double a = Math.toRadians(i*5);
                Vec3 tip = forward.scale(Math.cos(a)).add(side.scale(Math.sin(a)));
                stroke(base.add(tip.scale(2.75)),base.add(tip.scale(3.5)),.022,0xFFE7AB,.84f);
            }
            return;
        }
        if (p.variant() == 5 || p.variant() == 2) {
            // The flight plane is oriented in 3D. Keep the center of the crosshair clear.
            Vec3 aim = p.to().subtract(origin).normalize();
            Vec3 bottom = side.cross(aim).normalize().scale(.85);
            Vec3 end = p.to().add(bottom);
            for (int sign : new int[]{-1,1}) {
                Vec3 offset = side.scale(sign * p.radius());
                Vec3 corner = end.add(offset);
                stroke(origin.add(bottom).add(offset), corner, .022, 0xC794FF, .75f);
                stroke(corner, corner.subtract(offset.scale(.32)), .04, 0xF5EBFF, .97f);
                stroke(corner, corner.subtract(bottom.scale(.5)), .035, 0xE7C8FF, .84f);
            }
            return;
        }
        if (p.variant() != 4) return;
        Vec3 aim = Vec3.directionFromRotation(0, p.angle());
        Vec3 start = origin.add(0,.075,0);
        Vec3 landing = p.to().add(0,.075,0);
        boolean dash = p.radius() < 3.5;
        boolean shortened = dash && start.distanceTo(landing) < 6.99;
        int color = shortened ? 0xFFAD61 : dash ? 0x97F4FF : 0xE8B3FF;
        sector(landing, aim, p.radius(), dash ? 165 : 180, color);
        if (!dash) return;
        sector(landing, aim, 1.6, 360, 0xB89AFF);
        plane(landing.add(0,.012,0), side.scale(.55), forward.scale(.55), JIE_SEAL, color, .97f);
        if (start.distanceTo(landing) < .2) return;
        for (int sign : new int[]{-1,1}) {
            Vec3 margin = side.scale(sign * 1.55);
            stroke(start.add(margin).subtract(forward.scale(.5)), landing.add(margin).add(forward.scale(.6)), .025, color, .78f);
            for (int i = 1; i <= 3; i++) {
                Vec3 tip = start.lerp(landing, i * .25);
                stroke(tip, tip.subtract(forward.scale(.22)).add(side.scale(sign * .18)), .037, color, .93f);
            }
        }
    }

    private void compose(AbilityVfxPayload p) {
        double r=p.radius();
        switch(p.kind()) {
            case RETICLE -> guide(p);
            case ARC -> {
                if (p.variant() == 4) {
                    sector(origin.add(0,-.58,0), forward, r, p.angle(), 0xDBBBFF);
                    if (!reduced) {
                        double sweep = Math.toRadians(p.angle() * (snapOut(t) - .5));
                        Vec3 edge = forward.scale(Math.cos(sweep)).add(side.scale(Math.sin(sweep)));
                        Vec3 tip = origin.add(edge.scale(r)).add(0,.18,0);
                        plane(tip,JieCombat.side(edge).scale(.34),UP.scale(.36),JIE_BURST,0xF2EAFF,.92f);
                    }
                }
                double half=Math.toRadians(Math.min(165,p.angle())/2);
                double expand=.82+.24*Math.min(1.0,t*3.5);
                double width=Math.max(.62,Math.sin(half)*r)*expand;
                Vec3 center=origin.add(forward.scale(r*.58)).add(0,.26,0);
                Vec3 axis=side.scale(width);
                // Positive forward puts the curved leading edge (v1) outward toward targets.
                Vec3 depth=forward.scale(r*.52*expand).add(0,reduced?.05:.20-.24*t,0);
                // Dark abyssal space-cut belly behind the razor edge for sharp assassin contrast.
                plane(center.subtract(forward.scale(.14)),axis.scale(.92),depth.scale(.76),JIE_ARC,0x160530,.86f);
                // Blazing lunar-silver razor leading crescent.
                plane(center,axis,depth,JIE_ARC,0xFAF6FF,.99f);
                if(!reduced) {
                    plane(center.add(0,.15,0),axis.scale(1.04),depth.scale(.94).add(0,.18,0),JIE_ARC,0x9E6BFF,.78f);
                    plane(center.add(0,-.10,0),axis.scale(1.02),depth.scale(.90).add(0,-.14,0),JIE_ARC,0x6332E0,.62f);
                    if(p.angle()>=90) {
                        for(int sgn:new int[]{-1,1}) {
                            Vec3 tip=center.add(axis.scale(sgn*.76)).subtract(forward.scale(r*.18));
                            plane(tip,side.scale(.24),forward.scale(.78),JIE_RIFT,0xDFC8FF,.72f);
                        }
                    }
                }
            }
            case SEAL -> {
                if (p.variant() == 0) {
                    // Bone Echo (听骨) rift ripple: concentric expanding spatial ripples at the player's position.
                    double outerR = r * (.22 + .96 * snapOut(t));
                    float outerAlpha = (float) Math.clamp(1.0 - t * .92, 0, 1);
                    Vec3 ground = origin.add(0, .06, 0);
                    plane(ground, side.scale(outerR), forward.scale(outerR), JIE_SEAL, 0xBCEAFF, .78f * outerAlpha);
                    sector(ground.add(0, .02, 0), forward, outerR, 360, 0xDFF6FF);
                    if (t > .18) {
                        double u = (t - .18) / .82;
                        double midR = r * (.16 + .78 * snapOut(u));
                        float midAlpha = (float) Math.clamp(1.0 - u * .92, 0, 1);
                        plane(ground.add(0, .03, 0), side.scale(midR), forward.scale(midR), JIE_SEAL, 0xE8F6FF, .72f * midAlpha);
                        if (!reduced) sector(ground.add(0, .04, 0), forward, midR, 360, 0xBCEAFF);
                    }
                    if (!reduced) {
                        if (t < .68) {
                            double innerR = r * (.12 + .48 * snapOut(t / .68));
                            float innerAlpha = (float) Math.clamp(1.0 - t / .68, 0, 1);
                            plane(ground.add(0, .05, 0), side.scale(innerR), forward.scale(innerR), JIE_SEAL, 0xC8A8FF, .68f * innerAlpha);
                        }
                        double bodyR = r * (.20 + .52 * snapOut(t));
                        plane(origin.add(0, .82, 0), side.scale(bodyR), forward.scale(bodyR), JIE_SEAL, 0xBCEAFF, .44f * outerAlpha);
                    }
                    break;
                }
                double angle=reduced ? 0 : t*.53;
                Vec3 axis=side.scale(Math.cos(angle)).add(forward.scale(Math.sin(angle)));
                Vec3 cross=JieCombat.side(axis);
                plane(origin.add(0,.05,0),axis.scale(r),cross.scale(r),JIE_SEAL,0xE3D6FF,.92f);
                if(!reduced) {
                    double innerAngle=-t*.72;
                    Vec3 ia=side.scale(Math.cos(innerAngle)).add(forward.scale(Math.sin(innerAngle)));
                    plane(origin.add(0,.09,0),ia.scale(r*.84),JieCombat.side(ia).scale(r*.84),JIE_SEAL,0x8D6BFF,.58f);
                    for(int i=0;i<8;i++) {
                        double a=i*Math.PI/4 + t*.45;
                        Vec3 dir=new Vec3(Math.cos(a),0,Math.sin(a));
                        plane(origin.add(dir.scale(r*.98)).add(0,.46,0),JieCombat.side(dir).scale(.36),UP.scale(.46),JIE_RIFT,0xD7C6FF,.74f);
                    }
                }
            }
            case PILLAR -> riftPillar(r,Math.round(p.angle()));
            case WALL -> {
                // Render BOTH left and right closing dimensional shear walls symmetrically from one packet.
                double offset=Math.max(.15,r);
                for(int wallSide:new int[]{-1,1}) {
                    Vec3 wallOrigin=origin.add(side.scale(wallSide*offset));
                    // The release cuts a fixed three-block strip even as the outer planes close.
                    Vec3 cut = origin.add(side.scale(wallSide*1.5)).add(0,.075,0);
                    stroke(cut, cut.add(forward.scale(8)), .036, 0xFFEAC9, .94f);
                    stroke(wallOrigin.add(0,.09,0),wallOrigin.add(0,.09,0).add(forward.scale(8)),.052,0xC49AFF,.95f);
                    Vec3 inward=side.scale(-wallSide);
                    for(int i=0;i<4;i++){
                        var at=wallOrigin.add(forward.scale(1+2*i)).add(0,.45,0);
                        // Dark abyss backing right outside the bright inward shear face (spans y-1.75 .. y+2.65).
                        plane(at.subtract(inward.scale(.08)),forward.scale(1.22),UP.scale(2.22),JIE_RIFT,0x15042E,.84f);
                        plane(at,forward.scale(1.18),UP.scale(2.16),JIE_RIFT,0xC89EFF,.86f);
                        if(!reduced) {
                            plane(at.add(inward.scale(.05)),forward.scale(.86),UP.scale(2.02),JIE_RIFT,0xF7F2FF,.62f);
                        }
                    }
                    plane(wallOrigin.add(forward.scale(4)).add(0,.07,0),side.scale(.52),forward.scale(4.15),JIE_RIFT,0xE8DCFF,.90f);
                }
                if(!reduced) {
                    // Subtle center convergence line so both sides read as one unified fold zone.
                    plane(origin.add(forward.scale(4)).add(0,.05,0),side.scale(.28),forward.scale(4.05),JIE_RIFT,0xF2E8FF,.58f);
                }
            }
            case TRAIL -> {
                // Full-3D ranged space-tearing crescent scythe wave (E2 横关 & MoonHunt finishers).
                Vec3 diff3=p.to().subtract(origin);
                Vec3 dir3=diff3.lengthSqr()<1e-6 ? forward : diff3.normalize();
                Vec3 right3=dir3.cross(UP);
                right3=right3.lengthSqr()<1e-4 ? side : right3.normalize();
                Vec3 up3=right3.cross(dir3).normalize();
                double rawAngle=p.angle();
                boolean cross=rawAngle>=300.0;
                double tiltRad=Math.toRadians(cross ? (rawAngle-330.0) : (rawAngle-180.0));
                double grow=.74+.34*Math.min(1.0,t*3.5);
                double halfW=Math.max(1.2,r)*grow;
                Vec3 head=origin.lerp(p.to(),Math.min(1.0,t*1.08));
                crescentWave3D(head,halfW,tiltRad,true,dir3,right3,up3);
                if(cross && !reduced) {
                    Vec3 trailHead=head.subtract(dir3.scale(.24));
                    crescentWave3D(trailHead,halfW*.86,Math.toRadians(28.0),false,dir3,right3,up3);
                    crescentWave3D(trailHead,halfW*.86,Math.toRadians(-28.0),false,dir3,right3,up3);
                }
                // Continuous 3D dimensional scar ripping open straight along the flight line (v = dir3).
                double dist=origin.distanceTo(head);
                if(dist>.35) {
                    Vec3 scarMid=origin.lerp(head,.5);
                    plane(scarMid,right3.scale(.42),dir3.scale(dist*.5),JIE_RIFT,0x1B0738,.66f);
                    plane(scarMid.add(up3.scale(.04)),right3.scale(.22),dir3.scale(dist*.5),JIE_RIFT,0xD2AEFF,.74f);
                }
            }
            case BEAM -> {
                double length=Math.max(.5,origin.distanceTo(p.to())*.5);
                Vec3 mid=origin.lerp(p.to(),.5);
                double w=Math.max(.42,r);
                // High-contrast dark void cut + blazing silver flash-step line along forward (v = forward).
                plane(mid.add(0,.04,0),side.scale(w*1.15),forward.scale(length*1.02),JIE_RIFT,0x160530,.86f);
                plane(mid.add(0,.09,0),side.scale(w*.62),forward.scale(length*1.04),JIE_RIFT,0xFAF6FF,.98f);
                plane(mid.add(0,.12,0),UP.scale(w*.74),forward.scale(length*1.02),JIE_RIFT,0xA876FF,.88f);
                if(!reduced) {
                    plane(mid.add(0,.12,0),UP.scale(w*.32),forward.scale(length*1.04),JIE_RIFT,0xFFFFFF,.84f);
                    for(int i=0;i<3;i++){
                        var pos=origin.lerp(p.to(),(i+.5)/3).add(0,.14,0);
                        double sgn=i%2==0?1:-1;
                        Vec3 diag=side.scale(.42).add(UP.scale(.42*sgn));
                        plane(pos,diag.scale(.32),side.scale(.48).add(UP.scale(-.48*sgn)),JIE_RIFT,0xEFE4FF,.72f);
                    }
                }
            }
            case SHIELD -> {
                int segments=reduced?12:24;
                float wallAlpha=t>.8f ? .86f : .52f;
                for(int i=0;i<segments;i++){
                    double angle=i*2*Math.PI/segments;
                    Vec3 dir=new Vec3(Math.cos(angle),0,Math.sin(angle));
                    plane(origin.add(dir.scale(r)).add(0,1.55,0),JieCombat.side(dir).scale(r*Math.PI/segments*1.08),
                            UP.scale(1.65),JIE_RIFT,t>.8f?0xE3D0FF:0xA888FA,wallAlpha);
                }
                plane(origin.add(0,.08,0),forward.scale(r),side.scale(r),JIE_SEAL,0xC1AFFF,.72f);
                plane(origin.add(0,Math.min(7.5,r*.68),0),forward.scale(3.6),side.scale(3.6),JIE_ARC,0xF1EFFF,.88f);
            }
            default -> {
                if(p.kind()==BURST && p.variant()==0 && p.angle()==0){
                    // A confirmed basic cut is centred inside the target. Show both lips of the
                    // short tear on its near face, without a second false footprint on the ground.
                    Vec3 front=origin.subtract(forward.scale(.39));
                    double opening=snapOut(t*2), width=.05+.14*opening*(1-t);
                    Vec3 axis=side.scale(.54).add(UP.scale(.84));
                    Vec3 across=axis.cross(forward).normalize();
                    Vec3 blade=axis.scale(r*(.56+.74*opening));
                    plane(front,across.scale(width*1.3),blade,JIE_RIFT,0x1F093E,.97f);
                    for(int sign:new int[]{-1,1}) {
                        Vec3 offset=across.scale(sign*width*.32);
                        Vec3 lip=front.add(offset).subtract(forward.scale(.045));
                        plane(lip,across.scale(width*.66),blade,JIE_RIFT,sign==1?0xF4F1FF:0xB98AFF,.99f);
                        if(!reduced) {
                            Vec3 tip=lip.add(blade.scale(.69*sign)).add(forward.scale(sign*.08));
                            plane(tip,across.scale(.19),axis.scale(.25),JIE_BURST,0xF2E9FF,.91f);
                            plane(tip,forward.scale(.16),axis.scale(.22),JIE_BURST,0xA87CFF,.76f);
                        }
                    }
                    break;
                }
                // Razor X-cross dimensional slash burst instead of noisy floating asterisks.
                double expand=.78+.42*Math.min(1.0,t*3.2);
                double len=r*1.18*expand;
                double thick=r*.36*expand;
                Vec3 d1=side.scale(.72).add(UP.scale(.69));
                Vec3 d2=side.scale(.72).add(UP.scale(-.69));
                // Dark abyssal cross cut core.
                plane(origin,d2.scale(thick*1.15),d1.scale(len*.96),JIE_RIFT,0x170533,.88f);
                plane(origin,d1.scale(thick*1.15),d2.scale(len*.96),JIE_RIFT,0x170533,.88f);
                // Blazing silver-white razor cross slashes.
                plane(origin.add(forward.scale(.04)),d2.scale(thick*.64),d1.scale(len*1.06),JIE_RIFT,0xFAF6FF,.98f);
                plane(origin.add(forward.scale(.04)),d1.scale(thick*.64),d2.scale(len*1.06),JIE_RIFT,0xE8D4FF,.94f);
                if(!reduced) {
                    Vec3 f1=forward.scale(.72).add(UP.scale(.69));
                    Vec3 f2=forward.scale(.72).add(UP.scale(-.69));
                    plane(origin,f2.scale(thick*.58),f1.scale(len*.92),JIE_RIFT,0xA874FF,.80f);
                    plane(origin,side.scale(r*.72*expand),UP.scale(r*.72*expand),JIE_BURST,0xF4E8FF,.72f);
                }
                plane(origin.add(0,-.62,0),side.scale(r*1.05*expand),forward.scale(r*1.05*expand),JIE_SEAL,0xC4A8FF,.68f);
            }
        }
    }
}
