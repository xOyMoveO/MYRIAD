package com.myriad.mixin.common;

import com.myriad.character.skills.jie.JieState;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
abstract class JiePickupMixin {
    @Inject(method="playerTouch", at=@At("HEAD"), cancellable=true)
    private void myriad$separatePickup(Player player, CallbackInfo ci) {
        if (JieState.isolated(player)) ci.cancel();
    }
}
