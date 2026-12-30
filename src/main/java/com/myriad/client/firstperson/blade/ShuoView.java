package com.myriad.client.firstperson.blade;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Shuo (居合·朔) armless first-person pair with shared grip/scabbard kinematics, smooth sprint-to-cut
 * transitions, permanent holdEquipped + true-switch draw-equip, mechanism-linked dual-stance inspect,
 * real-time decaying 3-axis camera feedback, and F5 third-person actor lifecycle parity.
 */
public final class ShuoView {
    public static final double DRAW_EQUIP_TICKS = 8.0;
    public static final double INSPECT_TICKS = ShuoBladePoseTracker.INSPECT_TICKS;

    private static final ShuoMotion MOTION = new ShuoMotion();
    private static double impact = -1000.0;
    private static long lastImpact = -1L, stampFloor = -1L;
    private static float sprint, priorSprint;
    private static double drawEquipStart = -1000.0;
    private static int lastSlot = -1;
    private static HumanoidArm lastArm;
    private static Object owner, world;
    private static boolean predictedDrawn;
    private static boolean inspectDrawSoundPlayed;
    private static boolean inspectLockSoundPlayed;

    private ShuoView() {}

    /** Pure-math smooth draw-equip offset applied only on real slot/arm/owner/world switches. */
    public static float computeDrawEquip(double ageTicks) {
        if (!Double.isFinite(ageTicks) || ageTicks < 0.0 || ageTicks >= DRAW_EQUIP_TICKS) return 0f;
        float t = ShuoRig.ease(ageTicks / DRAW_EQUIP_TICKS);
        return 1f - t;
    }

    /**
     * Pure-math mechanism-linked first-person inspect frame sampler.
     *
     * <ul>
     *   <li>Sheathed: "Koi-guchi-kiri" — pushes 36% of the curved blade cleanly along the exact
     *       {@link ShuoRig#guided} throat path, pauses to catch moonlight, then locks back shut.</li>
     *   <li>Drawn: lifts the blade diagonally across the lower-mid frame (keeping crosshair clear),
     *       slowly rolls along its shaft to inspect the curved silver edge, then settles smoothly.</li>
     * </ul>
     */
    public static ShuoRig.Frame sampleInspectFrame(ShuoRig.Frame base, double progress, boolean drawn) {
        double u = Math.clamp(progress, 0.0, 1.0);
        if (!drawn) {
            float out = ShuoRig.ease(u / 0.28);
            float in = 1f - ShuoRig.ease((u - 0.70) / 0.26);
            float pull = 0.36f * out * in;
            ShuoRig.Frame guided = ShuoRig.guided(ShuoViewPayload.CHARGE, pull);
            // Gentle wrist presentation lift while keeping blade & sheath rigorously locked on the same curved path.
            float lift = (float) Math.sin(Math.PI * u) * 0.14f;
            float bringIn = (float) Math.sin(Math.PI * u) * 0.08f;
            Vector3f shift = new Vector3f(bringIn, lift, -0.05f * (float) Math.sin(Math.PI * u));
            return new ShuoRig.Frame(
                    new Vector3f(guided.palm()).add(shift),
                    new Vector3f(guided.axis()),
                    new Vector3f(guided.edge()),
                    new Vector3f(guided.mouth()).add(shift),
                    new Vector3f(guided.sheathAxis()),
                    0.35f * pull / 0.36f,
                    guided.action(),
                    -1f);
        }
        float show = ShuoRig.ease(u / 0.22) * (1f - ShuoRig.ease((u - 0.74) / 0.26));
        float rollWave = ShuoRig.ease((u - 0.22) / 0.26) - ShuoRig.ease((u - 0.54) / 0.24);
        Vector3f targetPalm = new Vector3f(0.18f, -0.44f, -1.24f);
        Vector3f targetAxis = new Vector3f(-0.88f, 0.34f, -0.33f).normalize();
        Vector3f palm = new Vector3f(base.palm()).lerp(targetPalm, show);
        Vector3f axis = new Vector3f(base.axis()).lerp(targetAxis, show).normalize();
        float rollAngle = 1.65f * show + 1.15f * rollWave;
        Vector3f edge = new Vector3f(base.edge()).rotateAxis(rollAngle, axis.x, axis.y, axis.z).normalize();
        return new ShuoRig.Frame(palm, axis, edge, new Vector3f(base.mouth()), new Vector3f(base.sheathAxis()),
                0.30f * show, base.action(), -1f);
    }

    /** World camera roll/pitch/yaw hook invoked by {@code RivetWorldRollMixin}. */
    public static void applyImpact(PoseStack pose) {
        Minecraft mc = Minecraft.getInstance();
        if (!isFirstPersonRender(mc) || menu(mc)) return;
        ShuoBladeCamera.applyToWorld(pose);
    }

    /** Authoritative owner-only hit-contact receipt for visual hit-stop (<= 150 ms) and camera kick. */
    public static void contact(long stamp) {
        Minecraft mc = Minecraft.getInstance();
        if (!isShuoActor(mc) || stamp <= lastImpact || stamp < stampFloor
                || mc.level.getGameTime() - stamp > 2) return;
        double now = mc.player.tickCount;
        if (!MOTION.active(now) || MOTION.progress(now) > 0.76
                || MOTION.action(now) == ShuoViewPayload.SHEATHE
                || MOTION.action(now) == ShuoViewPayload.CHARGE) return;
        lastImpact = stamp;
        impact = Math.max(now, MOTION.started() + 0.6);
        int act = MOTION.action(now);
        boolean basic = ShuoViewPayload.basicAction(act);
        float pref = ClientPreferences.Option.CAMERA.value() / 100f;
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        if (basic) {
            ShuoBladeCamera.kick(0.18f, -0.14f, 0.24f, left, reduced, pref);
        } else {
            ShuoBladeCamera.kick(0.28f, -0.22f, 0.44f, left, reduced, pref);
        }
    }

    /** Active local Shuo actor check (valid in both first-person and F5 third-person). */
    private static boolean isShuoActor(Minecraft mc) {
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled()
                && "shuo".equals(ClientDataHolder.characterId()) && mc.player.isAlive()
                && !mc.player.isSpectator() && !RespawnSpectatorView.isActive()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.getCameraEntity() == mc.player
                && mc.player.getMainHandItem().is(ModItems.SHUO_SWORD.get());
    }

    /** First-person rendering gate (requires first-person camera). */
    private static boolean isFirstPersonRender(Minecraft mc) {
        return isShuoActor(mc) && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean menu(Minecraft mc) {
        return mc.gui.screen() != null || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying());
    }

    private static boolean drawn() {
        Minecraft mc = Minecraft.getInstance();
        boolean itemDrawn = mc.player != null && ShuoWeaponState.drawn(mc.player.getMainHandItem());
        return itemDrawn || ClientDataHolder.syncedCounter("g1_shuo_drawn") > 0;
    }

    public static void reset() {
        impact = -1000.0;
        drawEquipStart = -1000.0;
        lastImpact = stampFloor = -1L;
        sprint = priorSprint = 0f;
        lastSlot = -1;
        lastArm = null;
        owner = world = null;
        predictedDrawn = false;
        inspectDrawSoundPlayed = false;
        inspectLockSoundPlayed = false;
        MOTION.reset();
        ShuoBladeCamera.reset();
        ShuoBladePoseTracker.reset();
    }

    private static void check(Minecraft mc) {
        int slot = mc.player.getInventory().getSelectedSlot();
        HumanoidArm arm = mc.player.getMainArm();
        if (owner != mc.player || world != mc.level) {
            reset();
            owner = mc.player;
            world = mc.level;
            lastSlot = slot;
            lastArm = arm;
            drawEquipStart = mc.player.tickCount;
        } else if (slot != lastSlot || arm != lastArm) {
            lastSlot = slot;
            lastArm = arm;
            drawEquipStart = mc.player.tickCount;
            ShuoBladePoseTracker.cancelInspect(mc.player);
        }
    }

    /** Broadcast WeaponPosePayload entry routed from {@code WeaponBodyPose.receive}. */
    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        ShuoBladePoseTracker.receivePose(p, actor);
    }

    /** Owner-only confirmed ShuoViewPayload entry (active in both FP and F5 TP). */
    public static void receive(ShuoViewPayload p) {
        Minecraft mc = Minecraft.getInstance();
        if (!isShuoActor(mc) || menu(mc)) return;
        check(mc);
        double now = mc.player.tickCount;
        boolean old = drawn() || predictedDrawn;
        if (MOTION.accept(p, now, Math.max(0, mc.level.getGameTime() - p.started()), old)) {
            stampFloor = Math.max(stampFloor, p.started());
            impact = -1000.0;
            ShuoBladePoseTracker.receiveOwnerCue(p, mc.player, old);
            kickForCue(mc, p.action());
            if (ShuoViewPayload.moonCut(p.action()) || ShuoViewPayload.basicAction(p.action())
                    || p.action() == ShuoViewPayload.FLASH
                    || (p.action() >= ShuoViewPayload.CUT_LEFT && p.action() <= ShuoViewPayload.CUT_DOWN)) {
                predictedDrawn = true;
            }
            if (p.action() == ShuoViewPayload.RIPOSTE || p.action() == ShuoViewPayload.SHEATHE) {
                predictedDrawn = false;
            }
            if (p.action() == ShuoViewPayload.CANCEL) {
                predictedDrawn = drawn();
            }
        }
    }

    private static void kickForCue(Minecraft mc, int action) {
        float pref = ClientPreferences.Option.CAMERA.value() / 100f;
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        switch (action) {
            case ShuoViewPayload.COUNTER, ShuoViewPayload.RIPOSTE ->
                    ShuoBladeCamera.kick(-0.22f, -0.20f, 0.50f, left, reduced, pref);
            case ShuoViewPayload.FLASH ->
                    ShuoBladeCamera.kick(0.26f, -0.18f, 0.36f, left, reduced, pref);
            case ShuoViewPayload.MOON_FIRST ->
                    ShuoBladeCamera.kick(0.12f, -0.22f, 0.28f, left, reduced, pref);
            case ShuoViewPayload.MOON_SECOND ->
                    ShuoBladeCamera.kick(0.12f, 0.24f, -0.28f, left, reduced, pref);
            case ShuoViewPayload.MOON_THIRD, ShuoViewPayload.RETURNING_MOON ->
                    ShuoBladeCamera.kick(0.32f, -0.16f, 0.36f, left, reduced, pref);
            case ShuoViewPayload.SHEATHE ->
                    ShuoBladeCamera.kick(0.08f, 0.08f, -0.10f, left, reduced, pref);
            default -> {}
        }
    }

    /** Public inspect trigger routed from {@code MyriadClient} (works in both FP and F5 TP). */
    public static void inspect() {
        Minecraft mc = Minecraft.getInstance();
        if (!isShuoActor(mc) || menu(mc)) return;
        check(mc);
        double now = mc.player.tickCount;
        if (MOTION.active(now) || mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()
                || mc.player.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.buffTicks("g1_shuo_sheathing") > 0) {
            return;
        }
        boolean isDrawn = drawn();
        if (ShuoBladePoseTracker.startInspect(mc.player, isDrawn)) {
            inspectDrawSoundPlayed = false;
            inspectLockSoundPlayed = false;
        }
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!isShuoActor(mc) || menu(mc)) {
            reset();
            return;
        }
        check(mc);
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            reset();
            return;
        }
        double now = mc.player.tickCount;
        priorSprint = sprint;
        boolean wantSprint = mc.player.isSprinting() && !MOTION.active(now);
        float sRate = wantSprint ? 0.32f : 0.40f;
        sprint += ((wantSprint ? 1f : 0f) - sprint) * sRate;
        if (sprint < 1e-3f && !wantSprint) sprint = 0f;

        if (MOTION.active(now) || mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()
                || mc.player.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0) {
            ShuoBladePoseTracker.cancelInspect(mc.player);
        } else {
            predictedDrawn = drawn();
            double ip = ShuoBladePoseTracker.inspectProgress(mc.player, now);
            if (ip >= 0.0) {
                if (!inspectDrawSoundPlayed && ip >= 0.06) {
                    inspectDrawSoundPlayed = true;
                    boolean insDrawn = ShuoBladePoseTracker.inspectDrawn(mc.player);
                    playLocalInspectCue(mc, insDrawn ? "shuo_draw" : "shuo_friction", insDrawn ? 0.24f : 0.30f, insDrawn ? 1.18f : 1.08f);
                }
                if (!inspectLockSoundPlayed && !ShuoBladePoseTracker.inspectDrawn(mc.player) && ip >= 0.78) {
                    inspectLockSoundPlayed = true;
                    playLocalInspectCue(mc, "shuo_sheathe", 0.34f, 1.04f);
                }
            }
        }
    }

    private static void playLocalInspectCue(Minecraft mc, String soundId, float volume, float pitch) {
        try {
            SoundEvent ev = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("myriad", soundId));
            mc.getSoundManager().play(SimpleSoundInstance.forUI(ev, pitch, volume));
        } catch (Exception ignored) {
            // Optional audio cue; never interrupt pose logic.
        }
    }

    /** Local attack prediction (runs in both FP and F5 TP so third-person basic slashes feel immediate). */
    public static void onAttack(AttackInput e) {
        Minecraft mc = Minecraft.getInstance();
        if (!e.isAttack() || e.isCanceled() || !e.shouldSwingHand() || !isShuoActor(mc) || menu(mc)
                || ClientDataHolder.isChanneling() || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.buffTicks("g1_shuo_sheathing") > 0
                || mc.player.getAttackStrengthScale(0.5f) < 1f
                || (!e.isMeleeAssist() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK)) {
            return;
        }
        check(mc);
        ShuoBladePoseTracker.cancelInspect(mc.player);
        double now = mc.player.tickCount;
        double previous = MOTION.started();
        boolean wasDrawn = drawn() || predictedDrawn;
        MOTION.basic(now, now + 1, wasDrawn, mc.player.getCurrentItemAttackStrengthDelay());
        if (previous != MOTION.started()) {
            stampFloor = mc.level.getGameTime();
            impact = -1000.0;
            ShuoBladePoseTracker.onLocalBasic(mc.player, MOTION.action(MOTION.started()),
                    MOTION.started(), MOTION.duration(), wasDrawn);
        }
    }

    public static boolean render(HandRenderContext e) {
        Minecraft mc = Minecraft.getInstance();
        if (!isFirstPersonRender(mc)) {
            // Never reset while actor is valid in F5 third-person; only bail on non-FP render.
            if (!isShuoActor(mc)) reset();
            return false;
        }
        if (e.isCanceled() || menu(mc)) return false;
        check(mc);
        boolean free = mc.player.getOffhandItem().isEmpty();
        if (e.getHand() == InteractionHand.OFF_HAND) {
            if (free) e.setCanceled(true);
            return free;
        }
        if (!e.getItemStack().is(ModItems.SHUO_SWORD.get())) return false;

        // Permanently lock vanilla equip bob so attacks & ShuoWeaponState.DRAWN NBT updates never dip the blade.
        e.holdEquipped();

        double now = mc.player.tickCount + e.getPartialTick();
        boolean held = drawn() || predictedDrawn;
        if (impact >= MOTION.started() && now >= impact && now < impact + 3.0
                && ClientPreferences.Option.HIT_STOP.on()) {
            now -= Math.min(now - impact, impact + 3.0 - now) * 0.8;
        }

        var f = MOTION.frame(now, held);
        double inspectProg = ShuoBladePoseTracker.inspectProgress(mc.player, now);
        boolean inspecting = !MOTION.active(now) && inspectProg >= 0.0;
        if (inspecting) {
            f = sampleInspectFrame(f, inspectProg, ShuoBladePoseTracker.inspectDrawn(mc.player));
        } else if (!held && !MOTION.active(now) && ClientDataHolder.syncedCounter("g1_shuo_gauge") >= 100) {
            f = ShuoRig.frame(ShuoViewPayload.CHARGE, 1, false);
        }

        if (ClientPreferences.Option.WEAPON_MOTION.on()) {
            WeaponMicroMotion.apply(e, 0.57, MOTION.active(now));
        }

        boolean mirror = mc.player.getMainArm() == HumanoidArm.LEFT;
        var stack = e.getPoseStack();
        stack.pushPose();
        try {
            // True-switch draw-equip entry (only on slot/arm/owner/world switch).
            float drawEquip = computeDrawEquip(now - drawEquipStart);
            if (drawEquip > 1e-4f) {
                stack.translate((mirror ? -1f : 1f) * 0.06f * drawEquip, -0.26f * drawEquip, 0.08f * drawEquip);
                stack.rotate(com.mojang.math.Axis.XP.rotationDegrees(-14f * drawEquip));
            }

            // Smooth sprint low-carry with rhythmic stride sway & gentle damping into active cuts.
            float run = priorSprint + (sprint - priorSprint) * e.getPartialTick();
            if (run > 1e-3f && ClientPreferences.Option.WEAPON_MOTION.on()) {
                float s = ShuoRig.ease(run);
                boolean reduced = LobbyClient.reducedMotion();
                float sway = reduced ? 0f : (float) Math.sin(now * 0.62) * s;
                float bob = reduced ? 0f : (float) Math.abs(Math.cos(now * 0.62)) * s;
                float sideSign = mirror ? -1f : 1f;
                if (held) {
                    // Drawn low-carry: sleek diagonal tuck clear of crosshair, ready for sprint-to-cut.
                    stack.translate(sideSign * (0.145f * s + 0.018f * sway),
                            -0.145f * s - 0.016f * bob, 0.055f * s);
                    stack.rotate(com.mojang.math.Axis.ZP.rotationDegrees(-sideSign * (24f * s + 2.2f * sway)));
                    stack.rotate(com.mojang.math.Axis.XP.rotationDegrees(-8f * s));
                } else {
                    // Sheathed iai dash-carry: hands poised low over left hip scabbard with subtle cadence.
                    stack.translate(sideSign * (-0.065f * s + 0.014f * sway),
                            -0.115f * s - 0.014f * bob, 0.065f * s);
                    stack.rotate(com.mojang.math.Axis.ZP.rotationDegrees(-sideSign * (8f * s + 1.4f * sway)));
                    stack.rotate(com.mojang.math.Axis.XP.rotationDegrees(6f * s));
                }
            }

            if (!free) {
                stack.translate(ShuoRig.occupiedOffset(f, mirror), 0, 0);
            }
            Matrix4f sheathMat = ShuoRig.sheath(f, mirror);
            item(e, sheathMat, ModItems.SHUO_SCABBARD.get().getDefaultInstance());
            boolean finish = ClientDataHolder.buffTicks("g1_shuo_finish") > 0;
            int edge = ClientDataHolder.syncedCounter("g1_shuo_gauge");
            if ((finish || ClientDataHolder.buffTicks("g1_shuo_eclipse") > 0 || (!held && edge >= 25) || inspecting)
                    && ClientPreferences.Option.EFFECTS.value() > 0) {
                int inlayEdge = ClientDataHolder.buffTicks("g1_shuo_eclipse") > 0 ? 100
                        : (inspecting ? Math.max(edge, 65) : edge);
                AttackTrailRenderer.submit(e, ShuoBladeLight.inlay(sheathMat, now * 0.88, finish, inlayEdge));
            }
            Matrix4f blade = ShuoRig.blade(f, mirror);
            item(e, blade, e.getItemStack());
            if (!MOTION.active(now) && (inspecting || now % 157 < 9 || !held)) {
                float bladeAlpha = inspecting ? 0.72f : 0.50f;
                AttackTrailRenderer.submit(e, ShuoBladeLight.build(blade, ShuoBladeLight.exposure(f), now / 12.0, bladeAlpha, true));
            }
            AttackTrailRenderer.submit(e, ShuoTrail.build(MOTION, now, held, mirror, !free));
            AttackTrailRenderer.submit(e, ShuoSkillTrail.build(MOTION, now, mirror));
        } finally {
            stack.popPose();
        }
        e.setCanceled(true);
        return true;
    }

    private static void item(HandRenderContext e, Matrix4f at, ItemStack item) {
        Minecraft mc = Minecraft.getInstance();
        var stack = e.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(at);
            ClientItemRenderer.submit(mc.player, item, ItemDisplayContext.NONE, stack,
                    e.getSubmitNodeCollector(), e.getPackedLight());
        } finally {
            stack.popPose();
        }
    }
}
