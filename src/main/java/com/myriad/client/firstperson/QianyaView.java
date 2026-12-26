package com.myriad.client.firstperson;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * ADR 0009 weapon-only first-person kinematics for Qianya (千牙):
 * continuous 6-DOF pose blending, distinct 4-hit + skill choreography, local hit-stop with
 * stale-receipt fence, world-only impact camera roll (<= 0.72 deg), camera-space chitin slash
 * ribbons, positive-scale sagittal left-hand mirroring, and living-chitin inspect animation.
 */
public final class QianyaView {
    private record Cue(int stage, int until) {}
    public record Sample(Vector3f grip, Quaternionf rotation, float scale) {}

    private record Pose(double tx, double ty, double tz, double yaw, double roll, double pitch) {
        static final Pose ZERO = new Pose(0, 0, 0, 0, 0, 0);
        Pose lerp(Pose to, double k) {
            return new Pose(
                    tx + (to.tx - tx) * k,
                    ty + (to.ty - ty) * k,
                    tz + (to.tz - tz) * k,
                    yaw + (to.yaw - yaw) * k,
                    roll + (to.roll - roll) * k,
                    pitch + (to.pitch - pitch) * k);
        }
    }

    private static final class Track {
        Move move;
        double start = -100, inspect = -100, impact = -100, pause, blendStart = -100;
        long contactFence = Long.MIN_VALUE;
        Pose last = Pose.ZERO, blendFrom = Pose.ZERO;
        int duration = 1;
        float rate = 1f;
    }

    // Idle anchor in right-hand camera space (+X right, +Y up, -Z forward), clear of crosshair & near clip.
    private static final double IDLE_X = 0.46, IDLE_Y = -0.44, IDLE_Z = -0.84;
    private static final double IDLE_YAW = -0.44, IDLE_ROLL = 0.08, IDLE_PITCH = -0.66;
    private static final double HOLD_RATE = 0.10;
    private static final double BLEND_TICKS = 2.8;

    private static final Map<Entity, Cue> FORMS = new WeakHashMap<>(), MARKS = new WeakHashMap<>();
    private static final Map<LivingEntity, Track> TRACKS = new WeakHashMap<>();
    private static final float CAMERA_STRENGTH = readCameraStrength();
    private static long cameraStartMs = 0L;
    private static float cameraDegrees = 0f;
    private static float cameraSign = 1f;

    private QianyaView() {}

    private static float readCameraStrength() {
        try {
            float v = Float.parseFloat(System.getProperty("myriad.yinzheCameraStrength", "1"));
            return Float.isFinite(v) ? Math.clamp(v, 0f, 1f) : 0f;
        } catch (NumberFormatException ignored) {
            return 0f;
        }
    }

    private static void triggerCamera(float degrees, float sign) {
        if (LobbyClient.reducedMotion() || CAMERA_STRENGTH <= 0f) return;
        float clamped = Math.clamp(degrees, 0f, 0.72f);
        long now = System.currentTimeMillis();
        if (now - cameraStartMs < 150L && clamped < cameraDegrees * 0.7f) return;
        cameraStartMs = now;
        cameraDegrees = clamped;
        cameraSign = sign >= 0f ? 1f : -1f;
    }

    /** World-only impact camera roll (strictly <= 0.72 deg, real-time unscaled decay). */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getCameraEntity() != mc.player
                || !mc.options.getCameraType().isFirstPerson() || mc.gui.screen() != null
                || !ClientDataHolder.modEnabled() || !"yinzhe".equals(ClientDataHolder.characterId())
                || LobbyClient.reducedMotion() || CAMERA_STRENGTH <= 0f) {
            return;
        }
        long elapsed = System.currentTimeMillis() - cameraStartMs;
        if (elapsed <= 0L || elapsed >= 180L || cameraDegrees <= 0f) return;
        double u = elapsed / 180.0;
        double env = u < 0.22 ? smooth(u / 0.22) : Math.pow(1.0 - (u - 0.22) / 0.78, 1.8);
        float roll = (float) (cameraDegrees * CAMERA_STRENGTH * env
                * ClientPreferences.Option.CAMERA.value() / 100.0) * cameraSign;
        if (roll != 0f) {
            stack.rotateDegrees(Axis.ZP, mc.player.getMainArm() == HumanoidArm.LEFT ? -roll : roll);
        }
    }

    public static boolean receive(AbilityVfxPayload packet) {
        if (packet.theme() != 17 || packet.kind() != AbilityVfxGeometry.CHARGE || packet.anchor() < 0) return false;
        var world = Minecraft.getInstance().level;
        if (world == null || !packet.valid()) return true;
        var target = world.getEntity(packet.anchor());
        if (target != null) {
            var cues = packet.anchor() == packet.owner() ? FORMS : MARKS;
            int value = (int) packet.angle();
            if (value <= 0) cues.remove(target);
            else cues.put(target, new Cue(value, target.tickCount + packet.life()));
        }
        return true;
    }

    public static int stage(Entity actor, boolean mark) {
        var cue = (mark ? MARKS : FORMS).get(actor);
        return cue != null && actor.tickCount < cue.until() ? cue.stage() : 0;
    }

    /** Server-authored weapon keyframe & contact hit-stop receipt with stale-receipt fence. */
    static void receivePose(WeaponPosePayload packet, LivingEntity actor) {
        double now = actor.tickCount;
        var track = TRACKS.computeIfAbsent(actor, ignored -> new Track());
        var local = Minecraft.getInstance().player;
        boolean self = local != null && actor == local;
        if (packet.move() == Move.MARK_TICK) {
            if (!acceptContact(track, now, packet.started(), packet.duration())) return;
            if (self) {
                float sign = (track.move == Move.SECOND || track.move == Move.ECHO) ? -1f : 1f;
                float deg = packet.duration() >= 100 ? 0.68f : packet.duration() >= 70 ? 0.48f : 0.28f;
                triggerCamera(deg, sign);
            }
            return;
        }
        // Raise fence before switching move so delayed contact receipts from the prior swing cannot freeze the next one.
        track.contactFence = Math.max(track.contactFence, packet.started() - 1L);
        track.blendFrom = track.last;
        track.blendStart = now;
        track.inspect = -100;
        track.impact = -100;
        track.pause = 0;
        track.start = now;
        track.move = packet.move();
        track.duration = Math.max(1, packet.duration());
        track.rate = Math.max(.1f, packet.rate());
        if (self) {
            switch (packet.move()) {
                case FINAL -> triggerCamera(0.42f, 1f);
                case CLEAVE -> triggerCamera(0.36f, 1f);
                case LINE -> triggerCamera(0.64f, 1f);
                case STEP -> triggerCamera(0.32f, -1f);
                default -> {}
            }
        }
    }

    private static boolean acceptContact(Track track, double now, long stamp, int ms) {
        if (track.move == null || stamp <= track.contactFence) return false;
        double age = now - track.start;
        if (age < 0 || age >= Math.min(10.0, track.duration)) return false;
        track.contactFence = stamp;
        track.impact = now;
        track.pause = Math.clamp(ms / 50.0, 0.0, 3.0); // Strictly <= 150 ms (3 ticks)
        return true;
    }

    /** Exposed for objective stale-receipt fence & timing verification. */
    public static boolean testStaleFence() {
        var tr = new Track();
        tr.move = Move.FIRST;
        tr.start = 10;
        tr.duration = 9;
        tr.contactFence = 9;
        if (!acceptContact(tr, 11, 10, 75)) return false;
        if (acceptContact(tr, 12, 10, 75)) return false; // duplicate/stale stamp rejected
        tr.contactFence = 12;
        tr.move = Move.SECOND;
        tr.start = 13;
        if (acceptContact(tr, 13.5, 11, 75)) return false; // late receipt from prior swing rejected
        return acceptContact(tr, 14, 13, 95) && tr.pause <= 3.0;
    }

    public static void inspect() {
        var p = Minecraft.getInstance().player;
        if (p == null || !p.getMainHandItem().is(ModItems.QIANYA.get())) return;
        var track = TRACKS.computeIfAbsent(p, ignored -> new Track());
        if (track.move != null && p.tickCount - track.start < track.duration) return;
        track.blendFrom = track.last;
        track.blendStart = p.tickCount;
        track.inspect = p.tickCount;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            reset();
            return;
        }
        TRACKS.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !p.isAlive()
                || !p.getMainHandItem().is(ModItems.QIANYA.get()));
        if (!"yinzhe".equals(ClientDataHolder.characterId()) || !mc.player.isAlive() || mc.player.isSpectator()
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            cameraStartMs = 0L;
            var s = TRACKS.get(mc.player);
            if (s != null) {
                s.move = null;
                s.impact = -100;
                s.pause = 0;
                s.inspect = -100;
                s.contactFence = Long.MAX_VALUE / 2;
            }
        }
    }

    public static void reset() {
        TRACKS.clear();
        FORMS.clear();
        MARKS.clear();
        cameraStartMs = 0L;
        cameraDegrees = 0f;
    }

    private static double smooth(double v) {
        v = Math.clamp(v, 0, 1);
        return v * v * (3 - 2 * v);
    }

    private static double bell(double t, double peak) {
        if (t <= 0 || t >= 1) return 0;
        return t < peak ? smooth(t / peak) : 1 - smooth((t - peak) / (1 - peak));
    }

    private static double snapOut(double v) {
        v = Math.clamp(v, 0, 1);
        double inv = 1 - v;
        return 1 - inv * inv * inv;
    }

    private static Pose sampleMove(Move move, double t) {
        if (move == null || t <= 0 || t >= 1) return Pose.ZERO;
        double contact = switch (move) {
            case THIRD, NEEDLE -> 0.24;
            case FINAL, CLEAVE, LINE -> 0.30;
            case CLEAVE_READY, LINE_READY, FOLLOW_READY, DOME -> 0.55;
            default -> 0.26;
        };
        double wind = bell(Math.clamp(t / (contact * 1.05), 0, 1), 0.50);
        double slashRise = snapOut((t - contact * 0.36) / (contact * 0.68));
        double slashHold = 1.0 - smooth((t - 0.66) / 0.34);
        double strike = slashRise * slashHold;
        return switch (move) {
            // 1st hit: right-to-left crisp horizontal chitin slash
            case FIRST -> new Pose(
                    0.12 * wind - 0.34 * strike,
                    0.04 * wind - 0.08 * strike,
                    0.06 * wind - 0.16 * strike,
                    -0.38 * wind + 1.18 * strike,
                    -0.26 * wind + 0.78 * strike,
                    0.08 * wind - 0.14 * strike);
            // 2nd hit: lower-left backhand diagonal slash upward-right
            case SECOND -> new Pose(
                    -0.26 * wind + 0.18 * strike,
                    -0.18 * wind + 0.24 * strike,
                    0.06 * wind - 0.16 * strike,
                    0.62 * wind - 0.68 * strike,
                    0.58 * wind - 0.84 * strike,
                    -0.08 * wind + 0.16 * strike);
            // 3rd hit: forward chitin fang thrust (deep -Z punch)
            case THIRD, NEEDLE -> new Pose(
                    0.06 * wind - 0.12 * strike,
                    -0.04 * wind - 0.06 * strike,
                    0.14 * wind - 0.48 * strike,
                    -0.14 * wind + 0.32 * strike,
                    -0.10 * wind + 0.28 * strike,
                    0.08 * wind - 0.42 * strike);
            // 4th hit: predatory raised twin-jaw flare -> snapping bite chomp
            case FINAL -> new Pose(
                    0.10 * wind - 0.24 * strike,
                    0.26 * wind - 0.24 * strike,
                    0.10 * wind - 0.34 * strike,
                    -0.22 * wind + 0.64 * strike,
                    -0.24 * wind + 0.62 * strike,
                    0.38 * wind - 0.82 * strike);
            // Q1 windup & sweeping wide cleave
            case CLEAVE_READY -> new Pose(
                    0.20 * wind, 0.10 * wind, 0.12 * wind,
                    -0.55 * wind, -0.40 * wind, 0.14 * wind);
            case CLEAVE -> new Pose(
                    0.18 * wind - 0.44 * strike,
                    0.08 * wind - 0.12 * strike,
                    0.10 * wind - 0.22 * strike,
                    -0.52 * wind + 1.44 * strike,
                    -0.38 * wind + 1.04 * strike,
                    0.12 * wind - 0.18 * strike);
            // W hold charge (tense quivering silk ready) & W drain / transfer inward yank
            case FOLLOW_READY -> new Pose(
                    -0.06 * strike, 0.16 * strike, 0.08 * strike,
                    0.24 * strike, 0.34 * strike, 0.22 * strike);
            case ECHO -> new Pose(
                    -0.18 * wind + 0.16 * strike,
                    -0.12 * wind + 0.18 * strike,
                    -0.14 * wind + 0.18 * strike,
                    0.46 * wind - 0.54 * strike,
                    0.44 * wind - 0.62 * strike,
                    -0.10 * wind + 0.24 * strike);
            // E1 crouching predatory leap
            case STEP -> new Pose(
                    0.14 * wind - 0.22 * strike,
                    -0.12 * wind - 0.14 * strike,
                    0.10 * wind - 0.30 * strike,
                    -0.28 * wind + 0.48 * strike,
                    -0.20 * wind + 0.44 * strike,
                    -0.14 * wind - 0.26 * strike);
            // E2 carapace guard / R2 hive unfurl
            case DOME -> new Pose(
                    -0.14 * strike, 0.18 * strike, -0.06 * strike,
                    0.42 * strike, 0.48 * strike, 0.18 * strike);
            // R1 devour fist-clench gather -> explosive rupture
            case LINE_READY -> new Pose(
                    -0.10 * wind, 0.18 * wind, -0.10 * wind,
                    0.30 * wind, 0.26 * wind, 0.28 * wind);
            case LINE -> new Pose(
                    -0.12 * wind + 0.10 * strike,
                    0.22 * wind - 0.26 * strike,
                    -0.10 * wind - 0.28 * strike,
                    0.34 * wind + 0.72 * strike,
                    0.28 * wind - 0.66 * strike,
                    0.30 * wind - 0.76 * strike);
            default -> Pose.ZERO;
        };
    }

    /**
     * Pure deterministic camera-space pose sampler for quantitative 30/60/120 fps gate tests.
     * Enforces positive-scale sagittal left-hand mirroring: left.x = -right.x, q -> (w, x, -y, -z).
     */
    public static Sample samplePose(Move move, double t, boolean leftHand) {
        Pose delta = sampleMove(move, t);
        float rx = (float) (IDLE_X + delta.tx);
        float ry = (float) (IDLE_Y + delta.ty);
        float rz = (float) (IDLE_Z + delta.tz);
        Quaternionf q = new Quaternionf()
                .rotateY((float) (IDLE_YAW + delta.yaw))
                .rotateZ((float) (IDLE_ROLL + delta.roll))
                .rotateX((float) (IDLE_PITCH + delta.pitch));
        if (leftHand) {
            rx = -rx;
            q.set(q.x, -q.y, -q.z, q.w);
        }
        return new Sample(new Vector3f(rx, ry, rz), q, 0.68f);
    }

    private static void addRibbonQuad(List<Quad> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                                      int color, float alpha, int material, float u0, float u1, boolean leftHand) {
        if (alpha <= .01f) return;
        if (leftHand) {
            out.add(new Quad(b, a, d, c, color, alpha, material, false, u1, u0));
            out.add(new Quad(c, d, a, b, color, alpha, material, true, u1, u0));
        } else {
            out.add(new Quad(a, b, c, d, color, alpha, material, false, u0, u1));
            out.add(new Quad(d, c, b, a, color, alpha, material, true, u0, u1));
        }
    }

    private static Vec3 arcPoint(double f, boolean reverse, boolean thrust, boolean wide, boolean leftHand, boolean outer) {
        double u = reverse ? (1.0 - f) : f;
        double x, y, z;
        if (thrust) {
            double r = outer ? 0.14 : 0.05;
            x = 0.24 - 0.10 * u + (outer ? r : -r * 0.4);
            y = -0.32 + 0.10 * u + (outer ? 0.04 : -0.04);
            z = -0.68 - 0.78 * u;
        } else {
            double ang = (u - 0.5) * (wide ? 2.15 : 1.75);
            double rad = (outer ? 0.66 : 0.44) + (wide ? 0.08 : 0.0);
            x = Math.sin(ang) * rad + 0.06;
            y = -0.30 + (reverse ? 0.22 * (u - 0.5) : -0.10 * (u - 0.5)) - 0.12 * Math.cos(ang);
            z = -0.82 - Math.cos(ang) * (outer ? 0.34 : 0.18);
        }
        return new Vec3(leftHand ? -x : x, y, z);
    }

    private static void renderSlashTrail(HandRenderContext e, Move move, double t, boolean full, boolean leftHand) {
        if (move == null || LobbyClient.reducedMotion() || ClientPreferences.Option.EFFECTS.value() <= 0) return;
        boolean slash = switch (move) {
            case FIRST, SECOND, THIRD, FINAL, CLEAVE, NEEDLE, STEP, LINE -> true;
            default -> false;
        };
        if (!slash) return;
        double startT = 0.14, endT = 0.82;
        if (t <= startT || t >= endT) return;
        double phase = (t - startT) / (endT - startT);
        double env = Math.sin(Math.PI * Math.clamp(phase, 0, 1)) * (1.0 - 0.32 * phase);
        if (env <= .02) return;

        int segs = 8;
        double head = Math.min(1.0, phase * 1.48);
        double tail = Math.max(0.0, head - 0.66);
        if (head - tail < 0.05) return;

        boolean reverse = move == Move.SECOND;
        boolean thrust = move == Move.THIRD || move == Move.NEEDLE;
        boolean wide = move == Move.CLEAVE || move == Move.FINAL || move == Move.LINE || full;
        List<Quad> quads = new ArrayList<>(segs * 6);
        int mat = AbilityVfxMaterials.YINZHE_SLASH;
        for (int i = 0; i < segs; i++) {
            double f0 = tail + (head - tail) * (i / (double) segs);
            double f1 = tail + (head - tail) * ((i + 1) / (double) segs);
            double s0 = Math.sin(Math.PI * (i / (double) segs));
            double s1 = Math.sin(Math.PI * ((i + 1) / (double) segs));
            Vec3 o0 = arcPoint(f0, reverse, thrust, wide, leftHand, true);
            Vec3 o1 = arcPoint(f1, reverse, thrust, wide, leftHand, true);
            Vec3 i0 = arcPoint(f0, reverse, thrust, wide, leftHand, false);
            Vec3 i1 = arcPoint(f1, reverse, thrust, wide, leftHand, false);
            Vec3 m0 = i0.lerp(o0, 0.56);
            Vec3 m1 = i1.lerp(o1, 0.56);
            float aSeg = (float) (env * (0.32 + 0.68 * (s0 + s1) * 0.5));
            float u0 = (float) (i / (double) segs);
            float u1 = (float) ((i + 1) / (double) segs);
            // Deep chitin-violet inner band
            addRibbonQuad(quads, m0, m1, i1, i0, full ? 0x621899 : 0x2A0B4A, aSeg * 0.78f, mat, u0, u1, leftHand);
            // Luminous toxic emerald leading fang edge (or magenta-gold on R1/final)
            int edgeCol = move == Move.LINE ? 0xF78CFF : (full ? 0x86FFD0 : 0x4BF8B4);
            addRibbonQuad(quads, o0, o1, m1, m0, edgeCol, aSeg * 0.94f, mat, u0, u1, leftHand);
            // Subtle burnished gold outer glint
            Vec3 g0 = i0.lerp(o0, 1.14);
            Vec3 g1 = i1.lerp(o1, 1.14);
            addRibbonQuad(quads, g0, g1, o1, o0, 0xF9DA82, aSeg * 0.52f, mat, u0, u1, leftHand);
        }
        AttackTrailRenderer.submit(e, quads);
    }

    public static boolean render(HandRenderContext e) {
        var p = Minecraft.getInstance().player;
        if (p == null || e.isCanceled() || e.getHand() != InteractionHand.MAIN_HAND
                || !e.getItemStack().is(ModItems.QIANYA.get()) || !ClientDataHolder.modEnabled()) {
            return false;
        }
        double now = p.tickCount + e.getPartialTick();
        boolean leftHand = p.getMainArm() == HumanoidArm.LEFT;
        int side = leftHand ? -1 : 1;
        var track = TRACKS.computeIfAbsent(p, ignored -> new Track());

        boolean full = ClientDataHolder.buffTicks("yz_form") > 0;
        boolean reduced = LobbyClient.reducedMotion();
        float motion = reduced ? 0.45f : 1.0f;

        // Compute active move progress with local hit-stop visual time warp (<= 150 ms).
        double activeT = 0;
        boolean activeMove = false;
        double vibe = 0;
        if (track.move != null) {
            double visualNow = now;
            if (ClientPreferences.Option.HIT_STOP.on() && track.pause > 0 && now >= track.impact) {
                double hitElapsed = now - track.impact;
                double held = Math.min(hitElapsed, track.pause);
                visualNow = now - held * (1.0 - HOLD_RATE);
                if (hitElapsed < track.pause * 1.4) {
                    double f = hitElapsed / (track.pause * 1.4);
                    vibe = Math.sin(4.0 * Math.PI * f) * (1.0 - f) * (1.0 - f) * 0.032 * motion;
                }
            }
            double rawT = (visualNow - track.start) * track.rate / Math.max(1, track.duration);
            if (rawT >= 0 && rawT < 1.0) {
                activeT = rawT;
                activeMove = true;
            } else if (rawT >= 1.0) {
                track.move = null;
            }
        }

        // Fallback to vanilla swing progress only if swinging without an active server pose (e.g., empty-air swing).
        float swing = !activeMove ? e.getSwingProgress() : 0f;
        if (activeMove || swing > 0 || p.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.inspect = -100;
        }

        // Living-chitin inspect sequence (54 ticks): tilt inward, open jaws, crawl baby gu along spine, close.
        double inspectU = (now - track.inspect) / 54.0;
        boolean inspecting = !activeMove && swing == 0 && inspectU >= 0 && inspectU <= 1.0;
        double inspectEnv = inspecting ? bell(inspectU, 0.45) : 0.0;

        Pose target;
        if (activeMove) {
            target = sampleMove(track.move, activeT);
        } else if (swing > 0) {
            int step = ClientDataHolder.syncedCounter("yz_stage");
            Move airMove = switch (step) {
                case 1 -> Move.SECOND;
                case 2 -> Move.THIRD;
                case 3 -> Move.FINAL;
                default -> Move.FIRST;
            };
            target = sampleMove(airMove, swing);
        } else if (inspecting) {
            target = new Pose(
                    -0.22 * inspectEnv,
                    0.26 * inspectEnv,
                    -0.12 * inspectEnv,
                    0.86 * inspectEnv,
                    -0.78 * inspectEnv,
                    0.42 * inspectEnv);
        } else {
            target = Pose.ZERO;
        }

        // Smooth 6-DOF blend from previous pose on every transition (zero snap).
        double blendU = (now - track.blendStart) / BLEND_TICKS;
        Pose poseDelta = blendU >= 0 && blendU < 1.0 ? track.blendFrom.lerp(target, smooth(blendU)) : target;
        track.last = poseDelta;

        // Ambient breathing (unscaled clock; never frozen by hit-stop).
        double breathAmp = (full ? 0.014 : 0.009) * motion;
        double breath = Math.sin(now * (full ? 0.14 : 0.095)) * breathAmp;
        double wHoldQuiver = ClientDataHolder.buffTicks("yz_hook") > 0 && !reduced
                ? Math.sin(now * 1.45) * 0.012 : 0.0;

        float tx = (float) (IDLE_X + poseDelta.tx * motion + wHoldQuiver);
        float ty = (float) (IDLE_Y + poseDelta.ty * motion + breath);
        float tz = (float) (IDLE_Z + poseDelta.tz * motion);
        Quaternionf rot = new Quaternionf()
                .rotateY((float) (IDLE_YAW + poseDelta.yaw * motion))
                .rotateZ((float) (IDLE_ROLL + poseDelta.roll * motion + vibe))
                .rotateX((float) (IDLE_PITCH + poseDelta.pitch * motion));
        if (leftHand) {
            tx = -tx;
            rot.set(rot.x, -rot.y, -rot.z, rot.w);
        }

        var pose = e.getPoseStack();
        pose.pushPose();
        try {
            WeaponMicroMotion.apply(e, 0.52, activeMove || swing > 0 || inspecting);
            pose.translate(tx, ty, tz);
            pose.rotate(rot);
            float size = (full ? 0.75f : 0.67f) - (float) (0.09 * inspectEnv);
            pose.scale(size, size, size);

            boolean jawsOpen = full
                    || (inspecting && inspectU > 0.18 && inspectU < 0.78)
                    || (activeMove && (track.move == Move.FINAL || track.move == Move.CLEAVE
                    || track.move == Move.LINE || track.move == Move.NEEDLE));
            var mesh = e.getItemStack().copy();
            if (jawsOpen) {
                mesh.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:qianya_open"));
            }
            ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, pose, e.getSubmitNodeCollector(), e.getPackedLight());

            // Living-chitin inspect detail: emerald-violet baby gu beetle crawls clearly along Qianya's open chitin spine.
            if (inspecting && inspectU > 0.14 && inspectU < 0.86) {
                double crawlU = (inspectU - 0.14) / 0.72;
                double emerge = bell(crawlU, 0.50);
                double along = Math.sin(Math.PI * Math.clamp(crawlU, 0, 1)) * 0.52;
                double wiggle = reduced ? 0.0 : Math.sin(crawlU * Math.PI * 10.0) * 0.09;
                pose.pushPose();
                try {
                    pose.translate(0.01 * side + wiggle * 0.14, 0.14 + along * 0.45, 0.19 + 0.03 * emerge);
                    pose.rotate(Axis.YP.rotation((float) (wiggle * 1.4)));
                    float bugScale = (float) (0.68 * Math.min(1.0, emerge * 2.4));
                    pose.scale(bugScale, bugScale, bugScale);
                    var bugMesh = e.getItemStack().copy();
                    bugMesh.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:yinzhe_garb_child"));
                    ClientItemRenderer.submit(p, bugMesh, ItemDisplayContext.NONE, pose, e.getSubmitNodeCollector(), e.getPackedLight());
                } finally {
                    pose.popPose();
                }
            }
        } finally {
            pose.popPose();
        }

        if (activeMove) {
            renderSlashTrail(e, track.move, activeT, full, leftHand);
        }
        e.setCanceled(true);
        return true;
    }
}
