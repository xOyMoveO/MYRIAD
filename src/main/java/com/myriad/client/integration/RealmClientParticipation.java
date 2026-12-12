package com.myriad.client.integration;

import com.myriad.client.ClientDataHolder;
import java.util.function.BooleanSupplier;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/** Zero Realm entrypoint (`zero_realm:client_game_active`): client-only local participation check. */
@Environment(EnvType.CLIENT)
public final class RealmClientParticipation implements BooleanSupplier {
    @Override
    public boolean getAsBoolean() {
        return ClientDataHolder.isParticipantActive();
    }
}
