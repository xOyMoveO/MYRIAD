package com.myriad.character.skills.hanze;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.combat.SkillTargets;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Core Brittle Freeze & Shatter engine for Hanze (Issue #155):
 * - Direct hits and P-A basics apply Frost (1-3 stacks, 120t / 6s refresh per target).
 * - 3 stacks clear Frost and trigger Brittle Freeze (24t / 1.2s root + 50t / 2.5s Brittle).
 * - 100t / 5s root immunity window converts repeat 3-stack roots to 20t 40% slow while still granting Brittle.
 * - Heavy strikes shatter Brittle (preserving remaining root) for AoE splash + 1 Frost stack and P-A/P-B triggers.
 */
public final class FrostShatter {
    public static final int MAX_STACKS = 3;
    public static final int STACK_WINDOW_TICKS = 120;
    public static final int FREEZE_ROOT_TICKS = 24;
    public static final int BRITTLE_TICKS = 50;
    public static final int IMMUNITY_TICKS = 100;
    public static final int IMMUNITY_SLOW_TICKS = 20;
    public static final float IMMUNITY_SLOW_RATE = 0.40f;

    public static final double SHATTER_SPLASH_RADIUS = 4.5;
    public static final float SHATTER_SPLASH_RATIO = 0.60f;
    public static final float UA_OVERLAP_SCALE = 0.45f;

    public static final float SHATTER_BASE = 32f;
    public static final float SHATTER_PER_LEVEL = 3f;
    public static final float SHATTER_SPELL_SCALE = 0.28f;

    private static final DustParticleOptions FROST_ICE = new DustParticleOptions(0xA6EEFF, 1.15f);
    private static final DustParticleOptions FROST_DEEP = new DustParticleOptions(0x52B8FF, 1.0f);

    private static final class Entry {
        int stacks;
        long stackExpiresAt;
        long brittleUntil;
        long rootUntil;
        String rootKey;
        long rootImmunityUntil;
        Level level;
        LivingEntity entity;
    }

    private static final Map<UUID, Map<UUID, Entry>> TARGETS = new HashMap<>();
    // Training deaths can restore full HP synchronously without a spectator phase.
    // Track actual lifecycle resets only while this hit or explosion is on the server stack.
    private static final ThreadLocal<Set<UUID>> BLAST_RESETS = new ThreadLocal<>();

    private FrostShatter() {}

    static void resolveBlast(Runnable resolve) {
        if (BLAST_RESETS.get() != null) {
            resolve.run();
            return;
        }
        BLAST_RESETS.set(new HashSet<>());
        try {
            resolve.run();
        } finally {
            BLAST_RESETS.remove();
        }
    }

    static boolean currentTarget(Cast c, LivingEntity target) {
        if (target == null || target.isRemoved() || target.isSpectator() || !SkillTargets.enemy(c.player, target)) return false;
        Set<UUID> resets = BLAST_RESETS.get();
        return resets == null || !resets.contains(target.getUUID());
    }

    /** Shields can absorb the entire hit without preventing Frost. A life reset always ends the hit. */
    static void damageThen(Cast c, LivingEntity target, float amount, Kind kind, boolean direct, Runnable followUp) {
        Runnable hit = () -> {
            c.damage(target, amount, kind, direct);
            if (currentTarget(c, target)) followUp.run();
        };
        if (target instanceof ServerPlayer hero && TrainingMode.isEnabled(hero)) resolveBlast(hit);
        else hit.run();
    }

    public static boolean isHanze(ServerPlayer player) {
        return player != null && "hanze".equals(PlayerDataProvider.get(player).getCharacterId());
    }

    public static boolean hasLearned(ServerPlayer player, String skillId) {
        if (!isHanze(player)) return false;
        PlayerData data = PlayerDataProvider.get(player);
        var selected = FirstGroupSkills.selected("hanze", 0, data.getSkillLevels());
        return selected != null && skillId.equals(selected.getId()) && data.skillLevel(skillId) > 0;
    }

    public static float baseShatterDamage(Cast c) {
        int lv = Math.max(1, c.data.getLevel());
        return SHATTER_BASE + SHATTER_PER_LEVEL * (lv - 1) + SHATTER_SPELL_SCALE * c.totalSpellPower;
    }

    public static float paBonusDamage(Cast c) {
        if (!hasLearned(c.player, "g2_hanze_pa")) return 0f;
        AbilitySkill pa = FirstGroupSkills.byId("g2_hanze_pa");
        if (pa == null) return 0f;
        return FrostStacksSkill.shatterBonus(AbilityRuntime.context(c.player, pa));
    }

    public static int stacks(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null) return 0;
        Map<UUID, Entry> map = TARGETS.get(owner.getUUID());
        if (map == null) return 0;
        Entry entry = map.get(target.getUUID());
        if (entry == null) return 0;
        long now = DuelClock.now(owner);
        if (now >= entry.stackExpiresAt) {
            entry.stacks = 0;
            entry.stackExpiresAt = 0;
            return 0;
        }
        return entry.stacks;
    }

    public static boolean isBrittle(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null) return false;
        Map<UUID, Entry> map = TARGETS.get(owner.getUUID());
        if (map == null) return false;
        Entry entry = map.get(target.getUUID());
        return entry != null && DuelClock.now(owner) < entry.brittleUntil;
    }

    public static boolean hasFrostOrBrittle(ServerPlayer owner, LivingEntity target) {
        return stacks(owner, target) > 0 || isBrittle(owner, target);
    }

    public static boolean inRootImmunity(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null) return false;
        Map<UUID, Entry> map = TARGETS.get(owner.getUUID());
        if (map == null) return false;
        Entry entry = map.get(target.getUUID());
        return entry != null && DuelClock.now(owner) < entry.rootImmunityUntil;
    }

    private static Entry entry(ServerPlayer owner, LivingEntity target) {
        Entry e = TARGETS.computeIfAbsent(owner.getUUID(), ignored -> new HashMap<>())
                .computeIfAbsent(target.getUUID(), ignored -> new Entry());
        e.level = target.level();
        e.entity = target;
        return e;
    }

    /** Adds Frost stacks (up to 3 -> triggers Brittle Freeze). Returns true if 3-stack Freeze triggered. */
    public static boolean addStacks(Cast c, LivingEntity target, int amount) {
        if (c == null || c.player == null || !isHanze(c.player) || target == null || amount <= 0
                || !currentTarget(c, target)) {
            return false;
        }
        long now = c.now();
        Entry entry = entry(c.player, target);
        if (now >= entry.stackExpiresAt) {
            entry.stacks = 0;
        }
        entry.stacks += amount;
        entry.stackExpiresAt = now + STACK_WINDOW_TICKS;

        if (entry.stacks < MAX_STACKS) {
            AbilityVisuals.following(c, AbilityVfxGeometry.BURST, target, 0.39,
                    IceVfxGeometry.ANGLE_STACK_BASE + entry.stacks, Math.min(3, STACK_WINDOW_TICKS));
            playFrostStackSound(c.player, target.position(), entry.stacks);
            if (target.level() instanceof ServerLevel sl) {
                sl.sendParticles(FROST_DEEP, target.getX(), target.getY() + 0.9, target.getZ(),
                        4 + entry.stacks * 2, 0.25, 0.3, 0.25, 0.02);
            }
            return false;
        }

        entry.stacks = 0;
        entry.stackExpiresAt = 0;
        entry.brittleUntil = now + BRITTLE_TICKS;
        if (now < entry.rootImmunityUntil) {
            c.slow(target, IMMUNITY_SLOW_RATE, IMMUNITY_SLOW_TICKS);
        } else {
            entry.rootImmunityUntil = now + IMMUNITY_TICKS;
            applyFreezeRoot(c, target, entry);
        }
        showBrittle(c, target, false, rootRemainingTicks(target, entry, now));
        playFreezeSound(c.player, target.position(), false);
        onFreezeTriggered(c, target);
        return true;
    }

    /** Directly applies Brittle Freeze (1.2s root + 2.5s Brittle), used by E-A and U-B. */
    public static void directBrittleFreeze(Cast c, LivingEntity target) {
        if (c == null || c.player == null || !isHanze(c.player) || target == null
                || !currentTarget(c, target)) {
            return;
        }
        long now = c.now();
        Entry entry = entry(c.player, target);
        entry.stacks = 0;
        entry.stackExpiresAt = 0;
        entry.brittleUntil = now + BRITTLE_TICKS;
        entry.rootImmunityUntil = Math.max(entry.rootImmunityUntil, now + IMMUNITY_TICKS);
        applyFreezeRoot(c, target, entry);
        showBrittle(c, target, true, rootRemainingTicks(target, entry, now));
        playFreezeSound(c.player, target.position(), true);
        onFreezeTriggered(c, target);
    }

    public static boolean shatterBrittle(Cast c, LivingEntity target) {
        return shatterBrittle(c, target, null, true);
    }

    /**
     * Shatters an enemy's Brittle status without cleansing its root, dealing shatter magic burst
     * and splashing 60% damage + 1 Frost stack to enemies within 4.5 blocks.
     */
    public static boolean shatterBrittle(Cast c, LivingEntity target, Map<UUID, Integer> overlapCounts) {
        return shatterBrittle(c, target, overlapCounts, true);
    }

    public static boolean shatterBrittle(Cast c, LivingEntity target, Map<UUID, Integer> overlapCounts, boolean playSound) {
        if (c == null || c.player == null || !isHanze(c.player) || target == null || !isBrittle(c.player, target)) {
            return false;
        }
        Entry entry = entry(c.player, target);
        entry.brittleUntil = 0;

        Vec3 targetPos = target.position();
        Vec3 blastOrigin = target.getBoundingBox().getCenter();
        List<LivingEntity> others = splashTargets(c, target);

        float total = baseShatterDamage(c) + paBonusDamage(c);
        float primaryDmg = nextOverlapDamage(total, target.getUUID(), overlapCounts);
        c.damage(target, primaryDmg, Kind.MAGIC, false);

        float baseSplash = total * SHATTER_SPLASH_RATIO;
        for (LivingEntity other : others) {
            float splashDmg = nextOverlapDamage(baseSplash, other.getUUID(), overlapCounts);
            splash(c, blastOrigin, other, splashDmg);
        }
        showShatter(c, targetPos, blastOrigin, playSound);
        onShatterTriggered(c);
        return true;
    }

    static void shatterAbsoluteZero(Cast c, List<LivingEntity> targets) {
        shatterArea(c, targets, null);
    }

    /**
     * Lock statues and their splash contacts after the walls, before dealing any statue damage.
     * E-A keeps one splash per victim. R-A carries the walls' hit counts into every primary
     * and then every splash. Newly frozen victims remain Brittle until a later attack.
     */
    static boolean shatterArea(Cast c, List<LivingEntity> targets, Map<UUID, Integer> overlapCounts) {
        boolean expanse = overlapCounts != null;
        List<LivingEntity> primaries = targets.stream().filter(t -> currentTarget(c, t) && isBrittle(c.player, t))
                .sorted(Comparator.comparing(LivingEntity::getUUID)).toList();
        if (primaries.isEmpty()) return false;
        Map<LivingEntity, List<Vec3>> splashes = new LinkedHashMap<>();
        for (LivingEntity target : primaries) {
            entry(c.player, target).brittleUntil = 0;
            Vec3 center = target.getBoundingBox().getCenter();
            for (LivingEntity other : splashTargets(c, target)) {
                var origins = splashes.computeIfAbsent(other, ignored -> new ArrayList<>(1));
                if (expanse || origins.isEmpty()) origins.add(center);
            }
        }
        float total = baseShatterDamage(c) + paBonusDamage(c);
        Vec3 soundPos = primaries.getFirst().position();
        for (LivingEntity target : primaries) {
            if (!currentTarget(c, target)) continue;
            Vec3 targetPos = target.position();
            Vec3 center = target.getBoundingBox().getCenter();
            c.damage(target, nextOverlapDamage(total, target.getUUID(), overlapCounts), Kind.MAGIC, false);
            showShatter(c, targetPos, center, false);
        }
        for (var hit : splashes.entrySet()) {
            LivingEntity victim = hit.getKey();
            for (Vec3 origin : hit.getValue()) {
                float damage = nextOverlapDamage(total * SHATTER_SPLASH_RATIO, victim.getUUID(), overlapCounts);
                splash(c, origin, victim, damage);
            }
        }
        if (!expanse) playShatterSound(c.player, soundPos);
        onShatterTriggered(c);
        return true;
    }

    private static List<LivingEntity> splashTargets(Cast c, LivingEntity target) {
        Vec3 targetPos = target.position();
        Vec3 center = target.getBoundingBox().getCenter();
        ServerLevel level = c.player.level();
        return level.getEntitiesOfClass(LivingEntity.class,
                new AABB(targetPos, targetPos).inflate(SHATTER_SPLASH_RADIUS, 2.5, SHATTER_SPLASH_RADIUS),
                t -> t != target && SkillTargets.enemy(c.player, t)
                        && t.position().distanceToSqr(targetPos) <= SHATTER_SPLASH_RADIUS * SHATTER_SPLASH_RADIUS
                        && hasBlockLos(level, c.player, center, t.getBoundingBox().getCenter()));
    }

    private static void splash(Cast c, Vec3 from, LivingEntity target, float damage) {
        if (!currentTarget(c, target)) return;
        AbilityVisuals.beam(c, from, target.getBoundingBox().getCenter(), 0.10);
        damageThen(c, target, damage, Kind.MAGIC, false, () -> addStacks(c, target, 1));
    }

    private static void showShatter(Cast c, Vec3 targetPos, Vec3 center, boolean playSound) {
        AbilityVisuals.pillar(c, targetPos, 2.4);
        AbilityVisuals.burst(c, targetPos, SHATTER_SPLASH_RADIUS);
        c.player.level().sendParticles(ParticleTypes.SNOWFLAKE, center.x, center.y, center.z,
                16, 0.45, 0.45, 0.45, 0.08);
        if (playSound) playShatterSound(c.player, targetPos);
    }

    /** Consumes Brittle for custom shatter effects (e.g., E-B amplified primary) while preserving root & firing passive hooks. */
    public static boolean consumeBrittleForCustomShatter(Cast c, LivingEntity target) {
        if (c == null || c.player == null || !isHanze(c.player) || target == null || !isBrittle(c.player, target)) {
            return false;
        }
        entry(c.player, target).brittleUntil = 0;
        AbilityVisuals.pillar(c, target.position(), 2.5);
        playShatterSound(c.player, target.position());
        onShatterTriggered(c);
        return true;
    }

    public static float nextOverlapDamage(float baseAmount, UUID targetId, Map<UUID, Integer> overlapCounts) {
        if (overlapCounts == null) return baseAmount;
        int prev = overlapCounts.getOrDefault(targetId, 0);
        overlapCounts.put(targetId, prev + 1);
        return prev == 0 ? baseAmount : baseAmount * UA_OVERLAP_SCALE;
    }

    public static boolean hasBlockLos(ServerLevel level, ServerPlayer caster, Vec3 from, Vec3 to) {
        if (from.distanceToSqr(to) < 1e-6) return true;
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster))
                .getType() == HitResult.Type.MISS;
    }

    public static void onFreezeTriggered(Cast c, LivingEntity target) {
        if (c == null || c.player == null || target == null) return;
        if (c.hero(target) && hasLearned(c.player, "g2_hanze_pb")) {
            RimeSkinSkill.tryGrantShield(c.player);
        }
    }

    public static void onShatterTriggered(Cast c) {
        if (c == null || c.player == null || !isHanze(c.player)) return;
        if (hasLearned(c.player, "g2_hanze_pa")) {
            // All skills and barriers of this caster share the same real-tick refund.
            var refundState = AbilityRuntime.context(c.player, FirstGroupSkills.node("hanze", 0)).memory("shatterRefund");
            if (refundState.cooldown > c.now()) return;
            refundState.cooldown = c.now() + FrostStacksSkill.REFUND_INTERVAL_TICKS;
            int refund = FrostStacksSkill.CD_REFUND_TICKS;
            reduceCooldown(c.data, "g2_hanze_n1", refund);
            reduceCooldown(c.data, "g2_hanze_n2", refund);
            PlayerDataProvider.syncToClient(c.player);
        }
        if (hasLearned(c.player, "g2_hanze_pb")) {
            RimeSkinSkill.tryGrantShield(c.player);
        }
    }

    private static void reduceCooldown(PlayerData data, String skillId, int ticks) {
        int cur = data.getCooldown(skillId);
        if (cur > 0) {
            data.setCooldown(skillId, Math.max(0, cur - ticks));
        }
    }

    private static void applyFreezeRoot(Cast c, LivingEntity target, Entry entry) {
        entry.rootUntil = c.now() + FREEZE_ROOT_TICKS;
        entry.rootKey = c.rootFrom(target, FREEZE_ROOT_TICKS, "hanze/" + c.player.getUUID());
    }

    private static int rootRemainingTicks(LivingEntity target, Entry entry, long now) {
        if (target instanceof ServerPlayer hero) {
            return entry.rootKey == null ? 0 : PlayerDataProvider.get(hero).getDirectBuff(entry.rootKey);
        }
        return (int) Math.max(0, entry.rootUntil - now);
    }

    private static void showBrittle(Cast c, LivingEntity target, boolean direct, int rootTicks) {
        AbilityVisuals.pillar(c, target.position(), direct ? 1.85 : 1.65);
        AbilityVisuals.following(c, AbilityVfxGeometry.BURST, target, 0.56,
                direct ? IceVfxGeometry.ANGLE_FREEZE_DIRECT : IceVfxGeometry.ANGLE_FREEZE_SNAP_STACK, 7);
        AbilityVisuals.following(c, AbilityVfxGeometry.BURST, target, 0.48,
                IceVfxGeometry.ANGLE_BRITTLE_CRACK, Math.min(3, BRITTLE_TICKS));
        if (rootTicks > 0) {
            AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, target, 0.48,
                    IceVfxGeometry.ANGLE_ROOT_SHACKLE, Math.min(3, rootTicks));
        }
        if (target.level() instanceof ServerLevel sl) {
            sl.sendParticles(FROST_ICE, target.getX(), target.getY() + 1.0, target.getZ(),
                    14, 0.35, 0.55, 0.35, 0.03);
        }
    }

    private static void playFrostStackSound(ServerPlayer player, Vec3 at, int stacks) {
        player.level().playSound(null, at.x, at.y, at.z, SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS, 0.42f, 1.42f + Math.max(0, stacks - 1) * 0.18f);
    }

    private static void playFreezeSound(ServerPlayer player, Vec3 at, boolean direct) {
        player.level().playSound(null, at.x, at.y, at.z,
                ModSounds.HANZE_PASSIVE_PROC.get(), SoundSource.PLAYERS, direct ? 0.90f : 0.85f, direct ? 1.02f : 1.22f);
        if (direct) {
            player.level().playSound(null, at.x, at.y, at.z,
                    SoundEvents.PLAYER_HURT_FREEZE, SoundSource.PLAYERS, 0.55f, 1.25f);
        }
    }

    private static void playShatterSound(ServerPlayer player, Vec3 at) {
        player.level().playSound(null, at.x, at.y, at.z,
                SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.90f, 0.76f);
        player.level().playSound(null, at.x, at.y, at.z,
                ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get(), SoundSource.PLAYERS, 0.60f, 0.76f);
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null) return;
        if (!isHanze(owner) || !AbilityRuntime.valid(owner)) {
            // This runs on every hero tick, including healthy non-Hanze targets.
            TARGETS.remove(owner.getUUID());
            return;
        }
        Map<UUID, Entry> map = TARGETS.get(owner.getUUID());
        if (map == null || map.isEmpty()) return;

        long now = DuelClock.now(owner);
        Cast visualCast = null;
        if (now % 2 == 0) {
            var refSkill = FirstGroupSkills.node("hanze", 0);
            if (refSkill != null) visualCast = AbilityRuntime.context(owner, refSkill);
        }

        Iterator<Map.Entry<UUID, Entry>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (e.entity == null || !e.entity.isAlive() || e.entity.isRemoved() || e.level != owner.level()) {
                it.remove();
                continue;
            }
            if (now >= e.stackExpiresAt) {
                e.stacks = 0;
                e.stackExpiresAt = 0;
            }
            int rootTicks = rootRemainingTicks(e.entity, e, now);
            if (e.stacks <= 0 && now >= e.brittleUntil && now >= e.rootImmunityUntil && rootTicks <= 0) {
                it.remove();
                continue;
            }
            if (visualCast != null) {
                if (now < e.brittleUntil) {
                    AbilityVisuals.following(visualCast, AbilityVfxGeometry.BURST, e.entity, 0.48,
                            IceVfxGeometry.ANGLE_BRITTLE_CRACK, (int) Math.clamp(e.brittleUntil - now, 1, 3));
                }
                if (rootTicks > 0) {
                    AbilityVisuals.following(visualCast, AbilityVfxGeometry.SEAL, e.entity, 0.48,
                            IceVfxGeometry.ANGLE_ROOT_SHACKLE, Math.clamp(rootTicks, 1, 3));
                }
                if (e.stacks > 0) {
                    AbilityVisuals.following(visualCast, AbilityVfxGeometry.BURST, e.entity, 0.36,
                            IceVfxGeometry.ANGLE_STACK_BASE + e.stacks, (int) Math.clamp(e.stackExpiresAt - now, 1, 3));
                }
            }
        }
        if (map.isEmpty()) {
            TARGETS.remove(owner.getUUID());
        }
    }

    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        for (var targets : TARGETS.values()) {
            var mark = targets.get(player.getUUID());
            if (mark != null && mark.entity == previous) mark.entity = player;
        }
    }

    public static void clear(ServerPlayer owner) {
        if (owner != null) {
            UUID id = owner.getUUID();
            TARGETS.remove(id);
            for (var map : TARGETS.values()) map.remove(id);
            Set<UUID> resets = BLAST_RESETS.get();
            if (resets != null) resets.add(id);
        }
    }

    public static void clearAll() {
        TARGETS.clear();
    }
}
