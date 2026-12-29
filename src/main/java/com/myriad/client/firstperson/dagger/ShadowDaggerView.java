package com.myriad.client.firstperson.dagger;

import static com.myriad.character.ability.AbilityVfxMaterials.NIGHT_GRAY_SLASH;
import static com.myriad.character.ability.AbilityVfxMaterials.NIGHT_GRAY_WAKE;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailMesh;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.ShadowDaggerKinematics.CameraFeedback;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Action;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Snapshot;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * ADR 0009 armless first-person renderer for Yingxiao (影刹·夜影) wielding
 * {@code yingxiao_shadow_dagger}.
 *
 * <p>Permanently calls {@link HandRenderContext#holdEquipped()} to suppress vanilla
 * {@code VanillaMeleeAttack} post-hit {@code equipProgress} dropping/rising, driving a
 * crisp one-shot {@link #DRAW_LIFT_TICKS} lift solely on genuine slot/arm/world switches.
 * Synthesizes one read-only {@link Snapshot} per frame shared by the blade transform,
 * swept shadow-violet trails, mechanism-linked resonance glow, inspect audio cues, and
 * real-time decaying world camera feedback ({@code <= 0.68 deg}, tunable via
 * {@code -Dmyriad.yingxiaoCameraStrength=0..1}).
 */
public final class ShadowDaggerView {
    public static final double DRAW_LIFT_TICKS = 4.2;
    private static final Identifier MODEL = Identifier.fromNamespaceAndPath("myriad", "yingxiao_shadow_dagger");
    private static final AttackTrailMesh.Style SHADOW_STYLE = new AttackTrailMesh.Style(
            NIGHT_GRAY_WAKE, NIGHT_GRAY_SLASH, 0x7A46B8, 0xE6DCFF, 0.72f, 0.011);

    private static LocalPlayer owner;
    private static ClientLevel world;
    private static ItemStack renderDagger = ItemStack.EMPTY;
    private static int inspectSoundStage;

    // One-shot slot/arm/world switch draw-lift tracker (immune to vanilla melee attackStrengthTicker resets).
    private static LocalPlayer equippedOwner;
    private static ClientLevel equippedWorld;
    private static int equippedSlot = -1;
    private static HumanoidArm equippedArm;
    private static double drawStartTick = Double.NEGATIVE_INFINITY;

    // Real-time decaying camera feedback (independent of hit-stop dilation).
    private static float camPitch, camYaw, camRoll;
    private static long lastCamNanos;

    private ShadowDaggerView() {}

    /** Camera-type-agnostic actor eligibility so toggling third-person never clears the tracker. */
    public static boolean isYingxiaoActor(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || !mc.player.isAlive() || mc.player.isSpectator()
                || RespawnSpectatorView.isActive()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            return false;
        }
        return "yingxiao".equalsIgnoreCase(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.YINGCI.get());
    }

    /** First-person render eligibility. */
    public static boolean isYingxiaoLocal(Minecraft mc) {
        return isYingxiaoActor(mc)
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson()
                && mc.gui.screen() == null
                && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    private static void attach(Minecraft mc) {
        if (owner == mc.player && world == mc.level) return;
        if (owner != null && (world != mc.level || owner != mc.player)) {
            ShadowDaggerPoseTracker.clearOwner(owner.getId());
        }
        owner = mc.player;
        world = mc.level;
        inspectSoundStage = 0;
        camPitch = camYaw = camRoll = 0f;
        lastCamNanos = 0L;
    }

    public static void reset() {
        ShadowDaggerPoseTracker.reset();
        owner = null;
        world = null;
        renderDagger = ItemStack.EMPTY;
        inspectSoundStage = 0;
        equippedOwner = null;
        equippedWorld = null;
        equippedSlot = -1;
        equippedArm = null;
        drawStartTick = Double.NEGATIVE_INFINITY;
        camPitch = camYaw = camRoll = 0f;
        lastCamNanos = 0L;
    }

    public static void clearOwner(int entityId) {
        ShadowDaggerPoseTracker.clearOwner(entityId);
        if (owner != null && owner.getId() == entityId) {
            reset();
        }
    }

    /** Computes one-shot slot-switch draw lift (0 whenever active or outside draw window). */
    public static float computeDrawEquip(double now, double startTick, boolean active) {
        if (active || !Double.isFinite(startTick) || !Double.isFinite(now)) return 0f;
        double age = now - startTick;
        if (age <= 0.0 || age >= DRAW_LIFT_TICKS) return 0f;
        double u = 1.0 - (age / DRAW_LIFT_TICKS);
        return (float) (u * u * (3.0 - 2.0 * u));
    }

    private static float resolveDrawEquip(LocalPlayer p, ClientLevel lvl, double now, boolean active) {
        int slot = p.getInventory().getSelectedSlot();
        HumanoidArm arm = p.getMainArm();
        if (equippedOwner != p || equippedWorld != lvl || equippedSlot != slot || equippedArm != arm) {
            boolean genuineSwitch = equippedOwner == p && equippedWorld == lvl
                    && (equippedSlot != slot || equippedArm != arm);
            equippedOwner = p;
            equippedWorld = lvl;
            equippedSlot = slot;
            equippedArm = arm;
            drawStartTick = genuineSwitch && !active ? now : Double.NEGATIVE_INFINITY;
        }
        if (active) {
            drawStartTick = Double.NEGATIVE_INFINITY;
            return 0f;
        }
        return computeDrawEquip(now, drawStartTick, false);
    }

    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        ShadowDaggerPoseTracker.receivePose(p, actor);
    }

    public static void receiveSkillCue(NightSkillViewPayload cue) {
        HeroGarbMotion.receiveYingxiaoCue(cue);
        var mc = Minecraft.getInstance();
        if (cue == null || !cue.valid() || !isYingxiaoActor(mc) || mc.level == null) return;
        attach(mc);
        double elapsed = Math.max(0.0, mc.level.getGameTime() - cue.started());
        ShadowDaggerPoseTracker.receiveSkillCue(cue, owner, elapsed);
        inspectSoundStage = 0;
    }

    public static void receiveBasicContact(int entityId, long serverStamp) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        ShadowDaggerPoseTracker.receiveBasicContact(entityId, now, serverStamp);
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!isYingxiaoActor(mc)) {
            if (owner != null) {
                clearOwner(owner.getId());
            }
            return;
        }
        attach(mc);
        ShadowDaggerPoseTracker.syncLocal(owner);
        var track = ShadowDaggerPoseTracker.getOrCreate(owner.getId());
        double now = owner.tickCount;
        if (owner.isSprinting()) {
            track.cancelInspect(now);
        }
        if (ClientDataHolder.placementType() != 0 || ClientDataHolder.isChanneling()
                || ClientDataHolder.buffTicks("g1_stun") > 0) {
            // Do not wipe R-A READY channel or R-B cleanse spin; only interrupt basics/inspect on stun/placement.
            Action cur = track.activeAction(now);
            if (cur == Action.BASIC_1 || cur == Action.BASIC_2 || cur == Action.BASIC_3 || cur == Action.INSPECT) {
                track.interrupt(now);
            }
        }
    }

    /** LOWEST priority attack listener; never cancels or mutates gameplay attack input. */
    public static void onAttack(AttackInput event) {
        var mc = Minecraft.getInstance();
        if (!event.isAttack() || event.isCanceled() || !event.shouldSwingHand()
                || !isYingxiaoActor(mc) || mc.gui.screen() != null || mc.player.isUsingItem()
                || ClientDataHolder.placementType() != 0 || ClientDataHolder.isChanneling()
                || ClientDataHolder.buffTicks("g1_stun") > 0
                || mc.player.getAttackStrengthScale(0.5f) < 1.0f) {
            return;
        }
        if (!event.isMeleeAssist() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            return;
        }
        attack(mc);
    }

    /** Direct local basic trigger (shared by native attack input & deterministic test capture). */
    public static void attack(Minecraft mc) {
        if (!isYingxiaoActor(mc) || mc.level == null) return;
        attach(mc);
        ShadowDaggerPoseTracker.syncLocal(owner);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        ShadowDaggerPoseTracker.getOrCreate(owner.getId()).triggerBasic(now, mc.level.getGameTime());
        inspectSoundStage = 0;
    }

    /** Trigger mechanism-linked inspect ("影刺·翻锋召影", V key). */
    public static boolean inspect() {
        var mc = Minecraft.getInstance();
        if (!isYingxiaoActor(mc) || mc.gui.screen() != null || mc.player.isUsingItem()
                || mc.player.isSprinting() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.buffTicks("g1_stun") > 0) {
            return false;
        }
        attach(mc);
        ShadowDaggerPoseTracker.syncLocal(owner);
        double now = owner.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = ShadowDaggerPoseTracker.getOrCreate(owner.getId());
        if (!track.triggerInspect(now)) return false;
        inspectSoundStage = 1;
        if (mc.level != null) {
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    ModSounds.Night.WINDUP.sound, SoundSource.PLAYERS, 0.20f, 1.30f, false);
        }
        return true;
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !isYingxiaoLocal(mc)) return false;
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (mc.player.getOffhandItem().isEmpty()) {
                event.setCanceled(true);
                return true;
            }
            return false;
        }
        if (!event.getItemStack().is(ModItems.YINGCI.get())) return false;

        attach(mc);
        float partial = event.getPartialTick();
        double now = owner.tickCount + partial;
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        boolean reduced = LobbyClient.reducedMotion();

        Snapshot snap = ShadowDaggerPoseTracker.sampleActor(owner, partial);
        var track = ShadowDaggerPoseTracker.getOrCreate(owner.getId());

        // Permanently hold vanilla equipProgress to prevent post-melee-hit bottom-of-screen rising!
        WeaponMicroMotion.apply(event, snap.active() ? 0.16 : 0.72, snap.active());
        event.holdEquipped();

        float drawEquip = resolveDrawEquip(owner, world, now, snap.active());
        ShadowDaggerKinematics.Pose pose = ShadowDaggerKinematics.samplePose(snap, now, reduced);
        Matrix4f dagger = ShadowDaggerKinematics.modelMatrix(pose, left, drawEquip);

        if (renderDagger.isEmpty()) {
            renderDagger = new ItemStack(ModItems.YINGCI.get());
            renderDagger.set(DataComponents.ITEM_MODEL, MODEL);
        }

        if (pose.visibility() > 0.08f) {
            var stack = event.getPoseStack();
            stack.pushPose();
            try {
                stack.mulPose(dagger);
                if (pose.visibility() < 0.99f) {
                    float s = 0.78f + 0.22f * pose.visibility();
                    stack.scale(s, s, s);
                }
                ClientItemRenderer.submit(owner, renderDagger, ItemDisplayContext.NONE, stack,
                        event.getSubmitNodeCollector(), event.getPackedLight());
            } finally {
                stack.popPose();
            }
        }

        updateCameraFeedback(ShadowDaggerKinematics.cameraFeedback(snap, left, reduced));
        submitTrails(event, track, snap, now, left, drawEquip, reduced);
        submitShadowSheen(event, snap, pose, dagger, now, reduced);
        tickInspectAudio(mc, snap);

        event.setCanceled(true);
        return true;
    }

    private static void submitTrails(HandRenderContext event, ShadowDaggerPoseTracker.Track track,
                                     Snapshot snap, double now, boolean left, float drawEquip, boolean reduced) {
        if (reduced || !snap.active() || !Double.isFinite(track.actionStart())) return;
        double trailEnd = switch (snap.action()) {
            case BASIC_1 -> 4.6;
            case BASIC_2 -> 5.0;
            case BASIC_3 -> 6.4;
            case EA_DASH, EB_DASH -> 6.5;
            case EB_RECAST -> 5.0;
            case RA_STRIKE -> 6.2;
            case RB_SPIN -> 9.8;
            default -> 0.0;
        };
        if (trailEnd <= 0.0) return;
        AttackTrailRenderer.submit(event, MeleeBladeLight.swept(
                now, track.actionStart(), 0.25, trailEnd,
                SHADOW_STYLE,
                ShadowDaggerKinematics.GUARD_LOCAL,
                ShadowDaggerKinematics.TIP_LOCAL,
                at -> {
                    Snapshot sAt = track.sample(at);
                    return ShadowDaggerKinematics.modelMatrix(
                            ShadowDaggerKinematics.samplePose(sAt, at, false), left, drawEquip);
                }));
    }

    private static void submitShadowSheen(HandRenderContext event, Snapshot snap, ShadowDaggerKinematics.Pose pose,
                                          Matrix4f dagger, double now, boolean reduced) {
        float sheen = pose.sheen();
        if (snap.markActive()) sheen = Math.max(sheen, 0.55f);
        if (snap.clones() > 0 && snap.action() == Action.INSPECT) {
            sheen = Math.min(1.0f, sheen + 0.14f * snap.clones());
        }
        if (sheen < 0.28f || pose.visibility() < 0.15f) return;

        int color = snap.backstabMark() ? 0xE6A8FF
                : (snap.markActive() || snap.action() == Action.RA_READY || snap.action() == Action.RA_STRIKE)
                ? 0xC896FF : 0xA882F2;
        float alpha = Math.clamp(sheen * (reduced ? 0.45f : 0.78f), 0.10f, 0.85f);

        WeaponCastLight.submit(event, dagger, ShadowDaggerKinematics.GUARD_LOCAL,
                new Vector3f(0.08f, 1.0f, 0.0f).normalize(),
                0.5, 1.0, 0.46, 0.030 * alpha, color);

        // Mechanism-linked shadow echo shards orbiting gently around the curved blade during inspect or R-A lock-on
        if (!reduced && (snap.action() == Action.INSPECT && snap.progress() >= 0.24 && snap.progress() <= 0.78
                || snap.action() == Action.RA_READY)) {
            int shards = snap.action() == Action.RA_READY ? 2 : Math.max(2, snap.clones() + (snap.markActive() ? 1 : 0));
            Vector3f mid = dagger.transformPosition(new Vector3f(ShadowDaggerKinematics.MID_BLADE_LOCAL));
            Vec3 center = new Vec3(mid.x, mid.y + 0.02, mid.z + 0.04);
            List<Quad> quads = new ArrayList<>(shards * 4);
            for (int i = 0; i < shards; i++) {
                double a = now * 0.24 + i * (Math.PI * 2.0 / shards);
                double r = 0.095 + 0.018 * Math.sin(now * 0.32 + i);
                Vec3 pt = center.add(Math.cos(a) * r, Math.sin(a) * r * 0.52, Math.sin(a) * 0.022);
                Vec3 tip = pt.add(0.0, 0.034, 0.0);
                Vec3 tail = pt.add(0.0, -0.034, 0.0);
                Vec3 side = new Vec3(0.017, 0.0, 0.0);
                int col = (i == 0 && (snap.markActive() || snap.clones() > 0)) ? 0xF4DCFF : color;
                float qa = Math.min(0.95f, alpha * 0.96f);
                quads.add(new Quad(tail.subtract(side), tail.add(side), tip.add(side), tip.subtract(side),
                        col, qa, 0, false, 0.45f, 0.55f, 0.45f, 0.55f));
                quads.add(new Quad(tip.subtract(side), tip.add(side), tail.add(side), tail.subtract(side),
                        col, qa, 0, true, 0.45f, 0.55f, 0.45f, 0.55f));
            }
            AttackTrailRenderer.submit(event, quads);
        }
    }

    private static void tickInspectAudio(Minecraft mc, Snapshot snap) {
        if (snap.action() != Action.INSPECT) {
            inspectSoundStage = 0;
            return;
        }
        if (mc.level == null || owner == null) return;
        double p = snap.progress();
        if (p >= 0.28 && inspectSoundStage < 2) {
            inspectSoundStage = 2;
            float pitch = 1.28f + 0.06f * snap.clones();
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    ModSounds.Night.OUT.sound, SoundSource.PLAYERS, 0.20f, pitch, false);
        } else if (p >= 0.72 && inspectSoundStage < 3) {
            inspectSoundStage = 3;
            mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                    ModSounds.Night.CONTACT.sound, SoundSource.PLAYERS, 0.18f, 1.38f, false);
        }
    }

    private static void updateCameraFeedback(CameraFeedback target) {
        long now = System.nanoTime();
        float dt = lastCamNanos == 0L ? (1f / 60f) : Math.clamp((now - lastCamNanos) * 1e-9f, 0f, 0.08f);
        lastCamNanos = now;
        float k = 1f - (float) Math.exp(-dt * 26.0);
        camPitch += (target.pitchDeg() - camPitch) * k;
        camYaw += (target.yawDeg() - camYaw) * k;
        camRoll += (target.rollDeg() - camRoll) * k;
        if (Math.abs(camPitch) < 1e-4f) camPitch = 0f;
        if (Math.abs(camYaw) < 1e-4f) camYaw = 0f;
        if (Math.abs(camRoll) < 1e-4f) camRoll = 0f;
    }

    /** Applies real-time decaying world camera feedback in {@code RivetWorldRollMixin}. */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (!isYingxiaoLocal(mc) || LobbyClient.reducedMotion()) return;
        float strength = cameraStrength();
        if (strength <= 0f) return;
        if (Math.abs(camPitch) < 1e-4f && Math.abs(camYaw) < 1e-4f && Math.abs(camRoll) < 1e-4f) return;
        stack.rotate(Axis.ZP.rotationDegrees(camRoll * strength));
        stack.rotate(Axis.XP.rotationDegrees(camPitch * strength));
        stack.rotate(Axis.YP.rotationDegrees(camYaw * strength));
    }

    private static float cameraStrength() {
        String raw = System.getProperty("myriad.yingxiaoCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            return Math.clamp(Float.parseFloat(raw.trim()), 0f, 1f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }
}
