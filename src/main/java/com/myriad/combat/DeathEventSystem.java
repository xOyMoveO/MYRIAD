package com.myriad.combat;

import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.LobbySafety;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.BattleSnapshots;
import com.myriad.player.EntityState;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModAttributes;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 集中编排死亡去重、击杀归因、奖励结算、虚空死亡与复活触发。
 */
public final class DeathEventSystem {
    /** 同一死亡流程可能被嵌套伤害重复触发；短窗口内只结算一次 K/D、赏金和播报。 */
    private static final Map<UUID, Long> LAST_PLAYER_DEATH_EVENT = new HashMap<>();

    private DeathEventSystem() { }

    public static void clearAll() {
        LAST_PLAYER_DEATH_EVENT.clear();
    }

    public static void beginHeroLife(UUID player) {
        LAST_PLAYER_DEATH_EVENT.remove(player);
    }

    public static boolean onMatchVoid(ServerPlayer player) {
        GameManager manager = GameManager.get();
        if (manager == null || !manager.isMatchHero(player) || player.isSpectator() || !player.isAlive()) return false;
        onLivingDeath(player, player.damageSources().fellOutOfWorld(), true);
        player.connection.resetPosition();
        return true;
    }

    public static boolean onLivingDeath(LivingEntity subject, DamageSource source) {
        return onLivingDeath(subject, source, false);
    }

    private static boolean onLivingDeath(LivingEntity subject, DamageSource source, boolean matchVoid) {
        boolean cancelled = false;
        KnockbackBuffer.clear(subject.getUUID());
        ModShieldSystem.clearFor(subject.getUUID());
        if (!ModState.isEnabled()) {
            return cancelled;
        }
        if (subject.level().isClientSide()) {
            return cancelled;
        }
        if (LobbySafety.cancelDeath(subject)) {
            return true;
        }
        if (subject instanceof ServerPlayer player) {
            if (!ModState.isActiveFor(player)) return false;
            if (HeroRespawnSystem.isWaiting(player)) {
                HeroRespawnSystem.protectWaitingPlayer(player);
                return true;
            }
            Entity cause=source.getEntity();
            if (cause==null && source.is(DamageTypes.FALL)) {
                var sky=GameManager.skyBattle();
                if (sky!=null) cause=sky.fallSource(player);
            }
            if (!matchVoid && BorrowedLife.interceptLethal(
                    player, source, creditedKiller(player, cause))) {
                return true;
            }
            if (!matchVoid && com.myriad.character.skills.huzuo.Solo.intercept(player, creditedKiller(player,cause))) return true;
            com.myriad.character.skills.keheng.KehengVisuals.transition(player,false);
            com.myriad.character.skills.keheng.KehengTimeFields.death(player);
            if (com.myriad.game.duel.Duels.participant(player.getUUID())) {
                com.myriad.game.duel.DuelCombat.died(player, source.getEntity());
                return true;
            }
            long deathTick = player.level().getGameTime();
            Long previousDeath = LAST_PLAYER_DEATH_EVENT.put(player.getUUID(), deathTick);
            if (previousDeath != null && deathTick - previousDeath <= 10L) {
                cancelled = true;
                return cancelled;
            }
            Entity deathKiller = creditedKiller(player, cause);
            if (deathKiller instanceof ServerPlayer killerPlayer && killerPlayer != player) {
                AbilityRuntime.onHeroKilled(killerPlayer, player);
            }
            AbilityRuntime.clearAfterDeath(player);
            com.myriad.game.ai.AiMatchRuntime.onHeroDeath(player);

            TacticalSupplySystem.clearRegeneration(player);
            ModShieldSystem.clearFor(player);
            GameManager manager = GameManager.get();
            if (com.myriad.game.intro.Trial.fighter(player)) {
                DeathRecaps.died(player, source);
                PlayerHealthSystem.fill(player);
                player.damageCooldownTime = 20;
                com.myriad.game.intro.Trial.defeated(player,deathKiller);
                return true;
            }
            if (TrainingMode.isEnabled(player)) {
                cancelled = true;
                if (TrainingGround.isTraining(player)) TrainingGround.teleportToSpawn(player, player.level());
                player.setCamera(player);
                player.setDeltaMovement(Vec3.ZERO);
                player.fallDistance = 0;
                player.clearFire();
                player.damageCooldownTime = 20;
                PlayerHealthSystem.fill(player);
                PlayerDataProvider.get(player).setMana((float) player.getAttributeValue(ModAttributes.MAX_MANA));
                BattleSnapshots.syncPlayerHud(player, true);
                return cancelled;
            }

            Entity credited = creditedKiller(player, cause);
            if (matchVoid && manager != null) {
                DeathRecaps.diedInVoid(player, source, manager.recordVoidDeath(player));
            } else {
                DeathRecaps.died(player, source);
                if (manager != null) manager.recordHeroDeath(player, credited);
            }
            if (credited instanceof ServerPlayer killer) {
                PlayerData killerData = PlayerDataProvider.get(killer);
                PlayerData victimData = PlayerDataProvider.get(player);
                if (killer != player && killer.isAlive() && !killer.isSpectator()
                        && CharacterType.byId(killerData.getCharacterId()) == CharacterType.FENJUE
                        && !FirstGroupSkills.active(killerData.getCharacterId())
                        && killerData.getFaction() != null && killerData.getFaction() != victimData.getFaction()) {
                    CombatTelemetry.heal(killer,
                            Math.max(0, killer.getMaxHealth() - killer.getHealth()) * .30F, "kill");
                }
            }
            var tag = EntityState.data(player);
            tag.putInt("myriad_deaths_without_kill",
                    Math.min(20, tag.getIntOr("myriad_deaths_without_kill", 0) + 1));
            tag.remove("myriad_last_hero");
            tag.remove("myriad_last_hero_at");
            if (TrainingGround.canFight(player)) {
                cancelled = true;
                HeroRespawnSystem.begin(player, matchVoid);
            }
            DeathRecaps.publish(player);
            return cancelled;
        }
        // 野怪死亡：先发放击杀奖励（依赖存活标记），再清理标记 + 安排重生
        if (MonsterManager.isMonster(subject)) {
            ServerPlayer killer = source.getEntity() instanceof ServerPlayer player ? player : null;
            if (killer != null) MonsterManager.onKill(killer, subject);
            MonsterManager.onDeath(subject, killer);
        }
        if (LaneSystem.isManaged(subject)) {
            LaneSystem.onDeath(subject, source.getEntity(), source.is(DamageTypes.GENERIC_KILL));
            return cancelled;
        }

        // 焚诀被动【焚天战意】：每击杀一名敌方玩家，回复自身 30% 已损失生命值
        if (source.getEntity() instanceof ServerPlayer killer
                && subject instanceof ServerPlayer victim
                && ModState.isActiveFor(killer) && ModState.isActiveFor(victim)
                && CharacterType.byId(PlayerDataProvider.get(killer).getCharacterId()) == CharacterType.FENJUE
                && !FirstGroupSkills.active(PlayerDataProvider.get(killer).getCharacterId())) {
            GameManager mgr = GameManager.get();
            boolean enemy = mgr == null || mgr.factionOf(killer) != mgr.factionOf(victim);
            if (enemy && killer.isAlive()) {
                float lost = killer.getMaxHealth() - killer.getHealth();
                if (lost > 0) {
                    CombatTelemetry.heal(killer, lost * 0.30f, "kill");
                    killer.level().sendParticles(ParticleTypes.FLAME,
                            killer.getX(), killer.getY() + 1.0, killer.getZ(),
                            24, 0.4, 0.4, 0.4, 0.06);
                }
            }
        }

        return cancelled;
    }

    /** Credit a tower/minion last hit to the last enemy hero that dealt real damage within ten seconds. */
    private static Entity creditedKiller(ServerPlayer victim, Entity source) {
        if (!(source instanceof LaneMinionEntity) && !(source instanceof DefenseTowerEntity)) return source;
        var tag = EntityState.data(victim);
        long age = victim.level().getGameTime() - tag.getLongOr("myriad_last_hero_at", -1000);
        if (age < 0 || age > 200) return source;
        try {
            var p = com.myriad.game.ai.AiMatchRuntime.resolveHero(victim.level().getServer(),
                    UUID.fromString(tag.getStringOr("myriad_last_hero", "")));
            var m = GameManager.get();
            return p != null && p.level() == victim.level() && m != null && m.factionOf(p) != null
                    && m.factionOf(p) != m.factionOf(victim) ? p : source;
        } catch (IllegalArgumentException ignored) {
            return source;
        }
    }
}
