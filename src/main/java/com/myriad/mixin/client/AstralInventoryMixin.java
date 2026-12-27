package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.InventorySkin;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InventoryScreen.class)
abstract class AstralInventoryMixin extends AbstractContainerScreen<InventoryMenu> {
    protected AstralInventoryMixin(InventoryMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    // Render the new backing after the vanilla texture but before its player model.
    @Inject(method = "extractBackground", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/inventory/InventoryScreen;extractEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIIIFFFLnet/minecraft/world/entity/LivingEntity;)V"))
    private void myriad$portrait(GuiGraphicsExtractor g, int mx, int my, float dt, CallbackInfo ci) {
        if (InventorySkin.applies(this)) InventorySkin.background(this, g, menu, leftPos, topPos, imageWidth, imageHeight);
    }

    @ModifyConstant(method = "extractLabels", constant = @Constant(intValue = 0xff404040))
    private int myriad$craftingTitle(int original) {
        return InventorySkin.applies(this) ? Astral.GOLD : original;
    }
}
