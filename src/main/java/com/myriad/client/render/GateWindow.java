package com.myriad.client.render;

import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGarden;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;

/** A cropped station sight. The server grants a silhouette for this ray; never scan remote entities. */
final class GateWindow {
    private GateWindow() {}
    // Depth-writing geometry keeps the aperture behind the silhouettes, regardless of translucent sorting.
    // One fixed texel tints each flat face. No pass samples the screen or uploads an image.
    private static final net.minecraft.resources.Identifier TINT=
            net.minecraft.resources.Identifier.withDefaultNamespace("textures/block/white_concrete.png");

    private record Panel(double u,double v,double depth,boolean floor,int color) {}
    private static List<Panel> surfaces=List.of();
    private static RealmGate.Mouth scene;
    private static long sampled;

    static void clear() { surfaces=List.of(); scene=null; }

    private static int palette(BlockState block) {
        if (block.is(Blocks.SEA_LANTERN)) return 0xffabfff5;
        if (block.is(Blocks.GOLD_BLOCK)) return 0xffc9964c;
        if (block.is(Blocks.DARK_PRISMARINE)) return 0xff1e5e62;
        if (block.is(Blocks.LAPIS_BLOCK)) return 0xff345886;
        if (block.is(Blocks.CHISELED_QUARTZ_BLOCK)) return 0xffa3a98b;
        if (block.is(Blocks.QUARTZ_BLOCK)) return 0xff8faaa8;
        if (block.is(Blocks.SMOOTH_QUARTZ)) return 0xff799795;
        return 0;
    }

    /** Sample the public court only. No entity traversal, hall blocks, resource reads, chunk
     * requests or nested render passes. The aperture plane is reprojected from the current eye. */
    private static List<Panel> sample(Vec3 base,RealmGate.Mouth exit) {
        var level=Minecraft.getInstance().level;
        long t=level.getGameTime();
        if (exit.equals(scene) && t>=sampled && t-sampled<10) return surfaces;
        var panels=new ArrayList<Panel>();
        var start=BlockPos.containing(exit.center());
        var right=exit.frame().right();
        for (int d=16;d>=0;d--) for (int u=-9;u<=9;u++) {
            var pos=start.relative(exit.frame().forward(),d)
                    .offset(-(int)right.x*u,0,-(int)right.z*u);
            if (Math.abs(pos.getX()+.5-base.x)>10 || Math.abs(pos.getZ()+.5-base.z)>10
                    || !level.isLoaded(pos)) continue;
            int tile=palette(level.getBlockState(pos.below(2)));
            if (tile!=0 && d>0) panels.add(new Panel(u,-1.5,d,true,tile));
            if (d==0) continue;
            for (int dy=-1;dy<=2;dy++) {
                int color=palette(level.getBlockState(pos.above(dy)));
                if (color!=0) panels.add(new Panel(u,dy,d-.5,false,color));
            }
        }
        sampled=t;
        scene=exit;
        surfaces=List.copyOf(panels);
        return surfaces;
    }

    static void collect(LevelRenderContext context,Vec3 camera,RealmGate.Window window) {
        if (window==null) return;
        var base=window.cherry()?SkyGarden.ALTAR:SkyEncounter.CENTER;
        var mouth=RealmGate.station(base,window.entry());
        var eye=mouth.frame().local(camera.subtract(mouth.center()));
        if (eye.z<.05 || eye.z>2.1 || Math.abs(eye.x)>1.5 || Math.abs(eye.y)>1.5
                || !Minecraft.getInstance().player.isShiftKeyDown()) return;
        var panels=sample(base,RealmGate.station(base,window.exit()));
        var right=mouth.frame().right();
        var center=mouth.center().subtract(camera);
        var normal=mouth.frame().forward().getUnitVec3();
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.entitySolid(TINT),(pose,buf)->{
            class Aperture {
                void at(double x,double y,double z,int color) {
                    buf.addVertex(pose,(float)(center.x+right.x*x+normal.x*z),
                            (float)(center.y+y),(float)(center.z+right.z*x+normal.z*z))
                            .setColor(color|0xff000000).setUv(.5f,.5f)
                            .setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                            .setLight(0xf000f0).setNormal(pose,0,1,0);
                }
                void rect(double x,double y,double w,double h,double z,int color) {
                    double l=Math.max(-1.48,x-w),r=Math.min(1.48,x+w);
                    double b=Math.max(-1.48,y-h),t=Math.min(1.48,y+h);
                    if (l>=r || b>=t) return;
                    at(l,b,z,color);
                    at(r,b,z,color);
                    at(r,t,z,color);
                    at(l,t,z,color);
                }
                void project(Panel panel) {
                    double u=panel.u,v=panel.v;
                    // Project a floor trapezoid or an upright public block face into local gate space.
                    double near=panel.floor ? panel.depth-.5 : panel.depth;
                    double far=panel.floor ? panel.depth+.5 : panel.depth;
                    double lo=panel.floor ? v : v-.5,hi=panel.floor ? v : v+.5;
                    double k0=eye.z/(eye.z+near),k1=eye.z/(eye.z+far);
                    double y0=Math.clamp(eye.y+(lo-eye.y)*k0,-1.47,1.47);
                    double y1=Math.clamp(eye.y+(hi-eye.y)*k1,-1.47,1.47);
                    if (y1<=y0) return;
                    double l0=Math.clamp(eye.x+(u-.5-eye.x)*k0,-1.47,1.47);
                    double r0=Math.clamp(eye.x+(u+.5-eye.x)*k0,-1.47,1.47);
                    double l1=Math.clamp(eye.x+(u-.5-eye.x)*k1,-1.47,1.47);
                    double r1=Math.clamp(eye.x+(u+.5-eye.x)*k1,-1.47,1.47);
                    if (r0<=l0 && r1<=l1) return;
                    double z=.004+(17-panel.depth)*.00028;
                    at(l0,y0,z,panel.color);
                    at(r0,y0,z,panel.color);
                    at(r1,y1,z,panel.color);
                    at(l1,y1,z,panel.color);
                }
                void rim(double x,double y,double w,double h,double weight,double z,int color) {
                    for (int sign:new int[]{-1,1}) {
                        rect(x,y+h*sign,w,weight,z,color);
                        rect(x+w*sign,y,weight,h-weight,z,color);
                    }
                }
            }
            var a=new Aperture();
            a.rect(0,0,1.48,1.48,.002,0xff193846);
            for (var panel:panels) a.project(panel);
            a.rim(0,0,1.44,1.44,.026,.009,0xffe5b875);
            a.rim(0,0,1.35,1.35,.009,.012,0xff6ae8eb);
            for (int i=0;i<window.hops();i++) {
                double radius=.54/(i+1);
                a.rim(0,0,radius,radius,.005,.014+i*.002,0x996ad7e4);
            }
            if (window.height()==0) return;
            double x=window.x()/80., y=window.y()/80., h=window.height()/80.;
            a.rect(x,y+h*.35,h*.12,h*.12,.022,0xffffd79c);
            a.rect(x,y+h*.38,h*.125,h*.025,.023,0xff7b3831);
            a.rect(x,y+h*.045,h*.13,h*.16,.022,0xffff865f);
            a.rect(x,y-h*.07,h*.14,h*.025,.023,0xff733432);
            for (int sign:new int[]{-1,1}) {
                a.rect(x+sign*h*.171,y+h*.05,h*.036,h*.147,.022,0xffffad71);
                a.rect(x+sign*h*.075,y-h*.3,h*.058,h*.17,.022,0xfff97856);
                a.rect(x+sign*h*.075,y-h*.43,h*.061,h*.05,.023,0xff81453c);
            }
            for (int i:new int[]{-1,1}) for (int j:new int[]{-1,1}) {
                a.rect(x+i*h*.26,y+j*h*.47,.004,h*.08,.027,0xfffbe9c5);
                a.rect(x+i*h*.21,y+j*h*.55,h*.054,.004,.028,0xfffbe9c5);
            }
        });
    }
}
