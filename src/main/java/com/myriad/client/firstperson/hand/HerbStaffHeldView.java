package com.myriad.client.firstperson.hand;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Action;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/**
 * Third-person full-body skeletal rig and articulated wrist-mounted staff renderer for
 * Qingluo (丹心·青萝 / {@code ModItems.QINGLUO_STAFF}).
 *
 * <p>MC 26.3 wrist-to-world tilt invariant (verified on long-haft staffs):
 * {@code worldTilt = mainX + wristPitch}, where {@code UP = cos(worldTilt)} and
 * {@code FORWARD = sin(worldTilt)}. {@code wristPitch} is the local angle between the staff
 * shaft and forearm, kept near 75–95 deg (~1.30..1.65 rad) for upright fist grips so the shaft
 * sits cleanly perpendicular inside the closed fist centered at {@code (mainSign * 0.25, 10.6, -1.1)}.
 */
public final class HerbStaffHeldView {
    private static final float STAFF_WORLD_SCALE = 0.94f;

    public record Rig(
            float bodyYaw,
            float bodyPitch,
            float headYaw,
            float headPitch,
            float mainX,
            float mainY,
            float mainZ,
            float offX,
            float offY,
            float offZ,
            float wristPitch,
            float wristYaw,
            float wristRoll,
            float legBias
    ) {
        public Rig lerp(Rig to, float t) {
            float w = Math.clamp(t, 0f, 1f);
            return new Rig(
                    lerp(bodyYaw, to.bodyYaw, w),
                    lerp(bodyPitch, to.bodyPitch, w),
                    lerp(headYaw, to.headYaw, w),
                    lerp(headPitch, to.headPitch, w),
                    lerp(mainX, to.mainX, w),
                    lerp(mainY, to.mainY, w),
                    lerp(mainZ, to.mainZ, w),
                    lerp(offX, to.offX, w),
                    lerp(offY, to.offY, w),
                    lerp(offZ, to.offZ, w),
                    lerp(wristPitch, to.wristPitch, w),
                    lerp(wristYaw, to.wristYaw, w),
                    lerp(wristRoll, to.wristRoll, w),
                    lerp(legBias, to.legBias, w)
            );
        }

        private static float lerp(float a, float b, float w) {
            return a + (b - a) * w;
        }
    }

    private HerbStaffHeldView() {}

    /** Pure-math rig sampler for tests and third-person rendering. */
    public static Rig sampleRig(Snapshot snap, boolean leftHand, float ageInTicks) {
        float s = leftHand ? -1f : 1f;
        float breath = (float) Math.sin(ageInTicks * 0.11);

        // Serene herbalist ready stance: forearm raised naturally (mainX = -1.12), shaft perpendicular
        // inside the fist (wristPitch = +1.34 -> 77 deg to forearm, worldTilt = +0.22 rad ~ 13 deg upright forward).
        // Offhand lifted gracefully near the waist/chest in a gentle healing gesture.
        Rig ready = new Rig(
                0.14f * s,
                0.02f + 0.012f * breath,
                -0.10f * s,
                -0.02f,
                -1.12f + 0.03f * breath,
                -0.10f * s,
                0.16f * s,
                -0.38f + 0.025f * breath,
                0.16f * s,
                -0.22f * s,
                1.34f - 0.02f * breath,
                0.10f * s,
                -0.08f * s,
                0.08f
        );

        // Breezy sprint: arm drops & abducts cleanly outward (-0.34) while keeping wristPitch positive
        // (+1.50 ~ 86 deg to forearm, worldTilt = +1.16 rad) so idle <-> sprint and sprint <-> cast
        // transitions never cross wristPitch = 0 and never pierce the forearm or shoulder.
        Rig sprint = new Rig(
                0.20f * s,
                0.095f,
                -0.14f * s,
                -0.04f,
                -0.34f,
                0.18f * s,
                0.36f * s,
                -0.48f,
                0.10f * s,
                -0.22f * s,
                1.50f,
                0.20f * s,
                -0.18f * s,
                0.14f
        );

        Rig base = snap != null && snap.sprintBlend() > 1e-4
                ? ready.lerp(sprint, (float) snap.sprintBlend())
                : ready;

        if (snap == null) return base;

        if (snap.inspectProgress() > 0.0) {
            return evalInspect(base, s, (float) snap.inspectProgress());
        }

        Rig current = base;
        if (snap.action() != null) {
            current = evalAction(base, snap.action(), (float) snap.progress(), s, ageInTicks);
        }

        if (snap.prevAction() != null && snap.blend() < 0.999) {
            Rig prev = evalAction(base, snap.prevAction(), (float) snap.prevProgress(), s, ageInTicks);
            current = prev.lerp(current, (float) snap.blend());
        }
        return current;
    }

    private static Rig evalInspect(Rig ready, float s, float u) {
        // 4-beat 「丹心 · 倾叶承露」: cradle leaf-cup -> tilt & admire dew -> baton twirl -> gentle tap -> settle
        Rig cradle = new Rig(
                0.06f * s, 0.04f, -0.06f * s, 0.10f,
                -1.36f, -0.28f * s, -0.08f * s,
                -1.02f, 0.42f * s, 0.18f * s,
                1.62f, 0.16f * s, 0.18f * s, 0.06f);
        Rig bloom = new Rig(
                -0.06f * s, 0.02f, 0.06f * s, -0.04f,
                -1.44f, -0.34f * s, -0.14f * s,
                -1.18f, 0.48f * s, 0.12f * s,
                1.78f, 0.20f * s, 0.85f * s, 0.08f);
        Rig twirlEnd = new Rig(
                0.24f * s, -0.02f, -0.18f * s, -0.06f,
                -1.44f, 0.12f * s, 0.52f * s,
                -0.64f, 0.18f * s, -0.38f * s,
                1.92f, 0.42f * s, 6.22f * s, 0.14f);
        Rig tap = new Rig(
                0.12f * s, 0.07f, -0.08f * s, 0.04f,
                -0.96f, -0.10f * s, 0.14f * s,
                -0.46f, 0.16f * s, -0.20f * s,
                1.08f, 0.06f * s, -0.04f * s, 0.14f);

        if (u < 0.20f) return ready.lerp(cradle, smooth(u / 0.20f));
        if (u < 0.46f) return cradle.lerp(bloom, smooth((u - 0.20f) / 0.26f));
        if (u < 0.72f) return bloom.lerp(twirlEnd, smooth((u - 0.46f) / 0.26f));
        if (u < 0.84f) return new Rig(twirlEnd.bodyYaw, twirlEnd.bodyPitch, twirlEnd.headYaw, twirlEnd.headPitch,
                twirlEnd.mainX, twirlEnd.mainY, twirlEnd.mainZ, twirlEnd.offX, twirlEnd.offY, twirlEnd.offZ,
                twirlEnd.wristPitch, twirlEnd.wristYaw, -0.10f * s, twirlEnd.legBias)
                .lerp(tap, smooth((u - 0.72f) / 0.12f));
        return tap.lerp(ready, smooth((u - 0.84f) / 0.16f));
    }

    private static Rig evalAction(Rig base, Action act, float u, float s, float age) {
        return switch (act) {
            // Basic 1: breezy right-to-left forward dew flick
            case BASIC_1 -> triPhase(base, u, 0.14f, 0.44f,
                    new Rig(0.32f * s, 0.02f, -0.24f * s, 0f,
                            -0.96f, 0.18f * s, 0.44f * s, -0.44f, 0.10f * s, -0.26f * s,
                            1.30f, 0.14f * s, -0.24f * s, 0.16f),
                    new Rig(-0.34f * s, 0.08f, 0.26f * s, -0.02f,
                            -1.52f, -0.38f * s, -0.28f * s, -0.22f, -0.18f * s, -0.46f * s,
                            1.98f, -0.18f * s, 0.30f * s, 0.26f));

            // Basic 2: fluid backhand sweep wide right-outward
            case BASIC_2 -> triPhase(base, u, 0.14f, 0.46f,
                    new Rig(-0.28f * s, 0.04f, 0.22f * s, 0f,
                            -1.38f, -0.38f * s, -0.24f * s, -0.52f, 0.22f * s, -0.14f * s,
                            1.64f, -0.16f * s, 0.18f * s, 0.18f),
                    new Rig(0.42f * s, 0.06f, -0.32f * s, -0.02f,
                            -1.28f, 0.32f * s, 0.72f * s, -0.78f, 0.24f * s, -0.34f * s,
                            1.78f, 0.32f * s, -0.48f * s, 0.26f));

            // Basic 3: graceful skyward flourish releasing a bright dew orb
            case BASIC_3 -> triPhase(base, u, 0.15f, 0.48f,
                    new Rig(0.20f * s, 0.08f, -0.14f * s, 0.04f,
                            -0.88f, -0.08f * s, 0.18f * s, -0.64f, 0.26f * s, -0.10f * s,
                            1.22f, 0.08f * s, -0.16f * s, 0.16f),
                    new Rig(-0.18f * s, -0.08f, 0.14f * s, -0.12f,
                            -2.02f, 0.14f * s, 0.44f * s, -1.32f, 0.18f * s, -0.42f * s,
                            1.88f, 0.12f * s, 0.38f * s, 0.24f));

            // Q-Bud: crisp forward point catalyzing a spirit bud
            case Q_BUD -> triPhase(base, u, 0.14f, 0.46f,
                    new Rig(0.28f * s, 0.02f, -0.20f * s, 0f,
                            -1.18f, 0.12f * s, 0.30f * s, -0.78f, 0.34f * s, -0.08f * s,
                            1.42f, 0.10f * s, -0.16f * s, 0.14f),
                    new Rig(-0.36f * s, 0.11f, 0.28f * s, -0.02f,
                            -1.48f, -0.12f * s, 0.18f * s, -1.36f, 0.24f * s, -0.28f * s,
                            2.38f, -0.08f * s, 0.28f * s, 0.32f));

            // Q-Ally: graceful raised pour tipping dew toward an ally
            case Q_ALLY -> triPhase(base, u, 0.15f, 0.48f,
                    new Rig(0.22f * s, -0.02f, -0.16f * s, -0.04f,
                            -1.52f, 0.16f * s, 0.32f * s, -0.84f, 0.22f * s, -0.28f * s,
                            1.48f, 0.14f * s, -0.24f * s, 0.14f),
                    new Rig(-0.18f * s, 0.06f, 0.14f * s, -0.04f,
                            -1.82f, 0.10f * s, 0.42f * s, -1.42f, 0.18f * s, -0.36f * s,
                            2.24f, 0.10f * s, 0.48f * s, 0.24f));

            // Q-Self: embrace staff upright before the chest, nurturing self
            case Q_SELF -> triPhase(base, u, 0.16f, 0.52f,
                    new Rig(0.14f * s, 0.00f, -0.10f * s, 0f,
                            -1.26f, -0.12f * s, 0.12f * s, -0.76f, 0.30f * s, 0.04f * s,
                            1.36f, 0.08f * s, -0.14f * s, 0.10f),
                    new Rig(-0.10f * s, -0.04f, 0.10f * s, 0.05f,
                            -1.24f, -0.48f * s, -0.38f * s, -1.24f, 0.58f * s, 0.28f * s,
                            1.22f, -0.18f * s, -0.46f * s, 0.14f));

            // W Briar Seed: coil right-back -> sweeping forward whip-sling
            case W_SEED -> triPhase(base, u, 0.16f, 0.46f,
                    new Rig(0.46f * s, -0.05f, -0.34f * s, -0.04f,
                            -1.66f, 0.32f * s, 0.58f * s, -0.90f, 0.24f * s, -0.38f * s,
                            1.56f, 0.26f * s, -0.42f * s, 0.24f),
                    new Rig(-0.44f * s, 0.16f, 0.34f * s, 0.03f,
                            -1.32f, -0.32f * s, -0.22f * s, -0.26f, -0.28f * s, -0.48f * s,
                            2.44f, -0.20f * s, 0.46f * s, 0.38f));

            // E-A Aim: poised scouting hold, offhand sketching array circle
            case EA_AIM -> {
                float sway = (float) Math.sin(age * 0.18) * 0.04f;
                Rig hold = new Rig(
                        0.20f * s, 0.04f, -0.16f * s, 0.04f,
                        -1.26f + sway, 0.10f * s, 0.34f * s,
                        -1.22f - sway, 0.18f * s, -0.28f * s,
                        1.78f, 0.16f * s, -0.18f * s, 0.16f);
                yield base.lerp(hold, smooth(u));
            }

            // E-A Cast: lift & spin -> grounded vertical plant ("thud" of Heart Pill Array)
            case EA_CAST -> triPhase(base, u, 0.15f, 0.52f,
                    new Rig(0.24f * s, -0.05f, -0.18f * s, -0.06f,
                            -1.84f, 0.14f * s, 0.38f * s, -1.32f, 0.22f * s, -0.30f * s,
                            1.68f, 0.12f * s, 0.58f * s, 0.16f),
                    new Rig(-0.12f * s, 0.14f, 0.10f * s, 0.05f,
                            -0.88f, -0.14f * s, 0.24f * s, -1.10f, 0.28f * s, -0.42f * s,
                            1.02f, 0.04f * s, 0.08f * s, 0.32f));

            // E-B Ally: expansive arm sweep spinning a Life Thread toward ally
            case EB_ALLY -> triPhase(base, u, 0.15f, 0.52f,
                    new Rig(0.32f * s, 0.00f, -0.24f * s, 0f,
                            -1.34f, 0.22f * s, 0.44f * s, -0.82f, 0.32f * s, -0.12f * s,
                            1.50f, 0.18f * s, -0.24f * s, 0.16f),
                    new Rig(-0.26f * s, 0.05f, 0.20f * s, -0.02f,
                            -1.46f, 0.28f * s, 0.62f * s, -1.58f, 0.08f * s, -0.14f * s,
                            1.88f, 0.22f * s, 0.24f * s, 0.26f));

            // E-B Self: wrap silk thread around self with crossed protective arms
            case EB_SELF -> triPhase(base, u, 0.16f, 0.54f,
                    new Rig(0.20f * s, 0.00f, -0.14f * s, 0f,
                            -1.28f, 0.14f * s, 0.34f * s, -0.94f, 0.26f * s, -0.20f * s,
                            1.46f, 0.12f * s, -0.18f * s, 0.12f),
                    new Rig(-0.16f * s, 0.02f, 0.14f * s, 0.03f,
                            -1.18f, -0.46f * s, -0.42f * s, -1.32f, 0.58f * s, 0.30f * s,
                            1.22f, -0.20f * s, 0.42f * s, 0.18f));

            // E-B Tether sustained hold: serene open stance with offhand guiding the thread
            case EB_TETHER -> {
                float drift = (float) Math.sin(age * 0.16) * 0.05f;
                Rig hold = new Rig(
                        0.18f * s, 0.02f, -0.14f * s, 0f,
                        -1.26f + drift * 0.5f, 0.18f * s, 0.42f * s,
                        -1.42f - drift, 0.14f * s, -0.16f * s,
                        1.60f, 0.14f * s, -0.06f * s, 0.16f);
                yield base.lerp(hold, smooth(u));
            }

            // R-A Aim: elevated botanical invocation hold
            case RA_AIM -> {
                float lift = (float) Math.sin(age * 0.22) * 0.04f;
                Rig hold = new Rig(
                        0.24f * s, -0.05f, -0.18f * s, -0.08f,
                        -1.98f + lift, 0.18f * s, 0.46f * s,
                        -1.56f - lift, 0.22f * s, -0.42f * s,
                        1.80f, 0.14f * s, -0.22f * s, 0.22f);
                yield base.lerp(hold, smooth(u));
            }

            // R-A Phase 1 (Spring Grove): grand overhead windup -> deep grounded ceremonial staff plant
            case RA_CAST -> triPhase(base, u, 0.15f, 0.56f,
                    new Rig(0.32f * s, -0.08f, -0.22f * s, -0.12f,
                            -2.18f, 0.20f * s, 0.48f * s, -1.72f, 0.20f * s, -0.44f * s,
                            1.84f, 0.14f * s, 0.72f * s, 0.20f),
                    new Rig(-0.18f * s, 0.18f, 0.14f * s, 0.07f,
                            -0.82f, -0.12f * s, 0.34f * s, -0.42f, -0.18f * s, -0.58f * s,
                            1.05f, 0.04f * s, -0.06f * s, 0.40f));

            // R-A Recast (All-bud detonation): low gather -> expansive outward skyward eruption
            case RA_RECAST -> triPhase(base, u, 0.13f, 0.54f,
                    new Rig(0.18f * s, 0.10f, -0.14f * s, 0.06f,
                            -0.96f, -0.12f * s, 0.12f * s, -0.82f, 0.32f * s, -0.10f * s,
                            1.22f, 0.06f * s, -0.22f * s, 0.22f),
                    new Rig(-0.22f * s, -0.12f, 0.16f * s, -0.16f,
                            -2.15f, 0.26f * s, 0.66f * s, -1.92f, -0.22f * s, -0.60f * s,
                            1.78f, 0.20f * s, 0.88f * s, 0.32f));

            // R-B (Jade Canopy / Borrowed Life): heart-gather -> triumphant wide two-arm canopy aloft
            case RB_CAST -> triPhase(base, u, 0.16f, 0.60f,
                    new Rig(-0.12f * s, 0.06f, 0.10f * s, 0.06f,
                            -1.10f, -0.46f * s, -0.36f * s, -1.16f, 0.54f * s, 0.28f * s,
                            1.16f, -0.14f * s, -0.36f * s, 0.16f),
                    new Rig(0.14f * s, -0.12f, -0.12f * s, -0.18f,
                            -2.20f, 0.24f * s, 0.58f * s, -2.10f, -0.20f * s, -0.62f * s,
                            1.95f, 0.16f * s, 0.62f * s, 0.30f));
        };
    }

    private static Rig triPhase(Rig base, float u, float tAntic, float tHold, Rig antic, Rig peak) {
        if (u < tAntic) return base.lerp(antic, smooth(u / Math.max(0.01f, tAntic)));
        if (u < tHold) return antic.lerp(peak, smooth((u - tAntic) / Math.max(0.01f, tHold - tAntic)));
        return peak.lerp(base, smooth((u - tHold) / Math.max(0.01f, 1f - tHold)));
    }

    private static float smooth(float t) {
        float x = Math.clamp(t, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    /** Applies waist-pivoted skeletal stance with shoulder welding to {@link HumanoidModel}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (model == null || state == null || actor == null) return;
        if (state.isFallFlying || state.swimAmount > 0.1f || actor.isSleeping()) return;
        boolean leftHand = state.mainArm == HumanoidArm.LEFT;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = HerbStaffPoseTracker.sampleActor(actor, partial);
        Rig rig = sampleRig(snap, leftHand, state.ageInTicks);

        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = rig.bodyYaw;
        float bodyPitch = rig.bodyPitch * leanScale;
        model.body.yRot = bodyYaw;
        model.body.xRot = (state.isCrouching ? 0.48f : 0f) + bodyPitch;

        // Waist-pivoted torso (12 px height) & shoulder welding so torso/sleeves never detach during sprints/casts.
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;
        float waistDz = -12.0f * Mth.sin(bodyPitch) * ageScale;
        float waistDy = 12.0f * (1.0f - Mth.cos(bodyPitch)) * ageScale;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;
        model.head.yRot += rig.headYaw;
        model.head.xRot += rig.headPitch;

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = -Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy;
        model.leftArm.x = Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy;

        var main = leftHand ? model.leftArm : model.rightArm;
        var off = leftHand ? model.rightArm : model.leftArm;
        float walkWeight = snap.active() ? 0.06f : Math.clamp(state.walkAnimationSpeed * 0.50f, 0f, 0.42f);
        float walkOsc = Mth.cos(state.walkAnimationPos * 0.6662f) * walkWeight;

        main.xRot = rig.mainX + walkOsc * 0.35f;
        main.yRot = rig.mainY;
        main.zRot = rig.mainZ;

        if (actor.getOffhandItem().isEmpty()) {
            off.xRot = rig.offX - walkOsc * 0.45f;
            off.yRot = rig.offY;
            off.zRot = rig.offZ;
        }

        if (!state.isPassenger) {
            float stand = Math.clamp(1f - state.walkAnimationSpeed * 1.4f, 0f, 1f);
            float legBlend = snap.active() ? Math.max(stand, 0.68f) : stand * 0.72f;
            float sign = leftHand ? -1f : 1f;
            model.leftLeg.xRot += sign * rig.legBias * legBlend;
            model.rightLeg.xRot -= sign * rig.legBias * legBlend;
            model.leftLeg.zRot -= rig.legBias * 0.22f * legBlend;
            model.rightLeg.zRot += rig.legBias * 0.22f * legBlend;
        }
    }

    /**
     * Articulated wrist-mounted staff submission hooked by {@code ShuoHeldLightMixin}.
     * Keeps the grip centered inside the closed fist at anatomical perpendicular angles.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean submit(ArmedModel<?> model, ArmedEntityRenderState state,
                                 ItemStack item, HumanoidArm arm, PoseStack stack,
                                 SubmitNodeCollector collector, int light) {
        if (!ClientDataHolder.modEnabled() || !item.is(ModItems.QINGLUO_STAFF.get())) return false;
        if (!(state instanceof AvatarRenderState avatar)) return false;
        var level = Minecraft.getInstance().level;
        if (level == null) return false;
        var entity = HeroStage.actor(avatar);
        if (!(entity instanceof LivingEntity actor) || !actor.getMainHandItem().is(ModItems.QINGLUO_STAFF.get())) {
            return false;
        }
        if (arm != avatar.mainArm) return false;

        boolean leftHand = arm == HumanoidArm.LEFT;
        float partial = avatar.ageInTicks - (float) Math.floor(avatar.ageInTicks);
        Snapshot snap = HerbStaffPoseTracker.sampleActor(actor, partial);
        Rig rig = sampleRig(snap, leftHand, avatar.ageInTicks);
        float mainSign = leftHand ? -1f : 1f;

        stack.pushPose();
        try {
            ((ArmedModel) model).translateToHand(state, arm, stack);
            // Center shaft neatly inside the closed fist (player arm pivot -> hand center).
            stack.translate((mainSign * 0.25f) / 16.0f, 10.6f / 16.0f, -1.1f / 16.0f);
            // Apply wrist orientation in arm bone space: worldTilt = mainX + wristPitch.
            stack.mulPose(new Matrix4f()
                    .rotateX(rig.wristPitch)
                    .rotateY(rig.wristYaw)
                    .rotateZ(rig.wristRoll));
            // Map model +Y (crown) to bone -Y when wristPitch = 0.
            stack.scale(STAFF_WORLD_SCALE, -STAFF_WORLD_SCALE, -STAFF_WORLD_SCALE);
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
