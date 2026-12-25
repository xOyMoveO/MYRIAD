package com.myriad.game.ai.engine;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.signal.TeamSignalKind;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Seat-filtered, timestamped, completely immutable observation snapshot.
 *
 * <p>Architectural isolation rule: this record tree MUST NEVER hold any reference to {@code Entity},
 * {@code ServerPlayer}, {@code Level}, or {@code MinecraftServer}. Every field is pure public/team
 * observable value data filtered by human-equivalent vision rules.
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
        ArenaContext arena) {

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
    }

    /** Publicly observable enemy hero snapshot; strictly filtered by VisionSystem.canSee & stealth rules. */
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
            long observedTick) {

        public float hpRatio() {
            return maxHealth <= 0f ? 0f : health / maxHealth;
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

    /** Visible incoming projectile/telegraph cue: coarse direction & danger radius only, never hidden caster pos. */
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
