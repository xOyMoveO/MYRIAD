package com.myriad.client.firstperson.blade;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Per-entity, frame-idempotent state tracker for Chixiao (破军·赤霄 / {@code chixiao_blade}).
 *
 * <p>Consumes owner-only {@link WarSpiritHandCues} cues, public {@link WeaponPosePayload} frames,
 * public theme-8 {@link AbilityVfxPayload} cues (for third-person observers), and verified basic
 * contact stamps (for hit-stop with stale-receipt fencing). Never alters gameplay state.
 */
public final class WarBladePoseTracker {
    public static final double INSPECT_DURATION = 64.0;
    public static final double HIT_STOP_TICKS = 1.45; // 72.5 ms (< 150 ms ceiling)
    public static final double CONTACT_OPEN = 0.08;
    public static final double CONTACT_CLOSE = 0.54;
    private static final double BLEND_TICKS = 2.6;
    private static final double INSPECT_CANCEL_TICKS = 3.2;

    public enum Action {
        NONE(0.0, false, false),
        BASIC_1(13.6, false, true),
        BASIC_2(13.6, false, true),
        BASIC_3(15.4, false, true),
        Q_WINDUP(14.0, true, false),
        Q_CLEAVE(10.2, false, false),
        W_DASH(9.0, true, false),
        W_STOMP(8.5, false, false),
        EA_BRACE(18.0, true, false),
        EA_COUNTER(10.8, false, false),
        EB_WAVE(10.2, false, false),
        RA_AIM(14.0, true, false),
        RA_LEAP(16.0, true, false),
        RA_LAND(11.0, false, false),
        RB_ROAR(12.0, false, false);

        public final double duration;
        public final boolean sustained;
        public final boolean basic;

        Action(double duration, boolean sustained, boolean basic) {
            this.duration = duration;
            this.sustained = sustained;
            this.basic = basic;
        }
    }

    public record Snapshot(
            Action action,
            double actionProgress,
            double actionAge,
            Action previousAction,
            double previousProgress,
            double blendAlpha,
            double sprintWeight,
            double warGodWeight,
            int valorSegments,
            double leapProgress,
            double hitStopWeight,
            double microWeight,
            double inspectProgress,
            double inspectCancelFromProgress,
            double inspectCancelAlpha,
            float walkPos,
            float walkSpeed,
            double clockTicks,
            double unscaledTicks) {

        public boolean active() {
            return action != Action.NONE;
        }

        public boolean warGod() {
            return warGodWeight > 0.05;
        }
    }

    public record GarbDirective(
            float bannerPitchBoost,
            float bannerRollKick,
            float tassetFlare,
            float pauldronLift,
            float wingSpread,
            float inspectGlow) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f);
    }

    public static final class Track {
        private Action action = Action.NONE;
        private double actionStart = Double.NEGATIVE_INFINITY;
        private double actionDuration = 8.0;
        private double actionExpires = Double.NEGATIVE_INFINITY;
        private int activeSkillVariant = -1;

        private Action previousAction = Action.NONE;
        private double previousProgress = 0.0;
        private double blendStart = Double.NEGATIVE_INFINITY;

        private int comboIndex = -1;
        private double lastBasicAt = Double.NEGATIVE_INFINITY;
        private boolean lastSwinging = false;

        // Stale-receipt hit-stop fence (visual time warp only).
        private double hitStopStart = Double.NEGATIVE_INFINITY;
        private double hitStopAccumulated = 0.0;
        private boolean hitStopUsedThisStroke = false;
        private long latestContactStamp = Long.MIN_VALUE;
        private long pendingContactStamp = Long.MIN_VALUE;

        // Inspect state & smooth cancellation.
        private double inspectStart = Double.NEGATIVE_INFINITY;
        private double inspectCancelFrom = 0.0;
        private double inspectCancelStart = Double.NEGATIVE_INFINITY;

        // Smooth continuous posture weights (frame-idempotent monotonic update).
        private double sprintWeight = 0.0;
        private double warGodWeight = 0.0;
        private double leapProgress = 0.0;
        private double lastSmoothAt = Double.NEGATIVE_INFINITY;
        private int valorSegments = 0;
        private float walkPos = 0f;
        private float walkSpeed = 0f;
        private long lastCueStarted = Long.MIN_VALUE;
        private long lastPoseStarted = Long.MIN_VALUE;

        public void reset() {
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionDuration = 8.0;
            actionExpires = Double.NEGATIVE_INFINITY;
            activeSkillVariant = -1;
            previousAction = Action.NONE;
            previousProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            comboIndex = -1;
            lastBasicAt = Double.NEGATIVE_INFINITY;
            lastSwinging = false;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccumulated = 0.0;
            hitStopUsedThisStroke = false;
            latestContactStamp = Long.MIN_VALUE;
            pendingContactStamp = Long.MIN_VALUE;
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectCancelFrom = 0.0;
            inspectCancelStart = Double.NEGATIVE_INFINITY;
            sprintWeight = 0.0;
            warGodWeight = 0.0;
            leapProgress = 0.0;
            lastSmoothAt = Double.NEGATIVE_INFINITY;
            valorSegments = 0;
            walkPos = 0f;
            walkSpeed = 0f;
            lastCueStarted = Long.MIN_VALUE;
            lastPoseStarted = Long.MIN_VALUE;
        }

        public void abort(double now) {
            if (isInspecting(now)) {
                cancelInspect(now);
            }
            if (action != Action.NONE) {
                capturePrevious(now);
                action = Action.NONE;
                actionExpires = now;
                activeSkillVariant = -1;
            }
            raiseFence(Long.MAX_VALUE / 4);
            comboIndex = -1;
            lastBasicAt = Double.NEGATIVE_INFINITY;
            resetHitStop();
        }

        public void cancelSkill(int variant, double now) {
            if (activeSkillVariant == variant && action != Action.NONE) {
                capturePrevious(now);
                action = Action.NONE;
                actionExpires = now;
                activeSkillVariant = -1;
                resetHitStop();
            }
        }

        public boolean startInspect(double now) {
            if (!Double.isFinite(now) || isActiveAt(now) || isInspecting(now)) return false;
            inspectStart = now;
            inspectCancelStart = Double.NEGATIVE_INFINITY;
            return true;
        }

        public boolean isInspecting(double now) {
            return Double.isFinite(now) && Double.isFinite(inspectStart)
                    && now >= inspectStart - 1.0 && now < inspectStart + INSPECT_DURATION;
        }

        public void cancelInspect(double now) {
            if (!isInspecting(now)) return;
            inspectCancelFrom = Math.clamp((now - inspectStart) / INSPECT_DURATION, 0.0, 1.0);
            inspectCancelStart = now;
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public Action triggerBasic(double now, double attackDelayTicks) {
            double cadence = Double.isFinite(attackDelayTicks) ? Math.clamp(attackDelayTicks, 8.0, 28.0) : 14.0;
            double window = Math.max(18.0, Math.min(42.0, cadence + 14.0));
            comboIndex = (now - lastBasicAt > window) ? 0 : (comboIndex + 1) % 3;
            lastBasicAt = now;
            Action next = switch (comboIndex) {
                case 0 -> Action.BASIC_1;
                case 1 -> Action.BASIC_2;
                default -> Action.BASIC_3;
            };
            double scale = Math.clamp(cadence / 14.0, 0.86, 1.35);
            double dur = Math.clamp(next.duration * scale, 11.5, 22.0);
            beginAction(next, 0, now, dur, now + dur);
            return next;
        }

        public void beginAction(Action next, int variant, double now, double duration, double expires) {
            if (isInspecting(now)) {
                inspectStart = Double.NEGATIVE_INFINITY;
                inspectCancelStart = Double.NEGATIVE_INFINITY;
            }
            capturePrevious(now);
            raiseFenceForTransition();
            action = next;
            activeSkillVariant = variant;
            actionStart = now;
            actionDuration = Math.max(2.0, duration);
            actionExpires = expires;
            resetHitStop();
        }

        public void updateSustained(Action next, int variant, double now, double expires, double extraParam) {
            if (isInspecting(now)) {
                inspectStart = Double.NEGATIVE_INFINITY;
                inspectCancelStart = Double.NEGATIVE_INFINITY;
            }
            if (next == Action.RA_LEAP) {
                leapProgress = Math.clamp(extraParam, 0.0, 1.0);
            }
            if (action != next || !isActiveAt(now)) {
                capturePrevious(now);
                raiseFenceForTransition();
                action = next;
                activeSkillVariant = variant;
                actionStart = now;
                actionDuration = next.duration;
                resetHitStop();
            }
            actionExpires = Math.max(actionExpires, expires);
        }

        public void releaseSustained(int variant, double now) {
            if (action != Action.NONE && action.sustained && (variant < 0 || activeSkillVariant == variant)) {
                capturePrevious(now);
                action = Action.NONE;
                actionExpires = now;
                activeSkillVariant = -1;
            }
        }

        /** Records a verified melee basic contact receipt (server tick stamp). */
        public boolean receiveBasicContact(double now, long stamp) {
            if (stamp <= latestContactStamp) return false;
            if (action == Action.NONE || !action.basic || !isActiveAt(now)) {
                latestContactStamp = Math.max(latestContactStamp, stamp);
                return false;
            }
            double rawAge = Math.max(0.0, now - actionStart);
            double p = Math.clamp(rawAge / Math.max(1.0, actionDuration), 0.0, 1.0);
            if (p > CONTACT_CLOSE || hitStopUsedThisStroke) {
                latestContactStamp = Math.max(latestContactStamp, stamp);
                return false;
            }
            if (p < CONTACT_OPEN) {
                pendingContactStamp = Math.max(pendingContactStamp, stamp);
                return false;
            }
            latestContactStamp = stamp;
            pendingContactStamp = Long.MIN_VALUE;
            hitStopUsedThisStroke = true;
            hitStopStart = now;
            return true;
        }

        public void syncExternalState(int valorSegs, boolean warGod, float walkP, float walkS) {
            this.valorSegments = Math.clamp(valorSegs, 0, 4);
            this.walkPos = walkP;
            this.walkSpeed = Math.clamp(walkS, 0f, 1.5f);
            this.warGodFlag = warGod;
        }

        private boolean warGodFlag = false;

        public void setWarGodFlag(boolean warGod) {
            this.warGodFlag = warGod;
        }

        public void setValorSegments(int segments) {
            this.valorSegments = Math.clamp(segments, 0, 4);
        }

        public void observeRemoteSwing(boolean swinging, double now) {
            if (swinging && !lastSwinging) {
                if (action == Action.NONE || action.basic || !isActiveAt(now)) {
                    triggerBasic(now, 13.0);
                }
            }
            lastSwinging = swinging;
        }

        private void capturePrevious(double now) {
            if (action != Action.NONE && isActiveAt(now)) {
                previousAction = action;
                previousProgress = currentProgress(now);
                blendStart = now;
            } else {
                previousAction = Action.NONE;
                previousProgress = 0.0;
                blendStart = now;
            }
        }

        private void raiseFenceForTransition() {
            if (pendingContactStamp > latestContactStamp) {
                latestContactStamp = pendingContactStamp;
            }
            pendingContactStamp = Long.MIN_VALUE;
        }

        private void raiseFence(long floorStamp) {
            if (pendingContactStamp > latestContactStamp) {
                latestContactStamp = pendingContactStamp;
            }
            pendingContactStamp = Long.MIN_VALUE;
            if (floorStamp > latestContactStamp && latestContactStamp != Long.MIN_VALUE) {
                latestContactStamp = Math.max(latestContactStamp, latestContactStamp + 1);
            }
        }

        private void resetHitStop() {
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccumulated = 0.0;
            hitStopUsedThisStroke = false;
            pendingContactStamp = Long.MIN_VALUE;
        }

        private boolean isActiveAt(double now) {
            if (action == Action.NONE) return false;
            if (action.sustained) return now < actionExpires;
            double maxSpan = actionDuration + (hitStopUsedThisStroke ? HIT_STOP_TICKS : 0.0);
            return now >= actionStart - 1.0 && now < actionStart + maxSpan;
        }

        private double hitStopOffset(double now) {
            double extra = 0.0;
            if (Double.isFinite(hitStopStart) && now >= hitStopStart) {
                double dt = Math.min(HIT_STOP_TICKS, now - hitStopStart);
                extra = dt * 0.86;
            }
            return hitStopAccumulated + extra;
        }

        private double currentProgress(double now) {
            if (action == Action.NONE) return 0.0;
            double warpedAge = Math.max(0.0, now - actionStart - hitStopOffset(now));
            return Math.clamp(warpedAge / Math.max(1.0, actionDuration), 0.0, 1.0);
        }

        public Snapshot sample(double now, boolean sprinting, boolean stunned) {
            if (stunned) {
                abort(now);
            }

            // Retire completed action cleanly with smooth exit blend.
            if (action != Action.NONE && !isActiveAt(now)) {
                if (action.basic && !hitStopUsedThisStroke) {
                    raiseFenceForTransition();
                }
                previousAction = action;
                previousProgress = action.sustained ? currentProgress(now) : 1.0;
                blendStart = now;
                action = Action.NONE;
                activeSkillVariant = -1;
                resetHitStop();
            }

            // Consume early contact receipt once basic stroke enters [CONTACT_OPEN, CONTACT_CLOSE].
            if (action.basic && !hitStopUsedThisStroke && pendingContactStamp > latestContactStamp) {
                double rawP = Math.clamp((now - actionStart) / Math.max(1.0, actionDuration), 0.0, 1.0);
                if (rawP >= CONTACT_OPEN && rawP <= CONTACT_CLOSE) {
                    latestContactStamp = pendingContactStamp;
                    pendingContactStamp = Long.MIN_VALUE;
                    hitStopUsedThisStroke = true;
                    hitStopStart = now;
                } else if (rawP > CONTACT_CLOSE) {
                    latestContactStamp = pendingContactStamp;
                    pendingContactStamp = Long.MIN_VALUE;
                }
            }

            // Retire finished hit-stop into accumulated visual offset.
            if (Double.isFinite(hitStopStart) && now >= hitStopStart + HIT_STOP_TICKS) {
                hitStopAccumulated += HIT_STOP_TICKS * 0.86;
                hitStopStart = Double.NEGATIVE_INFINITY;
            }

            // Frame-idempotent monotonic smoothing for sprint & War God form weights.
            if (!Double.isFinite(lastSmoothAt)) {
                lastSmoothAt = now;
                sprintWeight = (sprinting && action == Action.NONE) ? 1.0 : 0.0;
                warGodWeight = warGodFlag ? 1.0 : 0.0;
            } else if (now > lastSmoothAt + 1e-6) {
                double dt = Math.min(2.5, now - lastSmoothAt);
                lastSmoothAt = now;
                double targetSprint = (sprinting && action == Action.NONE && !isInspecting(now)) ? 1.0 : 0.0;
                double sprintRate = targetSprint > sprintWeight ? 0.58 : 0.68;
                sprintWeight += (targetSprint - sprintWeight) * (1.0 - Math.exp(-dt * sprintRate));
                if (sprintWeight < 1e-4) sprintWeight = 0.0;
                if (sprintWeight > 1.0 - 1e-4) sprintWeight = 1.0;

                double targetWarGod = (warGodFlag || action == Action.RB_ROAR) ? 1.0 : 0.0;
                warGodWeight += (targetWarGod - warGodWeight) * (1.0 - Math.exp(-dt * 0.28));
                if (warGodWeight < 1e-4) warGodWeight = 0.0;
                if (warGodWeight > 1.0 - 1e-4) warGodWeight = 1.0;
            }

            // Retire finished inspect cleanly.
            if (Double.isFinite(inspectStart) && now >= inspectStart + INSPECT_DURATION) {
                inspectStart = Double.NEGATIVE_INFINITY;
            }

            double inspectProg = isInspecting(now)
                    ? Math.clamp((now - inspectStart) / INSPECT_DURATION, 0.0, 1.0)
                    : -1.0;

            double inspectCancelAlpha = 1.0;
            if (Double.isFinite(inspectCancelStart)) {
                double ca = Math.clamp((now - inspectCancelStart) / INSPECT_CANCEL_TICKS, 0.0, 1.0);
                if (ca >= 1.0) {
                    inspectCancelStart = Double.NEGATIVE_INFINITY;
                } else {
                    inspectCancelAlpha = smooth(ca);
                }
            }

            double blendAlpha = 1.0;
            if (Double.isFinite(blendStart)) {
                double span = (action == Action.NONE) ? BLEND_TICKS + 0.8 : BLEND_TICKS;
                double ba = Math.clamp((now - blendStart) / span, 0.0, 1.0);
                if (ba >= 1.0) {
                    blendStart = Double.NEGATIVE_INFINITY;
                    if (action == Action.NONE) previousAction = Action.NONE;
                } else {
                    blendAlpha = smooth(ba);
                }
            }

            double hitStopWeight = 0.0;
            if (Double.isFinite(hitStopStart) && now >= hitStopStart && now < hitStopStart + HIT_STOP_TICKS) {
                double hu = (now - hitStopStart) / HIT_STOP_TICKS;
                hitStopWeight = Math.cos(Math.PI * 0.5 * hu);
            }

            double actionAge = action == Action.NONE ? 0.0 : Math.max(0.0, now - actionStart - hitStopOffset(now));
            double actionProg = action == Action.NONE ? 0.0 : Math.clamp(actionAge / Math.max(1.0, actionDuration), 0.0, 1.0);
            double microWeight = action != Action.NONE ? 0.19 : (inspectProg >= 0.0 ? 0.26 : 1.0);
            double visualClock = now - hitStopOffset(now);

            return new Snapshot(
                    action, actionProg, actionAge,
                    previousAction, previousProgress, blendAlpha,
                    sprintWeight, warGodWeight, valorSegments, leapProgress,
                    hitStopWeight, microWeight,
                    inspectProg, inspectCancelFrom, inspectCancelAlpha,
                    walkPos, walkSpeed, visualClock, now);
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private WarBladePoseTracker() {}

    public static Track getOrCreate(int entityId) {
        return TRACKS.computeIfAbsent(entityId, ignored -> new Track());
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
        TRACKS.entrySet().removeIf(e -> {
            var ent = mc.level.getEntity(e.getKey());
            return !(ent instanceof LivingEntity living)
                    || !living.isAlive()
                    || living.isRemoved()
                    || !living.getMainHandItem().is(ModItems.CHIXIAO_BLADE.get());
        });
    }

    public static void cancelSkill(int entityId, int variant, double now) {
        var t = TRACKS.get(entityId);
        if (t != null) t.cancelSkill(variant, now);
    }

    /** Handles owner-only {@link WarSpiritHandCues} packets for Chixiao (theme 8). */
    public static Action receiveLegacyCue(AbilityVfxPayload cue, LivingEntity actor) {
        if (cue == null || actor == null || cue.theme() != WarSpiritHandCues.WAR) return Action.NONE;
        var t = getOrCreate(actor.getId());
        if (cue.started() < t.lastCueStarted) return Action.NONE;
        t.lastCueStarted = cue.started();
        double now = actor.tickCount;
        int signal = (int) cue.angle();
        int variant = cue.variant();
        int life = Math.max(4, cue.life());

        return switch (signal) {
            case WarSpiritHandCues.BASIC -> Action.NONE; // Local input owns basic timing.
            case WarSpiritHandCues.STOP -> {
                t.releaseSustained(variant, now);
                yield Action.NONE;
            }
            case WarSpiritHandCues.HOLD -> {
                Action target = variant == 2 ? Action.Q_WINDUP : Action.EA_BRACE;
                t.updateSustained(target, variant, now, now + life, cue.radius());
                yield target;
            }
            case WarSpiritHandCues.AIM -> {
                t.updateSustained(Action.RA_AIM, variant, now, now + Math.max(8, life), 0.0);
                yield Action.RA_AIM;
            }
            case WarSpiritHandCues.MOVE, WarSpiritHandCues.RETURN -> {
                Action target = variant == 6 ? Action.RA_LEAP : Action.W_DASH;
                t.updateSustained(target, variant, now, now + Math.max(8, life), cue.radius());
                yield target;
            }
            case WarSpiritHandCues.CAST -> {
                Action target = switch (variant) {
                    case 2 -> Action.Q_CLEAVE;
                    case 5 -> Action.EB_WAVE;
                    case 7 -> Action.RB_ROAR;
                    default -> Action.NONE;
                };
                if (target != Action.NONE) {
                    t.beginAction(target, variant, now, target.duration, now + target.duration);
                }
                yield target;
            }
            case WarSpiritHandCues.FOLLOW -> {
                t.beginAction(Action.EA_COUNTER, 4, now, Action.EA_COUNTER.duration, now + Action.EA_COUNTER.duration);
                yield Action.EA_COUNTER;
            }
            case WarSpiritHandCues.FINISH -> {
                Action target = variant == 6 ? Action.RA_LAND : Action.W_STOMP;
                t.beginAction(target, variant, now, target.duration, now + target.duration);
                yield target;
            }
            default -> Action.NONE;
        };
    }

    /** Handles public {@link WeaponPosePayload} frames (Q windup/cleave/relax). */
    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        if (p == null || actor == null) return;
        var t = getOrCreate(actor.getId());
        if (p.started() < t.lastPoseStarted) return;
        t.lastPoseStarted = p.started();
        double now = actor.tickCount;
        switch (p.move()) {
            case CLEAVE_READY -> t.updateSustained(Action.Q_WINDUP, 2, now, now + Math.max(6, p.duration() + 2), p.progress());
            case CLEAVE -> t.beginAction(Action.Q_CLEAVE, 2, now, Action.Q_CLEAVE.duration, now + Action.Q_CLEAVE.duration);
            case RELAX -> t.releaseSustained(2, now);
            default -> {}
        }
    }

    /**
     * Observes public theme-8 world VFX packets so remote/third-person observers also see full
     * W / E-A / E-B / R-A / R-B skeletal stances without modifying any network protocol.
     */
    public static void observeWorldVfx(AbilityVfxPayload p, LivingEntity actor) {
        if (p == null || actor == null || p.personal() || p.theme() != WarSpiritHandCues.WAR) return;
        var mc = Minecraft.getInstance();
        // Local player already receives exact owner-only WarSpiritHandCues for every skill.
        if (mc != null && actor == mc.player) return;
        var t = getOrCreate(actor.getId());
        double now = actor.tickCount;
        int variant = p.variant();
        int kind = p.kind();
        switch (variant) {
            case 2 -> {
                if (kind == AbilityVfxGeometry.CHARGE) {
                    t.updateSustained(Action.Q_WINDUP, 2, now, now + Math.max(5, p.life()), 0.0);
                } else if (kind == AbilityVfxGeometry.ARC) {
                    t.beginAction(Action.Q_CLEAVE, 2, now, Action.Q_CLEAVE.duration, now + Action.Q_CLEAVE.duration);
                }
            }
            case 3 -> {
                if (kind == AbilityVfxGeometry.BURST) {
                    t.beginAction(Action.W_STOMP, 3, now, Action.W_STOMP.duration, now + Action.W_STOMP.duration);
                } else if (kind == AbilityVfxGeometry.SEAL && p.radius() < 1.5f) {
                    t.updateSustained(Action.W_DASH, 3, now, now + 8.0, 0.0);
                }
            }
            case 4 -> {
                if (kind == AbilityVfxGeometry.CHARGE) {
                    t.updateSustained(Action.EA_BRACE, 4, now, now + Math.max(6, p.life() + 2), 0.0);
                } else if (kind == AbilityVfxGeometry.ARC || kind == AbilityVfxGeometry.BEAM) {
                    t.beginAction(Action.EA_COUNTER, 4, now, Action.EA_COUNTER.duration, now + Action.EA_COUNTER.duration);
                }
            }
            case 5 -> {
                if (kind == AbilityVfxGeometry.ARC) {
                    t.beginAction(Action.EB_WAVE, 5, now, Action.EB_WAVE.duration, now + Action.EB_WAVE.duration);
                }
            }
            case 6 -> {
                if (kind == AbilityVfxGeometry.SEAL && p.radius() > 0.1f) {
                    double prog = Math.clamp(p.radius() / 4.5, 0.0, 1.0);
                    t.updateSustained(Action.RA_LEAP, 6, now, now + 8.0, prog);
                } else if (kind == AbilityVfxGeometry.BURST) {
                    t.beginAction(Action.RA_LAND, 6, now, Action.RA_LAND.duration, now + Action.RA_LAND.duration);
                }
            }
            case 7 -> {
                if (kind == AbilityVfxGeometry.SEAL && p.angle() >= 350f) {
                    t.beginAction(Action.RB_ROAR, 7, now, Action.RB_ROAR.duration, now + Action.RB_ROAR.duration);
                } else if (kind == AbilityVfxGeometry.ARC) {
                    t.triggerBasic(now, 12.0);
                }
            }
            default -> {}
        }
    }

    public static void syncLocal(LivingEntity actor) {
        if (actor == null) return;
        var t = getOrCreate(actor.getId());
        int valor = ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR);
        boolean warGod = ClientDataHolder.buffTicks(ChixiaoValor.BUFF_UB_FORM) > 0;
        t.syncExternalState(
                ChixiaoValor.inlaySegments(valor),
                warGod,
                actor.walkAnimation.position(),
                actor.walkAnimation.speed());
    }

    public static Snapshot sample(LivingEntity actor, float partial) {
        var t = getOrCreate(actor.getId());
        var mc = Minecraft.getInstance();
        boolean local = mc != null && actor == mc.player;
        if (local) {
            syncLocal(actor);
            // Fallback for F5 third-person swings triggered outside AttackInput (e.g., synthetic swing packets).
            if (!mc.options.getCameraType().isFirstPerson()) {
                boolean freshBasic = t.action.basic && t.isActiveAt(actor.tickCount + partial)
                        && (actor.tickCount + partial - t.actionStart) < 3.0;
                if (freshBasic) {
                    t.lastSwinging = actor.isSwinging();
                } else {
                    t.observeRemoteSwing(actor.isSwinging(), actor.tickCount + partial);
                }
            }
        } else {
            var sample = EnemyHealthBars.visible(actor);
            int inlays = sample == null ? 0 : sample.inlays();
            t.syncExternalState(
                    inlays,
                    t.warGodFlag,
                    actor.walkAnimation.position(partial),
                    actor.walkAnimation.speed(partial));
            t.observeRemoteSwing(actor.isSwinging(), actor.tickCount + partial);
        }
        boolean stunned = local && ClientDataHolder.buffTicks("g1_stun") > 0;
        return t.sample(actor.tickCount + partial, actor.isSprinting(), stunned);
    }

    /** Pure-math garb linkage directive driven smoothly by Chixiao's active stance/skill/inspect. */
    public static GarbDirective garbDirective(Snapshot snap) {
        if (snap == null) return GarbDirective.NEUTRAL;
        float sprint = (float) snap.sprintWeight();
        float warGod = (float) snap.warGodWeight();
        float bannerPitch = 0.08f * sprint - 0.08f * warGod;
        float bannerRoll = 0f;
        float tassetFlare = 0.08f * sprint + 0.04f * warGod;
        float pauldronLift = 0.06f * warGod;
        float wingSpread = warGod;
        float inspectGlow = 0f;

        if (snap.active()) {
            double p = snap.actionProgress();
            double pulse = Math.sin(Math.PI * Math.clamp(p, 0.0, 1.0));
            switch (snap.action()) {
                case BASIC_1 -> {
                    bannerRoll -= (float) (0.14 * pulse);
                    tassetFlare += (float) (0.06 * pulse);
                }
                case BASIC_2 -> {
                    bannerRoll += (float) (0.14 * pulse);
                    tassetFlare += (float) (0.06 * pulse);
                }
                case BASIC_3 -> {
                    bannerRoll -= (float) (0.20 * pulse);
                    bannerPitch += (float) (0.08 * pulse);
                    tassetFlare += (float) (0.10 * pulse);
                }
                case Q_WINDUP -> {
                    bannerPitch -= 0.14f;
                    pauldronLift += 0.10f;
                }
                case Q_CLEAVE -> {
                    bannerPitch += (float) (0.18 * pulse);
                    bannerRoll -= (float) (0.16 * pulse);
                    tassetFlare += (float) (0.12 * pulse);
                }
                case W_DASH -> {
                    bannerPitch += 0.26f;
                    tassetFlare += 0.16f;
                }
                case W_STOMP -> {
                    bannerPitch += (float) (0.16 * pulse);
                    tassetFlare += (float) (0.18 * pulse);
                }
                case EA_BRACE -> {
                    bannerPitch -= 0.10f;
                    pauldronLift += 0.16f;
                    tassetFlare += 0.06f;
                }
                case EA_COUNTER -> {
                    bannerRoll += (float) (0.24 * pulse);
                    bannerPitch += (float) (0.14 * pulse);
                    pauldronLift += (float) (0.12 * pulse);
                }
                case EB_WAVE -> {
                    bannerRoll -= (float) (0.18 * pulse);
                    bannerPitch += (float) (0.12 * pulse);
                }
                case RA_AIM -> {
                    bannerPitch -= 0.12f;
                    pauldronLift += 0.10f;
                }
                case RA_LEAP -> {
                    bannerPitch += (float) (0.24 + 0.16 * snap.leapProgress());
                    tassetFlare += 0.16f;
                    pauldronLift += 0.12f;
                }
                case RA_LAND -> {
                    bannerPitch += (float) (0.26 * pulse);
                    tassetFlare += (float) (0.22 * pulse);
                    pauldronLift += (float) (0.14 * pulse);
                }
                case RB_ROAR -> {
                    bannerPitch -= (float) (0.22 * pulse);
                    pauldronLift += (float) (0.20 * pulse);
                    wingSpread = Math.max(wingSpread, (float) (0.5 + 0.5 * pulse));
                }
                case NONE -> {}
            }
        }
        if (snap.inspectProgress() >= 0.0) {
            double iu = snap.inspectProgress();
            double glow = Math.sin(Math.PI * Math.clamp((iu - 0.12) / 0.66, 0.0, 1.0));
            inspectGlow = (float) glow;
            bannerPitch -= 0.05f * inspectGlow;
        }
        return new GarbDirective(bannerPitch, bannerRoll, tassetFlare, pauldronLift, wingSpread, inspectGlow);
    }

    public static GarbDirective garbDirective(LivingEntity actor, float partial) {
        if (actor == null) return GarbDirective.NEUTRAL;
        return garbDirective(sample(actor, partial));
    }

    public static double smooth(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
