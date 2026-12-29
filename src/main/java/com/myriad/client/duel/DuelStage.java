package com.myriad.client.duel;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.DuelView;
import java.util.ArrayList;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.level.Level;
import com.myriad.game.arena.MatchArena;

/** Single depth-tested batch in court-local coordinates. No entities, world edits or hidden inputs. */
public final class DuelStage {
    private static final int BLUE=0x53bfff, RED=0xff644e, GOLD=0xffd37b;
    private static final int SEGMENTS=128;
    private static final double[] X=new double[SEGMENTS+1], Z=new double[SEGMENTS+1];
    static {
        for(int i=0;i<=SEGMENTS;i++) {
            X[i]=Math.cos(i*Math.TAU/SEGMENTS);
            Z[i]=Math.sin(i*Math.TAU/SEGMENTS);
        }
    }

    private static final Fan[] AUDIENCE=audience();

    private final VertexConsumer out;
    private final PoseStack.Pose pose;
    private final DuelView view;
    private final boolean lite;
    private final double time;
    private final int winner;
    private final boolean finale, victory;

    private DuelStage(VertexConsumer out, PoseStack.Pose pose, DuelView view, double time, boolean lite) {
        this.out=out;
        this.pose=pose;
        this.view=view;
        this.lite=lite;
        this.time=time;
        victory="BREAK".equals(view.phase()) && !view.status().endsWith("draw");
        finale=victory && view.status().startsWith("final_");
        winner=view.status().endsWith("win")==view.self().blue()?BLUE:RED;
    }

    public static void collectSubmits(LevelRenderContext context) {
        if (!DuelClient.active()) return;
        var mc=Minecraft.getInstance();
        var eye=context.levelState().cameraRenderState.pos;
        var center=DuelArena.center();
        if (mc.level==null || eye==null || eye.distanceToSqr(center)>90*90
                || !mc.level.dimension().equals(Level.OVERWORLD) && !mc.level.dimension().equals(MatchArena.ARENA_3V3_KEY)) return;
        DuelView v=DuelClient.view();
        boolean lite=PageArt.lightweight() || mc.options.particles().get()!=ParticleStatus.ALL;
        boolean still=LobbyClient.reducedMotion() || Option.FLASH_LIMIT.on();
        double time=still ? 0 : DuelClient.visualTime(mc);
        var stack=context.poseStack();
        stack.pushPose();
        stack.translate(center.x-eye.x,center.y-eye.y,center.z-eye.z);
        context.submitNodeCollector().submitCustomGeometry(stack,RenderTypes.debugQuads(),
                (pose,out)-> new DuelStage(out,pose,v,time,lite).draw());
        stack.popPose();
    }

    private void draw() {
        boolean fight="FIGHT".equals(view.phase());
        boolean countdown="COUNTDOWN".equals(view.phase());
        boolean gate=countdown || "PREPARE".equals(view.phase()) || "PICK".equals(view.phase());
        boolean warning=view.elapsed()>=1000 && !"BREAK".equals(view.phase());
        boolean closing=warning && view.elapsed()>=1200;
        double pulse=.5+.5*Math.sin(time*.18);
        if(closing) {
            double r=view.radius();
            // A raised, continuous lip remains legible over the half-step and the outer shoulder.
            ring(r-.12,r+.12,.066,0xffffe29a);
            ring(r-.42,r+.42,.05,0x62ffbd50);
            wall(r,.03,1.35,0x91ffab39,0x05ff7330);
            wall(r,1.08,1.17,0xebffd875,0xabffae38);
            ring(r,24,.032,0x64a51c28);
            raised(r);
            if(view.elapsed()>=1700) {
                ring(5.42,5.56,.04,0xe8ffcd65);
                ring(.5,5.4,.02,0x2dffdc78);
            }
        } else {
            ring(.42,1.0,.036,0x3860d8df);
            for(int i=0;i<3;i++) {
                boolean light=countdown && view.ticks()<=60-20*i;
                double radius=2+i*2.8;
                ring(radius-.05,radius+.05,.04,light?0xfbffdc88:0x5384f1ff);
            }
            if(warning) {
                ring(19,19.35,.06,0xc6ffc15b);
                wall(23.7,1.05,1.6,alpha(GOLD,.65+.3*pulse),0x12ff7c30);
            }
            if(fight && view.elapsed()<28) {
                double r=1+view.elapsed()*.81;
                ring(r-.7,r,.10,alpha(GOLD,1-view.elapsed()/28.));
            }
        }
        if(gate) for(int sign:new int[]{-1,1}) {
            int color=sign<0?BLUE:RED;
            double height=countdown ? Math.max(.02,view.ticks()/15.) : 4.;
            panel(sign*15,0,-3,3,height,alpha(color,.34));
            panel(sign*15.03,height-.06,-3,3,.06,alpha(GOLD,.89));
        }
        stars(warning,pulse);
        gates();
        crowd(fight && view.elapsed()<42);
    }

    private static int alpha(int color,double intensity) {
        return (Math.clamp((int)(intensity*255),0,255)<<24)|(color&0xffffff);
    }

    private void point(double x,double y,double z,int color) {
        out.addVertex(pose,(float)x,(float)y,(float)z).setColor(color);
    }

    private void ring(double inner,double outer,double y,int color) {
        int step=lite?2:1;
        for(int i=0;i<SEGMENTS;i+=step) {
            point(inner*X[i],y,inner*Z[i],color);
            point(inner*X[i+step],y,inner*Z[i+step],color);
            point(outer*X[i+step],y,outer*Z[i+step],color);
            point(outer*X[i],y,outer*Z[i],color);
        }
    }

    private void wall(double r,double from,double to,int bottom,int top) {
        int step=lite?2:1;
        for(int i=0;i<SEGMENTS;i+=step) {
            point(r*X[i],from,r*Z[i],bottom);
            point(r*X[i],to,r*Z[i],top);
            point(r*X[i+step],to,r*Z[i+step],top);
            point(r*X[i+step],from,r*Z[i+step],bottom);
        }
    }

    // Raised diagonals in duel_terrain.court. Only colour the top face outside the current circle.
    private void raised(double radius) {
        for(int x=7;x<24;x++) for(int z=7;z<24;z++) {
            double d=Math.sqrt(x*x+z*z);
            if(d<=Math.max(radius,19.5) || d>24) continue;
            double y=(Math.min(d-19.5,Math.min(x,z)-6)>1.45?1:.5)+.026;
            for(int a=-1;a<=1;a+=2) for(int b=-1;b<=1;b+=2) {
                double cx=x*a,cz=z*b;
                point(cx-.5,y,cz-.5,0x76b51e29);
                point(cx-.5,y,cz+.5,0x76b51e29);
                point(cx+.5,y,cz+.5,0x76b51e29);
                point(cx+.5,y,cz-.5,0x76b51e29);
            }
        }
    }

    private void stars(boolean warning,double pulse) {
        double orbit=finale || time==0 ? 0 : time*.007+Math.max(0,view.elapsed()-1000)*.023;
        for(int layer=0;layer<3;layer++) {
            double radius=13+layer*5;
            double tilt=layer==0?.52:layer==1?-.34:.23;
            double angle=orbit*(layer==1?-1:1)+layer*1.81;
            double c=Math.cos(angle),s=Math.sin(angle);
            double skew=Math.cos(tilt),lift=Math.sin(tilt);
            int step=lite?4:1;
            for(int i=0;i<SEGMENTS;i+=step) {
                int j=i+step;
                double x1=radius*(c*X[i]-s*Z[i]*skew),z1=radius*(s*X[i]+c*Z[i]*skew);
                double x2=radius*(c*X[j]-s*Z[j]*skew),z2=radius*(s*X[j]+c*Z[j]*skew);
                double y1=24+radius*Z[i]*lift,y2=24+radius*Z[j]*lift;
                int trim=warning?0xffffdb89:0xffe5ac62;
                int body=warning?0xd8f7993d:0xf6744228;
                point(x1,y1-.17,z1,body);point(x1,y1+.17,z1,trim);
                point(x2,y2+.17,z2,trim);point(x2,y2-.17,z2,body);
                point(x1*.985,y1-.17,z1*.985,trim);point(x2*.985,y2-.17,z2*.985,body);
                point(x2*1.015,y2-.17,z2*1.015,trim);point(x1*1.015,y1-.17,z1*1.015,body);
                if(i%16==0) jewel(x1,y1,z1,.48,.88,0xfff8ca79,0xfffff2d0);
            }
        }
        double r=view.elapsed()>=1700 ? 4+Math.min(3,(view.elapsed()-1700)*.1):3.6;
        for(int i=0;i<8;i++) {
            double angle=orbit+i*Math.PI/4;
            jewel(Math.cos(angle)*r,24+pulse,Math.sin(angle)*r,.33,1.4,0x9986e1ff,0xffd6fcff);
        }
        if(finale) {
            wall(1,0,43,alpha(winner,.60),alpha(winner,.08));
            wall(1.6,0,31,alpha(winner,.29),alpha(winner,.01));
            ring(1.6,2.1,.08,alpha(winner,.88));
        }
    }

    private void jewel(double x,double y,double z,double w,double h,int edge,int glow) {
        point(x-w,y,z,edge);point(x,y+h,z,glow);point(x+w,y,z,edge);point(x,y-h,z,glow);
        point(x,y,z-w,edge);point(x,y+h,z,glow);point(x,y,z+w,edge);point(x,y-h,z,glow);
    }

    private void panel(double x,double y,double a,double b,double height,int color) {
        point(x,y,a,color);point(x,y+height,a,color);point(x,y+height,b,color);point(x,y,b,color);
    }

    private void gates() {
        for(int sign=-1;sign<=1;sign+=2) {
            int color=sign<0?BLUE:RED;
            int score=view.self().blue()==(sign<0)?view.self().score():view.rival().score();
            for(int i=0;i<2;i++) {
                double z=(2*i-1)*4.12;
                panel(sign*22.96,5,z-.15,z+.15,3,alpha(color,.91));
                jewel(sign*22.9,9,z*.39,.65,1.05,alpha(color,.84),score>i?0xfffff1a9:0x43314657);
                if(finale && winner==color) {
                    double drop=7*Math.clamp((60-view.ticks())/28.,.01,1.);
                    panel(sign*22.91,14-drop,z*1.8-1.25,z*1.8+1.25,drop,alpha(color,.9));
                    panel(sign*22.87,14-drop,z*1.8-1.25,z*1.8+1.25,.19,0xffffd378);
                    if(drop>3) jewel(sign*22.82,12,z*1.8,.62,1.26,0xffffdb73,0xfffffae0);
                }
            }
        }
    }

    private record Fan(double x,double y,double z,double tx,double tz,int costume,int faction,
                       double offset,double height,boolean flag) {}

    private static Fan[] audience() {
        int[] robes={0x94c5fe,0xebb5e7,0xe7d9ab,0x91cdd9,0xbbacf7,0xf29590,0xbcf7db};
        var fans=new ArrayList<Fan>();
        for(int tier=0;tier<3;tier++) for(int row=0;row<3;row++) {
            int count=84+tier*12;
            double r=26.5+tier*5+row;
            for(int j=0;j<count;j++) {
                double a=Math.TAU*(j+row*.46+tier*.13)/count;
                double x=Math.round(r*Math.cos(a)),z=Math.round(r*Math.sin(a));
                if(Math.abs(z)<.31*r || Math.abs(x)<.09*r) continue;
                int seed=31*j+17*row+tier*13;
                double y=Math.floor(Math.hypot(x,z))-21;
                fans.add(new Fan(x,y,z,-Math.sin(a),Math.cos(a),robes[seed%robes.length],
                        x<0 ? BLUE : RED,seed*.72,1.63+.07*(seed%6),seed%13==0));
            }
        }
        return fans.toArray(Fan[]::new);
    }

    private void crowd(boolean start) {
        for(int i=0;i<AUDIENCE.length;i+=lite?3:1) {
            var f=AUDIENCE[i];
            double wave=.5+.5*Math.sin(time*.083+f.offset);
            boolean lit=victory && (60-view.ticks())>Math.abs(f.z)*.75;
            double cheer=lit || start ? 1:0;
            double y=f.y+wave*(.06+.25*cheer);
            int suit=lit?winner:f.costume;
            strip(f,y,-.34,.34,-.27,.27,f.height-.47,alpha(suit,.43),alpha(suit,.86));
            strip(f,y+f.height-.47,-.22,.22,-.22,.22,.44,alpha(suit,.89),0xd9fff4e5);
            if(lite) continue;
            strip(f,y+.38,-.29,.29,-.3,.3,.13,alpha(f.faction,.76),0xfbffe2a8);
            for(int sign=-1;sign<=1;sign+=2) {
                double hand=sign*(.42+wave*.17);
                strip(f,y+f.height-.6,sign*.24,sign*.38,hand,hand+sign*.13,
                        -.58+1.12*cheer+wave*.23,alpha(suit,.68),0xccfff5f1);
            }
            if(f.flag) {
                double end=.7+wave*.51;
                strip(f,y+.64,.55,.6,end,end+.05,2.3,0xff916236,0xffefcb77);
                strip(f,y+2.17,end-.13,end+1.13,end,end+1.18,.73,alpha(f.faction,.83),alpha(f.faction,.96));
            }
        }
    }

    private void strip(Fan f,double y,double a,double b,double c,double d,double height,int low,int high) {
        point(f.x+a*f.tx,y,f.z+a*f.tz,low);point(f.x+b*f.tx,y,f.z+b*f.tz,low);
        point(f.x+d*f.tx,y+height,f.z+d*f.tz,high);point(f.x+c*f.tx,y+height,f.z+c*f.tz,high);
    }
}
