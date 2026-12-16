package com.myriad.client.overlay;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * 回复飘字（吸血/回血）：在 HUD 生命值上方显示绿色 +N，向上浮动并淡出。
 */
public final class HealFloater {
    private static final int LIFETIME_TICKS = 20;
    private static final List<HealEntry> entries = new CopyOnWriteArrayList<>();

    private record HealEntry(int amount, float bornTick) {
    }

    private HealFloater() {
    }

    /** 网络包到达时调用（客户端） */
    public static void add(int amount) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        if (!com.myriad.client.state.ClientPreferences.Option.HEAL.on()
                || !com.myriad.client.hud.HudLayoutConfig.state(com.myriad.client.hud.HudLayoutConfig.Element.FLOATERS).visible()) return;
        entries.removeIf(e -> mc.player.tickCount-e.bornTick() >= LIFETIME_TICKS);
        entries.add(new HealEntry(amount, mc.player.tickCount));
    }

    /** HUD 层调用：在个人战斗面板生命值上方（FLOATERS 参考区域内）渲染 */
    public static void render(GuiGraphicsExtractor gui, Font font) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || entries.isEmpty()) {
            return;
        }
        float now = mc.player.tickCount;
        entries.removeIf(e -> (now - e.bornTick()) >= LIFETIME_TICKS);
        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        var base = com.myriad.client.hud.HudGeometry.base(com.myriad.client.hud.HudLayoutConfig.Element.FLOATERS, width, height);
        int centerX = Math.round(base.x() + base.w() * 0.5f);
        int startY = Math.round(base.y() + base.h() - font.lineHeight - 4);
        int index = 0;
        for (HealEntry e : entries) {
            float age = now - e.bornTick();
            if (age < 0) {
                continue;
            }
            int alpha = (int) (255 * (1.0f - age / LIFETIME_TICKS));
            if (alpha <= 4) {
                continue;
            }
            int color = (alpha << 24) | 0x55FF55;
            String text = "+" + e.amount();
            int x = centerX - font.width(text) / 2;
            int y = startY - (int) (age * 1.2f) - (index % 3) * 10;
            gui.text(font, text, x, y, color);
            index++;
        }
    }
}