package com.myriad.client.render;

import com.myriad.game.realm.SkyApproach;
import com.myriad.network.MinimapProjection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** Public marker only. No actors, future plan or terrain sampling. The only producer is the smoke fixture. */
public final class SkyView {
    public enum Layer { GROUND, SKY }
    private static final DustParticleOptions GOLD = new DustParticleOptions(0xffcc61,1.5f);
    private static final DustParticleOptions BLUE = new DustParticleOptions(0x6de8ee,1.25f);
    private static SkyView current;
    private final ClientLevel level;
    private final Vec3 foot, top;
    private final int quality;
    private final boolean reduced;
    private final long opens;
    private final boolean committed;
    private long sampled = Long.MIN_VALUE;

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

    public static void clear() { current = null; }

    private static SkyView active() {
        if (current==null) return null;
        var mc = Minecraft.getInstance();
        if (mc.level!=current.level || mc.player==null || mc.level.getGameTime()>current.opens+400) clear();
        return current;
    }

    /** Geometry uses world coordinates. Particles are emitted at tick time, never inside a render pass. */
    public static void tick() {
        var sky = active();
        if (sky==null) return;
        long now = sky.level.getGameTime();
        if (now == sky.sampled || now%4!=0) return;
        sky.sampled = now;
        int count = 12 + 8*sky.quality;
        for (int layer=0;layer<=(sky.quality>=2?2:1);layer++) {
            double phase = sky.reduced ? 0 : (now%400)*Math.PI/200*(layer==1 ? -1 : 1);
            double radius = 4+1.5*layer;
            for (int i=0;i<count;i++) {
                double angle = phase + i*2*Math.PI/count;
                Vec3 p = sky.top.add(Math.cos(angle)*radius,
                        3+layer*2+Math.sin(angle)*layer,Math.sin(angle)*radius);
                sky.level.addParticle(layer==1 ? BLUE : GOLD,p.x,p.y,p.z,0,0,0);
            }
        }
    }

    public static void hud(GuiGraphicsExtractor gui) {
        var sky = active();
        if (sky==null) return;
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
