package com.myriad.client.hud;

import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.render.MinimapOverlay;

/** Shared by the world HUD and editor. Stored anchors survive temporary viewport changes. */
public final class HudGeometry {
    private HudGeometry() {}
    public record BaseRect(float x,float y,float w,float h) {}
    public record Box(int x,int y,int w,int h,float scale) {}

    public static final float REF_WIDTH = 760.0F;
    public static final float REF_HEIGHT = 430.0F;
    public static final float MIN_AUTO_SCALE = 0.50F;

    /**
     * Responsive scale for large Minecraft GUI scales (small logical width/height).
     * At roomy viewports (>= 760x430, e.g. 1080p @ GUI scale 2 = 960x540 or 800x500), returns 1.0.
     * At large GUI scales (e.g. 1080p @ scale 3/4/5 or 720p @ scale 3/4), scales default HUD
     * smoothly down to keep the battlefield clear while preserving user HUD editor multipliers.
     */
    public static float viewportScale(int width, int height) {
        if (width <= 0 || height <= 0) return 1.0F;
        return Math.clamp(Math.min(width / REF_WIDTH, height / REF_HEIGHT), MIN_AUTO_SCALE, 1.0F);
    }

    public static float autoScale(Element e, int width, int height) {
        return switch (e) {
            case TAB, FLOATERS, WORLD_BARS -> 1.0F;
            case FEEDBACK -> Math.max(0.75F, viewportScale(width, height));
            default -> viewportScale(width, height);
        };
    }

    /** The notice normally starts at y=18. Move it below the actual score plate only when they intersect. */
    public static int noticeTop(Box plate, int left, int width) {
        if (plate == null || left + width <= plate.x() || left >= plate.x() + plate.w()
                || plate.y() >= 35 || plate.y() + plate.h() <= 15) return 18;
        return plate.y() + plate.h() + 3;
    }

    public static Box at(Element e,State s,int width,int height) {
        BaseRect b=base(e,width,height);
        boolean cornerPinned = e==Element.MINIMAP || e==Element.BELT;
        int pad = cornerPinned ? CombatHudLayout.GAP : 0;
        float wantedScale = s.scale() * autoScale(e, width, height);
        float scale=Math.min(wantedScale,Math.min((width-2*pad)/b.w,(height-2*pad)/b.h));
        int w=Math.min(width,(int)Math.ceil(b.w*scale)), h=Math.min(height,(int)Math.ceil(b.h*scale));
        if (cornerPinned) {
            int left = pad + Math.round((width-w-2*pad)*s.x());
            int top = pad + Math.round((height-h-2*pad)*s.y());
            if (e == Element.MINIMAP && left < RealmLocationHud.RIGHT && RealmLocationHud.enabled())
                top = Math.max(top, Math.min(height-h-pad, RealmLocationHud.BELOW));
            return new Box(left,top,w,h,scale);
        }
        int x=Math.round(width*s.x()+(b.x-e.defaultX()*width)*scale);
        int y=e==Element.BUFFS
                ? Math.round(b.y+(s.y()-e.defaultY())*height)
                : Math.round(height*s.y()+(b.y-e.defaultY()*height)*scale);
        Box box = new Box(Math.clamp(x,0,width-w),Math.clamp(y,0,height-h),w,h,scale);
        if (e == Element.KILL_FEED && s.x() == 1 && s.y() == 0
                && net.fabricmc.loader.api.FabricLoader.getInstance().getEnvironmentType() == net.fabricmc.api.EnvType.CLIENT) {
            var map = HudLayoutConfig.state(Element.MINIMAP);
            if (map.visible() && (com.myriad.client.state.MinimapClientState.configured()
                    || net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof com.myriad.client.gui.HudEditorScreen))
                box = besideMap(box, at(Element.MINIMAP, map, width, height), width, height);
        }
        if (!RealmLocationHud.enabled() || box.x() >= RealmLocationHud.RIGHT) return box;
        Box info = null;
        if (e == Element.TEAM) {
            State infoState = HudLayoutConfig.state(Element.INFO);
            if (infoState.visible()) info = at(Element.INFO, infoState, width, height);
        }
        return RealmLocationHud.reserve(e, box, info, Math.max(4, Math.round(6 * viewportScale(width, height))), height);
    }

    public static int killRows(int width, int height) {
        return width < 640 || height < 360 ? 2 : 3;
    }

    /** Default right corner is also used by the classic minimap. Leave the central target and alarm clear. */
    public static Box besideMap(Box feed, Box map, int width, int height) {
        if (map.x() + map.w() <= feed.x() || map.y() >= feed.y() + feed.h()) return feed;
        int left = map.x() - feed.w() - 4;
        float fit = viewportScale(width, height);
        if (left < width / 2 - 4)
            return new Box(feed.x(), Math.min(height - feed.h(), map.y() + map.h() + 4),
                    feed.w(), feed.h(), feed.scale());
        int top = left < width / 2 + 112 * fit
                ? Math.max(Math.round(height * .12f) + Math.round(52 * fit), Math.round(65 * fit)) : feed.y();
        return new Box(left, Math.min(height - feed.h(), top), feed.w(), feed.h(), feed.scale());
    }

    public static int buffsY(int width,int height) {
        var mapState=HudLayoutConfig.state(Element.MINIMAP);
        if (mapState.visible() && (com.myriad.client.state.MinimapClientState.configured()
                || net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof com.myriad.client.gui.HudEditorScreen)) {
            var map=at(Element.MINIMAP,mapState,width,height);
            int buffsSpace = (int)Math.ceil(66 * viewportScale(width, height));
            if (map.x()+map.w()>=width-150 && map.y()<80 && map.y()+map.h()+buffsSpace<=height)
                return map.y()+map.h()+6;
        }
        return 6;
    }

    public static final int INFO_WIDTH = 148;
    public static final int TEAM_WIDTH = 148;
    public static final int TEAM_CARD_HEIGHT = 28;
    public static final int TEAM_CARD_GAP = 3;
    private static volatile int teamCount;

    public static void setTeamCount(int count) {
        teamCount = Math.max(0, count);
    }

    public static int teamHeightFor(int count) {
        return count <= 0 ? 0 : count * TEAM_CARD_HEIGHT + (count - 1) * TEAM_CARD_GAP;
    }

    public static int teamPanelHeight() {
        return teamHeightFor(teamCount > 0 ? teamCount : 2);
    }

    public static float teamY(int width, int height) {
        float fit = viewportScale(width, height);
        if (net.fabricmc.loader.api.FabricLoader.getInstance().getEnvironmentType() != net.fabricmc.api.EnvType.CLIENT) {
            return 37 * fit;
        }
        var infoState = HudLayoutConfig.state(Element.INFO);
        if (infoState.visible()) {
            var info = at(Element.INFO, infoState, width, height);
            if (info.x() < 160 && info.y() < 60 && info.y() + info.h() + Math.ceil(34 * fit) <= height) {
                return info.y() + info.h() + Math.max(4, Math.round(6 * fit));
            }
        }
        return 6;
    }

    public static BaseRect base(Element element,int width,int height) {
        float centerX = width * .5F;
        float centerY = height * .5F;
        return switch (element) {
            case INFO -> new BaseRect(6, 6, INFO_WIDTH, 25);
            case TEAM -> new BaseRect(6, teamY(width, height),
                    TEAM_WIDTH, teamPanelHeight());
            case COMBAT, DPS -> throw new IllegalArgumentException(element.id());
            case BELT -> new BaseRect(CombatHudLayout.GAP,
                    height - com.myriad.client.state.TacticalBeltPolicy.BELT_HEIGHT - CombatHudLayout.GAP,
                    com.myriad.client.state.TacticalBeltPolicy.BELT_WIDTH,
                    com.myriad.client.state.TacticalBeltPolicy.BELT_HEIGHT);
            case MINIMAP -> new BaseRect(
                    0,0,
                    MinimapOverlay.SIZE, MinimapOverlay.SIZE);
            case BUFFS -> new BaseRect(width - 150, buffsY(width,height), 144, 60);
            case TARGET -> new BaseRect(centerX - 90, 9, 180, 35);
            case OBJECTIVE -> new BaseRect(centerX - 91, 9, 182, 43);
            case KILL_FEED -> {
                boolean compact = killRows(width, height) == 2;
                int span = compact ? 142 : 172;
                yield new BaseRect(width - span - 6, 6, span, compact ? 62 : 84);
            }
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
