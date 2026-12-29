package com.myriad.client.firstperson;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import com.myriad.character.ability.AbilityVfxGeometry;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared client-side pose and form tracker for Yinzhe (殷蛰) and his living chitin blade Qianya (千牙).
 * Synchronizes local first-person rendering, third-person full-body skeletal posing, and dynamic
 * HeroGarbRenderer exoskeleton choreography from the same WeaponPosePayload & AbilityVfxPayload stream.
 */
public final class QianyaPoseTracker {
    private record Cue(int stage, int until) {}

    public static final double INSPECT_TICKS = 76.0;
    public static final double BLEND_TICKS = 2.8;
    public static final double HOLD_RATE = 0.10;

    public static final class Track {
        public Move move;
        public double start = -100.0;
        public double inspect = -100.0;
        public double impact = -100.0;
        public double pause = 0.0;
        public double blendStart = -100.0;
        public long contactFence = Long.MIN_VALUE;
        public int duration = 1;
        public float rate = 1f;
        public double sprintWeight = 0.0;
        public double formWeight = 0.0;
        public double lastClock = Double.NaN;
        public QianyaKinematics.Pose lastPose = QianyaKinematics.Pose.ZERO;
        public QianyaKinematics.Pose blendFrom = QianyaKinematics.Pose.ZERO;

        public double rawProgress(double now) {
            if (move == null) return -1.0;
            double visualNow = visualClock(now);
            return (visualNow - start) * rate / Math.max(1, duration);
        }

        public double visualClock(double now) {
            if (ClientPreferences.Option.HIT_STOP.on() && pause > 0.0 && now >= impact) {
                double hitElapsed = now - impact;
                double held = Math.min(hitElapsed, pause);
                return now - held * (1.0 - HOLD_RATE);
            }
            return now;
        }

        public double hitVibe(double now, float motionScale) {
            if (ClientPreferences.Option.HIT_STOP.on() && pause > 0.0 && now >= impact) {
                double hitElapsed = now - impact;
                if (hitElapsed < pause * 1.45) {
                    double f = hitElapsed / (pause * 1.45);
                    return Math.sin(4.5 * Math.PI * f) * (1.0 - f) * (1.0 - f) * 0.036 * motionScale;
                }
            }
            return 0.0;
        }

        public boolean moveActive(double now) {
            double t = rawProgress(now);
            return t >= 0.0 && t < 1.0;
        }

        public double inspectProgress(double now) {
            double u = (now - inspect) / INSPECT_TICKS;
            return (u >= 0.0 && u <= 1.0) ? u : -1.0;
        }

        public boolean isInspecting(double now) {
            return !moveActive(now) && inspectProgress(now) >= 0.0;
        }

        public void stepWeights(double now, boolean sprinting, boolean transformed) {
            if (!Double.isFinite(lastClock) || now < lastClock || now - lastClock > 8.0) {
                sprintWeight = sprinting ? 1.0 : 0.0;
                formWeight = transformed ? 1.0 : 0.0;
                lastClock = now;
                return;
            }
            double dt = now - lastClock;
            if (dt <= 1e-4) return;
            lastClock = now;
            double sTarget = sprinting ? 1.0 : 0.0;
            double fTarget = transformed ? 1.0 : 0.0;
            double sAlpha = 1.0 - Math.exp(-dt * (sprinting ? 0.42 : 0.88));
            double fAlpha = 1.0 - Math.exp(-dt * 0.28);
            sprintWeight += (sTarget - sprintWeight) * sAlpha;
            if (sprintWeight < 1e-4 && !sprinting) sprintWeight = 0.0;
            formWeight += (fTarget - formWeight) * fAlpha;
        }

        public boolean jawsOpen(double now, boolean transformed) {
            if (transformed) return true;
            double insp = inspectProgress(now);
            if (!moveActive(now) && insp > 0.16 && insp < 0.84) return true;
            if (!moveActive(now) || move == null) return false;
            double t = rawProgress(now);
            return switch (move) {
                case FINAL, CLEAVE, LINE, BOUNDARY -> t >= 0.08 && t <= 0.88;
                case NEEDLE, PURSUE, STEP -> t >= 0.16 && t <= 0.72;
                case LINE_READY, RECAST_LIFT -> t >= 0.25;
                default -> false;
            };
        }

        /** Normalized aggressive burst impulse [0, 1] for exoskeleton spider legs & venom motes. */
        public float actionIntensity(double now) {
            if (!moveActive(now) || move == null) return 0f;
            double t = rawProgress(now);
            return (float) Math.sin(Math.PI * Math.clamp(t, 0.0, 1.0));
        }

        /** Signed spider-leg posture cue: +1 flare/attack, -1 shell guard tuck, 0 neutral. */
        public float legDirective(double now) {
            if (!moveActive(now) || move == null) return 0f;
            double t = rawProgress(now);
            double env = Math.sin(Math.PI * Math.clamp(t, 0.0, 1.0));
            return (float) switch (move) {
                case DOME -> -1.0 * env;
                case CLEAVE, FINAL, LINE, BOUNDARY, STEP -> 1.15 * env;
                case CLEAVE_READY, LINE_READY, RECAST_LIFT, FOLLOW_READY -> 0.75 * env;
                case FIRST, SECOND, THIRD, NEEDLE, PURSUE, ECHO, CLOSE_FIELD -> 0.55 * env;
                default -> 0.0;
            };
        }
    }

    private static final Map<Entity, Cue> FORMS = new WeakHashMap<>();
    private static final Map<Entity, Cue> MARKS = new WeakHashMap<>();
    private static final Map<LivingEntity, Track> TRACKS = new WeakHashMap<>();

    private static final float CAMERA_STRENGTH = readCameraStrength();
    private static long cameraStartMs = 0L;
    private static float cameraDegrees = 0f;
    private static float cameraSign = 1f;

    private QianyaPoseTracker() {}

    private static float readCameraStrength() {
        try {
            float v = Float.parseFloat(System.getProperty("myriad.yinzheCameraStrength", "1"));
            return Float.isFinite(v) ? Math.clamp(v, 0f, 1f) : 0f;
        } catch (NumberFormatException ignored) {
            return 0f;
        }
    }

    static float cameraStrength() {
        return CAMERA_STRENGTH;
    }

    static void triggerCamera(float degrees, float sign) {
        if (LobbyClient.reducedMotion() || CAMERA_STRENGTH <= 0f) return;
        float clamped = Math.clamp(degrees, 0f, 0.72f);
        long now = System.currentTimeMillis();
        if (now - cameraStartMs < 150L && clamped < cameraDegrees * 0.7f) return;
        cameraStartMs = now;
        cameraDegrees = clamped;
        cameraSign = sign >= 0f ? 1f : -1f;
    }

    static float sampleCameraRoll() {
        long elapsed = System.currentTimeMillis() - cameraStartMs;
        if (elapsed <= 0L || elapsed >= 180L || cameraDegrees <= 0f) return 0f;
        double u = elapsed / 180.0;
        double env = u < 0.22 ? QianyaKinematics.smooth(u / 0.22) : Math.pow(1.0 - (u - 0.22) / 0.78, 1.8);
        return (float) (cameraDegrees * CAMERA_STRENGTH * env
                * ClientPreferences.Option.CAMERA.value() / 100.0) * cameraSign;
    }

    public static Track track(LivingEntity actor) {
        return actor == null ? null : TRACKS.get(actor);
    }

    public static Track getOrCreate(LivingEntity actor) {
        return TRACKS.computeIfAbsent(actor, ignored -> new Track());
    }

    public static boolean receiveVfx(AbilityVfxPayload packet) {
        if (packet.theme() != 18 || packet.kind() != AbilityVfxGeometry.CHARGE || packet.anchor() < 0) return false;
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

    public static boolean isTransformed(LivingEntity actor) {
        if (actor == null) return false;
        if (actor == Minecraft.getInstance().player && ClientDataHolder.buffTicks("yz_form") > 0) return true;
        return stage(actor, false) >= 3;
    }

    public static void receivePose(WeaponPosePayload packet, LivingEntity actor) {
        if (actor == null) return;
        double now = actor.tickCount;
        var track = getOrCreate(actor);
        var local = Minecraft.getInstance().player;
        boolean self = local != null && actor == local;
        if (packet.move() == Move.MARK_TICK) {
            if (!acceptContact(track, now, packet.started(), packet.duration())) return;
            if (self) {
                float sign = (track.move == Move.SECOND || track.move == Move.ECHO || track.move == Move.PURSUE)
                        ? -1f : 1f;
                float deg = packet.duration() >= 100 ? 0.68f : packet.duration() >= 70 ? 0.48f : 0.28f;
                triggerCamera(deg, sign);
            }
            return;
        }
        track.contactFence = Math.max(track.contactFence, packet.started() - 1L);
        track.blendFrom = track.lastPose;
        track.blendStart = now;
        track.inspect = -100.0;
        track.impact = -100.0;
        track.pause = 0.0;
        if (packet.move() == Move.RELAX) {
            track.move = null;
            return;
        }
        track.start = now;
        track.move = packet.move();
        track.duration = Math.max(1, packet.duration());
        track.rate = Math.max(0.1f, packet.rate());
        if (self) {
            switch (packet.move()) {
                case FINAL -> triggerCamera(0.44f, 1f);
                case CLEAVE -> triggerCamera(0.38f, 1f);
                case LINE -> triggerCamera(0.66f, 1f);
                case BOUNDARY -> triggerCamera(0.62f, -1f);
                case STEP -> triggerCamera(0.34f, -1f);
                case PURSUE -> triggerCamera(0.36f, -1f);
                case CLOSE_FIELD -> triggerCamera(0.32f, 1f);
                default -> {}
            }
        }
    }

    static boolean acceptContact(Track track, double now, long stamp, int ms) {
        if (track.move == null || stamp <= track.contactFence) return false;
        double age = now - track.start;
        if (age < 0.0 || age >= Math.min(10.0, track.duration)) return false;
        track.contactFence = stamp;
        track.impact = now;
        track.pause = Math.clamp(ms / 50.0, 0.0, 3.0);
        return true;
    }

    public static boolean testStaleFence() {
        var tr = new Track();
        tr.move = Move.FIRST;
        tr.start = 10;
        tr.duration = 9;
        tr.contactFence = 9;
        if (!acceptContact(tr, 11, 10, 75)) return false;
        if (acceptContact(tr, 12, 10, 75)) return false;
        tr.contactFence = 12;
        tr.move = Move.SECOND;
        tr.start = 13;
        if (acceptContact(tr, 13.5, 11, 75)) return false;
        return acceptContact(tr, 14, 13, 95) && tr.pause <= 3.0;
    }

    public static void startInspect() {
        var p = Minecraft.getInstance().player;
        if (p == null || !p.getMainHandItem().is(ModItems.QIANYA.get())) return;
        var track = getOrCreate(p);
        if (track.moveActive(p.tickCount)) return;
        track.blendFrom = track.lastPose;
        track.blendStart = p.tickCount;
        track.inspect = p.tickCount;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            resetAll();
            return;
        }
        TRACKS.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !p.isAlive()
                || !p.getMainHandItem().is(ModItems.QIANYA.get())
                || (p != mc.player && !FogOfWarClient.shouldRenderPlayer(p.getId())));
        if (!"yinzhe".equals(ClientDataHolder.characterId()) || !mc.player.isAlive() || mc.player.isSpectator()
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            cameraStartMs = 0L;
            var s = TRACKS.get(mc.player);
            if (s != null) {
                s.move = null;
                s.impact = -100.0;
                s.pause = 0.0;
                s.inspect = -100.0;
                s.contactFence = Long.MAX_VALUE / 2;
            }
        }
    }

    public static void resetAll() {
        TRACKS.clear();
        FORMS.clear();
        MARKS.clear();
        cameraStartMs = 0L;
        cameraDegrees = 0f;
    }
}
