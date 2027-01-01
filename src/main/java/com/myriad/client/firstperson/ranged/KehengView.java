package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponHands;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.blade.ShuoRig;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Weapon-only first-person rapier view and F5-safe actor lifecycle for Keheng (时律·刻衡 / {@code hengke}).
 *
 * <p>Implements ADR 0009 kinematics with permanent {@code holdEquipped()} + true-switch draw-equip,
 * smooth low-carry sprint and sprint-to-action blending, restrained real-time decaying world camera
 * feedback ({@link KehengRapierCamera}), full-kit {@link KehengRapierPoseTracker} linkage, and
 * synchronized FP + F5 third-person 「时律·时间重构」 weapon inspect.
 */
public final class KehengView {
    private static final Vector3f ESCAPEMENT_LOCAL = new Vector3f(1.58f / 16f, 1.62f / 16f, -0.42f / 16f);
    public static final double INSPECT_DURATION = 80.0;

    private static final double SPRINT_RAMP_IN = 3.5;
    private static final double SPRINT_RAMP_OUT = 4.5;
    private static final double SPRINT_RESIDUAL_TICKS = 4.5;

    private static Object ownerIdentity, world;
    private static int lastSlot = -1;
    private static HumanoidArm lastMainArm;
    private static double drawStartTick = Double.NEGATIVE_INFINITY;
    private static float drawInitialDrop;

    private static double sprintWeight;
    private static double lastSprintClock = Double.NEGATIVE_INFINITY;
    private static double sprintResidualStart = Double.NEGATIVE_INFINITY;
    private static double sprintResidualPeak;

    private static final KehengRapierPose.Controller CONTROLLER = new KehengRapierPose.Controller();
    private static double inspectStart = Double.NEGATIVE_INFINITY;
    private static int inspectSoundStage;

    public static void clearStroke() {
        CONTROLLER.clear();
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
    }

    private static int turnTicks;
    private static float turnYaw, lastYaw, lastPitch;

    public static void reset() {
        turnTicks=0;
        CONTROLLER.resetAll();
        KehengRapierCamera.reset();
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        ownerIdentity = null;
        world = null;
        lastSlot = -1;
        lastMainArm = null;
        drawStartTick = Double.NEGATIVE_INFINITY;
        drawInitialDrop = 0f;
        sprintWeight = 0.0;
        lastSprintClock = Double.NEGATIVE_INFINITY;
        sprintResidualStart = Double.NEGATIVE_INFINITY;
        sprintResidualPeak = 0.0;
    }

    public static void clearOwner(int entityId) {
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == entityId) reset();
        KehengRapierPoseTracker.clearEntity(entityId);
    }

    public static void applyImpact(PoseStack stack) {
        KehengRapierCamera.applyToWorld(stack);
    }

    public static void interruptStroke(double now) {
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        CONTROLLER.interrupt(now);
    }

    /** Routes incoming {@link WeaponPosePayload} to the tracker, interrupts stale strokes, and fires camera feedback. */
    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        KehengRapierPoseTracker.receive(p, actor);
        var mc = Minecraft.getInstance();
        if (mc.player == null || actor != mc.player || !isKehengActor(mc)) return;
        Move move = p.move();
        if(move==Move.RAPIER && !CONTROLLER.isActive(mc.player.tickCount))attack(mc);
        if(move==Move.PURSUE && com.myriad.client.state.ClientPreferences.Option.KEHENG_TURN.on()){
            turnTicks=3;
            lastYaw=mc.player.getYRot();
            lastPitch=mc.player.getXRot();
            turnYaw=p.yaw();
        }
        if (move != Move.RAPIER && move != Move.FOLLOW && move != Move.ECHO && move != Move.MARK_TICK
                && move != Move.FIELD_SHIELD && move != Move.BARRIER) {
            double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            captureSprintEntry(now);
            interruptStroke(now);
        }
        emitSkillCameraKick(mc, move);
    }

    public static void contact(long serverTick) {
        var mc = Minecraft.getInstance();
        if (!isKehengActor(mc) || ownerIdentity != mc.player || world != mc.level) return;
        if (CONTROLLER.contact(serverTick, mc.player.tickCount) && mc.options.getCameraType().isFirstPerson()) {
            boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
            KehengRapierCamera.kick(-0.16f, 0.12f, -0.14f, left, LobbyClient.reducedMotion());
        }
    }

    /** Local attack hook invoked BEFORE {@code !isFirstPerson()} gate so both FP and F5 TP lunges trigger immediately. */
    public static void onAttack(AttackInput event) {
        if (event.isCanceled() || !event.shouldSwingHand()) return;
        var mc = Minecraft.getInstance();
        if (!isKehengActor(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (ClientDataHolder.basicAttackCooldownNow()>0) return;
        if (!event.isMeleeAssist() && mc.hitResult != null
                && mc.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) return;
        attack(mc);
    }

    public static void attack(Minecraft mc) {
        if (!isKehengActor(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        checkOwner(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        captureSprintEntry(now);
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        float delay = mc.player.getCurrentItemAttackStrengthDelay();
        CONTROLLER.attack(mc.player.tickCount, delay);
        if (mc.level != null) {
            double worldNow = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            KehengRapierPoseTracker.startLocalBasic(mc.player.getId(), worldNow, delay);
        }
        if (mc.options.getCameraType().isFirstPerson()) {
            boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
            KehengRapierCamera.kick(-0.10f, 0.06f, -0.08f, left, LobbyClient.reducedMotion());
        }
    }

    public static boolean inspecting(double now) {
        return Double.isFinite(now) && Double.isFinite(inspectStart)
                && now >= inspectStart && now < inspectStart + INSPECT_DURATION;
    }

    public static double inspectProgress(double now) {
        if (!inspecting(now)) return 0.0;
        return (now - inspectStart) / INSPECT_DURATION;
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isKehengActor(mc) || mc.player.isSprinting()
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        checkOwner(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var snap = KehengRapierPoseTracker.sample(mc.player, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
        if (CONTROLLER.isActive(now) || inspecting(now) || snap.active()) return;
        inspectStart = now;
        inspectSoundStage = 0;
        if (mc.level != null) {
            double worldNow = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            KehengRapierPoseTracker.startLocalInspect(mc.player.getId(), worldNow);
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("blade"),
                    net.minecraft.sounds.SoundSource.PLAYERS, .22f, 1.28f, false);
        }
    }

    private KehengView() {}

    /** True whenever local player is alive Keheng holding Hengke (works in both FP and F5 third-person). */
    private static boolean isKehengActor(Minecraft mc) {
        var owner = mc.player;
        return owner != null && mc.level != null && ClientDataHolder.modEnabled()
                && "keheng".equals(ClientDataHolder.characterId()) && owner.isAlive() && !owner.isSpectator()
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && owner.getMainHandItem().is(ModItems.HENGKE.get()) && mc.gui.screen() == null
                && !owner.isUsingItem() && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    private static boolean isFirstPersonRender(Minecraft mc) {
        return isKehengActor(mc)
                && mc.options.getCameraType().isFirstPerson()
                && mc.getCameraEntity() == mc.player;
    }

    private static void checkOwner(Minecraft mc) {
        int slot = mc.player.getInventory().getSelectedSlot();
        HumanoidArm arm = mc.player.getMainArm();
        if (ownerIdentity == mc.player && world == mc.level) {
            if (slot != lastSlot || arm != lastMainArm) {
                lastSlot = slot;
                lastMainArm = arm;
                drawStartTick = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
                drawInitialDrop = 0.68f;
            }
            return;
        }
        reset();
        ownerIdentity = mc.player;
        world = mc.level;
        lastSlot = slot;
        lastMainArm = arm;
        drawStartTick = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        drawInitialDrop = 0.62f;
    }

    private static void captureSprintEntry(double now) {
        if (sprintWeight > 0.04) {
            sprintResidualPeak = sprintWeight;
            sprintResidualStart = now;
        }
    }

    private static double updateSprintWeight(double now, boolean sprinting, boolean combatActive) {
        if (!Double.isFinite(lastSprintClock) || now < lastSprintClock - 2.0) {
            sprintWeight = (sprinting && !combatActive) ? 1.0 : 0.0;
            lastSprintClock = now;
        } else if (now > lastSprintClock + 1e-5) {
            double dt = Math.min(2.0, now - lastSprintClock);
            boolean target = sprinting && !combatActive;
            double rate = target ? (1.0 / SPRINT_RAMP_IN) : (-1.0 / SPRINT_RAMP_OUT);
            sprintWeight = Math.clamp(sprintWeight + rate * dt, 0.0, 1.0);
            lastSprintClock = now;
        }
        double residual = 0.0;
        if (Double.isFinite(sprintResidualStart)) {
            double age = now - sprintResidualStart;
            if (age >= SPRINT_RESIDUAL_TICKS || age < 0.0) {
                sprintResidualStart = Double.NEGATIVE_INFINITY;
                sprintResidualPeak = 0.0;
            } else {
                double u = age / SPRINT_RESIDUAL_TICKS;
                residual = sprintResidualPeak * (1.0 - (u * u * (3.0 - 2.0 * u)));
            }
        }
        return Math.max(sprintWeight, residual);
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isKehengActor(mc)) {
            if (ownerIdentity != null) reset();
            return;
        }
        checkOwner(mc);
        if(turnTicks>0){
            if(mc.player.getYRot()!=lastYaw||mc.player.getXRot()!=lastPitch||mc.gui.screen()!=null
                    || ClientDataHolder.buffTicks("g1_stun")>0)turnTicks=0;
            else{
                lastYaw+=net.minecraft.util.Mth.wrapDegrees(turnYaw-lastYaw)/turnTicks--;
                mc.player.setYRot(lastYaw);
            }
        }
        double now = mc.player.tickCount;
        if (mc.player.isSprinting() || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) {
            if (inspecting(now)) {
                inspectStart = Double.NEGATIVE_INFINITY;
                inspectSoundStage = 0;
                if (mc.level != null) {
                    KehengRapierPoseTracker.cancelLocalInspect(mc.player.getId(), mc.level.getGameTime());
                }
            }
        }
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            interruptStroke(now);
            if (mc.level != null) {
                KehengRapierPoseTracker.abortLocal(mc.player.getId(), mc.level.getGameTime());
            }
        }
        if (inspecting(now)) {
            advanceInspectAudio(mc, inspectProgress(now));
        } else {
            inspectSoundStage = 0;
        }
    }

    private static void advanceInspectAudio(Minecraft mc, double inspectProg) {
        if (mc.player == null || mc.level == null) return;
        int tickStage = inspectProg >= 0.68 ? 5
                : inspectProg >= 0.48 ? 4
                : inspectProg >= 0.38 ? 3
                : inspectProg >= 0.28 ? 2
                : inspectProg >= 0.18 ? 1 : 0;
        if (tickStage > inspectSoundStage) {
            inspectSoundStage = tickStage;
            if (tickStage <= 4) {
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        com.myriad.registry.ModSounds.keheng("pulse"),
                        net.minecraft.sounds.SoundSource.PLAYERS, .17f, 1.06f + tickStage * 0.09f, false);
            } else {
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        com.myriad.registry.ModSounds.keheng("echo"),
                        net.minecraft.sounds.SoundSource.PLAYERS, .24f, 1.24f, false);
            }
        }
    }

    private static void emitSkillCameraKick(Minecraft mc, Move move) {
        if (!mc.options.getCameraType().isFirstPerson() || mc.player == null) return;
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();
        switch (move) {
            case NEEDLE_READY -> KehengRapierCamera.kick(0.08f, -0.05f, -0.08f, left, reduced);
            case NEEDLE -> KehengRapierCamera.kick(-0.24f, 0.10f, -0.14f, left, reduced);
            case CALIBRATE -> KehengRapierCamera.kick(-0.08f, 0.06f, -0.10f, left, reduced);
            case STEP, PURSUE -> KehengRapierCamera.kick(0.14f, 0.16f, -0.22f, left, reduced);
            case BOUNDARY, DENIAL -> KehengRapierCamera.kick(0.22f, -0.10f, 0.16f, left, reduced);
            case FOLLOW_READY -> KehengRapierCamera.kick(-0.14f, 0.08f, -0.12f, left, reduced);
            case CLOSE_FIELD -> KehengRapierCamera.kick(-0.16f, -0.12f, 0.16f, left, reduced);
            case DOME -> KehengRapierCamera.kick(-0.34f, 0.12f, -0.18f, left, reduced);
            case LINE_READY -> KehengRapierCamera.kick(0.12f, -0.06f, -0.10f, left, reduced);
            case LINE -> KehengRapierCamera.kick(-0.38f, 0.14f, -0.22f, left, reduced);
            case ECHO -> KehengRapierCamera.kick(-0.08f, 0.06f, -0.08f, left, reduced);
            case FIELD_SHIELD -> KehengRapierCamera.kick(-0.09f, -0.06f, 0.08f, left, reduced);
            default -> {}
        }
    }

    /** Pure-math discrete 4-beat watchmaker escapement ratchet (0 -> 4) with crisp spring overshoot. */
    public static double escapementStep(double u) {
        double[] beats = {0.18, 0.28, 0.38, 0.48};
        double value = 0.0;
        for (double b : beats) {
            if (u <= b) continue;
            double f = Math.clamp((u - b) / 0.055, 0.0, 1.0);
            double snap = f * f * (3.0 - 2.0 * f);
            double overshoot = 0.14 * Math.sin(Math.PI * f) * Math.exp(-2.4 * f);
            value += snap + overshoot;
        }
        return value;
    }

    /** Pure-math camera-space inspect matrix for Keheng's 「时律 · 时间重构」 (shared with 30/60/120 fps checks). */
    public static Matrix4f inspectItemMatrix(double progress, boolean left) {
        double u = Math.clamp(progress, 0.0, 1.0);
        int side = left ? -1 : 1;
        float show = smooth(u / 0.15) * (1f - smooth((u - 0.78) / 0.22));
        float salute = smooth((u - 0.54) / 0.12) * (1f - smooth((u - 0.76) / 0.20));
        double step = escapementStep(u);

        float gx = mix(0.56f, 0.45f, show);
        gx = mix(gx, 0.48f, salute);
        float gy = mix(-0.42f, -0.17f, show);
        gy = mix(gy, -0.24f, salute);
        float gz = mix(-1.22f, -0.96f, show);
        gz = mix(gz, -1.08f, salute);

        float ax = mix(0.13f, 0.30f, show);
        ax = mix(ax, 0.09f, salute);
        float ay = mix(0.25f, 0.28f, show);
        ay = mix(ay, 0.54f, salute);
        float az = mix(-0.96f, -0.91f, show);
        az = mix(az, -0.835f, salute);

        // Turn guard toward viewer (-42 deg), click +8 deg per escapement tick (+32 deg), then crisp 360 salute back to 142 deg.
        double rollDeg = 142.0
                - 42.0 * smooth(u / 0.15)
                + 8.0 * step
                + 370.0 * smooth((u - 0.55) / 0.23);
        // Settle seamlessly to 142 + 360 = 502 deg (congruent to 142 deg mod 360).
        rollDeg = rollDeg + (502.0 - rollDeg) * smooth((u - 0.78) / 0.22);

        var wrist = new Matrix4f().translation(side * gx, gy, gz);
        var axis = new Vector3f(-side * ax, ay, az).normalize();
        var blade = ShuoRig.basis(new Vector3f(), axis, new Vector3f(1, 0, 0), false)
                .rotateY(side * (float) Math.toRadians(rollDeg))
                .scale(KehengRapierPose.SWORD_SCALE)
                .translate(0, -KehengRapierPose.GRIP_Y, 0);
        return wrist.mul(blade);
    }

    private static float smooth(double v) {
        float t = (float) Math.clamp(v, 0.0, 1.0);
        return t * t * (3f - 2f * t);
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public static boolean render(HandRenderContext e) {
        var mc = Minecraft.getInstance();
        var owner = mc.player;
        if (!isFirstPersonRender(mc) || !e.getItemStack().is(ModItems.HENGKE.get()) || e.isCanceled()
                || e.getHand() != InteractionHand.MAIN_HAND) return false;

        checkOwner(mc);
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        int side = left ? -1 : 1;
        float partial = e.getPartialTick();
        double now = owner.tickCount + partial;
        var snap = KehengRapierPoseTracker.sample(owner, partial);
        boolean skillActive = snap.active() && snap.action() != KehengRapierPoseTracker.Action.BASIC_THRUST;
        boolean combatActive = CONTROLLER.isActive(now) || skillActive;
        if (combatActive || owner.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0) {
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectSoundStage = 0;
        }
        boolean inspecting = !combatActive && inspecting(now);
        double inspectProg = inspecting ? inspectProgress(now) : 0.0;
        boolean active = combatActive || inspecting;

        // Permanently hold vanilla equip progress so attacks/skills never sink and float up on recovery.
        e.holdEquipped();
        WeaponMicroMotion.apply(e, inspecting ? .28 : .72, active);

        double effectiveSprint = inspecting ? 0.0 : updateSprintWeight(now, owner.isSprinting(), combatActive);
        float drawEquip = KehengRapierPose.computeDrawEquip(now, drawStartTick, drawInitialDrop, active);
        boolean reduced = LobbyClient.reducedMotion();

        Matrix4f item;
        Vector3f palm;
        float supportWeight;
        if (inspecting) {
            item = inspectItemMatrix(inspectProg, left);
            palm = item.transformPosition(new Vector3f(0f, KehengRapierPose.GRIP_Y, 0f));
            supportWeight = 0f;
            advanceInspectAudio(mc, inspectProg);
        } else {
            inspectSoundStage = 0;
            var stab = CONTROLLER.sample(now);
            var frame = KehengRapierPose.sampleFirstPerson(left, stab, snap, effectiveSprint, drawEquip, reduced);
            palm = frame.palm();
            item = frame.item();
            if(snap.action()==KehengRapierPoseTracker.Action.BASIC_THRUST&&snap.active()){
                KehengWatch.swing(item,owner,snap,side,reduced);
            }
            supportWeight = frame.supportWeight();
        }
        var pose = e.getPoseStack();
        if (ClientDataHolder.buffTicks("g1_keheng_vanish")>0
                && snap.action()!=KehengRapierPoseTracker.Action.RA_DOME) {
            e.setCanceled(true);
            return true;
        }
        pose.pushPose();
        try {
            float bring=inspecting?smooth(inspectProg/.25)*(1-smooth((inspectProg-.76)/.24)):0;
            float sway=reduced?0:(float)Math.sin(now*.13)*.009f;
            float beat=snap.active()&&!reduced?(float)Math.sin(Math.PI*snap.actionProgress()):0;
            float raise=snap.action()==KehengRapierPoseTracker.Action.RB_WINDUP?beat:0;
            if(snap.action()==KehengRapierPoseTracker.Action.RA_DOME)bring=Math.max(bring,beat);
            float flip=snap.action()==KehengRapierPoseTracker.Action.Q_THRUST?beat:0;
            float scale=.175f+.093f*bring+.02f*raise;
            pose.mulPose(new Matrix4f().translation(-side*(.355f-.15f*bring-.20f*raise),
                            -.167f+.135f*bring+sway+.21f*raise,-.73f)
                    .rotateY(side*(.22f+.91f*flip)).rotateX(-.18f-(float)effectiveSprint*.35f).scale(scale));
            KehengWatch.draw(owner,pose,e.getSubmitNodeCollector(),e.getPackedLight(),snap,true,reduced);
        } finally {pose.popPose();}
        pose.pushPose();
        try {
            pose.mulPose(item);
            if(!KehengWatch.reconstruct(owner,pose,e.getSubmitNodeCollector(),e.getPackedLight(),inspectProg,reduced))
                ClientItemRenderer.submit(owner,e.getItemStack(),ItemDisplayContext.NONE,pose,
                        e.getSubmitNodeCollector(),e.getPackedLight());
        } finally {
            pose.popPose();
        }
        if (inspecting) {
            int marks = ClientDataHolder.syncedCounter("g1_keheng_charges");
            boolean follow = ClientDataHolder.buffTicks("g1_keheng_field") > 0;
            boolean graze = ClientDataHolder.buffTicks("g1_keheng_echo") > 0;
            boolean theft = ClientDataHolder.buffTicks("g1_keheng_preview") > 0;
            int captured = Math.min(4,ClientDataHolder.syncedCounter("g1_keheng_heal")/125);
            AttackTrailRenderer.submit(e,
                    inspectChronoQuads(item, inspectProg, now, marks, follow, graze, theft, captured, reduced));
        } else {
            double age = CONTROLLER.effectiveAge(now);
            if (age > .35 && age < 2.4) {
                var tip = KehengRapierPose.tipPosition(item);
                MeleeBladeLight.needle(e, tip, side, age);
            }
        }
        e.setCanceled(true);
        return true;
    }

    /**
     * Pure-math chronometric escapement dial, stepped clock needle, blade filament flow, and live
     * Charge, rewind and field linkage during Keheng's 「时律 · 时间重构」 weapon inspect.
     */
    public static java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> inspectChronoQuads(
            Matrix4f item, double u, double now,
            int marks, boolean follow, boolean graze, boolean theft, int captured, boolean reduced) {
        if (u < 0.12 || u > 0.88) return java.util.List.of();
        var guardF = item.transformPosition(new Vector3f(ESCAPEMENT_LOCAL));
        var tipF = KehengRapierPose.tipPosition(item);
        if (!Float.isFinite(guardF.x) || !Float.isFinite(guardF.z) || guardF.z > -0.15f) {
            return java.util.List.of();
        }
        var guard = new net.minecraft.world.phys.Vec3(guardF.x, guardF.y, guardF.z);
        var tip = new net.minecraft.world.phys.Vec3(tipF.x, tipF.y, tipF.z);
        var out = new java.util.ArrayList<com.myriad.character.ability.AbilityVfxGeometry.Quad>(44);
        double step = escapementStep(u);

        // 1. Holographic escapement clock dial & stepped ticking needle clearly IN FRONT (+Z) of the brass gear guard (0.14..0.62).
        if (u >= 0.14 && u <= 0.62) {
            float env = (float) Math.sin(Math.PI * Math.clamp((u - 0.14) / 0.48, 0.0, 1.0));
            double dialR = 0.138 + 0.028 * env;
            addChronoQuad(out, guard.add(0, 0, 0.036), dialR, dialR, -step * (Math.PI / 8.0),
                    com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING, 0x42D9BD, 0.92f * env);
            if (!reduced) {
                addChronoQuad(out, guard.add(0, 0, 0.030), dialR * 1.18, dialR * 1.18, step * (Math.PI / 6.0),
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_ARC, 0xF1C76B, 0.78f * env);
            }

            // Crisp stepped ticking watch hand aligned to the 4 discrete escapement beats.
            double handAngle = Math.PI * 0.5 - step * (Math.PI * 0.5);
            var handEnd = guard.add(Math.cos(handAngle) * (dialR * 0.94),
                    Math.sin(handAngle) * (dialR * 0.94), 0.044);
            addChronoLine(out, guard.add(0, 0, 0.044), handEnd, 0.017 * env, 0xF1C76B, 0.96f * env);

            // Live Mark pips (0..3 luminous burnished-gold hour marks around the dial; subtle teal ticks at 0).
            int litMarks = Math.clamp(marks, 0, 3);
            int pipCount = litMarks > 0 ? litMarks : (reduced ? 2 : 4);
            for (int i = 0; i < pipCount; i++) {
                double a = Math.PI * 0.5 - i * (Math.PI * 2.0 / Math.max(3, pipCount));
                var pip = guard.add(Math.cos(a) * (dialR * 0.86), Math.sin(a) * (dialR * 0.86), 0.048);
                int tint = litMarks > 0 ? 0xF1C76B : 0x42D9BD;
                double sz = litMarks > 0 ? 0.052 : 0.028;
                addChronoQuad(out, pip, sz, sz, a,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_SPARK, tint, 0.96f * env);
            }

            // Live Time-Theft / Captured Echo counter-rotating violet vernier arc.
            if (theft || captured > 0) {
                addChronoQuad(out, guard.add(0, 0, 0.024), dialR * 1.44, dialR * 1.44, -now * 0.24,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_ARC, 0xA88AFF, 0.92f * env);
                addChronoQuad(out, guard.add(0, 0, 0.020), dialR * 1.52, dialR * 1.52, now * 0.16,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING, 0x8C7CA6, 0.68f * env);
            }
        }

        // 2. Chronometric filament pulse gliding from escapement guard up to the needle tip during salute (0.54..0.84).
        if (u >= 0.54 && u <= 0.84 && tip.z < -0.15) {
            double su = Math.clamp((u - 0.54) / 0.30, 0.0, 1.0);
            float env = (float) Math.sin(Math.PI * su);
            var head = guard.lerp(tip, Math.min(1.0, su * 1.35));
            var tail = guard.lerp(tip, Math.max(0.0, su * 1.35 - 0.45));
            addChronoLine(out, tail, head, 0.026 * env, (follow || graze) ? 0xF1C76B : 0x42D9BD, 0.90f * env);
            if (u >= 0.65 && u <= 0.83) {
                float tipEnv = (float) Math.sin(Math.PI * Math.clamp((u - 0.65) / 0.18, 0.0, 1.0));
                double starSz = (follow || graze) ? 0.095 : 0.072;
                addChronoQuad(out, tip, starSz, starSz, now * 0.35,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_SPARK,
                        (follow || graze) ? 0xF1C76B : 0xF2F6EA, 0.95f * tipEnv);
                if (!reduced) {
                    addChronoQuad(out, tip, starSz * 1.25, starSz * 1.25, -now * 0.22,
                            com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING,
                            theft ? 0x8C7CA6 : 0x42D9BD, 0.72f * tipEnv);
                    addChronoQuad(out, head, 0.085, 0.085, now * 0.15,
                            com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_MOTES, 0xF2F6EA, 0.64f * tipEnv);
                }
            }
        }
        return out;
    }

    private static void addChronoQuad(
            java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> out,
            net.minecraft.world.phys.Vec3 at, double hw, double hh, double rot, int material, int tint, float alpha) {
        if (alpha < 0.01f || at.z > -0.15) return;
        double c = Math.cos(rot), s = Math.sin(rot);
        var rx = new net.minecraft.world.phys.Vec3(c * hw, s * hw, 0);
        var ry = new net.minecraft.world.phys.Vec3(-s * hh, c * hh, 0);
        var a = at.subtract(rx).subtract(ry);
        var b = at.add(rx).subtract(ry);
        var p = at.add(rx).add(ry);
        var d = at.subtract(rx).add(ry);
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(a, b, p, d, tint, alpha, material, false, 0f, 1f, 0f, 1f));
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(d, p, b, a, tint, alpha, material, true, 0f, 1f, 0f, 1f));
    }

    private static void addChronoLine(
            java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> out,
            net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 to, double halfWidth, int tint, float alpha) {
        if (alpha < 0.01f || from.z > -0.15 || to.z > -0.15) return;
        var dir = to.subtract(from);
        if (dir.lengthSqr() < 1e-8) return;
        var side = new net.minecraft.world.phys.Vec3(-dir.y, dir.x, 0);
        if (side.lengthSqr() < 1e-8) side = new net.minecraft.world.phys.Vec3(1, 0, 0);
        side = side.normalize().scale(halfWidth);
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                from.subtract(side), to.subtract(side), to.add(side), from.add(side),
                tint, alpha, com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_STREAM, false, 0f, 1f, 0f, 1f));
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                from.add(side), to.add(side), to.subtract(side), from.subtract(side),
                tint, alpha, com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_STREAM, true, 0f, 1f, 0f, 1f));
    }
}
