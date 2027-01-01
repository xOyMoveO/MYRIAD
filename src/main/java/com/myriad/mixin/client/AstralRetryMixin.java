package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.astral.ReturnTargets;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(DisconnectedScreen.class)
abstract class AstralRetryMixin extends Screen {
    @Shadow @Final private Screen parent;
    @Shadow @Final private LinearLayout layout;
    @Unique private FittingMultiLineTextWidget myriad$reason;
    @Unique private Component myriad$detailsText;
    protected AstralRetryMixin(Component title) { super(title); }
    // Bound the reason, not the footer. Reserve space for the native title and both optional report actions.
    @ModifyArg(method="init",at=@At(value="INVOKE",ordinal=1,
            target="Lnet/minecraft/client/gui/layouts/LinearLayout;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"),index=0,require=0)
    private LayoutElement myriad$details(LayoutElement child) {
        if (!(child instanceof MultiLineTextWidget reason) || !Astral.title() || !Option.UI_LISTS.on()) return child;
        myriad$detailsText = reason.getMessage();
        Component display = myriad$detailsText;
        if (ReturnTargets.canRetry(parent)) {
            String raw = display.getString().toLowerCase(java.util.Locale.ROOT);
            String key = raw.contains("connection refused") || raw.contains("拒绝连接") ? "refused"
                    : raw.contains("timed out") || raw.contains("超时") ? "timed_out" : null;
            var target = ReturnTargets.retryTarget(parent).copy().withColor(0xF1D58B);
            display = target.append("\n").append(key == null ? myriad$detailsText.copy().withColor(0xE5F2FB)
                    : Astral.text(key).copy().withColor(0xE5F2FB));
        } else if (reason.getHeight()<=36 && font.width(display)<=230) return child;
        myriad$reason=new FittingMultiLineTextWidget(0,0,Math.max(80,width-50),Math.max(24,height-134),
                display,font);
        myriad$reason.minimizeHeight();
        return myriad$reason;
    }

    @Inject(method="repositionElements",at=@At("HEAD"))
    private void myriad$fit(CallbackInfo ci) {
        if (myriad$reason==null) return;
        myriad$reason.setWidth(Math.max(80,width-50));
        myriad$reason.setHeight(Math.max(24,height-134));
        myriad$reason.minimizeHeight();
        layout.arrangeElements();
    }

    // Share the native footer row so long failure details and report links keep their own space.
    @ModifyArg(method="init",at=@At(value="INVOKE",ordinal=2,
            target="Lnet/minecraft/client/gui/layouts/LinearLayout;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"),index=0,require=0)
    private LayoutElement myriad$retry(LayoutElement child) {
        if(!(child instanceof Button back) || !Astral.title() || !Option.UI_LISTS.on()) return child;
        if(Option.UI_LOADING.on()) back=AstralButton.wrap(back);
        if(!ReturnTargets.canRetry(parent)) return back;
        var row=LinearLayout.horizontal().spacing(6);
        int retryWidth=Math.clamp(width/4,42,70);
        int copyWidth = myriad$detailsText == null ? 0 : Math.clamp(width/4, 60, 88);
        back.setWidth(Math.min(back.getWidth(),Math.max(40,width-retryWidth-copyWidth-28)));
        row.addChild(back);
        if (myriad$detailsText != null) {
            var copy = new AstralButton(0, 0, copyWidth, back.getHeight(), Astral.text("detail_copy"), false, null, button -> {
                minecraft.keyboardHandler.setClipboard(myriad$detailsText.getString());
                button.setMessage(Astral.text("copied"));
            });
            copy.setTooltip(net.minecraft.client.gui.components.Tooltip.create(myriad$detailsText));
            row.addChild(copy);
        }
        var retry = new AstralButton(0,0,retryWidth,back.getHeight(),Astral.text("retry"),true,()->ReturnTargets.retry(parent));
        retry.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Astral.text("target", Astral.text("retry"), ReturnTargets.retryTarget(parent))));
        row.addChild(retry);
        return row;
    }
}
