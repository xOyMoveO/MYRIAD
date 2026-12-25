package com.myriad.character.skills.jie;

import com.myriad.character.ability.ActionTime;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/** Owned by the server tick and cleared alongside AbilityRuntime's actor. */
public final class JieState {
    private static final Map<UUID, JieState> STATES = new HashMap<>();
    int step;
    long comboUntil, crescentUntil;
    double recovery;
    boolean casting;
    RiftWalk.Trip trip;

    static JieState of(ServerPlayer p) {
        return STATES.computeIfAbsent(p.getUUID(), key -> new JieState());
    }

    static boolean busy(ServerPlayer p) {
        var s = STATES.get(p.getUUID());
        return s != null && (s.casting || s.trip != null);
    }

    public static boolean outside(Entity actor) {
        if (!(actor instanceof ServerPlayer)) return false;
        var s = STATES.get(actor.getUUID());
        return s != null && s.trip != null;
    }

    public static boolean together(Entity a, Entity b) {
        return a == b || !outside(a) && !outside(b);
    }

    public static void tick(ServerPlayer p) {
        var s = STATES.get(p.getUUID());
        if (s == null) return;
        if (!"jie".equals(PlayerDataProvider.get(p).getCharacterId())) {
            clear(p);
            return;
        }
        long now = p.level().getGameTime();
        s.recovery = Math.max(0, s.recovery - ActionTime.multiplier(p.getUUID(), now));
        if (s.trip != null) s.trip.tick(s, now);
    }

    public static void clear(ServerPlayer p) {
        var s = STATES.remove(p.getUUID());
        if (s == null) return;
        if (s.trip != null) s.trip.close();
        var data = PlayerDataProvider.get(p);
        data.setBuff("jie_crescent", 0);
        data.setBuff("jie_third", 0);
    }
}
