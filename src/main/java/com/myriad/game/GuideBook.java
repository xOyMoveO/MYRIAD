package com.myriad.game;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Migration only. Never scan a saved vanilla inventory or match on display name alone. */
public final class GuideBook {
    private GuideBook() {}

    public static void removeLegacy(ServerPlayer player) {
        if (!ModState.isActiveFor(player)) return;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (legacy(inventory.getItem(slot))) inventory.setItem(slot, ItemStack.EMPTY);
        }
    }

    private static boolean legacy(ItemStack item) {
        if (!item.is(Items.WRITTEN_BOOK)
                || !Component.translatable("guide.myriad.title").equals(item.get(DataComponents.CUSTOM_NAME))) return false;
        var content = item.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if (content == null || !content.author().equals("MYRIAD") || content.generation() != 0
                || !content.title().equals(Filterable.passThrough("MYRIAD Guide"))
                || !content.resolved() || content.pages().isEmpty()) return false;
        for (int i = 0; i < content.pages().size(); i++) {
            var expected = Filterable.passThrough(Component.translatable("guide.myriad.page" + (i + 1)));
            if (!expected.equals(content.pages().get(i))) return false;
        }
        return true;
    }
}
