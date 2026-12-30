package com.myriad.client.firstperson;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * Third-person full-body skeletal rig and custom held-weapon renderer for Yinzhe (殷蛰) with Qianya (千牙):
 * predator crouched ready stance, aerodynamic hunter sprint carry, expressive 4-hit combo,
 * distinct Q/W/E/R choreography, synchronized open-jaw swapping, and third-person living-chitin inspect.
 */
public final class QianyaHeldView {
    public record RigPose(
            float bodyYaw, float bodyPitch, float bodyRoll,
            float mainX, float mainY, float mainZ,
            float offX, float offY, float offZ,
            float stride,
            float wristPitch, float wristYaw, float wristRoll) {
        public static final RigPose IDLE = new RigPose(
                0.16f, 0.05f, -0.02f,
                -0.68f, 0.14f, 0.28f,
                -0.46f, 0.18f, -0.18f,
                0.14f,
                0.12f, 0.06f, 0.08f);

        public RigPose lerp(RigPose o, float k) {
            return new RigPose(
                    Mth.lerp(k, bodyYaw, o.bodyYaw),
                    Mth.lerp(k, bodyPitch, o.bodyPitch),
                    Mth.lerp(k, bodyRoll, o.bodyRoll),
                    Mth.lerp(k, mainX, o.mainX),
                    Mth.lerp(k, mainY, o.mainY),
                    Mth.lerp(k, mainZ, o.mainZ),
                    Mth.lerp(k, offX, o.offX),
                    Mth.lerp(k, offY, o.offY),
                    Mth.lerp(k, offZ, o.offZ),
                    Mth.lerp(k, stride, o.stride),
                    Mth.lerp(k, wristPitch, o.wristPitch),
                    Mth.lerp(k, wristYaw, o.wristYaw),
                    Mth.lerp(k, wristRoll, o.wristRoll));
        }
    }

    private QianyaHeldView() {}

    /**
     * Pure deterministic third-person rig sampler (right-hand authored) usable in both live
     * rendering and quantitative GameTests.
     */
    public static RigPose sampleRig(Move move, double t, double sprintWeight, double formWeight,
                                    double inspectU, float walkPos, float walkSpeed, float time, boolean reduced) {
        float breath = reduced ? 0f : (float) Math.sin(time * (formWeight > 0.5 ? 0.14f : 0.095f));
        float f = (float) Math.clamp(formWeight, 0.0, 1.0);
        float s = (float) Math.clamp(sprintWeight, 0.0, 1.0);

        // Predator ready baseline: chitin claw-arm poised forward-outward (clears ground & chest cleanly);
        // deepens into hunched prowler stance during full metamorphosis.
        RigPose ready = new RigPose(
                0.16f + 0.06f * f,
                0.05f + 0.10f * f + breath * 0.014f,
                -0.02f,
                -0.68f - 0.14f * f + breath * 0.03f,
                0.14f + 0.10f * f,
                0.28f + 0.14f * f,
                -0.46f - 0.22f * f - breath * 0.025f,
                0.18f - 0.16f * f,
                -0.18f - 0.16f * f,
                0.14f + 0.08f * f,
                0.12f + 0.06f * f,
                0.06f + 0.04f * f,
                0.08f + 0.06f * f);

        // Aerodynamic hunter sprint: torso pitched forward, chitin claw-arm swept cleanly back outside hip.
        float runWave = (float) Math.sin(walkPos * 0.6662f) * Math.min(1f, walkSpeed);
        RigPose sprint = new RigPose(
                0.10f - runWave * 0.08f,
                0.16f + 0.035f * f,
                -0.03f,
                0.50f + runWave * 0.14f,
                0.20f,
                0.44f,
                -0.55f - runWave * 0.34f,
                -0.14f,
                -0.22f,
                0.20f,
                -0.12f,
                0.06f,
                -0.08f);

        RigPose base = ready.lerp(sprint, s);

        // Subtle walking arm cadence when moving without sprinting or active combat move.
        if (walkSpeed > 0.02f && s < 0.95f && move == null && inspectU < 0.0) {
            float w = Math.min(1f, walkSpeed) * (1f - s);
            base = new RigPose(
                    base.bodyYaw + runWave * 0.06f * w,
                    base.bodyPitch + 0.05f * w,
                    base.bodyRoll,
                    base.mainX + runWave * 0.18f * w,
                    base.mainY,
                    base.mainZ + 0.04f * w,
                    base.offX - runWave * 0.34f * w,
                    base.offY,
                    base.offZ,
                    base.stride * (1f - 0.7f * w),
                    base.wristPitch + runWave * 0.08f * w,
                    base.wristYaw,
                    base.wristRoll);
        }

        if (move != null && t >= 0.0 && t < 1.0) {
            return sampleCombatMove(base, move, t);
        }
        if (inspectU >= 0.0 && inspectU <= 1.0) {
            float env = (float) (QianyaKinematics.smooth(Math.min(1.0, inspectU / 0.16))
                    * (1.0 - QianyaKinematics.smooth((inspectU - 0.82) / 0.18)));
            float look = (float) Math.sin(Math.PI * Math.clamp((inspectU - 0.16) / 0.68, 0.0, 1.0));
            // Bring Qianya inward in front of chest (negative rightArm.yRot = inward) with offhand cradling below.
            RigPose inspect = new RigPose(
                    -0.12f - 0.06f * look,
                    0.08f,
                    0.04f,
                    -1.22f - 0.06f * look,
                    -0.38f - 0.08f * look,
                    -0.10f,
                    -1.02f + 0.08f * look,
                    0.44f,
                    0.14f,
                    0.08f,
                    0.18f,
                    -0.42f - 0.16f * look,
                    0.34f);
            return base.lerp(inspect, env);
        }
        return base;
    }

    private static RigPose sampleCombatMove(RigPose base, Move move, double t) {
        double contact = switch (move) {
            case THIRD, NEEDLE -> 0.24;
            case FINAL, CLEAVE, LINE, BOUNDARY -> 0.30;
            case CLEAVE_READY, LINE_READY, FOLLOW_READY, RECAST_LIFT, DOME -> 0.55;
            default -> 0.26;
        };
        float wind = (float) QianyaKinematics.bell(Math.clamp(t / (contact * 1.05), 0.0, 1.0), 0.48);
        float strike = (float) (QianyaKinematics.snapOut((t - contact * 0.34) / (contact * 0.66))
                * (1.0 - QianyaKinematics.smooth((t - 0.64) / 0.36)));
        float env = (float) Math.sin(Math.PI * Math.clamp(t, 0.0, 1.0));

        // Note on PlayerModel signs for right main arm (+X = model left):
        //   bodyYaw > 0 twists right shoulder back (windup); bodyYaw < 0 drives right shoulder forward/left.
        //   rightArm.yRot > 0 abducts outward-right; rightArm.yRot < 0 sweeps inward across chest.
        //   leftArm.yRot > 0 sweeps inward across chest; leftArm.yRot < 0 abducts outward-left.
        return switch (move) {
            // 1st hit: right-outer windup -> crisp diagonal inward cross-cleave
            case FIRST -> new RigPose(
                    base.bodyYaw + 0.44f * wind - 0.76f * strike,
                    base.bodyPitch + 0.14f * strike,
                    base.bodyRoll + 0.08f * wind - 0.10f * strike,
                    -0.96f - 0.42f * wind - 0.26f * strike,
                    0.58f * wind - 1.04f * strike,
                    0.56f * wind - 0.30f * strike,
                    -0.44f + 0.34f * strike,
                    -0.28f * wind - 0.32f * strike,
                    -0.26f - 0.20f * strike,
                    0.28f * strike,
                    0.22f * strike,
                    0.28f * wind - 0.52f * strike,
                    0.64f * strike);
            // 2nd hit: low inward coil left -> rising outward backhand slash
            case SECOND -> new RigPose(
                    base.bodyYaw - 0.46f * wind + 0.74f * strike,
                    base.bodyPitch + 0.12f * wind - 0.14f * strike,
                    base.bodyRoll - 0.08f * wind + 0.10f * strike,
                    -0.44f + 0.20f * wind - 1.54f * strike,
                    -0.72f * wind + 0.88f * strike,
                    -0.32f * wind + 0.66f * strike,
                    -0.86f + 0.42f * strike,
                    0.26f * wind - 0.46f * strike,
                    -0.14f - 0.24f * strike,
                    0.26f * strike,
                    -0.28f * strike,
                    -0.38f * wind + 0.48f * strike,
                    -0.68f * strike);
            // 3rd hit & Q2: coiled draw -> deep forward lunging thrust
            case THIRD, NEEDLE -> {
                float boost = move == Move.NEEDLE ? 1.18f : 1.0f;
                yield new RigPose(
                        base.bodyYaw + 0.36f * wind - 0.48f * strike * boost,
                        base.bodyPitch + 0.28f * strike * boost,
                        base.bodyRoll - 0.06f * strike,
                        -0.62f + 0.42f * wind - 1.04f * strike * boost,
                        0.28f * wind - 0.16f * strike,
                        0.32f * wind - 0.14f * strike,
                        -0.48f + 0.86f * strike,
                        -0.32f * strike,
                        -0.38f * strike,
                        0.46f * strike * boost,
                        0.68f * strike * boost,
                        -0.10f * strike,
                        0.24f * strike);
            }
            // 4th hit: high raised open jaws -> fierce overhead predator bite slam
            case FINAL -> new RigPose(
                    base.bodyYaw + 0.26f * wind - 0.56f * strike,
                    base.bodyPitch - 0.20f * wind + 0.36f * strike,
                    base.bodyRoll - 0.08f * strike,
                    -0.78f - 1.66f * wind + 0.26f * strike,
                    0.34f * wind - 0.58f * strike,
                    0.52f * wind - 0.18f * strike,
                    -1.42f * wind - 0.24f * strike,
                    0.28f * wind - 0.42f * strike,
                    -0.36f * wind - 0.22f * strike,
                    0.42f * strike,
                    -0.46f * wind + 0.78f * strike,
                    -0.24f * strike,
                    0.42f * strike);
            // Q1 Rend windup: dramatic wide outer-right coil
            case CLEAVE_READY -> new RigPose(
                    base.bodyYaw + 0.68f * wind,
                    base.bodyPitch + 0.14f * wind,
                    0.10f * wind,
                    -1.26f - 0.32f * wind,
                    0.78f * wind,
                    0.76f * wind,
                    -0.86f * wind - 0.32f,
                    0.46f * wind,
                    -0.24f * wind,
                    0.24f * wind,
                    0.18f * wind,
                    0.42f * wind,
                    0.34f * wind);
            // Q1 Rend wide sweeping arc across front
            case CLEAVE -> new RigPose(
                    base.bodyYaw + 0.58f * wind - 1.16f * strike,
                    base.bodyPitch + 0.22f * strike,
                    0.08f * wind - 0.14f * strike,
                    -1.20f - 0.24f * wind - 0.28f * strike,
                    0.72f * wind - 1.38f * strike,
                    0.72f * wind - 0.34f * strike,
                    -0.90f + 0.68f * strike,
                    0.42f * wind - 0.62f * strike,
                    -0.22f - 0.38f * strike,
                    0.42f * strike,
                    0.24f * strike,
                    0.36f * wind - 0.72f * strike,
                    0.96f * strike);
            // W Command hold: offhand extended forward weaving silk sigils, main arm coiled
            case FOLLOW_READY -> {
                float hold = (float) QianyaKinematics.smooth(Math.min(1.0, t * 2.4));
                yield new RigPose(
                        base.bodyYaw - 0.26f * hold,
                        base.bodyPitch + 0.08f * hold,
                        -0.04f * hold,
                        -1.02f * hold - 0.28f,
                        -0.22f * hold,
                        0.44f * hold,
                        -1.56f * hold - 0.20f,
                        0.16f * hold,
                        -0.16f * hold,
                        0.22f * hold,
                        0.24f * hold,
                        -0.30f * hold,
                        -0.24f * hold);
            }
            // W Command hold-hook: whip cast forward -> lean back and rip enemy inward
            case PURSUE -> {
                float cast = (float) QianyaKinematics.bell(Math.clamp(t / 0.46, 0.0, 1.0), 0.45);
                float yank = (float) QianyaKinematics.bell(Math.clamp((t - 0.34) / 0.66, 0.0, 1.0), 0.34);
                yield new RigPose(
                        base.bodyYaw - 0.34f * cast + 0.56f * yank,
                        base.bodyPitch + 0.24f * cast - 0.22f * yank,
                        -0.08f * cast + 0.10f * yank,
                        -1.58f * cast - 0.64f * yank - 0.32f,
                        -0.16f * cast + 0.52f * yank,
                        0.12f * cast + 0.64f * yank,
                        -1.64f * cast - 0.90f * yank - 0.20f,
                        0.12f * cast - 0.54f * yank,
                        -0.16f * cast - 0.36f * yank,
                        0.36f * cast - 0.24f * yank,
                        0.52f * cast - 0.34f * yank,
                        -0.28f * cast + 0.44f * yank,
                        -0.22f * cast + 0.48f * yank);
            }
            // W Command quick drain / transfer: offhand claws inward toward heart
            case ECHO -> new RigPose(
                    base.bodyYaw - 0.24f * wind + 0.34f * strike,
                    base.bodyPitch + 0.06f * wind - 0.10f * strike,
                    0.06f * strike,
                    -0.92f - 0.24f * strike,
                    -0.32f * strike,
                    0.34f * wind - 0.20f * strike,
                    -1.44f * wind - 0.72f * strike - 0.20f,
                    0.16f * wind + 0.72f * strike,
                    -0.14f * wind + 0.22f * strike,
                    0.18f * strike,
                    -0.18f * strike,
                    -0.34f * strike,
                    -0.42f * strike);
            // E1 Pounce: deep predatory dive forward with both arms raking
            case STEP -> new RigPose(
                    base.bodyYaw - 0.22f * strike,
                    0.46f * strike + 0.12f * wind,
                    -0.06f * strike,
                    -1.74f * strike - 0.42f,
                    -0.34f * strike,
                    0.32f * wind + 0.28f * strike,
                    -1.52f * strike - 0.34f,
                    0.28f * strike,
                    -0.36f * strike,
                    0.52f * strike,
                    0.56f * strike,
                    -0.16f * strike,
                    0.38f * strike);
            // E2 Molt: crossed-arm carapace guard brace directly in front of chest
            case DOME -> new RigPose(
                    base.bodyYaw - 0.14f * env,
                    0.18f * env,
                    0f,
                    -1.36f * env - 0.28f,
                    -0.72f * env,
                    -0.20f * env,
                    -1.30f * env - 0.24f,
                    0.70f * env,
                    0.22f * env,
                    0.16f * env,
                    0.32f * env,
                    -0.78f * env,
                    -0.92f * env);
            // E2 Molt shatter/cleanse: fling arms wide outward
            case CLOSE_FIELD -> new RigPose(
                    base.bodyYaw + 0.20f * strike,
                    -0.16f * strike,
                    0f,
                    -1.24f * wind - 0.78f * strike - 0.20f,
                    -0.62f * wind + 0.76f * strike,
                    -0.18f * wind + 0.94f * strike,
                    -1.18f * wind - 0.72f * strike - 0.20f,
                    0.58f * wind - 0.72f * strike,
                    0.18f * wind - 0.92f * strike,
                    0.26f * strike,
                    -0.18f * strike,
                    0.46f * strike,
                    0.52f * strike);
            // R1 Devour windup: offhand locking host ahead, main blade raised coiled
            case LINE_READY -> new RigPose(
                    base.bodyYaw - 0.34f * wind,
                    0.06f * wind,
                    0.06f * wind,
                    -1.78f * wind - 0.32f,
                    0.32f * wind,
                    0.48f * wind,
                    -1.66f * wind - 0.20f,
                    0.12f * wind,
                    -0.24f * wind,
                    0.28f * wind,
                    -0.28f * wind,
                    -0.22f * wind,
                    -0.24f * wind);
            // R1 Devour rupture: explosive double-arm tear wide open & chest thrust
            case LINE -> new RigPose(
                    base.bodyYaw - 0.32f * wind + 0.44f * strike,
                    -0.22f * strike + 0.10f * wind,
                    -0.08f * strike,
                    -1.72f * wind - 1.08f * strike - 0.28f,
                    0.28f * wind + 0.68f * strike,
                    0.44f * wind + 0.96f * strike,
                    -1.60f * wind - 1.02f * strike - 0.20f,
                    0.10f * wind - 0.68f * strike,
                    -0.22f * wind - 0.94f * strike,
                    0.42f * strike,
                    0.42f * strike,
                    0.36f * strike,
                    0.68f * strike);
            // R2 Sovereign Hive invocation windup: arms raised heavenward summoning Royal Gu King
            case RECAST_LIFT -> new RigPose(
                    0f,
                    -0.24f * env,
                    0f,
                    -2.56f * env - 0.24f,
                    0.18f * env,
                    0.42f * env,
                    -2.44f * env - 0.20f,
                    -0.18f * env,
                    -0.42f * env,
                    0.18f * env,
                    -0.46f * env,
                    -0.16f * env,
                    -0.28f * env);
            // R2 Sovereign Hive eruption: roaring downward wide flare into full metamorphosis
            case BOUNDARY -> new RigPose(
                    0f,
                    -0.26f * wind + 0.24f * strike,
                    0f,
                    -2.42f * wind - 0.92f * strike - 0.25f,
                    0.18f * wind + 0.68f * strike,
                    0.46f * wind + 1.06f * strike,
                    -2.30f * wind - 0.88f * strike - 0.20f,
                    -0.18f * wind - 0.68f * strike,
                    -0.46f * wind - 1.06f * strike,
                    0.44f * strike,
                    -0.32f * wind + 0.48f * strike,
                    0.28f * strike,
                    0.56f * strike);
            default -> base;
        };
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor == null || !actor.isAlive() || actor.isSpectator()
                || !actor.getMainHandItem().is(ModItems.QIANYA.get())) {
            return;
        }
        if (state.isFallFlying || state.swimAmount > 0.1f) return;

        var track = QianyaPoseTracker.getOrCreate(actor);
        double now = state.ageInTicks;
        boolean transformed = QianyaPoseTracker.isTransformed(actor);
        boolean sprinting = actor.isSprinting() && !track.moveActive(now);
        track.stepWeights(now, sprinting, transformed);

        Move move = track.moveActive(now) ? track.move : null;
        double moveT = move != null ? track.rawProgress(now) : -1.0;
        double inspectU = move == null ? track.inspectProgress(now) : -1.0;
        if (sprinting) inspectU = -1.0;

        boolean reduced = LobbyClient.reducedMotion();
        RigPose raw = sampleRig(move, moveT, track.sprintWeight, track.formWeight, inspectU,
                state.walkAnimationPos, state.walkAnimationSpeed, state.ageInTicks, reduced);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float sign = left ? -1f : 1f;

        float crouchXRot = state.isCrouching ? 0.48f : 0f;
        float leanScale = state.isCrouching ? 0.42f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = raw.bodyYaw * sign;
        float bodyPitch = raw.bodyPitch * leanScale;
        float bodyRoll = raw.bodyRoll * sign * leanScale;

        model.body.yRot = bodyYaw;
        model.body.xRot = crouchXRot + bodyPitch;
        model.body.zRot = bodyRoll;

        // Waist-pivoted torso shift (exact 12 px height) keeping hip seam closed and shoulders welded to torso.
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;
        float waistDz = -12.0f * Mth.sin(bodyPitch) * ageScale;
        float waistDy = 12.0f * (1.0f - Mth.cos(bodyPitch)) * ageScale;
        float waistDx = 12.0f * Mth.sin(bodyRoll) * ageScale;

        model.body.x = waistDx;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;
        model.head.x = waistDx;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;
        model.head.yRot -= bodyYaw * 0.48f;
        if (inspectU >= 0.0 && inspectU <= 1.0) {
            float env = (float) QianyaKinematics.bell(inspectU, 0.50);
            model.head.xRot += 0.24f * env;
            model.head.yRot += sign * 0.14f * env;
        }

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + Mth.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - Mth.sin(bodyRoll) * 5.0f * ageScale;

        var main = left ? model.leftArm : model.rightArm;
        var off = left ? model.rightArm : model.leftArm;

        main.xRot = raw.mainX;
        main.yRot = raw.mainY * sign;
        main.zRot = raw.mainZ * sign;

        if (actor.getOffhandItem().isEmpty()) {
            off.xRot = raw.offX;
            off.yRot = raw.offY * sign;
            off.zRot = raw.offZ * sign;
        }

        if (!state.isPassenger) {
            float stand = Math.clamp(1f - state.walkAnimationSpeed * 1.4f, 0f, 1f);
            float combatBlend = move != null ? Math.max(stand, 0.72f) : stand;
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (sign * raw.stride * 0.34f - bodyPitch * 0.18f);
                model.leftLeg.xRot += combatBlend * (-sign * raw.stride * 0.34f + bodyPitch * 0.14f);
                model.rightLeg.yRot += combatBlend * bodyYaw * 0.26f;
                model.leftLeg.yRot += combatBlend * bodyYaw * 0.26f;
            }
        }
    }

    /**
     * Custom third-person Qianya submission replacing static ItemInHandLayer:
     * aligns weapon wrist orientation with combat/sprint/inspect rigs, swaps dynamically to
     * {@code qianya_open} when jaws open, and renders the emerging baby Gu beetle during inspect.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean submit(
            ArmedModel model,
            ArmedEntityRenderState state,
            ItemStack item,
            HumanoidArm arm,
            PoseStack stack,
            SubmitNodeCollector collector,
            int light) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || arm != state.mainArm || !item.is(ModItems.QIANYA.get())
                || !(state instanceof AvatarRenderState avatar)
                || !(HeroStage.actor(avatar) instanceof LivingEntity actor)) {
            return false;
        }
        if (state.isInvisible || avatar.isSpectator
                || (actor != mc.player && !HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id))) {
            return true;
        }

        var track = QianyaPoseTracker.getOrCreate(actor);
        double now = state.ageInTicks;
        boolean transformed = QianyaPoseTracker.isTransformed(actor);
        boolean sprinting = actor.isSprinting() && !track.moveActive(now);
        Move move = track.moveActive(now) ? track.move : null;
        double moveT = move != null ? track.rawProgress(now) : -1.0;
        double inspectU = move == null && !sprinting ? track.inspectProgress(now) : -1.0;
        boolean reduced = LobbyClient.reducedMotion();

        RigPose rig = sampleRig(move, moveT, track.sprintWeight, track.formWeight, inspectU,
                state.walkAnimationPos, state.walkAnimationSpeed, state.ageInTicks, reduced);

        boolean left = arm == HumanoidArm.LEFT;
        float sign = left ? -1f : 1f;
        boolean jawsOpen = track.jawsOpen(now, transformed);
        boolean slim = actor instanceof net.minecraft.client.player.AbstractClientPlayer ap
                && ap.getSkin().model() == net.minecraft.world.entity.player.PlayerModelType.SLIM;

        stack.pushPose();
        try {
            model.translateToHand(state, arm, stack);
            // Qianya IS Yinzhe's transformed chitin forearm & living claw-hand (not a gripped weapon):
            // center directly on the lower forearm axis (+Y down the arm), seamlessly emerging from the
            // upper sleeve (y = 4.2 px), encasing the entire wrist/hand (y = 10.4 px), and extending the
            // twin mandibles straight forward along +Y_bone with only subtle organic carpal flex.
            float armCenterX = (left ? 1f : -1f) * (slim ? 0.5f : 1.0f) / 16.0f;
            stack.translate(armCenterX, 8.15f / 16.0f, 0.0f);

            // Subtle organic carpal flex (strictly bounded so the claw stays unified with the forearm).
            float flexPitch = Math.clamp(rig.wristPitch * 0.16f, -0.18f, 0.18f);
            float flexYaw = Math.clamp(rig.wristYaw * 0.18f, -0.20f, 0.20f);
            float flexRoll = Math.clamp(rig.wristRoll * 0.20f, -0.22f, 0.22f);
            stack.rotate(Axis.XP.rotation(flexPitch));
            stack.rotate(Axis.YP.rotation(sign * (Mth.HALF_PI + flexYaw)));
            stack.rotate(Axis.ZP.rotation(sign * flexRoll));

            // Positive-determinant forearm-collinear scale: model +Y extends along bone +Y (down arm);
            // Z scale sheaths the full 4 px wide (or 3 px slim) hand cleanly with zero skin z-fighting.
            float sx = 0.92f;
            float sy = 0.86f;
            float sz = slim ? 0.98f : 1.14f;
            stack.scale(sx, sy, sz);

            ItemStack mesh = item.copy();
            if (jawsOpen) {
                mesh.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:qianya_open"));
            }
            ClientItemRenderer.submit(actor, mesh, ItemDisplayContext.NONE, stack, collector, light);

            // Render crawling baby Gu beetle directly inside Qianya's open jaw channel during inspect.
            if (inspectU > 0.22 && inspectU < 0.82 && mc.player.distanceToSqr(actor) <= 24.0 * 24.0) {
                var bug = QianyaKinematics.sampleInspectBug(inspectU, reduced);
                if (bug.visible()) {
                    stack.pushPose();
                    try {
                        stack.translate(bug.localOffset().x * sign, bug.localOffset().y, bug.localOffset().z);
                        stack.rotate(Axis.YP.rotation(bug.yawRad() * sign));
                        stack.rotate(Axis.XP.rotation(bug.pitchRad()));
                        stack.rotate(Axis.ZP.rotation(bug.rollRad() * sign));
                        stack.scale(bug.scale(), bug.scale(), bug.scale());
                        ItemStack bugMesh = item.copy();
                        bugMesh.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:yinzhe_garb_child"));
                        ClientItemRenderer.submit(actor, bugMesh, ItemDisplayContext.NONE, stack, collector, light);
                    } finally {
                        stack.popPose();
                    }
                }
            }
        } finally {
            stack.popPose();
        }
        return true;
    }
}
