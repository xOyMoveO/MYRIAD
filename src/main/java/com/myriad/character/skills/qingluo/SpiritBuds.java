package com.myriad.character.skills.qingluo;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * 丹心·青萝核心战场媒介：灵苞（Spirit Buds）与 E-A 温室、E-B 渡厄灵丝、U-A 万木春晖连爆引擎。
 */
public final class SpiritBuds {
    public static final int BASE_CAP = 3;
    public static final int GROVE_CAP = 5;
    public static final int LIFETIME_TICKS = 300;        // 15s
    public static final int NATURAL_GROW_TICKS = 100;    // 5s (+1.0/tick)
    public static final int PA_GROW_TICKS = 80;          // 4s (+1.25/tick)
    public static final int MIN_ALLY_PICKUP_AGE = 10;    // 0.5s 防刚种误吃
    public static final int ENEMY_STOMP_GRACE_TICKS = 20; // 1.0s 萌芽保护（防 W 命中禁锢目标原地瞬踩）
    public static final double ALLY_PICKUP_RADIUS = 1.8;
    public static final double ENEMY_STOMP_RADIUS = 1.5;
    public static final double BLOOM_RADIUS = 4.5;
    public static final float BLOOM_HEAL_BASE = 32f, BLOOM_HEAL_PER_LEVEL = 2f, BLOOM_HEAL_SCALE = .15f;
    public static final float BLOOM_DAMAGE_BASE = 45f, BLOOM_DAMAGE_PER_LEVEL = 3f, BLOOM_DAMAGE_SCALE = .30f;
    public static final double COMBAT_ABSORB_RADIUS = 6.0;
    public static final float COMBAT_GROWTH_PER_100_DMG = 25.0f;
    public static final float UNRIPE_HEAL_RATIO = 0.45f;
    public static final float UNRIPE_HASTE = 0.10f;
    public static final int UNRIPE_HASTE_TICKS = 30;     // 1.5s
    public static final float BLOOM_HASTE = 0.20f;
    public static final int BLOOM_HASTE_TICKS = 40;      // 2.0s
    public static final int BLOOM_ROOT_TICKS = 16;       // 0.8s
    public static final float PA_RESEED_THRESHOLD = 0.60f;
    public static final int PA_RESEED_COOLDOWN_TICKS = 160; // 8s
    public static final float THREAD_RELAY_RATIO = 0.60f;
    public static final float THREAD_RESCUE_THRESHOLD = 0.30f;
    public static final float THREAD_RESCUE_RATIO = 0.60f;
    public static final double THREAD_BREAK_RANGE = 15.0;
    public static final double GROVE_DETONATE_RANGE = 24.0;
    public static final int GROVE_RECAST_DELAY_TICKS = 30; // 1.5s
    public static final float GROVE_OVERLAP_DECAY = 0.50f;

    static boolean ripe(float growth) {
        return growth >= 100f - 1e-4f;
    }

    public static final class Bud {
        public final UUID id = UUID.randomUUID();
        public final UUID ownerId;
        public final ServerLevel level;
        public final Vec3 pos;
        public final long spawnedAt;
        public final long expiresAt;
        public float growth;
        boolean wasRipe;
        private int visual;
        private long renderedAt = Long.MIN_VALUE;
        private int renderedAngle;

        Bud(UUID ownerId, ServerLevel level, Vec3 pos, long now, float initialGrowth) {
            this.ownerId = ownerId;
            this.level = level;
            this.pos = pos;
            this.spawnedAt = now;
            this.expiresAt = now + LIFETIME_TICKS;
            this.growth = Math.clamp(initialGrowth, 0f, 100f);
            this.wasRipe = isRipe();
        }

        public boolean isRipe() {
            return ripe(growth);
        }
    }

    private static final class ArrayZone {
        final ServerLevel level;
        final Vec3 center;
        final double radius;
        final long expiresAt;

        ArrayZone(ServerLevel level, Vec3 center, double radius, long expiresAt) {
            this.level = level;
            this.center = center;
            this.radius = radius;
            this.expiresAt = expiresAt;
        }
    }

    private static final class ThreadLink {
        final ServerLevel level;
        final UUID allyId;
        final long expiresAt;
        boolean autoRescueUsed;

        ThreadLink(ServerLevel level, UUID allyId, long expiresAt) {
            this.level = level;
            this.allyId = allyId;
            this.expiresAt = expiresAt;
        }
    }

    private static final class GroveZone {
        final ServerLevel level;
        final Vec3 center;
        final long startedAt;
        final long expiresAt;
        boolean detonated;

        GroveZone(ServerLevel level, Vec3 center, long startedAt, long expiresAt) {
            this.level = level;
            this.center = center;
            this.startedAt = startedAt;
            this.expiresAt = expiresAt;
        }
    }

    private static final class OwnerState {
        ServerPlayer owner;
        final List<Bud> buds = new ArrayList<>();
        ArrayZone arrayZone;
        ThreadLink threadLink;
        GroveZone groveZone;
        long paReseedReadyAt;
    }

    private static final Map<UUID, OwnerState> STATES = new HashMap<>();

    private SpiritBuds() {}

    private static OwnerState state(ServerPlayer owner) {
        OwnerState st = STATES.computeIfAbsent(owner.getUUID(), id -> new OwnerState());
        st.owner = owner;
        return st;
    }

    public static float bloomBaseHeal(ServerPlayer owner) {
        PlayerData data = PlayerDataProvider.get(owner);
        int level = Math.max(1, data.getLevel());
        float spell = (float) Math.max(0.0, owner.getAttributeValue(ModAttributes.SPELL_POWER));
        return BLOOM_HEAL_BASE + BLOOM_HEAL_PER_LEVEL * (level - 1) + BLOOM_HEAL_SCALE * spell;
    }

    public static float bloomBaseDamage(ServerPlayer owner) {
        PlayerData data = PlayerDataProvider.get(owner);
        int level = Math.max(1, data.getLevel());
        float spell = (float) Math.max(0.0, owner.getAttributeValue(ModAttributes.SPELL_POWER));
        return BLOOM_DAMAGE_BASE + BLOOM_DAMAGE_PER_LEVEL * (level - 1) + BLOOM_DAMAGE_SCALE * spell;
    }

    public static int cap(ServerPlayer owner) {
        OwnerState st = STATES.get(owner.getUUID());
        if (st != null && st.groveZone != null && !st.groveZone.detonated
                && st.groveZone.level == owner.level() && DuelClock.now(owner) < st.groveZone.expiresAt) {
            return GROVE_CAP;
        }
        return BASE_CAP;
    }

    public static int count(ServerPlayer owner) {
        OwnerState st = STATES.get(owner.getUUID());
        return st == null ? 0 : st.buds.size();
    }

    public static int ripeCount(ServerPlayer owner) {
        OwnerState st = STATES.get(owner.getUUID());
        if (st == null) return 0;
        int ripe = 0;
        for (Bud bud : st.buds) {
            if (bud.isRipe()) ripe++;
        }
        return ripe;
    }

    public static List<Bud> snapshot(ServerPlayer owner) {
        OwnerState st = STATES.get(owner.getUUID());
        return st == null ? List.of() : List.copyOf(st.buds);
    }

    public static boolean isStompProtected(ServerPlayer owner, Bud bud) {
        if (owner == null || bud == null || owner.level() != bud.level) return false;
        OwnerState st = STATES.get(owner.getUUID());
        if (st == null) return false;
        long now = DuelClock.now(owner);
        return st.buds.contains(bud) && !bud.isRipe() && (now - bud.spawnedAt < ENEMY_STOMP_GRACE_TICKS
                || inArray(st, bud) || inGroveProtection(st, bud, now));
    }

    public static Bud spawn(ServerPlayer owner, Vec3 requested, float initialGrowth) {
        if (owner == null || !owner.isAlive()) return null;
        Vec3 pos = BudPlacement.nearby(owner, requested);
        if (pos == null) return null; // A blocked planting must not evict an existing bud.
        ServerLevel level = owner.level();
        long now = DuelClock.now(owner);
        OwnerState st = state(owner);
        int max = cap(owner);
        while (st.buds.size() >= max) {
            Bud evicted = st.buds.remove(0); // FIFO
            emitSilentDissipate(owner, evicted);
        }
        Bud bud = new Bud(owner.getUUID(), level, pos, now, initialGrowth);
        st.buds.add(bud);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.x, pos.y + 0.35, pos.z, 6, 0.25, 0.2, 0.25, 0.02);
        level.playSound(null, pos.x, pos.y, pos.z,
                SoundEvents.AZALEA_PLACE, SoundSource.PLAYERS, 0.5f, 1.15f);
        AbilitySkill budSkill = FirstGroupSkills.byId("g2_qingluo_n2");
        if (budSkill != null) {
            renderBud(AbilityRuntime.context(owner, budSkill), bud);
        }
        syncHud(owner, st, now);
        return bud;
    }

    public static void registerArray(ServerPlayer owner, Vec3 center, double radius, int durationTicks) {
        OwnerState st = state(owner);
        st.arrayZone = new ArrayZone(owner.level(), center, radius, DuelClock.now(owner) + durationTicks);
        Cast cast = AbilityRuntime.context(owner, FirstGroupSkills.byId("g2_qingluo_n2"));
        for (Bud bud : st.buds) if (bud.level == owner.level()) renderBud(cast, bud);
    }

    public static void registerThread(ServerPlayer owner, LivingEntity ally, int durationTicks) {
        OwnerState st = state(owner);
        st.threadLink = new ThreadLink(owner.level(), ally.getUUID(), DuelClock.now(owner) + durationTicks);
    }

    public static void clearThread(ServerPlayer owner) {
        OwnerState st = STATES.get(owner.getUUID());
        if (st != null) st.threadLink = null;
    }

    public static void registerGrove(ServerPlayer owner, Vec3 center, int durationTicks) {
        long now = DuelClock.now(owner);
        OwnerState st = state(owner);
        st.groveZone = new GroveZone(owner.level(), center, now, now + durationTicks);
        // 开启瞬间将 24 格内所有己方初生灵苞瞬间催熟为盛开灵苞，并立即发出催熟脉动与保护边视觉
        AbilitySkill budSkill = FirstGroupSkills.byId("g2_qingluo_n2");
        Cast budCast = budSkill != null ? AbilityRuntime.context(owner, budSkill) : null;
        double rangeSq = GROVE_DETONATE_RANGE * GROVE_DETONATE_RANGE;
        for (Bud bud : st.buds) {
            if (bud.level == owner.level() && bud.pos.distanceToSqr(center) <= rangeSq) {
                if (bud.isRipe()) continue;
                bud.growth = 100f;
                checkRipened(owner, bud);
                if (budCast != null) {
                    HerbVisuals.burst(budCast, bud.pos.add(0, 0.14, 0), 1.05, HerbVfxGeometry.ANGLE_BUD_GROWTH, 12);
                }
            }
        }
        syncHud(owner, st, now);
    }

    public static boolean canDetonateGrove(ServerPlayer owner) {
        OwnerState st = STATES.get(owner.getUUID());
        if (st == null || st.groveZone == null || st.groveZone.detonated) return false;
        long now = DuelClock.now(owner);
        return st.groveZone.level == owner.level()
                && now >= st.groveZone.startedAt + GROVE_RECAST_DELAY_TICKS
                && now <= st.groveZone.expiresAt;
    }

    /** U-A 二段主动引爆或结束自动触发：一口气引爆 24 格内全部己方灵苞（同目标后续株 50% 衰减）。 */
    public static int detonateGrove(Cast cast) {
        ServerPlayer owner = cast.player;
        OwnerState st = STATES.get(owner.getUUID());
        if (st == null || st.groveZone == null || st.groveZone.detonated) return 0;
        st.groveZone.detonated = true;
        Vec3 center = st.groveZone.center;
        double rangeSq = GROVE_DETONATE_RANGE * GROVE_DETONATE_RANGE;
        List<Bud> toDetonate = new ArrayList<>();
        for (Bud bud : new ArrayList<>(st.buds)) {
            if (bud.level == owner.level()
                    && (bud.pos.distanceToSqr(center) <= rangeSq || bud.pos.distanceToSqr(owner.position()) <= rangeSq)) {
                toDetonate.add(bud);
                st.buds.remove(bud);
                retireBud(owner, bud);
            }
        }
        Set<UUID> healedBefore = new HashSet<>();
        Set<UUID> damagedBefore = new HashSet<>();
        for (Bud bud : toDetonate) {
            bud.growth = 100f;
            bud.wasRipe = true;
            triggerBloom(cast, st, bud, healedBefore, damagedBefore, true);
        }
        // U-A 结束后若仍有 24 格外残留超过平时上限 3 株，按 FIFO 裁剪
        st.groveZone = null;
        while (st.buds.size() > BASE_CAP) {
            Bud trimmed = st.buds.remove(0);
            emitSilentDissipate(owner, trimmed);
        }
        // 立即刷新残留灵苞的保护边视觉（去掉已失效的 R-A 保护框）
        AbilitySkill budSkill = FirstGroupSkills.byId("g2_qingluo_n2");
        if (budSkill != null) {
            Cast budCast = AbilityRuntime.context(owner, budSkill);
            for (Bud remaining : st.buds) {
                renderBud(budCast, remaining);
            }
        }
        syncHud(owner, st, DuelClock.now(owner));
        return toDetonate.size();
    }

    /** 准星指向 14 格内己方灵苞（沿用原本的点苞规则，友军与地形不改变灵苞优先级）。 */
    public static Bud findAimedBud(ServerPlayer owner, double range) {
        OwnerState st = STATES.get(owner.getUUID());
        if (st == null || st.buds.isEmpty()) return null;
        Vec3 eye = owner.getEyePosition();
        Vec3 look = owner.getLookAngle().normalize();
        Bud best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Bud bud : st.buds) {
            if (bud.level != owner.level()) continue;
            Vec3 target = bud.pos.add(0, 0.55, 0);
            Vec3 to = target.subtract(eye);
            double dist = to.length();
            if (dist > range || dist < 1e-4) continue;
            double proj = to.dot(look);
            if (proj <= 0) continue;
            double perpSq = Math.max(0.0, to.lengthSqr() - proj * proj);
            if (perpSq > 1.35 * 1.35) continue;
            double score = perpSq + dist * 0.04;
            if (score < bestScore) {
                bestScore = score;
                best = bud;
            }
        }
        return best;
    }

    /** Q 远程点射催熟并原地绽放。 */
    public static boolean forceBloom(Cast cast, Bud bud) {
        OwnerState st = STATES.get(cast.player.getUUID());
        if (st == null || !st.buds.remove(bud)) return false;
        retireBud(cast.player, bud);
        bud.growth = 100f;
        bud.wasRipe = true;
        triggerBloom(cast, st, bud, null, null, true);
        syncHud(cast.player, st, cast.now());
        return true;
    }

    /** 为指定位置半径内的所有己方初生灵苞增加成长进度（如 Q 治疗 +50%、P-B 命中英雄 +20%）。 */
    public static int accelerateNear(ServerPlayer owner, Vec3 center, double radius, float delta) {
        OwnerState st = STATES.get(owner.getUUID());
        if (st == null || st.buds.isEmpty() || delta <= 0f) return 0;
        double rSq = radius * radius;
        int affected = 0;
        AbilitySkill budSkill = FirstGroupSkills.byId("g2_qingluo_n2");
        Cast budCast = budSkill != null ? AbilityRuntime.context(owner, budSkill) : null;
        for (Bud bud : st.buds) {
            if (bud.level == owner.level() && !bud.isRipe() && bud.pos.distanceToSqr(center) <= rSq) {
                bud.growth = Math.min(100f, bud.growth + delta);
                checkRipened(owner, bud);
                affected++;
                if (budCast != null) {
                    HerbVisuals.burst(budCast, bud.pos.add(0, 0.12, 0), 0.85, HerbVfxGeometry.ANGLE_BUD_GROWTH, 10);
                }
                owner.level().sendParticles(ParticleTypes.HAPPY_VILLAGER,
                        bud.pos.x, bud.pos.y + 0.5, bud.pos.z, 5, 0.25, 0.2, 0.25, 0.03);
            }
        }
        if (affected > 0) {
            syncHud(owner, st, DuelClock.now(owner));
        }
        return affected;
    }

    /** 6 格内敌方英雄造成或承受来自英雄的伤害时，灵苞吸收灵力加速成长（每 100 伤害 +25 进度）。 */
    public static void onCombatDamage(ServerPlayer victim, Entity attacker, float amount) {
        if (victim == null || !(attacker instanceof ServerPlayer heroAttacker) || amount <= 0f) return;
        ServerLevel level = victim.level();
        float delta = amount * (COMBAT_GROWTH_PER_100_DMG / 100f);
        double rSq = COMBAT_ABSORB_RADIUS * COMBAT_ABSORB_RADIUS;
        for (var entry : STATES.entrySet()) {
            OwnerState st = entry.getValue();
            if (st.buds.isEmpty()) continue;
            ServerPlayer owner = st.owner;
            if (owner == null || owner.level() != level || !owner.isAlive()) {
                owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), entry.getKey());
            }
            if (owner == null || owner.level() != level || !owner.isAlive()) continue;
            boolean involvesEnemyHero = SkillTargets.enemy(owner, victim) || SkillTargets.enemy(owner, heroAttacker);
            if (!involvesEnemyHero) continue;
            boolean changed = false;
            for (Bud bud : st.buds) {
                if (bud.level != level || bud.isRipe()) continue;
                boolean near = bud.pos.distanceToSqr(victim.position()) <= rSq
                        || bud.pos.distanceToSqr(heroAttacker.position()) <= rSq;
                if (near) {
                    bud.growth = Math.min(100f, bud.growth + delta);
                    checkRipened(owner, bud);
                    changed = true;
                }
            }
            if (changed) {
                syncHud(owner, st, DuelClock.now(owner));
            }
        }
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null || !owner.isAlive()) return;
        PlayerData data = PlayerDataProvider.get(owner);
        if (!"qingluo".equals(data.getCharacterId())) return;
        OwnerState st = STATES.get(owner.getUUID());
        long now = DuelClock.now(owner);
        if (st == null) {
            syncEmptyHud(data);
            data.setBuff("g2_qingluo_q_aim", computeQAim(owner));
            return;
        }
        ServerLevel level = owner.level();

        // 1. 维护 E-A 温室过期（到期瞬间立即刷新阵内灵苞，移除保护边）
        if (st.arrayZone != null && (st.arrayZone.level != level || now >= st.arrayZone.expiresAt)) {
            st.arrayZone = null;
            AbilitySkill budSkillOnExpire = FirstGroupSkills.byId("g2_qingluo_n2");
            if (budSkillOnExpire != null) {
                Cast budCast = AbilityRuntime.context(owner, budSkillOnExpire);
                for (Bud b : st.buds) {
                    if (b.level == level) renderBud(budCast, b);
                }
            }
        }

        // 2. 维护 U-A 万木春晖到期自动引爆
        if (st.groveZone != null) {
            if (st.groveZone.level != level) {
                st.groveZone = null;
            } else if (!st.groveZone.detonated && now >= st.groveZone.expiresAt) {
                AbilitySkill ua = FirstGroupSkills.byId("g2_qingluo_ua");
                if (ua != null) {
                    detonateGrove(AbilityRuntime.context(owner, ua));
                } else {
                    st.groveZone = null;
                }
            }
        }

        // 3. 维护 E-B 渡厄灵丝断丝与 <30% 自动抽苞急救
        if (st.threadLink != null) {
            LivingEntity ally = resolveThreadAlly(owner, st.threadLink, now);
            if (ally == null) {
                st.threadLink = null;
            } else if (!st.threadLink.autoRescueUsed && !st.buds.isEmpty()
                    && ally.getHealth() < ally.getMaxHealth() * THREAD_RESCUE_THRESHOLD) {
                Bud nearest = findNearestBud(st, level, ally.position());
                if (nearest != null) {
                    st.threadLink.autoRescueUsed = true;
                    st.buds.remove(nearest);
                    retireBud(owner, nearest);
                    triggerThreadAutoRescue(owner, st, nearest, ally);
                }
            }
        }

        // 4. 灵苞过期、自然成长、敌踩销毁、友军踩摘、盛开触发与视觉
        boolean hasPa = data.skillLevel("g2_qingluo_pa") > 0;
        float baseTickGrowth = hasPa ? (100f / PA_GROW_TICKS) : (100f / NATURAL_GROW_TICKS);
        AbilitySkill budSkill = FirstGroupSkills.byId("g2_qingluo_n2");

        for (Bud bud : new ArrayList<>(st.buds)) {
            if (!st.buds.contains(bud)) continue;
            if (bud.level != level || now >= bud.expiresAt) {
                st.buds.remove(bud);
                retireBud(owner, bud);
                if (bud.level == level) {
                    emitSilentDissipate(owner, bud);
                }
                continue;
            }
            if (!bud.isRipe()) {
                float step = baseTickGrowth;
                if (inArray(st, bud)) {
                    step *= 2.0f;
                }
                bud.growth = Math.min(100f, bud.growth + step);
                checkRipened(owner, bud);
            }

            boolean immuneToStomp = inArray(st, bud) || inGroveProtection(st, bud, now);
            long age = now - bud.spawnedAt;

            // 敌方英雄踩踏判定（1.5 格）
            ServerPlayer stomper = findNearestEnemyHero(owner, level, bud.pos, ENEMY_STOMP_RADIUS);
            if (stomper != null) {
                if (!bud.isRipe()) {
                    if (!immuneToStomp && age >= ENEMY_STOMP_GRACE_TICKS) {
                        st.buds.remove(bud);
                        retireBud(owner, bud);
                        if (budSkill != null) {
                            HerbVisuals.burst(AbilityRuntime.context(owner, budSkill),
                                    bud.pos.add(0, 0.25, 0), 0.9, HerbVfxGeometry.ANGLE_BUD_STOMP, 10);
                        }
                        level.playSound(null, bud.pos.x, bud.pos.y, bud.pos.z,
                                SoundEvents.AZALEA_LEAVES_BREAK, SoundSource.PLAYERS, 0.9f, 1.15f);
                        level.sendParticles(ParticleTypes.COMPOSTER, bud.pos.x, bud.pos.y + 0.35, bud.pos.z,
                                10, 0.3, 0.2, 0.3, 0.05);
                        continue;
                    }
                } else {
                    // 盛开灵苞：敌方不可再踩毁，直接触发盛放炸开！
                    st.buds.remove(bud);
                    retireBud(owner, bud);
                    if (budSkill != null) {
                        triggerBloom(AbilityRuntime.context(owner, budSkill), st, bud, null, null, false);
                    }
                    continue;
                }
            }

            // 友军踩摘判定（1.8 格，存在 >= 0.5s 防刚种误吃）
            if (age >= MIN_ALLY_PICKUP_AGE) {
                LivingEntity ally = findPickupAlly(owner, level, bud.pos, ALLY_PICKUP_RADIUS, bud.isRipe());
                if (ally != null) {
                    st.buds.remove(bud);
                    retireBud(owner, bud);
                    if (budSkill != null) {
                        Cast cast = AbilityRuntime.context(owner, budSkill);
                        if (!bud.isRipe()) {
                            float heal = bloomBaseHeal(owner) * UNRIPE_HEAL_RATIO;
                            HerbVisuals.heal(cast, ally, heal, 0.72);
                            cast.slow(ally, -UNRIPE_HASTE, UNRIPE_HASTE_TICKS);
                            level.playSound(null, bud.pos.x, bud.pos.y, bud.pos.z,
                                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.65f, 1.35f);
                        } else {
                            triggerBloom(cast, st, bud, null, null, false);
                        }
                    }
                    continue;
                }
            }

            // 周期渲染灵苞形态
            if (budSkill != null && (now % 6 == 0 || age == ENEMY_STOMP_GRACE_TICKS)) {
                renderBud(AbilityRuntime.context(owner, budSkill), bud);
            }
        }

        syncHud(owner, st, now);
    }

    private static void triggerBloom(Cast cast, OwnerState st, Bud bud,
                                     Set<UUID> healedBefore, Set<UUID> damagedBefore,
                                     boolean activeDetonation) {
        ServerPlayer owner = cast.player;
        ServerLevel level = owner.level();
        float baseHeal = bloomBaseHeal(owner);
        float baseDmg = bloomBaseDamage(owner);

        // 视觉与音效（仅真正绽放时发出 ANGLE_BUD_BLOOM 外扩花环与和弦音效）
        AbilityVisuals.emit(cast, AbilityVfxGeometry.BURST, bud.pos.add(0, 0.15, 0), bud.pos.add(0, 0.15, 0),
                BLOOM_RADIUS, HerbVfxGeometry.ANGLE_BUD_BLOOM, 16, false);
        level.playSound(null, bud.pos.x, bud.pos.y, bud.pos.z,
                SoundEvents.FLOWERING_AZALEA_BREAK, SoundSource.PLAYERS, 0.95f, 1.05f);
        level.playSound(null, bud.pos.x, bud.pos.y, bud.pos.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.5f, 1.15f);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, bud.pos.x, bud.pos.y + 0.6, bud.pos.z,
                16, 1.8, 0.4, 1.8, 0.04);

        boolean rescuedLowAlly = false;
        Set<UUID> bloomHealedIds = new HashSet<>();

        // 4.5 格范围内所有可见友军
        List<LivingEntity> allies = new ArrayList<>(cast.allies(bud.pos, BLOOM_RADIUS));
        if (owner.isAlive() && owner.position().distanceToSqr(bud.pos) <= BLOOM_RADIUS * BLOOM_RADIUS
                && !allies.contains(owner)) {
            allies.add(owner);
        }
        for (LivingEntity ally : allies) {
            boolean lowBefore = ally.getHealth() < ally.getMaxHealth() * PA_RESEED_THRESHOLD;
            float scale = (healedBefore != null && !healedBefore.add(ally.getUUID())) ? GROVE_OVERLAP_DECAY : 1.0f;
            AbilityRuntime.cleanseSlows(ally);
            AbilityRuntime.cleanseRoot(ally);
            float before = ally.getHealth();
            HerbVisuals.heal(cast, ally, baseHeal * scale, 0.95);
            if (ally.getHealth()>before) com.myriad.game.intro.Trial.healed(owner,ally,true);
            cast.slow(ally, -BLOOM_HASTE, BLOOM_HASTE_TICKS);
            bloomHealedIds.add(ally.getUUID());
            if (lowBefore && ally != owner) rescuedLowAlly = true;
        }

        // 4.5 格范围内所有敌方单位
        for (LivingEntity enemy : cast.enemies(bud.pos, BLOOM_RADIUS)) {
            float scale = (damagedBefore != null && !damagedBefore.add(enemy.getUUID())) ? GROVE_OVERLAP_DECAY : 1.0f;
            cast.damage(enemy, baseDmg * scale, DamageCalc.Kind.MAGIC);
            cast.root(enemy, BLOOM_ROOT_TICKS, false);
        }

        // E-B 渡厄灵丝远程传导：60% 盛放治疗 + 减速/禁锢净化
        if (st.threadLink != null) {
            LivingEntity linked = resolveThreadAlly(owner, st.threadLink, cast.now());
            if (linked != null && !bloomHealedIds.contains(linked.getUUID())) {
                boolean lowBefore = linked.getHealth() < linked.getMaxHealth() * PA_RESEED_THRESHOLD;
                float scale = (healedBefore != null && !healedBefore.add(linked.getUUID())) ? GROVE_OVERLAP_DECAY : 1.0f;
                AbilityRuntime.cleanseSlows(linked);
                AbilityRuntime.cleanseRoot(linked);
                HerbVisuals.heal(cast, linked, baseHeal * THREAD_RELAY_RATIO * scale, 0.85);
                AbilitySkill mb = FirstGroupSkills.byId("g2_qingluo_mb");
                Cast beamCast = mb != null ? AbilityRuntime.context(owner, mb) : cast;
                HerbVisuals.targetBeam(beamCast, linked, bud.pos.add(0, 0.6, 0), linked.position().add(0, 0.9, 0),
                        0.12, HerbVfxGeometry.ANGLE_THREAD_RELAY, 10, 0);
                if (lowBefore && linked != owner) rescuedLowAlly = true;
            }
        }

        // 主动引爆灵苞绽放时，若尚有未消耗的 P-B 药露（例如无友军受伤但主动引爆），确保触发 P-B 消耗与回蓝
        if (activeDetonation && !bloomHealedIds.isEmpty()) {
            // c.heal 已通过 supported(ally) 自动调用了 HerbalEssenceSkill.onSupport
        }

        // P-A 仁心：盛开灵苞救治到 <60% 血量的其他友军时，在青萝身边自动补种 1 株初生灵苞（内置冷却 8 秒）
        if (rescuedLowAlly && cast.data.skillLevel("g2_qingluo_pa") > 0 && cast.now() >= st.paReseedReadyAt) {
            Vec3 pos = BudPlacement.offset(owner, owner.position(), cast.forward(1.3));
            if (spawn(owner, pos, 0f) != null) st.paReseedReadyAt = cast.now() + PA_RESEED_COOLDOWN_TICKS;
        }
    }

    private static void triggerThreadAutoRescue(ServerPlayer owner, OwnerState st, Bud bud, LivingEntity ally) {
        AbilitySkill mb = FirstGroupSkills.byId("g2_qingluo_mb");
        if (mb == null) return;
        Cast cast = AbilityRuntime.context(owner, mb);
        float heal = bloomBaseHeal(owner) * THREAD_RESCUE_RATIO;
        AbilityRuntime.cleanseSlows(ally);
        AbilityRuntime.cleanseRoot(ally);
        HerbVisuals.heal(cast, ally, heal, 1.0);
        cast.slow(ally, -BLOOM_HASTE, BLOOM_HASTE_TICKS);
        HerbVisuals.burst(cast, bud.pos.add(0, 0.15, 0), 2.2, HerbVisuals.RESTORATION, 12);
        HerbVisuals.targetBeam(cast, ally, bud.pos.add(0, 0.6, 0), ally.position().add(0, 0.9, 0),
                0.15, HerbVfxGeometry.ANGLE_THREAD_RESCUE, 14, 0);
        owner.level().playSound(null, ally.getX(), ally.getY(), ally.getZ(),
                SoundEvents.FLOWERING_AZALEA_BREAK, SoundSource.PLAYERS, 1.0f, 1.25f);
        owner.level().playSound(null, ally.getX(), ally.getY(), ally.getZ(),
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.7f, 1.45f);
        syncHud(owner, st, DuelClock.now(owner));
    }

    private static void checkRipened(ServerPlayer owner, Bud bud) {
        if (!bud.wasRipe && bud.isRipe()) {
            bud.wasRipe = true;
            renderBud(AbilityRuntime.context(owner, FirstGroupSkills.byId("g2_qingluo_n2")), bud);
            bud.level.playSound(null, bud.pos.x, bud.pos.y, bud.pos.z,
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.45f, 1.45f);
            bud.level.sendParticles(ParticleTypes.END_ROD, bud.pos.x, bud.pos.y + 0.58, bud.pos.z,
                    3, 0.2, 0.2, 0.2, 0.01);
        }
    }

    private static void emitSilentDissipate(ServerPlayer owner, Bud bud) {
        retireBud(owner, bud);
        AbilitySkill budSkill = FirstGroupSkills.byId("g2_qingluo_n2");
        if (budSkill != null && owner != null && owner.level() == bud.level) {
            AbilityVisuals.dissipate(AbilityRuntime.context(owner, budSkill), bud.pos.add(0, 0.25, 0));
        } else {
            bud.level.sendParticles(ParticleTypes.COMPOSTER, bud.pos.x, bud.pos.y + 0.25, bud.pos.z,
                    3, 0.18, 0.15, 0.18, 0.01);
        }
    }

    private static void retireBud(ServerPlayer owner, Bud bud) {
        if (bud.visual == 0) return;
        AbilityVisuals.finishInstance(owner, FirstGroupSkills.byId("g2_qingluo_n2"), bud.visual);
        bud.visual = 0;
    }

    private static void renderBud(Cast cast, Bud bud) {
        if (bud.visual == 0) bud.visual = cast.newVisualInstance();
        boolean immune = isStompProtected(cast.player, bud);
        int angle = HerbVfxGeometry.encodeBudAngle(bud.growth, immune);
        if (bud.renderedAt == cast.now() && bud.renderedAngle == angle) return;
        bud.renderedAt = cast.now();
        bud.renderedAngle = angle;
        double radius = bud.isRipe() ? 1.05 : 0.68;
        AbilityVisuals.groundSeal(cast, bud.pos, radius, angle, 9, bud.visual);
        if (bud.isRipe()) {
            bud.level.sendParticles(ParticleTypes.END_ROD, bud.pos.x, bud.pos.y + 0.58, bud.pos.z,
                    1, 0.2, 0.2, 0.2, 0.005);
        }
    }

    private static boolean inArray(OwnerState st, Bud bud) {
        return st.arrayZone != null && st.arrayZone.level == bud.level
                && bud.pos.distanceToSqr(st.arrayZone.center) <= st.arrayZone.radius * st.arrayZone.radius;
    }

    private static boolean inGroveProtection(OwnerState st, Bud bud, long now) {
        return st.groveZone != null && !st.groveZone.detonated && st.groveZone.level == bud.level
                && now < st.groveZone.expiresAt
                && bud.pos.distanceToSqr(st.groveZone.center) <= GROVE_DETONATE_RANGE * GROVE_DETONATE_RANGE;
    }

    private static LivingEntity resolveThreadAlly(ServerPlayer owner, ThreadLink link, long now) {
        if (link == null || link.level != owner.level() || now >= link.expiresAt) return null;
        Entity e = link.level.getEntity(link.allyId);
        if (!(e instanceof LivingEntity ally) || !ally.isAlive() || ally.level() != owner.level()) return null;
        if (ally != owner) {
            if (ally.distanceToSqr(owner) > THREAD_BREAK_RANGE * THREAD_BREAK_RANGE) return null;
            if (!owner.hasLineOfSight(ally)) return null;
        }
        return ally;
    }

    private static Bud findNearestBud(OwnerState st, ServerLevel level, Vec3 pos) {
        Bud best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Bud bud : st.buds) {
            if (bud.level != level) continue;
            double d = bud.pos.distanceToSqr(pos);
            if (d < bestDist) {
                bestDist = d;
                best = bud;
            }
        }
        return best;
    }

    private static ServerPlayer findNearestEnemyHero(ServerPlayer owner, ServerLevel level, Vec3 pos, double radius) {
        double rSq = radius * radius;
        ServerPlayer best = null;
        double bestDist = rSq;
        for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, new AABB(pos, pos).inflate(radius + 1.0))) {
            if (!p.isAlive() || p.isSpectator() || !SkillTargets.enemy(owner, p)) continue;
            double d = p.position().distanceToSqr(pos);
            if (d <= bestDist) {
                bestDist = d;
                best = p;
            }
        }
        return best;
    }

    private static LivingEntity findPickupAlly(ServerPlayer owner, ServerLevel level, Vec3 pos, double radius, boolean ripe) {
        double rSq = radius * radius;
        LivingEntity best = null;
        double bestDist = rSq;
        List<LivingEntity> candidates = new ArrayList<>(
                level.getEntitiesOfClass(LivingEntity.class, new AABB(pos, pos).inflate(radius + 1.0)));
        if (!candidates.contains(owner)) candidates.add(owner);
        for (LivingEntity entity : candidates) {
            if (!entity.isAlive() || !SkillTargets.ally(owner, entity)) continue;
            if (entity instanceof ServerPlayer sp && sp.isSpectator()) continue;
            double d = entity.position().distanceToSqr(pos);
            if (d > bestDist) continue;
            boolean needsHeal = entity.getHealth() < entity.getMaxHealth() - 0.01f;
            boolean needsCleanse = ripe && (AbilityRuntime.isSlowed(entity)
                    || (entity instanceof ServerPlayer sp && PlayerDataProvider.get(sp).getBuff("g1_root") > 0));
            if (needsHeal || needsCleanse) {
                bestDist = d;
                best = entity;
            }
        }
        return best;
    }

    private static int computeQAim(ServerPlayer owner) {
        if (findAimedBud(owner, VerdantDewSkill.BUD_AIM_RANGE) != null) return 1;
        AbilitySkill q = FirstGroupSkills.byId("g2_qingluo_n1");
        return q != null && AbilityRuntime.context(owner, q).target(VerdantDewSkill.ALLY_RANGE, true) != null ? 2 : 0;
    }

    private static void syncHud(ServerPlayer owner, OwnerState st, long now) {
        PlayerData data = PlayerDataProvider.get(owner);
        int total = st.buds.size();
        int ripe = 0;
        for (Bud bud : st.buds) if (bud.isRipe()) ripe++;
        int cap = cap(owner);
        data.setBuff("g2_qingluo_buds", total);
        data.setBuff("g2_qingluo_buds_ripe", ripe);
        data.setBuff("g2_qingluo_buds_cap", cap);
        int uaRecast = canDetonateGrove(owner) ? (int) Math.max(0, st.groveZone.expiresAt - now) : 0;
        data.setBuff("g2_qingluo_ua_recast", uaRecast);
        data.setBuff("g2_qingluo_q_aim", computeQAim(owner));
    }

    private static void syncEmptyHud(PlayerData data) {
        data.setBuff("g2_qingluo_buds", 0);
        data.setBuff("g2_qingluo_buds_ripe", 0);
        data.setBuff("g2_qingluo_buds_cap", BASE_CAP);
        data.setBuff("g2_qingluo_ua_recast", 0);
        data.setBuff("g2_qingluo_q_aim", 0);
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        OwnerState old = STATES.remove(player.getUUID());
        if (old != null) old.buds.forEach(bud -> retireBud(player, bud));
        PlayerData data = PlayerDataProvider.get(player);
        syncEmptyHud(data);
        data.setBuff("g2_qingluo_pb_stacks", 0);
    }

    public static void clearAll() {
        STATES.clear();
    }
}
