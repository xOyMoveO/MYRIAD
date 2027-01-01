package com.myriad.mixin.common;

import com.myriad.game.GameManager;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.Duels;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class MatchMoveMixin {
    @Shadow public ServerPlayer player;

    /** Vanilla spectator teleport resolves arbitrary UUIDs. Duel cameras use the checked seat action. */
    @Inject(method = "handleTeleportToEntityPacket", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"), cancellable = true)
    private void myriad$denySpectatorTeleport(ServerboundTeleportToEntityPacket packet, CallbackInfo ci) {
        if (Duels.spectator(player.getUUID())) ci.cancel();
    }

    /** Vanilla already validated packet values and switched to the server thread here. */
    @Inject(method = "handlePlayerPositionChange", at = @At("HEAD"), cancellable = true)
    private void myriad$guardPosition(double x, double y, double z, float yaw, float pitch,
                                     boolean grounded, boolean collision, CallbackInfo ci) {
        if (com.myriad.game.ai.MatchControl.driving(player)
                || com.myriad.game.ai.MatchControl.recovering() && GameManager.get().isParticipant(player.getUUID())) {
            ci.cancel(); return;
        }
        boolean bound = DuelArena.bound(player);
        boolean restricted = GameManager.restrictsCombat(player);
        if (!bound && !restricted) return;
        Vec3 target = new Vec3(x, y, z);
        if (bound && !DuelArena.inside(target) || restricted && GameManager.get().rejectsMovement(player, target)) {
            if (target.distanceToSqr(player.position()) > 1e-6) {
                player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
            }
            ci.cancel();
        }
    }

    @Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V",
            at = @At("HEAD"), cancellable = true)
    private void myriad$guardTeleport(PositionMoveRotation change, Set<Relative> relative, CallbackInfo ci) {
        boolean bound = DuelArena.bound(player);
        boolean restricted = GameManager.restrictsCombat(player);
        if (!bound && !restricted) return;
        Vec3 target = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player), change, relative).position();
        if (bound && !DuelArena.allowed(target)
                || restricted && GameManager.get().rejectsTeleport(player, player.level(), target)) ci.cancel();
    }
}
