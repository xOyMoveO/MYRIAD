package com.myriad.mixin.common;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Isolates clientless AI heroes from PlayerList stats/advancements caches and disk IO, and delivers
 * unlisted PlayerInfo profiles to late-joining/reconnecting human players before entity tracking starts.
 */
@Mixin(PlayerList.class)
public abstract class PlayerListAiIsolationMixin {
    @Shadow @Final private MinecraftServer server;

    @Inject(method = "getPlayerStats", at = @At("HEAD"), cancellable = true)
    private void myriad$isolateAiStats(Player player, CallbackInfoReturnable<ServerStatsCounter> cir) {
        if (player instanceof AiHeroPlayer ai) {
            cir.setReturnValue(ai.ephemeralStats(this.server));
        }
    }

    @Inject(method = "getPlayerAdvancements", at = @At("HEAD"), cancellable = true)
    private void myriad$isolateAiAdvancements(ServerPlayer player, CallbackInfoReturnable<PlayerAdvancements> cir) {
        if (player instanceof AiHeroPlayer ai) {
            cir.setReturnValue(ai.ephemeralAdvancements(this.server, (PlayerList) (Object) this));
        }
    }

    @Inject(method = "placeNewPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;addNewPlayer(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void myriad$syncAiProfilesBeforeTracking(net.minecraft.network.Connection connection,
            ServerPlayer player, net.minecraft.server.network.CommonListenerCookie cookie, CallbackInfo ci) {
        com.myriad.game.ai.MatchControl.beforeLogin(player);
        AiMatchRuntime.syncProfilesToViewer(player);
    }
}
