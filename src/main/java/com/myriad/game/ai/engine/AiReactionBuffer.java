package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Three-tier reaction delay queue, smooth decaying aim offset, and lost-sight memory.
 *
 * <p>Preserves strict monotonic timestamp ordering and deterministic frozen lost-sight tracking
 * whenever enemies are absent from the ingested observation.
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
                case EASY -> new DifficultyProfile(8, 12, 5.0, 7.0, 20, 50, 12, 15.0f);
                case NORMAL -> new DifficultyProfile(5, 7, 2.4, 4.0, 35, 90, 45, 28.0f);
                case HARD -> new DifficultyProfile(3, 4, 1.1, 2.5, 45, 120, 60, 42.0f);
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
        public AiHeroPool.Role role;
        public Vec3 lastKnownPos;
        public Vec3 lastKnownVel;
        public float lastKnownYaw;
        public float lastKnownHp;
        public float lastKnownMaxHp;
        public float lastKnownShield;
        public boolean crowdControlled;
        private long controlledSince;
        private long openingUntil = -1;
        private boolean windingUp;

        /** A possible recovery after a visible release or rapid displacement. No enemy
         * ability IDs, actual cooldowns, facing in fog or guarantees about a recast. */
        public boolean recentOpening(long now) {
            return isCurrentlyVisible() && hasLineOfSight && !windingUp && now >= lastObservedTick && now <= openingUntil;
        }

        private void readOpening(AiObservation.EnemyHeroView next, AiObservation.EnemyCue cue) {
            long dt = next.observedTick() - lastObservedTick;
            if (cue == null || cue.publicLead() < 0 || !cue.visibleToTeam() || !next.lineOfSight()) {
                windingUp = false;
                openingUntil = -1;
                return;
            }
            boolean pose = cue.casting() || cue.drawingBow();
            if (dt <= 0 || dt > 3 || !isCurrentlyVisible() || !hasLineOfSight) openingUntil = -1;
            else {
                double speed2 = next.pos().subtract(lastKnownPos).horizontalDistanceSqr() / (dt * dt);
                if (windingUp && !pose) openingUntil = next.observedTick() + 13;
                if (!next.crowdControlled() && speed2 > .8 * .8 && speed2 < 6 * 6)
                    openingUntil = next.observedTick() + 19;
            }
            windingUp = pose;
        }

        /** Wait only for a short, continuously visible control. No private effect timers. */
        public boolean freshControl(int ticks) {
            return crowdControlled && hasLineOfSight && isCurrentlyVisible() && lastObservedTick - controlledSince < ticks;
        }
        public boolean stealthCapable;
        public boolean hasLineOfSight = true;
        public long lastObservedTick;
        public long lostSightAtTick = -1L;
        public VanishReason vanishReason = VanishReason.NONE;
        public boolean blindCastUsed;
        private int steadyTicks;
        private long lastTurn = -100, weaveUntil = -1;
        private Vec3 heading = Vec3.ZERO;
        private Vec3 recentCenter;

        TrackedEnemy(AiObservation.EnemyHeroView v, AiDifficulty difficulty) {
            this.id = v.id();
            updateFrom(v, difficulty);
        }

        void updateFrom(AiObservation.EnemyHeroView v, AiDifficulty difficulty) {
            this.characterId = v.characterId();
            this.role = v.role();
            // Client-controlled walking is not reliably encoded in a server player's velocity.
            // Estimate it only between adjacent visible positions, never across a blink or a gap.
            long dt = v.observedTick() - lastObservedTick;
            Vec3 velocity = v.velocity();
            if (lastKnownPos != null && hasLineOfSight && v.lineOfSight() && isCurrentlyVisible() && dt > 0 && dt <= 3) {
                Vec3 measured = v.pos().subtract(lastKnownPos).scale(1.0 / dt);
                if (difficulty != AiDifficulty.EASY && measured.horizontalDistanceSqr() < .49) {
                    // A travel packet can retain drift after the feet have stopped. Measure
                    // only consecutive visible poses, and forget a weave across a gap.
                    velocity = new Vec3(measured.x, velocity.y, measured.z);
                    double speed2 = measured.horizontalDistanceSqr();
                    if (speed2 > .0016) {
                        double alignment = measured.x * heading.x + measured.z * heading.z;
                        if (alignment < -.35 * Math.sqrt(speed2 * heading.horizontalDistanceSqr())) {
                            if (v.observedTick() - lastTurn <= 14) weaveUntil = v.observedTick() + 13;
                            lastTurn = v.observedTick();
                            steadyTicks = 0;
                        }
                        heading = measured;
                        steadyTicks = Math.min(24, steadyTicks + (int) dt);
                    } else {
                        steadyTicks = 0;
                    }
                    recentCenter = recentCenter == null ? v.pos() : recentCenter.lerp(v.pos(), .16 * dt);
                } else if (measured.horizontalDistanceSqr() > 1.0e-5 && measured.horizontalDistanceSqr() < 0.49) {
                    velocity = new Vec3(measured.x, velocity.y, measured.z);
                } else resetMotion(v.pos());
            } else {
                resetMotion(v.pos());
            }
            this.lastKnownPos = v.pos();
            this.lastKnownVel = velocity;
            this.lastKnownYaw = v.yaw();
            this.lastKnownHp = v.health();
            this.lastKnownMaxHp = v.maxHealth();
            this.lastKnownShield = v.shield();
            if (!crowdControlled || !hasLineOfSight || !isCurrentlyVisible() || dt > 3)
                controlledSince = v.observedTick();
            this.crowdControlled = v.crowdControlled();
            this.stealthCapable = v.stealthCapable();
            this.hasLineOfSight = v.lineOfSight();
            this.lastObservedTick = v.observedTick();
            this.lostSightAtTick = -1L;
            this.vanishReason = VanishReason.NONE;
            this.blindCastUsed = false;
        }

        private void resetMotion(Vec3 pos) {
            recentCenter = pos;
            heading = Vec3.ZERO;
            steadyTicks = 0;
            lastTurn = -100;
            weaveUntil = -1;
        }

        /** A repeated left-right juke is poor evidence of a long run in either direction. */
        public Vec3 lead(double ticks, double limit, AiDifficulty difficulty) {
            if (difficulty != AiDifficulty.EASY && lastObservedTick <= weaveUntil && steadyTicks < 9
                    && recentCenter != null && recentCenter.distanceToSqr(lastKnownPos) < 4) {
                return recentCenter.subtract(lastKnownPos).multiply(1, 0, 1)
                        .scale(difficulty == AiDifficulty.HARD ? .95 : .6);
            }
            double speed = lastKnownVel.horizontalDistance();
            if (speed < .001) return Vec3.ZERO;
            return lastKnownVel.multiply(1, 0, 1).scale(Math.min(ticks, limit / speed));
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
    private final Random perceptionRng;
    private final double errorDecay;
    private long clock = Long.MIN_VALUE;
    private long lastAimTick = Long.MIN_VALUE;
    private long nextDelaySample = Long.MIN_VALUE;
    private int delayTicks;
    private final ArrayDeque<DelayedSnapshot> pending = new ArrayDeque<>();
    private final Map<UUID, TrackedEnemy> trackedEnemies = new LinkedHashMap<>();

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
        this.perceptionRng = new Random(seed ^ 0x54734e52L);
        this.errorDecay = Math.pow(0.5, 1.0 / profile.aimHalfLifeTicks());
    }

    public AiDifficulty difficulty() { return difficulty; }
    public DifficultyProfile profile() { return profile; }
    public Random rng() { return rng; }

    /** Clears transient combat memory & aim state on death or recovery. */
    public void resetForNewLife() {
        pending.clear();
        clock = lastAimTick = nextDelaySample = Long.MIN_VALUE;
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
        // Attention varies in short bouts. Independent per-frame rolls bias toward the minimum
        // (a later observation overtakes its predecessor) and produce alternating skips and stalls.
        if (now >= nextDelaySample) {
            int requested = sampleDelayTicks();
            delayTicks = nextDelaySample == Long.MIN_VALUE ? requested
                    : delayTicks + Integer.signum(requested - delayTicks);
            nextDelaySample = now + 8 + perceptionRng.nextInt(13);
        }
        long availableAt = raw.tick() + delayTicks;
        pending.addLast(new DelayedSnapshot(raw.tick(), availableAt, raw));
        flushAvailable(now);
    }

    /** Flushes any queued snapshots that have become legally available at {@code now}. */
    public void flushAvailable(long now) {
        if (now < clock) return;
        if (aimedTargetId != null && now > clock) {
            double decay = now == clock + 1 ? errorDecay : Math.pow(errorDecay, (double) now - clock);
            aimYawErrorDeg *= decay;
            aimPitchErrorDeg *= decay;
        }
        clock = now;
        Iterator<DelayedSnapshot> it = pending.iterator();
        while (it.hasNext()) {
            DelayedSnapshot ds = it.next();
            if (ds.availableAtTick <= now) {
                it.remove();
                if (ds.observedTick > latestAppliedObsTick) {
                    latestAppliedObsTick = ds.observedTick;
                    latestAvailable = ds.observation;
                    applyEnemyUpdates(ds.observation, now);
                }
            }
        }
    }

    private void applyEnemyUpdates(AiObservation obs, long now) {
        for (var e : obs.visibleEnemies()) {
            TrackedEnemy existing = trackedEnemies.get(e.id());
            if (existing == null) {
                var first = new TrackedEnemy(e, difficulty);
                if (difficulty == AiDifficulty.HARD) first.readOpening(e, obs.cueFor(e.id()));
                trackedEnemies.put(e.id(), first);
            } else {
                if (e.id().equals(aimedTargetId) && (!existing.isCurrentlyVisible()
                        || (!existing.hasLineOfSight && e.lineOfSight()))) aimedTargetId = null;
                if (difficulty == AiDifficulty.HARD) existing.readOpening(e, obs.cueFor(e.id()));
                existing.updateFrom(e, difficulty);
            }
        }
        Iterator<Map.Entry<UUID, TrackedEnemy>> it = trackedEnemies.entrySet().iterator();
        while (it.hasNext()) {
            TrackedEnemy t = it.next().getValue();
            boolean seen = false;
            for (var e : obs.visibleEnemies()) {
                if (e.id().equals(t.id)) {
                    seen = true;
                    break;
                }
            }
            if (seen) continue;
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
        if ("xuanchen".equals(t.characterId) && t.lastKnownPos.distanceTo(obs.self().pos()) > 6.0) {
            return VanishReason.PORTAL;
        }
        if (t.stealthCapable && t.lastKnownPos.distanceToSqr(obs.self().pos()) <= 144.0) {
            return VanishReason.STEALTH;
        }
        return VanishReason.BRUSH_OR_CORNER;
    }

    public void markPortalVanish(UUID enemyId, long now) {
        TrackedEnemy t = trackedEnemies.get(enemyId);
        if (t != null) {
            t.lostSightAtTick = now;
            t.vanishReason = VanishReason.PORTAL;
        }
    }

    public void abandonPursuit(UUID enemyId) {
        trackedEnemies.remove(enemyId);
        if (enemyId != null && enemyId.equals(aimedTargetId)) {
            aimedTargetId = null;
        }
    }

    public boolean shouldStopLossPursuit(AiObservation selfObs, TrackedEnemy target) {
        if (selfObs == null || target == null) return true;
        if (target.vanishReason == VanishReason.PORTAL) return true;
        double hpCut = selfObs.self().role().isFrontline() ? 0.25 : 0.34;
        if (selfObs.self().hpRatio() < hpCut) return true;

        if (AiTerritorySafety.isInForbiddenEnemyTerritory(selfObs, target.lastKnownPos)) return true;
        if (AiTerritorySafety.isUnderUnescortedEnemyDefense(selfObs, target.lastKnownPos, 0.0)) return true;

        Vec3 ownBase = selfObs.arena().ownCrystal();
        Vec3 enemyBase = selfObs.arena().enemyCrystal();
        if (ownBase == null || enemyBase == null) return false;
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

    /** Predict from delayed motion only. Losing contact or looking elsewhere costs reacquisition time. */
    public AimAngles computeAim(UUID targetId, Vec3 eyePos, Vec3 targetPoint, Vec3 targetVel, double projectileSpeedPerTick) {
        if (targetId != null && (!targetId.equals(aimedTargetId) || clock - lastAimTick > 5)) {
            aimedTargetId = targetId;
            aimYawErrorDeg = clampError(rng.nextGaussian() * profile.initialAimSigmaDeg());
            aimPitchErrorDeg = clampError(rng.nextGaussian() * (profile.initialAimSigmaDeg() * 0.40));
        } else if (targetId == null) {
            aimedTargetId = null;
            aimYawErrorDeg = 0.0;
            aimPitchErrorDeg = 0.0;
        }

        lastAimTick = clock;
        Vec3 aimPoint = predictedAimPoint(targetId, eyePos, targetPoint, targetVel, projectileSpeedPerTick);
        Vec3 d = aimPoint.subtract(eyePos);
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        float baseYaw = (float) (Mth.atan2(d.z, d.x) * (180.0 / Math.PI)) - 90.0f;
        float basePitch = (float) (-(Mth.atan2(d.y, Math.max(1.0E-4, horiz)) * (180.0 / Math.PI)));
        float finalYaw = Mth.wrapDegrees(baseYaw + (float) aimYawErrorDeg);
        float finalPitch = Mth.clamp(basePitch + (float) aimPitchErrorDeg, -85.0f, 85.0f);
        return new AimAngles(finalYaw, finalPitch);
    }

    /** Same interception used for attack alignment, without sampling or changing aim error. */
    public Vec3 predictedAimPoint(UUID targetId, Vec3 eyePos, Vec3 targetPoint, Vec3 targetVel, double projectileSpeedPerTick) {
        Vec3 aimPoint = targetPoint;
        TrackedEnemy track = trackedEnemy(targetId);
        if (targetVel != null && projectileSpeedPerTick > 0.1 && (track == null || track.isCurrentlyVisible())) {
            double dist = eyePos.distanceTo(targetPoint);
            double age = track == null ? 0 : Mth.clamp(clock - track.lastObservedTick, 0, profile.maxDelayTicks());
            // Motion is applied after combat input. A human can anticipate a steady strafe, but not
            // a fresh reversal. Bound lead on knockback and do not double-extrapolate a blind shot.
            double factor = switch (difficulty) {
                case EASY -> 0.25;
                case NORMAL -> track != null && track.steadyTicks >= 5 ? .88 : .70;
                case HARD -> .97;
            };
            double speed = targetVel.horizontalDistance();
            if (speed > 0.001) {
                double flight = dist / projectileSpeedPerTick;
                boolean measured = track != null && difficulty != AiDifficulty.EASY && targetVel.equals(track.lastKnownVel);
                if (measured && speed < .55 && projectileSpeedPerTick > speed * 1.5) {
                    // Intercept a receding/closing runner at launch rather than firing at
                    // the range from several ticks ago. Keep knockback and blind fire bounded.
                    Vec3 v = targetVel.multiply(1, 0, 1);
                    Vec3 displacement = targetPoint.subtract(eyePos).add(v.scale(age + 1));
                    double a = projectileSpeedPerTick * projectileSpeedPerTick - speed * speed;
                    double b = displacement.dot(v);
                    flight = (b + Math.sqrt(b * b + a * displacement.lengthSqr())) / a;
                }
                double ticks = Math.min(18.0, flight + age + 1) * factor;
                double limit = difficulty == AiDifficulty.HARD ? 5.0 : 3.5;
                if (measured) aimPoint = targetPoint.add(track.lead(ticks, limit, difficulty));
                else {
                    double lead = Math.min(ticks, limit / speed);
                    aimPoint = targetPoint.add(targetVel.x * lead, 0, targetVel.z * lead);
                }
            }
        }
        return aimPoint;
    }

    private int sampleDelayTicks() {
        int span = Math.max(0, profile.maxDelayTicks() - profile.minDelayTicks());
        return profile.minDelayTicks() + (span == 0 ? 0 : perceptionRng.nextInt(span + 1));
    }

    private double clampError(double err) {
        double cap = profile.initialAimSigmaDeg() * 2.2;
        return Mth.clamp(err, -cap, cap);
    }
}
