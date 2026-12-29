package com.myriad.client.firstperson.blade;

import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Per-entity visual pose state machine for Tianxing (雷部·天刑, {@code leitingjian}).
 * Drives first-person ({@link ThunderBladeView}), third-person skeletal rig
 * ({@link ThunderBladeHeldView}), and third-person garb/thunder-wheel linkage
 * ({@link com.myriad.client.render.HeroGarbRenderer}) from one read-only snapshot per frame.
 *
 * <p>Pure visual presentation only — never modifies combat timing, hitboxes, or damage.
 */
public final class ThunderBladePoseTracker {
    public enum Action {
        NONE,
        BASIC_1,
        BASIC_2,
        BASIC_3,
        Q_BLINK,
        W_READY,
        W_FIRE,
        EA_GUARD,
        EB_READY,
        EB_FIRE,
        RA_AIM,
        RA_FIRE,
        RB_READY,
        RB_FIRE
    }

    /** Read-only snapshot consumed identically by FP, TP rig, trails, camera feedback, and garb. */
    public record Snapshot(
            Action action,
            double actionProgress,
            Action previousAction,
            double previousProgress,
            double blendAlpha,
            double sprintWeight,
            double hitStopWeight,
            double impactImpulse,
            double inspectProgress,
            double inspectCancelAlpha,
            double inspectCancelFromProgress,
            float walkPos,
            float walkSpeed,
            double clockTicks,
            double unscaledTicks,
            int paStacks,
            boolean pbReady,
            int wedgeCount,
            boolean airborne) {

        public boolean active() {
            return action != Action.NONE;
        }

        public boolean inspecting() {
            return inspectProgress >= 0.0 || inspectCancelAlpha < 1.0;
        }

        public boolean isBasic() {
            return action == Action.BASIC_1 || action == Action.BASIC_2 || action == Action.BASIC_3;
        }

        public boolean isCharge() {
            return action == Action.W_READY || action == Action.EB_READY
                    || action == Action.RA_AIM || action == Action.RB_READY;
        }
    }

    /** Third-person cosmetic linkage directive for Tianxing's ponytail, thunder wheel, and coat. */
    public record GarbDirective(
            float wheelSpinBoost,
            float wheelScaleBoost,
            float hairKick,
            float coatFlare,
            float arcIntensity) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f);
    }

    public static final double INSPECT_TICKS = 68.0;
    public static final double INSPECT_CANCEL_TICKS = 4.2;
    public static final double HIT_STOP_TICKS = 1.30; // 65 ms <= 150 ms ADR 0009 cap
    public static final double ACTION_BLEND_TICKS = 1.65;
    public static final double COMBO_BLEND_TICKS = 1.35;

    private static final double SPRINT_ENTER_RATE = 0.48;
    private static final double SPRINT_EXIT_RATE = 0.42;

    /** Single-entity state container. Package-private for deterministic GameTest verification. */
    public static final class Track {
        private Action action = Action.NONE;
        private double actionStart = Double.NEGATIVE_INFINITY;
        private double actionDuration = 1.0;
        private int skillToken = -1;
        private int cancelledToken = -1;
        private boolean aimActive;
        private double aimStart = Double.NEGATIVE_INFINITY;

        private Action previousAction = Action.NONE;
        private double previousProgress = 0.0;
        private double blendStart = Double.NEGATIVE_INFINITY;
        private double blendDuration = ACTION_BLEND_TICKS;

        private int basicStage = -1;
        private double basicChainUntil = Double.NEGATIVE_INFINITY;

        // Authoritative hit-stop + stale-receipt fence
        private double hitStopStart = Double.NEGATIVE_INFINITY;
        private double hitStopAccumulated = 0.0;
        private long lastAcceptedContactServerTick = Long.MIN_VALUE;
        private long pendingContactServerTick = Long.MIN_VALUE;
        private boolean hitStopUsedThisStroke = false;

        // Real-time decaying impact impulse for world camera & garb pulse
        private double impactStart = Double.NEGATIVE_INFINITY;
        private double impactStrength = 0.0;

        // Inspect state
        private double inspectStart = Double.NEGATIVE_INFINITY;
        private double inspectCancelStart = Double.NEGATIVE_INFINITY;
        private double inspectCancelFromProgress = 0.0;

        // Smooth sprint weight (monotonic clock, frame-idempotent)
        private double sprintWeight = 0.0;
        private double lastSprintClock = Double.NaN;

        public void reset() {
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionDuration = 1.0;
            skillToken = -1;
            cancelledToken = -1;
            aimActive = false;
            aimStart = Double.NEGATIVE_INFINITY;
            previousAction = Action.NONE;
            previousProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            basicStage = -1;
            basicChainUntil = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccumulated = 0.0;
            pendingContactServerTick = Long.MIN_VALUE;
            hitStopUsedThisStroke = false;
            impactStart = Double.NEGATIVE_INFINITY;
            impactStrength = 0.0;
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectCancelStart = Double.NEGATIVE_INFINITY;
            inspectCancelFromProgress = 0.0;
            sprintWeight = 0.0;
            lastSprintClock = Double.NaN;
        }

        public void clearAction(double now) {
            if (!Double.isFinite(now)) {
                reset();
                return;
            }
            if (action != Action.NONE) {
                previousAction = action;
                previousProgress = rawActionProgress(now);
                blendStart = now;
                blendDuration = ACTION_BLEND_TICKS;
            }
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            aimActive = false;
            pendingContactServerTick = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccumulated = 0.0;
            hitStopUsedThisStroke = false;
            cancelInspect(now);
        }

        public void setAiming(boolean aiming, double now) {
            if (!Double.isFinite(now)) return;
            if (aiming && !aimActive) {
                aimActive = true;
                aimStart = now;
                cancelInspect(now);
                if (action == Action.NONE || isBasic(action)) {
                    startAction(Action.RA_AIM, now, 120.0, ACTION_BLEND_TICKS);
                }
            } else if (!aiming && aimActive) {
                aimActive = false;
                if (action == Action.RA_AIM) {
                    previousAction = Action.RA_AIM;
                    previousProgress = rawActionProgress(now);
                    blendStart = now;
                    blendDuration = 3.2;
                    action = Action.NONE;
                    actionStart = Double.NEGATIVE_INFINITY;
                }
            }
        }

        public void triggerBasic(double now, double attackCooldownTicks) {
            if (!Double.isFinite(now)) return;
            if (isSkillAction(action) && rawActionProgress(now) < 0.92) return;
            if (action != Action.NONE && isBasic(action) && Math.abs(now - actionStart) < 1e-4) return;
            double cadence = Double.isFinite(attackCooldownTicks) ? Math.clamp(attackCooldownTicks, 6.0, 40.0) : 14.0;
            boolean chained = basicStage >= 0 && now <= basicChainUntil;
            basicStage = chained ? (basicStage + 1) % 3 : 0;
            Action next = switch (basicStage) {
                case 0 -> Action.BASIC_1;
                case 1 -> Action.BASIC_2;
                default -> Action.BASIC_3;
            };
            double baseDur = switch (basicStage) {
                case 0 -> 13.5;
                case 1 -> 13.5;
                default -> 16.0;
            };
            double dur = Math.clamp(Math.min(baseDur, cadence * 1.18), 9.5, 19.0);
            basicChainUntil = now + Math.max(18.0, cadence + 14.0);
            startAction(next, now, dur, chained ? COMBO_BLEND_TICKS : ACTION_BLEND_TICKS);
            triggerImpact(now, basicStage == 2 ? 0.56 : 0.34);
        }

        public boolean acceptSkillCue(ThunderSkillViewPayload cue, double now, double elapsed) {
            if (cue == null || !cue.valid() || !Double.isFinite(now) || !Double.isFinite(elapsed)) return false;
            if (cue.token() < skillToken || cue.token() <= cancelledToken) return false;
            if (cue.action() == ThunderSkillViewPayload.CANCEL) {
                skillToken = cue.token();
                cancelledToken = Math.max(cancelledToken, cue.token());
                if (isSkillAction(action)) {
                    previousAction = action;
                    previousProgress = rawActionProgress(now);
                    blendStart = now;
                    blendDuration = 3.2;
                    action = Action.NONE;
                    actionStart = Double.NEGATIVE_INFINITY;
                }
                return true;
            }
            if (cue.token() == skillToken && isReadyCue(cue.action()) && !isChargeAction(action)) return false;
            if (elapsed < 0 || elapsed >= cue.ticks()) return false;

            Action mapped = mapSkillCue(cue.action());
            if (mapped == Action.NONE) return false;

            skillToken = cue.token();
            aimActive = false;
            double dur = switch (mapped) {
                case Q_BLINK -> Math.max(14.0, cue.ticks());
                case W_READY -> Math.max(6.0, cue.ticks() + 2.0);
                case W_FIRE -> Math.max(11.0, cue.ticks());
                case EA_GUARD -> Math.max(15.0, cue.ticks());
                case EB_READY -> Math.max(10.0, cue.ticks() + 2.0);
                case EB_FIRE -> Math.max(12.5, cue.ticks());
                case RA_FIRE -> Math.max(13.0, cue.ticks());
                case RB_READY -> Math.max(12.0, cue.ticks() + 2.0);
                case RB_FIRE -> Math.max(15.5, cue.ticks());
                default -> Math.max(10.0, cue.ticks());
            };
            double blend = isFireFollowup(action, mapped) ? 1.15 : ACTION_BLEND_TICKS;
            startAction(mapped, now - elapsed, dur, blend);
            double impulse = switch (mapped) {
                case Q_BLINK -> 0.72;
                case W_FIRE -> 0.52;
                case EA_GUARD -> 0.48;
                case EB_FIRE -> 0.84;
                case RA_FIRE -> 0.74;
                case RB_FIRE -> 1.00;
                default -> 0.0;
            };
            if (impulse > 0.0) triggerImpact(now, impulse);
            return true;
        }

        public void acceptWeaponPose(WeaponPosePayload payload, double now, double elapsed) {
            if (payload == null || !Double.isFinite(now) || !Double.isFinite(elapsed)) return;
            Move m = payload.move();
            if (m == Move.RELAX) {
                clearAction(now);
                return;
            }
            Action mapped = switch (m) {
                case FIRST -> Action.BASIC_1;
                case SECOND -> Action.BASIC_2;
                case THIRD -> Action.BASIC_3;
                case IAI_DASH -> Action.Q_BLINK;
                case NEEDLE_READY -> Action.W_READY;
                case NEEDLE -> Action.W_FIRE;
                case DOME -> Action.EA_GUARD;
                case CLEAVE_READY -> Action.EB_READY;
                case CLEAVE -> Action.EB_FIRE;
                case RECAST_LIFT -> Action.RA_FIRE;
                case LINE_READY -> Action.RB_READY;
                case LINE -> Action.RB_FIRE;
                default -> Action.NONE;
            };
            if (mapped == Action.NONE) return;
            double dur = Math.max(8.0, payload.duration() / Math.max(0.25, payload.rate()));
            if (elapsed >= dur) return;
            if (mapped == Action.BASIC_1 || mapped == Action.BASIC_2 || mapped == Action.BASIC_3) {
                basicStage = mapped == Action.BASIC_1 ? 0 : (mapped == Action.BASIC_2 ? 1 : 2);
            }
            double blend = isFireFollowup(action, mapped) ? 1.15 : ACTION_BLEND_TICKS;
            startAction(mapped, now - elapsed, dur, blend);
        }

        /** Authoritative basic contact receipt with monotonic stale-receipt fence. */
        public boolean acceptBasicContact(long serverTick, double now) {
            if (!Double.isFinite(now) || serverTick <= lastAcceptedContactServerTick) return false;
            if (!isBasic(action) || hitStopUsedThisStroke) {
                lastAcceptedContactServerTick = Math.max(lastAcceptedContactServerTick, serverTick);
                return false;
            }
            double p = rawActionProgress(now);
            double open = contactOpen(action);
            double close = contactClose(action);
            if (p > close) {
                lastAcceptedContactServerTick = Math.max(lastAcceptedContactServerTick, serverTick);
                return false;
            }
            if (p < open) {
                pendingContactServerTick = Math.max(pendingContactServerTick, serverTick);
                return true;
            }
            activateHitStop(serverTick, now);
            return true;
        }

        private void activateHitStop(long serverTick, double now) {
            lastAcceptedContactServerTick = Math.max(lastAcceptedContactServerTick, serverTick);
            pendingContactServerTick = Long.MIN_VALUE;
            hitStopUsedThisStroke = true;
            hitStopStart = now;
            triggerImpact(now, action == Action.BASIC_3 ? 0.78 : 0.54);
        }

        public boolean startInspect(double now) {
            if (!Double.isFinite(now)) return false;
            if (action != Action.NONE && rawActionProgress(now) < 1.0) return false;
            if (isInspectPlaying(now)) return false;
            inspectStart = now;
            inspectCancelStart = Double.NEGATIVE_INFINITY;
            inspectCancelFromProgress = 0.0;
            return true;
        }

        public void cancelInspect(double now) {
            if (!Double.isFinite(now)) return;
            if (!isInspectPlaying(now)) return;
            inspectCancelFromProgress = Math.clamp((now - inspectStart) / INSPECT_TICKS, 0.0, 1.0);
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectCancelStart = now;
        }

        private boolean isInspectPlaying(double now) {
            return Double.isFinite(inspectStart) && now >= inspectStart && now < inspectStart + INSPECT_TICKS;
        }

        private void startAction(Action next, double startTick, double duration, double blendDur) {
            if (action != Action.NONE) {
                previousAction = action;
                previousProgress = rawActionProgress(startTick);
            } else {
                previousAction = Action.NONE;
                previousProgress = 0.0;
            }
            if (isBasic(action) && !hitStopUsedThisStroke) {
                pendingContactServerTick = Long.MIN_VALUE;
            }
            cancelInspect(startTick);
            action = next;
            actionStart = startTick;
            actionDuration = Math.max(4.0, duration);
            blendStart = startTick;
            blendDuration = Math.max(0.5, blendDur);
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopAccumulated = 0.0;
            pendingContactServerTick = Long.MIN_VALUE;
            hitStopUsedThisStroke = false;
        }

        private void triggerImpact(double now, double strength) {
            impactStart = now;
            impactStrength = Math.clamp(strength, 0.0, 1.0);
        }

        private double rawActionProgress(double now) {
            if (action == Action.NONE || !Double.isFinite(actionStart)) return 0.0;
            if (action == Action.RA_AIM) {
                return Math.clamp((now - actionStart) / 4.0, 0.0, 1.0);
            }
            double elapsed = Math.max(0.0, now - actionStart - hitStopOffset(now));
            return Math.clamp(elapsed / actionDuration, 0.0, 1.0);
        }

        private double hitStopOffset(double now) {
            double extra = 0.0;
            if (Double.isFinite(hitStopStart) && now >= hitStopStart) {
                double dt = now - hitStopStart;
                extra = Math.min(HIT_STOP_TICKS, dt) * 0.88;
            }
            return hitStopAccumulated + extra;
        }

        public Snapshot sample(
                double now,
                boolean sprinting,
                float walkPos,
                float walkSpeed,
                int paStacks,
                boolean pbReady,
                int wedgeCount,
                boolean airborne) {
            if (!Double.isFinite(now)) {
                return new Snapshot(Action.NONE, 0.0, Action.NONE, 0.0, 1.0, 0.0, 0.0, 0.0,
                        -1.0, 1.0, 0.0, 0f, 0f, 0.0, 0.0, 0, false, 0, false);
            }

            // Frame-idempotent sprint smoothing
            if (!Double.isFinite(lastSprintClock) || now < lastSprintClock - 4.0) {
                lastSprintClock = now;
                sprintWeight = sprinting ? 1.0 : 0.0;
            } else {
                double dt = Math.min(2.0, Math.max(0.0, now - lastSprintClock));
                if (dt > 1e-6) {
                    double target = sprinting ? 1.0 : 0.0;
                    double rate = sprinting ? SPRINT_ENTER_RATE : SPRINT_EXIT_RATE;
                    double alpha = 1.0 - Math.exp(-rate * dt);
                    sprintWeight += (target - sprintWeight) * alpha;
                    if (Math.abs(sprintWeight - target) < 1e-4) sprintWeight = target;
                    lastSprintClock = now;
                }
            }

            // Expire completed non-aim actions cleanly
            if (action != Action.NONE && action != Action.RA_AIM) {
                double p = rawActionProgress(now);
                // Check deferred early contact receipt opening window
                if (pendingContactServerTick != Long.MIN_VALUE && isBasic(action)) {
                    double open = contactOpen(action);
                    double close = contactClose(action);
                    if (p >= open && p <= close && !hitStopUsedThisStroke) {
                        activateHitStop(pendingContactServerTick, now);
                        p = rawActionProgress(now);
                    } else if (p > close) {
                        lastAcceptedContactServerTick = Math.max(lastAcceptedContactServerTick, pendingContactServerTick);
                        pendingContactServerTick = Long.MIN_VALUE;
                    }
                }
                if (p >= 1.0 && !isChargeAction(action)) {
                    action = Action.NONE;
                    actionStart = Double.NEGATIVE_INFINITY;
                    previousAction = Action.NONE;
                    hitStopStart = Double.NEGATIVE_INFINITY;
                    hitStopAccumulated = 0.0;
                    pendingContactServerTick = Long.MIN_VALUE;
                } else if (isChargeAction(action) && now > actionStart + actionDuration + 3.0) {
                    action = Action.NONE;
                    actionStart = Double.NEGATIVE_INFINITY;
                    previousAction = Action.NONE;
                }
            }

            double actionProg = action != Action.NONE ? rawActionProgress(now) : 0.0;
            double blendAlpha = 1.0;
            if (Double.isFinite(blendStart) && now >= blendStart && now < blendStart + blendDuration) {
                blendAlpha = smooth((now - blendStart) / blendDuration);
            } else if (action == Action.NONE) {
                previousAction = Action.NONE;
            }

            double hitStopWeight = 0.0;
            if (Double.isFinite(hitStopStart) && now >= hitStopStart && now < hitStopStart + HIT_STOP_TICKS) {
                double u = (now - hitStopStart) / HIT_STOP_TICKS;
                hitStopWeight = Math.cos(Math.PI * 0.5 * u);
            }

            double impulse = 0.0;
            if (Double.isFinite(impactStart) && now >= impactStart) {
                double age = now - impactStart;
                if (age < 10.0) {
                    impulse = impactStrength * Math.exp(-0.46 * age) * Math.sin(Math.min(Math.PI * 0.5, age * 1.45));
                }
            }

            double inspProg = -1.0;
            double inspCancelAlpha = 1.0;
            if (action == Action.NONE) {
                if (isInspectPlaying(now)) {
                    inspProg = Math.clamp((now - inspectStart) / INSPECT_TICKS, 0.0, 1.0);
                } else if (Double.isFinite(inspectCancelStart)
                        && now >= inspectCancelStart
                        && now < inspectCancelStart + INSPECT_CANCEL_TICKS) {
                    inspCancelAlpha = smooth((now - inspectCancelStart) / INSPECT_CANCEL_TICKS);
                }
            }

            double visualClock = now - hitStopOffset(now);
            return new Snapshot(
                    action, actionProg, previousAction, previousProgress, blendAlpha,
                    sprintWeight, hitStopWeight, impulse,
                    inspProg, inspCancelAlpha, inspectCancelFromProgress,
                    walkPos, walkSpeed, visualClock, now,
                    Math.clamp(paStacks, 0, 2), pbReady, Math.clamp(wedgeCount, 0, 2), airborne);
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private ThunderBladePoseTracker() {}

    public static Track track(int entityId) {
        return TRACKS.computeIfAbsent(entityId, ignored -> new Track());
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
        TRACKS.entrySet().removeIf(entry -> {
            var e = mc.level.getEntity(entry.getKey());
            return !(e instanceof LivingEntity living) || !living.isAlive() || living.isRemoved()
                    || !living.getMainHandItem().is(ModItems.LEITINGJIAN.get());
        });
    }

    public static Snapshot sample(LivingEntity entity, float partial) {
        if (entity == null) {
            return new Track().sample(0.0, false, 0f, 0f, 0, false, 0, false);
        }
        var mc = Minecraft.getInstance();
        boolean local = mc != null && entity == mc.player;
        int pa = local ? ClientDataHolder.syncedCounter("g1_tianxing_pa_stacks") : 0;
        boolean pb = local && ClientDataHolder.buffTicks("g1_tianxing_pb") > 0;
        int wedges = local ? ClientDataHolder.syncedCounter("g1_tianxing_wedges") : 0;
        double now = entity.tickCount + Math.clamp(partial, 0f, 1f);
        return track(entity.getId()).sample(
                now,
                entity.isSprinting(),
                entity.walkAnimation.position(partial),
                entity.walkAnimation.speed(partial),
                pa, pb, wedges, !entity.onGround());
    }

    /** Compute third-person cosmetic linkage directive from the current pose snapshot. */
    public static GarbDirective garbDirective(LivingEntity entity, float partial) {
        if (entity == null || !entity.getMainHandItem().is(ModItems.LEITINGJIAN.get())) {
            return GarbDirective.NEUTRAL;
        }
        return garbDirective(sample(entity, partial));
    }

    public static GarbDirective garbDirective(Snapshot snap) {
        if (snap == null) return GarbDirective.NEUTRAL;
        float sprint = (float) snap.sprintWeight();
        float p = (float) snap.actionProgress();
        float bell = (float) Math.sin(Math.PI * p);
        float spinBoost = sprint * 0.035f;
        float scaleBoost = 0f;
        float hairKick = sprint * 0.24f;
        float coatFlare = sprint * 0.28f;
        float arcIntensity = sprint * 0.14f;

        switch (snap.action()) {
            case BASIC_1, BASIC_2 -> {
                spinBoost += 0.075f * bell;
                hairKick += 0.16f * bell;
                coatFlare += 0.18f * bell;
                arcIntensity += 0.24f * bell;
            }
            case BASIC_3 -> {
                spinBoost += 0.115f * bell;
                scaleBoost += 0.06f * bell;
                hairKick += 0.24f * bell;
                coatFlare += 0.28f * bell;
                arcIntensity += 0.36f * bell;
            }
            case Q_BLINK -> {
                spinBoost += 0.14f * (1f - p * 0.6f);
                scaleBoost += 0.08f * bell;
                hairKick += 0.42f * bell;
                coatFlare += 0.46f * bell;
                arcIntensity += 0.48f * bell;
            }
            case W_READY, EB_READY, RA_AIM -> {
                spinBoost += 0.09f + 0.06f * p;
                scaleBoost += 0.08f * p;
                coatFlare += 0.14f * p;
                arcIntensity += 0.42f * (0.4f + 0.6f * p);
            }
            case W_FIRE, EB_FIRE -> {
                spinBoost += 0.15f * bell;
                scaleBoost += 0.11f * bell;
                hairKick += 0.30f * bell;
                coatFlare += 0.34f * bell;
                arcIntensity += 0.56f * bell;
            }
            case EA_GUARD -> {
                spinBoost += 0.12f * bell;
                scaleBoost += 0.14f * bell;
                coatFlare += 0.22f * bell;
                arcIntensity += 0.58f * bell;
            }
            case RA_FIRE -> {
                spinBoost += 0.16f * bell;
                scaleBoost += 0.15f * bell;
                hairKick += 0.32f * bell;
                coatFlare += 0.36f * bell;
                arcIntensity += 0.65f * bell;
            }
            case RB_READY -> {
                spinBoost += 0.12f + 0.10f * p;
                scaleBoost += 0.16f * p;
                hairKick += 0.18f * p;
                coatFlare += 0.24f * p;
                arcIntensity += 0.62f * (0.35f + 0.65f * p);
            }
            case RB_FIRE -> {
                spinBoost += 0.22f * bell;
                scaleBoost += 0.20f * bell;
                hairKick += 0.44f * bell;
                coatFlare += 0.52f * bell;
                arcIntensity += 0.80f * bell;
            }
            case NONE -> {
                if (snap.inspectProgress() >= 0.0) {
                    float ip = (float) snap.inspectProgress();
                    float surge = (float) Math.sin(Math.PI * Math.clamp((ip - 0.15f) / 0.72f, 0f, 1f));
                    spinBoost += 0.085f * surge;
                    scaleBoost += 0.07f * surge;
                    arcIntensity += 0.45f * surge;
                }
            }
        }
        return new GarbDirective(spinBoost, scaleBoost, hairKick, coatFlare, arcIntensity);
    }

    public static double contactOpen(Action a) {
        return switch (a) {
            case BASIC_1, BASIC_2 -> 0.13;
            case BASIC_3 -> 0.16;
            default -> 1.0;
        };
    }

    public static double contactClose(Action a) {
        return switch (a) {
            case BASIC_1, BASIC_2 -> 0.54;
            case BASIC_3 -> 0.60;
            default -> 0.0;
        };
    }

    private static boolean isBasic(Action a) {
        return a == Action.BASIC_1 || a == Action.BASIC_2 || a == Action.BASIC_3;
    }

    private static boolean isSkillAction(Action a) {
        return a != Action.NONE && !isBasic(a);
    }

    private static boolean isChargeAction(Action a) {
        return a == Action.W_READY || a == Action.EB_READY || a == Action.RA_AIM || a == Action.RB_READY;
    }

    private static boolean isReadyCue(int cueAction) {
        return cueAction == ThunderSkillViewPayload.ARC_READY
                || cueAction == ThunderSkillViewPayload.SLASH_READY
                || cueAction == ThunderSkillViewPayload.JUDGMENT_READY;
    }

    private static boolean isFireFollowup(Action prev, Action next) {
        return (prev == Action.W_READY && next == Action.W_FIRE)
                || (prev == Action.EB_READY && next == Action.EB_FIRE)
                || (prev == Action.RA_AIM && next == Action.RA_FIRE)
                || (prev == Action.RB_READY && next == Action.RB_FIRE);
    }

    private static Action mapSkillCue(int action) {
        return switch (action) {
            case ThunderSkillViewPayload.GROUND -> Action.Q_BLINK;
            case ThunderSkillViewPayload.ARC_READY -> Action.W_READY;
            case ThunderSkillViewPayload.ARC_FIRE -> Action.W_FIRE;
            case ThunderSkillViewPayload.GUARD -> Action.EA_GUARD;
            case ThunderSkillViewPayload.SLASH_READY -> Action.EB_READY;
            case ThunderSkillViewPayload.SLASH_FIRE -> Action.EB_FIRE;
            case ThunderSkillViewPayload.NINE_FIRE -> Action.RA_FIRE;
            case ThunderSkillViewPayload.JUDGMENT_READY -> Action.RB_READY;
            case ThunderSkillViewPayload.JUDGMENT_FIRE -> Action.RB_FIRE;
            default -> Action.NONE;
        };
    }

    private static double smooth(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return u * u * (3.0 - 2.0 * u);
    }
}
