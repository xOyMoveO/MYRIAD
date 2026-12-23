package com.myriad.client.firstperson;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.client.state.TacticalBeltPolicy;
import net.minecraft.client.Minecraft;

/** The no-arms build hides skin geometry only in the local player's own MYRIAD combat/training view (never in lobby). */
public final class FirstPersonArmVisibility {
    private FirstPersonArmVisibility() {}

    public static boolean hidePlayerArms() {
        Minecraft client = Minecraft.getInstance();
        return TacticalBeltPolicy.shouldHideFirstPersonArms(
                ClientDataHolder.modEnabled(),
                LobbyHudPolicy.isInLobby(),
                client.player != null
                        && client.getCameraEntity() == client.player
                        && client.options.getCameraType().isFirstPerson(),
                client.player != null && client.player.isSpectator(),
                RespawnSpectatorView.isActive());
    }
}
