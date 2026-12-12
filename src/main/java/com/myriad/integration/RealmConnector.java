package com.myriad.integration;

import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;

/** Zero Realm entrypoint (`zero_realm:connect/myriad`): validates world/arena readiness and admits a player. */
public final class RealmConnector implements Consumer<ServerPlayer> {
    @Override
    public void accept(ServerPlayer player) {
        RealmSession.connect(player);
    }
}
