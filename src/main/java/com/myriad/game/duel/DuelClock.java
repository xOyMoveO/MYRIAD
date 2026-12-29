package com.myriad.game.duel;

import com.myriad.character.skills.huzuo.TwinState;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;

/** Server-side combat deadlines only. Leave the dimension, lobby and training clocks running. */
public final class DuelClock {
    private static long pausedTicks;

    private DuelClock() {}

    public static void startTick(MinecraftServer server) {
        if (!Duels.active()) reset();
        else if (Duels.paused()) pausedTicks++;
    }

    static void reset() { pausedTicks = 0; }

    public static long now(Entity entity) {
        long time = entity.level().getGameTime();
        if (pausedTicks == 0 || entity.level().isClientSide()) return time;
        var owner = TwinState.owner(entity);
        return owner == null ? time : at(owner.getUUID(), time);
    }

    public static long at(UUID seat, long time) {
        return pausedTicks != 0 && Duels.participant(seat) ? time - pausedTicks : time;
    }
}
