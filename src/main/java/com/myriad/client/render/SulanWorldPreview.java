package com.myriad.client.render;

import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.SulanClientState;
import com.myriad.network.payload.SulanEyesPayload;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Pure client-side, owner-only world preview for Sulan's Q aim/wall-stop and R-A full 3-eye route.
 * Strictly reads local cached {@link SulanClientState#previewEyes(int, long)} and local {@link ClientLevel#clip};
 * never leaks occluded information and never forces camera rotation.
 */
public final class SulanWorldPreview {
    public static final double Q_RANGE = 9.0;
    public static final double ULT_RANGE = ThousandWindDashSkill.RANGE;
    public static final int ULT_MAX_LEGS = ThousandWindDashSkill.MAX_EYES;

    private static final DustParticleOptions CELADON_LINE = new DustParticleOptions(0x8BDAC5, 0.72f);
    private static final DustParticleOptions CELADON_SOFT = new DustParticleOptions(0x74C4B2, 0.58f);
    private static final DustParticleOptions GOLD_RING = new DustParticleOptions(0xE5CB8A, 0.92f);
    private static final DustParticleOptions GOLD_WALL = new DustParticleOptions(0xF5C976, 1.02f);
    private static final DustParticleOptions PORCELAIN = new DustParticleOptions(0xF1F5EA, 0.88f);
    private static final DustParticleOptions ROUTE_BEAD = new DustParticleOptions(0x7CECC8, 0.68f);

    public record HudCue(
            boolean qWindowOpen,
            int qStage,
            int qWindowTicks,
            boolean qTargetReachable,
            boolean qWallBlocked,
            int ultLegCount,
            int ultFirstEyeId) {
        public static final HudCue EMPTY = new HudCue(false, 0, 0, false, false, 0, 0);
    }

    public record AimClip(Vec3 end, boolean wallBlocked, double distance) {}

    private static volatile HudCue current = HudCue.EMPTY;

    private SulanWorldPreview() {}

    public static HudCue currentCue() {
        return current;
    }

    public static void reset() {
        current = HudCue.EMPTY;
    }

    public static void tick(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null || mc.isPaused()) {
            current = HudCue.EMPTY;
            return;
        }
        var data = ClientDataHolder.get();
        if (data == null || !data.modEnabled() || !"sulan".equals(data.characterId())
                || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.getCameraEntity() != mc.player
                || !mc.player.getMainHandItem().is(ModItems.FENGREN.get())) {
            current = HudCue.EMPTY;
            return;
        }

        ClientLevel level = mc.level;
        Player player = mc.player;
        long tick = level.getGameTime();
        SulanEyesPayload latest = SulanClientState.latest(player.getId());
        List<WindEyes.EyeRef> eyes = SulanClientState.previewEyes(player.getId(), tick);
        Vec3 origin = player.position();
        Vec3 aimDir = horizontalDir(player.getLookAngle(), player.getYRot());

        // 1. Q aim & wall-stop preview state
        int qRank = data.skillLevels().getOrDefault("g1_sulan_n1", 0);
        int buffWindow = ClientDataHolder.buffTicks("g1_sulan_n1_recast");
        int payloadWindow = latest != null && latest.ownerView() ? latest.qWindowTicks() : 0;
        int qWindowTicks = Math.max(buffWindow, payloadWindow);
        boolean qWindowOpen = qWindowTicks > 0;
        int qStage = latest != null && latest.ownerView() && latest.qStage() > 0
                ? latest.qStage() : (qWindowOpen ? 2 : 1);
        boolean qReady = qRank > 0 && ClientDataHolder.cooldownTicks(0) <= 0;

        AimClip clip = clipAimEnd(level, player, origin, aimDir, Q_RANGE);
        WindEyes.EyeRef qEye = SulanClientState.firstEyeOnSegment(player.getId(), origin, clip.end(), tick, 0);
        WindEyes.EyeRef unclippedEye = qEye == null && clip.wallBlocked()
                ? SulanClientState.firstEyeOnSegment(player.getId(), origin, origin.add(aimDir.scale(Q_RANGE)), tick, 0)
                : null;
        boolean qTargetReachable = qEye != null;
        boolean qWallBlocked = !qTargetReachable && clip.wallBlocked()
                && (unclippedEye != null || clip.distance() < Q_RANGE - 0.25);

        // 2. R-A full 3-eye route preview state (shares ThousandWindDashSkill.planRoute + hasClearLeg)
        int uaRank = data.skillLevels().getOrDefault("g1_sulan_ua", 0);
        int lockedFirstEye = latest != null && latest.ownerView() ? latest.lockedFirstEyeId() : 0;
        boolean uaReadyOrWindup = uaRank > 0 && (ClientDataHolder.cooldownTicks(3) <= 0 || lockedFirstEye > 0);
        List<WindEyes.EyeRef> ultRoute = uaReadyOrWindup && !eyes.isEmpty()
                ? planClientRoute(origin, player.getEyePosition(), player.getLookAngle(), eyes, tick, lockedFirstEye,
                        (a, b) -> ThousandWindDashSkill.hasClearLeg(level, a, b))
                : List.of();

        current = new HudCue(
                qWindowOpen,
                qStage,
                qWindowTicks,
                qTargetReachable,
                qWallBlocked,
                ultRoute.size(),
                ultRoute.isEmpty() ? 0 : ultRoute.getFirst().id());

        boolean minimal = mc.options.particles().get() == ParticleStatus.MINIMAL
                || ClientPreferences.Option.SULAN_QUALITY.value() == 0;

        // Render Q aim & wall-stop preview particles
        int qPeriod = minimal ? 3 : 2;
        if ((qWindowOpen || (qReady && qEye != null)) && tick % qPeriod == 0) {
            renderQPreview(mc, origin, aimDir, clip, qEye, qWindowOpen, minimal, qPeriod + 1);
        }

        // Render R-A route preview particles
        int ultPeriod = minimal ? 4 : 3;
        if (!ultRoute.isEmpty() && tick % ultPeriod == 0) {
            renderUltRoutePreview(mc, origin, ultRoute, minimal, ultPeriod + 1);
        }
    }

    /** Clips a horizontal aim ray against solid block colliders at body heights (0.5 and 1.2). */
    public static AimClip clipAimEnd(ClientLevel level, Player player, Vec3 from, Vec3 dir, double maxRange) {
        Vec3 flat = horizontalDir(dir, player == null ? 0f : player.getYRot());
        Vec3 unclipped = from.add(flat.scale(maxRange));
        if (level == null) {
            return new AimClip(unclipped, false, maxRange);
        }
        double bestDist = maxRange;
        boolean blocked = false;
        for (double h : new double[]{0.5, 1.2}) {
            Vec3 a = from.add(0, h, 0);
            Vec3 b = unclipped.add(0, h, 0);
            var hit = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                double d = a.distanceTo(hit.getLocation());
                if (d < bestDist) {
                    bestDist = d;
                    blocked = true;
                }
            }
        }
        if (!blocked || bestDist >= maxRange - 0.05) {
            return new AimClip(unclipped, false, maxRange);
        }
        double stopDist = Math.max(0.0, bestDist - 0.35);
        return new AimClip(from.add(flat.scale(stopDist)), true, stopDist);
    }

    /**
     * Pure client-side route planner delegating directly to {@link ThousandWindDashSkill#planRoute}
     * so owner previews and server casts share the exact same eye-selection and passability rules.
     */
    public static List<WindEyes.EyeRef> planClientRoute(
            Vec3 origin,
            Vec3 aimDir,
            List<WindEyes.EyeRef> candidates,
            double maxLegRange,
            int maxLegs,
            BiPredicate<Vec3, Vec3> unobstructed) {
        return planClientRoute(origin, origin == null ? null : origin.add(0, 0.5, 0), aimDir,
                candidates, 0L, 0, unobstructed);
    }

    public static List<WindEyes.EyeRef> planClientRoute(
            Vec3 origin,
            Vec3 eyePos,
            Vec3 lookDir,
            List<WindEyes.EyeRef> candidates,
            long now,
            int lockedFirstEyeId,
            BiPredicate<Vec3, Vec3> unobstructed) {
        if (origin == null || candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        ThousandWindDashSkill.LegPassable clear = unobstructed == null ? (a, b) -> true : unobstructed::test;
        if (lockedFirstEyeId <= 0) {
            return ThousandWindDashSkill.planRoute(origin, eyePos, lookDir, candidates, now, clear, clear);
        }
        WindEyes.EyeRef locked = null;
        for (WindEyes.EyeRef eye : candidates) {
            if (eye != null && eye.pos() != null && eye.id() == lockedFirstEyeId && now < eye.expiresAt()) {
                locked = eye;
                break;
            }
        }
        if (locked == null) {
            return ThousandWindDashSkill.planRoute(origin, eyePos, lookDir, candidates, now, clear, clear);
        }
        List<WindEyes.EyeRef> rest = new ArrayList<>(candidates.size());
        for (WindEyes.EyeRef eye : candidates) {
            if (eye != null && eye.id() != locked.id() && now < eye.expiresAt()
                    && eye.pos() != null && eye.pos().distanceToSqr(origin) <= (ULT_RANGE + 1.0E-4) * (ULT_RANGE + 1.0E-4)
                    && clear.clear(origin, eye.pos())) {
                rest.add(eye);
            }
        }
        List<WindEyes.EyeRef> route = new ArrayList<>(ULT_MAX_LEGS);
        route.add(locked);
        Vec3 cur = locked.pos();
        double maxDist = ULT_RANGE + ThousandWindDashSkill.DISTANCE_EPSILON;
        while (route.size() < ULT_MAX_LEGS && !rest.isEmpty()) {
            WindEyes.EyeRef next = null;
            double bestDist = Double.POSITIVE_INFINITY;
            for (WindEyes.EyeRef eye : rest) {
                double d = eye.pos().distanceTo(cur);
                if (d > maxDist || !clear.clear(cur, eye.pos())) continue;
                if (next == null || d < bestDist - ThousandWindDashSkill.DISTANCE_TIE_EPSILON
                        || (Math.abs(d - bestDist) <= ThousandWindDashSkill.DISTANCE_TIE_EPSILON
                        && (eye.createdAt() != next.createdAt() ? eye.createdAt() < next.createdAt() : eye.id() < next.id()))) {
                    next = eye;
                    bestDist = d;
                }
            }
            if (next == null) break;
            route.add(next);
            rest.remove(next);
            cur = next.pos();
        }
        return List.copyOf(route);
    }

    private static Vec3 horizontalDir(Vec3 look, float fallbackYaw) {
        if (look != null) {
            double len = Math.hypot(look.x, look.z);
            if (len > 1.0E-5) {
                return new Vec3(look.x / len, 0.0, look.z / len);
            }
        }
        double rad = Math.toRadians(fallbackYaw);
        return new Vec3(-Math.sin(rad), 0.0, Math.cos(rad));
    }

    private static void renderQPreview(
            Minecraft mc, Vec3 origin, Vec3 aimDir, AimClip clip,
            WindEyes.EyeRef hitEye, boolean windowOpen, boolean minimal, int life) {
        double len = origin.distanceTo(clip.end());
        double step = minimal ? 1.5 : (windowOpen ? 0.85 : 1.15);
        DustParticleOptions lineDust = windowOpen ? CELADON_LINE : CELADON_SOFT;
        for (double d = 0.8; d <= len; d += step) {
            Vec3 pt = origin.add(aimDir.scale(d));
            dot(mc, lineDust, pt.x, pt.y + 0.14, pt.z, life);
        }
        if (clip.wallBlocked()) {
            Vec3 side = new Vec3(-aimDir.z, 0, aimDir.x);
            for (double y = 0.15; y <= 1.15; y += (minimal ? 0.50 : 0.32)) {
                dot(mc, GOLD_WALL, clip.end().x, clip.end().y + y, clip.end().z, life);
            }
            for (int s : new int[]{-1, 1}) {
                Vec3 wing = clip.end().add(side.scale(s * 0.42));
                dot(mc, GOLD_WALL, wing.x, wing.y + 0.55, wing.z, life);
            }
        } else {
            dot(mc, windowOpen ? GOLD_RING : CELADON_LINE, clip.end().x, clip.end().y + 0.18, clip.end().z, life);
        }
        if (hitEye != null) {
            int pts = minimal ? 6 : 12;
            for (int i = 0; i < pts; i++) {
                double a = Math.TAU * i / pts;
                double rx = hitEye.pos().x + Math.cos(a) * 1.05;
                double rz = hitEye.pos().z + Math.sin(a) * 1.05;
                dot(mc, i % 2 == 0 ? GOLD_RING : CELADON_LINE, rx, hitEye.pos().y + 0.16, rz, life);
            }
        }
    }

    private static void renderUltRoutePreview(
            Minecraft mc, Vec3 origin, List<WindEyes.EyeRef> route, boolean minimal, int life) {
        Vec3 prev = origin;
        for (int i = 0; i < route.size(); i++) {
            WindEyes.EyeRef eye = route.get(i);
            Vec3 target = eye.pos();
            double dist = prev.distanceTo(target);
            if (dist > 0.25) {
                Vec3 legDir = target.subtract(prev).scale(1.0 / dist);
                Vec3 side = new Vec3(-legDir.z, 0, legDir.x);
                double sLen = Math.hypot(side.x, side.z);
                side = sLen < 1.0E-5 ? new Vec3(1, 0, 0) : side.scale(1.0 / sLen);

                double step = minimal ? 2.2 : 1.35;
                for (double d = step * 0.6; d < dist - 0.5; d += step) {
                    Vec3 pt = prev.add(legDir.scale(d));
                    dot(mc, ROUTE_BEAD, pt.x, pt.y + 0.24, pt.z, life);
                }
                // Directional V-chevron at midpoint of each leg
                Vec3 mid = prev.lerp(target, 0.52).add(0, 0.28, 0);
                DustParticleOptions chevDust = i == 0 ? GOLD_RING : PORCELAIN;
                dot(mc, chevDust, mid.x, mid.y, mid.z, life);
                for (int s : new int[]{-1, 1}) {
                    Vec3 arm = mid.subtract(legDir.scale(0.55)).add(side.scale(s * 0.42));
                    dot(mc, chevDust, arm.x, arm.y, arm.z, life);
                }
            }

            // Numbered height-staggered pips (1 / 2 / 3 dots above each eye)
            DustParticleOptions pipDust = i == 0 ? GOLD_RING : (i == 1 ? CELADON_LINE : PORCELAIN);
            for (int pip = 0; pip <= i; pip++) {
                dot(mc, pipDust, target.x, target.y + 1.35 + pip * 0.34, target.z, life);
            }
            prev = target;
        }

        // First eye: pale gold crown ring
        Vec3 firstPos = route.getFirst().pos();
        int crownPts = minimal ? 8 : 14;
        for (int i = 0; i < crownPts; i++) {
            double a = Math.TAU * i / crownPts;
            dot(mc, GOLD_RING, firstPos.x + Math.cos(a) * 1.15, firstPos.y + 0.16, firstPos.z + Math.sin(a) * 1.15, life);
            if (!minimal && i % 2 == 0) {
                dot(mc, PORCELAIN, firstPos.x + Math.cos(a) * 0.92, firstPos.y + 0.42, firstPos.z + Math.sin(a) * 0.92, life);
            }
        }

        // Endpoint eye: crisp porcelain-celadon finish ring
        Vec3 endPos = route.getLast().pos();
        int endPts = minimal ? 8 : 14;
        for (int i = 0; i < endPts; i++) {
            double a = Math.TAU * i / endPts;
            dot(mc, i % 2 == 0 ? PORCELAIN : CELADON_LINE,
                    endPos.x + Math.cos(a) * 1.35, endPos.y + 0.10, endPos.z + Math.sin(a) * 1.35, life);
        }
    }

    private static void dot(Minecraft mc, DustParticleOptions options, double x, double y, double z, int life) {
        var particle = mc.particleEngine.createParticle(options, x, y, z, 0, 0, 0);
        if (particle != null) {
            particle.setParticleSpeed(0, 0, 0);
            particle.setLifetime(life);
        }
    }
}
