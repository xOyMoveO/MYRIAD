package com.myriad.character.skills.qingluo;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.CombatTelemetry;
import com.myriad.combat.SkillTargets;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.player.EntityState;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.*;

/**
 * 丹心·青萝 U-B「悬壶借命」逆天续命引擎：
 * 4 秒免死锁 1 HP -> 3 秒透支态（+25% 移速、+20% 攻速）-> 参与击杀/助攻或奶回 >=25% 最大生命生还并额外回 11.25% 血（施术者自身只获得该数值的 45%），
 * 否则 3 秒到期结算倒下并归属原致死敌方英雄。
 */
public final class BorrowedLife {
    public static final int WARD_TICKS = 80;              // 4s
    public static final int OVERDRAFT_TICKS = 60;         // 3s
    public static final double OVERDRAFT_MS_BONUS = 0.25; // +25% 移速
    public static final double OVERDRAFT_AS_BONUS = 0.20; // +20% 攻速
    public static final float SURVIVE_HP_RATIO = 0.25f;   // 奶回 >=25% 最大生命生还
    public static final float SURVIVE_BONUS_HEAL = 0.1125f; // 生还额外回复 11.25% 最大生命
    private static final int ASSIST_WINDOW_TICKS = 200;   // 10s 助攻窗口

    private static final Identifier MS_ID = Identifier.fromNamespaceAndPath("myriad", "g2_qingluo_ub_overdraft_ms");
    private static final Identifier AS_ID = Identifier.fromNamespaceAndPath("myriad", "g2_qingluo_ub_overdraft_as");

    public enum Phase { WARDED, OVERDRAFT }

    public enum SurviveReason { NONE, KILL, ASSIST, HEAL }

    public record OverdraftDeath(UUID targetId, UUID killerId, long tick) {}

    private static final class Entry {
        final UUID targetId;
        final UUID casterId;
        final ServerLevel level;
        ServerPlayer target;
        ServerPlayer caster;
        Phase phase = Phase.WARDED;
        long expiresAt;
        int ringInstance;
        boolean dewUsed;
        UUID originalKillerId;
        ServerPlayer originalKiller;

        Entry(ServerPlayer target, ServerPlayer caster, ServerLevel level, long expiresAt) {
            this.targetId = target.getUUID();
            this.casterId = caster.getUUID();
            this.level = level;
            this.target = target;
            this.caster = caster;
            this.expiresAt = expiresAt;
        }
    }

    private static final Map<UUID, Entry> ENTRIES = new HashMap<>();
    /** victimId -> (attackerId -> lastDamagedTick) 用于在单机/GameTest 无完整对局时可靠判定助攻 */
    private static final Map<UUID, Map<UUID, Long>> RECENT_DAMAGERS = new HashMap<>();
    private static final Map<UUID, OverdraftDeath> LAST_OVERDRAFT_DEATHS = new HashMap<>();
    private static final Map<UUID, SurviveReason> LAST_SURVIVE_REASONS = new HashMap<>();

    private BorrowedLife() {}

    public static void reconnect(ServerPlayer oldPlayer, ServerPlayer player) {
        for (var entry : ENTRIES.values()) {
            if (entry.target == oldPlayer) entry.target = player;
            if (entry.caster == oldPlayer) entry.caster = player;
            if (entry.originalKiller == oldPlayer) entry.originalKiller = player;
        }
    }

    public static void apply(ServerPlayer caster, ServerPlayer target) {
        if (caster == null || target == null || !target.isAlive()) return;
        ServerLevel level = target.level();
        long now = DuelClock.now(target);
        LAST_SURVIVE_REASONS.remove(target.getUUID());
        LAST_OVERDRAFT_DEATHS.remove(target.getUUID());
        Entry prev = ENTRIES.get(target.getUUID());
        if (prev != null) cleanupEntry(target, prev);
        else removeModifiers(target);
        Entry e = new Entry(target, caster, level, now + WARD_TICKS);
        ENTRIES.put(target.getUUID(), e);
        syncBoth(e, WARD_TICKS, 0, 0);
        Cast cast = ubCast(e, caster);
        if (cast != null) {
            e.ringInstance = cast.newVisualInstance();
            HerbVisuals.followingRing(cast, target, 0.85, HerbVfxGeometry.ANGLE_WARD_RING, 10, e.ringInstance);
        }
        level.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.7f, 0.95f);
        level.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.35f, 1.45f);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, target.getX(), target.getY() + 1.0, target.getZ(),
                12, 0.4, 0.5, 0.4, 0.08);
    }

    public static boolean isWarded(ServerPlayer target) {
        Entry e = ENTRIES.get(target.getUUID());
        return e != null && e.phase == Phase.WARDED && e.level == target.level()
                && DuelClock.now(target) < e.expiresAt;
    }

    /** One follow-up direct heal by the ward's owner, during the original debt only. */
    static boolean claimDew(ServerPlayer caster, ServerPlayer target) {
        if (!isOverdraft(target)) return false;
        Entry e = ENTRIES.get(target.getUUID());
        if (e.dewUsed || !e.casterId.equals(caster.getUUID())) return false;
        e.dewUsed = true;
        return true;
    }

    public static boolean isOverdraft(ServerPlayer target) {
        Entry e = ENTRIES.get(target.getUUID());
        return e != null && e.phase == Phase.OVERDRAFT && e.level == target.level()
                && DuelClock.now(target) < e.expiresAt;
    }

    public static int overdraftProgress(ServerPlayer target) {
        if (target == null || !isOverdraft(target)) return 0;
        return computeProgress(target);
    }

    public static SurviveReason lastSurviveReason(UUID targetId) {
        return LAST_SURVIVE_REASONS.getOrDefault(targetId, SurviveReason.NONE);
    }

    public static OverdraftDeath lastOverdraftDeath(UUID targetId) {
        return LAST_OVERDRAFT_DEATHS.get(targetId);
    }

    /** 记录英雄间伤害以便准确识别透支期助攻。 */
    public static void onHeroDamaged(ServerPlayer victim, Entity attacker) {
        if (victim == null || !(attacker instanceof ServerPlayer hero) || hero == victim) return;
        RECENT_DAMAGERS.computeIfAbsent(victim.getUUID(), id -> new HashMap<>())
                .put(hero.getUUID(), DuelClock.now(victim));
    }

    /**
     * 在 PlayerDataProvider.onLivingDeath 中调用（非虚空致死）：
     * 若处于免死庇护期 -> 锁 1 HP 进入 3s 透支态并返回 true 取消死亡；
     * 若处于透支期 -> 同样锁 1 HP 返回 true，直到 3s 结束统一结算生死。
     */
    public static boolean interceptLethal(ServerPlayer target, DamageSource source, Entity creditedKiller) {
        if (target == null) return false;
        Entry e = ENTRIES.get(target.getUUID());
        if (e == null || e.level != target.level()) return false;
        long now = DuelClock.now(target);
        if (now >= e.expiresAt) return false;

        target.setHealth(1.0F);
        target.clearFire();
        target.fallDistance = 0;
        target.damageCooldownTime = 10;

        if (e.phase == Phase.WARDED) {
            e.phase = Phase.OVERDRAFT;
            e.expiresAt = now + OVERDRAFT_TICKS;
            Entity killer = creditedKiller != null ? creditedKiller : source.getEntity();
            if (killer instanceof ServerPlayer kp && kp != target) {
                e.originalKillerId = kp.getUUID();
                e.originalKiller = kp;
            }
            applyOverdraftModifiers(target);
            int progress = computeProgress(target);
            syncBoth(e, 0, OVERDRAFT_TICKS, progress);
            Cast cast = ubCast(e, target);
            if (cast != null) {
                HerbVisuals.followingRing(cast, target, 0.9, HerbVfxGeometry.ANGLE_OVERDRAFT_RING, 8, e.ringInstance);
            }
            e.level.playSound(null, target.getX(), target.getY(), target.getZ(),
                    SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.9f, 1.15f);
            e.level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, target.getX(), target.getY() + 1.0, target.getZ(),
                    24, 0.5, 0.7, 0.5, 0.12);
        }
        return true;
    }

    /** 任意敌方英雄死亡时，检查处于透支态的友军是否参与击杀或助攻。 */
    public static void onHeroKilled(ServerPlayer killer, ServerPlayer victim) {
        if (victim == null) return;
        ServerLevel level = victim.level();
        long now = DuelClock.now(victim);
        Map<UUID, Long> damagers = RECENT_DAMAGERS.remove(victim.getUUID());
        for (Entry e : new ArrayList<>(ENTRIES.values())) {
            if (e.phase != Phase.OVERDRAFT || e.level != level || now >= e.expiresAt) continue;
            ServerPlayer target = resolvePlayer(level, e.targetId, e.target);
            if (target == null || !target.isAlive() || target.level() != level) continue;
            // The death callback runs after HP reached zero. Keep hostility and world checks.
            if (!SkillTargets.hostile(target, victim)) continue;
            boolean participated = (killer != null && killer.getUUID().equals(e.targetId));
            if (!participated && damagers != null) {
                Long lastHit = damagers.get(e.targetId);
                if (lastHit != null && now - lastHit <= ASSIST_WINDOW_TICKS) {
                    participated = true;
                }
            }
            if (participated) {
                SurviveReason reason = (killer != null && killer.getUUID().equals(e.targetId))
                        ? SurviveReason.KILL : SurviveReason.ASSIST;
                survive(target, e, reason);
            }
        }
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        Entry e = ENTRIES.get(player.getUUID());
        if (e == null) return;
        ServerLevel level = player.level();
        long now = DuelClock.now(player);
        if (e.level != level || !player.isAlive() || player.isRemoved() || player.isSpectator()) {
            cleanupEntry(player, e);
            return;
        }
        if (e.phase == Phase.WARDED) {
            if (now >= e.expiresAt) {
                // 4s 自然过期未触发致死：静默清理，不播生还/复活音效或爆发
                cleanupEntry(player, e);
            } else {
                int remaining = (int) (e.expiresAt - now);
                syncBoth(e, remaining, 0, 0);
                if (now % 6 == 0) {
                    Cast cast = ubCast(e, player);
                    if (cast != null) {
                        HerbVisuals.followingRing(cast, player, 0.85, HerbVfxGeometry.ANGLE_WARD_RING, 9, e.ringInstance);
                    }
                }
                if (now % 8 == 0) {
                    level.sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1.0, player.getZ(),
                            2, 0.35, 0.4, 0.35, 0.01);
                }
            }
            return;
        }
        // OVERDRAFT 阶段
        if (player.getHealth() >= player.getMaxHealth() * SURVIVE_HP_RATIO) {
            survive(player, e, SurviveReason.HEAL);
            return;
        }
        if (now >= e.expiresAt) {
            settleOverdraftDeath(player, e, now);
            return;
        }
        int remaining = (int) (e.expiresAt - now);
        syncBoth(e, 0, remaining, computeProgress(player));
        if (now % 4 == 0) {
            Cast cast = ubCast(e, player);
            if (cast != null) {
                HerbVisuals.followingRing(cast, player, 0.9, HerbVfxGeometry.ANGLE_OVERDRAFT_RING, 7, e.ringInstance);
            }
            level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, player.getX(), player.getY() + 1.0, player.getZ(),
                    4, 0.4, 0.5, 0.4, 0.02);
        }
    }

    private static void survive(ServerPlayer target, Entry e, SurviveReason reason) {
        LAST_SURVIVE_REASONS.put(target.getUUID(), reason);
        cleanupEntry(target, e);
        float bonus = target.getMaxHealth() * SURVIVE_BONUS_HEAL
                * (e.targetId.equals(e.casterId) ? QingluoRework.SELF_SUPPORT_RATIO : 1f);
        float before = target.getHealth();
        CombatTelemetry.heal(target, Math.min(bonus, Math.max(0f, target.getMaxHealth() - before)), "qingluo_borrowed_life");
        float gained = Math.max(0f, target.getHealth() - before);
        if (gained > 0f) {
            Packets.sendToPlayer(target, new NetworkSetup.HealFloatPayload(Math.max(1, Math.round(gained))));
        }
        Cast cast = ubCast(e, target);
        if (cast != null) {
            AbilityVisuals.following(cast, AbilityVfxGeometry.BURST, target, 1.65, HerbVfxGeometry.ANGLE_SURVIVE_BURST, 16);
        }
        target.level().playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.85f, 1.35f);
        target.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, target.getX(), target.getY() + 1.0, target.getZ(),
                20, 0.5, 0.6, 0.5, 0.06);
    }

    private static void settleOverdraftDeath(ServerPlayer target, Entry e, long now) {
        UUID killerId = e.originalKillerId;
        cleanupEntry(target, e);
        LAST_OVERDRAFT_DEATHS.put(target.getUUID(), new OverdraftDeath(target.getUUID(), killerId, now));
        ServerLevel level = target.level();
        level.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.65f, 0.85f);
        level.playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.SOUL_ESCAPE, SoundSource.PLAYERS, 0.5f, 0.95f);
        ServerPlayer killer = resolvePlayer(level, killerId, e.originalKiller);
        if (killer != null) {
            EntityState.data(target).putString("myriad_last_hero", killer.getUUID().toString());
            EntityState.data(target).putLong("myriad_last_hero_at", now);
        }
        DamageSource src = killer != null
                ? target.damageSources().playerAttack(killer)
                : target.damageSources().magic();
        target.setHealth(0.0F);
        boolean cancelled = com.myriad.combat.DeathEventSystem.onLivingDeath(target, src);
        if (!cancelled) {
            target.die(src);
        }
    }

    private static int computeProgress(ServerPlayer target) {
        float threshold = target.getMaxHealth() * SURVIVE_HP_RATIO;
        if (target.getHealth() >= threshold) return 100;
        return Math.clamp((int) (100.0 * target.getHealth() / threshold), 0, 99);
    }

    private static Cast ubCast(Entry e, ServerPlayer fallback) {
        AbilitySkill ub = FirstGroupSkills.byId("g2_qingluo_ub");
        if (ub == null) return null;
        ServerPlayer owner = resolvePlayer(e.level, e.casterId, e.caster);
        if (owner == null) owner = fallback;
        return owner != null ? AbilityRuntime.context(owner, ub) : null;
    }

    private static void syncBoth(Entry e, int wardTicks, int overdraftTicks, int progress) {
        ServerPlayer target = resolvePlayer(e.level, e.targetId, e.target);
        ServerPlayer caster = resolvePlayer(e.level, e.casterId, e.caster);
        syncHud(target, wardTicks, overdraftTicks, progress);
        if (caster != target) syncHud(caster, wardTicks, overdraftTicks, progress);
    }

    private static void syncHud(ServerPlayer player, int wardTicks, int overdraftTicks, int progress) {
        if (player == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff("g2_qingluo_ub_ward", wardTicks);
        data.setBuff("g2_qingluo_ub_overdraft", overdraftTicks);
        data.setBuff("g2_qingluo_ub_progress", progress);
    }

    private static void cleanupEntry(ServerPlayer target, Entry e) {
        ENTRIES.remove(e.targetId, e);
        if (target != null) removeModifiers(target);
        if (e.ringInstance != 0) {
            AbilityVisuals.finishInstance(e.caster, FirstGroupSkills.byId("g2_qingluo_ub"), e.ringInstance);
        }
        syncBoth(e, 0, 0, 0);
    }

    private static void applyOverdraftModifiers(ServerPlayer target) {
        var ms = target.getAttribute(Attributes.MOVEMENT_SPEED);
        if (ms != null) {
            ms.removeModifier(MS_ID);
            ms.addTransientModifier(new AttributeModifier(MS_ID, OVERDRAFT_MS_BONUS,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        var as = target.getAttribute(ModAttributes.ATTACK_SPEED);
        if (as != null) {
            as.removeModifier(AS_ID);
            as.addTransientModifier(new AttributeModifier(AS_ID, OVERDRAFT_AS_BONUS,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    private static void removeModifiers(ServerPlayer target) {
        var ms = target.getAttribute(Attributes.MOVEMENT_SPEED);
        if (ms != null) ms.removeModifier(MS_ID);
        var as = target.getAttribute(ModAttributes.ATTACK_SPEED);
        if (as != null) as.removeModifier(AS_ID);
    }

    private static ServerPlayer resolvePlayer(ServerLevel level, UUID id, ServerPlayer cached) {
        if (cached != null && !cached.isRemoved() && cached.level() == level) return cached;
        if (id == null || level == null) return null;
        if (level.getEntity(id) instanceof ServerPlayer sp) return sp;
        return com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), id);
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        UUID id = player.getUUID();
        for (Entry e : new ArrayList<>(ENTRIES.values())) {
            if (e.targetId.equals(id)) cleanupEntry(player, e);
            else if (e.casterId.equals(id)) cleanupEntry(resolvePlayer(e.level, e.targetId, e.target), e);
        }
        syncHud(player, 0, 0, 0);
        RECENT_DAMAGERS.remove(id);
    }

    public static void clearAll() {
        for (Entry e : new ArrayList<>(ENTRIES.values())) {
            cleanupEntry(resolvePlayer(e.level, e.targetId, e.target), e);
        }
        ENTRIES.clear();
        RECENT_DAMAGERS.clear();
        LAST_OVERDRAFT_DEATHS.clear();
        LAST_SURVIVE_REASONS.clear();
    }
}
