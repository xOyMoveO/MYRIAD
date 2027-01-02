package com.myriad.client.render;

import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyAwakening;
import com.myriad.game.realm.SkyAwakeningState;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.game.realm.SkyCamps;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.myriad.network.MinimapProjection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Trial rendering follows public snapshots. The separate specimen and entrance previews stay fixture-only. */
public final class SkyView {
    public enum Layer { GROUND, SKY }
    private static SkyView current,live;
    private static CherryRiftAnimation wardenModel, statueModel, stoneModel;
    private static final int QUALITY=Math.clamp(Integer.getInteger("myriad.realmQuality",3),0,3);

    static void reload(net.minecraft.server.packs.resources.ResourceManager resources) {
        SkyMemoryView.reload(resources);
        wardenModel=CherryRiftAnimation.load(resources,"cloudforge_sky_warden");
        statueModel=CherryRiftAnimation.load(resources,"cloudforge_sky_colossus_statue");
        stoneModel=CherryRiftAnimation.load(resources,"cloudforge_sky_stone");
        live=null;
    }
    private final SkyMemoryView memory=new SkyMemoryView();
    private CherryRiftAnimation warden;
    private SkyCamps.Form display;
    private SkyCamps.Form submitted;

    public static boolean rendered(SkyCamps.Form form) {
        var sky=active();
        return sky!=null && sky.submitted==form;
    }
    private CherryRiftAnimation creature;
    private ItemStackRenderState[] parts = new ItemStackRenderState[0];
    private ItemStackRenderState[] statueParts = new ItemStackRenderState[0];
    private ItemStackRenderState[] stoneParts = new ItemStackRenderState[0];

    /** Inspect one specimen at a time in the temporary world. No fake contact in the combat map. */
    public static void specimen(SkyCamps.Form form) {
        var scene=active();
        if (scene==null) throw new IllegalStateException("Scene ended");
        scene.warden=null;
        scene.display=form;
        scene.creature=CherryRiftAnimation.load(Minecraft.getInstance().getResourceManager(),form.model);
        if (scene.creature==null) throw new IllegalStateException("Missing camp rig "+form);
        scene.parts=new ItemStackRenderState[0];
    }

    private void submitCamp(LevelRenderContext context, Vec3 camera) {
        var mc=Minecraft.getInstance();
        float age=level.getGameTime()-opens+context.levelState().worldPartialTicks;
        var motion=SkyCamps.motion(display,(long)age);
        float scale=switch(display) {
            case SPRITE -> 1.65f;
            case FALCON, SENTINEL -> 2.1f;
            case COLOSSUS -> 3.25f;
            case DRAKE -> 3.5f;
        };
        Vec3 at=top.add(0,scale*.58+motion.lift(),0).subtract(camera);
        var pose=context.poseStack();
        pose.pushPose();
        try {
            pose.translate(at.x,at.y,at.z);
            pose.rotate(com.mojang.math.Axis.YP,(float)(Math.PI/2));
            pose.scale(scale,scale,scale);
            parts=creature.prepare(mc.getItemModelResolver(),mc.player,parts);
            var clip=motion.telegraph() ? creature.attack : motion.grounded() ? creature.idle : creature.move;
            creature.submit(clip,age%clip.duration(),parts,pose,context.submitNodeCollector(),0x00f000f0,
                    OverlayTexture.NO_OVERLAY,0);
            submitted=display;
        } finally { pose.popPose(); }
    }
    private long wardenStart;

    public static void awaken() {
        var sky=active();
        if (sky==null) return;
        sky.warden=CherryRiftAnimation.load(Minecraft.getInstance().getResourceManager(),"cloudforge_sky_warden");
        if (sky.warden==null) throw new IllegalStateException("Missing Warden animation");
        sky.wardenStart=sky.level.getGameTime();
    }

    private void submitWarden(LevelRenderContext context, Vec3 camera) {
        if (warden==null) return;
        var mc=Minecraft.getInstance();
        var battle=SkyBattleView.current();
        var position=(battle==null ? new Vec3(.5,112,.5) : top.add(0,9,0)).subtract(camera);
        boolean projection=battle!=null && battle.phase()==SkyEncounter.Phase.FORTRESS && battle.remaining()>=300;
        if (projection) position=SkyEncounter.layout(battle.cherry()).deck(SkyEncounter.Site.values()[battle.site()])
                .add(0,5,0).subtract(camera);
        if (position.lengthSqr()>96*96) return;
        float time=level.getGameTime()-wardenStart+context.levelState().worldPartialTicks;
        if (battle!=null) {
            float partial=reduced ? 0 : context.levelState().worldPartialTicks;
            time=battle.attack()<0 ? reduced ? 0 : (battle.tick()%40+partial)%40
                    : reduced ? 40 : 100-Math.max(0,battle.impact()-SkyBattleView.age()-partial);
        }
        if (projection) {
            int left=battle.remaining()-SkyBattleView.age();
            int impact=left>=460 ? 460 : left>=390 ? 390 : 320;
            time=reduced ? 0 : 100-Math.max(0,left-impact);
        }
        boolean attacking=time>=40 && time<40+warden.attack.duration();
        var clip=attacking ? warden.attack : warden.idle;
        var pose=context.poseStack();
        pose.pushPose();
        try {
            pose.translate(position.x,position.y,position.z);
            pose.rotate(com.mojang.math.Axis.YP,(float)(-Math.PI/2));
            float size=projection?5.2f:12;
            pose.scale(size,size,size);
            parts=warden.prepare(mc.getItemModelResolver(),mc.player,parts);
            warden.submit(clip,attacking ? time-40 : time%clip.duration(),parts,pose,context.submitNodeCollector(),
                    0x00f000f0,OverlayTexture.NO_OVERLAY,0);
        } finally { pose.popPose(); }
    }

    /** Render the twin Awakened Giant Celestial Statues overlooking the North & South formations. */
    private void submitStatues(LevelRenderContext context, Vec3 camera, SkyBattlePayload battle) {
        if (statueModel == null || quality == 0) return;
        var mc = Minecraft.getInstance();
        var awaken = SkyAwakeningState.unpack(battle.awakening());
        if (!awaken.enabled()) return;
        boolean northActive = awaken.northOpen();
        var state = awaken.statueState();
        var shift = awaken.shiftPhase();
        float partial = reduced ? 0f : context.levelState().worldPartialTicks;
        float baseAge = (level.getGameTime() % 2400) + partial;
        statueParts = statueModel.prepare(mc.getItemModelResolver(), mc.player, statueParts);
        for (boolean north : new boolean[]{true, false}) {
            boolean awakened = (north == northActive);
            var anchor = SkyAwakening.statueAnchor(battle.cherry(), north).subtract(camera);
            if (anchor.lengthSqr() > 140 * 140) continue;
            float scale = awakened ? 10.5f : 8.6f;
            float yaw = north ? 0f : (float) Math.PI;
            var clip = !awakened ? statueModel.idle
                    : (state == SkyAwakening.StatueState.JUDGEMENT_WARN || state == SkyAwakening.StatueState.JUDGEMENT_STRIKE)
                            ? statueModel.attack
                    : shift != SkyAwakening.ShiftPhase.STABLE ? statueModel.move : statueModel.idle;
            float clipTime;
            if (!awakened || reduced) {
                clipTime = 0f;
            } else if (clip == statueModel.attack) {
                int left = Math.max(0, awaken.statueTicks() - SkyBattleView.age());
                clipTime = Math.clamp(statueModel.attack.duration() - left - partial, 0f, statueModel.attack.duration() - 0.01f);
            } else {
                clipTime = (baseAge * (clip == statueModel.move ? 1.0f : 0.7f)) % clip.duration();
            }
            var pose = context.poseStack();
            pose.pushPose();
            try {
                pose.translate(anchor.x, anchor.y, anchor.z);
                pose.rotate(com.mojang.math.Axis.YP, yaw);
                pose.scale(scale, scale, scale);
                statueModel.submit(clip, clipTime, statueParts, pose, context.submitNodeCollector(),
                        0x00f000f0, OverlayTexture.NO_OVERLAY, 0);
            } finally { pose.popPose(); }
        }
    }

    /** Render animated 3D Floating Starstones in live Sky City (temple crown & Awakened Conduit). */
    private void submitLiveStones(LevelRenderContext context, Vec3 camera, SkyBattlePayload battle) {
        if (stoneModel == null || quality == 0) return;
        var mc = Minecraft.getInstance();
        float partial = reduced ? 0f : context.levelState().worldPartialTicks;
        float age = reduced ? 0f : ((level.getGameTime() % 1200) + partial);
        stoneParts = stoneModel.prepare(mc.getItemModelResolver(), mc.player, stoneParts);
        var awaken = SkyAwakeningState.unpack(battle.awakening());
        record StoneSite(Vec3 pos, float scale) {}
        var sites = new java.util.ArrayList<StoneSite>(2);
        // Sculpted floating starstone crowning the temple/altar sanctuary
        if (battle.phase() != SkyEncounter.Phase.RINGS && battle.phase() != SkyEncounter.Phase.WARDEN) {
            sites.add(new StoneSite(top.add(0, 6.2, 0), 2.6f));
        }
        // Keep conduit starstone suspended well above the lower resonance crystal (+1.05) with zero overlap
        if (awaken.enabled()) {
            sites.add(new StoneSite(SkyAwakening.conduitPos(battle.cherry(), awaken.northOpen()).add(0, 3.85, 0), 1.85f));
        }
        for (var site : sites) {
            var pos = site.pos().subtract(camera);
            if (pos.lengthSqr() > 88 * 88) continue;
            var pose = context.poseStack();
            pose.pushPose();
            try {
                pose.translate(pos.x, pos.y, pos.z);
                pose.rotate(com.mojang.math.Axis.YP, (float) (-Math.PI / 2));
                pose.scale(site.scale(), site.scale(), site.scale());
                stoneModel.submit(stoneModel.idle, age % stoneModel.idle.duration(), stoneParts, pose,
                        context.submitNodeCollector(), 0x00f000f0, OverlayTexture.NO_OVERLAY, 0);
            } finally { pose.popPose(); }
        }
    }

    private final ClientLevel level;
    private final Vec3 foot, top;
    private final int quality;
    private final boolean reduced;
    private final long opens;
    private final boolean committed;

    private SkyView(ClientLevel level,Vec3 center,int quality,boolean reduced) {
        this.level=level;
        this.quality=quality;
        this.reduced=reduced;
        foot=top=center;
        opens=level.getGameTime();
        committed=true;
        warden=wardenModel;
    }

    private SkyView(ClientLevel level, SkyApproach ramp, int quality, boolean reduced,
                    int warningTicks, boolean committed) {
        this.level = level;
        this.quality = Math.clamp(quality,0,3);
        this.reduced = reduced;
        this.foot = ramp.ground(SkyApproach.Entry.INNER);
        this.top = ramp.landing();
        this.opens = level.getGameTime()+warningTicks;
        this.committed = committed;
    }

    public static void show(SkyApproach ramp, int quality, boolean reduced, int warningTicks, boolean committed) {
        var level = Minecraft.getInstance().level;
        if (level != null) current = new SkyView(level,ramp,quality,reduced,warningTicks,committed);
    }

    private static Garden garden;

    public static void showGarden() {
        var mc=Minecraft.getInstance();
        var stone=CherryRiftAnimation.load(mc.getResourceManager(),"cloudforge_sky_stone");
        if (stone==null) throw new IllegalStateException("Missing floating starstone");
        garden=new Garden(mc.level,stone);
    }

    public static boolean stoneRendered() {
        return garden!=null && garden.lastFrame>=garden.level.getGameTime()-2;
    }

    private static final class Garden {
        final ClientLevel level;
        final CherryRiftAnimation stone;
        final long start;
        long lastFrame=-1;
        ItemStackRenderState[] parts=new ItemStackRenderState[0];

        Garden(ClientLevel level,CherryRiftAnimation stone) {
            this.level=level;
            this.stone=stone;
            start=level.getGameTime();
        }

        void submit(LevelRenderContext context) {
            var mc=Minecraft.getInstance();
            if (level!=mc.level || mc.player==null || level.getGameTime()-start>800) {
                garden=null;
                return;
            }
            var camera=context.levelState().cameraRenderState.pos;
            if (camera==null) return;
            var center=com.myriad.game.realm.SkyGarden.ALTAR.add(0,4.9,0).subtract(camera);
            if (center.lengthSqr()>72*72) return;
            var pose=context.poseStack();
            pose.pushPose();
            try {
                pose.translate(center.x,center.y,center.z);
                pose.rotate(com.mojang.math.Axis.YP,(float)(-Math.PI/2));
                pose.scale(3.4f,3.4f,3.4f);
                parts=stone.prepare(mc.getItemModelResolver(),mc.player,parts);
                float age=level.getGameTime()-start+context.levelState().worldPartialTicks;
                stone.submit(stone.idle,age%stone.idle.duration(),parts,pose,context.submitNodeCollector(),
                        0x00f000f0,OverlayTexture.NO_OVERLAY,0);
                lastFrame=level.getGameTime();
            } finally { pose.popPose(); }
        }
    }

    public static void clear() { current=null; garden=null; live=null; }

    private static SkyView active() {
        if (current==null) return null;
        var mc = Minecraft.getInstance();
        if (mc.level!=current.level || mc.player==null || mc.level.getGameTime()>current.opens+400 && SkyBattleView.current()==null) clear();
        return current;
    }

    /** Rig assets are prepared on resource reload. A dropped frame never triggers an asset read. */
    public static void collect(LevelRenderContext context) {
        if (garden!=null) garden.submit(context);
        var camera=context.levelState().cameraRenderState.pos;
        if (camera==null) return;
        var battle=SkyBattleView.current();
        if (battle!=null) {
            var center=SkyEncounter.layout(battle.cherry()).center();
            int quality=Math.min(QUALITY,Option.EFFECTS.value());
            boolean reduced=LobbyClient.reducedMotion() || Option.FLASH_LIMIT.on();
            var level=Minecraft.getInstance().level;
            if (live==null || live.level!=level || !live.top.equals(center)
                    || live.quality!=quality || live.reduced!=reduced)
                live=new SkyView(level,center,quality,reduced);
            SkyBattleView.collect(context,camera,battle,reduced);
            if (battle.phase()==SkyEncounter.Phase.RINGS || battle.phase()==SkyEncounter.Phase.WARDEN
                    || battle.phase()==SkyEncounter.Phase.FORTRESS && battle.remaining()>=300)
                live.submitWarden(context,camera);
            if (SkyAwakening.unpackEnabled(battle.awakening()))
                live.submitStatues(context,camera,battle);
            live.submitLiveStones(context,camera,battle);
            live.skyline(context,camera,battle);
            live.memory.collect(context,camera,battle,quality,reduced);
            return;
        }
        live=null;
        if (SkyBattleView.visible()) {
            SkyBattleView.collectHint(context,camera);
            return;
        }
        var sky=active();
        if (sky==null || camera.distanceToSqr(sky.top)>96*96) return;
        if (sky.creature!=null) {
            sky.submitCamp(context,camera);
            return;
        }
        sky.submitWarden(context,camera);
        var center = sky.top.subtract(camera).add(0,4.5,0);
        double phase = sky.reduced ? 0 : (sky.level.getGameTime()%1200
                + context.levelState().worldPartialTicks)*Math.TAU/1200;
        int detail = sky.quality;
        int segments = 32+16*detail;
        int gold = sky.committed ? 0xfff8cf72 : 0xffffac4d;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.debugQuads(), (pose,buf)->{
            var halo = new Halo(pose,buf,center);
            halo.band(4.2,.19,0,phase,segments,gold);
            halo.band(4.55,.055,0,phase,segments,0xfff5f1d2);
            halo.band(5.35,.12,.35,-phase,segments,0xff56ded3);
            if (detail>0) halo.band(5.7,.055,.35,-phase,segments,0xffd3fffe);
            if (detail>1) halo.band(6.2,.085,-.32,phase,segments,0xffffe2a0);
            for (int i=0;i<12;i++) {
                double angle=phase+i*Math.TAU/12;
                double height=i%3==0 ? .78 : .34;
                halo.diamond(4.34,angle,height,.22,gold);
                if (detail>1) halo.diamond(4.34,angle,height*.62,.12,0xff12647e);
                if (detail==3 && i%3==0) halo.diamond(4.34,angle,height*.35,.07,0xffdefbff);
            }
        });
    }

    /** Three altitude bands follow the current objective. Danger geometry uses the separate full-rate pass. */
    private void skyline(LevelRenderContext context,Vec3 camera,SkyBattlePayload battle) {
        var center=top.add(0,26,0).subtract(camera);
        if (center.lengthSqr()>128*128) return;
        int detail=center.lengthSqr()>72*72 ? 0 : center.lengthSqr()>48*48 ? Math.min(1,quality) : quality;
        int stage=switch (battle.phase()) {
            case SEALED -> battle.tick()>=com.myriad.game.realm.SkyAccess.CHARGE_TICK ? 1 : 0;
            case RINGS -> 1;
            case WARDEN, WARNING, FORTRESS -> 3;
            default -> 2;
        };
        int rim=battle.restored()?0xff70fddd:SkyAwakening.unpackEnabled(battle.awakening())?0xffd6a6ff:stage==3?0xffffae68:0xffffda80;
        int segments=32+16*detail;
        double age=battle.tick()%1800+SkyBattleView.age();
        // Quantise the slow distant components only. Never quantise a hitbox or camera pose.
        double phase=reduced ? 0 : (detail==0 ? Math.floor(age/4)*4 : detail==1 ? Math.floor(age/2)*2
                : age+context.levelState().worldPartialTicks)*Math.TAU/1800;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            var outer=new Halo(pose,buf,center);
            outer.band(11,.19,.10,phase,segments,rim);
            outer.band(11.65,.075,.10,phase,segments,0xffffedb8);
            if (stage>0) {
                var inner=new Halo(pose,buf,center.add(0,2.4,0));
                inner.band(7.2,.12,-.32,-phase,segments,0xff82e9e1);
                if (detail>0) inner.band(7.6,.055,-.32,-phase,segments,0xffcafaff);
            }
            int count=6+detail*2;
            for (int i=0;i<count;i++) {
                double angle=phase+i*Math.TAU/count;
                outer.diamond(11.32,angle,i%2==0?1.4:.72,.46,rim);
                if (detail>0) outer.diamond(11.32,angle,i%2==0?.86:.40,.21,0xff237b83);
                if (stage<2 || detail==0 || i%2!=0) continue;
                double drift=reduced ? 0 : Math.sin(phase*4+i)*.55;
                var shard=new Halo(pose,buf,center.add(15*Math.cos(angle),drift-2,15*Math.sin(angle)));
                shard.crystal(.40,.95,angle);
            }
            if (stage==3 || battle.restored() || SkyAwakening.unpackEnabled(battle.awakening())) {
                var crown=new Halo(pose,buf,center.add(0,6,0));
                crown.band(18,.14,.19,-phase,segments,rim);
                if (detail>1) crown.band(18.6,.08,.19,-phase,segments,0xfffff1bd);
                if (detail>1) for (int i=0;i<8;i++) {
                    double a=-phase+i*Math.TAU/8;
                    crown.diamond(18.3,a,1.25,.38,0xff7ef3eb);
                }
            }
        });
    }

    record Halo(PoseStack.Pose pose, VertexConsumer buf, Vec3 center) {
        void band(double radius, double width, double tilt, double phase, int segments, int color) {
            arc(radius,width,tilt,phase,segments,segments,color);
        }
        void strip(double x1,double x2,double z1,double z2,int color) {
            float y=(float)center.y;
            float a=(float)(center.x+x1), b=(float)(center.x+x2), c=(float)(center.z+z1), d=(float)(center.z+z2);
            buf.addVertex(pose,a,y,c).setColor(color);
            buf.addVertex(pose,a,y,d).setColor(color);
            buf.addVertex(pose,b,y,d).setColor(color);
            buf.addVertex(pose,b,y,c).setColor(color);
        }
        void arc(double radius,double width,double tilt,double phase,int segments,int count,int color) {
            for (int i=0;i<count;i++) {
                double a=i*Math.TAU/segments, b=(i+1)*Math.TAU/segments;
                point(radius-width,a,tilt,phase,color);
                point(radius+width,a,tilt,phase,color);
                point(radius+width,b,tilt,phase,color);
                point(radius-width,b,tilt,phase,color);
            }
        }
        void point(double radius, double angle, double tilt, double phase, int color) {
            double x=radius*Math.cos(angle), z=radius*Math.sin(angle);
            buf.addVertex(pose,(float)(center.x+x*Math.cos(phase)-z*Math.sin(phase)),
                    (float)(center.y+z*tilt),(float)(center.z+x*Math.sin(phase)+z*Math.cos(phase))).setColor(color);
        }
        private static final double[] radii={0,.78,1,1,.74,0};
        private static final double[] heights={-1,-.29,-.055,.055,.33,1};
        private static final int[][] palette={
            {0xff124b68,0xff17627d,0xff257f92,0xff1b566b},
            {0xff168591,0xff3ec6cb,0xff67dfdb,0xff23a7b3},
            {0xffba782f,0xffe6a440,0xffffda78,0xfffff0bd},
            {0xff5ce0db,0xff98f4e7,0xfff0fffb,0xff45bacc},
            {0xff126883,0xff31bec9,0xffadfff3,0xff21889d}
        };

        /** Cut crystal with two bevels and a narrow metal girdle. Continuous faces at every scale. */
        void crystal(double size,double height,double turn) {
            for (int i=0;i<8;i++) {
                double a=turn+i*Math.TAU/8,b=turn+(i+1)*Math.TAU/8;
                for (int j=0;j<5;j++) {
                    int color=palette[j][i%4];
                    facet(a,radii[j]*size,heights[j]*height,color);
                    facet(a,radii[j+1]*size,heights[j+1]*height,color);
                    facet(b,radii[j+1]*size,heights[j+1]*height,color);
                    facet(b,radii[j]*size,heights[j]*height,color);
                }
            }
        }
        void facet(double angle,double radius,double y,int color) {
            buf.addVertex(pose,(float)(center.x+Math.cos(angle)*radius),(float)(center.y+y),
                    (float)(center.z+Math.sin(angle)*radius)).setColor(color);
        }
        void diamond(double radius, double angle, double height, double width, int color) {
            double dx=Math.cos(angle), dz=Math.sin(angle);
            float x=(float)(center.x+dx*radius), y=(float)center.y, z=(float)(center.z+dz*radius);
            float tx=(float)(-dz*width), tz=(float)(dx*width);
            buf.addVertex(pose,x,y+(float)height,z).setColor(color);
            buf.addVertex(pose,x+tx,y,z+tz).setColor(color);
            buf.addVertex(pose,x,y-(float)height,z).setColor(color);
            buf.addVertex(pose,x-tx,y,z-tz).setColor(color);
        }
        void box(double x1,double x2,double y1,double y2,double z1,double z2,
                 int top,int sideX,int sideZ,int bottom) {
            float ax=(float)(center.x+x1), bx=(float)(center.x+x2);
            float ay=(float)(center.y+y1), by=(float)(center.y+y2);
            float az=(float)(center.z+z1), bz=(float)(center.z+z2);
            // Top (+Y)
            buf.addVertex(pose,ax,by,az).setColor(top);
            buf.addVertex(pose,ax,by,bz).setColor(top);
            buf.addVertex(pose,bx,by,bz).setColor(top);
            buf.addVertex(pose,bx,by,az).setColor(top);
            // Bottom (-Y)
            buf.addVertex(pose,ax,ay,az).setColor(bottom);
            buf.addVertex(pose,bx,ay,az).setColor(bottom);
            buf.addVertex(pose,bx,ay,bz).setColor(bottom);
            buf.addVertex(pose,ax,ay,bz).setColor(bottom);
            // North (-Z) & South (+Z)
            buf.addVertex(pose,ax,ay,az).setColor(sideZ);
            buf.addVertex(pose,ax,by,az).setColor(sideZ);
            buf.addVertex(pose,bx,by,az).setColor(sideZ);
            buf.addVertex(pose,bx,ay,az).setColor(sideZ);
            buf.addVertex(pose,ax,ay,bz).setColor(sideZ);
            buf.addVertex(pose,bx,ay,bz).setColor(sideZ);
            buf.addVertex(pose,bx,by,bz).setColor(sideZ);
            buf.addVertex(pose,ax,by,bz).setColor(sideZ);
            // West (-X) & East (+X)
            buf.addVertex(pose,ax,ay,az).setColor(sideX);
            buf.addVertex(pose,ax,ay,bz).setColor(sideX);
            buf.addVertex(pose,ax,by,bz).setColor(sideX);
            buf.addVertex(pose,ax,by,az).setColor(sideX);
            buf.addVertex(pose,bx,ay,az).setColor(sideX);
            buf.addVertex(pose,bx,by,az).setColor(sideX);
            buf.addVertex(pose,bx,by,bz).setColor(sideX);
            buf.addVertex(pose,bx,ay,bz).setColor(sideX);
        }
        /** Sculpted winged 5x5 celestial airship-island deck: stepped marble slab, bronze fins,
         * prismarine-amethyst tapered keel, glowing compass inlay, twin thruster halos & corner spires. */
        void deck(double halfX,double halfZ,double spin,boolean falling) {
            int top=falling ? 0xfff7c3ad : 0xfff2ede0;
            int sideZ=falling ? 0xffd87c62 : 0xffd5cfc1;
            int sideX=falling ? 0xffc0644d : 0xffc3bdb0;
            int bronze=falling ? 0xffb84a32 : 0xffc49347;
            int keel=falling ? 0xff7f2d22 : 0xff195c6f;
            int deepKeel=falling ? 0xff5a1e17 : 0xff103b4a;
            int violet=falling ? 0xffd9534f : 0xff8d6ad4;
            int trim=falling ? 0xffff7450 : 0xffeec15a;
            int accent=falling ? 0xffff9675 : 0xff62e8df;
            // Upper dressed marble deck + bronze girdle + two-tier tapered prismarine/amethyst keel
            box(-halfX,halfX,-.44,-.012,-halfZ,halfZ,top,sideX,sideZ,keel);
            box(-halfX-.06,halfX+.06,-.54,-.38,-halfZ-.06,halfZ+.06,bronze,bronze,bronze,deepKeel);
            box(-halfX+.36,halfX-.36,-.84,-.54,-halfZ+.36,halfZ-.36,keel,keel,keel,deepKeel);
            box(-1.05,1.05,-1.16,-.84,-1.05,1.05,violet,keel,keel,deepKeel);
            // Swept prow & stern wing-struts along X and Z flanks
            for (int s : new int[]{-1, 1}) {
                double sx = s * (halfX + .14);
                box(Math.min(sx, s*(halfX+.42)), Math.max(sx, s*(halfX+.42)), -.36, -.16, -.95, .95,
                        trim, bronze, bronze, keel);
                double sz = s * (halfZ + .14);
                box(-.95, .95, -.36, -.16, Math.min(sz, s*(halfZ+.42)), Math.max(sz, s*(halfZ+.42)),
                        trim, bronze, bronze, keel);
            }
            // Gold perimeter inlays, cardinal compass arms & recessed teal-gold center medallion
            var rim=new Halo(pose,buf,center.add(0,-.006,0));
            rim.strip(-halfX+.08,halfX-.08,-halfZ+.08,-halfZ+.24,trim);
            rim.strip(-halfX+.08,halfX-.08,halfZ-.24,halfZ-.08,trim);
            rim.strip(-halfX+.08,-halfX+.24,-halfZ+.24,halfZ-.24,trim);
            rim.strip(halfX-.24,halfX-.08,-halfZ+.24,halfZ-.24,trim);
            rim.strip(-1.95,1.95,-.14,.14,bronze);
            rim.strip(-.14,.14,-1.95,1.95,bronze);
            rim.strip(-1.05,1.05,-1.05,1.05,accent);
            var inner=new Halo(pose,buf,center.add(0,-.002,0));
            inner.strip(-.66,.66,-.66,.66,top);
            inner.strip(-.32,.32,-.32,.32,trim);
            // Four sculpted bronze corner pylons with floating crystal finials (never obstruct walking)
            for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) {
                double cx = sx * (halfX - .14), cz = sz * (halfZ - .14);
                box(cx-.14, cx+.14, -.02, .42, cz-.14, cz+.14, trim, bronze, bronze, keel);
                new Halo(pose, buf, center.add(cx, .62, cz)).crystal(.12, .24, spin);
            }
            // Underside nadir crystal + twin counter-rotating astrolabe levitation halos
            new Halo(pose,buf,center.add(0,-1.42,0)).crystal(.22,.36,-spin);
            var beneath=new Halo(pose,buf,center.add(0,-.92,0));
            beneath.band(2.05,.12,0,spin,40,accent);
            beneath.band(1.32,.07,0,-spin,32,trim);
            beneath.band(2.45,.04,.12,spin*.6,36,violet);
        }
    }

    public static void hud(GuiGraphicsExtractor gui) {
        if (SkyBattleView.hud(gui)) return;
        var sky = active();
        if (sky==null || sky.warden!=null || sky.creature!=null) return;
        long seconds = Math.ceilDiv(Math.max(0,sky.opens-sky.level.getGameTime()),20);
        var label = sky.committed ? Component.translatable("realmfall.entrance", (int)sky.top.y)
                : seconds>0 ? Component.translatable("realmfall.warning",seconds)
                : Component.translatable("realmfall.wait");
        var font = Minecraft.getInstance().font;
        int x=gui.guiWidth()/2, y=18, half=font.width(label)/2+8;
        gui.fill(x-half,y-4,x+half,y+12,0xdc0a1b2c);
        gui.fill(x-half,y+11,x+half,y+12,sky.committed ? 0xff70ebde : 0xffffc569);
        gui.centeredText(font,label,x,y,0xfff9edca);
    }

    static void map(GuiGraphicsExtractor gui, MinimapOverlay.Area area, MapLayout layout) {
        if (SkyBattleView.visible()) {
            RealmMapLayer.draw(gui,area,layout);
            return;
        }
        var sky = active();
        if (sky==null) return;
        var actor = Minecraft.getInstance().player;
        Layer layer = actor.getY() >= sky.top.y-.1 && actor.position().distanceToSqr(sky.top)<32
                ? Layer.SKY : Layer.GROUND;
        var point = layer==Layer.SKY ? sky.top : sky.foot;
        var anchor = area.view().project(area.projection(),point.x,point.z);
        if (anchor==null) return;
        var p = layout.pixel(anchor);
        int x=p.x(), y=p.y();
        Identifier icon = Identifier.fromNamespaceAndPath("myriad",
                sky.committed ? "minimap/event_sky_entry" : "minimap/event_sky_platform");
        if (MinimapOverlay.sprite(gui, icon, x, y, 10, 0xFFFFFFFF)) return;
        int tint = !sky.committed ? 0xffffc569 : layer==Layer.SKY ? 0xff6aeafb : 0xfff7f4df;
        for (int row=-3; row<=3; row++) {
            int half=3-Math.abs(row);
            gui.fill(x-half-1,y+row,x+half+2,y+row+1,0xff102437);
            gui.fill(x-half,y+row,x+half+1,y+row+1,tint);
        }
        if (!sky.committed) gui.fill(x-1,y-1,x+2,y+2,0xff102437);
    }

    /** Resolve the selected floor before applying any marker offsets. */
    public static Vec3 target(MinimapProjection map, double u, double v, Layer layer) {
        var sky = active();
        if (sky==null || !sky.committed) return null;
        var at = layer==Layer.SKY ? sky.top : sky.foot;
        var world = map.unproject(u,v,at.y);
        return world!=null && world.distanceToSqr(at)<=2.25 ? at : null;
    }
}
