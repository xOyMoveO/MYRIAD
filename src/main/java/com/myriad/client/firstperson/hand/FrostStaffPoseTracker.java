package com.myriad.client.firstperson.hand;

import com.myriad.character.ability.StaffHandCues;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared local and visible-observer pose tracker for Hanze (霜部·寒泽, {@code shuangbing}).
 * Strictly read-only presentation state: drives first-person kinematics ({@link FrostStaffView}),
 * third-person skeletal rig & wrist mount ({@link FrostStaffHeldView}), and orbital crystal/ribbon
 * garb linkage ({@link com.myriad.client.render.HeroGarbRenderer}) from a single monotonic clock.
 */
public final class FrostStaffPoseTracker {
    public static final double INSPECT_TICKS = 72.0;
    /** Visual-only hit-stop duration on confirmed frost shatter / heavy impact (<= 150 ms). */
    public static final double HITSTOP_TICKS = 1.40;
    private static final double MICRO_ACTIVE_MIN = 0.19;

    public record GarbDirective(
            float chargeWeight,
            float lanceWeight,
            float barrierWeight,
            float ultWeight,
            float inspectWeight,
            float burstWeight,
            float sprintWeight) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f, 0f);
    }

    public record Snapshot(
            Move move,
            double actionProgress,
            double rawActionProgress,
            double actionAgeTicks,
            double chargeProgress,
            double inspectProgress,
            float sprintBlend,
            float microWeight,
            double hitStopPulse,
            float walkPos,
            float walkSpeed,
            float pitchDeg,
            double clockTicks,
            GarbDirective garb) {

        public boolean active() {
            return (move != null && actionProgress >= 0.0 && actionProgress < 1.0)
                    || (inspectProgress >= 0.0 && inspectProgress < 1.0);
        }

        public boolean aiming() {
            return move == Move.LINE_READY || move == Move.MOON_READY || move == Move.FOLLOW_READY;
        }

        public boolean holding() {
            return move == Move.IAI_GUARD;
        }
    }

    public static final class Track {
        private Move move;
        private double actionStart = Double.NEGATIVE_INFINITY;
        private double actionDuration = 1.0;
        private float actionRate = 1.0f;
        private boolean holdMove;
        private double chargeValue;
        private double chargePrevValue;
        private double chargeSampleTime = Double.NEGATIVE_INFINITY;
        private double holdUntil = Double.NEGATIVE_INFINITY;

        private double inspectStart = Double.NEGATIVE_INFINITY;
        private long newestPayloadStamp = Long.MIN_VALUE;
        private long newestCueStamp = Long.MIN_VALUE;
        private int basicCombo = -1;
        private double lastBasicTime = Double.NEGATIVE_INFINITY;

        // Stale-receipt fence for confirmed shatter / heavy impact hit-stop.
        private long staleReceiptFence = Long.MIN_VALUE;
        private long pendingReceiptStamp = Long.MIN_VALUE;
        private double hitStopStart = Double.NEGATIVE_INFINITY;

        // Smooth continuous visual blends.
        private double lastClock = Double.NaN;
        private float sprintBlend;
        private float microWeight = 1.0f;
        private float lastWalkPos;
        private float lastWalkSpeed;
        private float lastPitchDeg;

        public void reset() {
            move = null;
            actionStart = Double.NEGATIVE_INFINITY;
            actionDuration = 1.0;
            actionRate = 1.0f;
            holdMove = false;
            chargeValue = 0.0;
            chargePrevValue = 0.0;
            chargeSampleTime = Double.NEGATIVE_INFINITY;
            holdUntil = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            newestPayloadStamp = Long.MIN_VALUE;
            newestCueStamp = Long.MIN_VALUE;
            basicCombo = -1;
            lastBasicTime = Double.NEGATIVE_INFINITY;
            staleReceiptFence = Long.MIN_VALUE;
            pendingReceiptStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            lastClock = Double.NaN;
            sprintBlend = 0f;
            microWeight = 1.0f;
        }

        public void interrupt(double now) {
            if (move != null || Double.isFinite(inspectStart)) {
                staleReceiptFence = Math.max(staleReceiptFence, newestPayloadStamp);
            }
            move = null;
            holdMove = false;
            actionStart = Double.NEGATIVE_INFINITY;
            holdUntil = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            pendingReceiptStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
        }

        public void receivePose(Move incoming, long stamp, double now, int durationTicks, float progress, float rate) {
            if (incoming == null || !Double.isFinite(now)) return;
            if (incoming == Move.MARK_TICK) {
                receiveImpactReceipt(stamp, now);
                return;
            }
            if (stamp < newestPayloadStamp) return;
            newestPayloadStamp = stamp;

            if (incoming == Move.RELAX) {
                if (holdMove) {
                    move = null;
                    holdMove = false;
                    actionStart = Double.NEGATIVE_INFINITY;
                    holdUntil = Double.NEGATIVE_INFINITY;
                }
                return;
            }

            if (isHoldMove(incoming)) {
                boolean same = move == incoming && holdMove && now < holdUntil;
                inspectStart = Double.NEGATIVE_INFINITY;
                double clamped = Math.clamp(progress, 0.0, 1.0);
                if (same) {
                    chargePrevValue = currentCharge(now);
                    chargeValue = Math.max(chargeValue, clamped);
                    chargeSampleTime = now;
                    holdUntil = now + Math.max(10.0, durationTicks + 6.0);
                    actionRate = Math.max(0.15f, rate);
                } else {
                    staleReceiptFence = Math.max(staleReceiptFence, stamp - 1);
                    pendingReceiptStamp = Long.MIN_VALUE;
                    hitStopStart = Double.NEGATIVE_INFINITY;
                    move = incoming;
                    holdMove = true;
                    actionStart = now;
                    actionDuration = Math.max(6.0, durationTicks);
                    actionRate = Math.max(0.15f, rate);
                    chargePrevValue = clamped;
                    chargeValue = clamped;
                    chargeSampleTime = now;
                    holdUntil = now + (incoming == Move.IAI_GUARD ? Math.max(24.0, durationTicks + 10.0) : 120.0);
                }
                return;
            }

            // Active release move: fence previous swing receipts and interrupt inspect cleanly.
            staleReceiptFence = Math.max(staleReceiptFence, stamp - 1);
            pendingReceiptStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            holdMove = false;
            move = incoming;
            actionStart = now;
            actionDuration = Math.max(4.0, durationFor(incoming, durationTicks));
            actionRate = Math.max(0.15f, rate);
        }

        /** Compat bridge for StaffHandCues (aim selection refresh, charge progress ticks, basic/skill fallback). */
        public void receiveCue(int ability, int signal, long stamp, double now, int life, double value, double cooldown) {
            if (!Double.isFinite(now)) return;
            if (stamp < newestCueStamp) return;
            newestCueStamp = stamp;

            if (signal == StaffHandCues.STOP) {
                if (holdMove) {
                    move = null;
                    holdMove = false;
                    actionStart = Double.NEGATIVE_INFINITY;
                    holdUntil = Double.NEGATIVE_INFINITY;
                }
                return;
            }
            if (signal == StaffHandCues.AIM) {
                Move aimMove = switch (ability) {
                    case 3 -> Move.LINE_READY;
                    case 4 -> Move.MOON_READY;
                    case 6 -> Move.FOLLOW_READY;
                    default -> null;
                };
                if (aimMove != null) {
                    inspectStart = Double.NEGATIVE_INFINITY;
                    if (move != aimMove || !holdMove) {
                        move = aimMove;
                        holdMove = true;
                        actionStart = now;
                        actionDuration = 12.0;
                    }
                    holdUntil = now + Math.max(8.0, life + 2.0);
                }
                return;
            }
            if (signal == StaffHandCues.HOLD && ability == 4) {
                inspectStart = Double.NEGATIVE_INFINITY;
                double clamped = Math.clamp(value, 0.0, 1.0);
                if (move != Move.IAI_GUARD || !holdMove) {
                    move = Move.IAI_GUARD;
                    holdMove = true;
                    actionStart = now;
                    actionDuration = 17.0;
                    chargePrevValue = clamped;
                } else {
                    chargePrevValue = currentCharge(now);
                }
                chargeValue = clamped;
                chargeSampleTime = now;
                holdUntil = now + Math.max(8.0, life + 3.0);
                return;
            }
            // If WeaponPosePayload already started this exact move within the same tick, do not double-restart.
            if (move != null && !holdMove && Math.abs(now - actionStart) < 1.25) return;

            if (signal == StaffHandCues.BASIC) {
                basicCombo = (now - lastBasicTime > Math.max(22.0, cooldown * 1.6)) ? 0 : (basicCombo + 1) % 3;
                lastBasicTime = now;
                Move m = switch (basicCombo) {
                    case 1 -> Move.SECOND;
                    case 2 -> Move.THIRD;
                    default -> Move.FIRST;
                };
                receivePose(m, stamp, now, 9, 0f, 1f);
                return;
            }
            Move mapped = switch (ability) {
                case 2 -> switch ((int) Math.clamp(value, 0, 2)) {
                    case 1 -> Move.BOUNDARY;
                    case 2 -> Move.CLEAVE;
                    default -> Move.NEEDLE;
                };
                case 3 -> Move.IAI_RISE;
                case 4 -> Move.FINAL;
                case 5 -> Move.PURSUE;
                case 6 -> Move.IAI_SWEEP;
                case 7 -> Move.DOME;
                default -> null;
            };
            if (mapped != null) {
                receivePose(mapped, stamp, now, (int) durationFor(mapped, life), 0f, 1f);
            }
        }

        public void receiveImpactReceipt(long stamp, double now) {
            if (!Double.isFinite(now) || stamp <= staleReceiptFence) return;
            if (move == null || holdMove || !supportsHitStop(move)) return;
            double raw = rawProgress(now);
            if (raw < 0.0 || raw > contactClose(move)) {
                staleReceiptFence = Math.max(staleReceiptFence, stamp);
                return;
            }
            if (raw >= contactOpen(move)) {
                activateHitStop(stamp, now);
            } else {
                pendingReceiptStamp = Math.max(pendingReceiptStamp, stamp);
            }
        }

        private void activateHitStop(long stamp, double now) {
            staleReceiptFence = Math.max(staleReceiptFence, stamp);
            pendingReceiptStamp = Long.MIN_VALUE;
            hitStopStart = now;
        }

        public boolean startInspect(double now) {
            if (!Double.isFinite(now)) return false;
            if (isActionActive(now) || isInspecting(now)) return false;
            inspectStart = now;
            return true;
        }

        public void cancelInspect() {
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public boolean isInspecting(double now) {
            return Double.isFinite(now) && Double.isFinite(inspectStart)
                    && now >= inspectStart && now < inspectStart + INSPECT_TICKS
                    && !isActionActive(now);
        }

        private boolean isActionActive(double now) {
            if (move == null || !Double.isFinite(actionStart)) return false;
            if (holdMove) return now >= actionStart && now < holdUntil;
            return now >= actionStart && rawProgress(now) < 1.0;
        }

        private double rawProgress(double now) {
            if (move == null || !Double.isFinite(actionStart)) return -1.0;
            if (holdMove) return now < holdUntil ? Math.clamp((now - actionStart) / Math.max(1.0, actionDuration), 0.0, 1.0) : 1.0;
            return (now - actionStart) * actionRate / Math.max(1.0, actionDuration);
        }

        private double currentCharge(double now) {
            if (move != Move.IAI_GUARD) return 0.0;
            double interp = chargePrevValue + (chargeValue - chargePrevValue)
                    * Math.clamp((now - chargeSampleTime) * 0.5, 0.0, 1.0);
            double fallback = Math.clamp((now - actionStart) * actionRate / Math.max(1.0, actionDuration), 0.0, 1.0);
            return Math.max(interp, fallback * 0.92);
        }

        /** Single-frame idempotent sampling: repeated queries at the same {@code now} return identical snapshots. */
        public Snapshot sample(double now, boolean sprinting, float walkPos, float walkSpeed, float pitchDeg) {
            if (!Double.isFinite(now)) now = 0.0;
            double dt = Double.isNaN(lastClock) ? 0.0 : Math.clamp(now - lastClock, 0.0, 4.0);
            if (dt > 1e-6 || Double.isNaN(lastClock)) {
                lastClock = now;
                lastWalkPos = walkPos;
                lastWalkSpeed = walkSpeed;
                lastPitchDeg = pitchDeg;
                // Sprint cancels inspect cleanly.
                if (sprinting && isInspecting(now)) {
                    inspectStart = Double.NEGATIVE_INFINITY;
                }
                if (move != null && !isActionActive(now)) {
                    move = null;
                    holdMove = false;
                    pendingReceiptStamp = Long.MIN_VALUE;
                }
                if (Double.isFinite(inspectStart) && now >= inspectStart + INSPECT_TICKS) {
                    inspectStart = Double.NEGATIVE_INFINITY;
                }
                float sprintTarget = (sprinting && !isActionActive(now) && !isInspecting(now)) ? 1f : 0f;
                float alphaSprint = dt <= 0.0 ? 1f : (float) (1.0 - Math.exp(-dt * 0.42));
                sprintBlend += (sprintTarget - sprintBlend) * alphaSprint;

                float microTarget = (isActionActive(now) || isInspecting(now)) ? (float) MICRO_ACTIVE_MIN : 1.0f;
                float alphaMicro = dt <= 0.0 ? 1f : (float) (1.0 - Math.exp(-dt * 0.55));
                microWeight += (microTarget - microWeight) * alphaMicro;
            }

            // Promote held early receipt once contact window opens.
            if (pendingReceiptStamp > staleReceiptFence && move != null && !holdMove && supportsHitStop(move)) {
                double raw = rawProgress(now);
                if (raw >= contactOpen(move) && raw <= contactClose(move)) {
                    activateHitStop(pendingReceiptStamp, now);
                } else if (raw > contactClose(move)) {
                    staleReceiptFence = Math.max(staleReceiptFence, pendingReceiptStamp);
                    pendingReceiptStamp = Long.MIN_VALUE;
                }
            }

            Move activeMove = isActionActive(now) ? move : null;
            double raw = activeMove != null ? rawProgress(now) : -1.0;
            double hitStopPulse = 0.0;
            double warped = raw;
            if (activeMove != null && !holdMove && Double.isFinite(hitStopStart)) {
                double hAge = now - hitStopStart;
                if (hAge >= 0.0 && hAge < HITSTOP_TICKS) {
                    double hu = hAge / HITSTOP_TICKS;
                    // Immediate frame-0 impact pulse.
                    hitStopPulse = Math.sin(Math.PI * (0.12 + 0.88 * hu));
                    double freezeAt = Math.clamp((hitStopStart - actionStart) * actionRate / Math.max(1.0, actionDuration), 0.0, 0.95);
                    warped = freezeAt + (raw - freezeAt) * 0.14;
                } else if (hAge >= HITSTOP_TICKS) {
                    double shift = HITSTOP_TICKS * 0.86 * actionRate / Math.max(1.0, actionDuration);
                    warped = Math.clamp(raw - shift * Math.max(0.0, 1.0 - (hAge - HITSTOP_TICKS) * 0.25), 0.0, 1.0);
                }
            }

            double chargeProg = activeMove == Move.IAI_GUARD ? currentCharge(now) : 0.0;
            double inspectProg = isInspecting(now) ? Math.clamp((now - inspectStart) / INSPECT_TICKS, 0.0, 1.0) : -1.0;
            double ageTicks = activeMove != null ? Math.max(0.0, now - actionStart) : -1.0;

            GarbDirective garb = computeGarb(activeMove, warped, chargeProg, inspectProg, sprintBlend, hitStopPulse);
            return new Snapshot(
                    activeMove, warped, raw, ageTicks, chargeProg, inspectProg,
                    sprintBlend, microWeight, hitStopPulse,
                    lastWalkPos, lastWalkSpeed, lastPitchDeg, now, garb);
        }

        private static GarbDirective computeGarb(
                Move m, double t, double chargeProg, double inspectProg, float sprint, double hitPulse) {
            float charge = 0f, lance = 0f, barrier = 0f, ult = 0f, insp = 0f, burst = (float) hitPulse * 0.65f;
            if (m != null && t >= 0.0 && t <= 1.0) {
                float env = (float) Math.sin(Math.PI * Math.clamp(t, 0.0, 1.0));
                switch (m) {
                    case MOON_READY -> charge = 0.32f;
                    case IAI_GUARD -> charge = (float) (0.35 + 0.65 * chargeProg);
                    case FINAL -> {
                        burst = Math.max(burst, env);
                        ult = 0.45f * env;
                    }
                    case NEEDLE, BOUNDARY -> lance = 0.55f * env;
                    case CLEAVE, PURSUE -> {
                        lance = env;
                        burst = Math.max(burst, 0.55f * env);
                    }
                    case LINE_READY -> barrier = 0.35f;
                    case IAI_RISE -> barrier = env;
                    case FOLLOW_READY -> ult = 0.40f;
                    case IAI_SWEEP -> ult = env;
                    case RECAST_LIFT -> {
                        ult = env;
                        burst = Math.max(burst, env);
                    }
                    case DOME -> {
                        barrier = env;
                        ult = 0.85f * env;
                        burst = Math.max(burst, 0.70f * env);
                    }
                    default -> {}
                }
            }
            if (inspectProg >= 0.0 && inspectProg <= 1.0) {
                insp = (float) Math.sin(Math.PI * inspectProg);
            }
            return new GarbDirective(charge, lance, barrier, ult, insp, Math.clamp(burst, 0f, 1f), sprint);
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private FrostStaffPoseTracker() {}

    public static boolean isHoldMove(Move m) {
        return m == Move.LINE_READY || m == Move.MOON_READY || m == Move.FOLLOW_READY || m == Move.IAI_GUARD;
    }

    public static boolean supportsHitStop(Move m) {
        return m == Move.CLEAVE || m == Move.FINAL || m == Move.PURSUE || m == Move.RECAST_LIFT || m == Move.DOME;
    }

    public static double contactOpen(Move m) {
        return switch (m) {
            case CLEAVE -> 0.24;
            case FINAL -> 0.16;
            case PURSUE -> 0.20;
            case RECAST_LIFT -> 0.18;
            case DOME -> 0.20;
            default -> 0.18;
        };
    }

    public static double contactClose(Move m) {
        return switch (m) {
            case CLEAVE -> 0.62;
            case FINAL -> 0.58;
            case PURSUE -> 0.60;
            case RECAST_LIFT -> 0.58;
            case DOME -> 0.60;
            default -> 0.55;
        };
    }

    public static double durationFor(Move m, int serverDuration) {
        return switch (m) {
            case FIRST -> 8.0;
            case SECOND -> 8.5;
            case THIRD -> 9.5;
            case NEEDLE -> 6.0;
            case BOUNDARY -> 6.2;
            case CLEAVE -> 11.0;
            case IAI_RISE -> 12.0;
            case FINAL -> 13.0;
            case PURSUE -> 12.0;
            case IAI_SWEEP -> 13.5;
            case RECAST_LIFT -> 11.5;
            case DOME -> 14.5;
            default -> Math.max(6.0, serverDuration);
        };
    }

    public static Track getOrCreate(int entityId) {
        return TRACKS.computeIfAbsent(entityId, ignored -> new Track());
    }

    public static Track peek(int entityId) {
        return TRACKS.get(entityId);
    }

    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        if (p == null || actor == null) return;
        double now = actor.tickCount;
        getOrCreate(actor.getId()).receivePose(p.move(), p.started(), now, p.duration(), p.progress(), p.rate());
    }

    public static void receiveCue(AbilityVfxPayload cue, LivingEntity actor) {
        if (cue == null || actor == null || cue.theme() != StaffHandCues.FROST) return;
        getOrCreate(actor.getId()).receiveCue(
                cue.variant(), (int) cue.angle(), cue.started(),
                actor.tickCount, cue.life(), cue.radius(),
                ClientDataHolder.magicBulletCooldownMax());
    }

    public static Snapshot sampleActor(LivingEntity actor, float partialTick) {
        double now = actor.tickCount + partialTick;
        float walkPos = actor.walkAnimation.position(partialTick);
        float walkSpeed = actor.walkAnimation.speed(partialTick);
        return getOrCreate(actor.getId()).sample(now, actor.isSprinting(), walkPos, walkSpeed, actor.getXRot());
    }

    public static GarbDirective garbFor(LivingEntity actor, float partialTick) {
        if (actor == null) return GarbDirective.NEUTRAL;
        Track t = TRACKS.get(actor.getId());
        if (t == null) {
            return actor.isSprinting()
                    ? new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f, 1f)
                    : GarbDirective.NEUTRAL;
        }
        return sampleActor(actor, partialTick).garb();
    }

    public static void clearOwner(int entityId) {
        TRACKS.remove(entityId);
    }

    public static void resetAll() {
        TRACKS.clear();
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        TRACKS.entrySet().removeIf(e -> {
            var ent = mc.level.getEntity(e.getKey());
            if (!(ent instanceof LivingEntity living) || !living.isAlive() || living.isRemoved() || living.isSpectator()) {
                return true;
            }
            return !living.getMainHandItem().is(ModItems.SHUANGBING.get());
        });
    }
}
