package com.myriad.mixin.client;

import com.myriad.client.render.LobbyAstrolabeRenderState;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ItemDisplayEntityRenderState.class)
public final class LobbyAstrolabeRenderStateMixin implements LobbyAstrolabeRenderState {
    @Unique
    private boolean myriad$lobbyAstrolabe;

    @Unique
    private float myriad$partialTick;

    @Override
    public boolean myriad$isLobbyAstrolabe() {
        return myriad$lobbyAstrolabe;
    }

    @Override
    public void myriad$setLobbyAstrolabe(boolean value) {
        this.myriad$lobbyAstrolabe = value;
    }

    @Override
    public float myriad$partialTick() {
        return myriad$partialTick;
    }

    @Override
    public void myriad$setPartialTick(float partialTick) {
        this.myriad$partialTick = partialTick;
    }
}
