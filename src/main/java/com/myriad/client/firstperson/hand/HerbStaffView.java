package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Action;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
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
 * Armless 6-DOF first-person renderer for Qingluo (丹心·青萝 / {@code ModItems.QINGLUO_STAFF}),
 * aligned with ADR 0009:
 * - Renders only the living botanical staff (no obscuring player sleeves).
 * - Links live Dew stacks, Spirit Buds, and Borrowed Life ward/overdraft into both the leaf
 *   dew-cup ambient glow and the 4-beat 「丹心 · 倾叶承露」 weapon inspect.
 * - Adds gentle, real-time decaying world camera feedback capped at <= 0.46 deg and scaled by
 *   {@code -Dmyriad.qingluoCameraStrength=0..1}.
 */
public final class HerbStaffView {
    private static final float CAMERA_STRENGTH = parseStrength();
    private static final float MAX_CAM_ROLL_DEG = 0.46f;
    private static final float MAX_CAM_PITCH_DEG = 0.40f;

    private static float camRollDeg;
    private static float camPitchDeg;
    private static long lastCamNanos;
    private static int inspectAudioStage;

    private HerbStaffView() {}

    private static float parseStrength() {
        try {
            return Math.clamp(Float.parseFloat(System.getProperty("myriad.qingluoCameraStrength", "1")), 0f, 1f);
        } catch (NumberFormatException ignored) {
            return 1f;
        }
    }

    public static void reset() {
        HerbStaffPoseTracker.reset();
        camRollDeg = 0f;
        camPitchDeg = 0f;
        lastCamNanos = 0L;
        inspectAudioStage = 0;
    }

    public static void clearOwner(int entityId) {
        HerbStaffPoseTracker.clearOwner(entityId);
    }

    public static void tick() {
        HerbStaffPoseTracker.tick(Minecraft.getInstance());
    }

    public static void interrupt() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) {
            HerbStaffPoseTracker.interrupt(mc.player);
        }
        inspectAudioStage = 0;
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!available(mc) || mc.player.isSprinting()
                || (mc.gameMode != null && mc.gameMode.isDestroying())
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return;
        }
        if (HerbStaffPoseTracker.startInspect(mc.player) && mc.level != null) {
            inspectAudioStage = 0;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    ModSounds.foley("wood"), SoundSource.PLAYERS, 0.26f, 1.12f, false);
        }
    }

    public static void receivePose(WeaponPosePayload packet, LivingEntity actor) {
        HerbStaffPoseTracker.receive(packet, actor);
        var mc = Minecraft.getInstance();
        if (mc.player != null && actor == mc.player && !LobbyClient.reducedMotion()) {
            triggerCameraKick(HerbStaffPoseTracker.mapMove(packet.move()),
                    mc.player.getMainArm() == HumanoidArm.LEFT ? -1f : 1f);
        }
    }

    public static void receiveCue(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()) return;
        if (mc.player.getId() != cue.owner() || !"qingluo".equals(ClientDataHolder.characterId())) return;
        if (!mc.player.getMainHandItem().is(ModItems.QINGLUO_STAFF.get())) return;
        HerbStaffPoseTracker.receiveCue(cue, mc.player);
    }

    private static void triggerCameraKick(Action act, float sign) {
        if (act == null || CAMERA_STRENGTH <= 0f) return;
        switch (act) {
            case BASIC_1 -> addCamKick(0.14f * sign, -0.10f);
            case BASIC_2 -> addCamKick(-0.16f * sign, -0.08f);
            case BASIC_3 -> addCamKick(0.10f * sign, 0.16f);
            case Q_BUD -> addCamKick(0.18f * sign, -0.14f);
            case Q_ALLY -> addCamKick(-0.14f * sign, 0.18f);
            case Q_SELF -> addCamKick(-0.12f * sign, -0.10f);
            case W_SEED -> addCamKick(0.24f * sign, -0.22f);
            case EA_CAST -> addCamKick(0.18f * sign, -0.32f);
            case EB_ALLY, EB_SELF -> addCamKick(0.20f * sign, 0.12f);
            case RA_CAST -> addCamKick(0.28f * sign, -0.38f);
            case RA_RECAST -> addCamKick(-0.32f * sign, 0.36f);
            case RB_CAST -> addCamKick(0.26f * sign, 0.34f);
            default -> {}
        }
    }

    private static void addCamKick(float rollDeg, float pitchDeg) {
        camRollDeg = Math.clamp(camRollDeg + rollDeg * CAMERA_STRENGTH, -MAX_CAM_ROLL_DEG, MAX_CAM_ROLL_DEG);
        camPitchDeg = Math.clamp(camPitchDeg + pitchDeg * CAMERA_STRENGTH, -MAX_CAM_PITCH_DEG, MAX_CAM_PITCH_DEG);
    }

    /** Real-time decaying camera feedback hook invoked by {@code RivetWorldRollMixin}. */
    public static void applyImpact(PoseStack stack) {
        if (CAMERA_STRENGTH <= 0f || LobbyClient.reducedMotion()) {
            camRollDeg = 0f;
            camPitchDeg = 0f;
            return;
        }
        long now = System.nanoTime();
        if (lastCamNanos == 0L) lastCamNanos = now;
        float dt = Math.clamp((now - lastCamNanos) * 1e-9f, 0f, 0.1f);
        lastCamNanos = now;
        float decay = (float) Math.exp(-dt * 11.5f);
        camRollDeg *= decay;
        camPitchDeg *= decay;
        if (Math.abs(camRollDeg) < 0.002f && Math.abs(camPitchDeg) < 0.002f) {
            camRollDeg = 0f;
            camPitchDeg = 0f;
            return;
        }
        stack.mulPose(new Matrix4f()
                .rotateZ((float) Math.toRadians(camRollDeg))
                .rotateX((float) Math.toRadians(camPitchDeg)));
    }

    private static boolean available(Minecraft mc) {
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled()
                && "qingluo".equals(ClientDataHolder.characterId())
                && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson()
                && !RespawnSpectatorView.isActive()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.gui.screen() == null && !mc.player.isUsingItem()
                && mc.player.getMainHandItem().is(ModItems.QINGLUO_STAFF.get());
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !available(mc) || (mc.gameMode != null && mc.gameMode.isDestroying())) {
            return false;
        }
        // Keep empty offhand hidden (armless ADR 0009); non-empty offhand falls back to vanilla.
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (mc.player.getOffhandItem().isEmpty()) {
                event.setCanceled(true);
                return true;
            }
            return false;
        }
        if (!event.getItemStack().is(ModItems.QINGLUO_STAFF.get())) return false;

        Snapshot snap = HerbStaffPoseTracker.sampleActor(mc.player, event.getPartialTick());
        boolean leftHand = mc.player.getMainArm() == HumanoidArm.LEFT;
        if (snap.active()) {
            event.holdEquipped();
        }
        WeaponMicroMotion.apply(event, 0.72 * snap.microWeight(), snap.active());

        var pose = HerbStaffKinematics.samplePose(snap);
        float equip = snap.active() ? 0f : event.getEquipProgress();
        Matrix4f itemMat = HerbStaffKinematics.toMatrix(pose, leftHand, equip);

        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(itemMat);
            ClientItemRenderer.submit(mc.player, event.getItemStack(), ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }

        // Live state read-only query for crown glow and inspect linkage.
        int pbStacks = ClientDataHolder.syncedCounter("g2_qingluo_pb_stacks");
        int ripeBuds = ClientDataHolder.syncedCounter("g2_qingluo_buds_ripe");
        int totalBuds = ClientDataHolder.syncedCounter("g2_qingluo_buds");
        boolean ward = ClientDataHolder.buffTicks("g2_qingluo_ub_ward") > 0;
        boolean overdraft = ClientDataHolder.buffTicks("g2_qingluo_ub_overdraft") > 0;
        boolean reduced = LobbyClient.reducedMotion();

        var glowQuads = buildCrownGlow(itemMat, snap, pbStacks, ripeBuds, ward, overdraft, reduced);
        if (!glowQuads.isEmpty()) {
            AttackTrailRenderer.submit(event, glowQuads);
        }

        double inspProg = snap.inspectProgress();
        if (inspProg <= 0.0) {
            inspectAudioStage = 0;
        } else {
            if (inspProg >= 0.73 && inspectAudioStage < 2 && mc.level != null) {
                inspectAudioStage = 2;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        ModSounds.foley("wood"), SoundSource.PLAYERS, 0.24f, 0.94f, false);
            } else if (inspProg >= 0.24 && inspectAudioStage < 1 && mc.level != null) {
                inspectAudioStage = 1;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        ModSounds.foley("water"), SoundSource.PLAYERS, 0.22f, 1.28f, false);
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.15f, 1.46f, false);
            }
            var inspectQuads = StaffHandView.inspectHerbBloom(itemMat, inspProg, snap.time(),
                    pbStacks, ripeBuds, totalBuds, ward, overdraft, reduced);
            if (!inspectQuads.isEmpty()) {
                AttackTrailRenderer.submit(event, inspectQuads);
            }
        }

        event.setCanceled(true);
        return true;
    }

    /**
     * Pure-math two-layer living dew glow around the leaf cup + casting arc ribbon.
     * Stays anchored to the transformed item matrix (auto-mirrored in left-hand mode) and clears the near plane.
     */
    public static List<Quad> buildCrownGlow(
            Matrix4f itemMat, Snapshot snap, int pbStacks, int ripeBuds,
            boolean ward, boolean overdraft, boolean reduced) {
        var cupF = itemMat.transformPosition(new Vector3f(0f, HerbStaffKinematics.DEW_CUP_Y, 0f));
        if (!Float.isFinite(cupF.x) || !Float.isFinite(cupF.y) || !Float.isFinite(cupF.z) || cupF.z > -0.18f) {
            return List.of();
        }
        var cup = new Vec3(cupF.x, cupF.y, cupF.z);
        var out = new ArrayList<Quad>(18);
        int coreColor = overdraft ? 0xFFB05C : ward ? 0xD8FFF0 : (ripeBuds > 0 ? 0xFFF4B0 : 0xA8F5C8);
        int accentColor = overdraft ? 0xFF7B42 : (pbStacks >= 3 || ripeBuds > 0 ? 0xFFE68F : 0x70E8A0);
        int frame = (int) Math.floor(snap.time() * 0.40);

        // 1. Subtle living dew heart inside the leaf cup (brightens during casts/holds/buffs).
        float baseAlpha = (ward || overdraft || ripeBuds > 0 || pbStacks > 0) ? 0.44f : 0.24f;
        float castBoost = 0f;
        if (snap.action() != null) {
            castBoost = snap.action().hold
                    ? (float) (0.36 * snap.progress())
                    : (float) (0.58 * Math.sin(Math.PI * Math.clamp(snap.progress(), 0.0, 1.0)));
        }
        float alpha = Math.min(0.92f, baseAlpha + castBoost);
        double sz = 0.044 + 0.028 * castBoost + (ward || overdraft ? 0.014 : 0.0);
        addBillboard(out, cup, sz, sz * 1.08, AbilityVfxMaterials.HERB_HD_DEW, frame, coreColor, alpha);

        // 2. Soft lotus rim & trailing botanical shimmer on active release.
        if (castBoost > 0.12f) {
            boolean ult = snap.action() != null && snap.action().isUltimate();
            double rimSz = 0.085 + 0.065 * castBoost + (ult ? 0.055 : 0.0);
            addBillboard(out, cup.add(0, 0.01, -0.01), rimSz, rimSz,
                    AbilityVfxMaterials.HERB_HD_RIM, frame + 1, ult ? 0xFFF4B0 : accentColor,
                    (ult ? 0.86f : 0.72f) * castBoost);

            if (!reduced && snap.releaseAge() < 5.5) {
                var tipF = itemMat.transformPosition(new Vector3f(0f, HerbStaffKinematics.CANOPY_TIP_Y * 0.82f, 0f));
                if (tipF.z < -0.18f) {
                    var tip = new Vec3(tipF.x, tipF.y, tipF.z);
                    double trailFade = 1.0 - Math.clamp(snap.releaseAge() / 5.5, 0.0, 1.0);
                    double petalSz = 0.042 * trailFade;
                    addBillboard(out, tip, petalSz, petalSz,
                            AbilityVfxMaterials.HERB_HD_PETAL, frame + 2, coreColor, (float) (0.78 * trailFade));
                }
            }
        }
        return out;
    }

    private static void addBillboard(List<Quad> out, Vec3 at, double hw, double hh,
                                     int material, int frame, int tint, float alpha) {
        if (alpha < 0.01f) return;
        float u0 = (Math.floorMod(frame, 4) * 128 + 0.5f) / 512f;
        float u1 = u0 + 127f / 512f;
        float v0 = 0.5f / 128f;
        float v1 = 1f - v0;
        var a = at.add(-hw, -hh, 0);
        var b = at.add(hw, -hh, 0);
        var c = at.add(hw, hh, 0);
        var d = at.add(-hw, hh, 0);
        out.add(new Quad(a, b, c, d, tint, alpha, material, false, u0, u1, v0, v1));
        out.add(new Quad(d, c, b, a, tint, alpha, material, true, u0, u1, v0, v1));
    }
}
