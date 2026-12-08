package com.myriad.client.render;

/** Duck interface on ItemDisplayEntityRenderState marking the central lobby astrolabe display. */
public interface LobbyAstrolabeRenderState {
    boolean myriad$isLobbyAstrolabe();
    void myriad$setLobbyAstrolabe(boolean value);
    float myriad$partialTick();
    void myriad$setPartialTick(float partialTick);
}
