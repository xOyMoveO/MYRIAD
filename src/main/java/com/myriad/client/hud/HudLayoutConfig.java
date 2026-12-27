package com.myriad.client.hud;

import com.google.gson.JsonObject;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** 每个模组 HUD 分组的本地位置、缩放与显隐配置。 */
public final class HudLayoutConfig {
    public enum Element {
        INFO("info", .02F, .04F, true),
        TEAM("team", .02F, .14F, true),
        COMBAT("combat", .50F, 1F, true),
        BELT("belt", 0F, 1F, true),
        MINIMAP("minimap", 1F, 0F, true),
        BUFFS("buffs", .96F, .08F, true),
        TARGET("target", .50F, .05F, true),
        OBJECTIVE("objective", .50F, .14F, true),
        KILL_FEED("kill_feed", 1F, 0F, true),
        ANNOUNCEMENTS("announcements", .50F, .12F, true),
        PROMPTS("prompts", .50F, .50F, true),
        DPS("dps", .05F, .92F, true),
        COMBAT_STATS("combat_stats", .91F, .38F, false),
        FEEDBACK("feedback", .50F, .50F, true),
        FLOATERS("floaters", .50F, .75F, true),
        WORLD_BARS("world_bars", .50F, .50F, true),
        TAB("tab", .50F, .08F, true);

        private final String id;
        private final float defaultX;
        private final float defaultY;
        private final boolean defaultVisible;

        Element(String id, float defaultX, float defaultY, boolean defaultVisible) {
            this.id = id;
            this.defaultX = defaultX;
            this.defaultY = defaultY;
            this.defaultVisible = defaultVisible;
        }

        public String id() { return id; }
        public float defaultX() { return defaultX; }
        public float defaultY() { return defaultY; }
    }

    public record State(float x, float y, float scale, boolean visible) { }
    private HudLayoutConfig() {}
    public static boolean menuAnimations() { return Option.ANIMATIONS.on(); }
    public static void toggleMenuAnimations() { Option.ANIMATIONS.toggle(); }
    public static State state(Element e) { return ClientPreferences.get().state(e); }
    public static State defaults(Element e) { return new State(e.defaultX,e.defaultY,1,e.defaultVisible); }
    /** Older layouts shared a single anchor for kills and tower warnings. */
    public static State inheritedKillFeed(State old) {
        var defaults = defaults(Element.ANNOUNCEMENTS);
        boolean moved = old.x() != defaults.x() || old.y() != defaults.y();
        return new State(moved ? old.x() : Element.KILL_FEED.defaultX(), moved ? old.y() : Element.KILL_FEED.defaultY(),
                old.scale(), old.visible());
    }
    public static void reset(Element e) { ClientPreferences.get().put(e,defaults(e)); saveNow(); }
    public static void resetAll() { ClientPreferences.get().resetHud(); }
    public static void saveNow() { ClientPreferences.get().save(); }
    public static void set(Element e,float x,float y,float scale,boolean visible) {
        setTransient(e,x,y,scale,visible);
        saveNow();
    }
    public static void setTransient(Element e,float x,float y,float scale,boolean visible) {
        ClientPreferences.get().put(e,e == Element.WORLD_BARS ? new State(.5f,.5f,1,visible)
                : clamped(x,y,scale,visible));
    }
    public static void toggle(Element e) {
        var s=state(e);
        set(e,s.x(),s.y(),s.scale(),!s.visible());
    }

    public static void render(GuiGraphicsExtractor gui, Element e, Runnable draw) {
        if (state(e).visible()) transform(gui,e,draw);
    }

    public static void transform(GuiGraphicsExtractor gui, Element e, Runnable draw) {
        if (e == Element.WORLD_BARS) { draw.run(); return; }
        int w=gui.guiWidth(), h=gui.guiHeight();
        var box=HudGeometry.at(e,state(e),w,h);
        var base=HudGeometry.base(e,w,h);
        gui.pose().pushMatrix();
        gui.pose().translate(box.x(),box.y());
        gui.pose().scale(box.scale());
        gui.pose().translate(-base.x(),-base.y());
        draw.run();
        gui.pose().popMatrix();
    }

    /** Only current group IDs are loaded. The retired status, skills and attack anchors do not
     * describe the new panel and are discarded while independent group states are preserved. */
    public static State stateFrom(JsonObject root, Element element) {
        State fallback = defaults(element);
        if (!root.has(element.id) || !root.get(element.id).isJsonObject()) return fallback;
        JsonObject value = root.getAsJsonObject(element.id);
        return clamped(value.has("x") ? value.get("x").getAsFloat() : fallback.x(),
                value.has("y") ? value.get("y").getAsFloat() : fallback.y(),
                value.has("scale") ? value.get("scale").getAsFloat() : fallback.scale(),
                value.has("visible") ? value.get("visible").getAsBoolean() : fallback.visible());
    }

    private static State clamped(float x,float y,float scale,boolean visible) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(scale))
            throw new IllegalArgumentException("Non-finite HUD coordinates");
        return new State(Math.clamp(x,0,1),Math.clamp(y,0,1),Math.clamp(scale,.5f,2),visible);
    }
}
