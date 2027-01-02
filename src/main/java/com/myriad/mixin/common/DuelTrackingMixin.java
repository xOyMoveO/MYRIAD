package com.myriad.mixin.common;

import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.game.duel.Duels;
import com.myriad.game.lane.VisionSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Never send a hidden body to a spectator, including on the very first tracking update. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
abstract class DuelTrackingMixin implements VisionSystem.DuelTracker {
    @Shadow @Final private Entity entity;
    @Shadow public abstract void removePlayer(ServerPlayer viewer);
    @Shadow public abstract void updatePlayer(ServerPlayer viewer);

    @Override public void myriad$refresh(ServerPlayer viewer) {
        updatePlayer(viewer);
    }

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void myriad$duelVisibility(ServerPlayer viewer, CallbackInfo ci) {
        var trial=com.myriad.game.GameManager.realmTrial();
        if (trial!=null && !trial.allowsBody(viewer,entity)) {
            removePlayer(viewer);
            ci.cancel();
            return;
        }
        if (!Duels.active() || entity == viewer || Duels.participant(viewer.getUUID())) return;
        var owner = TwinState.owner(entity);
        if (owner == null || !Duels.participant(owner.getUUID())) return;
        // Viewers are registered after transfer. While joining or leaving, fail closed.
        if (!Duels.spectator(viewer.getUUID()) || !VisionSystem.canSee(viewer, entity)) {
            removePlayer(viewer);
            ci.cancel();
        }
    }
}
