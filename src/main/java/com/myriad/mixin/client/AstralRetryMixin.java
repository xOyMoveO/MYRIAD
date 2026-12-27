package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.astral.ReturnTargets;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(DisconnectedScreen.class)
abstract class AstralRetryMixin extends Screen {
    @Shadow @Final private Screen parent;
    protected AstralRetryMixin(Component title) { super(title); }
    // Share the native footer row so long failure details and report links keep their own space.
    @ModifyArg(method="init",at=@At(value="INVOKE",ordinal=2,
            target="Lnet/minecraft/client/gui/layouts/LinearLayout;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"),index=0,require=0)
    private LayoutElement myriad$retry(LayoutElement child) {
        if(!(child instanceof Button back) || !Astral.title() || !Option.UI_LISTS.on()) return child;
        if(Option.UI_LOADING.on()) back=AstralButton.wrap(back);
        if(!ReturnTargets.canRetry(parent)) return back;
        var row=LinearLayout.horizontal().spacing(6);
        int retryWidth=Math.clamp(width/4,42,76);
        back.setWidth(Math.min(back.getWidth(),Math.max(40,width-retryWidth-18)));
        row.addChild(back);
        row.addChild(new AstralButton(0,0,retryWidth,back.getHeight(),Astral.text("retry"),true,()->ReturnTargets.retry(parent)));
        return row;
    }
}
