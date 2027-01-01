package com.myriad.game.ai;

import net.minecraft.server.level.ServerPlayer;

/**
 * Pluggable decision/control contract for one clientless AI seat.
 *
 * <p>Implementations must act strictly through {@link AiMotionController} and {@link AiActionGateway};
 * direct mutation of coordinates, hits, cooldowns, resources, or gold is forbidden.
 */
public interface AiSeatController {
    /** Default no-op controller for foundation verification prior to attaching full tactical brains. */
    AiSeatController IDLE = new AiSeatController() {
        @Override
        public void tick(ServerPlayer player, MatchSeat seat, AiMotionController motion,
                AiActionGateway actions, long gameTime) {
        }

        @Override
        public boolean isLegitimatelyWaiting(ServerPlayer player, long gameTime) {
            return true;
        }
    };

    default void onSpawn(ServerPlayer player, MatchSeat seat) {}

    void tick(ServerPlayer player, MatchSeat seat, AiMotionController motion, AiActionGateway actions, long gameTime);

    /** Fountain preparation or respawn. No combat observations, movement or active skills. */
    default void tickProgressionOnly(ServerPlayer player, MatchSeat seat, AiActionGateway actions, long gameTime) {}

    /** Called immediately on hero death to drop target, path, and pending inputs for this life. */
    default void onDeath(ServerPlayer player, MatchSeat seat) {}

    /** Called during silent fault recovery (within the 10-15s window) to re-arm clean decision state. */
    default void onRecover(ServerPlayer player, MatchSeat seat) {}

    /** Called on match end or abort so the controller releases all references and stops acting. */
    default void onCleanup(ServerPlayer player, MatchSeat seat) {}

    /**
     * Distinguishes intentional waiting (e.g. holding position, bush ambush, idle stub) from abnormal stalls.
     */
    default boolean isLegitimatelyWaiting(ServerPlayer player, long gameTime) {
        return false;
    }

    /** Returns true when the controller detects an unrecoverable internal stall awaiting recovery. */
    default boolean isFaulted() {
        return false;
    }
}
