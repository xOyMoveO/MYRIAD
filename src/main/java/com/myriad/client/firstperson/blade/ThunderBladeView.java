package com.myriad.client.firstperson.blade;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.tianxing.ThunderFlipbook;
import com.myriad.character.skills.tianxing.ThunderLayers;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailMesh;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.blade.ThunderBladeKinematics.CameraFeedback;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Snapshot;
import com.myriad.client.firstperson.ranged.ThunderSkillHandRenderer;
import com.myriad.client.firstperson.ranged.ThunderSkillHandVfx;
import com.myriad.client.firstperson.ranged.ThunderSwordRig;
import com.myriad.client.input.MeleeAttackBuffer;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_BOLT;
import static com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_CORONA;
import static com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_SEAL;
import static com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_SLASH;
import static com.myriad.character.skills.tianxing.ThunderLayers.CYAN;
import static com.myriad.character.skills.tianxing.ThunderLayers.ICE;
import static com.myriad.character.skills.tianxing.ThunderLayers.UP;
import static com.myriad.character.skills.tianxing.ThunderLayers.X;
import static com.myriad.character.skills.tianxing.ThunderLayers.Z;

/**
 * ADR 0009 armless first-person Thunder Sword view for Tianxing (雷部·天刑, {@code leitingjian}).
 *
 * <p>Permanently calls {@link HandRenderContext#holdEquipped()} to prevent vanilla melee cooldown
 * resets from dropping the sword below the screen after attacks, driving a one-shot draw lift
 * strictly on genuine slot/arm/world switches.
 */
public final class ThunderBladeView {
    private static final float DEG = (float) (Math.PI / 180.0);
    private static final double DRAW_LIFT_TICKS = 4.2;
    private static final AttackTrailMesh.Style TRAIL_STYLE = new AttackTrailMesh.Style(
            THUNDER_PIXEL_SEAL, THUNDER_PIXEL_BOLT, 0x58CAFF, 0xCCF8FF, 0.86f, 0.020);
    private static final AttackTrailMesh.Style JUDGMENT_TRAIL_STYLE = new AttackTrailMesh.Style(
            THUNDER_PIXEL_SLASH, THUNDER_PIXEL_BOLT, 0x3DB8FF, 0xF0FDFF, 0.94f, 0.028);

    private static Object owner;
    private static Object world;
    private static int equippedSlot = -1;
    private static HumanoidArm equippedArm;
    private static double drawLiftStart = Double.NEGATIVE_INFINITY;

    private static float lastYaw, lastPitch, yawLag, pitchLag, oldYawLag, oldPitchLag;
    private static double lastVertical, bounce, oldBounce, bounceVelocity;
    private static boolean inspectPulsePlayed, inspectPopPlayed;

    private static final List<AttackTrailMesh.Slice> TRAIL_HISTORY = new ArrayList<>();
    private static Action trailAction = Action.NONE;
    private static double lastTrailTick = Double.NEGATIVE_INFINITY;

    private ThunderBladeView() {}

    private static float cameraStrength() {
        String raw = System.getProperty("myriad.tianxingCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) ? Math.clamp(v, 0f, 1f) : 1.0f;
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    private static boolean enabled(Minecraft mc) {
        return mc != null && mc.player != null && mc.level != null
                && ThunderSwordRig.allowed(
                ClientDataHolder.modEnabled(),
                ClientDataHolder.characterId(),
                mc.player.isAlive() && !mc.player.isSpectator()
                        && !RespawnSpectatorView.isActive()
                        && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                        && mc.getCameraEntity() == mc.player
                        && mc.options.getCameraType().isFirstPerson(),
                mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get()));
    }

    private static boolean busy(Minecraft mc) {
        return mc.gui.screen() != null
                || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying())
                || ClientDataHolder.placementType() != 0
                || ClientDataHolder.isChanneling()
                || ClientDataHolder.buffTicks("g1_stun") > 0;
    }

    public static void reset() {
        ThunderBladePoseTracker.resetAll();
        owner = null;
        world = null;
        equippedSlot = -1;
        equippedArm = null;
        drawLiftStart = Double.NEGATIVE_INFINITY;
        inspectPulsePlayed = inspectPopPlayed = false;
        TRAIL_HISTORY.clear();
        trailAction = Action.NONE;
        lastTrailTick = Double.NEGATIVE_INFINITY;
    }

    public static void clearOwner(int entityId) {
        ThunderBladePoseTracker.clearOwner(entityId);
        var mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && mc.player.getId() == entityId) {
            TRAIL_HISTORY.clear();
            trailAction = Action.NONE;
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) return;
        if (!ClientDataHolder.modEnabled() || !"tianxing".equals(ClientDataHolder.characterId())) return;
        if (!mc.player.isAlive() || mc.player.isSpectator() || RespawnSpectatorView.isActive()) return;
        if (!mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get())) return;
        if (busy(mc) || mc.player.isSprinting()) return;
        checkOwner(mc);
        double now = frameTime(mc);
        if (ThunderBladePoseTracker.track(mc.player.getId()).startInspect(now)) {
            inspectPulsePlayed = false;
            inspectPopPlayed = false;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    ModSounds.foley("thunder"), SoundSource.PLAYERS, 0.28f, 1.12f, false);
        }
    }

    public static void receiveSkillCue(ThunderSkillViewPayload cue) {
        HeroGarbMotion.receiveTianxingCue(cue);
        var mc = Minecraft.getInstance();
        if (cue == null || !cue.valid() || mc == null || mc.player == null || mc.level == null) return;
        if (!ClientDataHolder.modEnabled() || !"tianxing".equals(ClientDataHolder.characterId())) return;
        if (!mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get())) return;
        checkOwner(mc);
        double elapsed = Math.max(0.0, mc.level.getGameTime() - cue.started());
        ThunderBladePoseTracker.track(mc.player.getId()).acceptSkillCue(cue, frameTime(mc), elapsed);
    }

    public static void receivePose(WeaponPosePayload payload, LivingEntity actor) {
        var mc = Minecraft.getInstance();
        if (payload == null || actor == null || mc == null || mc.level == null) return;
        // Local player already receives lower-latency ThunderSkillViewPayload and onAttack cues;
        // accept WeaponPosePayload for observers/remote players, and for local basic poses if idle.
        boolean local = mc.player != null && actor.getId() == mc.player.getId();
        if (local) return;
        double elapsed = Math.max(0.0, mc.level.getGameTime() - payload.started());
        double now = actor.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        ThunderBladePoseTracker.track(actor.getId()).acceptWeaponPose(payload, now, elapsed);
    }

    public static void receiveBasicContact(int ownerId, long serverTick) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.player.getId() != ownerId) return;
        if (!ClientDataHolder.modEnabled() || !"tianxing".equals(ClientDataHolder.characterId())) return;
        if (!mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get())) return;
        ThunderBladePoseTracker.track(ownerId).acceptBasicContact(serverTick, frameTime(mc));
    }

    /** Synthetic/test helper for triggering a local basic combo swing without bypassing gameplay rules. */
    public static void attack(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null) return;
        if (!ClientDataHolder.modEnabled() || !"tianxing".equals(ClientDataHolder.characterId())) return;
        if (!mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get())) return;
        checkOwner(mc);
        ThunderBladePoseTracker.track(mc.player.getId())
                .triggerBasic(frameTime(mc), mc.player.getCurrentItemAttackStrengthDelay());
    }

    /** Observe an unconsumed, recovered vanilla attack; never cancel or send an attack request. */
    public static void onAttack(AttackInput event) {
        var mc = Minecraft.getInstance();
        if (event == null || !event.isAttack() || event.isCanceled() || !event.shouldSwingHand()) return;
        if (mc == null || mc.player == null || mc.level == null) return;
        if (!ClientDataHolder.modEnabled() || !"tianxing".equals(ClientDataHolder.characterId())) return;
        if (!mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get())) return;
        if (busy(mc) || mc.player.getAttackStrengthScale(0.5f) < 1f) return;
        if (!event.isMeleeAssist() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) return;
        checkOwner(mc);
        ThunderBladePoseTracker.track(mc.player.getId())
                .triggerBasic(frameTime(mc), mc.player.getCurrentItemAttackStrengthDelay());
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            reset();
            return;
        }
        observeEquipment(mc);
        if (!"tianxing".equals(ClientDataHolder.characterId())
                || !mc.player.getMainHandItem().is(ModItems.LEITINGJIAN.get())
                || !mc.player.isAlive() || mc.player.isSpectator()
                || RespawnSpectatorView.isActive()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            ThunderBladePoseTracker.clearOwner(mc.player.getId());
            TRAIL_HISTORY.clear();
            trailAction = Action.NONE;
            return;
        }
        checkOwner(mc);
        updateInertia(mc);
        double now = mc.player.tickCount;
        var track = ThunderBladePoseTracker.track(mc.player.getId());
        if (mc.gui.screen() != null || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying())
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.clearAction(now);
            return;
        }
        boolean aimingNineThunder = ClientDataHolder.placementType() == 106;
        track.setAiming(aimingNineThunder, now);
        if (mc.player.isSprinting()) {
            track.cancelInspect(now);
        }
    }

    /** World camera impact feedback hooked from {@link com.myriad.mixin.client.RivetWorldRollMixin}. */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (stack == null || !enabled(mc)) return;
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Snapshot snap = ThunderBladePoseTracker.sample(mc.player, partial);
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        CameraFeedback fb = ThunderBladeKinematics.cameraFeedback(
                snap, left, cameraStrength(), LobbyClient.reducedMotion());
        if (fb.pitchDeg() == 0f && fb.yawDeg() == 0f && fb.rollDeg() == 0f) return;
        stack.mulPose(new Matrix4f().rotationXYZ(
                fb.pitchDeg() * DEG,
                fb.yawDeg() * DEG,
                fb.rollDeg() * DEG));
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        observeEquipment(mc);
        if (!enabled(mc)) {
            if (mc != null && mc.player != null) {
                ThunderBladePoseTracker.clearOwner(mc.player.getId());
            }
            return false;
        }
        if (event.isCanceled()) return false;
        if (event.getHand() != InteractionHand.MAIN_HAND) return false;
        if (!event.getItemStack().is(ModItems.LEITINGJIAN.get())) return false;
        if (mc.gui.screen() != null || mc.player.isUsingItem()
                || (mc.gameMode != null && mc.gameMode.isDestroying())) {
            return false;
        }

        // Permanently hold vanilla equipHeight at 1.0 so VanillaMeleeAttack attack-strength resets
        // can never drop the sword below the bottom of the screen after basic hits.
        event.holdEquipped();
        checkOwner(mc);

        float partial = event.getPartialTick();
        double now = mc.player.tickCount + partial;
        Snapshot snap = ThunderBladePoseTracker.sample(mc.player, partial);
        boolean reduced = LobbyClient.reducedMotion();
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;

        if (snap.active() || snap.inspecting()) {
            drawLiftStart = Double.NEGATIVE_INFINITY;
        }
        float drawDrop = 0f;
        if (Double.isFinite(drawLiftStart) && now >= drawLiftStart && now < drawLiftStart + DRAW_LIFT_TICKS) {
            double u = (now - drawLiftStart) / DRAW_LIFT_TICKS;
            drawDrop = (float) Math.pow(1.0 - u, 2.0);
        }

        // Staged inspect audio cues
        double inspectProg = !snap.active() ? snap.inspectProgress() : -1.0;
        if (inspectProg < 0.0) {
            inspectPulsePlayed = false;
            inspectPopPlayed = false;
        } else if (mc.level != null) {
            if (inspectProg >= 0.30 && !inspectPulsePlayed) {
                inspectPulsePlayed = true;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        ModSounds.TIANXING_CHARGE.get(), SoundSource.PLAYERS, 0.20f, 1.32f, false);
            }
            if (inspectProg >= 0.68 && !inspectPopPlayed) {
                inspectPopPlayed = true;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        ModSounds.TIANXING_PULSE.get(), SoundSource.PLAYERS, 0.24f, 1.26f, false);
            }
        }

        Matrix4f sword = ThunderBladeKinematics.sampleMatrix(snap, left, drawDrop, reduced);
        double effectTime = reduced ? 0.0 : snap.unscaledTicks();

        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            var camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
            stack.setIdentity();
            stack.mulPose(new Matrix4f(camera.viewRotationMatrix).invert());
            if (!reduced) {
                addMicroMotion(stack, mc, snap, partial, left);
            }

            stack.pushPose();
            try {
                stack.mulPose(sword);
                ClientItemRenderer.submit(mc.player, event.getItemStack(), ItemDisplayContext.NONE,
                        stack, event.getSubmitNodeCollector(), event.getPackedLight());

                // Passive quillon charge & PB resonance spine inlay
                ThunderSkillHandRenderer.inlay(event, stack,
                        ThunderSkillHandVfx.passive(snap.paStacks(), snap.pbReady(), effectTime, reduced));

                // Mechanism-linked inspect inlay + spiral climb + orbiting wedge resonance crystals
                if (inspectProg >= 0.0) {
                    ThunderSkillHandRenderer.inlay(event, stack,
                            ThunderSkillHandVfx.inspectInlay(inspectProg, effectTime, reduced));
                    ThunderSkillHandRenderer.submit(event, stack,
                            buildInspectVfx(snap, inspectProg, effectTime, reduced));
                }

                // Active skill / PB resonance blade-local lightning coil
                var bladeVfx = buildBladeVfx(snap, effectTime, reduced);
                if (!bladeVfx.isEmpty()) {
                    ThunderSkillHandRenderer.submit(event, stack, bladeVfx);
                }
            } finally {
                stack.popPose();
            }

            // Camera-space tip corona & swept blade-edge lightning trail
            if (!reduced) {
                var tipVfx = buildCameraVfx(snap, sword, effectTime);
                if (!tipVfx.isEmpty()) {
                    ThunderSkillHandRenderer.submit(event, stack, tipVfx);
                }
                var trail = updateAndBuildTrail(snap, sword, now);
                if (!trail.isEmpty()) {
                    AttackTrailRenderer.submit(event, trail);
                }
            } else {
                TRAIL_HISTORY.clear();
            }
        } finally {
            stack.popPose();
        }

        event.setCanceled(true);
        return true;
    }

    private static List<Quad> buildBladeVfx(Snapshot snap, double tick, boolean reduced) {
        if (reduced) return List.of();
        Action a = snap.action();
        double p = snap.actionProgress();
        if (a == Action.EB_READY || a == Action.RB_READY) {
            double top = 0.34 + 1.04 * Math.clamp(p * 1.15, 0.0, 1.0);
            return ThunderSkillHandVfx.winding(tick * (a == Action.RB_READY ? 1.55 : 1.25), top, 0.56 + 0.40 * p);
        }
        if (a == Action.EB_FIRE || a == Action.RB_FIRE || a == Action.EA_GUARD) {
            return ThunderSkillHandVfx.winding(tick * 1.5, 1.38, 0.90 * (1.0 - p * 0.72));
        }
        if (a == Action.W_READY || a == Action.RA_AIM || a == Action.RA_FIRE) {
            return ThunderSkillHandVfx.winding(tick * 1.3, 1.32, 0.48 + 0.35 * Math.sin(Math.PI * Math.min(1.0, p)));
        }
        if (snap.pbReady()) {
            return ThunderSkillHandVfx.winding(tick, 1.36, 0.76);
        }
        return List.of();
    }

    /** Mechanism-linked inspect VFX: scales intensity & orbiting crystals with PA/PB/Wedge state. */
    private static List<Quad> buildInspectVfx(Snapshot snap, double progress, double tick, boolean reduced) {
        var out = new ArrayList<Quad>(ThunderSkillHandVfx.inspectVfx(progress, tick, reduced));
        if (reduced || progress < 0.20 || progress > 0.86) return out;
        int echoes = Math.max(1, snap.wedgeCount() + (snap.pbReady() ? 1 : 0));
        double env = Math.sin(Math.PI * Math.clamp((progress - 0.20) / 0.66, 0.0, 1.0));
        var layers = new ThunderLayers(out, tick * 1.4, 1, 48);
        for (int i = 0; i < echoes; i++) {
            double ang = tick * 0.16 + i * (Math.PI * 2.0 / echoes);
            double radius = 0.19 + 0.05 * i;
            double y = 0.52 + 0.28 * i + 0.08 * Math.sin(tick * 0.22 + i);
            Vec3 c = new Vec3(Math.cos(ang) * radius, y, Math.sin(ang) * radius);
            double sz = (0.068 + 0.020 * snap.paStacks()) * env;
            int color = snap.pbReady() ? ICE : CYAN;
            layers.sheet(c, X.scale(sz), UP.scale(sz * 1.25), THUNDER_PIXEL_CORONA, color, 0.92 * env, i);
            layers.sheet(c, Z.scale(sz), UP.scale(sz * 1.25), THUNDER_PIXEL_CORONA, ICE, 0.80 * env, i + 2);
        }
        return out;
    }

    private static List<Quad> buildCameraVfx(Snapshot snap, Matrix4f sword, double tick) {
        Action a = snap.action();
        if (a == Action.NONE || snap.isBasic()) return List.of();
        double p = snap.actionProgress();
        var tipF = ThunderBladeKinematics.bladeTip(sword);
        Vec3 tip = new Vec3(tipF.x, tipF.y, tipF.z);
        var out = new ArrayList<Quad>(16);
        var layers = new ThunderLayers(out, tick, 1, 32);

        if (a == Action.W_READY || a == Action.EB_READY || a == Action.RA_AIM || a == Action.RB_READY) {
            double power = 0.45 + 0.55 * p;
            double sz = (a == Action.RB_READY ? 0.16 : 0.12) * power;
            layers.sheet(tip, X.scale(sz), UP.scale(sz), THUNDER_PIXEL_CORONA, ICE, power, 0);
            layers.sheet(tip, X.scale(sz * 1.45), UP.scale(sz * 1.45), THUNDER_PIXEL_SLASH, CYAN, power * 0.72, 1);
            return out;
        }
        if (a == Action.W_FIRE || a == Action.RA_FIRE || a == Action.EA_GUARD || a == Action.Q_BLINK) {
            double power = Math.max(0.0, 1.0 - p);
            if (power < 0.06) return List.of();
            double sz = (a == Action.RA_FIRE ? 0.18 : 0.14) * power;
            layers.sheet(tip, X.scale(sz), UP.scale(sz), THUNDER_PIXEL_CORONA, ICE, power, 0);
            return out;
        }
        return List.of();
    }

    private static List<Quad> updateAndBuildTrail(Snapshot snap, Matrix4f sword, double now) {
        Action a = snap.action();
        if (a != trailAction) {
            if (trailAction == Action.NONE || a != Action.NONE) {
                TRAIL_HISTORY.clear();
            }
            trailAction = a;
            lastTrailTick = Double.NEGATIVE_INFINITY;
        }
        if (ThunderBladeKinematics.trailWindow(a, snap.actionProgress())) {
            if (!Double.isFinite(lastTrailTick) || now - lastTrailTick >= 0.12) {
                TRAIL_HISTORY.add(AttackTrailMesh.slice(
                        sword, new Vector3f(0f, 0.36f, 0f), new Vector3f(0f, ThunderBladeKinematics.TIP_Y, 0f), now));
                lastTrailTick = now;
                while (TRAIL_HISTORY.size() > 20) TRAIL_HISTORY.removeFirst();
            }
        }
        TRAIL_HISTORY.removeIf(s -> now - s.tick() > AttackTrailMesh.LIFE || s.tick() > now + 1.0);
        if (TRAIL_HISTORY.size() < 2) return List.of();

        var cellA = ThunderFlipbook.loop(0, now, 0, true);
        var cellB = ThunderFlipbook.loop(0, now, 3, false);
        var arcs = new ArrayList<AttackTrailMesh.Slice>(TRAIL_HISTORY.size());
        for (int i = 0; i < TRAIL_HISTORY.size(); i++) {
            var s = TRAIL_HISTORY.get(i);
            double inset = (a == Action.RB_FIRE || a == Action.EB_FIRE)
                    ? (i % 2 == 0 ? 0.28 : 0.48)
                    : (i % 3 == 0 ? 0.42 : (i % 3 == 1 ? 0.72 : 0.58));
            arcs.add(new AttackTrailMesh.Slice(s.inner().lerp(s.outer(), inset), s.outer(), s.tick()));
        }
        var style = (a == Action.RB_FIRE || a == Action.EB_FIRE) ? JUDGMENT_TRAIL_STYLE : TRAIL_STYLE;
        return AttackTrailMesh.build(arcs, now, style,
                new AttackTrailMesh.Cell(cellA.u0(), cellA.u1(), cellA.v0(), cellA.v1()),
                new AttackTrailMesh.Cell(cellB.u0(), cellB.u1(), cellB.v0(), cellB.v1()));
    }

    private static void observeEquipment(Minecraft mc) {
        if (mc == null) return;
        var player = mc.player;
        boolean held = player != null && player.getMainHandItem().is(ModItems.LEITINGJIAN.get());
        int slot = held ? player.getInventory().getSelectedSlot() : -1;
        var arm = held ? player.getMainArm() : null;
        if (owner != player || world != mc.level || equippedSlot != slot || equippedArm != arm) {
            equippedSlot = slot;
            equippedArm = arm;
            if (held) {
                drawLiftStart = frameTime(mc);
            } else {
                drawLiftStart = Double.NEGATIVE_INFINITY;
            }
        }
    }

    private static void checkOwner(Minecraft mc) {
        if (owner == mc.player && world == mc.level) return;
        owner = mc.player;
        world = mc.level;
        TRAIL_HISTORY.clear();
        trailAction = Action.NONE;
        lastYaw = mc.player.getYRot();
        lastPitch = mc.player.getXRot();
        oldYawLag = yawLag = oldPitchLag = pitchLag = 0f;
        oldBounce = bounce = bounceVelocity = lastVertical = 0.0;
    }

    private static void updateInertia(Minecraft mc) {
        var player = mc.player;
        oldYawLag = yawLag;
        oldPitchLag = pitchLag;
        float turn = Mth.wrapDegrees(player.getYRot() - lastYaw);
        float tilt = player.getXRot() - lastPitch;
        yawLag = 0.58f * yawLag + 0.42f * Math.clamp(turn, -16f, 16f);
        pitchLag = 0.58f * pitchLag + 0.42f * Math.clamp(tilt, -14f, 14f);
        lastYaw = player.getYRot();
        lastPitch = player.getXRot();

        double vertical = player.getDeltaMovement().y;
        oldBounce = bounce;
        if (player.onGround() && lastVertical < -0.11) {
            bounceVelocity -= Math.min(0.045, -lastVertical * 0.10);
        }
        double frequency = 0.72, damping = 0.48;
        double c = Math.cos(frequency), s = Math.sin(frequency), decay = Math.exp(-damping);
        double derivative = (bounceVelocity + damping * bounce) / frequency;
        double next = decay * (bounce * c + derivative * s);
        bounceVelocity = decay * frequency * (derivative * c - bounce * s) - damping * next;
        bounce = next;
        lastVertical = vertical;
    }

    private static void addMicroMotion(PoseStack stack, Minecraft mc, Snapshot snap, float partial, boolean left) {
        double weight = ThunderBladeKinematics.microWeight(snap);
        double side = left ? -1.0 : 1.0;
        var walk = mc.player.walkAnimation;
        double step = walk.position(partial) * 0.78;
        double walkWeight = mc.options.bobView().get() ? Math.min(1.0, walk.speed(partial)) : 0.0;
        double yaw = Mth.lerp(partial, oldYawLag, yawLag);
        double pitch = Mth.lerp(partial, oldPitchLag, pitchLag);
        double breath = Math.sin(snap.unscaledTicks() * 0.087);
        double dx = side * 0.024 * walkWeight * Math.sin(step);
        double dy = 0.007 * breath + 0.020 * walkWeight * Math.sin(2.0 * step) + Mth.lerp(partial, oldBounce, bounce);
        float prep = MeleeAttackBuffer.preparation(mc, partial);
        stack.translate(dx * weight, dy * weight + 0.024 * prep, 0.006 * breath * weight + 0.022 * prep);
        stack.mulPose(new Matrix4f().rotationXYZ(
                (float) (DEG * (0.50 * breath - 0.26 * pitch) * weight),
                (float) (DEG * 0.36 * yaw * weight),
                (float) (side * DEG * (0.86 * walkWeight * Math.sin(step) + 3.6 * prep) * weight)));
    }

    private static double frameTime(Minecraft mc) {
        if (mc == null || mc.player == null) return 0.0;
        return mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }
}
