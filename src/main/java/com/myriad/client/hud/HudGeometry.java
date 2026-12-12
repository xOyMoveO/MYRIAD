package com.myriad.client.hud;

import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.render.MinimapOverlay;

/** Shared by the world HUD and editor. Stored anchors survive temporary viewport changes. */
public final class HudGeometry {
    private HudGeometry() {}
    public record BaseRect(float x,float y,float w,float h) {}
    public record Box(int x,int y,int w,int h,float scale) {}

    public static Box at(Element e,State s,int width,int height) {
        BaseRect b=base(e,width,height);
        int pad=e==Element.MINIMAP?6:0;
        float scale=Math.min(s.scale(),Math.min((width-2*pad)/b.w,(height-2*pad)/b.h));
        int w=Math.min(width,(int)Math.ceil(b.w*scale)), h=Math.min(height,(int)Math.ceil(b.h*scale));
        if (e==Element.MINIMAP) return new Box(pad+Math.round((width-w-2*pad)*s.x()),
                pad+Math.round((height-h-2*pad)*s.y()),w,h,scale);
        int x=Math.round(width*s.x()+(b.x-e.defaultX()*width)*scale);
        int y=Math.round(height*s.y()+(b.y-e.defaultY()*height)*scale);
        return new Box(Math.clamp(x,0,width-w),Math.clamp(y,0,height-h),w,h,scale);
    }

    public static int buffsY(int width,int height) {
        var mapState=HudLayoutConfig.state(Element.MINIMAP);
        if (mapState.visible() && (com.myriad.client.state.MinimapClientState.configured()
                || net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof com.myriad.client.gui.HudEditorScreen)) {
            var map=at(Element.MINIMAP,mapState,width,height);
            if (map.x()+map.w()>=width-150 && map.y()<80 && map.y()+map.h()+66<=height)
                return map.y()+map.h()+6;
        }
        return 6;
    }

    public static BaseRect base(Element element,int width,int height) {
        float fit = Math.min(1.0F, width / 427.0F);
        float centerX = width * .5F;
        float centerY = height * .5F;
        return switch (element) {
            case INFO -> new BaseRect(6 * fit, 6 * fit, 148 * fit, 25 * fit);
            case COMBAT, DPS -> throw new IllegalArgumentException(element.id());
            case MINIMAP -> new BaseRect(
                    0,0,
                    MinimapOverlay.SIZE, MinimapOverlay.SIZE);
            case BUFFS -> new BaseRect(width - 150, buffsY(width,height), 144, 60);
            case TARGET -> new BaseRect(centerX - 90, 9, 180, 35);
            case OBJECTIVE -> new BaseRect(centerX - 91, 9, 182, 43);
            case ANNOUNCEMENTS -> new BaseRect(centerX - 112, Math.max(10,Math.round(height*.1f)-12), 224, 58);
            case PROMPTS -> new BaseRect(centerX - 87, centerY - 33, 174, 97);
            case COMBAT_STATS -> new BaseRect(width - 162, 88, 154, com.myriad.client.overlay.CombatStatsPanel.height());
            case FEEDBACK -> new BaseRect(centerX - 14, centerY - 14, 28, 28);
            // 世界飘字和头顶血条会跟随投影目标；这里显示其默认参考区域。
            case FLOATERS -> new BaseRect(centerX - 54, height * .75F - 22, 108, 44);
            case WORLD_BARS -> new BaseRect(centerX - 38, centerY - 17, 76, 34);
            case TAB -> {
                float tabHeight = com.myriad.client.overlay.MatchTabOverlay.panelHeight();
                float scale = Math.min(1.0F, Math.min((width - 16) / 480.0F,
                        (height - 24) / tabHeight));
                yield new BaseRect((width - 480 * scale) * .5F, 12 * scale,
                        480 * scale, tabHeight * scale);
            }
        };
    }

}
