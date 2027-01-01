package com.myriad.client.gui.lobby;

import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.CultivationIcons;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.choice.SkillChoiceTheme;
import com.myriad.client.hud.TacticalBeltOverlay;
import com.myriad.client.input.TacticalBeltInput;
import com.myriad.client.state.TacticalBeltClient;
import com.myriad.client.state.TacticalBeltPolicy;
import com.myriad.network.Packets;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.registry.ModItems;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/**
 * Non-blocking HUD radial consumable wheel opened by holding Z ({@link MyriadClient#KEY_SUPPLY_POTION}).
 * Keeps movement and skill keys active while mouse movement steers a virtual radial pointer.
 */
public final class TacticalSupplyWheel {
    public record Entry(String id, int payloadSlot, Supplier<Item> item, int accentColor) {}

    public static final List<Entry> ENTRIES = List.of(
            new Entry("blood_pill", UseSupplyPayload.ITEM_BLOOD_PILL, ModItems.BLOOD_PILL, SkillChoiceTheme.HP_HI),
            new Entry("mana_pill", UseSupplyPayload.ITEM_MANA_PILL, ModItems.MANA_PILL, SkillChoiceTheme.MANA_HI),
            new Entry("true_sight_charm", UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM, ModItems.TRUE_SIGHT_CHARM, 0xFFB88CFF),
            new Entry("scout_totem", UseSupplyPayload.ITEM_SCOUT_TOTEM, ModItems.SCOUT_TOTEM, SkillChoiceTheme.JADE),
            new Entry("spirit_snare", UseSupplyPayload.ITEM_SPIRIT_SNARE, ModItems.SPIRIT_SNARE, SkillChoiceTheme.GOLD_BRIGHT)
    );

    private static boolean open;
    private static double cursorX;
    private static double cursorY;
    private static int selected = -1;
    private static ClientLevel world;

    private TacticalSupplyWheel() {}

    public static boolean isOpen() {
        return open;
    }

    public static boolean open() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || mc.gui.screen() != null) return false;
        if (!available(mc)) return false;
        com.myriad.client.state.TwinClient.cancel();
        TeamSignalWheel.cancel();
        open = true;
        cursorX = 0.0;
        cursorY = 0.0;
        selected = -1;
        world = mc.level;
        return true;
    }

    public static boolean available(Minecraft mc) {
        return mc != null
                && mc.player != null
                && mc.level != null
                && mc.player.isAlive()
                && ClientDataHolder.modEnabled()
                && TacticalBeltClient.showsBelt()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0;
    }

    public static void cancel() {
        if (!open) return;
        open = false;
        cursorX = 0.0;
        cursorY = 0.0;
        selected = -1;
        world = null;
        TacticalBeltInput.onWheelClosed();
    }

    public static void confirmAndClose() {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        int chosen = selected;
        ClientLevel openedWorld = world;
        cancel();
        if (chosen >= 0 && chosen < ENTRIES.size() && available(mc)
                && openedWorld == mc.level && mc.isWindowActive()) {
            Entry entry = ENTRIES.get(chosen);
            if (TacticalBeltClient.countItem(mc.player, entry.item().get()) > 0) {
                Packets.sendToServer(new UseSupplyPayload(entry.payloadSlot()));
            }
        }
    }

    public static void tick(Minecraft mc) {
        if (!open) return;
        if (!available(mc) || !mc.isWindowActive() || mc.gui.screen() != null || world != mc.level) {
            cancel();
        }
    }

    /** Routes grabbed mouse movement into the wheel's virtual cursor without turning the camera. */
    public static boolean consumeMouseDelta(double rawDx, double rawDy) {
        if (!open) return false;
        Minecraft mc = Minecraft.getInstance();
        var win = mc.getWindow();
        double scaleX = win.getGuiScaledWidth() / (double) Math.max(1, win.getScreenWidth());
        double scaleY = win.getGuiScaledHeight() / (double) Math.max(1, win.getScreenHeight());
        cursorX += rawDx * scaleX;
        cursorY += rawDy * scaleY;
        int outer = outerRadius(win.getGuiScaledWidth(), win.getGuiScaledHeight());
        double maxR = outer + 8.0;
        double distSq = cursorX * cursorX + cursorY * cursorY;
        if (distSq > maxR * maxR) {
            double scale = maxR / Math.sqrt(distSq);
            cursorX *= scale;
            cursorY *= scale;
        }
        selected = TacticalBeltPolicy.wheelSector(cursorX, cursorY, innerRadius(outer), ENTRIES.size());
        return true;
    }

    static int outerRadius(int width, int height) {
        return Math.max(58, Math.min(92, Math.min(width / 2 - 42, height / 2 - 36)));
    }

    static int innerRadius(int outer) {
        return Math.max(24, Math.round(outer * 0.40f));
    }

    public static void renderOverlay(GuiGraphicsExtractor gui) {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !available(mc) || mc.gui.screen() != null) {
            cancel();
            return;
        }

        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        int cx = width / 2;
        int cy = height / 2;
        int outer = outerRadius(width, height);
        int inner = innerRadius(outer);
        int count = ENTRIES.size();
        double sectorSpan = Math.PI * 2.0 / count;
        selected = TacticalBeltPolicy.wheelSector(cursorX, cursorY, inner, count);

        drawRim(gui, cx, cy, outer, inner, count);

        // Hovered sector highlight fill
        if (selected >= 0 && selected < count) {
            Entry sel = ENTRIES.get(selected);
            int ownedCount = TacticalBeltClient.countItem(player, sel.item().get());
            int highlightRgb = ownedCount > 0 ? (sel.accentColor() & 0x00FFFFFF) : 0x55646B;
            int highlightColor = (ownedCount > 0 ? 0x58000000 : 0x3A000000) | highlightRgb;
            double centerAngle = selected * sectorSpan - Math.PI / 2.0;
            for (double a = centerAngle - sectorSpan * 0.5 + 0.03; a <= centerAngle + sectorSpan * 0.5 - 0.03; a += 0.045) {
                double cos = Math.cos(a);
                double sin = Math.sin(a);
                for (int r = inner + 3; r < outer - 2; r += 3) {
                    int x = cx + (int) Math.round(cos * r);
                    int y = cy + (int) Math.round(sin * r);
                    gui.fill(x - 1, y - 1, x + 2, y + 2, highlightColor);
                }
            }
        }

        // Sector icons, names, and owned counts
        var font = mc.font;
        double itemRadius = (inner + outer) * 0.52;
        for (int i = 0; i < count; i++) {
            Entry entry = ENTRIES.get(i);
            int ownedCount = TacticalBeltClient.countItem(player, entry.item().get());
            boolean owned = ownedCount > 0;
            boolean hovered = i == selected;
            double angle = i * sectorSpan - Math.PI / 2.0;
            int sx = cx + (int) Math.round(Math.cos(angle) * itemRadius);
            int sy = cy + (int) Math.round(Math.sin(angle) * itemRadius);

            int iconSize = hovered && owned ? 22 : 18;
            int ix = sx - iconSize / 2;
            int iy = sy - iconSize / 2 - 4;
            if (hovered) {
                int border = owned ? (0xEE000000 | (entry.accentColor() & 0x00FFFFFF)) : 0x8864757B;
                gui.outline(ix - 2, iy - 2, iconSize + 4, iconSize + 4, border);
            }
            CultivationIcons.supply(gui, entry.id(), new Box(ix, iy, iconSize, iconSize));
            if (!owned) {
                gui.fill(ix, iy, ix + iconSize, iy + iconSize, 0x9E09141A);
            }

            // Count badge
            String countText = owned ? "×" + ownedCount : "0";
            int cw = font.width(countText);
            int bx = ix + iconSize - cw + 2;
            int by = iy + iconSize - 8;
            gui.fill(bx - 1, by - 1, bx + cw + 1, by + 8, 0xCC061016);
            gui.text(font, countText, bx, by, owned ? SkillChoiceTheme.GOLD_BRIGHT : SkillChoiceTheme.MUTED);

            // Item name below icon
            String shortName = Component.translatable("item.myriad." + entry.id()).getString();
            int nameColor = !owned ? SkillChoiceTheme.MUTED
                    : hovered ? SkillChoiceTheme.GOLD_BRIGHT : 0xFFE6EFEA;
            gui.centeredText(font, shortName, sx, iy + iconSize + 3, nameColor);
        }

        // Center hub status text
        if (selected >= 0 && selected < count) {
            Entry sel = ENTRIES.get(selected);
            int ownedCount = TacticalBeltClient.countItem(player, sel.item().get());
            String titleText = Component.translatable("item.myriad." + sel.id()).getString();
            gui.centeredText(font, titleText, cx, cy - 8, ownedCount > 0 ? sel.accentColor() : SkillChoiceTheme.MUTED);
            String subText = ownedCount > 0
                    ? Component.translatable("screen.myriad.supply_wheel.owned", ownedCount).getString()
                    : Component.translatable("screen.myriad.supply_wheel.empty").getString();
            gui.centeredText(font, subText, cx, cy + 3, ownedCount > 0 ? SkillChoiceTheme.GOLD_BRIGHT : 0xFFB87070);
        } else {
            gui.centeredText(font, Component.translatable("signal.myriad.cancel"), cx, cy + 7, 0xFFE3EDF5);
        }

        // Virtual radial cursor dot + subtle direction indicator
        int accent = selected >= 0 && selected < count
                ? (0xFF000000 | (ENTRIES.get(selected).accentColor() & 0x00FFFFFF))
                : 0xFFE6D6B0;
        drawVirtualCursor(gui, cx, cy, cursorX, cursorY, accent);

        // Keep the resource row below the wheel free.
        String keyLabel = TacticalBeltOverlay.keyCap(MyriadClient.KEY_SUPPLY_POTION);
        if (keyLabel.isEmpty()) keyLabel = "Z";
        Component hint = Component.translatable("screen.myriad.supply_wheel.hold_hint", keyLabel);
        hint(gui, font, hint, cx, cy - outer);
    }

    static void hint(GuiGraphicsExtractor gui, net.minecraft.client.gui.Font font, Component hint, int cx, int rim) {
        int span = Math.max(80, gui.guiWidth() - 20);
        int y = Math.max(3, rim - 18);
        int width = Math.min(span, font.width(hint)) / 2 + 5;
        gui.fill(cx - width, y - 3, cx + width, y + 11, 0xDC07141D);
        com.myriad.client.gui.astral.Astral.label(gui, hint, cx, y + 4, span, 1, 0xFFE3EDF5);
    }

    static void drawRim(GuiGraphicsExtractor gui, int cx, int cy, int outer, int inner, int count) {
        double sectorSpan = Math.PI * 2.0 / count;
        // Outer ring & bronze border
        for (int dy = -outer - 2; dy <= outer + 2; dy += 2) {
            int outerRim = chord(outer + 2, dy);
            int ringOuter = chord(outer, dy);
            int ringInner = Math.abs(dy) < inner ? chord(inner, dy) : 0;
            if (outerRim > ringOuter) {
                gui.fill(cx - outerRim, cy + dy, cx - ringOuter, cy + dy + 2, 0xCC7B6A4A);
                gui.fill(cx + ringOuter, cy + dy, cx + outerRim, cy + dy + 2, 0xCC7B6A4A);
            }
            if (ringOuter > ringInner) {
                gui.fill(cx - ringOuter, cy + dy, cx - ringInner, cy + dy + 2, 0xD20B1A21);
                gui.fill(cx + ringInner, cy + dy, cx + ringOuter, cy + dy + 2, 0xD20B1A21);
            }
            if (ringInner > 0) {
                gui.fill(cx - ringInner, cy + dy, cx + ringInner, cy + dy + 2, 0xB8071117);
            }
        }

        // Inner hub border ring
        for (int i = 0; i < 48; i++) {
            double a = Math.PI * 2.0 * i / 48.0;
            int px = cx + (int) Math.round(Math.cos(a) * inner);
            int py = cy + (int) Math.round(Math.sin(a) * inner);
            gui.fill(px, py, px + 1, py + 1, 0xAAC6A268);
        }

        // Radial sector dividers
        for (int i = 0; i < count; i++) {
            double boundary = i * sectorSpan - Math.PI / 2.0 - sectorSpan * 0.5;
            double cos = Math.cos(boundary);
            double sin = Math.sin(boundary);
            for (int r = inner + 1; r < outer; r += 2) {
                int x = cx + (int) Math.round(cos * r);
                int y = cy + (int) Math.round(sin * r);
                gui.fill(x, y, x + 1, y + 1, 0x805D7670);
            }
        }
    }

    static void drawVirtualCursor(GuiGraphicsExtractor gui, int cx, int cy, double dx, double dy, int accent) {
        double dist = Math.hypot(dx, dy);
        if (dist > 6.0) {
            int steps = Math.min(20, (int) (dist / 4.0));
            int rayColor = (accent & 0x00FFFFFF) | 0x66000000;
            for (int i = 1; i < steps; i++) {
                double f = i / (double) steps;
                int rx = cx + (int) Math.round(dx * f);
                int ry = cy + (int) Math.round(dy * f);
                gui.fill(rx, ry, rx + 1, ry + 1, rayColor);
            }
        }
        int px = cx + (int) Math.round(dx);
        int py = cy + (int) Math.round(dy);
        gui.fill(px - 3, py - 3, px + 4, py + 4, 0xCC061016);
        gui.fill(px - 2, py - 2, px + 3, py + 3, accent);
        gui.fill(px - 1, py - 1, px + 2, py + 2, 0xFFFFFFFF);
    }

    private static int chord(int radius, int dy) {
        int sq = radius * radius - dy * dy;
        return sq <= 0 ? 0 : (int) Math.sqrt(sq);
    }
}
