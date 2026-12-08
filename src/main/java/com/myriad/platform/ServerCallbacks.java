package com.myriad.platform;

import com.myriad.combat.DeathEventSystem;
import com.myriad.combat.PlayerInteractions;
import com.myriad.player.PlayerLifecycleSystem;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.event.player.*;
import net.minecraft.world.InteractionResult;

/** Explicit server hooks. Movement modifiers run before native Player.tick; post work observes the connection's restored accepted position. */
public final class ServerCallbacks {
    private ServerCallbacks() { }
    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(PlayerLifecycleSystem::onServerStarting);
        ServerLifecycleEvents.SERVER_STARTED.register(PlayerLifecycleSystem::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(PlayerLifecycleSystem::onServerStopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(PlayerLifecycleSystem::onServerStopped);
        ServerTickEvents.START_SERVER_TICK.register(com.myriad.character.skills.keheng.KehengTimeFields::clock);
        ServerTickEvents.END_SERVER_TICK.register(PlayerLifecycleSystem::onServerTick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.game.LobbySafety::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.game.TeamSignals::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.combat.ControlStatusSystem::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.combat.DeathRecaps::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            com.myriad.game.TeamSignals.clear();
            com.myriad.combat.ControlStatusSystem.clearAll();
            com.myriad.combat.DeathRecaps.clearAll();
        });
        ServerPlayerEvents.LEAVE.register(player -> {
            com.myriad.combat.ControlStatusSystem.forget(player.getUUID());
            com.myriad.combat.DeathRecaps.forget(player.getUUID());
        });
        ServerPlayerEvents.JOIN.register(PlayerLifecycleSystem::onPlayerLoggedIn);
        ServerPlayerEvents.LEAVE.register(player -> { PlayerLifecycleSystem.onPlayerLoggedOut(player);com.myriad.character.ability.SkillChargeSystem.logout(player); });
        ServerPlayerEvents.COPY_FROM.register((original,player,alive) -> PlayerLifecycleSystem.onPlayerClone(original,player));
        ServerEntityEvents.ALLOW_LOAD.register(com.myriad.game.ModEntityTracker::allowLoad);
        ServerEntityEvents.ENTITY_LOAD.register(com.myriad.player.RetiredRuneCleanup::onJoin);
        // Disallow an unconsented impact before vanilla applies hurt feedback, fire or immunity frames.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((target, source, amount) ->
                com.myriad.game.LobbySafety.allowDamage(target, source)
                        && (!com.myriad.game.ModState.isEnabled()
                        || !(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer attacker)
                        || com.myriad.game.TrainingGround.mayInteract(attacker, target)));
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity,source,amount) -> !DeathEventSystem.onLivingDeath(entity,source));
        CommandRegistrationCallback.EVENT.register((dispatcher,context,selection) -> com.myriad.command.MyriadCommands.register(dispatcher));
        AttackEntityCallback.EVENT.register((player,level,hand,target,hit) -> PlayerInteractions.onPlayerAttack(player,target)?InteractionResult.FAIL:InteractionResult.PASS);
        UseEntityCallback.EVENT.register((player,level,hand,target,hit) -> PlayerInteractions.onEntityInteract(player,target)?InteractionResult.FAIL:InteractionResult.PASS);
        UseItemCallback.EVENT.register((player,level,hand) -> { PlayerInteractions.onRightClickItem(player,player.getItemInHand(hand));return InteractionResult.PASS; });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> com.myriad.game.LobbySafety.allowBlockBreak(level, player));
        UseBlockCallback.EVENT.register((player,level,hand,hit) -> {
            var lobbyResult = com.myriad.game.LobbySafety.allowBlockUse(player, level, hand);
            return lobbyResult != InteractionResult.PASS ? lobbyResult : (PlayerInteractions.onRightClickBlock(player,player.getItemInHand(hand))?InteractionResult.FAIL:InteractionResult.PASS);
        });
    }
    public static void beforePlayer(net.minecraft.server.level.ServerPlayer player) {
        com.myriad.character.skills.keheng.KehengTimeFields.movement(player);
        com.myriad.character.ability.SkillChargeSystem.beforeMove(player);
        com.myriad.character.skills.yike.YikeStance.beforeMove(player);
    }
}
