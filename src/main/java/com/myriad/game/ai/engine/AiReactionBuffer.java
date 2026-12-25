package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Three-tier reaction delay queue, smooth decaying aim offset, and fair lost-sight memory.
 *
 * <p>Baseline parameters (#353 / #360 at 20 TPS):
 * <ul>
 *   <li>{@link AiDifficulty#EASY}: delay 10-16 ticks, initial aim sigma 6.0 deg, halving 8 ticks</li>
 *   <li>{@link AiDifficulty#NORMAL}: delay 6-10 ticks, initial aim sigma 3.0 deg, halving 5 ticks</li>
 *   <li>{@link AiDifficulty#HARD}: delay 4-7 ticks, initial aim sigma 1.5 deg, halving 3 ticks</li>
 * </ul>
 *
 * <p>Guarantees strict causal isolation:
 * <ul>
 *   <li>Every newly observed public clue is timestamped with {@code availableAtTick = obsTick + delay}.</li>
 *   <li>No clue may be read before {@code currentTick >= availableAtTick} (including urgent reactions).</li>
 *   <li>An older clue with smaller {@code obsTick} can never overwrite a newer already-applied clue.</li>
 *   <li>Hidden enemy movement never mutates frozen {@link TrackedEnemy} memory until a new public clue arrives.</li>
 * </ul>
 */
public final class AiReactionBuffer {
    public record DifficultyProfile(
            int minDelayTicks,
            int maxDelayTicks,
            double initialAimSigmaDeg,
            double aimHalfLifeTicks,
            int brushBlindCastWindowTicks,
            int lostSightAbandonTicks,
            int stealthAbandonTicks,
            float maxTurnDegPerTick) {

        public static DifficultyProfile of(AiDifficulty difficulty) {
            AiDifficulty d = difficulty == null ? AiDifficulty.DEFAULT : difficulty;
            return switch (d) {
                case EASY -> new DifficultyProfile(10, 16, 6.0, 8.0, 20, 50, 12, 11.0f);
                case NORMAL -> new DifficultyProfile(6, 10, 3.0, 5.0, 35, 90, 45, 16.0f);
                case HARD -> new DifficultyProfile(4, 7, 1.5, 3.0, 40, 110, 55, 22.0f);
            };
        }
    }

    public enum VanishReason {
        NONE,
        BRUSH_OR_CORNER,
        STEALTH,
        PORTAL
    }

    public static final class TrackedEnemy {
        public final UUID id;
        public String characterId;
        public Vec3 lastKnownPos;
        public Vec3 lastKnownVel;
        public float lastKnownYaw;
        public float lastKnownHp;
        public float lastKnownMaxHp;
        public float lastKnownShield;
        public boolean crowdControlled;
        public boolean stealthCapable;
        public long lastObservedTick;
        public long lostSightAtTick = -1L;
        public VanishReason vanishReason = VanishReason.NONE;
        public boolean blindCastUsed;

        TrackedEnemy(AiObservation.EnemyHeroView v) {
            this.id = v.id();
            updateFrom(v);
        }

        void updateFrom(AiObservation.EnemyHeroView v) {
            this.characterId = v.characterId();
            this.lastKnownPos = v.pos();
            this.lastKnownVel = v.velocity();
            this.lastKnownYaw = v.yaw();
            this.lastKnownHp = v.health();
            this.lastKnownMaxHp = v.maxHealth();
            this.lastKnownShield = v.shield();
            this.crowdControlled = v.crowdControlled();
            this.stealthCapable = v.stealthCapable();
            this.lastObservedTick = v.observedTick();
            this.lostSightAtTick = -1L;
            this.vanishReason = VanishReason.NONE;
            this.blindCastUsed = false;
        }

        public boolean isCurrentlyVisible() {
            return lostSightAtTick < 0L;
        }

        public long ticksSinceLost(long now) {
            return lostSightAtTick < 0L ? 0L : Math.max(0L, now - lostSightAtTick);
        }

        /** Extrapolated blind-cast point frozen strictly to lastKnownPos & lastKnownVel. */
        public Vec3 extrapolatedPos(long now, int maxLeadTicks) {
            long dt = Math.min(maxLeadTicks, Math.max(0L, now - lastObservedTick));
            return lastKnownPos.add(lastKnownVel.scale(dt));
        }
    }

    private record DelayedSnapshot(long observedTick, long availableAtTick, AiObservation observation) {}

    private final AiDifficulty difficulty;
    private final DifficultyProfile profile;
    private final Random rng;
    private final ArrayDeque<DelayedSnapshot> pending = new ArrayDeque<>();
    private final Map<UUID, TrackedEnemy> trackedEnemies = new HashMap<>();

    private long latestAppliedObsTick = Long.MIN_VALUE;
    private AiObservation latestAvailable;

    // Smooth aim tracking state (never re-rolled per tick!)
    private UUID aimedTargetId;
    private double aimYawErrorDeg;
    private double aimPitchErrorDeg;

    public AiReactionBuffer(AiDifficulty difficulty, long seed) {
        this.difficulty = difficulty == null ? AiDifficulty.DEFAULT : difficulty;
        this.profile = DifficultyProfile.of(this.difficulty);
        this.rng = new Random(seed);
    }

    public AiDifficulty difficulty() { return difficulty; }
    public DifficultyProfile profile() { return profile; }
    public Random rng() { return rng; }

    /** Clears transient combat memory & aim state on death or recovery. */
    public void resetForNewLife() {
        pending.clear();
        trackedEnemies.clear();
        latestAppliedObsTick = Long.MIN_VALUE;
        latestAvailable = null;
        aimedTargetId = null;
        aimYawErrorDeg = 0.0;
        aimPitchErrorDeg = 0.0;
    }

    /**
     * Ingests a freshly observed tick snapshot and stamps its causal availability time according to
     * difficulty delay, then flushes all clues whose {@code availableAtTick <= now}.
     */
    public void ingest(AiObservation raw, long now) {
        if (raw == null) return;
        int delay = sampleDelayTicks();
        long availableAt = raw.tick() + delay;
        pending.addLast(new DelayedSnapshot(raw.tick(), availableAt, raw));
        flushAvailable(now);
    }

    /** Flushes any queued snapshots that have become legally available at {@code now}. */
    public void flushAvailable(long now) {
        Iterator<DelayedSnapshot> it = pending.iterator();
        while (it.hasNext()) {
            DelayedSnapshot ds = it.next();
            if (ds.availableAtTick <= now) {
                it.remove();
                // Monotonic guard: stale older observation must NEVER overwrite a newer observation!
                if (ds.observedTick > latestAppliedObsTick) {
                    latestAppliedObsTick = ds.observedTick;
                    latestAvailable = ds.observation;
                    applyEnemyUpdates(ds.observation, now);
                }
            }
        }
        // Decay aim offset smoothly each tick while tracking the same target.
        if (aimedTargetId != null) {
            double decay = Math.pow(0.5, 1.0 / profile.aimHalfLifeTicks());
            aimYawErrorDeg *= decay;
            aimPitchErrorDeg *= decay;
        }
    }

    private void applyEnemyUpdates(AiObservation obs, long now) {
        Set<UUID> seenNow = new HashSet<>();
        for (var e : obs.visibleEnemies()) {
            seenNow.add(e.id());
            TrackedEnemy existing = trackedEnemies.get(e.id());
            if (existing == null) {
                trackedEnemies.put(e.id(), new TrackedEnemy(e));
            } else {
                existing.updateFrom(e);
            }
        }
        // Freeze memory for any previously visible enemy that vanished.
        Iterator<Map.Entry<UUID, TrackedEnemy>> it = trackedEnemies.entrySet().iterator();
        while (it.hasNext()) {
            TrackedEnemy t = it.next().getValue();
            if (seenNow.contains(t.id)) continue;
            if (t.lostSightAtTick < 0L) {
                t.lostSightAtTick = now;
                t.vanishReason = classifyVanish(obs, t);
            }
            long lostFor = t.ticksSinceLost(now);
            int maxWindow = switch (t.vanishReason) {
                case PORTAL -> 0;
                case STEALTH -> profile.stealthAbandonTicks();
                case BRUSH_OR_CORNER, NONE -> profile.lostSightAbandonTicks();
            };
            if (lostFor > maxWindow) {
                it.remove();
            }
        }
    }

    private static VanishReason classifyVanish(AiObservation obs, TrackedEnemy t) {
        // Ink portal exit invisible -> stop pursuing immediately.
        if ("xuanchen".equals(t.characterId) && t.lastKnownPos.distanceTo(obs.self().pos()) > 6.0) {
            return VanishReason.PORTAL;
        }
        // Stealth hero disappearing right in front of us in open space -> stealth vanish.
        if (t.stealthCapable && t.lastKnownPos.distanceToSqr(obs.self().pos()) <= 144.0) {
            return VanishReason.STEALTH;
        }
        return VanishReason.BRUSH_OR_CORNER;
    }

    /** Explicit portal-vanish notification when a visible target steps through an ink portal with unseen exit. */
    public void markPortalVanish(UUID enemyId, long now) {
        TrackedEnemy t = trackedEnemies.get(enemyId);
        if (t != null) {
            t.lostSightAtTick = now;
            t.vanishReason = VanishReason.PORTAL;
        }
    }

    /** Immediately drops pursuit memory for an enemy (e.g., stop-loss triggered or target confirmed dead). */
    public void abandonPursuit(UUID enemyId) {
        trackedEnemies.remove(enemyId);
        if (enemyId != null && enemyId.equals(aimedTargetId)) {
            aimedTargetId = null;
        }
    }

    /**
     * Checks mandatory stop-loss conditions that abort lost-sight pursuit BEFORE the search timer expires:
     * 1. Entering enemy tower range without allied minions
     * 2. Multiple enemies missing while isolated in enemy half
     * 3. Low HP / urgent own-structure threat
     */
    public boolean shouldStopLossPursuit(AiObservation selfObs, TrackedEnemy target) {
        if (selfObs == null || target == null) return true;
        if (target.vanishReason == VanishReason.PORTAL) return true;
        // Condition 3: low HP
        double hpCut = selfObs.self().role().isFrontline() ? 0.30 : 0.38;
        if (selfObs.self().hpRatio() < hpCut) return true;

        // Condition 1: target last known inside enemy tower range with no allied minions tanking
        for (var obj : selfObs.objectives()) {
            if (!obj.isTower() || obj.faction() == selfObs.self().faction()) continue;
            double r = obj.towerRange() > 0 ? obj.towerRange() : 10.5;
            if (target.lastKnownPos.distanceToSqr(obj.pos()) <= r * r) {
                boolean hasAlliedMinion = false;
                for (var m : selfObs.objectives()) {
                    if (m.isMinion() && m.faction() == selfObs.self().faction()
                            && m.pos().distanceToSqr(obj.pos()) <= r * r) {
                        hasAlliedMinion = true;
                        break;
                    }
                }
                if (!hasAlliedMinion) return true;
            }
        }

        // Condition 2: isolated in enemy half while >= 2 enemies are missing
        Vec3 ownBase = selfObs.arena().ownCrystal();
        Vec3 enemyBase = selfObs.arena().enemyCrystal();
        boolean inEnemyHalf = selfObs.self().pos().distanceToSqr(enemyBase)
                < selfObs.self().pos().distanceToSqr(ownBase);
        if (inEnemyHalf) {
            int visibleEnemyCount = 0;
            for (TrackedEnemy te : trackedEnemies.values()) {
                if (te.isCurrentlyVisible()) visibleEnemyCount++;
            }
            int missing = Math.max(0, selfObs.arena().aliveEnemyHeroCount() - visibleEnemyCount);
            boolean allyNearby = false;
            for (var ally : selfObs.allies()) {
                if (ally.alive() && ally.pos().distanceToSqr(selfObs.self().pos()) <= 196.0) {
                    allyNearby = true;
                    break;
                }
            }
            if (missing >= 2 && !allyNearby) return true;
        }
        return false;
    }

    /** Latest legally available observation snapshot (may be null during initial reaction ticks). */
    public AiObservation latestAvailable() {
        return latestAvailable;
    }

    public long latestAppliedObsTick() {
        return latestAppliedObsTick;
    }

    public Collection<TrackedEnemy> trackedEnemies() {
        return trackedEnemies.values();
    }

    public TrackedEnemy trackedEnemy(UUID id) {
        return id == null ? null : trackedEnemies.get(id);
    }

    public record AimAngles(float yaw, float pitch) {}

    /**
     * Computes target yaw/pitch with initial Gaussian acquisition error (drawn once per target
     * acquisition) and smooth exponential convergence, respecting difficulty-based lead prediction.
     */
    public AimAngles computeAim(UUID targetId, Vec3 eyePos, Vec3 targetPoint, Vec3 targetVel, double projectileSpeedPerTick) {
        if (targetId != null && !targetId.equals(aimedTargetId)) {
            aimedTargetId = targetId;
            aimYawErrorDeg = clampError(rng.nextGaussian() * profile.initialAimSigmaDeg());
            aimPitchErrorDeg = clampError(rng.nextGaussian() * (profile.initialAimSigmaDeg() * 0.45));
        } else if (targetId == null) {
            aimedTargetId = null;
            aimYawErrorDeg = 0.0;
            aimPitchErrorDeg = 0.0;
        }

        Vec3 aimPoint = targetPoint;
        // Normal & Hard apply linear lead prediction based on last legally available velocity; Easy aims directly.
        if (difficulty != AiDifficulty.EASY && targetVel != null && projectileSpeedPerTick > 0.1) {
            double dist = eyePos.distanceTo(targetPoint);
            double leadFactor = difficulty == AiDifficulty.HARD ? 0.95 : 0.70;
            double flightTicks = Math.min(20.0, dist / projectileSpeedPerTick) * leadFactor;
            aimPoint = targetPoint.add(targetVel.scale(flightTicks));
        }

        Vec3 d = aimPoint.subtract(eyePos);
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        float baseYaw = (float) (Mth.atan2(d.z, d.x) * (180.0 / Math.PI)) - 90.0f;
        float basePitch = (float) (-(Mth.atan2(d.y, Math.max(1.0E-4, horiz)) * (180.0 / Math.PI)));
        float finalYaw = Mth.wrapDegrees(baseYaw + (float) aimYawErrorDeg);
        float finalPitch = Mth.clamp(basePitch + (float) aimPitchErrorDeg, -85.0f, 85.0f);
        return new AimAngles(finalYaw, finalPitch);
    }

    private int sampleDelayTicks() {
        int span = Math.max(0, profile.maxDelayTicks() - profile.minDelayTicks());
        return profile.minDelayTicks() + (span == 0 ? 0 : rng.nextInt(span + 1));
    }

    private double clampError(double err) {
        double cap = profile.initialAimSigmaDeg() * 2.5;
        return Mth.clamp(err, -cap, cap);
    }
}
