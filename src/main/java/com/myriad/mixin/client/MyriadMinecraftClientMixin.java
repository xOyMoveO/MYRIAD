package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class MyriadMinecraftClientMixin {
    @Shadow private int missTime;
    @Shadow private void pick(float partialTick) { throw new AssertionError(); }

    @Inject(method="handleKeybinds", at=@At("HEAD"))
    private void myriad$interceptHotbarAndInventory(CallbackInfo ci) {
        var mc = (Minecraft)(Object)this;
        if (com.myriad.client.state.TacticalBeltClient.locksHotbar()) {
            for (var key : mc.options.keyHotbarSlots) {
                while (key.consumeClick()) {}
            }
        }
        if (com.myriad.client.state.TacticalBeltClient.interceptsInventoryKey(mc)
                && mc.options.keyInventory.consumeClick()) {
            while (mc.options.keyInventory.consumeClick()) {}
            com.myriad.client.state.TacticalBeltClient.openSmartHub(mc);
        }
    }

    @Inject(method="handleKeybinds", at=@At("TAIL"))
    private void myriad$consumeMeleePress(CallbackInfo ci) {
        com.myriad.client.input.LuoxiaInput.afterKeybinds();
        var mc = (Minecraft)(Object)this;
        if (com.myriad.client.input.MeleeAttackBuffer.ready(mc)) {
            if (missTime > 0) return;
            pick(1.0f);
            if (com.myriad.client.input.MeleeAssistInput.hasAttackTarget(mc)) MyriadClient.submitBufferedMelee(mc);
            else com.myriad.client.input.InputFeedback.show(com.myriad.combat.InputFailure.ATTACK_TARGET);
            return;
        }
        if (missTime <= 0 && com.myriad.client.input.MeleeAttackBuffer.canHoldAutoAttack(mc)) {
            pick(1.0f);
            if (com.myriad.client.input.MeleeAssistInput.hasAttackTarget(mc)) {
                MyriadClient.submitBufferedMelee(mc);
                return;
            }
        }
        MyriadClient.tickHoldRangedAutoAttack(mc);
    }


    @Inject(method="setScreenAndShow", at=@At("HEAD"))
    private void myriad$cancelBowForScreen(net.minecraft.client.gui.screens.Screen screen, CallbackInfo ci) {
        if (screen != null) {
            com.myriad.client.input.LuoxiaInput.menuOpened((Minecraft)(Object)this);
            com.myriad.client.input.TacticalBeltInput.clearPreview();
            com.myriad.client.state.TwinClient.cancel();
            com.myriad.client.gui.lobby.TacticalSupplyWheel.cancel();
            com.myriad.client.gui.lobby.TeamSignalWheel.cancel();
            com.myriad.client.input.TacticalMapInput.cancel();
        }
    }

    @Inject(method="startUseItem", at=@At("HEAD"), cancellable=true)
    private void myriad$bowUse(CallbackInfo ci) {
        if (com.myriad.client.input.TacticalBeltInput.beginHeldItemPreview((Minecraft)(Object)this)) {
            ci.cancel();
            return;
        }
        if (com.myriad.client.input.LuoxiaInput.consumesUse()) ci.cancel();
    }

    @Inject(method="startAttack",at=@At("HEAD"),cancellable=true)
    private void myriad$authoritativeAttack(CallbackInfoReturnable<Boolean> cir) {
        var input = MyriadClient.attack(missTime <= 0);
        if (input.isMeleeAssist()) cir.setReturnValue(true);
        else if (input.isCanceled()) cir.setReturnValue(false);
    }
    @Inject(method="continueAttack",at=@At("HEAD"),cancellable=true)
    private void myriad$noCustomAttackMining(boolean held,CallbackInfo ci) {
        if(!com.myriad.client.ClientDataHolder.modEnabled()
                || com.myriad.client.ClientDataHolder.characterId().isEmpty())return;
        if(com.myriad.client.input.MeleeAttackBuffer.suppressMining() && held
                || held && com.myriad.client.ClientDataHolder.canFight()
                        && com.myriad.client.input.MeleeAssistInput.hasAttackTarget((Minecraft)(Object)this)
                || com.myriad.client.RespawnSpectatorView.isActive()
                || com.myriad.client.ClientDataHolder.placementType()!=0
                || com.myriad.client.ClientDataHolder.isChanneling()
                || com.myriad.client.ClientDataHolder.buffTicks("g1_stun")>0
                || !com.myriad.combat.VanillaMeleeAttack.usesVanilla(
                    com.myriad.character.CharacterType.byId(com.myriad.client.ClientDataHolder.characterId())))ci.cancel();
    }
    @Inject(method="renderFrame",at=@At("HEAD"))
    private void myriad$suppressHurtCamera(boolean tick,CallbackInfo ci) { MyriadClient.beforeRenderFrame(); }

    @Redirect(method="handleKeybinds",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;releaseUsingItem(Lnet/minecraft/world/entity/player/Player;)V"))
    private void myriad$keepLuoxiaDraw(net.minecraft.client.multiplayer.MultiPlayerGameMode gameMode,
            net.minecraft.world.entity.player.Player player) {
        if (!player.getUseItem().is(com.myriad.registry.ModItems.GUIXIA_BOW.get())) gameMode.releaseUsingItem(player);
    }
}
