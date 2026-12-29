package com.myriad.client.firstperson.heavy;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.fenjue.FurnaceFeedback;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.vfx.FlameMajorVfx;
import com.myriad.character.skills.fenjue.vfx.FlameStepVfx;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.FlameSkillViewPayload;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

import static com.myriad.network.payload.FlameSkillViewPayload.*;

/**
 * Per-entity, frame-idempotent posture & action tracker for Fenjue (火部·焚诀 / {@code lieyanjian}).
 *
 * <p>Drives first-person sprint low-carry & sprint-to-action blend-in, full-kit third-person
 * skeletal animation (including F5 inspect and read-only remote observer synchronization from
 * public theme-2 {@link AbilityVfxPayload} events + {@code actor.isSwinging()}), and smooth
 * furnace-garb linkage ({@link GarbDirective}). Never alters gameplay state or packets.
 */
public final class FlameDaoPoseTracker {
    public static final double INSPECT_DURATION = FlameDaoMotion.INSPECT_DURATION; // 62.0 ticks
    private static final double BLEND_TICKS = 2.6;
    private static final double INSPECT_CANCEL_TICKS = 3.5;

    public enum Action {
        NONE(0.0, false, false),
        BASIC_1(13.0, false, true),
        BASIC_2(13.0, false, true),
        BASIC_3(14.0, false, true),
        Q_SLASH(9.5, false, false),
        W_DASH(18.0, true, false),
        W_SLASH(7.5, false, false),
        EA_AIM(20.0, true, false),
        EA_CAST(10.5, false, false),
        EB_CHARGE(14.0, true, false),
        EB_ERUPT(10.5, false, false),
        RA_AIM(20.0, true, false),
        RA_LEAP(26.0, true, false),
        RA_LAND(11.5, false, false),
        RB_ARMOR(18.0, false, false);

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
            double sprintEntryResidual,
            int heatState,
            double overheatWeight,
            boolean leapDescending,
            double leapDescentProgress,
            double inspectProgress,
            double inspectCancelFrom,
            double inspectCancelAlpha,
            float walkPos,
            float walkSpeed,
            double clockTicks) {

        public boolean active() {
            return action != Action.NONE;
        }
    }

    public record GarbDirective(
            float cloakPitchBoost,
            float cloakRollKick,
            float pauldronLift,
            float furnaceFlare,
            float inspectGlow) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f);
    }

    public static final class Track {
        private Action action = Action.NONE;
        private double actionStart = Double.NEGATIVE_INFINITY;
        private double actionDuration = 12.0;
        private double actionExpires = Double.NEGATIVE_INFINITY;

        private Action previousAction = Action.NONE;
        private double previousProgress = 0.0;
        private double blendStart = Double.NEGATIVE_INFINITY;

        private int comboIndex = -1;
        private double lastBasicAt = Double.NEGATIVE_INFINITY;
        private boolean lastSwinging = false;

        // First-person smooth sprint-to-action blend residual
        private double sprintWeight = 0.0;
        private double sprintEntryResidual = 0.0;
        private double sprintEntryStart = Double.NEGATIVE_INFINITY;
        private double overheatWeight = 0.0;
        private double lastSmoothAt = Double.NEGATIVE_INFINITY;

        private int heatState = FurnaceHeat.STATE_NORMAL;
        private boolean leapDescending = false;
        private double leapDescentAt = Double.NEGATIVE_INFINITY;

        // Inspect state (synchronized across FP and F5 TP)
        private double inspectStart = Double.NEGATIVE_INFINITY;
        private double inspectCancelFrom = 0.0;
        private double inspectCancelStart = Double.NEGATIVE_INFINITY;

        private float walkPos = 0f;
        private float walkSpeed = 0f;
        private long lastVfxStarted = Long.MIN_VALUE;

        public void reset() {
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionDuration = 12.0;
            actionExpires = Double.NEGATIVE_INFINITY;
            previousAction = Action.NONE;
            previousProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            comboIndex = -1;
            lastBasicAt = Double.NEGATIVE_INFINITY;
            lastSwinging = false;
            sprintWeight = 0.0;
            sprintEntryResidual = 0.0;
            sprintEntryStart = Double.NEGATIVE_INFINITY;
            overheatWeight = 0.0;
            lastSmoothAt = Double.NEGATIVE_INFINITY;
            heatState = FurnaceHeat.STATE_NORMAL;
            leapDescending = false;
            leapDescentAt = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectCancelFrom = 0.0;
            inspectCancelStart = Double.NEGATIVE_INFINITY;
            walkPos = 0f;
            walkSpeed = 0f;
            lastVfxStarted = Long.MIN_VALUE;
        }

        public void abort(double now) {
            if (isInspecting(now)) {
                cancelInspect(now);
            }
            if (action != Action.NONE) {
                capturePrevious(now);
                action = Action.NONE;
                actionExpires = now;
            }
            leapDescending = false;
            leapDescentAt = Double.NEGATIVE_INFINITY;
            comboIndex = -1;
            lastBasicAt = Double.NEGATIVE_INFINITY;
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
            double cadence = Double.isFinite(attackDelayTicks) ? Math.clamp(attackDelayTicks, 8.0, 26.0) : 13.0;
            double window = Math.max(18.0, Math.min(40.0, cadence + 14.0));
            comboIndex = (now - lastBasicAt > window) ? 0 : (comboIndex + 1) % 3;
            lastBasicAt = now;
            Action next = switch (comboIndex) {
                case 0 -> Action.BASIC_1;
                case 1 -> Action.BASIC_2;
                default -> Action.BASIC_3;
            };
            double dur = Math.clamp(cadence * 0.96, 10.0, 22.0);
            beginAction(next, now, dur, now + dur);
            return next;
        }

        public void beginAction(Action next, double now, double duration, double expires) {
            if (isInspecting(now)) {
                inspectStart = Double.NEGATIVE_INFINITY;
                inspectCancelStart = Double.NEGATIVE_INFINITY;
            }
            if (action == Action.NONE && sprintWeight > 0.05) {
                sprintEntryResidual = sprintWeight;
                sprintEntryStart = now;
            }
            capturePrevious(now);
            action = next;
            actionStart = now;
            actionDuration = Math.max(2.0, duration);
            actionExpires = expires;
            if (next != Action.RA_LEAP) {
                leapDescending = false;
                leapDescentAt = Double.NEGATIVE_INFINITY;
            }
        }

        public void updateSustained(Action next, double now, double expires) {
            if (isInspecting(now)) {
                inspectStart = Double.NEGATIVE_INFINITY;
                inspectCancelStart = Double.NEGATIVE_INFINITY;
            }
            if (action != next || !isActiveAt(now)) {
                if (action == Action.NONE && sprintWeight > 0.05) {
                    sprintEntryResidual = sprintWeight;
                    sprintEntryStart = now;
                }
                capturePrevious(now);
                action = next;
                actionStart = now;
                actionDuration = next.duration;
                if (next == Action.RA_LEAP) {
                    leapDescending = false;
                    leapDescentAt = Double.NEGATIVE_INFINITY;
                }
            }
            actionExpires = Math.max(actionExpires, expires);
        }

        public void releaseSustained(Action expected, double now) {
            if (action != Action.NONE && action.sustained && (expected == Action.NONE || action == expected)) {
                capturePrevious(now);
                action = Action.NONE;
                actionExpires = now;
                leapDescending = false;
                leapDescentAt = Double.NEGATIVE_INFINITY;
            }
        }

        public void updateVerticalVelocity(double now, double vy) {
            if (action == Action.RA_LEAP && isActiveAt(now) && vy < -0.01 && !leapDescending) {
                leapDescending = true;
                leapDescentAt = now;
            }
        }

        public void syncExternalState(int heat, float walkP, float walkS) {
            this.heatState = Math.clamp(heat, FurnaceHeat.STATE_NORMAL, FurnaceHeat.STATE_LOCKED_RED);
            this.walkPos = walkP;
            this.walkSpeed = Math.clamp(walkS, 0f, 1.5f);
        }

        public void observeSwing(boolean swinging, double now) {
            if (swinging && !lastSwinging) {
                boolean freshBasic = action.basic && isActiveAt(now) && (now - actionStart) < 3.0;
                if (!freshBasic && (action == Action.NONE || action.basic || !isActiveAt(now))) {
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

        private boolean isActiveAt(double now) {
            if (action == Action.NONE) return false;
            if (action.sustained) return now >= actionStart - 1.0 && now < actionExpires;
            return now >= actionStart - 1.0 && now < actionStart + actionDuration;
        }

        private double currentProgress(double now) {
            if (action == Action.NONE) return 0.0;
            double age = Math.max(0.0, now - actionStart);
            return Math.clamp(age / Math.max(1.0, actionDuration), 0.0, 1.0);
        }

        public Snapshot sample(double now, boolean sprinting, boolean stunned) {
            if (stunned) {
                abort(now);
            }

            if (action != Action.NONE && !isActiveAt(now)) {
                previousAction = action;
                previousProgress = action.sustained ? currentProgress(now) : 1.0;
                blendStart = now;
                action = Action.NONE;
                leapDescending = false;
                leapDescentAt = Double.NEGATIVE_INFINITY;
            }

            if (!Double.isFinite(lastSmoothAt)) {
                lastSmoothAt = now;
                sprintWeight = (sprinting && action == Action.NONE && !isInspecting(now)) ? 1.0 : 0.0;
                overheatWeight = heatState == FurnaceHeat.STATE_OVERHEAT ? 1.0
                        : (heatState != FurnaceHeat.STATE_NORMAL ? 0.45 : 0.0);
            } else if (now > lastSmoothAt + 1e-6) {
                double dt = Math.min(2.5, now - lastSmoothAt);
                lastSmoothAt = now;
                double targetSprint = (sprinting && action == Action.NONE && !isInspecting(now)) ? 1.0 : 0.0;
                double sprintRate = targetSprint > sprintWeight ? 0.56 : 0.68;
                sprintWeight += (targetSprint - sprintWeight) * (1.0 - Math.exp(-dt * sprintRate));
                if (sprintWeight < 1e-4) sprintWeight = 0.0;
                if (sprintWeight > 1.0 - 1e-4) sprintWeight = 1.0;

                double targetHeat = heatState == FurnaceHeat.STATE_OVERHEAT ? 1.0
                        : (heatState != FurnaceHeat.STATE_NORMAL ? 0.45 : 0.0);
                overheatWeight += (targetHeat - overheatWeight) * (1.0 - Math.exp(-dt * 0.25));
                if (overheatWeight < 1e-4) overheatWeight = 0.0;
            }

            double activeSprintResidual = 0.0;
            if (Double.isFinite(sprintEntryStart) && sprintEntryResidual > 1e-4) {
                double ru = Math.clamp((now - sprintEntryStart) / 3.0, 0.0, 1.0);
                if (ru >= 1.0) {
                    sprintEntryStart = Double.NEGATIVE_INFINITY;
                    sprintEntryResidual = 0.0;
                } else {
                    activeSprintResidual = sprintEntryResidual * (1.0 - smooth(ru));
                }
            }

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
                double span = action == Action.NONE ? BLEND_TICKS + 0.8 : BLEND_TICKS;
                double ba = Math.clamp((now - blendStart) / span, 0.0, 1.0);
                if (ba >= 1.0) {
                    blendStart = Double.NEGATIVE_INFINITY;
                    if (action == Action.NONE) previousAction = Action.NONE;
                } else {
                    blendAlpha = smooth(ba);
                }
            }

            double age = action == Action.NONE ? 0.0 : Math.max(0.0, now - actionStart);
            double prog = action == Action.NONE ? 0.0 : Math.clamp(age / Math.max(1.0, actionDuration), 0.0, 1.0);
            double descProg = (leapDescending && Double.isFinite(leapDescentAt))
                    ? Math.clamp((now - leapDescentAt) / 3.2, 0.0, 1.0)
                    : 0.0;

            return new Snapshot(
                    action, prog, age,
                    previousAction, previousProgress, blendAlpha,
                    sprintWeight, activeSprintResidual,
                    heatState, overheatWeight,
                    leapDescending, descProg,
                    inspectProg, inspectCancelFrom, inspectCancelAlpha,
                    walkPos, walkSpeed, now);
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private FlameDaoPoseTracker() {}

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
                    || !living.getMainHandItem().is(ModItems.LIEYANJIAN.get());
        });
    }

    /** Handles owner-only {@link FlameSkillViewPayload} cues (E-A / E-B / R-A / R-B / CANCEL). */
    public static Action receiveSkillPayload(FlameSkillViewPayload cue, LivingEntity actor) {
        if (cue == null || !cue.valid() || actor == null) return Action.NONE;
        var t = getOrCreate(actor.getId());
        double now = actor.tickCount;
        return switch (cue.action()) {
            case CAGE_FIRE -> {
                double dur = Math.max(8.0, cue.ticks());
                t.beginAction(Action.EA_CAST, now, dur, now + dur);
                yield Action.EA_CAST;
            }
            case BURST_READY -> {
                t.updateSustained(Action.EB_CHARGE, now, now + Math.max(8, cue.ticks() + 2));
                yield Action.EB_CHARGE;
            }
            case BURST_FIRE -> {
                double dur = Math.max(8.0, cue.ticks());
                t.beginAction(Action.EB_ERUPT, now, dur, now + dur);
                yield Action.EB_ERUPT;
            }
            case SEA_FLIGHT -> {
                t.updateSustained(Action.RA_LEAP, now, now + Math.max(16, cue.ticks() + 4));
                yield Action.RA_LEAP;
            }
            case SEA_LAND -> {
                double dur = Math.max(9.0, cue.ticks());
                t.beginAction(Action.RA_LAND, now, dur, now + dur);
                yield Action.RA_LAND;
            }
            case ARMOR -> {
                double dur = Math.max(14.0, cue.ticks());
                t.beginAction(Action.RB_ARMOR, now, dur, now + dur);
                yield Action.RB_ARMOR;
            }
            case CANCEL -> {
                t.releaseSustained(Action.NONE, now);
                yield Action.NONE;
            }
            default -> Action.NONE;
        };
    }

    /** Handles owner-side {@link AbilityVfxPayload} for Q Flame Slash and W Flame Step. */
    public static Action receiveOwnerVfx(AbilityVfxPayload cue, LivingEntity actor) {
        if (cue == null || !cue.valid() || actor == null || cue.theme() != 2) return Action.NONE;
        if (FurnaceFeedback.contact(cue)) return Action.NONE;
        var t = getOrCreate(actor.getId());
        double now = actor.tickCount;
        if (cue.kind() == AbilityVfxGeometry.CANCEL) {
            if (cue.angle() == 0 || cue.variant() == 2 || cue.variant() == 3) {
                t.releaseSustained(Action.NONE, now);
            }
            return Action.NONE;
        }
        if (FlameStepVfx.sides(cue) && cue.angle() == 0) {
            t.updateSustained(Action.W_DASH, now, now + 24.0);
            return Action.W_DASH;
        }
        if (FlameStepVfx.finish(cue)) {
            t.beginAction(Action.W_SLASH, now, Action.W_SLASH.duration, now + Action.W_SLASH.duration);
            return Action.W_SLASH;
        }
        if (FlameSlashMotion.owns(cue)) {
            double dur = Math.max(Action.Q_SLASH.duration, Math.min(12.0, cue.life() + 1.5));
            t.beginAction(Action.Q_SLASH, now, dur, now + dur);
            return Action.Q_SLASH;
        }
        return Action.NONE;
    }

    /**
     * Observes public theme-2 world VFX packets so remote/third-person observers see full
     * Q / W / E-A / E-B / R-A / R-B skeletal stances without modifying any network protocol.
     */
    public static void observeWorldVfx(AbilityVfxPayload p, LivingEntity actor) {
        if (p == null || !p.valid() || actor == null || p.personal() || p.theme() != 2) return;
        var mc = Minecraft.getInstance();
        if (mc != null && actor == mc.player) return;
        var t = getOrCreate(actor.getId());
        if (p.started() < t.lastVfxStarted) return;
        t.lastVfxStarted = p.started();
        double now = actor.tickCount;

        if (p.kind() == AbilityVfxGeometry.CANCEL) {
            t.releaseSustained(Action.NONE, now);
            return;
        }
        if (FlameSlashMotion.owns(p)) {
            t.beginAction(Action.Q_SLASH, now, Action.Q_SLASH.duration, now + Action.Q_SLASH.duration);
            return;
        }
        if (FlameStepVfx.sides(p)) {
            t.updateSustained(Action.W_DASH, now, now + 10.0);
            return;
        }
        if (FlameStepVfx.finish(p)) {
            t.beginAction(Action.W_SLASH, now, Action.W_SLASH.duration, now + Action.W_SLASH.duration);
            return;
        }
        switch (p.variant()) {
            case 4 -> {
                if (p.kind() == AbilityVfxGeometry.SEAL || p.kind() == AbilityVfxGeometry.BURST) {
                    t.beginAction(Action.EA_CAST, now, Action.EA_CAST.duration, now + Action.EA_CAST.duration);
                }
            }
            case 5 -> {
                if (p.kind() == AbilityVfxGeometry.CHARGE) {
                    t.updateSustained(Action.EB_CHARGE, now, now + 10.0);
                } else if (p.kind() == AbilityVfxGeometry.BURST) {
                    t.beginAction(Action.EB_ERUPT, now, Action.EB_ERUPT.duration, now + Action.EB_ERUPT.duration);
                }
            }
            case 6 -> {
                if (p.kind() == AbilityVfxGeometry.SEAL && (int) p.angle() != 360) {
                    t.updateSustained(Action.RA_LEAP, now, now + 26.0);
                } else if (p.kind() == AbilityVfxGeometry.BURST
                        || (p.kind() == AbilityVfxGeometry.SEAL && (int) p.angle() == 360)) {
                    t.beginAction(Action.RA_LAND, now, Action.RA_LAND.duration, now + Action.RA_LAND.duration);
                }
            }
            case 7 -> {
                if (p.kind() == AbilityVfxGeometry.SHIELD || p.kind() == AbilityVfxGeometry.SEAL) {
                    t.beginAction(Action.RB_ARMOR, now, Action.RB_ARMOR.duration, now + Action.RB_ARMOR.duration);
                }
            }
            default -> {
                if (FlameMajorVfx.owns(p) && p.kind() == AbilityVfxGeometry.BURST) {
                    t.beginAction(Action.EB_ERUPT, now, Action.EB_ERUPT.duration, now + Action.EB_ERUPT.duration);
                }
            }
        }
    }

    public static void syncLocal(LivingEntity actor) {
        if (actor == null) return;
        var t = getOrCreate(actor.getId());
        int heat = ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY);
        t.syncExternalState(heat, actor.walkAnimation.position(), actor.walkAnimation.speed());
        t.updateVerticalVelocity(actor.tickCount, actor.getDeltaMovement().y);

        int place = ClientDataHolder.placementType();
        if (place == 104) {
            t.updateSustained(Action.EA_AIM, actor.tickCount, actor.tickCount + 6.0);
        } else if (place == 106) {
            t.updateSustained(Action.RA_AIM, actor.tickCount, actor.tickCount + 6.0);
        } else if (t.action == Action.EA_AIM || t.action == Action.RA_AIM) {
            t.releaseSustained(t.action, actor.tickCount);
        }
    }

    public static Snapshot sample(LivingEntity actor, float partial) {
        var t = getOrCreate(actor.getId());
        var mc = Minecraft.getInstance();
        boolean local = mc != null && actor == mc.player;
        if (local) {
            syncLocal(actor);
            if (!mc.options.getCameraType().isFirstPerson()) {
                t.observeSwing(actor.isSwinging(), actor.tickCount + partial);
            }
        } else {
            int heat = FlameHeldView.remoteState(EnemyHealthBars.visible(actor));
            t.syncExternalState(heat, actor.walkAnimation.position(partial), actor.walkAnimation.speed(partial));
            t.updateVerticalVelocity(actor.tickCount + partial, actor.getDeltaMovement().y);
            t.observeSwing(actor.isSwinging(), actor.tickCount + partial);
        }
        boolean stunned = local && (ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.buffTicks("g1_silence") > 0);
        return t.sample(actor.tickCount + partial, actor.isSprinting(), stunned);
    }

    /** Smooth furnace-garb directive linking cloak, pauldrons, and furnace glow to active moves. */
    public static GarbDirective garbDirective(Snapshot snap) {
        if (snap == null) return GarbDirective.NEUTRAL;
        float sprint = (float) snap.sprintWeight();
        float heat = (float) snap.overheatWeight();
        float cloakPitch = 0.14f * sprint + 0.04f * heat;
        float cloakRoll = 0f;
        float pauldronLift = 0.05f * heat;
        float furnaceFlare = heat;
        float inspectGlow = 0f;

        if (snap.active()) {
            double p = snap.actionProgress();
            double pulse = Math.sin(Math.PI * Math.clamp(p, 0.0, 1.0));
            switch (snap.action()) {
                case BASIC_1 -> {
                    cloakRoll -= (float) (0.14 * pulse);
                    cloakPitch += (float) (0.06 * pulse);
                }
                case BASIC_2 -> {
                    cloakRoll += (float) (0.14 * pulse);
                    cloakPitch += (float) (0.06 * pulse);
                }
                case BASIC_3 -> {
                    cloakRoll -= (float) (0.18 * pulse);
                    cloakPitch += (float) (0.08 * pulse);
                }
                case Q_SLASH -> {
                    cloakRoll += (float) (0.18 * Math.sin(Math.PI * 2.0 * p));
                    cloakPitch += (float) (0.12 * pulse);
                    furnaceFlare = Math.max(furnaceFlare, (float) (0.55 * pulse));
                }
                case W_DASH -> {
                    cloakPitch += 0.30f;
                    pauldronLift += 0.08f;
                    furnaceFlare = Math.max(furnaceFlare, 0.75f);
                }
                case W_SLASH -> {
                    cloakPitch += (float) (0.18 * pulse);
                    cloakRoll += (float) (0.20 * pulse);
                }
                case EA_AIM -> {
                    cloakPitch += 0.06f;
                    pauldronLift += 0.06f;
                }
                case EA_CAST -> {
                    cloakPitch += (float) (0.16 * pulse);
                    pauldronLift += (float) (0.10 * pulse);
                    furnaceFlare = Math.max(furnaceFlare, (float) (0.65 * pulse));
                }
                case EB_CHARGE -> {
                    cloakPitch += 0.10f;
                    pauldronLift += 0.14f;
                    furnaceFlare = Math.max(furnaceFlare, 0.85f);
                }
                case EB_ERUPT -> {
                    cloakPitch += (float) (0.34 * pulse);
                    pauldronLift += (float) (0.20 * pulse);
                    furnaceFlare = Math.max(furnaceFlare, (float) (0.7 + 0.3 * pulse));
                }
                case RA_AIM -> {
                    cloakPitch += 0.08f;
                    pauldronLift += 0.08f;
                }
                case RA_LEAP -> {
                    cloakPitch += snap.leapDescending() ? 0.36f : 0.24f;
                    pauldronLift += 0.16f;
                    furnaceFlare = Math.max(furnaceFlare, 0.90f);
                }
                case RA_LAND -> {
                    cloakPitch += (float) (0.32 * pulse);
                    pauldronLift += (float) (0.18 * pulse);
                    furnaceFlare = Math.max(furnaceFlare, (float) (0.75 + 0.25 * pulse));
                }
                case RB_ARMOR -> {
                    cloakPitch += (float) (0.24 * pulse);
                    pauldronLift += (float) (0.22 * pulse);
                    furnaceFlare = Math.max(furnaceFlare, (float) (0.8 + 0.2 * pulse));
                }
                case NONE -> {}
            }
        }
        if (snap.inspectProgress() >= 0.0) {
            double iu = snap.inspectProgress();
            inspectGlow = (float) Math.sin(Math.PI * Math.clamp((iu - 0.12) / 0.62, 0.0, 1.0));
            cloakPitch += 0.04f * inspectGlow;
        }
        return new GarbDirective(cloakPitch, cloakRoll, pauldronLift, furnaceFlare, inspectGlow);
    }

    public static double smooth(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
