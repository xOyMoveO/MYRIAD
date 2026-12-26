package com.myriad.client.integration;

import com.myriad.client.ClientDataHolder;
import com.myriad.integration.RealmSession;
import java.util.function.BooleanSupplier;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/** Zero Realm entrypoint (`zero_realm:client_game_active`): client-only local participation check. */
@Environment(EnvType.CLIENT)
public final class RealmClientParticipation implements BooleanSupplier {
    private static final boolean INTEGRATED = FabricLoader.getInstance().isModLoaded("zero_realm");

    /** The per-player packet and the dimension can arrive on different ticks during a transfer. */
    public static boolean inRealmGame() {
        return INTEGRATED && ClientDataHolder.isParticipantActive()
                && RealmSession.isInMyriadDimension(Minecraft.getInstance().player);
    }

    public static boolean showOptions() {
        return !INTEGRATED || inRealmGame();
    }

    @Override
    public boolean getAsBoolean() {
        return ClientDataHolder.isParticipantActive();
    }
}
