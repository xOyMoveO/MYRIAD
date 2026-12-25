package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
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

/** Continuous 6-DOF first-person scythe kinematics with pose-blended combo chaining, slash ribbons, impact camera roll, and positive-scale sagittal mirroring. */
public final class JieView {
    private JieView() {}
    private static final Map<LivingEntity, Track> TRACKS = new WeakHashMap<>();
    private static final float CAMERA_STRENGTH = readCameraStrength();
    private static long cameraStartMs = 0L;
    private static float cameraDegrees = 0f;
    private static float cameraSign = 1f;
    private static long fovPulseStartMs = 0L;
    private static float fovPulsePeak = 0f;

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
        // Let a stronger hit supersede a weaker tail without jittering on tiny taps.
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
        double start = -100, inspect = -100, impact = -100, pause, born, returnTime = -100;
        double blendStart = -100;
        Pose last = Pose.ZERO, blendFrom = Pose.ZERO;
        int duration = 1, chain;
        double kill = -300, duel = -300;
        float rate = 1;
        Track(double time) { born = time; }
    }

    public record Ring(float spin, float radius, float scale) {}

    public static Ring regalia(LivingEntity p, float partial) {
        double now = p.tickCount + partial;
        var s = TRACKS.computeIfAbsent(p, ignored -> new Track(now));
        boolean quiet = LobbyClient.reducedMotion();
        double killAge = now - s.kill;
        double spin = quiet ? 0 : now * .014 + (killAge < 200 && s.chain >= 2 ? killAge * .022 : 0)
                - (killAge < 12 ? Math.sin(killAge * Math.PI / 12) * .75 : 0);
        float radius = (float) (10.4 + Math.max(0, 1 - (now - s.returnTime) / 12) * 1.8);
        float scale = (float) (.32 + .68 * smooth((now - s.born) / 35));
        if (now < s.duel || killAge < 200 && s.chain >= 5) scale *= 1.18f;
        return new Ring((float) spin, radius, scale);
    }

    public static int chainTier(LivingEntity p) {
        var s = TRACKS.get(p);
        if (s == null) return 0;
        return p.tickCount - s.kill < 200 ? Math.clamp(s.chain, 0, 5) : 0;
    }

    public static boolean inDuel(LivingEntity p) {
        var s = TRACKS.get(p);
        return s != null && p.tickCount < s.duel;
    }

    static void receive(WeaponPosePayload packet, LivingEntity actor) {
        double now = actor.tickCount;
        var track = TRACKS.computeIfAbsent(actor, ignored -> new Track(now));
        var local = Minecraft.getInstance().player;
        boolean self = local != null && actor == local;
        if (packet.move() == Move.MARK_TICK) {
            if (track.move != null && now - track.start < Math.min(10, track.duration)) {
                track.impact = now;
                track.pause = Math.min(3.0, packet.duration() / 50.0);
                if (self) {
                    float dirSign = (track.move == Move.SECOND || track.move == Move.IAI_RISE) ? -1f : 1f;
                    float deg = packet.duration() >= 110 ? 0.70f : packet.duration() >= 75 ? 0.54f : 0.34f;
                    triggerCamera(deg, dirSign);
                }
            }
            return;
        }
        if (packet.move() == Move.ECHO) {
            track.returnTime = now;
            track.blendFrom = track.last;
            track.blendStart = now;
            track.inspect = -100;
            track.born = -100;
            track.impact = -100;
            track.pause = 0;
            track.start = now;
            track.move = Move.ECHO;
            track.duration = Math.max(8, packet.duration());
            track.rate = Math.max(.1f, packet.rate());
            if (self) {
                triggerCamera(0.46f, -1f);
                triggerFovPulse(0.072f);
            }
            return;
        }
        if (packet.move() == Move.BARRIER) { track.kill = now; track.chain = packet.duration(); return; }
        if (packet.move() == Move.FIELD_SHIELD) { track.duel = now + packet.duration(); return; }
        // Capture current pose so every combo/skill transition blends smoothly with zero snap.
        track.blendFrom = track.last;
        track.blendStart = now;
        track.inspect = -100;
        track.born = -100;
        track.impact = -100;
        track.pause = 0;
        track.start = now;
        track.move = packet.move();
        track.duration = Math.max(1, packet.duration());
        track.rate = Math.max(.1f, packet.rate());
        if (self) {
            switch (packet.move()) {
                case IAI_RISE -> { triggerCamera(0.44f, -1f); triggerFovPulse(0.068f); }
                case THIRD -> triggerCamera(0.48f, 1f);
                case FINAL -> triggerCamera(0.42f, 1f);
                case LINE -> { triggerCamera(0.68f, 1f); triggerFovPulse(0.055f); }
                case STEP -> { triggerCamera(0.30f, -1f); triggerFovPulse(0.058f); }
                default -> {}
            }
        }
    }

    public static void reset() {
        TRACKS.clear();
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
        TRACKS.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !p.isAlive()
                || !p.getMainHandItem().is(ModItems.QUEYUE.get()));
        if (!"jie".equals(ClientDataHolder.characterId()) || !mc.player.isAlive() || mc.player.isSpectator()
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            cameraStartMs = 0L;
            fovPulseStartMs = 0L;
            var s = TRACKS.get(mc.player);
            if (s != null) { s.move = null; s.impact = -100; s.pause = 0; s.inspect = -100; }
            return;
        }
        if (mc.player.getMainHandItem().is(ModItems.QUEYUE.get())) {
            var s = TRACKS.computeIfAbsent(mc.player, p -> new Track(p.tickCount));
            if (mc.player.getDeltaMovement().horizontalDistanceSqr() > .001) s.born = -100;
        }
    }

    public static void inspect() {
        var p = Minecraft.getInstance().player;
        if (p == null || !p.getMainHandItem().is(ModItems.QUEYUE.get())) return;
        var s = TRACKS.computeIfAbsent(p, ignored -> new Track(p.tickCount));
        if (s.move != null && p.tickCount - s.start < s.duration) return;
        s.blendFrom = s.last;
        s.blendStart = p.tickCount;
        s.inspect = p.tickCount;
        s.born = -100;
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

    private static Pose sampleMove(Move move, double t, double contact) {
        if (move == null || t <= 0 || t >= 1) return Pose.ZERO;
        // Phase 1: tight assassin coil, Phase 2: explosive whip-snap & poised hold, Phase 3: crisp return.
        double wind = bell(Math.clamp(t / (contact * 1.05), 0, 1), .50);
        double slashRise = snapOut((t - contact * .38) / (contact * .68));
        double slashHold = 1 - smooth((t - .64) / .36);
        double strike = slashRise * slashHold;
        return switch (move) {
            case FIRST, CLEAVE -> new Pose(
                    .14 * wind - .38 * strike,
                    .05 * wind - .12 * strike,
                    .08 * wind - .20 * strike,
                    -.42 * wind + 1.24 * strike,
                    -.30 * wind + .88 * strike,
                    .10 * wind - .18 * strike);
            case SECOND, IAI_RISE -> new Pose(
                    -.28 * wind + .20 * strike,
                    -.20 * wind + .26 * strike,
                    .06 * wind - .18 * strike,
                    .68 * wind - .64 * strike,
                    .66 * wind - .90 * strike,
                    -.10 * wind + .16 * strike);
            case THIRD -> new Pose(
                    .08 * wind - .18 * strike,
                    .34 * wind - .34 * strike,
                    .10 * wind - .30 * strike,
                    -.18 * wind + .46 * strike,
                    -.22 * wind + .50 * strike,
                    .44 * wind - .96 * strike);
            case FINAL, LINE -> new Pose(
                    .18 * wind - .44 * strike,
                    .08 * wind - .14 * strike,
                    .10 * wind - .26 * strike,
                    -.50 * wind + 1.42 * strike,
                    -.38 * wind + 1.02 * strike,
                    .12 * wind - .22 * strike);
            case NEEDLE -> new Pose(
                    .05 * wind - .10 * strike,
                    -.05 * wind - .10 * strike,
                    .14 * wind - .42 * strike,
                    -.16 * wind + .38 * strike,
                    -.12 * wind + .36 * strike,
                    .08 * wind - .34 * strike);
            case DOME, LINE_READY -> new Pose(
                    -.08 * strike,
                    .22 * strike,
                    -.08 * strike,
                    .32 * strike,
                    .40 * strike,
                    .14 * strike);
            case STEP -> new Pose(
                    .20 * wind - .30 * strike,
                    .14 * wind - .28 * strike,
                    .08 * wind + .10 * strike,
                    -.48 * wind + .78 * strike,
                    -.40 * wind + .68 * strike,
                    .14 * wind - .24 * strike);
            case ECHO -> new Pose(
                    -.26 * wind + .22 * strike,
                    -.24 * wind + .22 * strike,
                    .10 * wind - .24 * strike,
                    .74 * wind - .86 * strike,
                    .68 * wind - 1.02 * strike,
                    -.12 * wind + .20 * strike);
            default -> Pose.ZERO;
        };
    }

    private static void addRibbonQuad(List<Quad> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
            int color, float alpha, int material, float u0, float u1) {
        if (alpha <= .01f) return;
        out.add(new Quad(a, b, c, d, color, alpha, material, false, u0, u1));
        out.add(new Quad(d, c, b, a, color, alpha, material, true, u0, u1));
    }

    /** Camera-space assassin slash ribbon swept across the lower/diagonal arc, respecting crosshair clearance & left-hand mirroring. */
    private static void renderSlashTrail(HandRenderContext e, Move move, double t, double contact, double side) {
        if (move == null || LobbyClient.reducedMotion() || ClientPreferences.Option.EFFECTS.value() <= 0) return;
        boolean slash = switch (move) {
            case FIRST, SECOND, THIRD, FINAL, CLEAVE, IAI_RISE, NEEDLE, LINE, STEP, ECHO -> true;
            default -> false;
        };
        if (!slash) return;
        double startT = contact * .35;
        double endT = .86;
        if (t <= startT || t >= endT) return;
        double phase = (t - startT) / (endT - startT);
        double env = Math.sin(Math.PI * Math.clamp(phase, 0, 1)) * (1.0 - .35 * phase);
        if (env <= .02) return;

        int segs = 9;
        double head = Math.min(1.0, phase * 1.45);
        double tail = Math.max(0.0, head - .68);
        if (head - tail < .05) return;

        List<Quad> quads = new ArrayList<>(segs * 6);
        boolean reverse = move == Move.SECOND || move == Move.IAI_RISE || move == Move.ECHO;
        boolean vertical = move == Move.THIRD || move == Move.STEP;
        boolean heavy = move == Move.FINAL || move == Move.LINE || move == Move.THIRD || move == Move.ECHO;
        boolean thrust = move == Move.NEEDLE;

        for (int i = 0; i < segs; i++) {
            double f0 = tail + (head - tail) * (i / (double) segs);
            double f1 = tail + (head - tail) * ((i + 1) / (double) segs);
            double s0 = Math.sin(Math.PI * (i / (double) segs));
            double s1 = Math.sin(Math.PI * ((i + 1) / (double) segs));
            Vec3 o0 = arcPoint(f0, reverse, vertical, heavy, thrust, side, true);
            Vec3 o1 = arcPoint(f1, reverse, vertical, heavy, thrust, side, true);
            Vec3 i0 = arcPoint(f0, reverse, vertical, heavy, thrust, side, false);
            Vec3 i1 = arcPoint(f1, reverse, vertical, heavy, thrust, side, false);
            Vec3 m0 = i0.lerp(o0, .58);
            Vec3 m1 = i1.lerp(o1, .58);
            float aSeg = (float) (env * (.30 + .70 * (s0 + s1) * .5));
            float u0 = (float) (i / (double) segs);
            float u1 = (float) ((i + 1) / (double) segs);
            // Dark void inner slash band for crisp assassin contrast.
            addRibbonQuad(quads, m0, m1, i1, i0, 0x180534, aSeg * .80f, AbilityVfxMaterials.JIE_RIFT, u0, u1);
            // Blazing lunar-silver razor leading edge.
            addRibbonQuad(quads, o0, o1, m1, m0, heavy ? 0xFFF8FF : 0xF5EEFF, aSeg * .96f,
                    AbilityVfxMaterials.JIE_RIFT, u0, u1);
            // Subtle outer violet glow flare.
            Vec3 g0 = i0.lerp(o0, 1.16);
            Vec3 g1 = i1.lerp(o1, 1.16);
            addRibbonQuad(quads, g0, g1, o1, o0, 0xA46EFF, aSeg * .58f, AbilityVfxMaterials.JIE_RIFT, u0, u1);
        }
        AttackTrailRenderer.submit(e, quads);
    }

    private static Vec3 arcPoint(double f, boolean reverse, boolean vertical, boolean heavy, boolean thrust,
            double side, boolean outer) {
        double r = outer ? (heavy ? .86 : .74) : (heavy ? .50 : .44);
        if (thrust) {
            double x = (.26 - .30 * f) * side;
            double y = -.24 + .08 * Math.sin(f * Math.PI) + (outer ? .05 : -.04);
            double z = -.66 - .56 * f;
            return new Vec3(x, y, z);
        }
        if (vertical) {
            double ang = -0.55 + f * 1.85;
            double x = (.36 - .62 * f + (outer ? .05 : -.04)) * side;
            double y = .22 - .68 * Math.sin(ang * .65) - (outer ? .02 : -.12);
            double z = -.78 - .28 * Math.sin(f * Math.PI) - (outer ? .08 : 0);
            return new Vec3(x, y, z);
        }
        double a = reverse ? (-1.05 + f * 2.15) : (1.15 - f * 2.30);
        double x = Math.sin(a) * r * side;
        double y = (reverse ? (-.36 + .40 * f) : (-.14 - .24 * f)) + (outer ? 0.0 : -0.05);
        double z = -.66 - Math.cos(a) * (outer ? .36 : .22);
        return new Vec3(x, y, z);
    }

    private static void part(HandRenderContext event, String name, double x, double y, double z, double scale) {
        if (scale < .005) return;
        var item = event.getItemStack().copy();
        item.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", name));
        var stack = event.getPoseStack();
        stack.pushPose();
        stack.translate(x, y, z);
        stack.scale((float) scale, (float) scale, (float) scale);
        ClientItemRenderer.submit(Minecraft.getInstance().player, item, ItemDisplayContext.NONE, stack,
                event.getSubmitNodeCollector(), event.getPackedLight());
        stack.popPose();
    }

    public static boolean render(HandRenderContext e) {
        var p = Minecraft.getInstance().player;
        if (p == null || e.isCanceled() || e.getHand() != InteractionHand.MAIN_HAND
                || !e.getItemStack().is(ModItems.QUEYUE.get()) || !ClientDataHolder.modEnabled()) return false;
        var s = TRACKS.computeIfAbsent(p, k -> new Track(k.tickCount));
        double now = p.tickCount + e.getPartialTick();
        double time = now - s.start;
        double contact = s.move == Move.THIRD || s.move == Move.FINAL ? .36 : .28;
        double t = time * s.rate / s.duration;
        if (ClientPreferences.Option.HIT_STOP.on()
                && s.impact >= s.start && s.impact - s.start < Math.min(10, s.duration) && t > contact) {
            double held = Math.min(.40, s.pause / s.duration);
            t = contact + Math.max(0, t - contact - held) * (1 - contact) / (1 - contact - held);
        }
        t = Math.clamp(t, 0, 1);
        double inspect = (now - s.inspect) / 80;
        double raise = smooth(inspect * 5) * (1 - smooth((inspect - .78) / .22));
        double orbScale = smooth((inspect - .16) / .18) * (1 - smooth((inspect - .76) / .14));
        double absorb = smooth((inspect - .36) / .28) * (1 - smooth((inspect - .76) / .20));
        double equip = 1 - smooth((now - s.born) / 45);
        Pose target = sampleMove(s.move, t, contact);
        double blend = smooth((now - s.blendStart) / 2.6);
        Pose pose = blend < 1 ? s.blendFrom.lerp(target, blend) : target;
        s.last = pose;
        boolean active = t < 1 || raise > 0 || blend < 1;
        if (active) e.holdEquipped();
        boolean left = p.getMainArm() == HumanoidArm.LEFT;
        double side = left ? -1 : 1;
        if (t < 1 && raise <= .01) {
            renderSlashTrail(e, s.move, t, contact, side);
        }
        var stack = e.getPoseStack();
        stack.pushPose();
        try {
            WeaponMicroMotion.apply(e, .46, active);
            double run = p.isSprinting() && !active ? .09 : 0;
            double tx = (.52 + pose.tx - .24 * raise) * side;
            double ty = -.54 + pose.ty + .24 * raise - run - .36 * equip;
            double tz = -.88 + pose.tz - .16 * raise;
            double yaw = -.78 + pose.yaw + raise * 2.0;
            double rollAngle = -.18 + pose.roll + raise * 1.15 - .42 * equip;
            double pitch = -.22 + pose.pitch;
            stack.translate(tx, ty, tz);
            if (left) {
                stack.rotate(Axis.YP.rotation((float) (Math.PI - yaw)));
                stack.rotate(Axis.ZP.rotation((float) rollAngle));
                stack.rotate(Axis.XP.rotation((float) (-pitch)));
            } else {
                stack.rotate(Axis.YP.rotation((float) yaw));
                stack.rotate(Axis.ZP.rotation((float) rollAngle));
                stack.rotate(Axis.XP.rotation((float) pitch));
            }
            double size = .46 - .10 * raise;
            stack.scale((float) size, (float) size, (float) size);
            int chain = 0;
            for (int tier = 5; tier >= 1; tier--) {
                if (ClientDataHolder.buffTicks("jie_chain_" + tier) > 0) { chain = tier; break; }
            }
            boolean waveBuff = ClientDataHolder.buffTicks("jie_barrier_wave") > 0;
            boolean huntBuff = ClientDataHolder.buffTicks("jie_hunt_recast") > 0
                    || ClientDataHolder.buffTicks("jie_hook_recast") > 0;
            boolean crescentBuff = ClientDataHolder.buffTicks("jie_crescent") > 0;
            double hover = LobbyClient.reducedMotion() ? 0 : (.024 + .009 * chain + (waveBuff || huntBuff ? .032 : 0))
                    * Math.sin(now * (.14 + .04 * chain + (waveBuff || huntBuff ? .10 : 0)));
            double split = crescentBuff ? -.055
                    : hover + (t < contact && t > 0 ? .11 * smooth(t / contact) : 0);
            part(e, "queyue_haft", 0, 0, 0, 1 - absorb);
            part(e, "queyue_shards", 0, split + absorb * .55, 0, 1 - absorb);
            part(e, "jie_garb_grip", 0, .05, 0, 1);
            // Charged blade aura gleam when Rift Strike, Hengguan wave stance, or Moon Hunt combo is primed.
            if ((crescentBuff || waveBuff || huntBuff) && !LobbyClient.reducedMotion()
                    && ClientPreferences.Option.EFFECTS.value() > 0 && absorb < .3) {
                float pulse = (float) (.42 + .24 * Math.sin(now * .34));
                int glowCol = crescentBuff ? 0xFFF2FF : waveBuff ? 0xC688FF : 0xE8D4FF;
                List<Quad> gleam = new ArrayList<>(2);
                addRibbonQuad(gleam, new Vec3(-.95, .64, .03), new Vec3(-.10, .92, .03),
                        new Vec3(-.10, .58, .03), new Vec3(-.95, .36, .03),
                        glowCol, pulse, AbilityVfxMaterials.JIE_ARC, 0f, 1f);
                AttackTrailRenderer.submit(e, gleam);
            }
            if (p.getOffhandItem().isEmpty()) {
                part(e, "jie_garb_grip", -.22 * raise, .49, .06, 1);
                if (orbScale > .005) {
                    stack.pushPose();
                    stack.translate(-.22 * raise, .56, .26);
                    if (!LobbyClient.reducedMotion()) {
                        stack.rotate(Axis.YP.rotation((float) (now * .16)));
                        stack.rotate(Axis.ZP.rotation((float) (now * .11)));
                    }
                    part(e, "jie_garb_orb", 0, 0, 0, 1.45 * orbScale);
                    stack.popPose();
                }
            }
        } finally {
            stack.popPose();
        }
        e.setCanceled(true);
        return true;
    }
}
