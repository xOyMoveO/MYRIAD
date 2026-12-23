package com.myriad.client.gui.lobby;

import com.mojang.blaze3d.platform.InputConstants;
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
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/**
 * Radial consumable wheel opened by holding Z ({@link MyriadClient#KEY_SUPPLY_POTION}).
 * Move mouse to choose a specific consumable, release Z (or left-click) to use; center / Esc / right-click cancels.
 */
public final class TacticalSupplyWheel extends Screen {
    public record Entry(String id, int payloadSlot, Supplier<Item> item, int accentColor) {}

    public static final List<Entry> ENTRIES = List.of(
            new Entry("blood_pill", UseSupplyPayload.ITEM_BLOOD_PILL, ModItems.BLOOD_PILL, SkillChoiceTheme.HP_HI),
            new Entry("mana_pill", UseSupplyPayload.ITEM_MANA_PILL, ModItems.MANA_PILL, SkillChoiceTheme.MANA_HI),
            new Entry("true_sight_charm", UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM, ModItems.TRUE_SIGHT_CHARM, 0xFFB88CFF),
            new Entry("scout_totem", UseSupplyPayload.ITEM_SCOUT_TOTEM, ModItems.SCOUT_TOTEM, SkillChoiceTheme.JADE),
            new Entry("spirit_snare", UseSupplyPayload.ITEM_SPIRIT_SNARE, ModItems.SPIRIT_SNARE, SkillChoiceTheme.GOLD_BRIGHT)
    );

    private int selected = -1;
    private boolean closed;
    private ClientLevel world;

    private TacticalSupplyWheel() {
        super(Component.translatable("screen.myriad.supply_wheel.title"));
    }

    public static boolean open() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || mc.gui.screen() != null) return false;
        if (!available(mc)) return false;
        mc.setScreenAndShow(new TacticalSupplyWheel());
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

    @Override
    protected void init() {
        world = Minecraft.getInstance().level;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        TacticalBeltInput.onWheelClosed();
        super.onClose();
    }

    @Override
    public void removed() {
        TacticalBeltInput.onWheelClosed();
        super.removed();
    }

    @Override
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!available(mc) || !mc.isWindowActive() || world != mc.level) {
            onClose();
        }
    }

    private int outerRadius() {
        return Math.max(58, Math.min(92, Math.min(width / 2 - 42, height / 2 - 36)));
    }

    private int innerRadius(int outer) {
        return Math.max(24, Math.round(outer * 0.40f));
    }

    private int selectAt(double mouseX, double mouseY) {
        int outer = outerRadius();
        return TacticalBeltPolicy.wheelSector(mouseX - width * 0.5, mouseY - height * 0.5, innerRadius(outer), ENTRIES.size());
    }

    private void confirmAndClose() {
        if (closed) return;
        closed = true;
        Minecraft mc = Minecraft.getInstance();
        if (selected >= 0 && selected < ENTRIES.size() && available(mc) && world == mc.level && mc.isWindowActive()) {
            Entry entry = ENTRIES.get(selected);
            if (TacticalBeltClient.countItem(mc.player, entry.item().get()) > 0) {
                Packets.sendToServer(new UseSupplyPayload(entry.payloadSlot()));
            }
        }
        onClose();
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (MyriadClient.KEY_SUPPLY_POTION.matches(event)) {
            Minecraft mc = Minecraft.getInstance();
            var window = mc.getWindow();
            selected = selectAt(mc.mouseHandler.getScaledXPos(window), mc.mouseHandler.getScaledYPos(window));
            confirmAndClose();
            return true;
        }
        return super.keyReleased(event);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (MyriadClient.KEY_SUPPLY_POTION.matchesMouse(event)) {
            selected = selectAt(event.x(), event.y());
            confirmAndClose();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        int button = event.buttonInfo().button();
        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            closed = true;
            onClose();
            return true;
        }
        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            selected = selectAt(event.x(), event.y());
            confirmAndClose();
            return true;
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            closed = true;
            onClose();
            return true;
        }
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partial) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;

        selected = selectAt(mouseX, mouseY);
        int cx = width / 2;
        int cy = height / 2;
        int outer = outerRadius();
        int inner = innerRadius(outer);
        int count = ENTRIES.size();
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
            gui.centeredText(font, Component.translatable("signal.myriad.cancel"), cx, cy - 4, 0xFFE3EDF5);
        }

        // Bottom control hint
        String keyLabel = TacticalBeltOverlay.keyCap(MyriadClient.KEY_SUPPLY_POTION);
        if (keyLabel.isEmpty()) keyLabel = "Z";
        Component hint = Component.translatable("screen.myriad.supply_wheel.hold_hint", keyLabel);
        int hintY = cy + outer + 10;
        for (var line : font.split(hint, Math.max(120, width - 20))) {
            gui.centeredText(font, line, cx, hintY, 0xFFE3EDF5);
            hintY += 10;
        }
    }

    private static int chord(int radius, int dy) {
        int sq = radius * radius - dy * dy;
        return sq <= 0 ? 0 : (int) Math.sqrt(sq);
    }
}
