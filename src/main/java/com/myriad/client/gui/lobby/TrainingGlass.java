package com.myriad.client.gui.lobby;

import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** 训练面板材质辅助：复用万象玄石古青铜像素九宫格与分类色条。 */
final class TrainingGlass {
    static final int TEXT = LobbyTheme.TEXT;
    static final int MUTED = LobbyTheme.MUTED;
    static final int ACCENT = LobbyTheme.JADE;
    static final int GOLD = LobbyTheme.GOLD;

    private TrainingGlass() {}

    static void panel(GuiGraphicsExtractor g, Box b) {
        LobbyTheme.panel(g, false, b.x(), b.y(), b.w(), b.h());
    }

    static void rowSurface(GuiGraphicsExtractor g, Box b, boolean hover, int accentColor) {
        LobbyTheme.subpanel(g, b.x(), b.y(), b.w(), b.h(), hover);
        int strip = hover ? accentColor : (0xCC << 24) | (accentColor & 0x00FFFFFF);
        g.fill(b.x() + 3, b.y() + 4, b.x() + 5, b.bottom() - 4, strip);
    }

    static int categoryAccent(int row) {
        return switch (row) {
            case 0 -> 0xFFE5C272;          // 训练场出入（鎏金）
            case 1, 7, 8 -> 0xFFD4A34A;    // 等级与金币成长（琥珀金）
            case 2, 3, 11 -> 0xFF5EC99F;   // 冷却/生命/法力即时恢复（碧玉）
            case 4, 5, 6 -> 0xFF76CFE0;    // 无冷却/无限蓝/无限金开关（青霄）
            case 9 -> com.myriad.game.Faction.GUARDIAN.argb();
            case 10 -> com.myriad.game.Faction.DESTRUCTION.argb();
            default -> 0xFFB594DE;         // 假人、切磋与切换练习角色（星紫）
        };
    }

    static boolean hasGroupBreakAfter(int row) {
        return row == 0 || row == 3 || row == 6 || row == 8 || row == 11;
    }
}
