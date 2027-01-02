package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyAwakening;
import com.myriad.game.realm.SkyAwakeningState;
import com.myriad.game.realm.SkyCourt;
import com.myriad.network.payload.SkyBattlePayload;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

/** Emissive world planes share the public encounter clock. Solid danger boundaries stay in SkyBattleView. */
final class SkyEffects {
    enum Ink { DIAL, WINGS, STAR, WATER, DISC, ANNULUS, SWEEP, BEAM,
               MOSAIC, FEATHER, BURST, COMETS, SHAFT, FLOW, EYE, SEAL }
    private static final Identifier ATLAS=Identifier.parse("myriad:textures/environment/sky_helios.png");
    private static final Vec3 X=new Vec3(1,0,0), Y=new Vec3(0,1,0), Z=new Vec3(0,0,1);
    private final PoseStack.Pose pose;
    private final VertexConsumer buf;
    private final double time;
    private final boolean lite;

    private SkyEffects(PoseStack.Pose pose,VertexConsumer buf,double time,boolean lite) {
        this.pose=pose;
        this.buf=buf;
        this.time=lite ? 0 : time;
        this.lite=lite;
    }

    private void vertex(Vec3 v,float u,float w,int color,Vec3 n) {
        buf.addVertex(pose.pose(),(float)v.x,(float)v.y,(float)v.z).setColor(color).setUv(u,w)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xf000f0)
                .setNormal(pose,(float)n.x,(float)n.y,(float)n.z);
    }

    private void plane(Ink ink,Vec3 at,Vec3 right,Vec3 up,double opacity) {
        if (opacity<.025 || at.lengthSqr()>190*190) return;
        int i=ink.ordinal();
        float u=(i%4)*.25f+.0005f, v=(i/4)*.25f+.0005f;
        int color=0xffffff | (int)(255*Math.min(1,opacity))<<24;
        Vec3 n=right.cross(up).normalize();
        vertex(at.subtract(right).subtract(up),u,v+.249f,color,n);
        vertex(at.add(right).subtract(up),u+.249f,v+.249f,color,n);
        vertex(at.add(right).add(up),u+.249f,v,color,n);
        vertex(at.subtract(right).add(up),u,v,color,n);
    }

    private void disc(Ink ink,Vec3 at,double radius,double turn,double alpha) {
        double c=radius*Math.cos(turn),s=radius*Math.sin(turn);
        plane(ink,at,new Vec3(c,0,s),new Vec3(s,0,-c),alpha);
    }

    private void upright(Ink ink,Vec3 at,double halfWidth,double halfHeight,double angle,double alpha) {
        plane(ink,at,new Vec3(halfWidth*Math.cos(angle),0,halfWidth*Math.sin(angle)),Y.scale(halfHeight),alpha);
    }

    private void spark(Vec3 at,double size,double alpha) {
        upright(Ink.STAR,at,size,size,0,alpha);
        upright(Ink.STAR,at,size*.8,size,Math.PI/2,alpha*.72);
    }

    private void shaft(Vec3 at,double half,double height,double fade) {
        for (int i=0;i<2;i++)
            upright(Ink.SHAFT,at.add(0,height*.5,0),half,height*.55,time*.026+i*Math.PI/2,fade);
    }

    static void submit(LevelRenderContext context,Vec3 camera,SkyBattlePayload frame,boolean lite,
                       java.util.List<SkyBattleView.Pulse> pulses,long now) {
        double partial=context.levelState().worldPartialTicks;
        double age=SkyBattleView.age()+partial;
        double clock=frame.tick()+age;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),
                RenderTypes.entityTranslucentEmissive(ATLAS),(pose,buf)->{
            var ink=new SkyEffects(pose,buf,clock,lite);
            var map=layout(frame.cherry());
            if (frame.visitUntil()>0) {
                ink.gallery(map.court().subtract(camera),frame.seals());
                return;
            }
            var center=map.center().subtract(camera);
            ink.skyline(center,frame,clock);
            ink.battle(camera,center,map,frame,age);
            if (lite) return;
            for (var p:pulses) {
                double t=(now+partial-p.startTick())/12;
                if (t<0 || t>=1) continue;
                var at=p.pos().subtract(camera);
                double spread=p.maxRadius()*(1-Math.pow(1-t,3));
                ink.spark(at,.55+spread*.26,1-2.6*t);
                ink.disc(Ink.BURST,at,spread,1.3*t,1-t);
                if (t>.15) ink.shaft(at.add(0,-.6,0),spread*.68,1+spread*.72,Math.sin((t-.15)*3.69)*.7);
            }
        });
    }

    // The caller has already applied the original event's visibility and distance gates.
    static void event(LevelRenderContext context,Vec3 at,boolean lamp,long age,float partial,boolean reduced) {
        boolean lite=reduced || com.myriad.client.state.ClientPreferences.Option.EFFECTS.value()==0;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),
                RenderTypes.entityTranslucentEmissive(ATLAS),(pose,buf)->{
            var fx=new SkyEffects(pose,buf,age+partial,lite);
            if (!lamp) {
                fx.disc(Ink.DIAL,at.add(0,.06,0),1.12,fx.time*.019,.9);
                if (!lite) fx.disc(Ink.COMETS,at.add(0,.15,0),.88,-fx.time*.04,.78);
            } else {
                fx.disc(Ink.SEAL,at.add(0,2.14,0),.9,-fx.time*.035,.92);
                double t=(age%com.myriad.game.arena.CloudforgeEvents.PULSE+partial)/12.;
                if (!lite && t<1) {
                    fx.shaft(at,.4,2.1,1-t);
                    fx.disc(Ink.COMETS,at.add(0,.16,0),1.5+3*t,fx.time*.04,1-t);
                }
            }
        });
    }

    private void lift(Vec3 pos) {
        if (pos.lengthSqr()>42*42) return;
        disc(Ink.SEAL,pos.add(0,.07,0),1.32,time*.018,.85);
        if (!lite) {
            double t=(time%45)/45;
            disc(Ink.COMETS,pos.add(0,.22+1.9*t,0),.85,time*.045,Math.sin(t*Math.PI));
            shaft(pos,.78,2.4,.5);
        }
    }

    private void transport(Vec3 camera,Layout map,SkyBattlePayload f,double age) {
        for (var well:f.access().wells(f.cherry())) lift(well.foot().subtract(camera));
        if (!f.cherry()) {
            int gates=CloudforgeOverlay.openGates();
            for (int i=0;i<4;i++) {
                var pass=f.access().gateWell(i,gates);
                if (pass!=null) lift(pass.foot().subtract(camera));
            }
        }
        if (f.access()!=SkyAccess.TEMPLE) return;
        for (var lever:SkyCourt.Lever.values()) {
            boolean wind=lever==SkyCourt.Lever.WIND && f.windUntil()>f.tick()+age;
            if (!wind && (f.permits()&lever.bit())==0) continue;
            var at=lever.at(map).subtract(camera);
            disc(wind?Ink.COMETS:Ink.DIAL,at.add(0,.072,0),1.09,time*.022,.92);
            var glyph=switch (lever) { case ROUTE -> Ink.FLOW; case WIND -> Ink.WINGS; case RELIC -> Ink.SEAL; };
            upright(glyph,at.add(0,.94,0),.64,.64,time*.015,.91);
            if (wind && !lite) shaft(at,.72,3,.68);
        }
        var center=map.center().subtract(camera);
        if (f.opened()) disc(Ink.SEAL,center.add(0,23,0),9.4,-time*.009,.83);
        if (f.tick()>=AWAKEN && !lite) {
            double t=((f.tick()-AWAKEN)%1800+age-160)/120;
            if (t>=0 && t<1) {
                disc(Ink.COMETS,center.add(0,.13,0),1+t*53,time*.009,Math.sin(t*Math.PI));
                disc(Ink.SEAL,center.add(0,3.2,0),3+t*49,-time*.009,.45*Math.sin(t*Math.PI));
            }
        }
    }

    private void gallery(Vec3 base,int seen) {
        if (base.lengthSqr()>16*16) return;
        // Inner wall faces are at +/-4.5, measured from the centre of the landing cell.
        upright(Ink.MOSAIC,base.add(0,2.85,-4.44),3.04,2.69,0,1);
        var engine=base.add(-4,2.1,0);
        upright(Ink.DIAL,engine,1.9,1.9,Math.PI/2,1);
        plane(Ink.SEAL,engine.add(.09,0,0),new Vec3(0,Math.sin(time*.04),Math.cos(time*.04)),
                new Vec3(0,Math.cos(time*.04),-Math.sin(time*.04)),.96);
        disc(Ink.DIAL,base.add(0,5.36,0),3.3,time*.016,.93);
        for (int i=0;i<3;i++) {
            double flow=lite ? 0 : (time*.014+i/3.)%1;
            var waterfall=base.add(4.32-i*.12,2.9+flow*1.6-.8,0);
            upright(Ink.WATER,waterfall,1.82-i*.27,3.65,Math.PI/2,.62-.09*i);
        }
        if (!lite) for (int i=0;i<20;i++) {
            double h=(time*.022+i*.618)%1;
            var at=base.add(4.02-.3*Math.sin(i),h*5.8,1.54*Math.cos(5*i));
            plane(Ink.STAR,at,Z.scale(.07),Y.scale(.18),Math.sin(h*Math.PI));
        }
        for (var seal:SkyCourt.Seal.values()) {
            var spot=base.add(seal.x,.061,seal.z);
            boolean done=(seen&seal.bit())!=0;
            disc(done?Ink.DIAL:Ink.SEAL,spot,1.20,time*(done?.02:-.014),done||seal.ready(seen)?1:.2);
        }
        upright(Ink.WINGS,base.add(0,2.45,4.37),2.5,1.72,0,seen==15?1:.33);
        if ((seen&7)==7) upright(Ink.EYE,base.add(0,3.37,4.18),.85,.85,0,.9);
    }

    private void skyline(Vec3 center,SkyBattlePayload f,double clock) {
        var origin=center.add(SkyMemoryView.SKYLINE);
        if (origin.lengthSqr()>190*190) return;
        double age=f.restored() ? lite ? 201 : clock-f.restoredAt() : -1;
        double turn=Math.PI*(1-SkyMemoryView.ease(age/70));
        double c=Math.cos(turn),s=Math.sin(turn);
        var axis=SkyMemoryView.tilt(c,s,0);
        var depth=SkyMemoryView.tilt(0,0,-1);
        plane(Ink.DIAL,origin,axis.scale(34),depth.scale(34),age>100?.95:.63);
        if (!lite) {
            plane(Ink.COMETS,origin.add(0,-1,0),axis.scale(38),depth.scale(38),.66);
            disc(Ink.SEAL,center.add(0,25.9,0),12.5,-time*.006,.58);
        }
        if (age>=0) {
            upright(Ink.WINGS,origin.add(0,9,-20),34,21,0,.88*SkyMemoryView.ease((age-80)/34));
            if (!lite && age<174) for (int i=0;i<20;i++) {
                double a=i*Math.PI/10+.78;
                double progress=(age-142-(i%5)*2)/22;
                if (progress>0 && progress<1)
                    spark(origin.add(SkyMemoryView.tilt(22*Math.cos(a),-5,22*Math.sin(a))),
                            2.3,Math.sin(progress*Math.PI));
            }
            if (age<175) {
                double t=Math.clamp((age-95)/80,0,1);
                shaft(origin.add(0,-16,0),4+t*9,53,Math.sin(t*Math.PI)*.85);
                disc(Ink.BURST,origin.add(0,.8,0),t*43,time*.01,Math.sin(t*Math.PI));
            }
            if (age>115 && age<195) for (int i=0;i<48;i++) {
                double t=(age-115-i%8*3)/58;
                if (t<0 || t>=1) continue;
                double a=2.4*i, r=10+34*t;
                var at=origin.add(r*Math.cos(a),t*(8+i%11),r*Math.sin(a));
                upright(Ink.FEATHER,at,2.1,2+Math.sin(t*18+i),a*.7,Math.sin(t*Math.PI));
            }
        }
    }

    private void battle(Vec3 camera,Vec3 center,Layout map,SkyBattlePayload f,double age) {
        double spin=time*.021;
        transport(camera,map,f,age);
        if (f.phase()==Phase.SEALED) {
            int start=f.access()==SkyAccess.TEMPLE ? SkyAccess.TEMPLE_TICK :
                    f.access().outer()?SkyAccess.OUTER_TICK:SkyAccess.FIRST_TICK;
            double t=(f.tick()+age-start)/125;
            if (!lite && t>0 && t<1) {
                double envelope=Math.sin(t*Math.PI);
                for (var pad:map.stations()) if (f.cherry() || f.access().bank(pad.z<0))
                    shaft(pad.subtract(camera),2,5+8*t,envelope*.7);
                disc(Ink.COMETS,center.add(0,10-t*9,0),5+t*11,spin,envelope);
            }
            if (f.access()==SkyAccess.TEMPLE && f.tick()>=SkyAccess.CHARGE_TICK) {
                double charge=(f.tick()+age-SkyAccess.CHARGE_TICK)/(AWAKEN-SkyAccess.CHARGE_TICK);
                disc(Ink.DIAL,center.add(0,.08,0),3.35,spin,.95);
                if (!lite) shaft(center,1.7,2+charge*6,.35+charge*.35);
            }
        }
        if (f.phase()==Phase.RINGS) {
            int[] hp={f.west(),f.east(),f.north()};
            for (int i=0;i<3;i++) if (hp[i]>0) {
                var p=map.anchors().get(i).subtract(camera);
                disc(Ink.DIAL,p.add(0,.082,0),1.82,spin+i,.98);
                if (!lite) {
                    disc(Ink.COMETS,p.add(0,.25,0),1.35,-spin*2,.85);
                    upright(Ink.WINGS,p.add(0,1.08,0),1.28,.86,spin*.48,.86);
                    spark(p.add(0,1.5,0),.29,.68+.2*Math.sin(spin*3+i));
                }
            }
        }
        if (f.opened()) {
            var gate=map.gate().subtract(camera);
            disc(Ink.SEAL,gate.add(0,.055,0),1.52,spin,.94);
            upright(Ink.DIAL,gate.add(0,1.52,0),1.47,1.47,0,.82);
            if (!lite) shaft(gate,1.08,2.4,.4);
        }
        if (f.phase()==Phase.CORE || f.phase()==Phase.WARDEN) {
            disc(Ink.SEAL,center.add(0,.09,0),1.54,-spin,.86);
            if (f.phase()==Phase.CORE) {
                upright(Ink.WINGS,center.add(0,1.3,0),1.8,1,spin,.86);
                if (!lite) shaft(center,1,2+f.progress()*.07,.56);
            }
        }
        if (f.attack()>=0) {
            double fill=1-Math.clamp((f.impact()-age)/60.,0,1);
            var floor=center.add(0,.093,0);
            double alpha=lite?.68:.45+.5*fill;
            // Atlas outer ink ends at 234/256. Match the positive-Z half and the hollow shock exactly.
            switch (Attack.values()[f.attack()]) {
                case SWEEP -> disc(Ink.SWEEP,floor,SWEEP_RADIUS*256/234,0,alpha);
                case SHOCK -> disc(Ink.ANNULUS,floor,SHOCK_OUTER*256/234,0,alpha);
                case PRESSURE -> disc(Ink.DISC,floor,PRESSURE_RADIUS*256/234,spin,alpha);
                case BEAM -> plane(Ink.BEAM,floor,X.scale(BEAM_HALF_WIDTH*256/230),
                        Z.scale(-BEAM_HALF_LENGTH*256/230),alpha);
            }
        }
        var state=SkyAwakeningState.unpack(f.awakening());
        if (state.enabled()) awakened(camera,f,state,age);
        if (f.phase()==Phase.WARNING || f.phase()==Phase.FORTRESS) {
            if (f.phase()==Phase.FORTRESS && f.remaining()>=300) {
                var site=map.site(Site.values()[f.site()]).subtract(camera);
                double left=f.remaining()-age;
                for (int impact:new int[]{460,390,320}) {
                    double delta=left-impact;
                    if (delta>34 || delta< -10) continue;
                    disc(Ink.DISC,site.add(0,.084,0),6.55,0,lite?.46:.32+.45*(1-Math.abs(delta)/34));
                    if (!lite && delta<=0) {
                        shaft(site,1.9,12,1+delta/10);
                        disc(Ink.BURST,site.add(0,.19,0),1-delta*.6,spin,1+delta/10);
                    }
                }
            }
            for (var point:java.util.List.of(map.site(Site.values()[f.site()]),map.deck(Site.values()[f.site()]))) {
                var at=point.subtract(camera);
                disc(Ink.DIAL,at.add(0,.065,0),6.55,-spin*.45,.84);
                if (f.phase()==Phase.WARNING) disc(Ink.DISC,at.add(0,.08,0),6.55,0,.48);
                else if (!lite) disc(Ink.COMETS,at.add(0,.26,0),3.2,spin,.8);
            }
        }
    }

    private void awakened(Vec3 camera,SkyBattlePayload f,SkyAwakeningState state,double age) {
        boolean north=state.northOpen();
        var anchor=SkyAwakening.statueAnchor(f.cherry(),north).subtract(camera);
        boolean warn=state.statueState()==SkyAwakening.StatueState.JUDGEMENT_WARN;
        upright(warn?Ink.EYE:Ink.WINGS,anchor.add(0,5,0),7.8,5.5,0,warn?1:.68);
        disc(Ink.DIAL,anchor.add(0,3,0),5,time*.015,.86);
        if (warn) {
            double t=1-Math.clamp((state.statueTicks()-age)/SkyAwakening.STATUE_WARN,0,1);
            for (var p:SkyAwakening.strikeZones(f.cherry(),north,state.statuePattern())) {
                var spot=p.subtract(camera);
                disc(Ink.DISC,spot.add(0,.053,0),SkyAwakening.STATUE_STRIKE_RADIUS*256/234,0,lite?.75:.45+t*.5);
                if (!lite) upright(Ink.EYE,spot.add(0,4-t*2,0),1,.75,0,.5+t*.42);
            }
        }
        if (state.shiftPhase()==SkyAwakening.ShiftPhase.STABLE) return;
        for (var link:SkyAwakening.preview(f.cherry(),!north).links()) {
            var run=link.end().subtract(link.start());
            var width=run.cross(Y).normalize();
            plane(Ink.FLOW,link.start().lerp(link.end(),.5).subtract(camera).add(0,.16,0),
                    run.scale(.5),width.scale(1.6),.84);
            if (!lite) spark(link.start().lerp(link.end(),time%30/30).subtract(camera).add(0,.3,0),.36,.92);
        }
    }
}
