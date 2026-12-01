package com.myriad.client;

/** Duck interface on ItemDisplayEntityRenderState marking the central lobby astrolabe display. */
public interface LobbyAstrolabeRenderState {
    boolean myriad$isLobbyAstrolabe();
    void myriad$setLobbyAstrolabe(boolean value);
    float myriad$partialTick();
    void myriad$setPartialTick(float partialTick);
}
