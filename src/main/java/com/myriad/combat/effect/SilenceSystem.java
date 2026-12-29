package com.myriad.combat.effect;

import com.myriad.game.duel.DuelClock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Target-scoped silence with real game-time expiry, independent of its originating skill. */
public final class SilenceSystem {
    private record Silence(UUID seat, long until) {}
    private static final Map<UUID, Silence> SILENCED_UNTIL = new HashMap<>();
    private SilenceSystem() {}
    public static void apply(LivingEntity target, int ticks) {
        if (ticks <= 0) return;
        long now = DuelClock.now(target);
        var owner = com.myriad.character.skills.huzuo.TwinState.owner(target);
        var source = owner == null ? target.getUUID() : owner.getUUID();
        long until = SILENCED_UNTIL.merge(target.getUUID(), new Silence(source, now + ticks),
                (old, next) -> old.until >= next.until ? old : next).until;
        if (target instanceof ServerPlayer player) {
            PlayerDataProvider.get(player).setBuff("zhongshengguizong", (int) (until - now));
            PlayerDataProvider.syncToClient(player);
        }
    }
    public static long remaining(LivingEntity player) {
        var silence = SILENCED_UNTIL.get(player.getUUID());
        return silence == null ? 0 : Math.max(0, silence.until - DuelClock.now(player));
    }
    public static boolean isSilenced(ServerPlayer player) {
        return remaining(player) > 0;
    }
    /** A targeted cleanse never clears the target's own fields, contracts or allied bonuses. */
    public static void cleanse(ServerPlayer player) {
        DeathRecaps.endControls(player, player.level().getGameTime(), 6);
        clearFor(player.getUUID());
        PlayerDataProvider.get(player).setBuff("zhongshengguizong", 0);
    }
    public static void exchange(ServerPlayer player,LivingEntity other) {
        Silence a=SILENCED_UNTIL.remove(player.getUUID()), b=SILENCED_UNTIL.remove(other.getUUID());
        if (a!=null) SILENCED_UNTIL.put(other.getUUID(),a);
        if (b!=null) SILENCED_UNTIL.put(player.getUUID(),b);
        PlayerDataProvider.get(player).setBuff("zhongshengguizong",(int)remaining(player));
    }
    public static void clearFor(UUID target) { SILENCED_UNTIL.remove(target); }
    public static void tick(long now) {
        SILENCED_UNTIL.values().removeIf(silence -> silence.until <= DuelClock.at(silence.seat, now));
    }
}
