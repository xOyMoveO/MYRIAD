package com.myriad.integration;

import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;

/** Zero Realm entrypoint (`zero_realm:server_game_reconnect`): resumes active members or finishes offline exit. */
public final class RealmReconnect implements Predicate<ServerPlayer> {
    @Override
    public boolean test(ServerPlayer player) {
        return RealmSession.handleReconnect(player);
    }
}
