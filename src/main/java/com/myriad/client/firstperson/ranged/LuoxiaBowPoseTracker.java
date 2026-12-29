package com.myriad.client.firstperson.ranged;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

/**
 * Per-entity monotonic third-person pose and garb tracker for Luoxia (落霞).
 *
 * <p>Consumes read-only {@link LuoxiaPoseClient} states and entity locomotion to produce
 * frame-idempotent, smoothly damped aim/sprint/draw/recoil/step/inspect weights so third-person
 * bow poses and {@code HeroGarbRenderer} never snap abruptly back to vanilla idle.
 */
public final class LuoxiaBowPoseTracker {
    private static final double SPRINT_ENTER_RATE = 0.48;
    private static final double SPRINT_EXIT_RATE = 0.56;
    private static final double AIM_ENTER_RATE = 0.72;
    private static final double AIM_EXIT_RATE = 0.24;
    private static final double DRAW_RATE = 0.65;
    private static final double STEP_ENTER_RATE = 0.75;
    private static final double STEP_EXIT_RATE = 0.34;
    private static final double SWEET_RATE = 0.50;
    private static final double ULT_ENTER_RATE = 0.60;
    private static final double ULT_EXIT_RATE = 0.22;
    private static final double RELEASE_HOLD_TICKS = 6.2;
    private static final double VOLLEY_HOLD_TICKS = 11.5;

    public record Snapshot(
            double clockTicks,
            float walkPos,
            float walkSpeed,
            float sprintWeight,
            float aimWeight,
            float drawLevel,
            float recoilWeight,
            float stepWeight,
            float stepDirDeg,
            float cantDeg,
            float sweetWeight,
            float ultWeight,
            float inspectProgress,
            int skill,
            boolean loaded,
            boolean lockedAim,
            float lockedYaw,
            float lockedPitch,
            int arrows,
            String mesh,
            int stage,
            float nock,
            float bowWidth) {}

    public record GarbDirective(
            float sprintWeight,
            float drawWeight,
            float recoilWeight,
            float stepWeight,
            float stepSide,
            float sweetWeight,
            float ultWeight,
            float inspectWeight) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
    }

    private static final class Entry {
        Object level;
        double lastClock = Double.NaN;
        float sprintWeight;
        float aimWeight;
        float drawLevel;
        float stepWeight;
        float stepDirDeg;
        float cantDeg = 24f;
        float sweetWeight;
        float ultWeight;

        int lastSkill = -1;
        int lastToken = -1;
        float lastReleaseWork;
        double releaseAt = Double.NEGATIVE_INFINITY;
        boolean releaseVolleyPending;
        boolean lockedAim;
        float lockedYaw;
        float lockedPitch;
        String lastMesh = "basic";
    }

    private static final Map<Integer, Entry> ENTRIES = new HashMap<>();

    private LuoxiaBowPoseTracker() {}

    public static void reset() {
        ENTRIES.clear();
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            ENTRIES.clear();
            return;
        }
        var level = mc.level;
        ENTRIES.entrySet().removeIf(e -> {
            var ent = level.getEntity(e.getKey());
            return !(ent instanceof LivingEntity living) || !living.isAlive() || living.isSpectator()
                    || !living.getMainHandItem().is(ModItems.GUIXIA_BOW.get());
        });
    }

    public static Snapshot sample(LivingEntity actor, float partial) {
        double clock = actor.level().getGameTime() + (double) partial;
        float walkPos = actor.walkAnimation.position(partial);
        float walkSpeed = Math.min(1f, actor.walkAnimation.speed(partial));
        boolean sprinting = actor.isSprinting() && !actor.isCrouching();

        var cue = LuoxiaPoseClient.pose(actor);
        boolean stepping = LuoxiaPoseClient.stepping(actor);
        float stepDir = stepping ? LuoxiaPoseClient.stepDirection(actor) : 0f;
        float clientRecoil = LuoxiaPoseClient.recoil(actor, partial);
        boolean sweet = LuoxiaPoseClient.inSweetSpot(actor);

        var mc = Minecraft.getInstance();
        double inspectProg = (mc.player != null && actor == mc.player)
                ? LuoxiaPoseClient.FIRST_PERSON.inspectProgress(clock)
                : 0.0;

        Entry entry = ENTRIES.computeIfAbsent(actor.getId(), ignored -> new Entry());
        if (entry.level != actor.level()) {
            resetEntry(entry);
            entry.level = actor.level();
        }
        return sampleEntry(entry, clock, walkPos, walkSpeed, sprinting, cue, stepping, stepDir,
                clientRecoil, sweet, (float) inspectProg);
    }

    /** Pure-math entry sampler used by both runtime rendering and headless GameTest checks. */
    public static Snapshot samplePure(
            Object stateBucket,
            double clock,
            float walkPos,
            float walkSpeed,
            boolean sprinting,
            LuoxiaBowPosePayload cue,
            boolean stepping,
            float stepDirDeg,
            float clientRecoil,
            boolean sweetSpot,
            float inspectProgress) {
        Entry entry = stateBucket instanceof Entry e ? e : new Entry();
        return sampleEntry(entry, clock, walkPos, walkSpeed, sprinting, cue, stepping, stepDirDeg,
                clientRecoil, sweetSpot, inspectProgress);
    }

    public static Object newPureState() {
        return new Entry();
    }

    public static GarbDirective garbDirective(LivingEntity actor, float partial) {
        if (actor == null || !actor.getMainHandItem().is(ModItems.GUIXIA_BOW.get())) {
            return GarbDirective.NEUTRAL;
        }
        Snapshot s = sample(actor, partial);
        float stepSide = s.stepWeight() * (float) Math.sin(Math.toRadians(s.stepDirDeg()));
        float inspectW = s.inspectProgress() > 0f
                ? (float) Math.sin(Math.PI * Math.clamp(s.inspectProgress(), 0f, 1f))
                : 0f;
        return new GarbDirective(
                s.sprintWeight(),
                Math.max(s.aimWeight() * 0.65f, s.drawLevel()),
                s.recoilWeight(),
                s.stepWeight(),
                stepSide,
                s.sweetWeight(),
                s.ultWeight(),
                inspectW);
    }

    private static void resetEntry(Entry e) {
        e.lastClock = Double.NaN;
        e.sprintWeight = 0f;
        e.aimWeight = 0f;
        e.drawLevel = 0f;
        e.stepWeight = 0f;
        e.stepDirDeg = 0f;
        e.cantDeg = 24f;
        e.sweetWeight = 0f;
        e.ultWeight = 0f;
        e.lastSkill = -1;
        e.lastToken = -1;
        e.lastReleaseWork = 0f;
        e.releaseAt = Double.NEGATIVE_INFINITY;
        e.releaseVolleyPending = false;
        e.lockedAim = false;
        e.lockedYaw = 0f;
        e.lockedPitch = 0f;
        e.lastMesh = "basic";
    }

    private static Snapshot sampleEntry(
            Entry e,
            double clock,
            float walkPos,
            float walkSpeed,
            boolean sprinting,
            LuoxiaBowPosePayload cue,
            boolean stepping,
            float stepDirDeg,
            float clientRecoil,
            boolean sweetSpot,
            float inspectProgress) {
        double dt = Double.isFinite(e.lastClock) ? Math.clamp(clock - e.lastClock, 0.0, 2.5) : 0.0;
        if (dt > 0.0 || !Double.isFinite(e.lastClock)) {
            e.lastClock = clock;
        }

        boolean cueLoaded = cue != null && (cue.phase() == Phase.DRAW || cue.phase() == Phase.WINDUP
                || cue.phase() == Phase.LOCK || cue.phase() == Phase.RELOAD);
        boolean cueRelease = cue != null && cue.phase() == Phase.RELEASE;
        boolean cueCancel = cue != null && cue.phase() == Phase.CANCEL;

        if (cueRelease) {
            boolean freshRelease = cue.token() != e.lastToken || cue.skill() != e.lastSkill
                    || Math.abs(cue.work() - e.lastReleaseWork) > 1e-4f
                    || !Double.isFinite(e.releaseAt);
            if (freshRelease) {
                e.releaseAt = clock;
                e.lastToken = cue.token();
                e.lastSkill = cue.skill();
                e.lastReleaseWork = cue.work();
                e.releaseVolleyPending = (cue.skill() == 4 || cue.skill() == 6) && cue.work() < 2.9f;
            }
            if (cue.skill() == 7) {
                e.lockedAim = true;
                e.lockedYaw = cue.yaw();
                e.lockedPitch = cue.pitch();
            }
        } else if (cueLoaded) {
            e.lastSkill = cue.skill();
            e.lastToken = cue.token();
            e.releaseVolleyPending = false;
            if (cue.phase() == Phase.LOCK) {
                e.lockedAim = true;
                e.lockedYaw = cue.yaw();
                e.lockedPitch = cue.pitch();
            } else {
                e.lockedAim = false;
            }
        } else if (cueCancel) {
            e.releaseVolleyPending = false;
            e.lockedAim = false;
        }

        double releaseAge = Double.isFinite(e.releaseAt) ? (clock - e.releaseAt) : Double.POSITIVE_INFINITY;
        double holdWindow = e.releaseVolleyPending ? VOLLEY_HOLD_TICKS : RELEASE_HOLD_TICKS;
        boolean inReleaseFollow = releaseAge >= 0.0 && releaseAge < holdWindow && !cueLoaded && !cueCancel;
        if (!inReleaseFollow && !cueLoaded) {
            e.lockedAim = false;
        }

        int activeSkill = cueLoaded ? cue.skill() : (inReleaseFollow ? e.lastSkill : -1);
        float rawProgress = cueLoaded && cue.maximum() > 0f
                ? Math.clamp(cue.work() / cue.maximum(), 0f, 1f)
                : 0f;

        // Smooth recoil envelope driven either by fresh release age or LuoxiaPoseClient.recoil
        float ageRecoil = (releaseAge >= 0.0 && releaseAge < 5.5)
                ? (float) Math.exp(-releaseAge * 0.62)
                : 0f;
        float recoilBase = Math.max(clientRecoil, ageRecoil);
        float skillKick = switch (activeSkill) {
            case 7 -> 1.32f;
            case 5 -> 1.24f;
            case 1 -> 1.06f;
            case 6 -> 0.96f;
            case 4 -> Math.max(0.68f, 1.08f - 0.14f * e.lastReleaseWork);
            case 2 -> 0.92f;
            default -> 0.84f;
        };
        float recoil = Math.clamp(recoilBase * skillKick, 0f, 1.35f);

        boolean aimingTarget = cueLoaded || inReleaseFollow;
        boolean sprintAllowed = sprinting && !aimingTarget && !stepping && inspectProgress <= 0f;
        boolean ultActive = activeSkill == 6 || activeSkill == 7;

        float targetAim = aimingTarget ? 1f : 0f;
        float targetDraw = cueLoaded ? (0.14f + 0.86f * rawProgress) : 0f;
        float targetSprint = sprintAllowed ? 1f : 0f;
        float targetStep = stepping ? 1f : 0f;
        float targetSweet = (sweetSpot && cueLoaded) ? 1f : 0f;
        float targetUlt = ultActive ? 1f : 0f;

        float targetCant = aimingTarget ? skillCant(activeSkill) : 24f;

        if (dt > 0.0) {
            e.sprintWeight = approach(e.sprintWeight, targetSprint,
                    targetSprint > e.sprintWeight ? SPRINT_ENTER_RATE : SPRINT_EXIT_RATE, dt);
            e.aimWeight = approach(e.aimWeight, targetAim,
                    targetAim > e.aimWeight ? AIM_ENTER_RATE : AIM_EXIT_RATE, dt);
            e.drawLevel = approach(e.drawLevel, targetDraw,
                    targetDraw > e.drawLevel ? DRAW_RATE : 0.95, dt);
            e.stepWeight = approach(e.stepWeight, targetStep,
                    targetStep > e.stepWeight ? STEP_ENTER_RATE : STEP_EXIT_RATE, dt);
            e.sweetWeight = approach(e.sweetWeight, targetSweet, SWEET_RATE, dt);
            e.ultWeight = approach(e.ultWeight, targetUlt,
                    targetUlt > e.ultWeight ? ULT_ENTER_RATE : ULT_EXIT_RATE, dt);
            e.cantDeg = approach(e.cantDeg, targetCant, 0.55, dt);
            if (stepping) {
                float delta = Mth.wrapDegrees(stepDirDeg - e.stepDirDeg);
                e.stepDirDeg = Mth.wrapDegrees(e.stepDirDeg + delta * (float) (1.0 - Math.exp(-0.75 * dt)));
            }
        } else if (e.aimWeight == 0f && targetAim > 0f && e.drawLevel == 0f) {
            // Instant first-frame response when starting fresh in headless single-tick samples.
            e.aimWeight = targetAim * 0.45f;
            e.drawLevel = targetDraw;
            e.cantDeg = targetCant;
            if (stepping) {
                e.stepWeight = 0.5f;
                e.stepDirDeg = stepDirDeg;
            }
        }

        // Reuse LuoxiaBowMotion geometry for consistent stage / serving / width calculation.
        var motion = LuoxiaBowMotion.sample(cue, recoilBase, stepping);
        if (cueLoaded) {
            e.lastMesh = motion.mesh();
        }
        int stage = cueLoaded ? motion.stage() : 0;
        float nock = motion.nock();
        float bowWidth = motion.bowWidth();
        int arrows = cueLoaded ? (activeSkill == 6 ? 3 : 1) : 0;

        return new Snapshot(
                clock,
                walkPos,
                walkSpeed,
                e.sprintWeight,
                e.aimWeight,
                e.drawLevel,
                recoil,
                e.stepWeight,
                e.stepDirDeg,
                e.cantDeg,
                e.sweetWeight,
                e.ultWeight,
                inspectProgress,
                activeSkill,
                cueLoaded,
                e.lockedAim && (cueLoaded || inReleaseFollow),
                e.lockedYaw,
                e.lockedPitch,
                arrows,
                cueLoaded ? motion.mesh() : e.lastMesh,
                stage,
                nock,
                bowWidth);
    }

    private static float skillCant(int skill) {
        return switch (skill) {
            case 0 -> 14f;
            case 1 -> -14f;
            case 2 -> 46f;
            case 4 -> 30f;
            case 5 -> -24f;
            case 6 -> 38f;
            case 7 -> -10f;
            default -> 16f;
        };
    }

    private static float approach(float current, float target, double rate, double dt) {
        float a = (float) (1.0 - Math.exp(-rate * dt));
        float next = current + (target - current) * a;
        return Math.abs(next - target) < 1e-4f ? target : next;
    }
}
