package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.InventorySkin;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep recipe-book visibility, translated coordinates, drag state and tooltip content entirely native. */
@Mixin(AbstractContainerScreen.class)
abstract class AstralContainerMixin {
    @Shadow protected int leftPos;
    @Shadow protected int topPos;
    @Shadow @Final protected int imageWidth;
    @Shadow @Final protected int imageHeight;
    @Shadow @Final protected AbstractContainerMenu menu;
    @Shadow protected Slot hoveredSlot;

    // Recipe-book screens call extractContents directly and can skip it on narrow layouts.
    @Inject(method = "extractContents", at = @At("HEAD"))
    private void myriad$frame(GuiGraphicsExtractor g, int mx, int my, float dt, CallbackInfo ci) {
        if ((Object)this instanceof InventoryScreen || !InventorySkin.applies(this)) return;
        InventorySkin.background(this, g, menu, leftPos, topPos, imageWidth, imageHeight);
    }

    @ModifyConstant(method = "extractLabels", constant = @Constant(intValue = 0xff404040))
    private int myriad$label(int original) {
        return InventorySkin.plain(this) && InventorySkin.applies(this) ? Astral.GOLD : original;
    }

    @Inject(method = "extractSlotHighlightFront", at = @At("TAIL"))
    private void myriad$highlight(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (hoveredSlot == null || !hoveredSlot.isHighlightable() || !InventorySkin.applies(this)) return;
        g.outline(hoveredSlot.x - 1, hoveredSlot.y - 1, 18, 18, Astral.JADE);
    }

    @ModifyArg(method = "extractTooltip", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;Ljava/util/Optional;IILnet/minecraft/resources/Identifier;Z)V"), index = 5)
    private Identifier myriad$itemTip(Identifier original) {
        if (original != null || hoveredSlot == null || !InventorySkin.applies(this)) return original;
        return InventorySkin.tooltip(hoveredSlot.getItem());
    }
}
