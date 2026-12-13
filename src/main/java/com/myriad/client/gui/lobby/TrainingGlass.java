package com.myriad.client.gui.lobby;

import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** 训练面板玄石青铜渲染辅助（共享 2:1 雕刻九宫格面板与分类色条内嵌行底板 + 悬停流光）。 */
final class TrainingGlass {
    static final int TEXT = LobbyTheme.TEXT;
    static final int MUTED = LobbyTheme.MUTED;
    static final int ACCENT_GROUND = 0xFFE8C87A;
    static final int ACCENT_GROWTH = 0xFFDCA462;
    static final int ACCENT_RECOVERY = 0xFF72CFAF;
    static final int ACCENT_TOGGLE = 0xFF62C4CC;
    static final int ACCENT_FACTION = 0xFF88B4D8;
    static final int ACCENT_SPARRING = 0xFFB896DC;

    private TrainingGlass() {}

    static void panel(GuiGraphicsExtractor g, Box p) {
        LobbyTheme.panel(g, false, p.x(), p.y(), p.w(), p.h());
    }

    static void rowSurface(GuiGraphicsExtractor g, Box r, boolean hovered, int accent) {
        LobbyTheme.subpanel(g, r.x(), r.y(), r.w(), r.h(), hovered);
        if (hovered) {
            MenuMotion.drawRowHoverGlow(g, r.x(), r.y(), r.w(), r.h(), accent);
        }
        int barColor = hovered ? accent : ((0xA8 << 24) | (accent & 0x00FFFFFF));
        g.fill(r.x() + 2, r.y() + 4, r.x() + 4, r.bottom() - 4, barColor);
        if (hovered) {
            g.fill(r.x() + 2, r.y() + 4, r.x() + 4, r.y() + 6, 0xFFFFF4CC);
        }
    }

    static int categoryAccent(int rowIndex) {
        return switch (rowIndex) {
            case 0 -> ACCENT_GROUND;          // 训练场出入
            case 1, 2, 8, 9 -> ACCENT_GROWTH; // 设定等级、重置技能加点、升级、金币
            case 3, 4, 12 -> ACCENT_RECOVERY; // 刷新冷却、回满生命、回满法力
            case 5, 6, 7 -> ACCENT_TOGGLE;    // 无冷却、无限蓝、无限金开关
            case 10, 11 -> ACCENT_FACTION;    // 切换阵营
            default -> ACCENT_SPARRING;       // 敌/友方假人、切磋、切换角色、清除人偶
        };
    }

    static boolean hasGroupBreakAfter(int rowIndex) {
        return rowIndex == 0 || rowIndex == 2 || rowIndex == 4 || rowIndex == 7 || rowIndex == 9 || rowIndex == 12;
    }
}
