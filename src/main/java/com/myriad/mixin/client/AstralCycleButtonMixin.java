package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.astral.ScreenDecorations;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Skins vanilla CycleButton surfaces inside settings screens to match LobbyTheme craft. */
@Mixin(CycleButton.class)
abstract class AstralCycleButtonMixin<T> {
    @Shadow @Final private CycleButton.ValueListSupplier<T> values;
    @Shadow @Final private Function<T, Component> valueStringifier;
    @Shadow @Final private CycleButton.OnValueChange<T> onValueChange;

    @Unique private boolean myriad$dropdown() {
        return ScreenDecorations.isSettingsScreen(Minecraft.getInstance().gui.screen())
                && values.getSelectedList().size() >= 4;
    }

    @SuppressWarnings("unchecked")
    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void myriad$choose(InputWithModifiers input, CallbackInfo ci) {
        if (!myriad$dropdown()) return;
        ci.cancel();
        var button = (CycleButton<T>) (Object) this;
        var options = java.util.List.copyOf(values.getSelectedList());
        Dropdown.open(button, options.size(), options.indexOf(button.getValue()),
                i -> valueStringifier.apply(options.get(i)), i -> {
                    T value = options.get(i);
                    if (!values.getSelectedList().contains(value)) return;
                    button.setValue(value);
                    onValueChange.onValueChange(button, value);
                });
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void myriad$scroll(double x, double y, double dx, double dy, CallbackInfoReturnable<Boolean> ci) {
        if (myriad$dropdown()) ci.setReturnValue(false);
    }

    @Unique private float myriad$hover;
    @Unique private long myriad$lastMs;

    @WrapWithCondition(method = "extractContents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CycleButton;extractDefaultSprite(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"))
    private boolean myriad$cycleSurface(CycleButton<?> button, GuiGraphicsExtractor g) {
        if (!ScreenDecorations.isSettingsScreen(Minecraft.getInstance().gui.screen())) return true;
        boolean hot = button.active && button.isHoveredOrFocused();
        long now = MenuMotion.nowMs();
        float dt = myriad$lastMs == 0L ? 0.016f : Math.clamp((now - myriad$lastMs) / 1000f, 0.001f, 0.1f);
        myriad$lastMs = now;
        if (MenuMotion.reducedMotion()) myriad$hover = hot ? 1f : 0f;
        else myriad$hover += ((hot ? 1f : 0f) - myriad$hover) * Math.min(1f, dt * 14f);

        LobbyTheme.drawButtonSurface(g, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                button.active, hot, false);
        MenuMotion.drawButtonFx(g, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                button.active, false, myriad$hover, 0L);
        return false;
    }
}
