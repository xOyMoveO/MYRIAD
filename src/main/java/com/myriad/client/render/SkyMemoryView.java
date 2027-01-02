package com.myriad.client.render;

import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyCamps;
import com.myriad.game.realm.SkyCourt;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.network.payload.SkyBattlePayload;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.phys.Vec3;

/** SKY-SKY-001 / SKY-VFX-004. Only server timestamps advance the reconstruction, even on rejoin. */
final class SkyMemoryView {
    private static final int GOLD=0xffffd479, ICE=0xff88fafa, PALE=0xfffff4cc, DARK=0xff336479;
    private static CherryRiftAnimation belfry, sentinel;
    private ItemStackRenderState[] towers=new ItemStackRenderState[0], guard=new ItemStackRenderState[0];

    static void reload(ResourceManager manager) {
        belfry=CherryRiftAnimation.load(manager,"cloudforge_sky_belfry");
        sentinel=CherryRiftAnimation.load(manager,SkyCamps.Form.SENTINEL.model);
    }

    // Cant the distant city towards the field so that the windows remain visible from below.
    static final float TILT=(float)Math.toRadians(22);
    static final Vec3 SKYLINE=new Vec3(0,62,-65);
    static Vec3 tilt(double x,double y,double z) {
        return new Vec3(x,y*Math.cos(TILT)-z*Math.sin(TILT),y*Math.sin(TILT)+z*Math.cos(TILT));
    }

    static double ease(double t) {
        t=Math.clamp(t,0,1);
        return t*t*(3-2*t);
    }

    void collect(LevelRenderContext context, Vec3 camera, SkyBattlePayload frame, int quality, boolean reduced) {
        var layout=SkyEncounter.layout(frame.cherry());
        var court=layout.court().subtract(camera);
        double time=frame.tick()+SkyBattleView.age()+context.levelState().worldPartialTicks;
        if (frame.visitUntil()>0 && court.lengthSqr()<16*16) {
            gallery(context,court,frame.seals(),reduced ? 0 : time);
            return;
        }
        if (belfry==null) return;
        var mc=Minecraft.getInstance();
        towers=belfry.prepare(mc.getItemModelResolver(),mc.player,towers);
        var center=layout.center().subtract(camera);
        if (frame.access()!=SkyAccess.TEMPLE) {
            // Inaccessible sanctuary preview stays well above the eventual walkable surface.
            tower(context,center.add(0,13,0),9,Math.PI,false,0,false);
        }
        var origin=center.add(SKYLINE);
        if (origin.lengthSqr()>190*190) return;
        double age=frame.restored() ? reduced ? 200 : time-frame.restoredAt() : -1;
        double turn=Math.PI*(1-ease(age/70));
        int rings=quality==0 ? 1 : 2;
        for (int ring=0;ring<=rings;ring++) {
            int count=ring==0 ? 1 : ring*(quality==0 ? 6 : 10);
            for (int i=0;i<count;i++) {
                double angle=Math.TAU*i/count+ring*.39;
                double scatter=1-ease((age-58-ring*6-i%4*3)/42);
                double radius=ring*(11+scatter*2.2);
                double x=Math.cos(angle)*radius, z=Math.sin(angle)*radius;
                double y=ring==0 ? 0 : -ring*2+scatter*(i%3-1)*4;
                var at=origin.add(tilt(x*Math.cos(turn)-y*Math.sin(turn),x*Math.sin(turn)+y*Math.cos(turn),z));
                boolean lit=age>=106+ring*18+(i%5)*2;
                tower(context,at,ring==0 ? 21 : (float)(13-ring*2+i%3),turn,lit,angle,true);
            }
        }
    }

    private void tower(LevelRenderContext context, Vec3 at, float scale, double turn, boolean lit, double angle, boolean skyline) {
        var pose=context.poseStack();
        pose.pushPose();
        try {
            pose.translate(at.x,at.y,at.z);
            if (skyline) pose.rotate(Axis.XP,TILT);
            pose.rotate(Axis.ZP,(float)turn);
            pose.rotate(Axis.YP,(float)-angle);
            pose.scale(scale,scale,scale);
            pose.translate(0,.5,0);
            belfry.submit(belfry.idle,0,towers,pose,context.submitNodeCollector(),lit?0x00f000f0:0x00700080,
                    OverlayTexture.NO_OVERLAY,0);
            if (!lit) return;
            context.submitNodeCollector().submitCustomGeometry(pose,RenderTypes.debugQuads(),(p,buf)->{
                var lights=new SkyView.Halo(p,buf,Vec3.ZERO);
                var keel=new SkyView.Halo(p,buf,new Vec3(0,-.676,0));
                keel.band(.16,.018,0,0,16,GOLD);
                keel.crystal(.072,.12,0);
                for (int s:new int[]{-1,1}) for (int row=0;row<3;row++) for (int col=-1;col<=1;col++) {
                    double y=(-11+row*4)/32., a=col*.1, edge=s*.192;
                    int color=col==0 ? PALE : GOLD;
                    lights.box(a-.021,a+.021,y,y+.073,edge-.003,edge+.003,color,color,color,color);
                    lights.box(edge-.003,edge+.003,y,y+.073,a-.021,a+.021,color,color,color,color);
                }
            });
        } finally { pose.popPose(); }
    }

    // Each wall is one stop. The guardian only opens the archive for this visitor.
    private void gallery(LevelRenderContext context, Vec3 base, int seen, double time) {
        if (sentinel!=null) {
            var mc=Minecraft.getInstance();
            guard=sentinel.prepare(mc.getItemModelResolver(),mc.player,guard);
            var pose=context.poseStack();
            pose.pushPose();
            try {
                pose.translate(base.x,base.y+1.2,base.z+4);
                pose.rotate(Axis.YP,(float)Math.PI);
                pose.scale(2,2,2);
                var clip=seen==15 && time>0 ? sentinel.move : sentinel.idle;
                sentinel.submit(clip,(float)(time%clip.duration()),guard,pose,context.submitNodeCollector(),
                        (seen&7)==7 ? 0x00f000f0 : 0x00600080,OverlayTexture.NO_OVERLAY,0);
            } finally { pose.popPose(); }
        }
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            for (var seal:SkyCourt.Seal.values()) {
                var at=base.add(seal.x,.045,seal.z);
                var sigil=new SkyView.Halo(pose,buf,at);
                int color=(seen&seal.bit())!=0 ? GOLD : seal.ready(seen) ? ICE : DARK;
                sigil.band(1.1,.095,0,0,32,color);
                for (int i=0;i<4;i++) sigil.diamond(.85,i*Math.PI/2+time*.03,.18,.12,color);
            }
            // Three-dimensional mechanism inside the west wall dial.
            var wheel=new SkyView.Halo(pose,buf,base.add(-4,1.9,0));
            wheel.crystal(.35,.8,time*.04);
            for (int j=0;j<3;j++) {
                double turn=time*(j==1?-.035:.025);
                wheel.band(.66+j*.17,.065,j*.6,turn,36,(seen&1)==0?ICE:GOLD);
                for (int i=0;i<8;i++) wheel.diamond(.72+j*.17,turn+i*Math.PI/4,.12,.1,PALE);
            }
        });
    }
}
