package com.myriad.client.render;

import com.myriad.client.LobbyClient;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.TideBasin.View;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** Render only the public surface and the viewer's own exposure. No terrain or entity scans. */
final class TideView {
    private TideView() {}

    static Component caption(GuiGraphicsExtractor gui,View water) {
        var label=Component.translatable("myriad.tide."+water.phase().name().toLowerCase(Locale.ROOT));
        if (water.depth()>0) {
            int w=gui.guiWidth(),h=gui.guiHeight();
            int tint=water.depth()>=60?0x65082c68:0x39065d79;
            gui.fillGradient(0,0,w,h/3,tint,0x00114a70);
            gui.fillGradient(0,h*2/3,w,h,0x00114a70,tint);
            label.append(" · ").append(Component.translatable("myriad.tide.depth",
                    water.depth()/10+"."+water.depth()%10));
        }
        if (water.pressure()>0) label.append(" · ").append(Component.translatable("myriad.tide.pressure",
                Math.ceilDiv(water.pressure(),10)));
        return label;
    }

    static void collect(LevelRenderContext context,Vec3 camera,View water,long tick) {
        var origin=(water.cherry()?SkyGarden.ALTAR:SkyEncounter.CENTER).subtract(camera);
        if (origin.lengthSqr()>72*72) return;
        int sign=water.cherry()?1:-1;
        int cut=water.strong()?2:4;
        boolean still=LobbyClient.reducedMotion() || Option.FLASH_LIMIT.on();
        double angle=still?0:Math.floorMod(tick,120)*Math.TAU/120;
        int lines=Option.EFFECTS.value()<2 ? 2 : 5;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            class Surface {
                void edge(double x1,double z1,double x2,double z2,int bottom,int top) {
                    if (top==bottom) return;
                    float a=(float)(origin.x+x1),b=(float)(origin.z+z1*sign);
                    float c=(float)(origin.x+x2),d=(float)(origin.z+z2*sign);
                    float y=(float)(origin.y+bottom+.018),h=(float)(origin.y+top+.018);
                    buf.addVertex(pose,a,y,b).setColor(0x88134b7d);
                    buf.addVertex(pose,c,y,d).setColor(0x88134b7d);
                    buf.addVertex(pose,c,h,d).setColor(0x453ae3ee);
                    buf.addVertex(pose,a,h,b).setColor(0x453ae3ee);
                }

                void band(double from,double to,int height,int color) {
                    if (height==0) return;
                    for (int side:new int[]{-10,10}) edge(side,from,side,to,0,height);
                    double start=Math.min(from*sign,to*sign), end=Math.max(from*sign,to*sign);
                    // Keep the skin and trim off both the walkable deck and one another.
                    var plane=new SkyView.Halo(pose,buf,origin.add(0,height+.018,0));
                    plane.strip(-10,10,start,end,color);
                    var foam=new SkyView.Halo(pose,buf,origin.add(0,height+.044,0));
                    foam.strip(-10,10,start,start+.035,0xcb8ce4ed);
                    foam.strip(-10,10,end-.035,end,0xcb8ce4ed);
                    for (int i=0;i<lines;i++) {
                        double wave=start+(end-start)*(i+1)/(lines+1);
                        double x=(i%2==0?-4:4)+Math.cos(angle+i)*1.6;
                        foam.strip(x-2,x+2,wave-.025,wave+.025,0x98b6f7fa);
                    }
                }
            }
            var surface=new Surface();
            surface.band(-10,-1.5,water.shoal(),0x5222b6c4);
            surface.band(-1.5,1.5,water.crossing(),0x5222b6c4);
            surface.band(1.5,cut,water.shoal(),0x5222b6c4);
            surface.band(cut,10,water.trench(),0x612778bc);
            surface.edge(-10,-10,10,-10,0,water.shoal());
            surface.edge(-10,10,10,10,0,water.trench());
            for (double z:new double[]{-1.5,1.5}) surface.edge(-10,z,10,z,water.crossing(),water.shoal());
            surface.edge(-10,cut,10,cut,water.shoal(),water.trench());
            var vent=origin.add(0,.12,9*sign);
            for (int i=0;i<3;i++) {
                double y=i*.7+.18*Math.sin(angle+i);
                new SkyView.Halo(pose,buf,vent.add(0,y+.21,0)).band(1.35-i*.21,.045,0,0,40,0xff90f8fa);
            }
        });
    }
}
