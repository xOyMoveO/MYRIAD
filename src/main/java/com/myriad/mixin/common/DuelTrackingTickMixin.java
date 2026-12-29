package com.myriad.mixin.common;

import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.Duels;
import com.myriad.game.lane.VisionSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Entering brush, becoming invisible and regaining sight can all happen in one chunk section. */
@Mixin(ChunkMap.class)
abstract class DuelTrackingTickMixin {
    @Shadow @Final private Int2ObjectMap<?> entityMap;
    @Shadow @Final private ServerLevel level;

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void myriad$refreshDuelObservers(CallbackInfo ci) {
        if (!Duels.active() || level != DuelArena.level(level.getServer())) return;
        for (var viewer : level.players()) {
            if (!Duels.spectator(viewer.getUUID())) continue;
            for (var player : Duels.players()) {
                if (entityMap.get(player.getId()) instanceof VisionSystem.DuelTracker tracker)
                    tracker.myriad$refresh(viewer);
                for (var actor : TwinState.actors(player))
                    if (entityMap.get(actor.getId()) instanceof VisionSystem.DuelTracker tracker)
                        tracker.myriad$refresh(viewer);
            }
        }
    }
}
