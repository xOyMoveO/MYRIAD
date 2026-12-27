package com.myriad.mixin.client;

import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.integration.RealmClientParticipation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(OptionsScreen.class)
public abstract class MyriadOptionsMixin {
    @ModifyArg(method="init", at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToContents(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"),index=0)
    private LayoutElement myriad$addOptions(LayoutElement content) {
        if (content instanceof GridLayout grid && (RealmClientParticipation.showOptions()
                || Minecraft.getInstance().level==null && com.myriad.client.intro.TrialClient.enabled())) {
            var parent = (Screen)(Object)this;
            grid.addChild(Button.builder(Component.translatable("myriad.options.open"), b ->
                    Minecraft.getInstance().gui.setScreen(new ClientOptionsScreen(parent))).width(308).build(),5,0,1,2);
        }
        return content;
    }
}
