package com.myriad.client.firstperson.dagger;

import com.myriad.character.skills.yingxiao.DeathMark;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Per-entity camera-agnostic pose state machine for Yingxiao (影刹·夜影) wielding
 * {@code yingxiao_shadow_dagger} (影刺). Drives first-person ({@link ShadowDaggerView}),
 * third-person ({@link ShadowDaggerHeldView}), and dynamic garb ({@code HeroGarbRenderer})
 * from one immutable {@link Snapshot} per render frame.
 */
public final class ShadowDaggerPoseTracker {
    public enum Action {
        IDLE,
        BASIC_1,
        BASIC_2,
        BASIC_3,
        Q_THROW,
        W_VANISH,
        EA_DASH,
        EB_DASH,
        EB_RECAST,
        RA_READY,
        RA_STRIKE,
        RB_SPIN,
        INSPECT
    }

    public record Snapshot(
            Action action,
            double progress,
            Action prevAction,
            double prevProgress,
            double blendAlpha,
            double sprintWeight,
            double sprintEntry,
            double hitStopRemaining,
            double contactShock,
            double clockTicks,
            float walkPos,
            float walkSpeed,
            int clones,
            boolean markActive,
            boolean backstabMark,
            boolean stealthActive,
            boolean recastReady) {

        public boolean active() {
            return action != Action.IDLE;
        }
    }

    /** Dynamic garb linkage consumed by {@code HeroGarbRenderer.renderYingxiao}. */
    public record GarbDirective(
            float cloakBillow,
            float cloakRoll,
            float crestLift,
            float crestSpin,
            float shadowPulse) {

        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f);
    }

    public static final double BASIC_1_TICKS = 8.4;
    public static final double BASIC_2_TICKS = 9.0;
    public static final double BASIC_3_TICKS = 10.6;
    public static final double INSPECT_TICKS = 72.0;
    public static final double ACTION_BLEND_TICKS = 1.65;
    /** Real-time visual hit-stop duration (1.20 ticks = 60 ms <= 150 ms gate). */
    public static final double HIT_STOP_TICKS = 1.20;
    public static final double CONTACT_SHOCK_TICKS = 4.5;
    private static final double COMBO_RESET_GAP_TICKS = 28.0;

    public static final class Track {
        private Action action = Action.IDLE;
        private double actionStart = Double.NEGATIVE_INFINITY;
        private double actionDuration = 1.0;
        private double baseProgress = 0.0;
        private double progressRate = 1.0;
        private boolean sustained = false;

        private Action prevAction = Action.IDLE;
        private double prevProgress = 0.0;
        private double blendStart = Double.NEGATIVE_INFINITY;
        private double sprintEntry = 0.0;

        private int comboStep = 0;
        private double lastBasicTime = Double.NEGATIVE_INFINITY;
        private long lastAttackGameTime = Long.MIN_VALUE;
        private int lastSkillToken = -1;
        private int canceledSkillToken = -1;

        // Authoritative hit-stop & stale-receipt fence (ADR 0009 §6)
        private double hitStopStart = Double.NEGATIVE_INFINITY;
        private double hitStopAccum = 0.0;
        private double hitStopBudget = 0.0;
        private double contactShockStart = Double.NEGATIVE_INFINITY;
        private long latestContactStamp = Long.MIN_VALUE;
        private long pendingContactStamp = Long.MIN_VALUE;

        // Smooth locomotion state
        private double sprintWeight = 0.0;
        private double lastLocomotionTime = Double.NEGATIVE_INFINITY;
        private float walkPos = 0f;
        private float walkSpeed = 0f;

        // Mechanism state for inspect & garb linkage (read-only mirror of synced buffs)
        private int clones = 0;
        private boolean markActive = false;
        private boolean backstabMark = false;
        private boolean stealthActive = false;
        private boolean recastReady = false;

        public void reset() {
            action = Action.IDLE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionDuration = 1.0;
            baseProgress = 0.0;
            progressRate = 1.0;
            sustained = false;
            prevAction = Action.IDLE;
            prevProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            sprintEntry = 0.0;
            comboStep = 0;
            lastBasicTime = Double.NEGATIVE_INFINITY;
            lastAttackGameTime = Long.MIN_VALUE;
            lastSkillToken = -1;
            canceledSkillToken = -1;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccum = 0.0;
            hitStopBudget = 0.0;
            contactShockStart = Double.NEGATIVE_INFINITY;
            pendingContactStamp = Long.MIN_VALUE;
            sprintWeight = 0.0;
            lastLocomotionTime = Double.NEGATIVE_INFINITY;
            walkPos = 0f;
            walkSpeed = 0f;
            clones = 0;
            markActive = false;
            backstabMark = false;
            stealthActive = false;
            recastReady = false;
        }

        public void setMechanismState(int clones, boolean markActive, boolean backstabMark,
                                      boolean stealthActive, boolean recastReady) {
            this.clones = Math.clamp(clones, 0, 3);
            this.markActive = markActive;
            this.backstabMark = backstabMark;
            this.stealthActive = stealthActive;
            this.recastReady = recastReady;
        }

        public void updateLocomotion(double now, boolean sprinting, float walkPos, float walkSpeed) {
            if (!Double.isFinite(now)) return;
            this.walkPos = walkPos;
            this.walkSpeed = walkSpeed;
            double dt = Double.isFinite(lastLocomotionTime) ? Math.clamp(now - lastLocomotionTime, 0.0, 2.5) : 0.0;
            lastLocomotionTime = now;
            double target = sprinting ? 1.0 : 0.0;
            if (dt <= 1e-6) {
                if (sprintWeight == 0.0 && target > 0.5) sprintWeight = 0.25;
                return;
            }
            double rate = sprinting ? 0.34 : 0.28;
            double step = 1.0 - Math.exp(-rate * dt * 2.4);
            sprintWeight += (target - sprintWeight) * step;
            if (Math.abs(sprintWeight - target) < 0.002) sprintWeight = target;
        }

        public Action triggerBasic(double now, long gameTime) {
            if (!Double.isFinite(now)) return Action.IDLE;
            if (gameTime != Long.MIN_VALUE && gameTime == lastAttackGameTime) return action;
            lastAttackGameTime = gameTime;
            if (action == Action.RA_READY || action == Action.RA_STRIKE || action == Action.RB_SPIN) {
                return action;
            }
            boolean resetCombo = !Double.isFinite(lastBasicTime)
                    || now < lastBasicTime
                    || (now - lastBasicTime) > COMBO_RESET_GAP_TICKS;
            int step = resetCombo ? 0 : (comboStep + 1) % 3;
            comboStep = step;
            lastBasicTime = now;
            Action next = switch (step) {
                case 0 -> Action.BASIC_1;
                case 1 -> Action.BASIC_2;
                default -> Action.BASIC_3;
            };
            double dur = switch (next) {
                case BASIC_1 -> BASIC_1_TICKS;
                case BASIC_2 -> BASIC_2_TICKS;
                default -> BASIC_3_TICKS;
            };
            startAction(next, now, dur, 0.0, 1.0, false);
            return next;
        }

        public boolean triggerInspect(double now) {
            if (!Double.isFinite(now)) return false;
            Snapshot current = sample(now);
            if (current.active()) return false;
            if (sprintWeight > 0.25) return false;
            startAction(Action.INSPECT, now, INSPECT_TICKS, 0.0, 1.0, false);
            return true;
        }

        public void cancelInspect(double now) {
            if (action != Action.INSPECT) return;
            relax(now);
        }

        public void interrupt(double now) {
            if (!Double.isFinite(now)) return;
            Snapshot s = sample(now);
            if (s.active()) {
                prevAction = s.action();
                prevProgress = s.progress();
                blendStart = now;
            }
            raiseContactFence(Long.MIN_VALUE);
            clearActionKeepBlend();
        }

        public void relax(double now) {
            if (!Double.isFinite(now)) return;
            Snapshot s = sample(now);
            if (s.active()) {
                prevAction = s.action();
                prevProgress = s.progress();
                blendStart = now;
                sprintEntry = sprintWeight;
            }
            raiseContactFence(Long.MIN_VALUE);
            clearActionKeepBlend();
        }

        public void receiveSkillCue(NightSkillViewPayload cue, double now, double elapsed) {
            if (cue == null || !cue.valid() || !Double.isFinite(now)) return;
            if (cue.token() < lastSkillToken || cue.token() <= canceledSkillToken) return;
            int code = cue.action();
            if (code == NightSkillViewPayload.CANCEL) {
                canceledSkillToken = cue.token();
                lastSkillToken = cue.token();
                relax(now);
                return;
            }
            if (code == NightSkillViewPayload.READY && cue.token() == lastSkillToken && action == Action.RA_STRIKE) {
                return;
            }
            double safeElapsed = Math.max(0.0, elapsed);
            if (safeElapsed >= cue.ticks()) return;
            lastSkillToken = cue.token();
            Action mapped = switch (code) {
                case NightSkillViewPayload.THROW -> Action.Q_THROW;
                case NightSkillViewPayload.MERGE -> Action.W_VANISH;
                case NightSkillViewPayload.DASH -> Action.EA_DASH;
                case NightSkillViewPayload.RETURN -> Action.EB_DASH;
                case NightSkillViewPayload.SHIELD -> Action.RB_SPIN;
                case NightSkillViewPayload.READY -> Action.RA_READY;
                case NightSkillViewPayload.STRIKE -> Action.RA_STRIKE;
                default -> null;
            };
            if (mapped == null) return;
            double dur = Math.max(4.0, cue.ticks());
            double base = Math.clamp(safeElapsed / dur, 0.0, 0.95);
            boolean hold = mapped == Action.RA_READY;
            startAction(mapped, now, dur, base, 1.0, hold);
        }

        public void receivePose(WeaponPosePayload payload, double now, boolean localOwner) {
            if (payload == null || !Double.isFinite(now)) return;
            Move move = payload.move();
            if (move == Move.RELAX || move == Move.DROP_FIELD) {
                relax(now);
                return;
            }
            // Local owner already predicted basics & received NightSkillViewPayload for lower latency,
            // EXCEPT Move.RECAST_LIFT which distinguishes E-B / R-A recast return cleanly.
            if (localOwner && move != Move.RECAST_LIFT) {
                return;
            }
            Action mapped = switch (move) {
                case FIRST -> Action.BASIC_1;
                case SECOND -> Action.BASIC_2;
                case THIRD -> Action.BASIC_3;
                case NEEDLE -> Action.Q_THROW;
                case IAI_GUARD -> Action.W_VANISH;
                case IAI_DASH -> Action.EA_DASH;
                case STEP -> Action.EB_DASH;
                case RECAST_LIFT -> Action.EB_RECAST;
                case IAI_READY -> Action.RA_READY;
                case IAI_FINISH -> Action.RA_STRIKE;
                case DOME -> Action.RB_SPIN;
                default -> null;
            };
            if (mapped == null) return;
            double dur = Math.max(4.0, payload.duration());
            double rate = Math.max(0.25, payload.rate());
            boolean hold = mapped == Action.RA_READY;
            startAction(mapped, now, dur, Math.clamp(payload.progress(), 0.0, 0.95), rate, hold);
        }

        /**
         * Authoritative hit receipt for basic attacks (and R-A blink strike). Enforces strict
         * contact-window + monotonic stamp fencing so a late receipt from a prior swing never
         * stalls the next stroke.
         */
        public boolean receiveBasicContact(double now, long serverStamp) {
            if (!Double.isFinite(now) || serverStamp <= latestContactStamp) return false;
            if (!isBasicOrStrike(action)) {
                latestContactStamp = serverStamp;
                return false;
            }
            double rawProg = rawProgress(now);
            double[] win = contactWindow(action);
            if (rawProg > win[1]) {
                latestContactStamp = serverStamp;
                return false;
            }
            if (rawProg < win[0]) {
                // Early receipt: stash until the contact window opens on this stroke.
                pendingContactStamp = serverStamp;
                return true;
            }
            latestContactStamp = serverStamp;
            pendingContactStamp = Long.MIN_VALUE;
            engageHitStop(now);
            return true;
        }

        private void engageHitStop(double now) {
            if (hitStopBudget > 0.0) return; // At most one hit-stop per swing
            hitStopStart = now;
            hitStopBudget = HIT_STOP_TICKS;
            contactShockStart = now;
        }

        private void startAction(Action next, double now, double duration, double baseProg,
                                 double rate, boolean hold) {
            Snapshot cur = sample(now);
            prevAction = cur.action();
            prevProgress = cur.progress();
            blendStart = now;
            sprintEntry = cur.action() == Action.IDLE ? sprintWeight : 0.0;

            if (pendingContactStamp > latestContactStamp) {
                latestContactStamp = pendingContactStamp;
            }
            pendingContactStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccum = 0.0;
            hitStopBudget = 0.0;

            action = next;
            actionStart = now;
            actionDuration = Math.max(2.0, duration);
            baseProgress = Math.clamp(baseProg, 0.0, 0.99);
            progressRate = Math.max(0.25, rate);
            sustained = hold;
        }

        private void raiseContactFence(long stamp) {
            if (stamp > latestContactStamp) latestContactStamp = stamp;
            if (pendingContactStamp > latestContactStamp) latestContactStamp = pendingContactStamp;
            pendingContactStamp = Long.MIN_VALUE;
        }

        private void clearActionKeepBlend() {
            action = Action.IDLE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionDuration = 1.0;
            baseProgress = 0.0;
            progressRate = 1.0;
            sustained = false;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccum = 0.0;
            hitStopBudget = 0.0;
        }

        private double rawProgress(double now) {
            if (action == Action.IDLE || !Double.isFinite(actionStart)) return 0.0;
            double elapsed = Math.max(0.0, now - actionStart);
            return baseProgress + (elapsed * progressRate) / actionDuration;
        }

        private static boolean isBasicOrStrike(Action a) {
            return a == Action.BASIC_1 || a == Action.BASIC_2 || a == Action.BASIC_3 || a == Action.RA_STRIKE;
        }

        private static double[] contactWindow(Action a) {
            return switch (a) {
                case BASIC_1 -> new double[]{0.14, 0.56};
                case BASIC_2 -> new double[]{0.20, 0.62};
                case BASIC_3 -> new double[]{0.24, 0.66};
                case RA_STRIKE -> new double[]{0.08, 0.58};
                default -> new double[]{0.0, 0.0};
            };
        }

        /** Pure read-only single-frame snapshot (idempotent within a frame). */
        public Snapshot sample(double now) {
            if (!Double.isFinite(now)) {
                return new Snapshot(Action.IDLE, 0, Action.IDLE, 0, 1.0, sprintWeight, 0.0,
                        0.0, 0.0, 0.0, walkPos, walkSpeed, clones, markActive, backstabMark, stealthActive, recastReady);
            }

            Action curAction = action;
            double prog = 0.0;
            double stopRem = 0.0;

            if (curAction != Action.IDLE && Double.isFinite(actionStart)) {
                // Compute purely functional hit-stop dilation without mutating fields inside sample()
                double rawElapsed = Math.max(0.0, now - actionStart);
                double dilation = 0.0;
                double effectiveStopStart = hitStopStart;
                double effectiveStopBudget = hitStopBudget;
                if (effectiveStopBudget <= 0.0 && pendingContactStamp > latestContactStamp && isBasicOrStrike(curAction)) {
                    double[] win = contactWindow(curAction);
                    double openTick = actionStart + Math.max(0.0, (win[0] - baseProgress) * actionDuration / progressRate);
                    if (now >= openTick) {
                        effectiveStopStart = openTick;
                        effectiveStopBudget = HIT_STOP_TICKS;
                    }
                }
                if (effectiveStopBudget > 0.0 && Double.isFinite(effectiveStopStart) && now >= effectiveStopStart) {
                    double inStop = now - effectiveStopStart;
                    if (inStop < effectiveStopBudget) {
                        dilation = inStop * 0.88; // Slow weapon visual clock by 88% during crisp 60ms hit-stop
                        stopRem = (effectiveStopBudget - inStop) / effectiveStopBudget;
                    } else {
                        dilation = effectiveStopBudget * 0.88;
                    }
                }
                double visualElapsed = Math.max(0.0, rawElapsed - dilation);
                prog = baseProgress + (visualElapsed * progressRate) / actionDuration;
                if (prog >= 1.0) {
                    if (sustained) {
                        prog = 1.0;
                    } else {
                        curAction = Action.IDLE;
                        prog = 0.0;
                    }
                }
            }

            // Real-time decaying contact shock (never frozen by hit-stop)
            double shock = 0.0;
            double shockAnchor = contactShockStart;
            if (!Double.isFinite(shockAnchor) && pendingContactStamp > latestContactStamp && isBasicOrStrike(curAction)) {
                double[] win = contactWindow(curAction);
                double openTick = actionStart + Math.max(0.0, (win[0] - baseProgress) * actionDuration / progressRate);
                if (now >= openTick) shockAnchor = openTick;
            }
            if (Double.isFinite(shockAnchor) && now >= shockAnchor) {
                double age = now - shockAnchor;
                if (age < CONTACT_SHOCK_TICKS) {
                    double u = age / CONTACT_SHOCK_TICKS;
                    shock = Math.sin(Math.min(1.0, u * 3.2) * Math.PI * 0.5) * Math.pow(1.0 - u, 1.85);
                }
            }

            double blend = 1.0;
            if (Double.isFinite(blendStart) && now >= blendStart) {
                double u = Math.clamp((now - blendStart) / ACTION_BLEND_TICKS, 0.0, 1.0);
                blend = u * u * (3.0 - 2.0 * u);
            }

            return new Snapshot(
                    curAction, Math.clamp(prog, 0.0, 1.0),
                    prevAction, prevProgress, blend,
                    sprintWeight, sprintEntry,
                    stopRem, shock, now,
                    walkPos, walkSpeed,
                    clones, markActive, backstabMark, stealthActive, recastReady);
        }

        /** Commit expired actions and deferred pending contacts on client tick boundaries. */
        public void commitTick(double now) {
            if (!Double.isFinite(now)) return;
            if (pendingContactStamp > latestContactStamp && isBasicOrStrike(action)) {
                double[] win = contactWindow(action);
                double rawP = rawProgress(now);
                if (rawP >= win[0] && rawP <= win[1]) {
                    latestContactStamp = pendingContactStamp;
                    pendingContactStamp = Long.MIN_VALUE;
                    engageHitStop(now);
                } else if (rawP > win[1]) {
                    latestContactStamp = pendingContactStamp;
                    pendingContactStamp = Long.MIN_VALUE;
                }
            }
            if (action != Action.IDLE && !sustained) {
                Snapshot s = sample(now);
                if (!s.active()) {
                    clearActionKeepBlend();
                }
            }
        }

        public Action activeAction(double now) {
            return sample(now).action();
        }

        public double actionStart() {
            return actionStart;
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private ShadowDaggerPoseTracker() {}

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
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        TRACKS.entrySet().removeIf(e -> {
            var entity = mc.level.getEntity(e.getKey());
            return !(entity instanceof LivingEntity actor)
                    || actor.isRemoved() || !actor.isAlive() || actor.isSpectator()
                    || !actor.getMainHandItem().is(ModItems.YINGCI.get())
                    || (actor != mc.player && !FogOfWarClient.canTrack(actor, mc.player));
        });
    }

    public static void syncLocal(LivingEntity owner) {
        if (owner == null) return;
        Track track = getOrCreate(owner.getId());
        double now = owner.tickCount;
        float walkPos = owner.walkAnimation.position(1.0f);
        float walkSpeed = owner.walkAnimation.speed(1.0f);
        track.updateLocomotion(now, owner.isSprinting() && !owner.isCrouching(), walkPos, walkSpeed);
        track.setMechanismState(
                Math.clamp(ClientDataHolder.syncedCounter(ShadowClones.BUFF_COUNT), 0, 3),
                ClientDataHolder.buffTicks(DeathMark.BUFF_TTL) > 0,
                ClientDataHolder.syncedCounter(DeathMark.BUFF_BACKSTAB) > 0,
                ClientDataHolder.buffTicks("g1_yingxiao_n2") > 0 || ClientDataHolder.buffTicks("g1_yingxiao_ub") > 0,
                ClientDataHolder.buffTicks("g1_yingxiao_ua_recast") > 0
                        || ClientDataHolder.buffTicks("g1_yingxiao_mb_recast") > 0);
        track.commitTick(now);
    }

    public static Snapshot sampleActor(LivingEntity actor, float partial) {
        if (actor == null) {
            return new Snapshot(Action.IDLE, 0, Action.IDLE, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, false, false, false, false);
        }
        Track track = getOrCreate(actor.getId());
        double now = actor.tickCount + Math.clamp(partial, 0f, 1f);
        float walkPos = actor.walkAnimation.position(partial);
        float walkSpeed = actor.walkAnimation.speed(partial);
        track.updateLocomotion(now, actor.isSprinting() && !actor.isCrouching(), walkPos, walkSpeed);
        return track.sample(now);
    }

    public static void receivePose(WeaponPosePayload payload, LivingEntity actor) {
        if (payload == null || actor == null) return;
        Minecraft mc = Minecraft.getInstance();
        boolean local = mc.player != null && actor.getId() == mc.player.getId();
        getOrCreate(actor.getId()).receivePose(payload, actor.tickCount, local);
    }

    public static void receiveSkillCue(NightSkillViewPayload cue, LivingEntity owner, double elapsed) {
        if (cue == null || owner == null) return;
        getOrCreate(owner.getId()).receiveSkillCue(cue, owner.tickCount, elapsed);
    }

    public static void receiveBasicContact(int entityId, double now, long serverStamp) {
        Track track = TRACKS.get(entityId);
        if (track != null) track.receiveBasicContact(now, serverStamp);
    }

    /** Computes dynamic garb linkage for {@code HeroGarbRenderer.renderYingxiao}. */
    public static GarbDirective garbFor(LivingEntity actor, float partial) {
        if (actor == null || !actor.getMainHandItem().is(ModItems.YINGCI.get())) {
            return GarbDirective.NEUTRAL;
        }
        Snapshot s = sampleActor(actor, partial);
        return garbFromSnapshot(s);
    }

    public static GarbDirective garbFromSnapshot(Snapshot s) {
        if (s == null) return GarbDirective.NEUTRAL;
        double u = s.progress();
        double env = Math.sin(u * Math.PI);
        float billow = (float) (0.20 * s.sprintWeight());
        float roll = 0f;
        float crestLift = 0f;
        float crestSpin = 0f;
        float pulse = (float) (s.contactShock() * 0.45);
        switch (s.action()) {
            case BASIC_1 -> { billow += (float) (0.14 * env); roll += (float) (-0.12 * env); pulse += (float) (0.28 * env); }
            case BASIC_2 -> { billow += (float) (0.18 * env); crestLift += (float) (0.24 * env); pulse += (float) (0.34 * env); }
            case BASIC_3 -> { billow += (float) (0.22 * env); roll += (float) (0.18 * env); crestSpin += (float) (0.22 * env); pulse += (float) (0.45 * env); }
            case Q_THROW -> { billow += (float) (0.24 * env); roll += (float) (-0.16 * env); pulse += (float) (0.40 * env); }
            case W_VANISH -> { billow += (float) (0.32 * env); crestLift += (float) (0.38 * env); pulse += (float) (0.68 * env); }
            case EA_DASH, EB_DASH -> { billow += (float) (0.38 * env); crestLift += (float) (0.30 * env); pulse += (float) (0.55 * env); }
            case EB_RECAST -> { billow += (float) (0.34 * env); roll += (float) (0.24 * env); crestSpin += (float) (0.32 * env); pulse += (float) (0.52 * env); }
            case RA_READY -> { billow += (float) (0.22 * u); crestLift += (float) (0.52 * u); crestSpin += (float) (0.18 * u); pulse += (float) (0.72 * u); }
            case RA_STRIKE -> { billow += (float) (0.42 * env); crestLift += (float) (0.65 * env); pulse += (float) (0.95 * env); }
            case RB_SPIN -> { billow += (float) (0.44 * env); roll += (float) (0.32 * Math.sin(u * Math.PI * 2.0)); crestSpin += (float) (0.48 * env); pulse += (float) (0.85 * env); }
            case INSPECT -> {
                double mid = (u >= 0.24 && u <= 0.76) ? Math.sin((u - 0.24) / 0.52 * Math.PI) : 0.0;
                float mech = 0.35f + 0.18f * s.clones() + (s.markActive() ? 0.32f : 0f) + (s.stealthActive() ? 0.20f : 0f);
                crestLift += (float) (0.46 * mid * Math.min(1.25f, mech));
                crestSpin += (float) (0.26 * mid);
                pulse += (float) (0.70 * mid * Math.min(1.25f, mech));
            }
            case IDLE -> {}
        }
        return new GarbDirective(
                Math.clamp(billow, 0f, 0.55f),
                Math.clamp(roll, -0.35f, 0.35f),
                Math.clamp(crestLift, 0f, 0.80f),
                Math.clamp(crestSpin, -0.55f, 0.55f),
                Math.clamp(pulse, 0f, 1.0f));
    }
}
