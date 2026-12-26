package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.SulanClientState;
import com.myriad.network.payload.SulanEyesPayload;
import com.myriad.registry.ModItems;
import java.util.List;
import java.util.function.BiPredicate;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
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
    private static volatile int currentQAimEyeId = 0;

    private SulanWorldPreview() {}

    public static HudCue currentCue() {
        return current;
    }

    public static void reset() {
        current = HudCue.EMPTY;
        currentQAimEyeId = 0;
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
        int ultLockedFirstEye = (qWindowOpen || (latest != null && latest.ownerView() && latest.qStage() > 0))
                ? 0 : lockedFirstEye;
        boolean uaReadyOrWindup = uaRank > 0 && (ClientDataHolder.cooldownTicks(3) <= 0 || ultLockedFirstEye > 0);
        List<WindEyes.EyeRef> ultRoute = uaReadyOrWindup && !eyes.isEmpty()
                ? planClientRoute(origin, player.getEyePosition(), player.getLookAngle(), eyes, tick, ultLockedFirstEye,
                        (a, b) -> ThousandWindDashSkill.hasClearLeg(level, a, b))
                : List.of();

        currentQAimEyeId = qEye == null ? 0 : qEye.id();
        current = new HudCue(
                qWindowOpen,
                qStage,
                qWindowTicks,
                qTargetReachable,
                qWallBlocked,
                ultRoute.size(),
                ultRoute.isEmpty() ? 0 : ultRoute.getFirst().id());

        boolean minimal = LobbyClient.reducedMotion()
                || mc.options.particles().get() == ParticleStatus.MINIMAL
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

    /** Clips a horizontal aim ray via the shared GaleThrustSkill collider sweep. */
    public static AimClip clipAimEnd(ClientLevel level, Player player, Vec3 from, Vec3 dir, double maxRange) {
        Vec3 flat = horizontalDir(dir, player == null ? 0f : player.getYRot());
        Vec3 unclipped = from.add(flat.scale(maxRange));
        if (level == null || player == null) {
            return new AimClip(unclipped, false, maxRange);
        }
        Vec3 end = GaleThrustSkill.clipAimEnd(level, player, from, flat, maxRange);
        double stopDist = from.distanceTo(end);
        boolean blocked = stopDist < maxRange - 0.05;
        return new AimClip(end, blocked, stopDist);
    }

    /**
     * Pure client-side route planner delegating directly to {@link ThousandWindDashSkill#planRoute}
     * so owner previews and server casts share the exact same eye-selection and passability rules.
     */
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
        return ThousandWindDashSkill.planRoute(origin, eyePos, lookDir, candidates, now, lockedFirstEyeId, clear, clear);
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

    /**
     * Owner-only fullbright 3D highlight for Sulan's active Wind Eyes:
     * luminous dual ground ring + translucent glow band + rising vertical beacon + floating diamond sigil.
     */
    public static void collectSubmits(LevelRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return;
        var data = ClientDataHolder.get();
        if (data == null || !data.modEnabled() || !"sulan".equals(data.characterId())
                || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.getCameraEntity() != mc.player) {
            return;
        }
        Vec3 cameraPos = context.levelState().cameraRenderState.pos;
        if (cameraPos == null) return;

        ClientLevel level = mc.level;
        long now = level.getGameTime();
        List<WindEyes.EyeRef> eyes = SulanClientState.previewEyes(mc.player.getId(), now);
        if (eyes.isEmpty()) return;

        PoseStack poseStack = context.poseStack();
        SubmitNodeCollector collector = context.submitNodeCollector();
        boolean reduced = LobbyClient.reducedMotion();
        double timeSec = (now + context.levelState().worldPartialTicks) / 20.0;
        float pulse = reduced ? 0.5f : (0.5f + 0.5f * Mth.sin((float) (timeSec * 5.2)));
        boolean fullCap = eyes.size() >= WindEyes.MAX_EYES;
        HudCue cue = current;
        int qAimId = currentQAimEyeId;

        for (int idx = 0; idx < eyes.size(); idx++) {
            WindEyes.EyeRef eye = eyes.get(idx);
            Vec3 pos = eye.pos();
            double dx = pos.x - cameraPos.x;
            double dy = pos.y - cameraPos.y;
            double dz = pos.z - cameraPos.z;
            if (dx * dx + dy * dy + dz * dz > 72.0 * 72.0) continue;

            long rem = Math.max(0L, eye.expiresAt() - now);
            boolean expiring = rem <= 40L;
            boolean oldestEvict = fullCap && idx == 0;
            boolean highlightedTarget = eye.id() == qAimId || eye.id() == cue.ultFirstEyeId();

            int outerLine;
            int innerLine;
            int bandFill;
            int crystalFill;
            if (highlightedTarget) {
                outerLine = 0xFFFFE98A;
                innerLine = 0xFFF7FFF8;
                bandFill = 0x4EFFE484;
                crystalFill = 0x99FFF0A8;
            } else if (expiring || oldestEvict) {
                outerLine = 0xFFF8CF72;
                innerLine = 0xFF8CFFDF;
                bandFill = 0x42F5C86A;
                crystalFill = 0x82FFE094;
            } else {
                outerLine = 0xFF6BFFE2;
                innerLine = 0xFFF4FFE8;
                bandFill = 0x4464FFD8;
                crystalFill = 0x887EFFDF;
            }

            double outerR = (highlightedTarget ? 1.04 : 0.94) + 0.05 * pulse;
            double innerR = 0.62;
            float yRing = (float) (dy + 0.07);
            submitHighlightRing(poseStack, collector, (float) dx, yRing, (float) dz,
                    (float) innerR, (float) outerR, outerLine, innerLine, bandFill, highlightedTarget ? 3.2f : 2.6f);

            // Luminous vertical spire + rotating floating diamond beacon so Wind Eyes stand out over terrain/combat.
            float spireTop = (float) (dy + (highlightedTarget ? 2.15 : 1.85));
            float crystalY = (float) (dy + 1.24 + (reduced ? 0.0 : 0.09 * Mth.sin((float) (timeSec * 3.8 + idx * 1.4))));
            float crystalR = highlightedTarget ? 0.28f : 0.23f;
            float crystalH = highlightedTarget ? 0.44f : 0.36f;
            float rot = reduced ? 0.0f : (float) (timeSec * 2.2 + idx * 1.1);
            submitEyeBeacon(poseStack, collector, (float) dx, yRing, spireTop, crystalY, (float) dz,
                    crystalR, crystalH, rot, outerLine, innerLine, crystalFill);
        }
    }

    private static void submitHighlightRing(
            PoseStack poseStack, SubmitNodeCollector collector,
            float cx, float cy, float cz, float innerR, float outerR,
            int outerLine, int innerLine, int bandFill, float lineWidth) {
        final int segs = 28;
        float[] ox = new float[segs], oz = new float[segs];
        float[] ix = new float[segs], iz = new float[segs];
        for (int i = 0; i < segs; i++) {
            double a = Math.TAU * i / segs;
            float ca = (float) Math.cos(a);
            float sa = (float) Math.sin(a);
            ox[i] = cx + ca * outerR;
            oz[i] = cz + sa * outerR;
            ix[i] = cx + ca * innerR;
            iz[i] = cz + sa * innerR;
        }
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buf) -> {
            for (int i = 0; i < segs; i++) {
                int j = (i + 1) % segs;
                quad(buf, pose, ix[i], cy, iz[i], ox[i], cy, oz[i], ox[j], cy, oz[j], ix[j], cy, iz[j], bandFill);
            }
        });
        collector.submitCustomGeometry(poseStack, RenderTypes.linesTranslucentNoDepthWrite(), (pose, buf) -> {
            for (int i = 0; i < segs; i++) {
                int j = (i + 1) % segs;
                line(buf, pose, ox[i], cy + 0.01f, oz[i], ox[j], cy + 0.01f, oz[j], outerLine, lineWidth);
                line(buf, pose, ix[i], cy + 0.015f, iz[i], ix[j], cy + 0.015f, iz[j], innerLine, lineWidth * 0.72f);
            }
        });
    }

    private static void submitEyeBeacon(
            PoseStack poseStack, SubmitNodeCollector collector,
            float cx, float yBase, float yTop, float cy, float cz,
            float r, float h, float rot, int outerLine, int innerLine, int crystalFill) {
        float[] px = new float[4];
        float[] pz = new float[4];
        for (int i = 0; i < 4; i++) {
            float a = rot + i * Mth.HALF_PI;
            px[i] = cx + Mth.cos(a) * r;
            pz[i] = cz + Mth.sin(a) * r;
        }
        float topY = cy + h;
        float botY = cy - h;
        int beamColor = (0xA8 << 24) | (outerLine & 0x00FFFFFF);

        // Translucent octahedron faces + luminous vertical beacon column.
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buf) -> {
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4;
                quad(buf, pose, cx, topY, cz, px[i], cy, pz[i], px[j], cy, pz[j], cx, topY, cz, crystalFill);
                quad(buf, pose, cx, botY, cz, px[j], cy, pz[j], px[i], cy, pz[i], cx, botY, cz, crystalFill);
            }
            float pillarR = 0.075f;
            int pillarFill = (0x34 << 24) | (outerLine & 0x00FFFFFF);
            quad(buf, pose, cx - pillarR, yBase, cz, cx + pillarR, yBase, cz,
                    cx + pillarR * 0.5f, yTop, cz, cx - pillarR * 0.5f, yTop, cz, pillarFill);
            quad(buf, pose, cx, yBase, cz - pillarR, cx, yBase, cz + pillarR,
                    cx, yTop, cz + pillarR * 0.5f, cx, yTop, cz - pillarR * 0.5f, pillarFill);
        });

        // Crisp fullbright wireframe diamond + center vertical shaft.
        collector.submitCustomGeometry(poseStack, RenderTypes.linesTranslucentNoDepthWrite(), (pose, buf) -> {
            line(buf, pose, cx, yBase, cz, cx, yTop, cz, beamColor, 2.0f);
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4;
                line(buf, pose, cx, topY, cz, px[i], cy, pz[i], innerLine, 2.2f);
                line(buf, pose, cx, botY, cz, px[i], cy, pz[i], outerLine, 2.0f);
                line(buf, pose, px[i], cy, pz[i], px[j], cy, pz[j], innerLine, 2.2f);
            }
        });
    }

    private static void line(
            VertexConsumer buf, PoseStack.Pose pose,
            float x1, float y1, float z1, float x2, float y2, float z2, int argb, float width) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = Mth.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-5f) return;
        float nx = dx / len;
        float ny = dy / len;
        float nz = dz / len;
        buf.addVertex(pose, x1, y1, z1).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
        buf.addVertex(pose, x2, y2, z2).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
    }

    private static void quad(
            VertexConsumer buf, PoseStack.Pose pose,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float x4, float y4, float z4,
            int argb) {
        buf.addVertex(pose, x1, y1, z1).setColor(argb);
        buf.addVertex(pose, x2, y2, z2).setColor(argb);
        buf.addVertex(pose, x3, y3, z3).setColor(argb);
        buf.addVertex(pose, x4, y4, z4).setColor(argb);
    }
}
