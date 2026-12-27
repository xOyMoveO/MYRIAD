package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ServerSelectionList.class)
abstract class AstralServerListMixin extends ObjectSelectionList<ServerSelectionList.Entry> {
    protected AstralServerListMixin(Minecraft mc, int w, int h, int y, int row) {
        super(mc,w,h,y,row);
    }

    @Override protected void extractListBackground(GuiGraphicsExtractor g) {
        if (!Astral.enabled() || !Option.UI_LISTS.on()) {
            super.extractListBackground(g);
            return;
        }
        Astral.panel(g,getX(),getY(),getWidth(),getHeight()-3);
    }

    @Override protected void extractListSeparators(GuiGraphicsExtractor g) {
        if (!Astral.enabled() || !Option.UI_LISTS.on()) super.extractListSeparators(g);
    }

    @Override protected void extractSelection(GuiGraphicsExtractor g, ServerSelectionList.Entry entry, int color) {
        if (!Astral.enabled() || !Option.UI_LISTS.on()) {
            super.extractSelection(g,entry,color);
            return;
        }
        int x=entry.getX(), y=entry.getY(), w=entry.getWidth(), h=entry.getHeight();
        g.fill(x,y,x+w,y+h,0xc0175061);
        g.outline(x,y,w,h,isFocused()?Astral.accent():Astral.GOLD);
    }
}
