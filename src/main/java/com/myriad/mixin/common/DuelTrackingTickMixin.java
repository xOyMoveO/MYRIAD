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
import org.spongepowered.asm.mixin.Unique;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import com.myriad.game.realm.worlds.RealmTrial;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Entering brush, becoming invisible and regaining sight can all happen in one chunk section. */
@Mixin(ChunkMap.class)
abstract class DuelTrackingTickMixin {
    @Shadow @Final private Int2ObjectMap<?> entityMap;
    @Shadow @Final private ServerLevel level;

    // Changing layers need not change a chunk section. Re-evaluate only the player bodies
    // on this trial's arena, and update vanilla tracking only where permission changed.
    @Unique private LongOpenHashSet myriad$blocked;
    @Unique private LongOpenHashSet myriad$next;

    @Unique
    private void myriad$checkBody(RealmTrial trial, ServerPlayer viewer, Entity body) {
        if (body==viewer) return;
        long pair=((long)viewer.getId()<<32) | Integer.toUnsignedLong(body.getId());
        boolean blocked=trial!=null && !trial.allowsBody(viewer,body);
        if (blocked) myriad$next.add(pair);
        if (blocked!=myriad$blocked.contains(pair)
                && entityMap.get(body.getId()) instanceof VisionSystem.DuelTracker tracker)
            tracker.myriad$refresh(viewer);
    }

    @Unique
    private void myriad$refreshLayers(RealmTrial trial) {
        if (trial==null || trial.site().level()!=level) {
            if (myriad$blocked==null || myriad$blocked.isEmpty()) return;
            trial=null;
        }
        if (myriad$blocked==null) {
            myriad$blocked=new LongOpenHashSet();
            myriad$next=new LongOpenHashSet();
        }
        myriad$next.clear();
        for (var actor : level.players()) {
            var companions=TwinState.actors(actor);
            for (var viewer : level.players()) {
                if (viewer==actor || viewer instanceof com.myriad.game.ai.AiHeroPlayer) continue;
                myriad$checkBody(trial,viewer,actor);
                for (var body:companions) myriad$checkBody(trial,viewer,body);
            }
        }
        var last=myriad$blocked;
        myriad$blocked=myriad$next;
        myriad$next=last;
    }

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void myriad$refreshDuelObservers(CallbackInfo ci) {
        myriad$refreshLayers(com.myriad.game.GameManager.realmTrial());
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
