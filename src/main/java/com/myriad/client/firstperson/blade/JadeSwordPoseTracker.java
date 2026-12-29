package com.myriad.client.firstperson.blade;

import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.lingyuan.LingyuanHandCues;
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
 * Unified per-entity pose & combat-motion tracker for Lingyuan (御剑宗师·凌渊) holding
 * {@code lingyuan_sword} (归元剑). Drives first-person ({@link JadeSwordView}),
 * third-person ({@link JadeSwordHeldView}), and dynamic garb ({@code HeroGarbRenderer})
 * from a single immutable per-frame {@link Snapshot}.
 */
public final class JadeSwordPoseTracker {
    public enum Action {
        NONE(0.0, false, false, 0.0, 0.0),
        BASIC_1(8.4, false, true, 0.14, 0.56),
        BASIC_2(8.6, false, true, 0.14, 0.58),
        BASIC_3(9.8, false, true, 0.16, 0.60),
        Q_DASH(10.0, true, false, 0.0, 0.0),
        Q_FINISH(7.6, false, false, 0.12, 0.55),
        W_RECALL(10.5, false, false, 0.14, 0.58),
        EA_VOLLEY_0(6.6, false, false, 0.14, 0.56),
        EA_VOLLEY_1(6.6, false, false, 0.14, 0.56),
        EA_VOLLEY_2(7.6, false, false, 0.14, 0.58),
        EB_AIM(12.0, true, false, 0.0, 0.0),
        EB_CAST(9.8, false, false, 0.16, 0.60),
        RA_AIM(12.0, true, false, 0.0, 0.0),
        RA_OPEN(11.5, false, false, 0.16, 0.60),
        RA_CONVERGE(11.0, false, false, 0.14, 0.62),
        RB_GATHER(26.0, true, false, 0.0, 0.0),
        RB_CHOP(7.0, true, false, 0.0, 0.0),
        RB_IMPACT(10.8, false, false, 0.10, 0.64);

        public final double duration;
        public final boolean sustained;
        public final boolean basic;
        public final double contactOpen;
        public final double contactClose;

        Action(double duration, boolean sustained, boolean basic, double contactOpen, double contactClose) {
            this.duration = duration;
            this.sustained = sustained;
            this.basic = basic;
            this.contactOpen = contactOpen;
            this.contactClose = contactClose;
        }
    }

    /** Immutable per-frame presentation snapshot shared by FP, TP, and dynamic garb. */
    public record Snapshot(
            Action action,
            double actionProgress,
            double actionAge,
            double actionStart,
            Action previousAction,
            double previousProgress,
            double blendAlpha,
            double sprintWeight,
            double microWeight,
            double inspectProgress,
            double inspectStart,
            double hitStopWeight,
            double contactPulse,
            double contactAge,
            double clockTicks,
            float walkPos,
            float walkSpeed,
            int fieldSwords,
            int swordQi,
            boolean pbReady,
            boolean uaCap,
            boolean shielded) {
        public boolean active() {
            return action != Action.NONE || inspectProgress >= 0.0;
        }
    }

    /** Read-only garb modulation consumed by {@code HeroGarbRenderer.renderLingyuan}. */
    public record GarbDirective(
            float swordDrive,
            float fanSpread,
            float guardOrbit,
            float gatherLift,
            float chopDrop,
            float convergePull,
            float inspectBlend) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f, 0f);
    }

    /** Hit-stop duration <= 150 ms (1.25 ticks = 62.5 ms). */
    public static final double HITSTOP_TICKS = 1.25;
    public static final double INSPECT_TICKS = 76.0;
    public static final double ACTION_BLEND_TICKS = 1.85;
    public static final double MICRO_ACTIVE_FLOOR = 0.19;

    public static final class Track {
        Action action = Action.NONE;
        double actionStart = Double.NEGATIVE_INFINITY;
        double actionDuration = 8.4;
        double actionExpires = Double.NEGATIVE_INFINITY;
        double sustainedProgress = 0.0;
        double sustainedPrevProgress = 0.0;
        double sustainedSampledAt = Double.NEGATIVE_INFINITY;
        double sustainedRate = 1.0;

        Action prevAction = Action.NONE;
        double prevProgress = 0.0;
        double blendStart = Double.NEGATIVE_INFINITY;

        int basicCombo = -1;
        double lastBasicTime = Double.NEGATIVE_INFINITY;
        double lastCueWall = Double.NEGATIVE_INFINITY;
        Action lastCueAction = Action.NONE;
        double lastPayloadWall = Double.NEGATIVE_INFINITY;
        long lastPoseStamp = Long.MIN_VALUE;

        // Stale-receipt fence for hit-stop & contact camera feedback.
        long previousLatestStamp = Long.MIN_VALUE;
        long pendingContactStamp = Long.MIN_VALUE;
        double hitStopStart = Double.NEGATIVE_INFINITY;
        double hitStopFrozenOffset = 0.0;
        double contactStart = Double.NEGATIVE_INFINITY;

        double inspectStart = Double.NEGATIVE_INFINITY;
        double sprintWeight = 0.0;
        double microWeight = 1.0;
        double lastClock = Double.NEGATIVE_INFINITY;

        int fieldSwords = 0;
        int swordQi = 0;
        boolean pbReady = false;
        boolean uaCap = false;
        boolean shielded = false;

        public void clear() {
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionExpires = Double.NEGATIVE_INFINITY;
            sustainedProgress = 0.0;
            sustainedPrevProgress = 0.0;
            sustainedSampledAt = Double.NEGATIVE_INFINITY;
            sustainedRate = 1.0;
            prevAction = Action.NONE;
            prevProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            pendingContactStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopFrozenOffset = 0.0;
            contactStart = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public void advanceMotion(double now, boolean sprinting, boolean actionActive) {
            if (!Double.isFinite(now)) return;
            if (!Double.isFinite(lastClock) || now < lastClock) {
                lastClock = now;
                return;
            }
            double dt = Math.min(2.0, now - lastClock);
            lastClock = now;
            if (dt <= 0.0) return;

            double sprintTarget = (sprinting && !actionActive) ? 1.0 : 0.0;
            double sprintRate = sprinting && !actionActive ? 0.24 : 0.34;
            sprintWeight += (sprintTarget - sprintWeight) * (1.0 - Math.exp(-dt * sprintRate * 2.5));
            if (Math.abs(sprintTarget - sprintWeight) < 1e-4) sprintWeight = sprintTarget;

            double microTarget = actionActive ? MICRO_ACTIVE_FLOOR : 1.0;
            double microRate = actionActive ? 0.42 : 0.22;
            microWeight += (microTarget - microWeight) * (1.0 - Math.exp(-dt * microRate * 2.5));
            if (Math.abs(microTarget - microWeight) < 1e-4) microWeight = microTarget;
        }

        public boolean startInspect(double now) {
            if (!Double.isFinite(now) || isCombatActive(now)) return false;
            if (inspectProgress(now) >= 0.0) return false;
            inspectStart = now;
            return true;
        }

        public void cancelInspect(double now) {
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public boolean isCombatActive(double now) {
            if (action == Action.NONE || !Double.isFinite(now)) return false;
            if (action.sustained) return now < actionExpires;
            return rawWarpedAge(now) < actionDuration;
        }

        public double inspectProgress(double now) {
            if (!Double.isFinite(now) || !Double.isFinite(inspectStart)) return -1.0;
            if (isCombatActive(now)) return -1.0;
            double age = now - inspectStart;
            if (age < 0.0 || age >= INSPECT_TICKS) return -1.0;
            return age / INSPECT_TICKS;
        }

        public void triggerLocalBasic(double now, double cadenceTicks) {
            if (!Double.isFinite(now)) return;
            double resetWindow = Math.max(22.0, cadenceTicks * 1.65);
            basicCombo = (now - lastBasicTime > resetWindow) ? 0 : (basicCombo + 1) % 3;
            lastBasicTime = now;
            Action next = switch (basicCombo) {
                case 0 -> Action.BASIC_1;
                case 1 -> Action.BASIC_2;
                default -> Action.BASIC_3;
            };
            double dur = Math.clamp(cadenceTicks * 0.78, next.duration * 0.88, next.duration * 1.25);
            startAction(next, now, dur, 0.0, 1.0);
        }

        public void startAction(Action next, double now, double duration, double initialProgress, double rate) {
            if (next == null || next == Action.NONE || !Double.isFinite(now)) return;

            if (next.sustained && action == next && now < actionExpires) {
                double curProg = sampleSustainedProgress(now);
                sustainedPrevProgress = curProg;
                sustainedProgress = Math.max(curProg, Math.clamp(initialProgress, 0.0, 1.0));
                sustainedSampledAt = now;
                sustainedRate = Math.max(0.1, rate);
                actionExpires = Math.max(actionExpires, now + Math.max(4.0, duration));
                return;
            }

            // Close any previous contact window and raise stale-receipt fence on new stroke.
            if (action != Action.NONE && isCombatActive(now)) {
                prevAction = action;
                prevProgress = sampleActionProgress(now);
                blendStart = now;
            } else {
                prevAction = Action.NONE;
                prevProgress = 0.0;
                // Smoothly blend out of idle/sprint instead of snapping.
                blendStart = now;
            }

            if (pendingContactStamp > previousLatestStamp) {
                previousLatestStamp = pendingContactStamp;
            }
            pendingContactStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopFrozenOffset = 0.0;
            inspectStart = Double.NEGATIVE_INFINITY;

            action = next;
            actionStart = now;
            actionDuration = Math.max(3.5, duration);
            actionExpires = next.sustained ? now + Math.max(4.0, duration) : now + actionDuration;
            sustainedPrevProgress = Math.clamp(initialProgress, 0.0, 1.0);
            sustainedProgress = sustainedPrevProgress;
            sustainedSampledAt = now;
            sustainedRate = Math.max(0.1, rate);
        }

        public void relax(double now) {
            if (!Double.isFinite(now)) return;
            if (action != Action.NONE && isCombatActive(now)) {
                prevAction = action;
                prevProgress = sampleActionProgress(now);
                blendStart = now;
            }
            if (pendingContactStamp > previousLatestStamp) {
                previousLatestStamp = pendingContactStamp;
            }
            pendingContactStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopFrozenOffset = 0.0;
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionExpires = Double.NEGATIVE_INFINITY;
        }

        /**
         * Authoritative server contact receipt with strict stale-receipt fence.
         * Never triggers hit-stop on a different stroke or after the contact window closes.
         */
        public boolean acceptContact(long serverStamp, double now) {
            if (!Double.isFinite(now)) return false;
            if (serverStamp <= previousLatestStamp) return false;
            if (action == Action.NONE || action.sustained || !isCombatActive(now)) {
                previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
                return false;
            }
            double prog = sampleRawProgress(now);
            if (prog > action.contactClose) {
                previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
                return false;
            }
            if (prog < action.contactOpen) {
                pendingContactStamp = Math.max(pendingContactStamp, serverStamp);
                return true;
            }
            triggerHitStop(serverStamp, now);
            return true;
        }

        private void triggerHitStop(long serverStamp, double now) {
            previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
            pendingContactStamp = Long.MIN_VALUE;
            if (!Double.isFinite(hitStopStart)) {
                hitStopStart = now;
                hitStopFrozenOffset = Math.max(0.0, now - actionStart);
                contactStart = now;
            }
        }

        public void evaluatePendingContact(double now) {
            if (pendingContactStamp == Long.MIN_VALUE || !Double.isFinite(now)) return;
            if (action == Action.NONE || action.sustained || !isCombatActive(now)) {
                previousLatestStamp = Math.max(previousLatestStamp, pendingContactStamp);
                pendingContactStamp = Long.MIN_VALUE;
                return;
            }
            double prog = sampleRawProgress(now);
            if (prog > action.contactClose) {
                previousLatestStamp = Math.max(previousLatestStamp, pendingContactStamp);
                pendingContactStamp = Long.MIN_VALUE;
            } else if (prog >= action.contactOpen) {
                triggerHitStop(pendingContactStamp, now);
            }
        }

        private double rawWarpedAge(double now) {
            if (!Double.isFinite(actionStart) || !Double.isFinite(now)) return 0.0;
            double raw = Math.max(0.0, now - actionStart);
            if (!Double.isFinite(hitStopStart) || now < hitStopStart) return raw;
            double sinceHit = now - hitStopStart;
            if (sinceHit < HITSTOP_TICKS) {
                // Slow visual weapon progress to 14% during hit-stop (62.5 ms) for crisp impact bite.
                return hitStopFrozenOffset + sinceHit * 0.14;
            }
            return hitStopFrozenOffset + HITSTOP_TICKS * 0.14 + (sinceHit - HITSTOP_TICKS);
        }

        private double sampleRawProgress(double now) {
            if (action == Action.NONE || !Double.isFinite(actionStart)) return 0.0;
            return Math.clamp(Math.max(0.0, now - actionStart) / Math.max(1e-3, actionDuration), 0.0, 1.0);
        }

        private double sampleSustainedProgress(double now) {
            if (action == Action.RB_GATHER || action == Action.RB_CHOP) {
                double span = action == Action.RB_CHOP ? 6.0 : 24.0;
                double elapsed = Math.max(0.0, now - sustainedSampledAt);
                double interp = Math.clamp(elapsed / 2.0, 0.0, 1.0);
                double base = sustainedPrevProgress + (sustainedProgress - sustainedPrevProgress) * interp;
                double extrapolated = base + elapsed * sustainedRate / span;
                return Math.clamp(Math.max(base, extrapolated), 0.0, 1.0);
            }
            double age = Math.max(0.0, now - actionStart);
            return Math.clamp(age / Math.max(1.0, actionDuration), 0.0, 1.0);
        }

        public double sampleActionProgress(double now) {
            if (action == Action.NONE || !Double.isFinite(now)) return 0.0;
            if (action.sustained) {
                return now < actionExpires ? sampleSustainedProgress(now) : 1.0;
            }
            return Math.clamp(rawWarpedAge(now) / Math.max(1e-3, actionDuration), 0.0, 1.0);
        }

        /** Read-only frame snapshot (single-frame idempotent: never mutates state). */
        public Snapshot snapshot(double now, float walkPos, float walkSpeed) {
            boolean combat = isCombatActive(now);
            Action activeAct = combat ? action : Action.NONE;
            double actProg = combat ? sampleActionProgress(now) : 0.0;
            double actAge = combat ? Math.max(0.0, rawWarpedAge(now)) : 0.0;

            double blend = 1.0;
            if (Double.isFinite(blendStart) && now >= blendStart) {
                double span = (activeAct == Action.RB_CHOP || activeAct == Action.RB_IMPACT)
                        ? 1.15 : ACTION_BLEND_TICKS;
                double u = Math.clamp((now - blendStart) / span, 0.0, 1.0);
                blend = u * u * (3.0 - 2.0 * u);
            }

            double insp = inspectProgress(now);
            double hsWeight = 0.0;
            if (combat && Double.isFinite(hitStopStart) && now >= hitStopStart && now < hitStopStart + HITSTOP_TICKS) {
                double u = (now - hitStopStart) / HITSTOP_TICKS;
                hsWeight = Math.sin(u * Math.PI);
            }

            double cPulse = 0.0;
            double cAge = -1.0;
            if (Double.isFinite(contactStart) && now >= contactStart && now < contactStart + 6.5) {
                cAge = now - contactStart;
                double u = cAge / 6.5;
                cPulse = Math.pow(1.0 - u, 1.6);
            }

            return new Snapshot(
                    activeAct,
                    actProg,
                    actAge,
                    combat ? actionStart : Double.NaN,
                    prevAction,
                    prevProgress,
                    blend,
                    sprintWeight,
                    microWeight,
                    insp,
                    insp >= 0.0 ? inspectStart : Double.NaN,
                    hsWeight,
                    cPulse,
                    cAge,
                    Double.isFinite(now) ? now : 0.0,
                    walkPos,
                    walkSpeed,
                    fieldSwords,
                    swordQi,
                    pbReady,
                    uaCap,
                    shielded);
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private JadeSwordPoseTracker() {}

    public static Track getOrCreate(int entityId) {
        return TRACKS.computeIfAbsent(entityId, ignored -> new Track());
    }

    public static Track get(int entityId) {
        return TRACKS.get(entityId);
    }

    public static void clearOwner(int entityId) {
        TRACKS.remove(entityId);
    }

    public static void reset() {
        TRACKS.clear();
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null) {
            TRACKS.clear();
            return;
        }
        TRACKS.entrySet().removeIf(entry -> {
            var entity = mc.level.getEntity(entry.getKey());
            return !(entity instanceof LivingEntity living) || !living.isAlive()
                    || !living.getMainHandItem().is(ModItems.LINGYUAN_SWORD.get());
        });
    }

    public static void syncLocal(LivingEntity player) {
        if (player == null) return;
        var track = getOrCreate(player.getId());
        var pd = ClientDataHolder.get();
        track.fieldSwords = pd == null ? 0 : Math.clamp(pd.flyingSwords(), 0, 8);
        track.swordQi = pd == null ? 0 : Math.clamp(pd.swordQi(), 0, 3);
        track.pbReady = ClientDataHolder.buffTicks("g2_lingyuan_pb_ready") > 0;
        track.uaCap = ClientDataHolder.syncedCounter(EmbeddedSwords.UA_CAP_KEY) == 8
                || ClientDataHolder.buffTicks("g2_lingyuan_ua_recast") > 0;
        track.shielded = pd != null && pd.shield() > 0.5f;
    }

    public static void cancelSkill(int entityId, int skillVariant, double now) {
        Track track = TRACKS.get(entityId);
        if (track == null) return;
        boolean matches = switch (skillVariant) {
            case 2 -> track.action == Action.Q_DASH || track.action == Action.Q_FINISH;
            case 5 -> track.action == Action.EB_AIM;
            case 6 -> track.action == Action.RA_AIM;
            case 7 -> track.action == Action.RB_GATHER || track.action == Action.RB_CHOP;
            default -> false;
        };
        if (matches) {
            track.relax(now);
        }
    }

    /** Receive read-only server WeaponPosePayload (broadcast to self + remote observers). */
    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        if (p == null || actor == null || !actor.getMainHandItem().is(ModItems.LINGYUAN_SWORD.get())) return;
        var mc = Minecraft.getInstance();
        double now = actor.tickCount + (mc.getDeltaTracker() != null
                ? mc.getDeltaTracker().getGameTimeDeltaPartialTick(false) : 0.0);
        Track track = getOrCreate(p.owner());
        if (p.started() < track.lastPoseStamp) return;
        track.lastPoseStamp = p.started();
        track.lastPayloadWall = now;

        Move move = p.move();
        if (move == Move.RELAX) {
            track.relax(now);
            return;
        }

        boolean isLocal = mc.player != null && actor.getId() == mc.player.getId();

        // Basic attacks from server: remote observers play the full combo stroke;
        // local player already predicted the stroke on click and uses server receipt for hit-stop!
        if (move == Move.FIRST || move == Move.SECOND || move == Move.THIRD) {
            Action mapped = move == Move.FIRST ? Action.BASIC_1
                    : move == Move.SECOND ? Action.BASIC_2 : Action.BASIC_3;
            if (isLocal && track.action.basic && track.isCombatActive(now) && (now - track.actionStart) < 5.0) {
                track.acceptContact(p.started(), now);
                return;
            }
            track.basicCombo = move == Move.FIRST ? 0 : move == Move.SECOND ? 1 : 2;
            track.lastBasicTime = now;
            track.startAction(mapped, now, Math.max(mapped.duration, p.duration()), 0.0, p.rate());
            track.acceptContact(p.started(), now);
            return;
        }

        Action mapped = mapMove(move);
        if (mapped == Action.NONE) return;
        double dur = p.duration() > 0 ? Math.max(mapped.sustained ? 4.0 : mapped.duration * 0.85, p.duration()) : mapped.duration;
        track.startAction(mapped, now, dur, p.progress(), p.rate());
        if (mapped == Action.RB_IMPACT || mapped == Action.RA_CONVERGE || mapped == Action.W_RECALL) {
            track.contactStart = now;
        }
    }

    /** Fallback bridge for personal LingyuanHandCues (deduplicated against authoritative WeaponPosePayload). */
    public static void receiveLegacyCue(AbilityVfxPayload cue, LivingEntity actor) {
        if (cue == null || actor == null || !LingyuanHandCues.owns(cue)) return;
        var mc = Minecraft.getInstance();
        double now = actor.tickCount + (mc.getDeltaTracker() != null
                ? mc.getDeltaTracker().getGameTimeDeltaPartialTick(false) : 0.0);
        Track track = getOrCreate(actor.getId());
        int phase = (int) cue.angle();

        // Authoritative WeaponPosePayload covers all Lingyuan moves; skip duplicate legacy cues.
        if (Double.isFinite(track.lastPayloadWall) && Math.abs(now - track.lastPayloadWall) < 2.5) {
            return;
        }
        if (phase == LingyuanHandCues.BASIC) {
            if (track.action.basic && track.isCombatActive(now)) {
                track.acceptContact(cue.started(), now);
            }
            return;
        }
        if (phase == LingyuanHandCues.STOP) {
            cancelSkill(actor.getId(), cue.variant(), now);
            return;
        }
        Action mapped = mapLegacy(cue.variant(), phase, (int) cue.radius());
        if (mapped == Action.NONE) return;
        if (mapped == track.lastCueAction && Math.abs(now - track.lastCueWall) < 1.5 && !mapped.sustained) {
            return;
        }
        track.lastCueAction = mapped;
        track.lastCueWall = now;
        double initProg = (mapped == Action.RB_GATHER || mapped == Action.RB_CHOP) ? cue.radius() : 0.0;
        double dur = cue.life() > 0 ? Math.max(mapped.sustained ? 4.0 : mapped.duration * 0.85, cue.life()) : mapped.duration;
        track.startAction(mapped, now, dur, initProg, 1.0);
    }

    public static Action mapMove(Move move) {
        if (move == null) return Action.NONE;
        return switch (move) {
            case FIRST -> Action.BASIC_1;
            case SECOND -> Action.BASIC_2;
            case THIRD -> Action.BASIC_3;
            case IAI_DASH -> Action.Q_DASH;
            case IAI_FINISH -> Action.Q_FINISH;
            case FIELD_SHIELD -> Action.W_RECALL;
            case CANNON_SHOT -> Action.EA_VOLLEY_0;
            case FIXED_SHOT -> Action.EA_VOLLEY_1;
            case MOBILE_SHOT -> Action.EA_VOLLEY_2;
            case LINE_READY -> Action.EB_AIM;
            case LINE -> Action.EB_CAST;
            case FOLLOW_READY -> Action.RA_AIM;
            case FOLLOW -> Action.RA_OPEN;
            case RECAST_LIFT -> Action.RA_CONVERGE;
            case CLEAVE_READY -> Action.RB_GATHER;
            case CLEAVE -> Action.RB_CHOP;
            case FINAL -> Action.RB_IMPACT;
            default -> Action.NONE;
        };
    }

    private static Action mapLegacy(int skill, int phase, int shot) {
        if (phase == LingyuanHandCues.DASH) return Action.Q_DASH;
        if (phase == LingyuanHandCues.FINISH) return Action.Q_FINISH;
        if (phase == LingyuanHandCues.GATHER) return Action.RB_GATHER;
        if (phase == LingyuanHandCues.CHOP) return Action.RB_CHOP;
        if (phase == LingyuanHandCues.IMPACT) return Action.RB_IMPACT;
        if (phase == LingyuanHandCues.AIM) {
            return skill == 5 ? Action.EB_AIM : skill == 6 ? Action.RA_AIM : Action.NONE;
        }
        if (phase == LingyuanHandCues.CAST) {
            return switch (skill) {
                case 3 -> Action.W_RECALL;
                case 4 -> shot == 0 ? Action.EA_VOLLEY_0 : shot == 1 ? Action.EA_VOLLEY_1 : Action.EA_VOLLEY_2;
                case 5 -> Action.EB_CAST;
                case 6 -> Action.RA_OPEN;
                default -> Action.NONE;
            };
        }
        return Action.NONE;
    }

    /** Samples an entity's read-only frame snapshot (used by FP, TP, and Garb). */
    public static Snapshot sampleActor(LivingEntity actor, float partialTick) {
        if (actor == null) {
            return new Snapshot(Action.NONE, 0, 0, Double.NaN, Action.NONE, 0, 1, 0, 1,
                    -1, Double.NaN, 0, 0, -1, 0, 0f, 0f, 0, 0, false, false, false);
        }
        double now = actor.tickCount + partialTick;
        Track track = getOrCreate(actor.getId());
        var mc = Minecraft.getInstance();
        if (mc.player != null && actor.getId() == mc.player.getId()) {
            syncLocal(actor);
        }
        track.evaluatePendingContact(now);
        track.advanceMotion(now, actor.isSprinting(), track.isCombatActive(now) || track.inspectProgress(now) >= 0.0);
        float walkPos = actor.walkAnimation.position(partialTick);
        float walkSpeed = actor.walkAnimation.speed(partialTick);
        return track.snapshot(now, walkPos, walkSpeed);
    }

    /** Read-only garb modulation for {@code HeroGarbRenderer.renderLingyuan}. */
    public static GarbDirective garbFor(LivingEntity actor, float partialTick) {
        if (actor == null) return GarbDirective.NEUTRAL;
        Track track = TRACKS.get(actor.getId());
        if (track == null) return GarbDirective.NEUTRAL;
        double now = actor.tickCount + partialTick;
        Snapshot snap = track.snapshot(now, 0f, 0f);
        return directiveFrom(snap);
    }

    public static GarbDirective directiveFrom(Snapshot snap) {
        if (snap == null) return GarbDirective.NEUTRAL;
        float swordDrive = 0f;
        float fanSpread = 0f;
        float guardOrbit = 0f;
        float gatherLift = 0f;
        float chopDrop = 0f;
        float convergePull = 0f;
        float inspectBlend = 0f;

        if (snap.inspectProgress() >= 0.0) {
            double u = snap.inspectProgress();
            inspectBlend = (float) (Math.sin(Math.clamp(u, 0.0, 1.0) * Math.PI));
            fanSpread = 0.28f * inspectBlend;
        }

        if (snap.action() != Action.NONE) {
            double p = snap.actionProgress();
            float env = (float) Math.sin(Math.clamp(p, 0.0, 1.0) * Math.PI);
            switch (snap.action()) {
                case BASIC_1, BASIC_2, BASIC_3 -> {
                    swordDrive = 0.55f * env;
                    fanSpread = 0.22f * env;
                }
                case Q_DASH -> {
                    swordDrive = 0.92f;
                    fanSpread = 0.35f;
                }
                case Q_FINISH -> {
                    swordDrive = 0.45f * (1f - (float) p);
                }
                case W_RECALL -> {
                    guardOrbit = (float) Math.clamp(env * 1.25f, 0f, 1f);
                    fanSpread = 0.32f * env;
                }
                case EA_VOLLEY_0, EA_VOLLEY_1, EA_VOLLEY_2 -> {
                    swordDrive = 0.78f * env;
                    fanSpread = 0.36f * env;
                }
                case EB_AIM -> {
                    fanSpread = 0.24f;
                }
                case EB_CAST -> {
                    swordDrive = 0.65f * env;
                    fanSpread = 0.40f * env;
                }
                case RA_AIM -> {
                    fanSpread = 0.32f;
                }
                case RA_OPEN -> {
                    fanSpread = 0.58f * env;
                    swordDrive = 0.50f * env;
                }
                case RA_CONVERGE -> {
                    convergePull = env;
                    swordDrive = 0.85f * env;
                }
                case RB_GATHER -> {
                    gatherLift = (float) Math.clamp(0.25 + 0.75 * p, 0.0, 1.0);
                    fanSpread = 0.30f * gatherLift;
                }
                case RB_CHOP -> {
                    gatherLift = (float) Math.clamp(1.0 - p * 1.25, 0.0, 1.0);
                    chopDrop = (float) Math.clamp(p * 1.15, 0.0, 1.0);
                    swordDrive = 1.0f;
                }
                case RB_IMPACT -> {
                    chopDrop = (float) Math.clamp(1.0 - p, 0.0, 1.0);
                    fanSpread = 0.52f * env;
                }
                default -> {}
            }
        }
        return new GarbDirective(swordDrive, fanSpread, guardOrbit, gatherLift, chopDrop, convergePull, inspectBlend);
    }
}
