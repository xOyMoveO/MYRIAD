package com.myriad.client.render;

import com.myriad.MyriadClient;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.network.RealmProjection;
import com.myriad.network.RealmProjection.Floor;
import com.myriad.network.RealmProjection.Mark;
import com.myriad.network.payload.RealmFramePayload.Transit;
import com.myriad.network.payload.SkyBattlePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Add public links and objective markers. Enemy contacts remain exclusively in MapKnowledge. */
public final class RealmMapLayer {
    private RealmMapLayer() {}
    private static final int GOLD=0xffffd580, TEAL=0xff78f3ea, DANGER=0xffff7450;
    private static final Identifier SKY_PLATFORM = Identifier.fromNamespaceAndPath("myriad", "minimap/event_sky_platform");
    private static final Identifier SKY_ENTRY = Identifier.fromNamespaceAndPath("myriad", "minimap/event_sky_entry");
    private static final Identifier SKY_DANGER = Identifier.fromNamespaceAndPath("myriad", "minimap/event_sky_danger");
    private static final Identifier SKY_BLOCKED = Identifier.fromNamespaceAndPath("myriad", "minimap/event_sky_blocked");
    private static RealmProjection map;
    private static Floor override;
    private static long generation;
    public record Selection(long generation,RealmProjection.Pin pin) {}

    static void reset() {
        generation++;
        map=null;
        override=null;
    }

    static void update(SkyBattlePayload sky,Hint hint,Transit transit) {
        map=RealmProjection.of(sky,hint,transit);
    }

    public static java.util.List<RealmProjection.Pin> visiblePins() {
        if (map==null || !SkyBattleView.visible()) return java.util.List.of();
        var selected=floor();
        return map.pins().stream().filter(p->p.floor()==selected).toList();
    }

    private static Floor autoFloor() {
        return Minecraft.getInstance().player.getY()>=89 ? Floor.SKY : Floor.GROUND;
    }

    public static Floor floor() {
        if (SkyBattleView.current()==null) return Floor.SKY;
        if (override!=null && TacticalMapInput.isOpen()) return override;
        return autoFloor();
    }

    public static boolean cycle() {
        if (SkyBattleView.current()==null || CloudforgeOverlay.conflict(Minecraft.getInstance())) return false;
        var current=autoFloor();
        if (override==null) override=current==Floor.SKY ? Floor.GROUND : Floor.SKY;
        else override=override==current ? null : current;
        return true;
    }

    public static void follow() { override=null; }

    public static int distanceSquared(MinimapOverlay.Area area,MinimapViewport.Point point) {
        var hit=select(area,point);
        if (hit==null) return Integer.MAX_VALUE;
        var world=hit.pin.point();
        var view=area.view();
        var anchor=view.project(area.projection(),world.x,world.z);
        if (anchor==null) return Integer.MAX_VALUE;
        int dx=anchor.x(view)-point.x(view),dy=anchor.y(view)-point.y(view);
        return dx*dx+dy*dy;
    }

    /** Snap only blank-space commands. Never reinterpret a protected contact, reply or ally. */
    public static Selection select(MinimapOverlay.Area area,MinimapViewport.Point point) {
        if (map==null || !SkyBattleView.visible()) return null;
        var pin=map.nearest(area.projection(),point.u(),point.v(),floor());
        return pin==null ? null : new Selection(generation,pin);
    }

    public static MinimapViewport.Point resolve(MinimapOverlay.Area area,Selection target) {
        if (map==null || !SkyBattleView.visible() || generation!=target.generation) return null;
        var pin=map.resolve(target.pin,floor());
        if (pin==null) return null;
        var at=pin.point();
        return area.view().project(area.projection(),at.x,at.z);
    }

    private static MapLayout.Pixel pixel(MinimapOverlay.Area area,MapLayout layout,Vec3 at) {
        var p=area.view().project(area.projection(),at.x,at.z);
        return p==null ? null : layout.pixel(p);
    }

    static void draw(GuiGraphicsExtractor gui,MinimapOverlay.Area area,MapLayout layout) {
        if (map==null || !SkyBattleView.visible()) return;
        var selected=floor();
        boolean expanded=TacticalMapInput.isOpen() && area.equals(TacticalMapInput.area());
        if (selected==Floor.SKY && !Option.MAP_LOW.on()) for (var span:map.spans()) {
            var a=pixel(area,layout,span.start());
            var b=pixel(area,layout,span.end());
            if (a==null || b==null) continue;
            int dx=b.x()-a.x(),dy=b.y()-a.y();
            int steps=Math.max(Math.abs(dx),Math.abs(dy));
            for (int j=0;j<steps;j+=span.ferry()?4:2) {
                int x=a.x()+j*dx/steps,y=a.y()+j*dy/steps;
                gui.fill(x,y,x+2,y+2,span.ferry()?0xdde7c279:0xab74c6cb);
            }
        }
        for (var pin:map.pins()) {
            if (pin.floor()!=selected) continue;
            var p=pixel(area,layout,pin.point());
            if (p==null) continue;
            int x=p.x(),y=p.y(),r=expanded?3:2;
            Identifier icon = switch (pin.mark()) {
                case BLOCKED -> SKY_BLOCKED;
                case DANGER -> SKY_DANGER;
                case ENTRY, HINT -> SKY_ENTRY;
                default -> SKY_PLATFORM;
            };
            if (MinimapOverlay.sprite(gui, icon, x, y, expanded ? 11 : 9, 0xFFFFFFFF)) continue;
            int tint=switch (pin.mark()) {
                case DANGER,BLOCKED -> DANGER;
                case ENTRY,HINT -> TEAL;
                default -> GOLD;
            };
            if (pin.mark()==Mark.BLOCKED) {
                for (int j=-r;j<=r;j++) {
                    gui.fill(x+j,y+j,x+j+2,y+j+2,DANGER);
                    gui.fill(x+j,y-j,x+j+2,y-j+2,DANGER);
                }
                continue;
            }
            for (int j=-r;j<=r;j++) {
                int half=pin.mark()==Mark.PLATFORM?r:r-Math.abs(j);
                gui.fill(x-half-1,y+j,x+half+2,y+j+1,0xff102437);
                gui.fill(x-half,y+j,x+half+1,y+j+1,tint);
            }
            if (pin.mark()==Mark.ENTRY) gui.fill(x-1,y-1,x+2,y+2,0xff102437);
        }
        if (!expanded || SkyBattleView.current()==null) return;
        var mc=Minecraft.getInstance();
        var caption=Component.translatable("realmfall.sky."+(selected==Floor.SKY?"sky":"ground"));
        if (override==null) caption.append(" · ").append(Component.translatable("realmfall.sky.auto"));
        if (!CloudforgeOverlay.conflict(mc)) caption=Component.translatable("realmfall.sky.layer",
                MyriadClient.KEY_BATTLEFIELD.getTranslatedKeyMessage(),caption);
        var v=area.view();
        int x=v.left()+v.width()/2,y=v.top()+5;
        float scale=Math.min(1f,(v.width()-14f)/Math.max(1,mc.font.width(caption)));
        gui.pose().pushMatrix();
        gui.pose().translate(x,y);
        gui.pose().scale(scale,scale);
        int half=mc.font.width(caption)/2+4;
        gui.fill(-half,-2,half,10,0xea102437);
        gui.centeredText(mc.font,caption,0,0,TEAL);
        gui.pose().popMatrix();
    }
}
