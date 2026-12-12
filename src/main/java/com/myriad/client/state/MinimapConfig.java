package com.myriad.client.state;

import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import net.minecraft.client.Minecraft;
import static com.myriad.client.hud.HudLayoutConfig.Element.MINIMAP;

/** The map has a single position, expressed as a fraction of its available travel. */
public final class MinimapConfig {
    private MinimapConfig() {}
    public static HudGeometry.Box bounds(int width,int height) {
        return HudGeometry.at(MINIMAP,HudLayoutConfig.state(MINIMAP),width,height);
    }
    public static int x(int width,int size) {
        return bounds(width,Minecraft.getInstance().getWindow().getGuiScaledHeight()).x();
    }
    public static int y(int height,int size) {
        return bounds(Minecraft.getInstance().getWindow().getGuiScaledWidth(),height).y();
    }
    public static void placeAt(int cx,int cy,int width,int height,int size) {
        var b=bounds(width,height);
        var s=HudLayoutConfig.state(MINIMAP);
        HudLayoutConfig.set(MINIMAP,(cx-b.w()/2f-6)/Math.max(1,width-b.w()-12),
                (cy-b.h()/2f-6)/Math.max(1,height-b.h()-12),s.scale(),s.visible());
    }
    public static void reset() { HudLayoutConfig.reset(MINIMAP); }
}
