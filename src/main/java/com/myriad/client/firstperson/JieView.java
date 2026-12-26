package com.myriad.client.firstperson;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.JieScythePrototype.Action;
import com.myriad.client.firstperson.JieScythePrototype.Frame;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Armless 6-DOF first-person crescent scythe renderer for Jie (听虚·界), aligned with ADR 0009:
 * single-pass read-only frame sampling, shoulder-pivot orthogonal kinematics, Hermite combo chaining,
 * stale-fenced contact hit-stop, blade-anchored 3-layer lunar slash ribbons, and synchronized third-person hooks.
 */
public final class JieView {
    private JieView() {}

    private static final Map<LivingEntity, RegaliaTrack> REGALIA = new WeakHashMap<>();
    private static final JieScythePrototype LOCAL_RIG = new JieScythePrototype();
    private static final JieContact LOCAL_CONTACT = new JieContact();
    private static final Deque<BladeSample> TRAIL = new ArrayDeque<>(10);
    private static final int MAX_TRAIL_SAMPLES = 9;

    private static LivingEntity localOwner;
    private static Object localLevel;
    private static boolean localEquipped;
    private static double lastTrailTime = Double.NEGATIVE_INFINITY;
    private static Action lastTrailAction;

    private static final float CAMERA_STRENGTH = readCameraStrength();
    private static long cameraStartMs = 0L;
    private static float cameraDegrees = 0f;
    private static float cameraSign = 1f;
    private static long fovPulseStartMs = 0L;
    private static float fovPulsePeak = 0f;

    private record BladeSample(double time, Vec3 outerTip, Vec3 outerMid, Vec3 innerTip, float alpha, boolean heavy) {}

    private static final class RegaliaTrack {
        double born;
        double returnTime = -100;
        double kill = -300;
        double duel = -300;
        double skillBurst = -300;
        int chain;

        RegaliaTrack(double time) {
            born = time;
        }
    }

    public record Ring(float spin, float radius, float scale, float tilt) {}

    private static float readCameraStrength() {
        try {
            float v = Float.parseFloat(System.getProperty("myriad.jieCameraStrength", "1"));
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

    private static void triggerFovPulse(float peak) {
        if (LobbyClient.reducedMotion()) return;
        fovPulseStartMs = System.currentTimeMillis();
        fovPulsePeak = Math.clamp(peak, 0f, 0.08f);
    }

    /** World-only impact camera roll (strictly <= 0.72 deg, real-time unscaled decay). */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getCameraEntity() != mc.player
                || !mc.options.getCameraType().isFirstPerson() || mc.gui.screen() != null
                || !ClientDataHolder.modEnabled() || !"jie".equals(ClientDataHolder.characterId())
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

    /** Smooth additive FOV boost for Jie's shadow-blink dashes and dimensional rift glide. */
    public static float fovBoost() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !ClientDataHolder.modEnabled()
                || !"jie".equals(ClientDataHolder.characterId()) || LobbyClient.reducedMotion()) {
            return 0f;
        }
        float steady = 0f;
        if (ClientDataHolder.buffTicks("jie_rift") > 0 || ClientDataHolder.buffTicks("jie_duel") > 0) {
            steady = 0.036f;
        }
        long elapsed = System.currentTimeMillis() - fovPulseStartMs;
        float pulse = 0f;
        if (elapsed >= 0L && elapsed < 260L && fovPulsePeak > 0f) {
            double u = elapsed / 260.0;
            pulse = (float) (fovPulsePeak * (u < 0.25 ? smooth(u / 0.25) : 1.0 - smooth((u - 0.25) / 0.75)));
        }
        return Math.max(steady, pulse);
    }

    /** Shared mapping from WeaponPosePayload.Move to Jie's semantic action channel (zero protocol change). */
    public static Action mapMove(Move move) {
        return JieScythePrototype.mapMove(move);
    }

    public static Ring regalia(LivingEntity p, float partial) {
        double now = p.tickCount + partial;
        var s = REGALIA.computeIfAbsent(p, ignored -> new RegaliaTrack(now));
        boolean quiet = LobbyClient.reducedMotion();
        double killAge = now - s.kill;
        double burstAge = now - s.skillBurst;
        double returnAge = now - s.returnTime;
        boolean duelNow = now < s.duel;
        double burstEnv = burstAge >= 0 && burstAge < 16 ? Math.sin(Math.PI * burstAge / 16.0) : 0.0;
        double spin = quiet ? 0.0
                : now * (duelNow ? 0.032 : 0.016)
                + (killAge < 200 && s.chain >= 2 ? killAge * 0.022 : 0.0)
                + burstEnv * 0.42
                - (killAge < 12 ? Math.sin(killAge * Math.PI / 12.0) * 0.75 : 0.0);
        float radius = (float) (9.2
                + Math.max(0.0, 1.0 - returnAge / 14.0) * 2.2
                + burstEnv * 1.4
                + (duelNow ? 1.2 : 0.0));
        float scale = (float) (0.36 + 0.64 * smooth((now - s.born) / 30.0));
        if (duelNow || (killAge < 200 && s.chain >= 5)) scale *= 1.16f;
        float tilt = quiet ? 0f : (float) (burstEnv * 0.22 + (duelNow ? 0.14 : 0.0));
        return new Ring((float) spin, radius, scale, tilt);
    }

    public static int chainTier(LivingEntity p) {
        var s = REGALIA.get(p);
        if (s == null) return 0;
        return p.tickCount - s.kill < 200 ? Math.clamp(s.chain, 0, 5) : 0;
    }

    public static boolean inDuel(LivingEntity p) {
        var s = REGALIA.get(p);
        return s != null && p.tickCount < s.duel;
    }

    static void receive(WeaponPosePayload packet, LivingEntity actor) {
        if (packet == null || actor == null) return;
        double now = actor.tickCount;
        var regalia = REGALIA.computeIfAbsent(actor, ignored -> new RegaliaTrack(now));
        var local = Minecraft.getInstance().player;
        boolean self = local != null && actor == local;
        Move move = packet.move();

        if (move == Move.MARK_TICK) {
            if (self) {
                boolean accepted = LOCAL_CONTACT.receive(packet.started(), now, packet.duration());
                if (accepted) {
                    Action cur = LOCAL_RIG.currentAction();
                    float dirSign = (cur == Action.BASIC_2 || cur == Action.BACKSTAB
                            || cur == Action.HUNT_DASH || cur == Action.WAVE_2) ? -1f : 1f;
                    float deg = packet.duration() >= 110 ? 0.70f : packet.duration() >= 75 ? 0.52f : 0.32f;
                    triggerCamera(deg, dirSign);
                }
            }
            return;
        }
        if (move == Move.BARRIER) {
            regalia.kill = now;
            regalia.chain = packet.duration();
            return;
        }
        if (move == Move.RELAX) {
            if (self) {
                LOCAL_CONTACT.cancel();
                LOCAL_RIG.reset();
                TRAIL.clear();
            }
            JieHeldView.cancelActor(actor);
            return;
        }
        if (move == Move.FIELD_SHIELD) {
            regalia.duel = now + packet.duration();
            regalia.skillBurst = now;
        }
        if (move == Move.ECHO) {
            regalia.returnTime = now;
            regalia.skillBurst = now;
        } else if (move != Move.FIRST && move != Move.SECOND && move != Move.THIRD) {
            regalia.skillBurst = now;
        }

        Action mapped = mapMove(move);
        if (mapped == null) return;

        int dur = Math.max(1, packet.duration());
        double rate = Math.max(0.15, packet.rate());
        JieHeldView.trigger(actor, mapped, now, dur, rate);

        if (self) {
            double[] window = LOCAL_RIG.trigger(mapped, now, dur, rate);
            LOCAL_CONTACT.start(now, window[0], window[1]);
            TRAIL.clear();
            lastTrailAction = mapped;
            switch (mapped) {
                case BACKSTAB -> { triggerCamera(0.42f, -1f); triggerFovPulse(0.068f); }
                case RIFT_RETURN -> { triggerCamera(0.44f, -1f); triggerFovPulse(0.072f); }
                case RIFT_ENTER -> { triggerCamera(0.28f, -1f); triggerFovPulse(0.056f); }
                case HUNT_DASH -> { triggerCamera(0.32f, -1f); triggerFovPulse(0.060f); }
                case BASIC_3, EMPOWERED, HUNT_REAP, WAVE_3 -> triggerCamera(0.46f, 1f);
                case FOLD_SLASH -> { triggerCamera(0.68f, 1f); triggerFovPulse(0.058f); }
                case BARRIER_BURST -> triggerCamera(0.36f, -1f);
                default -> {}
            }
        }
    }

    public static void reset() {
        REGALIA.clear();
        LOCAL_RIG.reset();
        LOCAL_CONTACT.reset();
        TRAIL.clear();
        JieHeldView.reset();
        localOwner = null;
        localLevel = null;
        localEquipped = false;
        lastTrailTime = Double.NEGATIVE_INFINITY;
        lastTrailAction = null;
        cameraStartMs = 0L;
        cameraDegrees = 0f;
        fovPulseStartMs = 0L;
        fovPulsePeak = 0f;
        com.myriad.client.state.JieHearing.reset();
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            reset();
            return;
        }
        REGALIA.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !p.isAlive()
                || !p.getMainHandItem().is(ModItems.QUEYUE.get()));
        JieHeldView.prune(mc);

        boolean holding = mc.player.getMainHandItem().is(ModItems.QUEYUE.get());
        if (!"jie".equals(ClientDataHolder.characterId()) || !mc.player.isAlive()
                || mc.player.isSpectator() || ClientDataHolder.buffTicks("g1_stun") > 0 || !holding) {
            cameraStartMs = 0L;
            fovPulseStartMs = 0L;
            LOCAL_CONTACT.cancel();
            LOCAL_RIG.reset();
            TRAIL.clear();
            JieHeldView.cancelActor(mc.player);
            localEquipped = false;
            return;
        }

        if (localOwner != mc.player || localLevel != mc.level) {
            localOwner = mc.player;
            localLevel = mc.level;
            LOCAL_RIG.reset();
            LOCAL_CONTACT.reset();
            TRAIL.clear();
            localEquipped = false;
        }
        var regalia = REGALIA.computeIfAbsent(mc.player, p -> new RegaliaTrack(p.tickCount));
        if (mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.001) {
            regalia.born = -100;
        }
    }

    public static void inspect() {
        var p = Minecraft.getInstance().player;
        if (p == null || !p.getMainHandItem().is(ModItems.QUEYUE.get())
                || !ClientDataHolder.modEnabled() || !"jie".equals(ClientDataHolder.characterId())
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return;
        }
        double now = p.tickCount;
        if (LOCAL_RIG.startInspect(now)) {
            JieHeldView.startInspect(p, now);
        }
    }

    public static boolean isInspectingLocal() {
        var p = Minecraft.getInstance().player;
        return p != null && LOCAL_RIG.inspecting(p.tickCount);
    }

    public static boolean render(HandRenderContext e) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || e.isCanceled() || e.getHand() != InteractionHand.MAIN_HAND
                || !e.getItemStack().is(ModItems.QUEYUE.get()) || !ClientDataHolder.modEnabled()) {
            return false;
        }
        double realNow = p.tickCount + Math.clamp(e.getPartialTick(), 0f, 1f);
        if (!localEquipped) {
            localEquipped = true;
            LOCAL_RIG.equip(realNow, e.getEquipProgress());
        }

        double visualNow = ClientPreferences.Option.HIT_STOP.on()
                ? LOCAL_CONTACT.animationTime(realNow)
                : realNow;
        double vibration = ClientPreferences.Option.HIT_STOP.on() && !LobbyClient.reducedMotion()
                ? LOCAL_CONTACT.vibration(realNow)
                : 0.0;

        int chain = 0;
        for (int tier = 5; tier >= 1; tier--) {
            if (ClientDataHolder.buffTicks("jie_chain_" + tier) > 0) {
                chain = tier;
                break;
            }
        }
        boolean waveBuff = ClientDataHolder.buffTicks("jie_barrier_wave") > 0;
        boolean huntBuff = ClientDataHolder.buffTicks("jie_hunt_recast") > 0
                || ClientDataHolder.buffTicks("jie_hook_recast") > 0;
        boolean crescentBuff = ClientDataHolder.buffTicks("jie_crescent") > 0;
        boolean primed = crescentBuff || waveBuff || huntBuff;
        boolean left = p.getMainArm() == HumanoidArm.LEFT;

        Frame frame = LOCAL_RIG.sample(realNow, visualNow, left, p.isSprinting(), primed, chain, vibration);
        if (frame.active() || frame.inspecting()) {
            e.holdEquipped();
        }

        var stack = e.getPoseStack();
        stack.pushPose();
        try {
            // Stage 4 procedural micro-motion (camera-space identity + walk/look spring lag, attenuated during active strokes).
            WeaponMicroMotion.apply(e, 0.44 * frame.microWeight(), frame.active() || frame.inspecting());

            // Submit blade-anchored dynamic 3-layer slash ribbon in camera space before pushing item transform.
            updateAndRenderTrail(e, frame, realNow);

            // Apply authoritative 6-DOF scythe transform (armless, det=+1 for both right and left hands).
            stack.mulPose(frame.itemMatrix());

            // 1. Main obsidian haft & primary crescent blade
            submitModelPart(e, p, "queyue_haft");

            // 2. Floating crescent shards (24 pieces) rotating/expanding smoothly around crescent pivot
            var sh = frame.shards();
            stack.pushPose();
            try {
                if (sh.radialSpread() != 0f || sh.liftY() != 0f || sh.tiltZ() != 0f) {
                    Vector3f piv = JieScythePrototype.SHARDS_PIVOT;
                    stack.translate(piv.x, piv.y, piv.z);
                    if (sh.tiltZ() != 0f) {
                        stack.rotate(Axis.ZP.rotation(sh.tiltZ()));
                    }
                    stack.translate(-piv.x - sh.radialSpread() * 0.55f, -piv.y + sh.liftY(), -piv.z);
                }
                submitModelPart(e, p, "queyue_shards");
            } finally {
                stack.popPose();
            }

            // 3. Model-locked crescent blade lunar aura (primed buffs, heavy skills, or inspect resonance)
            float auraStrength = Math.max(sh.glowBoost(), primed ? 0.52f : 0f);
            if (auraStrength > 0.08f && !LobbyClient.reducedMotion()
                    && ClientPreferences.Option.EFFECTS.value() > 0) {
                submitBladeAura(e, realNow, auraStrength, crescentBuff, waveBuff, frame.inspecting());
            }
        } finally {
            stack.popPose();
        }
        e.setCanceled(true);
        return true;
    }

    private static void submitModelPart(HandRenderContext e, LivingEntity actor, String modelName) {
        var item = e.getItemStack().copy();
        item.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", modelName));
        ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, e.getPoseStack(),
                e.getSubmitNodeCollector(), e.getPackedLight());
    }

    private static void updateAndRenderTrail(HandRenderContext e, Frame frame, double realNow) {
        if (LobbyClient.reducedMotion() || ClientPreferences.Option.EFFECTS.value() <= 0) {
            TRAIL.clear();
            return;
        }
        if (!frame.trailActive() || frame.action() != lastTrailAction) {
            if (!frame.trailActive()) {
                // Smoothly retire stale samples outside active window.
                while (!TRAIL.isEmpty() && realNow - TRAIL.peekFirst().time() > 2.2) {
                    TRAIL.removeFirst();
                }
                if (TRAIL.size() < 2) {
                    TRAIL.clear();
                    return;
                }
            } else {
                TRAIL.clear();
                lastTrailAction = frame.action();
            }
        }

        // Record new blade sample only when monotonic time advances (strict single-frame idempotence).
        if (frame.trailActive() && (!Double.isFinite(lastTrailTime) || realNow > lastTrailTime + 0.06 || TRAIL.isEmpty())) {
            Matrix4f m = frame.itemMatrix();
            Vector3f tip = JieScythePrototype.transformModelPoint(m, JieScythePrototype.BLADE_TIP);
            Vector3f mid = JieScythePrototype.transformModelPoint(m, JieScythePrototype.BLADE_MID);
            Vector3f root = JieScythePrototype.transformModelPoint(m, JieScythePrototype.BLADE_ROOT);
            Vec3 tipV = new Vec3(tip.x, tip.y, tip.z);
            Vec3 midV = new Vec3(mid.x, mid.y, mid.z);
            Vec3 innerV = tipV.lerp(new Vec3(root.x, root.y, root.z), frame.heavyTrail() ? 0.62 : 0.52);
            // Subdivide large inter-frame gaps so fast swings form a silky continuous crescent ribbon even at 30 fps.
            if (!TRAIL.isEmpty()) {
                BladeSample prev = TRAIL.peekLast();
                double gap = realNow - prev.time();
                if (gap > 0.20 && gap < 1.2) {
                    BladeSample midSample = new BladeSample(
                            0.5 * (prev.time() + realNow),
                            prev.outerTip().lerp(tipV, 0.5),
                            prev.outerMid().lerp(midV, 0.5),
                            prev.innerTip().lerp(innerV, 0.5),
                            0.5f * (prev.alpha() + frame.trailIntensity()),
                            frame.heavyTrail());
                    TRAIL.addLast(midSample);
                }
            }
            TRAIL.addLast(new BladeSample(realNow, tipV, midV, innerV, frame.trailIntensity(), frame.heavyTrail()));
            while (TRAIL.size() > MAX_TRAIL_SAMPLES + 3) {
                TRAIL.removeFirst();
            }
            lastTrailTime = realNow;
        }

        if (TRAIL.size() < 2) return;
        List<BladeSample> pts = new ArrayList<>(TRAIL);
        int segs = pts.size() - 1;
        List<Quad> quads = new ArrayList<>(segs * 6);
        for (int i = 0; i < segs; i++) {
            BladeSample s0 = pts.get(i);
            BladeSample s1 = pts.get(i + 1);
            // Skip degenerate overlapping points.
            if (s0.outerTip().distanceToSqr(s1.outerTip()) < 1e-5) continue;
            float u0 = (float) i / segs;
            float u1 = (float) (i + 1) / segs;
            float fade = (float) Math.pow(0.5 * (u0 + u1), 0.65);
            float ageFade = (float) Math.clamp(1.0 - Math.max(0.0, realNow - s1.time()) / 2.6, 0.0, 1.0);
            float alpha = Math.clamp(0.5f * (s0.alpha() + s1.alpha()) * fade * ageFade, 0f, 1f);
            if (alpha <= 0.02f) continue;

            Vec3 o0 = s0.outerTip();
            Vec3 o1 = s1.outerTip();
            Vec3 i0 = s0.innerTip();
            Vec3 i1 = s1.innerTip();
            Vec3 m0 = i0.lerp(o0, 0.58);
            Vec3 m1 = i1.lerp(o1, 0.58);
            Vec3 g0 = i0.lerp(o0, 1.22);
            Vec3 g1 = i1.lerp(o1, 1.22);

            // Layer 1: deep obsidian void core behind the blade edge
            addRibbonQuad(quads, m0, m1, i1, i0, 0x16042E, alpha * 0.82f, AbilityVfxMaterials.JIE_RIFT, u0, u1);
            // Layer 2: sharp lunar-silver leading cutting edge
            addRibbonQuad(quads, o0, o1, m1, m0, s1.heavy() ? 0xFFF9FF : 0xF2EAFF, alpha * 0.98f,
                    AbilityVfxMaterials.JIE_RIFT, u0, u1);
            // Layer 3: outer violet dimensional flare
            addRibbonQuad(quads, g0, g1, o1, o0, 0xA870FF, alpha * 0.60f, AbilityVfxMaterials.JIE_RIFT, u0, u1);
        }
        if (!quads.isEmpty()) {
            AttackTrailRenderer.submit(e, quads);
        }
    }

    private static void submitBladeAura(
            HandRenderContext e, double realNow, float strength,
            boolean crescentBuff, boolean waveBuff, boolean inspecting) {
        float pulse = (float) (strength * (0.62 + 0.38 * Math.sin(realNow * (inspecting ? 0.24 : 0.34))));
        int col = crescentBuff ? 0xFFF4FF : waveBuff ? 0xC888FF : 0xE6D0FF;
        List<Quad> gleam = new ArrayList<>(8);
        // Two curved segments hugging queyue's real crescent blade profile in model space.
        addRibbonQuad(gleam,
                new Vec3(-0.22, 1.28, 0.022), new Vec3(-0.98, 1.22, 0.022),
                new Vec3(-0.74, 0.98, 0.022), new Vec3(-0.20, 1.06, 0.022),
                col, pulse * 0.72f, AbilityVfxMaterials.JIE_ARC, 0f, 1f);
        addRibbonQuad(gleam,
                new Vec3(-0.98, 1.22, 0.022), new Vec3(-1.46, 0.54, 0.022),
                new Vec3(-1.10, 0.60, 0.022), new Vec3(-0.74, 0.98, 0.022),
                col, pulse * 0.85f, AbilityVfxMaterials.JIE_ARC, 0f, 1f);
        AttackTrailRenderer.submit(e, gleam);
    }

    private static void addRibbonQuad(List<Quad> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
            int color, float alpha, int material, float u0, float u1) {
        if (alpha <= 0.01f) return;
        out.add(new Quad(a, b, c, d, color, alpha, material, false, u0, u1));
        out.add(new Quad(d, c, b, a, color, alpha, material, true, u0, u1));
    }

    private static double smooth(double v) {
        v = Math.clamp(v, 0.0, 1.0);
        return v * v * (3.0 - 2.0 * v);
    }
}
