package com.myriad.client.gui.astral;

import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.DispenserScreen;
import net.minecraft.client.gui.screens.inventory.HopperScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;

import static com.myriad.client.gui.astral.Astral.*;

/** Decorative layers only. Logical positions and visibility always come from the current menu. */
public final class InventorySkin {
    private InventorySkin() {}

    public static boolean applies(Object screen) {
        var player = Minecraft.getInstance().player;
        return player != null && !player.isSpectator() && !(screen instanceof CreativeModeInventoryScreen)
                && screen.getClass().getPackageName().equals(AbstractContainerScreen.class.getPackageName())
                && enabled() && Option.UI_INVENTORY.on();
    }

    /** Screens whose vanilla panels have no workstation controls, progress or animated contents. */
    public static boolean plain(Object screen) {
        return screen instanceof InventoryScreen || screen instanceof ContainerScreen || screen instanceof CraftingScreen
                || screen instanceof HopperScreen || screen instanceof ShulkerBoxScreen || screen instanceof DispenserScreen;
    }

    public static void background(Object screen, GuiGraphicsExtractor g, AbstractContainerMenu menu,
                                  int x, int y, int w, int h) {
        boolean inventory = screen instanceof InventoryScreen;
        boolean replace = plain(screen);
        if (replace) {
            g.fill(x, y, x + w, y + h, INK);
            panel(g, x - 4, y - 4, w + 8, h + 8);
            if (inventory) {
                image(g, "inventory/portrait", x + 26, y + 8, 49, 70);
                image(g, "inventory/craft", x + 135, y + 28, 16, 16);
                g.fill(x + 8, y + 80, x + w - 8, y + 81, 0x6ce8c17a);
            } else if (screen instanceof CraftingScreen) {
                image(g, "inventory/craft", x + 94, y + 34, 18, 18);
            }
        } else {
            // Preserve the entire interior (book, heat, progress, merchant offers, mount or smithing model).
            g.outline(x - 3, y - 3, w + 6, h + 6, GOLD);
            g.outline(x - 2, y - 2, w + 4, h + 4, INK);
            g.outline(x - 1, y - 1, w + 2, h + 2, 0xff385474);
        }
        for (Slot slot : menu.slots) {
            if (!slot.isActive() || slot.x < 1 || slot.y < 1 || slot.x + 17 > w || slot.y + 17 > h) continue;
            if (!replace && !(slot.container instanceof Inventory)) {
                // Some stations bake empty-item hints into the background, outside Slot.getNoItemIcon().
                g.outline(x + slot.x - 1, y + slot.y - 1, 18, 18, 0xff466581);
                continue;
            }
            String layer = "inventory/slot";
            if (slot.container instanceof Inventory) {
                int id = slot.getContainerSlot();
                if (id < 9) layer = "inventory/hotbar";
                else if (id >= 36) layer = "inventory/equipment";
            }
            if ((inventory || screen instanceof CraftingScreen) && slot.index == 0) layer = "inventory/equipment";
            image(g, layer, x + slot.x - 1, y + slot.y - 1, 18, 18);
        }
    }

    private record Tip(Identifier style, Identifier background, Identifier frame) {
        Tip(String name) {
            this(Identifier.fromNamespaceAndPath("myriad", "astral/" + name), sprite(name, "background"), sprite(name, "frame"));
        }
        private static Identifier sprite(String name, String part) {
            return Identifier.fromNamespaceAndPath("myriad", "textures/gui/sprites/tooltip/astral/" + name + "_" + part + ".png");
        }
        Identifier available() {
            var resources = Minecraft.getInstance().getResourceManager();
            return resources.getResource(background).isPresent() && resources.getResource(frame).isPresent() ? style : null;
        }
    }

    private static final Tip COMMON = new Tip("common"), UNCOMMON = new Tip("uncommon"),
            RARE = new Tip("rare"), EPIC = new Tip("epic"), MYRIAD = new Tip("myriad");

    public static Identifier tooltip(ItemStack item) {
        var key = BuiltInRegistries.ITEM.getKey(item.getItem());
        if (key != null && key.getNamespace().equals("myriad")) return MYRIAD.available();
        Rarity rarity = item.getRarity();
        if (rarity == Rarity.UNCOMMON) return UNCOMMON.available();
        if (rarity == Rarity.RARE) return RARE.available();
        return (rarity == Rarity.EPIC ? EPIC : COMMON).available();
    }
}
