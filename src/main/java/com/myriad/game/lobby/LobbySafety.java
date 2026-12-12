package com.myriad.game.lobby;

import com.myriad.combat.DamageContext;
import java.util.Set;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Safety zone protection, combat guardrails, and void-fall rescue for myriad:lobby. */
public final class LobbySafety {
    private LobbySafety() {}

    public static boolean isLobby(Level level) {
        return LobbyMap.isLobby(level);
    }

    public static boolean isLobby(Entity entity) {
        return entity != null && LobbyMap.isLobby(entity.level());
    }

    public static boolean isProtectedPlayer(ServerPlayer player) {
        return player != null && isLobby(player.level()) && !player.isCreative();
    }

    public static boolean allowDamage(LivingEntity target, DamageSource source) {
        if (target instanceof ServerPlayer player && isProtectedPlayer(player)) {
            return false;
        }
        if (source != null && source.getEntity() instanceof ServerPlayer attacker && isLobby(attacker.level())) {
            return false;
        }
        return true;
    }

    public static boolean cancelIncomingDamage(DamageContext event) {
        if (event == null || event.getEntity() == null) return false;
        LivingEntity target = event.getEntity();
        boolean protectedVictim = target instanceof ServerPlayer player && isProtectedPlayer(player);
        boolean lobbyAttacker = event.getSource().getEntity() instanceof ServerPlayer attacker && isLobby(attacker.level());
        if (!protectedVictim && !lobbyAttacker) return false;
        event.setAmount(0.0F);
        event.setCanceled(true);
        if (target.isOnFire()) target.clearFire();
        return true;
    }

    public static boolean cancelDeath(LivingEntity subject) {
        if (!(subject instanceof ServerPlayer player) || !isProtectedPlayer(player)) return false;
        player.setHealth(player.getMaxHealth());
        player.clearFire();
        player.resetFallDistance();
        return true;
    }

    public static boolean allowBlockBreak(Level level, Player player) {
        return !isLobby(level) || (player != null && player.isCreative());
    }

    public static InteractionResult allowBlockUse(Player player, Level level, InteractionHand hand) {
        if (!isLobby(level) || (player != null && player.isCreative())) {
            return InteractionResult.PASS;
        }
        if (player != null && player.getItemInHand(hand).is(Items.WRITTEN_BOOK)) {
            return InteractionResult.PASS;
        }
        return InteractionResult.FAIL;
    }

    public static boolean blockAttack(Player subject, Entity target) {
        if (!isLobby(subject)) return false;
        return !(target instanceof Interaction);
    }

    public static void tick(MinecraftServer server) {
        if (server == null) return;
        ServerLevel lobby = server.getLevel(LobbyMap.KEY);
        if (lobby == null || lobby.players().isEmpty()) return;
        for (ServerPlayer player : java.util.List.copyOf(lobby.players())) {
            tickPlayer(player);
        }
    }

    private static void tickPlayer(ServerPlayer player) {
        if (!isProtectedPlayer(player)) return;
        if (!player.isSpectator() && player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
            player.setGameMode(GameType.ADVENTURE);
        }
        var food = player.getFoodData();
        if (food.getFoodLevel() < 20) food.setFoodLevel(20);
        if (food.getSaturationLevel() < 20.0F) food.setSaturation(20.0F);
        if (player.isOnFire()) player.clearFire();
        if (!player.isSpectator() && player.getY() < LobbyMap.VOID_FALL_Y
                && player.level() instanceof ServerLevel lobby) {
            rescueFromVoid(player, lobby);
        }
    }

    private static void rescueFromVoid(ServerPlayer player, ServerLevel lobby) {
        player.setCamera(player);
        player.setDeltaMovement(Vec3.ZERO);
        player.syncVelocity = true;
        player.resetFallDistance();
        player.clearFire();
        player.teleportTo(lobby, LobbyMap.SPAWN_POS.x, LobbyMap.SPAWN_POS.y, LobbyMap.SPAWN_POS.z,
                Set.of(), LobbyMap.SPAWN_YAW, LobbyMap.SPAWN_PITCH, true);
        player.setYRot(LobbyMap.SPAWN_YAW);
        player.setXRot(LobbyMap.SPAWN_PITCH);
        player.setDeltaMovement(Vec3.ZERO);
        player.syncVelocity = true;
        player.resetFallDistance();
        lobby.sendParticles(ParticleTypes.END_ROD,
                LobbyMap.SPAWN_POS.x, LobbyMap.SPAWN_POS.y + 1.0, LobbyMap.SPAWN_POS.z,
                12, 0.35, 0.5, 0.35, 0.04);
        lobby.sendParticles(ParticleTypes.PORTAL,
                LobbyMap.SPAWN_POS.x, LobbyMap.SPAWN_POS.y + 0.9, LobbyMap.SPAWN_POS.z,
                10, 0.3, 0.4, 0.3, 0.05);
        lobby.playSound(null, LobbyMap.SPAWN_POS.x, LobbyMap.SPAWN_POS.y, LobbyMap.SPAWN_POS.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.4F, 1.2F);
    }
}
