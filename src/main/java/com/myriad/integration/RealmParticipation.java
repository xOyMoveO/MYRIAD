package com.myriad.integration;

import com.myriad.game.ModState;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;

/** Zero Realm entrypoint (`zero_realm:server_game_active`): per-player server participation predicate. */
public final class RealmParticipation implements Predicate<ServerPlayer> {
    @Override
    public boolean test(ServerPlayer player) {
        return player != null && ModState.isEnabled() && RealmSession.isManaged()
                && RealmSession.isMember(player.getUUID());
    }
}
