package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.hand.SpiritBellKinematics.CameraFeedback;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Action;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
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
 * ADR 0009 armless first-person renderer for Yunsheng (灵契·云笙) holding {@code yunsheng_bell}.
 *
 * <p>Synthesizes a single read-only {@link Snapshot} per frame shared by the weapon transform,
 * living celadon-gold chime glow, covenant-linked inspect bloom, and real-time decaying world
 * camera feedback (capped {@code <= 0.44 deg}, tunable via {@code -Dmyriad.yunshengCameraStrength=0..1}).
 */
public final class SpiritBellView {
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static int inspectSoundStage;
    private static int chorusChimeBeat;

    // Real-time decaying camera feedback (independent of hit-stop time warp).
    private static float camPitch, camYaw, camRoll;
    private static long lastCamNanos;

    private SpiritBellView() {}

    public static boolean isYunshengActor(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || !mc.player.isAlive() || mc.player.isSpectator()
                || RespawnSpectatorView.isActive()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            return false;
        }
        return "yunsheng".equalsIgnoreCase(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.YUNSHENG_BELL.get());
    }

    public static boolean isYunshengLocal(Minecraft mc) {
        return isYunshengActor(mc)
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson()
                && mc.gui.screen() == null
                && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    private static void attach(Minecraft mc) {
        if (owner == mc.player && world == mc.level) return;
        if (owner != null && (world != mc.level || owner != mc.player)) {
            SpiritBellPoseTracker.clearOwner(owner.getId());
        }
        owner = mc.player;
        world = mc.level;
        inspectSoundStage = 0;
        chorusChimeBeat = 0;
        camPitch = camYaw = camRoll = 0f;
        lastCamNanos = 0L;
    }

    public static void reset() {
        SpiritBellPoseTracker.reset();
        owner = null;
        world = null;
        inspectSoundStage = 0;
        chorusChimeBeat = 0;
        camPitch = camYaw = camRoll = 0f;
        lastCamNanos = 0L;
    }

    public static void clearOwner(int entityId) {
        SpiritBellPoseTracker.clearOwner(entityId);
        if (owner != null && owner.getId() == entityId) {
            owner = null;
            world = null;
            inspectSoundStage = 0;
            chorusChimeBeat = 0;
            camPitch = camYaw = camRoll = 0f;
        }
    }

    public static void cancelSkill(AbilityVfxPayload p) {
        if (owner != null && p.owner() == owner.getId()) {
            SpiritBellPoseTracker.cancelSkill(owner.getId(), p.variant(), owner.tickCount);
        }
    }

    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        SpiritBellPoseTracker.receivePose(p, actor);
    }

    public static void receiveLegacyCue(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || cue.owner() != mc.player.getId()) return;
        if (!mc.player.getMainHandItem().is(ModItems.YUNSHENG_BELL.get())) return;
        SpiritBellPoseTracker.receiveLegacyCue(cue, mc.player);
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isYunshengActor(mc)) {
            if (owner != null) {
                clearOwner(owner.getId());
            }
            return;
        }
        attach(mc);
        SpiritBellPoseTracker.syncLocal(owner);
        var track = SpiritBellPoseTracker.getOrCreate(owner.getId());
        if (owner.isSprinting()) {
            track.cancelInspect(owner.tickCount);
        }
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.clear();
            camPitch = camYaw = camRoll = 0f;
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isYunshengLocal(mc) || mc.player.isSprinting() || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType() != 0 || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return;
        }
        attach(mc);
        SpiritBellPoseTracker.syncLocal(owner);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = SpiritBellPoseTracker.getOrCreate(owner.getId());
        if (track.startInspect(now) && mc.level != null) {
            inspectSoundStage = 0;
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.30f, 1.36f, false);
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!isYunshengLocal(mc) || event.isCanceled()) return false;
        if (event.getHand() != InteractionHand.MAIN_HAND
                || !event.getItemStack().is(ModItems.YUNSHENG_BELL.get())) {
            return false;
        }
        attach(mc);
        SpiritBellPoseTracker.syncLocal(owner);

        double now = owner.tickCount + event.getPartialTick();
        boolean stunned = ClientDataHolder.buffTicks("g1_stun") > 0;
        var track = SpiritBellPoseTracker.getOrCreate(owner.getId());
        Snapshot snap = track.sample(now, owner.isSprinting(), stunned);
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();

        // Micro-motion respects vanilla bobbing & attenuates smoothly to 0.19 during active moves.
        WeaponMicroMotion.apply(event, 0.72 * snap.microWeight(), snap.active());
        if (snap.active()) {
            event.holdEquipped();
        }

        SpiritBellKinematics.Pose pose = SpiritBellKinematics.samplePose(snap, now, reduced);
        Matrix4f item = SpiritBellKinematics.modelMatrix(pose, left, event.getEquipProgress(), snap.active());

        PoseStack stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(item);
            ClientItemRenderer.submit(owner, event.getItemStack(), ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }

        // Update world camera feedback target (real-time exponential decay).
        updateCameraFeedback(SpiritBellKinematics.cameraFeedback(snap, left, reduced));

        // 1. Living celadon-gold chime glow & casting shimmer around rim/clapper.
        submitLivingChimeVfx(event, item, snap, now, reduced);

        // 2. Inspect audio & covenant-linked bloom (「听铃 · 唤鹤」).
        if (snap.inspectProgress() >= 0.0) {
            double prog = snap.inspectProgress();
            int stage = prog >= 0.56 ? 3 : (prog >= 0.38 ? 2 : (prog >= 0.20 ? 1 : 0));
            if (stage > inspectSoundStage && mc.level != null) {
                inspectSoundStage = stage;
                boolean resonant = stage >= 2 && (snap.covenantState() == CovenantLink.STATE_LINKED
                        || snap.beaconActive() || snap.tempBellActive());
                mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                        resonant ? SoundEvents.AMETHYST_BLOCK_RESONATE : SoundEvents.AMETHYST_BLOCK_CHIME,
                        SoundSource.PLAYERS, stage == 3 ? 0.24f : 0.28f,
                        stage == 3 ? 1.56f : (stage == 2 ? 1.46f : 1.62f), false);
            }
            AttackTrailRenderer.submit(event,
                    WarSpiritHandRig.spiritInspectBloom(item, prog, now, reduced));
            if (snap.covenantState() == CovenantLink.STATE_LINKED || snap.beaconActive() || snap.tempBellActive()) {
                AttackTrailRenderer.submit(event, covenantInspectHarmonic(item, prog, now, reduced));
            }
        } else {
            inspectSoundStage = 0;
        }

        // 3. Rhythmic chime ping during R-A chorus windup.
        if (snap.action() == Action.RA_CHORUS) {
            int beat = (int) Math.floor(snap.actionProgress() * 4.0);
            if (beat > chorusChimeBeat && mc.level != null) {
                chorusChimeBeat = beat;
                mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                        SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS,
                        0.22f + beat * 0.04f, 1.18f + beat * 0.14f, false);
            }
        } else {
            chorusChimeBeat = 0;
        }

        event.setCanceled(true);
        return true;
    }

    private static void submitLivingChimeVfx(HandRenderContext event, Matrix4f item,
                                             Snapshot snap, double now, boolean reduced) {
        // Short bright release ray at the crystal clapper on cast/basic release.
        if (snap.action() != Action.NONE && !snap.action().sustained && snap.actionAge() < 4.0) {
            int color = switch (snap.action()) {
                case RA_BURST, RB_CAST, RB_RECAST -> 0xFBE1A7;
                case Q_ALLY, EB_LAND -> 0x9EF5DF;
                default -> 0xD6FBF2;
            };
            double len = (snap.action() == Action.RA_BURST || snap.action() == Action.RB_CAST) ? 0.095 : 0.068;
            WeaponCastLight.submit(event, item, SpiritBellKinematics.CLAPPER_LOCAL,
                    new Vector3f(0f, -1f, 0f), snap.actionAge(), 3.6, len, 0.046, color);
        }

        // Expanding rim chime ring on active casts, chorus windup, or dual resonance.
        float energy = 0f;
        int ringColor = 0x8CEFD9;
        if (snap.action() == Action.RA_CHORUS) {
            energy = (float) (0.35 + 0.65 * snap.actionProgress());
            ringColor = 0xFBE1A7;
        } else if (snap.action() == Action.RA_BURST || snap.action() == Action.RB_CAST || snap.action() == Action.RB_RECAST) {
            energy = (float) SpiritBellKinematics.pulse(snap.actionProgress(), 0.14, 0.52);
            ringColor = 0xFBE1A7;
        } else if (snap.action() != Action.NONE && !snap.action().basic) {
            energy = (float) (0.65 * SpiritBellKinematics.pulse(snap.actionProgress(), 0.14, 0.50));
            ringColor = snap.action() == Action.Q_ALLY ? 0xA8F7E3 : 0x8CEFD9;
        }
        if (snap.resonancePulse() > 0.05) {
            energy = Math.min(1f, energy + (float) snap.resonancePulse() * 0.85f);
            ringColor = 0xFBE1A7;
        }
        if (energy > 0.04f) {
            AttackTrailRenderer.submit(event, rimChimeRing(item, energy, ringColor, now, reduced));
        }
    }

    /** Pure math subtle chime wave ring framing the bell rim (safe for headless/unit checks). */
    public static List<Quad> rimChimeRing(Matrix4f item, float energy, int color, double now, boolean reduced) {
        if (energy <= 0.02f) return List.of();
        Vector3f c = item.transformPosition(new Vector3f(SpiritBellKinematics.RIM_LOCAL));
        if (c.z > -0.14f) return List.of();
        Vec3 center = new Vec3(c.x, c.y, c.z);
        int segs = reduced ? 8 : 16;
        double r = 0.112 + 0.068 * energy;
        double hw = 0.0105 * energy;
        float alpha = Math.clamp(0.84f * energy, 0f, 0.90f);
        var quads = new ArrayList<Quad>(segs * 2);
        for (int i = 0; i < segs; i++) {
            double a0 = now * 0.16 + i * (Math.PI * 2.0 / segs);
            double a1 = now * 0.16 + (i + 1) * (Math.PI * 2.0 / segs);
            Vec3 p0 = center.add(Math.cos(a0) * r, Math.sin(a0) * r * 0.34, Math.sin(a0) * r * 0.24);
            Vec3 p1 = center.add(Math.cos(a1) * r, Math.sin(a1) * r * 0.34, Math.sin(a1) * r * 0.24);
            Vec3 up = new Vec3(0, hw, 0);
            int col = (i % 4 == 0) ? 0xFFF2C8 : color;
            quads.add(new Quad(p0.subtract(up), p1.subtract(up), p1.add(up), p0.add(up),
                    col, alpha, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
            quads.add(new Quad(p0.add(up), p1.add(up), p1.subtract(up), p0.subtract(up),
                    col, alpha, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
        }
        return quads;
    }

    /** Extra golden-jade covenant harmonic outer ring during inspect when linked or beacon active. */
    public static List<Quad> covenantInspectHarmonic(Matrix4f item, double prog, double now, boolean reduced) {
        if (prog < 0.22 || prog > 0.78) return List.of();
        double env = Math.sin(Math.PI * Math.clamp((prog - 0.22) / 0.56, 0.0, 1.0));
        Vector3f c = item.transformPosition(new Vector3f(SpiritBellKinematics.SHELL_MID_LOCAL));
        if (c.z > -0.14f) return List.of();
        Vec3 center = new Vec3(c.x, c.y, c.z);
        int nodes = reduced ? 3 : 5;
        double r = 0.165 + 0.03 * env;
        var out = new ArrayList<Quad>(nodes * 2);
        for (int i = 0; i < nodes; i++) {
            double a = -now * 0.18 + i * (Math.PI * 2.0 / nodes);
            Vec3 pt = center.add(Math.cos(a) * r, Math.sin(a) * r * 0.58, Math.sin(a) * 0.04);
            double s = 0.017 * env;
            Vec3 n = pt.add(0, s, 0), e = pt.add(s, 0, 0), so = pt.add(0, -s, 0), w = pt.add(-s, 0, 0);
            float al = (float) Math.clamp(0.84 * env, 0.0, 1.0);
            out.add(new Quad(n, e, so, w, 0xFBE1A7, al, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
            out.add(new Quad(w, so, e, n, 0xFBE1A7, al, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
        }
        return out;
    }

    private static void updateCameraFeedback(CameraFeedback target) {
        long nowNs = System.nanoTime();
        double dtSec = lastCamNanos == 0L ? 0.016 : Math.clamp((nowNs - lastCamNanos) * 1e-9, 0.0, 0.08);
        lastCamNanos = nowNs;
        float k = (float) (1.0 - Math.exp(-dtSec * 22.0));
        camPitch += (target.pitchDeg() - camPitch) * k;
        camYaw += (target.yawDeg() - camYaw) * k;
        camRoll += (target.rollDeg() - camRoll) * k;
    }

    public static float cameraStrength() {
        String raw = System.getProperty("myriad.yunshengCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            return Math.clamp(Float.parseFloat(raw.trim()), 0.0f, 1.0f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    /** Applied by {@code RivetWorldRollMixin} to world render stack only (never HUD/input). */
    public static void applyImpact(PoseStack stack) {
        if (owner == null || !isYunshengLocal(Minecraft.getInstance())) {
            camPitch *= 0.85f;
            camYaw *= 0.85f;
            camRoll *= 0.85f;
            return;
        }
        float strength = cameraStrength();
        if (strength <= 1e-4f) return;
        float p = camPitch * strength;
        float y = camYaw * strength;
        float r = camRoll * strength;
        if (Math.abs(p) + Math.abs(y) + Math.abs(r) < 1e-4f) return;
        stack.rotate(Axis.ZP.rotationDegrees(r));
        stack.rotate(Axis.XP.rotationDegrees(p));
        stack.rotate(Axis.YP.rotationDegrees(y));
    }
}
