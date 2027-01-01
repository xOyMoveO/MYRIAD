package com.myriad.game.ai.engine;

import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.jie.JieState.RiftCue;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.TacticalSupplySystem.DeviceView;
import com.myriad.game.lane.VisionSystem.BrushInfo;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals.MapOrder;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Immutable, entity-free observation snapshot consumed by AI brains.
 *
 * <p>Architectural isolation rule: this record tree MUST NEVER hold any reference to {@code Entity},
 * {@code ServerPlayer}, {@code Level}, or {@code MinecraftServer}.
 *
 * <p>All difficulties use the same vision rules. An enemy seen only by a teammate can
 * inform a rotation while {@link EnemyHeroView#lineOfSight()} remains false for this shooter.
 * Reaction time, interpretation and execution belong to the consuming seat.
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
        List<EnemyCue> enemyCues,
        OwnerHints ownerHints,
        List<Vec3> visibleActors,
        List<Vec3> visibleEmplacements,
        List<MapOrder> mapOrders,
        List<AiDangerZone> dangerZones,
        List<AiAllyEffects.View> benefits,
        Scouting scouting) {

    /** Enemy devices are seat-local observations. Do not publish them with team plans. */
    public record Scouting(List<BrushInfo> brushes, List<Vec3> wards, List<DeviceView> devices, boolean exposed) {
        public static final Scouting NONE = new Scouting(List.of(), List.of(), List.of());
        public Scouting(List<BrushInfo> brushes, List<Vec3> wards, List<DeviceView> devices) {
            this(brushes, wards, devices, false);
        }

        public Scouting {
            brushes = List.copyOf(brushes);
            wards = List.copyOf(wards);
            devices = List.copyOf(devices);
        }

        public static Vec3 center(BrushInfo brush) {
            return Vec3.atBottomCenterOf(brush.min()).lerp(Vec3.atBottomCenterOf(brush.max()), .5);
        }

        /** The space occupied by a body can span several blocks. Feet and wards sit on its floor. */
        public static Vec3 ground(BrushInfo brush) {
            var min = brush.min();
            var max = brush.max();
            return new Vec3(min.getX() + (max.getX() - min.getX() + 1) / 2.0, min.getY(),
                    min.getZ() + (max.getZ() - min.getZ() + 1) / 2.0);
        }

        public String brushAt(Vec3 point) {
            for (var brush : brushes) {
                var lo = brush.min();
                var hi = brush.max();
                if (point.x >= lo.getX() && point.x < hi.getX() + 1
                        && point.y >= lo.getY() && point.y < hi.getY() + 1
                        && point.z >= lo.getZ() && point.z < hi.getZ() + 1) return brush.id();
            }
            return null;
        }
    }

    public AiObservation(long tick, SelfState self, List<AllyHeroView> allies, List<EnemyHeroView> visibleEnemies,
            List<ObjectiveView> objectives, List<CampView> camps, List<BarrierView> visibleBarriers,
            List<HazardView> visibleHazards, List<SignalView> teamSignals, ArenaContext arena, List<EnemyCue> enemyCues,
            OwnerHints hints, List<Vec3> actors, List<Vec3> emplacements, List<MapOrder> mapOrders,
            List<AiDangerZone> dangerZones, List<AiAllyEffects.View> benefits) {
        this(tick, self, allies, visibleEnemies, objectives, camps, visibleBarriers, visibleHazards, teamSignals,
                arena, enemyCues, hints, actors, emplacements, mapOrders, dangerZones, benefits, Scouting.NONE);
    }

    public AiObservation(long tick, SelfState self, List<AllyHeroView> allies, List<EnemyHeroView> visibleEnemies,
            List<ObjectiveView> objectives, List<CampView> camps, List<BarrierView> visibleBarriers,
            List<HazardView> visibleHazards, List<SignalView> teamSignals, ArenaContext arena, List<EnemyCue> enemyCues,
            OwnerHints hints, List<Vec3> actors, List<Vec3> emplacements, List<MapOrder> mapOrders, List<AiDangerZone> dangerZones) {
        this(tick, self, allies, visibleEnemies, objectives, camps, visibleBarriers, visibleHazards, teamSignals,
                arena, enemyCues, hints, actors, emplacements, mapOrders, dangerZones, List.of());
    }

    public AiObservation(long tick, SelfState self, List<AllyHeroView> allies, List<EnemyHeroView> visibleEnemies,
            List<ObjectiveView> objectives, List<CampView> camps, List<BarrierView> visibleBarriers,
            List<HazardView> visibleHazards, List<SignalView> teamSignals, ArenaContext arena, List<EnemyCue> enemyCues,
            OwnerHints hints, List<Vec3> actors, List<Vec3> emplacements, List<MapOrder> mapOrders) {
        this(tick, self, allies, visibleEnemies, objectives, camps, visibleBarriers, visibleHazards, teamSignals,
                arena, enemyCues, hints, actors, emplacements, mapOrders, List.of());
    }

    public AiObservation(long tick, SelfState self, List<AllyHeroView> allies, List<EnemyHeroView> visibleEnemies,
            List<ObjectiveView> objectives, List<CampView> camps, List<BarrierView> visibleBarriers,
            List<HazardView> visibleHazards, List<SignalView> teamSignals, ArenaContext arena, List<EnemyCue> enemyCues,
            OwnerHints hints, List<Vec3> actors, List<Vec3> emplacements) {
        this(tick, self, allies, visibleEnemies, objectives, camps, visibleBarriers, visibleHazards, teamSignals,
                arena, enemyCues, hints, actors, emplacements, List.of());
    }

    /** Reticle/chain prompts depend on contact with a target. Release them with the observed frame. */
    public enum TwinQ { NONE, PULL }
    public record OwnerHints(int venomLayers, int venomAim, boolean venomJump, TwinQ twinQ, boolean rivetTowReachable,
                             boolean fullDraw, TwinControls.Prompts twins, RiftCue riftCue) {
        public OwnerHints(int layers, int aim, boolean jump, TwinQ twin, boolean tow, boolean fullDraw) {
            this(layers, aim, jump, twin, tow, fullDraw, null, null);
        }
        public OwnerHints(int layers, int aim, boolean jump, TwinQ twin, boolean tow) {
            this(layers, aim, jump, twin, tow, false);
        }
        static final OwnerHints ARCHER = new OwnerHints(0, 0, false, TwinQ.NONE, false, true);
        public static final OwnerHints NONE = new OwnerHints(0, 0, false, TwinQ.NONE, false);
        static final OwnerHints TOW = new OwnerHints(0, 0, false, TwinQ.NONE, true);
    }

    public AiObservation(long tick, SelfState self, List<AllyHeroView> allies, List<EnemyHeroView> visibleEnemies,
            List<ObjectiveView> objectives, List<CampView> camps, List<BarrierView> visibleBarriers,
            List<HazardView> visibleHazards, List<SignalView> teamSignals, ArenaContext arena, List<EnemyCue> enemyCues) {
        this(tick, self, allies, visibleEnemies, objectives, camps, visibleBarriers, visibleHazards,
                teamSignals, arena, enemyCues, OwnerHints.NONE, List.of(), List.of());
    }

    /** Compatibility constructor for synthetic tests without additional enemy cues. */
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

    /** Only proprioception is immediate. All external information belongs to the delayed frame. */
    public AiObservation withSelf(SelfState liveSelf) {
        return new AiObservation(tick, liveSelf, allies, visibleEnemies, objectives, camps, visibleBarriers,
                visibleHazards, teamSignals, arena, enemyCues, ownerHints, visibleActors, visibleEmplacements, mapOrders,
                dangerZones, benefits, scouting);
    }

    public boolean nearDanger(Vec3 point, double margin) {
        for (var zone : dangerZones) if (zone.clearance(point) <= margin) return true;
        return false;
    }

    /** Permit leaving the current area, but do not dash into another or finish in danger. */
    public boolean unsafeDash(Vec3 landing) {
        if (dangerZones.isEmpty()) return false;
        Vec3 start = self.pos();
        int steps = Math.clamp((int) Math.ceil(start.distanceTo(landing) / .5), 1, 48);
        for (var zone : dangerZones) {
            if (zone.clearance(landing) <= .35) return true;
            double floor = Math.min(.35, zone.clearance(start));
            for (int i = 1; i < steps; i++) {
                if (zone.clearance(start.lerp(landing, (double) i / steps)) < floor - .01) return true;
            }
        }
        return false;
    }

    public EnemyCue cueFor(UUID enemyId) {
        if (enemyId == null || enemyCues == null) return null;
        for (var e : enemyCues) {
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
            int[] skillLevels,
            boolean escapeReady,
            int outOfCombatBloodTicks,
            double counterReach) {

        public SelfState(UUID playerId, Faction faction, String characterId, AiHeroPool.Role role,
                Vec3 pos, Vec3 eyePos, Vec3 velocity, float yaw, float pitch, float health, float maxHealth,
                float shield, float mana, float maxMana, int level, int gold, int unspentSkillPoints,
                boolean alive, boolean inOwnFountain, String currentBrushId, boolean stunned, boolean silenced,
                boolean rooted, boolean dashing, boolean casting, boolean hasTrueSight, boolean hasHealingPill,
                boolean hasManaPill, boolean hasWardItem, boolean hasTrueSightItem, boolean hasTrapItem,
                int[] skillCooldowns, int[] skillLevels, boolean escapeReady, int outOfCombatBloodTicks) {
            this(playerId, faction, characterId, role, pos, eyePos, velocity, yaw, pitch, health, maxHealth,
                    shield, mana, maxMana, level, gold, unspentSkillPoints, alive, inOwnFountain, currentBrushId,
                    stunned, silenced, rooted, dashing, casting, hasTrueSight, hasHealingPill, hasManaPill,
                    hasWardItem, hasTrueSightItem, hasTrapItem, skillCooldowns, skillLevels, escapeReady,
                    outOfCombatBloodTicks, role.isRanged() ? 15 : 3.3);
        }

        public SelfState(UUID playerId, Faction faction, String characterId, AiHeroPool.Role role,
                Vec3 pos, Vec3 eyePos, Vec3 velocity, float yaw, float pitch, float health, float maxHealth,
                float shield, float mana, float maxMana, int level, int gold, int unspentSkillPoints,
                boolean alive, boolean inOwnFountain, String currentBrushId, boolean stunned, boolean silenced,
                boolean rooted, boolean dashing, boolean casting, boolean hasTrueSight, boolean hasHealingPill,
                boolean hasManaPill, boolean hasWardItem, boolean hasTrueSightItem, boolean hasTrapItem,
                int[] skillCooldowns, int[] skillLevels, boolean escapeReady) {
            this(playerId, faction, characterId, role, pos, eyePos, velocity, yaw, pitch, health, maxHealth,
                    shield, mana, maxMana, level, gold, unspentSkillPoints, alive, inOwnFountain, currentBrushId,
                    stunned, silenced, rooted, dashing, casting, hasTrueSight, hasHealingPill, hasManaPill,
                    hasWardItem, hasTrueSightItem, hasTrapItem, skillCooldowns, skillLevels, escapeReady, 0);
        }

        /** Synthetic reports lack the owner's branch and equipment. Only infer unconditional exits. */
        public SelfState(UUID playerId, Faction faction, String characterId, AiHeroPool.Role role,
                Vec3 pos, Vec3 eyePos, Vec3 velocity, float yaw, float pitch, float health, float maxHealth,
                float shield, float mana, float maxMana, int level, int gold, int unspentSkillPoints,
                boolean alive, boolean inOwnFountain, String currentBrushId, boolean stunned, boolean silenced,
                boolean rooted, boolean dashing, boolean casting, boolean hasTrueSight, boolean hasHealingPill,
                boolean hasManaPill, boolean hasWardItem, boolean hasTrueSightItem, boolean hasTrapItem,
                int[] skillCooldowns, int[] skillLevels) {
            this(playerId, faction, characterId, role, pos, eyePos, velocity, yaw, pitch, health, maxHealth,
                    shield, mana, maxMana, level, gold, unspentSkillPoints, alive, inOwnFountain, currentBrushId,
                    stunned, silenced, rooted, dashing, casting, hasTrueSight, hasHealingPill, hasManaPill,
                    hasWardItem, hasTrueSightItem, hasTrapItem, skillCooldowns, skillLevels,
                    alive && !stunned && !silenced && !rooted
                            && ready(escapeSlot(characterId), skillCooldowns, skillLevels));
        }

        static int escapeSlot(String id) {
            if (id == null) return -1;
            return switch (id) {
                case "tianxing", "sulan", "lingyuan", "shuo" -> 0;
                case "chixiao", "fenjue", "luoxia", "keheng", "yingxiao", "cendu", "jie", "xuanchen" -> 1;
                default -> -1;
            };
        }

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
            return ready(slot, skillCooldowns, skillLevels);
        }

        private static boolean ready(int slot, int[] skillCooldowns, int[] skillLevels) {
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
            boolean underEnemyTower,
            int level,
            boolean immobilized) {

        public AllyHeroView(UUID id, String characterId, AiHeroPool.Role role, Vec3 pos, Vec3 velocity,
                float health, float maxHealth, float shield, boolean alive, int respawnTicksRemaining,
                boolean crowdControlled, boolean underEnemyTower, int level) {
            this(id, characterId, role, pos, velocity, health, maxHealth, shield, alive, respawnTicksRemaining,
                    crowdControlled, underEnemyTower, level, crowdControlled);
        }

        public AllyHeroView(
                UUID id, String characterId, AiHeroPool.Role role, Vec3 pos, Vec3 velocity,
                float health, float maxHealth, float shield, boolean alive, int respawnTicksRemaining,
                boolean crowdControlled, boolean underEnemyTower) {
            this(id, characterId, role, pos, velocity, health, maxHealth, shield, alive,
                    respawnTicksRemaining, crowdControlled, underEnemyTower, 1);
        }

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

    /** Public combat cues. Private cooldowns, loadouts and inventory have no representation. */
    public record EnemyCue(
            UUID id, AiHeroPool.Role role, Vec3 pos,
            float health, float maxHealth, float shield, int level,
            boolean alive, boolean visibleToTeam, boolean crowdControlled,
            boolean casting, boolean drawingBow, boolean recalling, boolean facingSelf,
            boolean nearRiftCrab, boolean nearNeutralCamp, float combatPowerScore, int publicLead) {

        /** A missing scoreboard report cannot authorize the hard-seat trade rules. */
        public EnemyCue(UUID id, AiHeroPool.Role role, Vec3 pos, float health, float maxHealth, float shield,
                        int level, boolean alive, boolean visibleToTeam, boolean crowdControlled,
                        boolean casting, boolean drawingBow, boolean recalling, boolean facingSelf,
                        boolean nearRiftCrab, boolean nearNeutralCamp, float combatPowerScore) {
            this(id, role, pos, health, maxHealth, shield, level, alive, visibleToTeam, crowdControlled,
                    casting, drawingBow, recalling, facingSelf, nearRiftCrab, nearNeutralCamp, combatPowerScore, -1);
        }

        public boolean dangerousFor(double levelOfDefender) {
            return publicLead >= 0 && visibleToTeam && alive
                    && (level >= levelOfDefender + 2 || publicLead >= 4 && level >= levelOfDefender - 1
                    || publicLead >= 2 && level >= levelOfDefender + 1);
        }

        public float hpRatio() {
            return maxHealth <= 0f ? 0f : health / maxHealth;
        }

        public float effectiveHp() {
            return Math.max(0f, health) + Math.max(0f, shield);
        }

        public boolean highThreatCarry() {
            return role.isDamageCarry() || level >= 6;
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
            double towerRange,
            boolean lastHit) {

        public ObjectiveView(UUID id, String kind, Faction faction, int tier, Vec3 pos, float health, float maxHealth,
                UUID towerLockTarget, double towerRange) {
            this(id, kind, faction, tier, pos, health, maxHealth, towerLockTarget, towerRange, false);
        }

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
            long respawnAtTick,
            Vec3 marker,
            float attackProgress) {
        public CampView(UUID entityId, String spawnPointId, String typeId, boolean riftCrab, Vec3 pos,
                boolean alive, float health, float maxHealth, long respawnAtTick) {
            this(entityId, spawnPointId, typeId, riftCrab, pos, alive, health, maxHealth, respawnAtTick, pos, -1);
        }

        /** The map marks the site, but the team has no evidence about its current occupant. */
        public boolean unscouted() { return !alive && respawnAtTick <= 0; }
    }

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
            long observedTick,
            double speed) {
        public HazardView(Vec3 center, Vec3 approxDirection, double radius, long observedTick) {
            this(center, approxDirection, radius, observedTick, 0.0);
        }

        /** Ticks until the observed line passes closest to the body, or infinity for a miss. */
        public double threatEta(Vec3 feet, double height, double margin, long now) {
            return threatEta(feet, height, margin, now, Vec3.ZERO);
        }

        /** Advance only the observed shot through the delay. Our feet are already current. */
        public double threatEta(Vec3 feet, double height, double margin, long now, Vec3 walking) {
            Vec3 dir = approxDirection.normalize();
            double rate = speed;
            long age = Math.max(0L, now - observedTick);
            Vec3 offset = feet.subtract(center);
            if (speed > .01 && walking.horizontalDistanceSqr() > .001) {
                Vec3 flight = dir.scale(speed);
                offset = offset.subtract(flight.scale(age));
                Vec3 relative = flight.subtract(walking.x, 0, walking.z);
                rate = relative.length();
                if (rate < .01) return Double.POSITIVE_INFINITY;
                dir = relative.scale(1 / rate);
                age = 0;
            }
            if (dir.lengthSqr() < 1.0E-6) return Double.POSITIVE_INFINITY;
            double horizontal2 = dir.horizontalDistanceSqr();
            // Closest points of the flight ray and a vertical segment from feet to head.
            double projected = horizontal2 < 1.0E-6 ? 0
                    : (offset.x * dir.x + offset.z * dir.z) / horizontal2;
            double y = Math.clamp(projected * dir.y - offset.y, 0.0, height);
            double along = offset.dot(dir) + y * dir.y;
            if (along <= 0) return Double.POSITIVE_INFINITY;
            double dx = offset.x - along * dir.x;
            double dy = offset.y + y - along * dir.y;
            double dz = offset.z - along * dir.z;
            double reach = radius + margin;
            if (dx * dx + dy * dy + dz * dz > reach * reach) return Double.POSITIVE_INFINITY;
            // Unknown speed is only a rough first-sighting estimate.
            double eta = rate > .01 ? along / rate - age : along / 1.5;
            return eta > 0 ? eta : Double.POSITIVE_INFINITY;
        }
    }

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
            int minEnemyRespawnTicks,
            java.util.Map<String, com.myriad.game.arena.MonsterManager.Availability> neutral,
            com.myriad.game.arena.CloudforgeEvents.Outlook banks) {
        public ArenaContext { neutral = java.util.Map.copyOf(neutral); }

        public ArenaContext(long elapsed, MatchTempo tempo, Vec3 fountain, Vec3 other,
                Vec3 crystal, Vec3 enemyCrystal, List<Vec3> lane, boolean stealth, boolean shield,
                boolean siege, int alive, int respawn) {
            this(elapsed, tempo, fountain, other, crystal, enemyCrystal, lane, stealth, shield, siege,
                    alive, respawn, java.util.Map.of(), null);
        }
    }
}
