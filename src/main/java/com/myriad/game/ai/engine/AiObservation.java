package com.myriad.game.ai.engine;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.signal.TeamSignalKind;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Immutable, entity-free observation snapshot consumed by AI brains.
 *
 * <p>Architectural isolation rule: this record tree MUST NEVER hold any reference to {@code Entity},
 * {@code ServerPlayer}, {@code Level}, or {@code MinecraftServer}.
 *
 * <p>Tiered intelligence model:
 * <ul>
 *   <li>{@code EASY}: strictly human-equivalent visible enemies and basic battlefield state.</li>
 *   <li>{@code NORMAL}: adds real custom projectile tracking, global camp/crab awareness, and
 *       tactical combat metrics (cooldowns, windups, power score) for visible enemies.</li>
 *   <li>{@code HARD}: adds privileged server-side tactical intel ({@link EnemyIntelView}) across
 *       the arena — exact enemy cooldowns, escape/ultimate readiness, bow-draw/cast windups,
 *       recall/camp/crab activity, and hidden flank/ambush tracking — while all AI actions still
 *       execute strictly through legal {@code AiActionGateway} and movement rules.</li>
 * </ul>
 */
public record AiObservation(
        long tick,
        SelfState self,
        List<AllyHeroView> allies,
        List<EnemyHeroView> visibleEnemies,
        List<ObjectiveView> objectives,
        List<CampView> camps,
        List<BarrierView> visibleBarriers,
        List<HazardView> visibleHazards,
        List<SignalView> teamSignals,
        ArenaContext arena,
        List<EnemyIntelView> privilegedEnemyIntel) {

    /** Compatibility constructor for synthetic tests without privileged intel. */
    public AiObservation(
            long tick,
            SelfState self,
            List<AllyHeroView> allies,
            List<EnemyHeroView> visibleEnemies,
            List<ObjectiveView> objectives,
            List<CampView> camps,
            List<BarrierView> visibleBarriers,
            List<HazardView> visibleHazards,
            List<SignalView> teamSignals,
            ArenaContext arena) {
        this(tick, self, allies, visibleEnemies, objectives, camps, visibleBarriers, visibleHazards,
                teamSignals, arena, List.of());
    }

    /** Returns a copy with live (0-tick-delay) self state & live incoming hazards merged onto a delayed snapshot. */
    public AiObservation withLiveSelfAndHazards(SelfState liveSelf, List<HazardView> liveHazards,
            List<EnemyIntelView> liveIntel) {
        return new AiObservation(
                tick,
                liveSelf != null ? liveSelf : self,
                allies,
                visibleEnemies,
                objectives,
                camps,
                visibleBarriers,
                liveHazards != null ? liveHazards : visibleHazards,
                teamSignals,
                arena,
                liveIntel != null ? liveIntel : privilegedEnemyIntel);
    }

    public EnemyIntelView intelFor(UUID enemyId) {
        if (enemyId == null || privilegedEnemyIntel == null) return null;
        for (var e : privilegedEnemyIntel) {
            if (enemyId.equals(e.id())) return e;
        }
        return null;
    }

    public record SelfState(
            UUID playerId,
            Faction faction,
            String characterId,
            AiHeroPool.Role role,
            Vec3 pos,
            Vec3 eyePos,
            Vec3 velocity,
            float yaw,
            float pitch,
            float health,
            float maxHealth,
            float shield,
            float mana,
            float maxMana,
            int level,
            int gold,
            int unspentSkillPoints,
            boolean alive,
            boolean inOwnFountain,
            String currentBrushId,
            boolean stunned,
            boolean silenced,
            boolean rooted,
            boolean dashing,
            boolean casting,
            boolean hasTrueSight,
            boolean hasHealingPill,
            boolean hasManaPill,
            boolean hasWardItem,
            boolean hasTrueSightItem,
            boolean hasTrapItem,
            int[] skillCooldowns,
            int[] skillLevels) {

        public float hpRatio() {
            return maxHealth <= 0f ? 0f : health / maxHealth;
        }

        public float effectiveHp() {
            return Math.max(0f, health) + Math.max(0f, shield);
        }

        public float manaRatio() {
            return maxMana <= 0f ? 1f : mana / maxMana;
        }

        public boolean isCrowdControlled() {
            return stunned || silenced || rooted;
        }

        public boolean skillReady(int slot) {
            return slot >= 0 && slot < skillCooldowns.length
                    && slot < skillLevels.length
                    && skillLevels[slot] > 0
                    && skillCooldowns[slot] <= 0;
        }

        public boolean escapeReady() {
            return "tianxing".equals(characterId) ? skillReady(0) : skillReady(1);
        }
    }

    /**
     * Public ally telemetry. Intentionally omits human/AI distinction from micro priority fields so
     * teammates receive identical protection and peel treatment regardless of human or AI identity.
     */
    public record AllyHeroView(
            UUID id,
            String characterId,
            AiHeroPool.Role role,
            Vec3 pos,
            Vec3 velocity,
            float health,
            float maxHealth,
            float shield,
            boolean alive,
            int respawnTicksRemaining,
            boolean crowdControlled,
            boolean underEnemyTower) {

        public float hpRatio() {
            return maxHealth <= 0f ? 0f : health / maxHealth;
        }

        public float effectiveHp() {
            return Math.max(0f, health) + Math.max(0f, shield);
        }
    }

    /** Observable enemy hero snapshot. */
    public record EnemyHeroView(
            UUID id,
            String characterId,
            AiHeroPool.Role role,
            Vec3 pos,
            Vec3 velocity,
            float yaw,
            float health,
            float maxHealth,
            float shield,
            boolean crowdControlled,
            boolean stealthCapable,
            String brushId,
            long observedTick,
            boolean lineOfSight) {

        /** Compatibility constructor for synthetic tests (assumes clear line-of-sight). */
        public EnemyHeroView(
                UUID id,
                String characterId,
                AiHeroPool.Role role,
                Vec3 pos,
                Vec3 velocity,
                float yaw,
                float health,
                float maxHealth,
                float shield,
                boolean crowdControlled,
                boolean stealthCapable,
                String brushId,
                long observedTick) {
            this(id, characterId, role, pos, velocity, yaw, health, maxHealth, shield,
                    crowdControlled, stealthCapable, brushId, observedTick, true);
        }

        public float hpRatio() {
            return maxHealth <= 0f ? 0f : health / maxHealth;
        }
    }

    /**
     * Privileged server-side tactical intel on an enemy hero (populated for HARD across the map
     * and for NORMAL on visible enemies; empty on EASY). Gives the AI superhuman tactical reading:
     * exact cooldowns, escape/ult readiness, bow-draw/cast windups, recall/crab/camp status, and
     * combat power comparison without mutating game rules or stats.
     */
    public record EnemyIntelView(
            UUID id,
            String characterId,
            AiHeroPool.Role role,
            Vec3 pos,
            Vec3 velocity,
            float yaw,
            float health,
            float maxHealth,
            float shield,
            float mana,
            float maxMana,
            int level,
            int totalAttrPoints,
            boolean alive,
            boolean visibleToTeam,
            boolean crowdControlled,
            boolean casting,
            boolean drawingBow,
            boolean recalling,
            boolean facingSelf,
            boolean escapeSkillReady,
            boolean ultimateReady,
            int escapeCooldownTicks,
            int ultimateCooldownTicks,
            boolean nearRiftCrab,
            boolean nearNeutralCamp,
            float combatPowerScore) {

        public float hpRatio() {
            return maxHealth <= 0f ? 0f : health / maxHealth;
        }

        public float effectiveHp() {
            return Math.max(0f, health) + Math.max(0f, shield);
        }

        public boolean highThreatCarry() {
            return role.isDamageCarry() || level >= 6 || totalAttrPoints >= 4;
        }
    }

    public record ObjectiveView(
            UUID id,
            String kind,
            Faction faction,
            int tier,
            Vec3 pos,
            float health,
            float maxHealth,
            UUID towerLockTarget,
            double towerRange) {

        public boolean isTower() { return "TOWER".equals(kind); }
        public boolean isCrystal() { return "CRYSTAL".equals(kind); }
        public boolean isMinion() { return !isTower() && !isCrystal(); }
        public float hpRatio() { return maxHealth <= 0f ? 0f : health / maxHealth; }
    }

    public record CampView(
            UUID entityId,
            String spawnPointId,
            String typeId,
            boolean riftCrab,
            Vec3 pos,
            boolean alive,
            float health,
            float maxHealth,
            long respawnAtTick) {}

    public record BarrierView(
            int id,
            boolean friendly,
            Vec3 center,
            Vec3 normal,
            double halfWidth,
            double halfDepth,
            int remainingTicks) {}

    /** Incoming enemy projectile/skillshot trajectory (includes AbilityRuntime custom projectiles). */
    public record HazardView(
            Vec3 center,
            Vec3 approxDirection,
            double radius,
            long observedTick) {}

    public record SignalView(
            long serial,
            UUID senderId,
            TeamSignalKind kind,
            Vec3 position,
            int remainingTicks,
            long receivedTick) {}

    public record ArenaContext(
            long matchElapsedTicks,
            MatchTempo tempo,
            Vec3 ownFountain,
            Vec3 enemyFountain,
            Vec3 ownCrystal,
            Vec3 enemyCrystal,
            List<Vec3> laneWaypoints,
            boolean enemyTeamHasStealthHero,
            boolean enemyTeamHasShieldHero,
            boolean hasRiftSiegeBuff,
            int aliveEnemyHeroCount,
            int minEnemyRespawnTicks) {}
}
