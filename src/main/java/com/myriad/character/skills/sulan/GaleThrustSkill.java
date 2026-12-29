package com.myriad.character.skills.sulan;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime.DashOutcome;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.combat.InputFailure;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Q: 疾风突刺 — manual 9-block dash; passing a Wind Eye detonates the first eye for a 3.2-block vortex slash
 * and an 80% first-leg CD refund. Detonating on leg 1/2 opens a 50-real-tick (2.5s) manual recast window
 * (up to 2 recasts, 20 mana + 30t cooldown floor each, 2-action-tick locked-direction windup).
 * Damage uses per-target distinct-leg scaling 100% / 65% / 50%.
 */
public final class GaleThrustSkill extends AbilitySkill {
    public static final int DASH_TICKS = 4, VORTEX_SLOW_TICKS = 20, MIN_REFUNDED_COOLDOWN_TICKS = 10;
    public static final double RANGE = 9, PATH_RADIUS = 1.5, VORTEX_RADIUS = 3.2, COOLDOWN_REFUND_RATE = .80;
    public static final float VORTEX_SLOW_RATE = .20f;
    public static final float RECAST_MANA = 20f;
    public static final int RECAST_WINDOW_TICKS = 50;
    public static final int RECAST_WINDUP_TICKS = 2;
    public static final int RECAST_COOLDOWN_FLOOR_TICKS = 30;
    public static final int MAX_RECASTS = 2;
    public static final String RECAST_BUFF_KEY = "g1_sulan_n1_recast";

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(45, 16, .45f).segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula VORTEX_DAMAGE =
            AbilityDamageFormula.bonusPhysical(40, 14, .40f).segment("skill.myriad.damage.segment.splash", 1);

    /** Per-owner Q chain state: window timing, pending windup, locked eye/direction and target leg counters. */
    private static final class Chain {
        long windowEnd;
        int nextStage;
        boolean pending;
        long pendingSeq;
        Cast pendingCast;
        int pendingStage;
        Vec3 lockedDir;
        int lockedEyeId;
        long impulse;
        long tickerSeq;
        long legSeq;
        int activeStage = 1;
        final Map<UUID, Integer> targetLegHits = new HashMap<>();
    }

    private static final Map<UUID, Chain> CHAINS = new HashMap<>();

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, VORTEX_DAMAGE);
    }

    public GaleThrustSkill(Definition definition) {
        super(definition);
    }

    public static float repeatScale(int distinctLegHitIndex) {
        return distinctLegHitIndex <= 1 ? 1.0f : distinctLegHitIndex == 2 ? 0.65f : 0.50f;
    }

    @Override public boolean hasOwnCastSound() {
        return true;
    }

    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        WindWalkingBladeSkill.trackSkillDash(c, phase);
        WindCastCues.dash(c, phase, direction, currentStage(c.player));
    }

    @Override public void windupPose(Cast c, boolean winding) {
        if (winding) {
            WindCastCues.windup(c, true);
            return;
        }
        Chain ch = CHAINS.get(c.player.getUUID());
        if (ch == null || !ch.pending || ch.pendingCast != c) return;
        Vec3 dir = ch.lockedDir == null ? c.forward(1) : ch.lockedDir;
        int stage = ch.pendingStage;
        closeChain(c.player);
        WindCastCues.dash(c, DashPose.CANCEL, dir, stage);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.arc(c, c.player.position(), 1.4, 55);
    }

    @Override public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0;
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return InputFailure.ROOT;
    }

    @Override public boolean recastAvailable(Cast c) {
        Chain ch = CHAINS.get(c.player.getUUID());
        if (ch == null || ch.pending || ch.windowEnd <= 0) return false;
        if (c.now() >= ch.windowEnd) return false;
        return ch.nextStage >= 2 && ch.nextStage <= 1 + MAX_RECASTS;
    }

    @Override public void release(Cast c) {
        Chain ch = resetChain(c.player);
        ch.activeStage = 1;
        ch.legSeq++;
        launchLeg(c, 1, c.forward(1), false, 0, ch.legSeq);
    }

    @Override public void recast(Cast c) {
        ServerPlayer p = c.player;
        Chain ch = CHAINS.get(p.getUUID());
        if (ch == null || ch.pending || ch.windowEnd <= 0 || c.now() >= ch.windowEnd) return;
        int stage = ch.nextStage;
        if (stage < 2 || stage > 1 + MAX_RECASTS) return;

        Vec3 origin = p.position();
        Vec3 dir = c.forward(1);
        Vec3 clippedEnd = clipAimEnd(p.level(), p, origin, dir, RANGE);
        WindEyes.Eye eye = findReachableEyeOnAim(p, origin, clippedEnd);

        InputFailure failure = null;
        if (eye == null) failure = InputFailure.TARGET;
        else if (!TrainingMode.isNoMana(p) && c.data.getMana() < RECAST_MANA) failure = InputFailure.MANA;
        else if (clippedEnd.distanceToSqr(origin) < 0.04) failure = InputFailure.TARGET;
        if (failure != null) {
            SulanAudio.play(p, "reject", 0.55f, 1.0f, true);
            failure.send(p);
            return;
        }
        if (!WindEyes.lockFirstEye(p, eye.id())) {
            SulanAudio.play(p, "reject", 0.55f, 1.0f, true);
            InputFailure.TARGET.send(p);
            return;
        }

        long seq = ++ch.pendingSeq;
        ch.pending = true;
        ch.pendingCast = c;
        ch.pendingStage = stage;
        ch.lockedDir = dir;
        ch.lockedEyeId = eye.id();
        ch.windowEnd = 0;
        ch.nextStage = 0;
        ch.activeStage = stage;
        syncWindow(p, 0, 0);
        WindVisuals.galeDangerTelegraph(c, origin, clippedEnd, PATH_RADIUS, 4);
        c.windup(RECAST_WINDUP_TICKS, 0, () -> launchRecast(c, seq, stage, dir, eye.id()));
    }

    private static void launchRecast(Cast c, long seq, int stage, Vec3 dir, int eyeId) {
        ServerPlayer p = c.player;
        Chain ch = CHAINS.get(p.getUUID());
        if (ch == null || !ch.pending || ch.pendingSeq != seq || ch.pendingCast != c) return;

        boolean eyeActive = false;
        for (WindEyes.Eye eye : WindEyes.active(p)) {
            if (eye.id() == eyeId) {
                eyeActive = true;
                break;
            }
        }
        boolean valid = AbilityRuntime.valid(p)
                && "sulan".equals(c.data.getCharacterId())
                && c.data.getBuff("g1_stun") <= 0
                && c.data.getBuff("g1_root") <= 0
                && !SilenceSystem.isSilenced(p)
                && eyeActive
                && (TrainingMode.isNoMana(p) || c.data.getMana() >= RECAST_MANA);
        double rate = Math.max(0.0001, ActionTime.multiplier(p.getUUID(), c.now()));
        Vec3 initialStep = dir.scale(RANGE * rate / DASH_TICKS);
        if (valid && !AbilityTargeting.clearSweep(p, initialStep)) valid = false;

        if (!valid) {
            closeChain(p);
            WindCastCues.dash(c, DashPose.CANCEL, dir, stage);
            return;
        }

        ch.pending = false;
        ch.pendingCast = null;
        ch.pendingStage = 0;
        ch.windowEnd = 0;
        ch.nextStage = 0;
        ch.tickerSeq++;
        ch.legSeq++;
        long legSeq = ch.legSeq;
        ch.lockedDir = dir;
        ch.lockedEyeId = eyeId;
        ch.activeStage = stage;

        if (!TrainingMode.isNoMana(p)) c.data.spendMana(RECAST_MANA);
        if (!TrainingMode.isNoCooldown(p)) {
            int current = c.data.getCooldown(c.skill.getId());
            if (current < RECAST_COOLDOWN_FLOOR_TICKS) c.data.setCooldown(c.skill.getId(), RECAST_COOLDOWN_FLOOR_TICKS);
        }
        if (p.connection != null) PlayerDataProvider.syncToClient(p);
        launchLeg(c, stage, dir, true, eyeId, legSeq);
    }

    private static void launchLeg(Cast c, int stage, Vec3 dir, boolean recast, int lockedEyeId, long legSeq) {
        c.offensiveAction();
        ServerPlayer p = c.player;
        SulanAudio.play(p, "dash" + stage, 0.58f, 1.0f, false);
        boolean[] detonated = {false};
        Map<UUID, Integer> legHits = new HashMap<>();
        Vec3 delta = dir.scale(RANGE);
        c.actionDash(delta, DASH_TICKS, PATH_RADIUS,
                (target, first) -> applyPathHit(c, target, legHits),
                (from, to) -> {
                    if (!detonated[0]) tryDetonateEye(c, from, to, stage, recast, lockedEyeId, detonated, legHits);
                },
                outcome -> onLegEnd(c, stage, legSeq, outcome, detonated[0]),
                false, false);
    }

    private static void applyPathHit(Cast c, LivingEntity target, Map<UUID, Integer> legHits) {
        int hitLeg = legHitIndex(c.player, legHits, target.getUUID());
        float amount = DAMAGE.value(c) * repeatScale(hitLeg);
        if (c.damage(target, amount, DAMAGE.kind())) WindVisuals.cut(c, target, .62, 55);
    }

    private static void tryDetonateEye(Cast c, Vec3 from, Vec3 to, int stage, boolean recast,
            int lockedEyeId, boolean[] detonated, Map<UUID, Integer> legHits) {
        if (detonated[0]) return;
        WindEyes.Eye eye = recast
                ? findLockedEyeOnSegment(c.player, from, to, lockedEyeId)
                : WindEyes.findFirstOnSegment(c.player, from, to, WindEyes.TRIGGER_RADIUS, 0);
        if (eye == null || !WindEyes.detonate(c.player, eye.id())) return;
        detonated[0] = true;
        float vortexBase = VORTEX_DAMAGE.value(c);
        for (var target : c.enemies(eye.pos(), VORTEX_RADIUS)) {
            int hitLeg = legHitIndex(c.player, legHits, target.getUUID());
            c.damageRapid(target, vortexBase * repeatScale(hitLeg), VORTEX_DAMAGE.kind());
            c.slow(target, VORTEX_SLOW_RATE, VORTEX_SLOW_TICKS);
        }
        WindVisuals.vortexDetonate(c, eye.pos(), VORTEX_RADIUS);
        if (stage == 1) refundFirstLegCooldown(c);
    }

    private static void refundFirstLegCooldown(Cast c) {
        int remaining = c.data.getCooldown(c.skill.getId());
        if (remaining <= 0) return;
        int kept = Math.max(MIN_REFUNDED_COOLDOWN_TICKS, (int) Math.round(remaining * (1.0 - COOLDOWN_REFUND_RATE)));
        int next = Math.min(remaining, kept);
        if (next == remaining) return;
        c.data.setCooldown(c.skill.getId(), next);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }

    private static int legHitIndex(ServerPlayer p, Map<UUID, Integer> legHits, UUID targetId) {
        Integer cached = legHits.get(targetId);
        if (cached != null) return cached;
        Chain ch = CHAINS.get(p.getUUID());
        int index = ch == null ? 1 : ch.targetLegHits.merge(targetId, 1, Integer::sum);
        legHits.put(targetId, index);
        return index;
    }

    private static WindEyes.Eye findLockedEyeOnSegment(ServerPlayer p, Vec3 from, Vec3 to, int lockedEyeId) {
        if (p == null || lockedEyeId <= 0) return null;
        WindEyes.Eye locked = null;
        List<WindEyes.EyeRef> refs = new ArrayList<>(1);
        for (WindEyes.Eye eye : WindEyes.active(p)) {
            if (eye.id() == lockedEyeId) {
                locked = eye;
                refs.add(eye.ref());
                break;
            }
        }
        if (locked == null) return null;
        WindEyes.EyeRef selected = WindEyes.selectFirstOnSegment(refs, from, to,
                WindEyes.TRIGGER_RADIUS, DuelClock.now(p), 0);
        return selected == null ? null : locked;
    }

    private static void onLegEnd(Cast c, int stage, long legSeq, DashOutcome outcome, boolean detonated) {
        ServerPlayer p = c.player;
        AbilityVisuals.burst(c, p.position(), .68);
        Chain ch = CHAINS.get(p.getUUID());
        if (ch == null || ch.legSeq != legSeq) {
            WindEyes.clearLockedFirstEye(p);
            return;
        }
        ch.lockedEyeId = 0;
        ch.lockedDir = null;
        WindEyes.clearLockedFirstEye(p);
        if (outcome == DashOutcome.COMPLETED && detonated && stage < 1 + MAX_RECASTS) {
            openWindow(c, ch, stage + 1);
        } else {
            closeChain(p);
        }
    }

    private static void openWindow(Cast c, Chain ch, int nextStage) {
        ServerPlayer p = c.player;
        long now = DuelClock.now(p);
        ch.windowEnd = now + RECAST_WINDOW_TICKS;
        ch.nextStage = nextStage;
        ch.pending = false;
        ch.pendingCast = null;
        ch.pendingStage = 0;
        ch.lockedDir = null;
        ch.lockedEyeId = 0;
        ch.impulse = KnockbackBuffer.impulseToken(p);
        long ticker = ++ch.tickerSeq;
        syncWindow(p, RECAST_WINDOW_TICKS, nextStage);
        startTicker(c, ticker);
    }

    private static void startTicker(Cast c, long tickerId) {
        c.whileActive(RECAST_WINDOW_TICKS + 64, age -> {
            final ServerPlayer p = c.player;
            Chain ch = CHAINS.get(p.getUUID());
            if (ch == null || ch.tickerSeq != tickerId) return false;
            if (!AbilityRuntime.valid(p) || !"sulan".equals(PlayerDataProvider.get(p).getCharacterId())) {
                closeChain(p);
                return false;
            }
            PlayerData d = PlayerDataProvider.get(p);
            long now = DuelClock.now(p);
            boolean controlled = d.getBuff("g1_stun") > 0 || d.getBuff("g1_root") > 0
                    || SilenceSystem.isSilenced(p)
                    || KnockbackBuffer.impulseToken(p) != ch.impulse;
            if (ch.pending) {
                if (controlled) {
                    Cast pending = ch.pendingCast;
                    if (pending != null) pending.cancelCast();
                    else closeChain(p);
                }
                return CHAINS.get(p.getUUID()) == ch;
            }
            if (ch.windowEnd <= 0 || now >= ch.windowEnd) {
                closeChain(p);
                return false;
            }
            if (controlled) {
                closeChain(p);
                return false;
            }
            int remaining = (int) Math.min(RECAST_WINDOW_TICKS, ch.windowEnd - now);
            if (remaining < 1) {
                closeChain(p);
                return false;
            }
            syncWindow(p, remaining, ch.nextStage);
            return true;
        }, () -> {});
    }

    private static void syncWindow(ServerPlayer p, int remaining, int stage) {
        PlayerData d = PlayerDataProvider.get(p);
        int window = Math.clamp(remaining, 0, RECAST_WINDOW_TICKS);
        int stageValue = window > 0 ? Math.clamp(stage, 0, 3) : 0;
        if (d.getBuff(RECAST_BUFF_KEY) != window) {
            d.setBuff(RECAST_BUFF_KEY, window);
            if (p.connection != null) PlayerDataProvider.syncToClient(p);
        }
        WindEyes.setQState(p, window, stageValue);
    }

    private static void closeChain(ServerPlayer p) {
        if (p == null) return;
        Chain ch = CHAINS.remove(p.getUUID());
        if (ch != null) {
            ch.windowEnd = 0;
            ch.nextStage = 0;
            ch.pending = false;
            ch.pendingCast = null;
            ch.pendingStage = 0;
            ch.lockedDir = null;
            ch.lockedEyeId = 0;
            ch.tickerSeq++;
            ch.legSeq++;
        }
        syncWindow(p, 0, 0);
        WindEyes.clearLockedFirstEye(p);
    }

    private static Chain resetChain(ServerPlayer p) {
        Chain ch = CHAINS.computeIfAbsent(p.getUUID(), ignored -> new Chain());
        ch.windowEnd = 0;
        ch.nextStage = 0;
        ch.pending = false;
        ch.pendingCast = null;
        ch.pendingStage = 0;
        ch.lockedDir = null;
        ch.lockedEyeId = 0;
        ch.tickerSeq++;
        ch.legSeq++;
        ch.targetLegHits.clear();
        ch.activeStage = 1;
        syncWindow(p, 0, 0);
        WindEyes.clearLockedFirstEye(p);
        return ch;
    }

    private static int currentStage(ServerPlayer p) {
        Chain ch = p == null ? null : CHAINS.get(p.getUUID());
        return ch == null || ch.activeStage < 1 ? 1 : ch.activeStage;
    }

    /** True while the Q recast input window is open or an accepted recast windup is pending. */
    public static boolean hasOpenWindow(ServerPlayer p) {
        if (p == null) return false;
        Chain ch = CHAINS.get(p.getUUID());
        if (ch == null) return false;
        if (ch.pending) return true;
        return ch.windowEnd > 0 && DuelClock.now(p) < ch.windowEnd;
    }

    /** Live input-window remaining ticks for HUD/preview; 0 when closed. */
    public static int windowTicks(ServerPlayer p) {
        if (p == null) return 0;
        Chain ch = CHAINS.get(p.getUUID());
        if (ch == null || ch.pending || ch.windowEnd <= 0) return 0;
        long remaining = ch.windowEnd - DuelClock.now(p);
        return (int) Math.clamp(remaining, 0, RECAST_WINDOW_TICKS);
    }

    /** Cancels the open Q window/pending recast and clears the synced lock without paying any cost. */
    public static void cancelWindow(ServerPlayer p) {
        cancelActiveWindow(p);
    }

    /** Any other active skill commit closes the Q window immediately. */
    public static void onOtherActiveSkillCommitted(ServerPlayer p) {
        cancelActiveWindow(p);
    }

    private static void cancelActiveWindow(ServerPlayer p) {
        if (p == null) return;
        Chain ch = CHAINS.get(p.getUUID());
        if (ch == null) return;
        Cast pending = ch.pending ? ch.pendingCast : null;
        closeChain(p);
        if (pending != null) pending.cancelCast();
    }

    public static void clear(ServerPlayer p) {
        if (p == null) return;
        Chain ch = CHAINS.remove(p.getUUID());
        PlayerData d = PlayerDataProvider.get(p);
        int buff = d == null ? 0 : d.getBuff(RECAST_BUFF_KEY);
        boolean hadEyeState = WindEyes.qWindowTicks(p) != 0 || WindEyes.qStage(p) != 0
                || WindEyes.lockedFirstEyeId(p) != 0;
        if (ch == null && buff == 0 && !hadEyeState) return;
        if (ch != null) {
            ch.windowEnd = 0;
            ch.nextStage = 0;
            ch.pending = false;
            ch.pendingCast = null;
            ch.pendingStage = 0;
            ch.lockedDir = null;
            ch.lockedEyeId = 0;
            ch.tickerSeq++;
            ch.legSeq++;
            ch.targetLegHits.clear();
        }
        if (d != null && buff != 0) {
            d.setBuff(RECAST_BUFF_KEY, 0);
            if (p.connection != null) PlayerDataProvider.syncToClient(p);
        }
        if (ch != null || hadEyeState) {
            WindEyes.setQState(p, 0, 0);
            WindEyes.clearLockedFirstEye(p);
        }
    }

    public static void clearAll() {
        CHAINS.clear();
    }

    /** Cuts the horizontal aim segment at the first solid wall/barrier the dash body cannot enter. */
    public static Vec3 clipAimEnd(Level level, Player player, Vec3 from, Vec3 dir, double range) {
        if (level == null || player == null || from == null || dir == null || range <= 0) return from;
        Vec3 flat = dir.multiply(1, 0, 1);
        if (flat.lengthSqr() < 1.0E-8) return from;
        Vec3 heading = flat.normalize();
        AABB base = player.getBoundingBox().move(from.subtract(player.position()));
        double step = 0.25;
        double traveled = 0;
        Vec3 cursor = from;
        while (traveled + 1.0E-9 < range) {
            double len = Math.min(step, range - traveled);
            Vec3 next = from.add(heading.scale(traveled + len));
            Vec3 delta = next.subtract(cursor);
            BlockPos block = BlockPos.containing(next);
            if (!level.hasChunkAt(block) || !level.getWorldBorder().isWithinBounds(block)) break;
            AABB swept = base.move(cursor.subtract(from)).expandTowards(delta);
            if (!level.noCollision(player, swept)) break;
            if (player instanceof ServerPlayer sp
                    && (IceBarriers.blocksDash(sp, cursor, next) || RivetBarricades.blocksDash(sp, cursor, next))) break;
            cursor = next;
            traveled += len;
        }
        return cursor;
    }

    /** Shared pure first-eye selection on a clipped aim segment using WindEyes' stable selection rules. */
    public static WindEyes.EyeRef findReachableEyeOnAim(List<WindEyes.EyeRef> eyes, Vec3 from, Vec3 to, long now) {
        if (eyes == null || from == null || to == null) return null;
        return WindEyes.selectFirstOnSegment(eyes, from, to, WindEyes.TRIGGER_RADIUS, now, 0);
    }

    /** Client/server shared preview: clip the aim ray against the world, then choose the first reachable eye
     * strictly before any wall stop (never matching an eye behind a wall via the 2.2-block segment end-cap). */
    public static WindEyes.EyeRef findReachableEyeOnAim(Level level, Player player, List<WindEyes.EyeRef> eyes,
            Vec3 from, Vec3 dir, double range, long now) {
        Vec3 clippedEnd = clipAimEnd(level, player, from, dir, range);
        return findReachableEyeOnClippedSegment(level, player, eyes, from, clippedEnd, range, now);
    }

    /** Server-side variant resolving the live Eye instance behind the shared segment selection. */
    public static WindEyes.Eye findReachableEyeOnAim(ServerPlayer player, Vec3 from, Vec3 to) {
        if (player == null || from == null || to == null) return null;
        List<WindEyes.Eye> active = WindEyes.active(player);
        if (active.isEmpty()) return null;
        List<WindEyes.EyeRef> refs = new ArrayList<>(active.size());
        for (WindEyes.Eye eye : active) refs.add(eye.ref());
        WindEyes.EyeRef selected = findReachableEyeOnClippedSegment(
                player.level(), player, refs, from, to, RANGE, DuelClock.now(player));
        if (selected == null) return null;
        for (WindEyes.Eye eye : active) {
            if (eye.id() == selected.id()) return eye;
        }
        return null;
    }

    private static WindEyes.EyeRef findReachableEyeOnClippedSegment(
            Level level, Player player, List<WindEyes.EyeRef> eyes,
            Vec3 from, Vec3 to, double maxRange, long now) {
        if (eyes == null || eyes.isEmpty() || from == null || to == null) return null;
        Vec3 seg = to.subtract(from).multiply(1, 0, 1);
        double segLen = seg.length();
        boolean wallClipped = segLen < maxRange - 0.05;
        Vec3 heading = segLen > 1.0E-6 ? seg.scale(1.0 / segLen) : Vec3.ZERO;
        List<WindEyes.EyeRef> reachable = new ArrayList<>(eyes.size());
        for (WindEyes.EyeRef eye : eyes) {
            if (eye == null || eye.pos() == null || now >= eye.expiresAt()) continue;
            if (wallClipped && segLen > 1.0E-6) {
                double proj = eye.pos().subtract(from).multiply(1, 0, 1).dot(heading);
                if (proj > segLen + 0.05) continue;
            } else if (wallClipped && segLen <= 1.0E-6) {
                continue;
            }
            if (level != null && player != null) {
                double t = segLen <= 1.0E-6 ? 0.0
                        : Math.clamp(eye.pos().subtract(from).multiply(1, 0, 1).dot(heading) / segLen, 0.0, 1.0);
                Vec3 closest = from.add(heading.scale(segLen * t)).add(0, 0.6, 0);
                Vec3 eyeMid = eye.pos().add(0, 0.6, 0);
                if (closest.distanceToSqr(eyeMid) > 0.04
                        && level.clip(new net.minecraft.world.level.ClipContext(closest, eyeMid,
                                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                                net.minecraft.world.level.ClipContext.Fluid.NONE, player))
                                .getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                    continue;
                }
            }
            reachable.add(eye);
        }
        return findReachableEyeOnAim(reachable, from, to, now);
    }
}
