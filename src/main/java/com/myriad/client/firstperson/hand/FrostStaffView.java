package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.hand.FrostStaffKinematics.SolvedFrame;
import com.myriad.client.firstperson.hand.FrostStaffPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Armless first-person viewmodel renderer and camera-impact feedback for Hanze (霜部·寒泽).
 * Replaces Hanze's legacy shared {@link StaffHandView} path while leaving Qingluo untouched.
 */
public final class FrostStaffView {
    private static final float MAX_CAMERA_ROLL_DEG = 0.52f;
    private static final float MAX_CAMERA_PITCH_DEG = 0.36f;

    private static LocalPlayer owner;
    private static ClientLevel world;
    private static int inspectStage;

    // Real-time decaying camera feedback (independent of hit-stop time warp).
    private static long lastImpactNanos;
    private static float camRollDeg;
    private static float camPitchDeg;
    private static float camStrength = parseCameraStrength();

    private FrostStaffView() {}

    private static float parseCameraStrength() {
        String prop = System.getProperty("myriad.hanzeCameraStrength");
        if (prop == null || prop.isBlank()) return 1.0f;
        try {
            return Math.clamp(Float.parseFloat(prop.trim()), 0f, 1f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    private static boolean available(Minecraft mc) {
        return mc != null && mc.player != null && mc.level != null
                && ClientDataHolder.modEnabled()
                && "hanze".equalsIgnoreCase(ClientDataHolder.characterId())
                && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.getCameraEntity() == mc.player
                && !RespawnSpectatorView.isActive()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.gui.screen() == null
                && !mc.player.isUsingItem()
                && mc.player.getMainHandItem().is(ModItems.SHUANGBING.get());
    }

    private static void attach(Minecraft mc) {
        if (owner != mc.player || world != mc.level) {
            reset();
            owner = mc.player;
            world = mc.level;
        }
    }

    public static void reset() {
        FrostStaffPoseTracker.resetAll();
        owner = null;
        world = null;
        inspectStage = 0;
        camRollDeg = 0f;
        camPitchDeg = 0f;
        lastImpactNanos = 0L;
    }

    public static void clearOwner(int entityId) {
        FrostStaffPoseTracker.clearOwner(entityId);
        if (owner != null && owner.getId() == entityId) {
            owner = null;
            world = null;
            inspectStage = 0;
        }
    }

    public static void interrupt() {
        var mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            var track = FrostStaffPoseTracker.peek(mc.player.getId());
            if (track != null) track.interrupt(mc.player.tickCount);
        }
        inspectStage = 0;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        FrostStaffPoseTracker.prune(mc);
        if (!available(mc)) {
            if (owner != null) {
                owner = null;
                world = null;
                inspectStage = 0;
            }
            return;
        }
        attach(mc);
        boolean stunned = ClientDataHolder.buffTicks("g1_stun") > 0;
        boolean breaking = mc.gameMode != null && mc.gameMode.isDestroying();
        if (stunned || breaking) {
            var track = FrostStaffPoseTracker.peek(mc.player.getId());
            if (track != null) track.interrupt(mc.player.tickCount);
        }
        if (mc.player.isSprinting()) {
            var track = FrostStaffPoseTracker.peek(mc.player.getId());
            if (track != null) track.cancelInspect();
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!available(mc) || mc.player.isSprinting()
                || (mc.gameMode != null && mc.gameMode.isDestroying())
                || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return;
        }
        attach(mc);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (FrostStaffPoseTracker.getOrCreate(mc.player.getId()).startInspect(now)) {
            inspectStage = 0;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    ModSounds.foley("ice"), SoundSource.PLAYERS, 0.30f, 1.06f, false);
        }
    }

    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        FrostStaffPoseTracker.receivePose(p, actor);
        var mc = Minecraft.getInstance();
        if (mc != null && mc.player == actor && p != null) {
            triggerCameraKick(p.move(), mc.player.getMainArm() == HumanoidArm.LEFT);
        }
    }

    public static void receiveCue(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || cue == null || mc.player.getId() != cue.owner()) return;
        if (!mc.player.getMainHandItem().is(ModItems.SHUANGBING.get())) return;
        FrostStaffPoseTracker.receiveCue(cue, mc.player);
    }

    private static void triggerCameraKick(Move move, boolean leftHand) {
        if (move == null || LobbyClient.reducedMotion() || camStrength <= 0f) return;
        float side = leftHand ? -1f : 1f;
        switch (move) {
            case CLEAVE -> addCameraImpulse(side * 0.24f, 0.16f);
            case FINAL -> addCameraImpulse(side * 0.34f, 0.34f);
            case PURSUE -> addCameraImpulse(-side * 0.28f, 0.18f);
            case IAI_SWEEP -> addCameraImpulse(side * 0.30f, 0.12f);
            case RECAST_LIFT -> addCameraImpulse(-side * 0.32f, -0.22f);
            case DOME -> addCameraImpulse(side * 0.36f, 0.24f);
            case MARK_TICK -> addCameraImpulse(side * 0.22f, 0.14f);
            default -> {}
        }
    }

    private static void addCameraImpulse(float rollDeg, float pitchDeg) {
        camRollDeg = Math.clamp(camRollDeg + rollDeg, -MAX_CAMERA_ROLL_DEG, MAX_CAMERA_ROLL_DEG);
        camPitchDeg = Math.clamp(camPitchDeg + pitchDeg, -MAX_CAMERA_PITCH_DEG, MAX_CAMERA_PITCH_DEG);
    }

    /** Real-time decaying subtle camera feedback applied in {@link com.myriad.mixin.client.RivetWorldRollMixin}. */
    public static void applyImpact(PoseStack stack) {
        if (stack == null) return;
        long nowNanos = System.nanoTime();
        if (lastImpactNanos != 0L) {
            double dtSec = Math.clamp((nowNanos - lastImpactNanos) * 1.0e-9, 0.0, 0.1);
            float decay = (float) Math.exp(-dtSec * 14.0);
            camRollDeg *= decay;
            camPitchDeg *= decay;
            if (Math.abs(camRollDeg) < 1e-4f) camRollDeg = 0f;
            if (Math.abs(camPitchDeg) < 1e-4f) camPitchDeg = 0f;
        }
        lastImpactNanos = nowNanos;
        if (LobbyClient.reducedMotion() || camStrength <= 0f) return;
        if (camRollDeg != 0f || camPitchDeg != 0f) {
            stack.mulPose(new Matrix4f()
                    .rotateZ((float) Math.toRadians(camRollDeg * camStrength))
                    .rotateX((float) Math.toRadians(camPitchDeg * camStrength)));
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !available(mc) || !mc.options.getCameraType().isFirstPerson()) return false;
        if (mc.gameMode != null && mc.gameMode.isDestroying()) return false;
        if (event.getHand() != InteractionHand.MAIN_HAND) return false;
        if (!event.getItemStack().is(ModItems.SHUANGBING.get())) return false;

        attach(mc);
        float partial = event.getPartialTick();
        Snapshot snap = FrostStaffPoseTracker.sampleActor(mc.player, partial);
        boolean leftHand = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();

        WeaponMicroMotion.apply(event, 0.56, snap.active());
        if (snap.active()) event.holdEquipped();

        SolvedFrame solved = FrostStaffKinematics.solve(snap, leftHand, event.getEquipProgress(), reduced);

        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(solved.staffMatrix());
            ClientItemRenderer.submit(mc.player, event.getItemStack(), ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }

        // Subtle lower-edge cast glow & frost ribbon accents clear of crosshair.
        if (snap.move() != null && !snap.aiming() && !snap.holding() && snap.actionAgeTicks() >= 0.0) {
            WeaponCastLight.submit(event, solved.staffMatrix(),
                    new Vector3f(0f, 0.16f, 0f), new Vector3f(0f, -1f, 0f),
                    snap.actionAgeTicks(), 2.8, 0.16, 0.022, solved.trailColor());
        }

        var vfx = buildFirstPersonQuads(solved, snap, mc.player, reduced);
        if (!vfx.isEmpty()) {
            AttackTrailRenderer.submit(event, vfx);
        }

        // Audio cues for inspect beats.
        double insp = snap.inspectProgress();
        if (insp < 0.0) {
            inspectStage = 0;
        } else if (mc.level != null) {
            if (insp >= 0.22 && inspectStage < 1) {
                inspectStage = 1;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        ModSounds.HANZE_PASSIVE_PROC.get(), SoundSource.PLAYERS, 0.18f, 1.32f, false);
            } else if (insp >= 0.76 && inspectStage < 2) {
                inspectStage = 2;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        SoundEvents.GLASS_HIT, SoundSource.PLAYERS, 0.16f, 1.55f, false);
            }
        }

        event.setCanceled(true);
        return true;
    }

    /** Builds purely cosmetic first-person frost ribbons (charge/combat crown glow + live-linked inspect bloom). */
    public static List<Quad> buildFirstPersonQuads(SolvedFrame solved, Snapshot snap, LocalPlayer player, boolean reduced) {
        var out = new ArrayList<Quad>(24);
        boolean wallActive = ClientDataHolder.buffTicks(IceBarriers.BUFF_WALL) > 0;
        boolean bastionActive = ClientDataHolder.buffTicks(IceBarriers.BUFF_BASTION) > 0;
        boolean uaActive = ClientDataHolder.buffTicks("g2_hanze_ua_recast") > 0;
        var pd = ClientDataHolder.get();
        boolean shielded = pd != null && pd.shield() > 0.5f;

        // 1. Live inspect crystalline frost halo + drifting snowflakes orbiting the tilted crystal crown.
        double insp = solved.inspectProgress();
        if (insp >= 0.16 && insp <= 0.74 && solved.crownCameraPos().z < -0.18) {
            double u = (insp - 0.16) / 0.58;
            float env = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            Vec3 center = solved.crownCameraPos();
            int petals = reduced ? 4 : (uaActive || bastionActive ? 8 : 6);
            double spin = snap.clockTicks() * (uaActive ? 0.26 : 0.20);
            double radius = (uaActive || bastionActive ? 0.155 : 0.135) + 0.035 * env;
            int coreColor = uaActive ? 0x9AA8FF : (wallActive || bastionActive ? 0xC8F6FF : 0x7FD8FF);
            for (int i = 0; i < petals; i++) {
                double a = spin + i * (Math.PI * 2.0 / petals);
                Vec3 pt = center.add(Math.cos(a) * radius, Math.sin(a * 2.0) * 0.022, Math.sin(a) * radius * 0.36);
                if (pt.z > -0.16) continue;
                float sz = (0.020f + 0.009f * env) * (i % 2 == 0 ? 1.0f : 0.78f);
                int col = i % 2 == 0 ? 0xE6FAFF : coreColor;
                out.add(new Quad(pt.add(-sz, 0, 0), pt.add(0, sz, 0), pt.add(sz, 0, 0), pt.add(0, -sz, 0),
                        col, 0.86f * env));
            }
            // Inner crystalline core diamond when shielded / wall / bastion / blizzard active.
            if (shielded || wallActive || bastionActive || uaActive) {
                float coreSz = 0.036f * env;
                out.add(new Quad(center.add(-coreSz, 0, 0.01), center.add(0, coreSz, 0.01),
                        center.add(coreSz, 0, 0.01), center.add(0, -coreSz, 0.01),
                        0xF0FDFF, 0.75f * env));
            }
            if (!reduced) {
                for (int i = 0; i < 4; i++) {
                    double drop = Math.max(0.0, u * 1.18 - i * 0.14);
                    if (drop <= 0.0 || drop >= 1.0) continue;
                    double dx = Math.sin(snap.clockTicks() * 0.17 + i * 2.1) * 0.055 + (i - 1.5) * 0.04;
                    Vec3 pt = center.add(dx, -drop * 0.24, (i % 2 == 0 ? 0.02 : -0.02));
                    if (pt.z > -0.16) continue;
                    float sz = (float) (0.013 * (1.0 - drop));
                    out.add(new Quad(pt.add(-sz, -sz, 0), pt.add(sz, -sz, 0), pt.add(sz, sz, 0), pt.add(-sz, sz, 0),
                            0xFFFFFF, (float) (0.76 * env * (1.0 - drop))));
                }
            }
        }

        // 2. Active skill / charge crown frost aura & dual-layer crystal ribbon (strictly off-crosshair).
        if (solved.trailIntensity() > 0.15f && solved.crownCameraPos().z < -0.22) {
            float w = solved.trailIntensity();
            Vec3 c = solved.crownCameraPos();
            Vec3 shaftDir = solved.tipCameraPos().subtract(solved.gripCameraPos());
            if (shaftDir.lengthSqr() > 1e-6) {
                Vec3 dir = shaftDir.normalize();
                Vec3 right = dir.cross(new Vec3(0, 0, -1));
                if (right.lengthSqr() < 1e-5) right = new Vec3(1, 0, 0);
                else right = right.normalize();

                // Layer 1: crisp crystalline core edge along upper crown.
                Vec3 p0 = c.subtract(dir.scale(0.14));
                Vec3 p1 = c.add(dir.scale(0.18));
                Vec3 hw1 = right.scale(0.016 * w);
                out.add(new Quad(p0.subtract(hw1), p0.add(hw1), p1.add(hw1), p1.subtract(hw1),
                        0xEEFCFF, 0.72f * w));

                // Layer 2: outer frosted aurora shimmer halo.
                if (!reduced) {
                    Vec3 hw2 = right.scale(0.036 * w);
                    out.add(new Quad(p0.subtract(hw2), p0.add(hw2), p1.add(hw2), p1.subtract(hw2),
                            solved.trailColor(), 0.38f * w));
                }

                // Charge compression ring for E-A Absolute Zero windup.
                if (snap.holding()) {
                    double r = 0.14 * (1.0 - 0.55 * snap.chargeProgress());
                    int segs = reduced ? 4 : 6;
                    double spin = snap.clockTicks() * 0.34;
                    for (int i = 0; i < segs; i++) {
                        double a = spin + i * (Math.PI * 2.0 / segs);
                        Vec3 pt = c.add(Math.cos(a) * r, Math.sin(a) * r * 0.72, 0.01);
                        if (pt.z > -0.18) continue;
                        float sz = 0.015f + 0.010f * (float) snap.chargeProgress();
                        out.add(new Quad(pt.add(-sz, 0, 0), pt.add(0, sz, 0), pt.add(sz, 0, 0), pt.add(0, -sz, 0),
                                0xB8F0FF, 0.80f));
                    }
                }
            }
        }
        return out;
    }

    /** Test-only helper exposing deterministic camera strength check without side effects. */
    public static float maxCameraRollDeg() {
        return MAX_CAMERA_ROLL_DEG;
    }
}
