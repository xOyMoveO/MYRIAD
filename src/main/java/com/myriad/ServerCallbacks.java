package com.myriad;

import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.yike.YikeStance;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.command.MyriadCommands;
import com.myriad.game.duel.DuelClock;
import com.myriad.game.duel.DuelCombat;
import com.myriad.game.duel.Duels;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.lobby.LobbySafety;
import com.myriad.game.signal.TeamSignals;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.RetiredRuneCleanup;
import com.myriad.combat.DeathEventSystem;
import com.myriad.combat.PlayerInteractions;
import com.myriad.player.PlayerLifecycleSystem;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.*;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.event.player.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;

/** Explicit server hooks. Movement modifiers run before native Player.tick; post work observes the connection's restored accepted position. */
public final class ServerCallbacks {
    private ServerCallbacks() { }
    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(com.myriad.game.intro.Trial::starting);
        ServerLifecycleEvents.SERVER_STOPPED.register(com.myriad.game.intro.Trial::stopped);
        ServerLifecycleEvents.SERVER_STARTING.register(PlayerLifecycleSystem::onServerStarting);
        ServerLifecycleEvents.SERVER_STARTED.register(PlayerLifecycleSystem::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(PlayerLifecycleSystem::onServerStopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(PlayerLifecycleSystem::onServerStopped);
        // Bracket the default phases, including later registrations such as QueueLobby.tick.
        var timing = Identifier.fromNamespaceAndPath(Myriad.MODID, "ai_work_time");
        ServerTickEvents.START_SERVER_TICK.addPhaseOrdering(timing, Event.DEFAULT_PHASE);
        ServerTickEvents.START_SERVER_TICK.register(timing, AiMatchRuntime::startServerWork);
        ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, timing);
        ServerTickEvents.END_SERVER_TICK.register(timing, AiMatchRuntime::finishServerWork);
        ServerTickEvents.START_SERVER_TICK.register(DuelClock::startTick);
        ServerTickEvents.START_SERVER_TICK.register(com.myriad.character.skills.keheng.KehengTimeFields::clock);
        ServerTickEvents.END_SERVER_TICK.register(PlayerLifecycleSystem::onServerTick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.character.skills.yinzhe.GuState::residualTick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.character.skills.huzuo.TwinState::finishTick);
        ServerTickEvents.END_SERVER_TICK.register(Duels::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(DuelCombat::stopped);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.game.lobby.LobbySafety::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.game.signal.TeamSignals::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.combat.effect.ControlStatusSystem::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.combat.effect.DeathRecaps::tick);
        ServerTickEvents.END_SERVER_TICK.register(com.myriad.combat.CombatImpactFeedback::flush);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            com.myriad.game.signal.TeamSignals.clear();
            com.myriad.combat.effect.ControlStatusSystem.clearAll();
            com.myriad.combat.effect.DeathRecaps.clearAll();
        });
        ServerPlayerEvents.LEAVE.register(player -> {
            com.myriad.combat.effect.ControlStatusSystem.forget(player.getUUID());
            com.myriad.combat.effect.DeathRecaps.forget(player.getUUID());
        });
        ServerPlayerEvents.JOIN.register(PlayerLifecycleSystem::onPlayerLoggedIn);
        ServerPlayerEvents.LEAVE.register(player -> {
            boolean preserve = Duels.participant(player.getUUID());
            PlayerLifecycleSystem.onPlayerLoggedOut(player);
            if (!preserve) SkillChargeSystem.logout(player);
        });
        ServerEntityEvents.ENTITY_LOAD.register(DuelCombat::track);
        ServerEntityEvents.ENTITY_LOAD.register(com.myriad.game.realm.SkyGravity::launch);
        ServerEntityEvents.ENTITY_LOAD.register(com.myriad.game.ai.MatchControl::trackLaunch);
        ServerPlayerEvents.COPY_FROM.register((original,player,alive) -> PlayerLifecycleSystem.onPlayerClone(original,player));
        ServerEntityEvents.ALLOW_LOAD.register(com.myriad.game.ModEntityTracker::allowLoad);
        ServerEntityEvents.ENTITY_LOAD.register(com.myriad.player.RetiredRuneCleanup::onJoin);
        // Disallow an unconsented impact before vanilla applies hurt feedback, fire or immunity frames.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((target, source, amount) -> {
            if (DuelCombat.frozen(target)) return false;
            if (target instanceof net.minecraft.server.level.ServerPlayer sp
                    && com.myriad.character.skills.jie.JieState.outside(sp)
                    && source.is(net.minecraft.world.damagesource.DamageTypes.IN_WALL)) {
                return false;
            }
            if (GameManager.restrictsCombat(target) || GameManager.restrictsCombat(source.getEntity())) return false;
            if (!com.myriad.game.lobby.LobbySafety.allowDamage(target, source)) return false;
            if (!com.myriad.game.ModState.isEnabled()) return true;
            if (source.getEntity() instanceof net.minecraft.server.level.ServerPlayer attacker) {
                if (target instanceof net.minecraft.server.level.ServerPlayer victim
                        && com.myriad.game.ModState.isActiveFor(attacker) != com.myriad.game.ModState.isActiveFor(victim)) {
                    return false;
                }
                if (!com.myriad.game.ModState.isActiveFor(attacker)) return true;
                return com.myriad.game.training.TrainingGround.mayInteract(attacker, target);
            }
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity,source,amount) -> !DeathEventSystem.onLivingDeath(entity,source));
        CommandRegistrationCallback.EVENT.register((dispatcher,context,selection) -> com.myriad.command.MyriadCommands.register(dispatcher));
        AttackEntityCallback.EVENT.register((player,level,hand,target,hit) -> GameManager.restrictsCombat(player) || PlayerInteractions.onPlayerAttack(player,target)?InteractionResult.FAIL:InteractionResult.PASS);
        UseEntityCallback.EVENT.register((player,level,hand,target,hit) -> GameManager.restrictsCombat(player) || !com.myriad.character.skills.jie.JieState.together(player,target) || PlayerInteractions.onEntityInteract(player,target)?InteractionResult.FAIL:InteractionResult.PASS);
        UseItemCallback.EVENT.register((player,level,hand) -> { if (GameManager.restrictsCombat(player) || com.myriad.character.skills.jie.JieState.outside(player)) return InteractionResult.FAIL; PlayerInteractions.onRightClickItem(player,player.getItemInHand(hand),hand);return InteractionResult.PASS; });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> com.myriad.game.lobby.LobbySafety.allowBlockBreak(level, player));
        UseBlockCallback.EVENT.register((player,level,hand,hit) -> {
            if (GameManager.restrictsCombat(player) || com.myriad.character.skills.jie.JieState.outside(player)) return InteractionResult.FAIL;
            var lobbyResult = com.myriad.game.lobby.LobbySafety.allowBlockUse(player, level, hand);
            return lobbyResult != InteractionResult.PASS ? lobbyResult : (PlayerInteractions.onRightClickBlock(player,player.getItemInHand(hand),hand)?InteractionResult.FAIL:InteractionResult.PASS);
        });
    }
    public static void beforePlayer(net.minecraft.server.level.ServerPlayer player) {
        com.myriad.character.skills.keheng.KehengTimeFields.movement(player);
        com.myriad.character.ability.SkillChargeSystem.beforeMove(player);
        com.myriad.character.skills.yike.YikeStance.beforeMove(player);
    }
}
