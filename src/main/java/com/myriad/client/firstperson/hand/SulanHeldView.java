package com.myriad.client.firstperson.hand;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person swordsmanship skeleton rig, torso-shoulder pivot coupling, held blade matrix, and toggleable Sulan cosmetics.
 * Uses multi-phase keyframe tracks (windup -> burst -> overshoot -> smooth recovery) so every cut and skill sweeps
 * along a clean directional arc with zero vanilla punch jitter, zero shoulder detachment, and zero self-clipping.
 */
public final class SulanHeldView {
    public static final float BLADE_SCALE = 0.82f;
    private static final float BASE_RX = (float) Math.toRadians(-27.0);
    private static final float BASE_RZ = (float) Math.toRadians(16.0);

    /** Right-hand authored third-person bone & wrist state; left-hand mirrors lateral axes cleanly. */
    private record RigPose(
            float bodyY, float bodyX, float bodyZ,
            float mainX, float mainY, float mainZ,
            float freeX, float freeY, float freeZ,
            float wristX, float wristY, float wristZ,
            float stride) {
        RigPose lerp(RigPose o, float t) {
            float c = Math.clamp(t, 0f, 1f);
            return new RigPose(
                    mix(bodyY, o.bodyY, c), mix(bodyX, o.bodyX, c), mix(bodyZ, o.bodyZ, c),
                    mix(mainX, o.mainX, c), mix(mainY, o.mainY, c), mix(mainZ, o.mainZ, c),
                    mix(freeX, o.freeX, c), mix(freeY, o.freeY, c), mix(freeZ, o.freeZ, c),
                    mix(wristX, o.wristX, c), mix(wristY, o.wristY, c), mix(wristZ, o.wristZ, c),
                    mix(stride, o.stride, c));
        }

        private static float mix(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private record Keyframe(float u, RigPose pose) {}

    // Low forward-right light-sword guard (~40 deg below horizontal, ~30 deg right of forward, never horizontal-poke).
    private static final RigPose IDLE = rp(
            0.16f, 0.02f, 0.00f,
            -0.30f, 0.10f, 0.20f,
            -0.16f, -0.14f, -0.16f,
            0.00f, 0.00f, 0.00f, 0.08f);

    // Aerodynamic forward-leaning run with blade swept back outside the right hip (zero leg clipping).
    private static final RigPose RUN = rp(
            0.24f, 0.24f, 0.00f,
            0.84f, 0.18f, 0.34f,
            -0.36f, -0.18f, -0.22f,
            0.34f, 0.00f, 0.14f, 0.00f);

    // Airy core-only wind-draw guard while Returning Wind Blade is in flight.
    private static final RigPose BOOMERANG_HOLD_RIG = rp(
            0.18f, 0.05f, 0.00f,
            -0.78f, 0.14f, 0.24f,
            -0.32f, -0.20f, -0.22f,
            0.12f, 0.00f, 0.06f, 0.12f);

    // Basic 3-cut combo: directional arcs matching 1st-person (upper-right->lower-left, lower-left->upper-right, wide sweep).
    private static final Keyframe[] TRACK_CUT1 = {
            kf(0.20f, rp(0.36f, 0.06f, 0.02f, -1.96f, 0.34f, 0.56f, -0.42f, -0.26f, -0.24f, 0.35f, 0.00f, 0.15f, -0.12f)),
            kf(0.38f, rp(-0.10f, 0.14f, -0.02f, -1.16f, -0.06f, 0.26f, -0.22f, -0.16f, -0.32f, 0.22f, 0.15f, 0.05f, 0.24f)),
            kf(0.56f, rp(-0.48f, 0.16f, -0.03f, -0.62f, -0.78f, 0.20f, 0.34f, -0.18f, -0.34f, -0.10f, 0.28f, -0.10f, 0.32f)),
            kf(0.70f, rp(-0.50f, 0.15f, -0.03f, -0.56f, -0.82f, 0.22f, 0.30f, -0.16f, -0.30f, -0.12f, 0.24f, -0.08f, 0.28f))
    };

    private static final Keyframe[] TRACK_CUT2 = {
            kf(0.18f, rp(-0.46f, 0.14f, -0.02f, -0.64f, -0.76f, 0.22f, 0.26f, -0.16f, -0.30f, -0.10f, 0.22f, -0.08f, -0.22f)),
            kf(0.38f, rp(0.04f, 0.10f, 0.00f, -1.24f, 0.02f, 0.30f, -0.18f, -0.22f, -0.28f, 0.25f, -0.15f, 0.05f, 0.16f)),
            kf(0.56f, rp(0.46f, 0.04f, 0.03f, -1.92f, 0.42f, 0.56f, -0.46f, -0.24f, -0.32f, 0.35f, -0.10f, 0.16f, 0.26f)),
            kf(0.70f, rp(0.50f, 0.03f, 0.03f, -1.96f, 0.46f, 0.58f, -0.44f, -0.22f, -0.30f, 0.36f, -0.08f, 0.18f, 0.22f))
    };

    private static final Keyframe[] TRACK_CUT3 = {
            kf(0.20f, rp(0.76f, 0.08f, 0.03f, -1.42f, 0.88f, 0.56f, -0.68f, -0.22f, -0.34f, 0.48f, 0.15f, 0.48f, -0.22f)),
            kf(0.40f, rp(-0.10f, 0.14f, -0.02f, -1.52f, 0.00f, 0.30f, -0.18f, -0.24f, -0.38f, 0.52f, 0.10f, 0.44f, 0.36f)),
            kf(0.58f, rp(-0.80f, 0.14f, -0.04f, -1.46f, -0.96f, 0.24f, 0.52f, -0.22f, -0.44f, 0.50f, 0.18f, 0.34f, 0.42f)),
            kf(0.72f, rp(-0.82f, 0.13f, -0.04f, -1.42f, -1.00f, 0.26f, 0.46f, -0.20f, -0.38f, 0.48f, 0.15f, 0.30f, 0.34f))
    };

    // Empowered basics: PA forward lunge thrust-flick & PB deep heavy diagonal cleave.
    private static final Keyframe[] TRACK_EMPOWER_PA = {
            kf(0.20f, rp(0.44f, 0.22f, 0.02f, -0.40f, 0.36f, 0.36f, -0.92f, -0.12f, -0.20f, 0.10f, 0.00f, 0.10f, -0.24f)),
            kf(0.40f, rp(-0.36f, 0.32f, -0.02f, -1.36f, -0.06f, 0.16f, 0.56f, -0.20f, -0.38f, 0.42f, 0.00f, -0.05f, 0.48f)),
            kf(0.62f, rp(-0.42f, 0.24f, -0.03f, -1.62f, -0.32f, 0.30f, 0.48f, -0.20f, -0.36f, 0.25f, 0.10f, 0.10f, 0.42f)),
            kf(0.74f, rp(-0.36f, 0.18f, -0.02f, -1.32f, -0.22f, 0.28f, 0.30f, -0.16f, -0.28f, 0.16f, 0.06f, 0.08f, 0.30f))
    };

    private static final Keyframe[] TRACK_EMPOWER_PB = {
            kf(0.20f, rp(0.52f, 0.10f, 0.04f, -2.06f, 0.42f, 0.62f, -0.62f, -0.24f, -0.36f, 0.38f, 0.05f, 0.20f, -0.22f)),
            kf(0.38f, rp(-0.12f, 0.22f, -0.02f, -1.20f, -0.04f, 0.26f, -0.18f, -0.22f, -0.34f, 0.28f, 0.15f, 0.05f, 0.34f)),
            kf(0.56f, rp(-0.54f, 0.24f, -0.04f, -0.58f, -0.66f, 0.18f, 0.46f, -0.22f, -0.40f, -0.18f, 0.25f, -0.10f, 0.44f)),
            kf(0.72f, rp(-0.56f, 0.22f, -0.04f, -0.52f, -0.68f, 0.20f, 0.38f, -0.20f, -0.36f, -0.20f, 0.22f, -0.08f, 0.38f))
    };

    // Q: 3-stage Gale Thrust (1=forward lunge thrust, 2=side slice, 3=cross-wing spin slash) — never belly-hug!
    private static final Keyframe[] TRACK_DASH1 = {
            kf(0.18f, rp(0.20f, 0.38f, 0.00f, -1.32f, 0.04f, 0.18f, 0.70f, -0.20f, -0.34f, 0.42f, 0.00f, 0.00f, 0.54f)),
            kf(0.84f, rp(0.20f, 0.38f, 0.00f, -1.32f, 0.04f, 0.18f, 0.70f, -0.20f, -0.34f, 0.42f, 0.00f, 0.00f, 0.54f))
    };

    private static final Keyframe[] TRACK_DASH2 = {
            kf(0.18f, rp(-0.42f, 0.32f, -0.03f, -1.16f, 0.52f, 0.58f, -0.56f, -0.30f, -0.44f, 0.45f, 0.20f, 0.38f, 0.46f)),
            kf(0.84f, rp(-0.42f, 0.32f, -0.03f, -1.16f, 0.52f, 0.58f, -0.56f, -0.30f, -0.44f, 0.45f, 0.20f, 0.38f, 0.46f))
    };

    private static final Keyframe[] TRACK_DASH3 = {
            kf(0.25f, rp(0.54f, 0.22f, 0.03f, -1.18f, 0.66f, 0.68f, -0.82f, -0.36f, -0.56f, 0.42f, 0.15f, 0.35f, -0.20f)),
            kf(0.65f, rp(-0.52f, 0.26f, -0.04f, -1.12f, -0.66f, 0.26f, -0.68f, -0.42f, -0.62f, 0.42f, 0.20f, 0.15f, 0.50f))
    };

    private static final Keyframe[] TRACK_DASH_FINISH = {
            kf(0.22f, rp(-0.34f, 0.20f, -0.02f, -0.78f, -0.36f, 0.24f, 0.26f, -0.18f, -0.28f, 0.14f, 0.12f, 0.04f, 0.34f)),
            kf(0.52f, rp(-0.12f, 0.10f, 0.00f, -0.46f, -0.10f, 0.20f, 0.04f, -0.14f, -0.20f, 0.06f, 0.04f, 0.02f, 0.18f))
    };

    // W: Spirit Wind Throw — crisp arm draw & forward wrist fling (never standing idle!).
    private static final Keyframe[] TRACK_THROW = {
            kf(0.20f, rp(0.46f, 0.06f, 0.02f, -1.94f, 0.34f, 0.48f, -1.02f, -0.16f, -0.22f, 0.30f, 0.00f, 0.12f, -0.14f)),
            kf(0.42f, rp(-0.30f, 0.18f, -0.02f, -1.34f, -0.10f, 0.18f, 0.32f, -0.20f, -0.30f, 0.46f, 0.00f, 0.00f, 0.30f)),
            kf(0.62f, rp(-0.28f, 0.16f, -0.02f, -1.24f, -0.14f, 0.20f, 0.24f, -0.18f, -0.26f, 0.38f, 0.00f, 0.02f, 0.26f))
    };

    // E-A: Wind Wall — low-left gather into wide sweeping right screen pull.
    private static final Keyframe[] TRACK_WALL = {
            kf(0.20f, rp(-0.42f, 0.14f, -0.02f, -0.82f, -0.58f, 0.22f, -0.52f, -0.28f, -0.24f, 0.10f, 0.15f, -0.10f, -0.16f)),
            kf(0.44f, rp(0.06f, 0.10f, 0.00f, -1.24f, 0.06f, 0.34f, -0.78f, -0.36f, -0.38f, 0.42f, 0.00f, 0.25f, 0.18f)),
            kf(0.64f, rp(0.52f, 0.06f, 0.03f, -1.22f, 0.64f, 0.56f, -0.94f, -0.44f, -0.54f, 0.42f, 0.00f, 0.32f, 0.26f))
    };

    // E-B: Returning Wind Blade — smooth side fling (no stiff 135-deg back twist), catch recoil vs light dissipate shake.
    private static final Keyframe[] TRACK_BOOMERANG = {
            kf(0.20f, rp(0.52f, 0.08f, 0.03f, -1.18f, 0.66f, 0.58f, -0.54f, -0.22f, -0.30f, 0.40f, 0.10f, 0.32f, -0.18f)),
            kf(0.44f, rp(-0.36f, 0.16f, -0.03f, -1.26f, -0.46f, 0.26f, 0.32f, -0.20f, -0.34f, 0.42f, 0.15f, 0.15f, 0.30f)),
            kf(0.72f, rp(-0.18f, 0.10f, -0.01f, -0.92f, -0.16f, 0.24f, -0.10f, -0.16f, -0.24f, 0.24f, 0.05f, 0.08f, 0.20f))
    };

    private static final Keyframe[] TRACK_BOOMERANG_CATCH = {
            kf(0.18f, rp(0.04f, 0.08f, 0.00f, -1.18f, 0.06f, 0.22f, -0.28f, -0.18f, -0.24f, 0.22f, 0.00f, 0.06f, 0.16f)),
            kf(0.42f, rp(0.32f, 0.04f, 0.02f, -0.56f, 0.26f, 0.30f, -0.18f, -0.16f, -0.22f, 0.02f, -0.08f, 0.12f, -0.08f)),
            kf(0.68f, rp(0.22f, 0.03f, 0.01f, -0.36f, 0.16f, 0.22f, -0.16f, -0.14f, -0.18f, 0.00f, 0.00f, 0.06f, 0.04f))
    };

    private static final Keyframe[] TRACK_BOOMERANG_DISSIPATE = {
            kf(0.24f, rp(0.14f, 0.03f, 0.00f, -0.66f, 0.20f, 0.28f, -0.20f, -0.14f, -0.18f, 0.08f, 0.06f, 0.16f, 0.06f)),
            kf(0.50f, rp(0.20f, 0.03f, 0.00f, -0.52f, 0.04f, 0.22f, -0.18f, -0.14f, -0.18f, 0.04f, -0.06f, 0.04f, 0.08f))
    };

    // R-A: Thousand Wind Dash — crouched coil windup, low streamlined dash (no T-pose), planned-final-eye spin-sheathe vs clean stop.
    private static final Keyframe[] TRACK_WINDUP = {
            kf(0.25f, rp(0.38f, 0.30f, 0.02f, -0.36f, 0.28f, 0.32f, -0.72f, -0.28f, -0.22f, 0.08f, 0.00f, 0.10f, 0.26f)),
            kf(0.85f, rp(0.44f, 0.34f, 0.02f, -0.28f, 0.32f, 0.36f, -0.80f, -0.32f, -0.20f, 0.06f, 0.00f, 0.12f, 0.30f))
    };

    private static final Keyframe[] TRACK_ULT_DASH = {
            // Swept-out waypoint prevents the tip from dipping toward the ground while folding back.
            kf(0.10f, rp(0.24f, 0.30f, 0.02f, 0.32f, 0.24f, 0.56f, 0.20f, -0.20f, -0.38f, 0.24f, 0.00f, 0.22f, 0.42f)),
            kf(0.22f, rp(0.26f, 0.44f, 0.02f, 0.80f, 0.22f, 0.46f, 0.56f, -0.22f, -0.40f, 0.36f, 0.00f, 0.16f, 0.56f)),
            kf(0.82f, rp(0.26f, 0.44f, 0.02f, 0.80f, 0.22f, 0.46f, 0.56f, -0.22f, -0.40f, 0.36f, 0.00f, 0.16f, 0.56f)),
            kf(0.92f, rp(0.22f, 0.24f, 0.01f, 0.30f, 0.22f, 0.54f, 0.16f, -0.18f, -0.32f, 0.22f, 0.00f, 0.20f, 0.30f))
    };

    private static final Keyframe[] TRACK_ULT_FINISH = {
            // Crisp planned-final-eye spin-sheathe freeze (zero acrobatic flip!).
            kf(0.20f, rp(-0.50f, 0.18f, -0.03f, -1.14f, -0.60f, 0.28f, 0.38f, -0.22f, -0.36f, 0.40f, 0.15f, 0.18f, 0.36f)),
            kf(0.50f, rp(0.46f, 0.06f, 0.02f, -0.64f, 0.38f, 0.40f, 0.22f, -0.24f, -0.32f, 0.18f, 0.00f, 0.16f, 0.24f)),
            kf(0.74f, rp(0.46f, 0.06f, 0.02f, -0.64f, 0.38f, 0.40f, 0.22f, -0.24f, -0.32f, 0.18f, 0.00f, 0.16f, 0.24f))
    };

    private static final Keyframe[] TRACK_ULT_STOP = {
            kf(0.26f, rp(0.24f, 0.18f, 0.01f, -0.48f, 0.18f, 0.28f, 0.18f, -0.16f, -0.26f, 0.10f, 0.00f, 0.08f, 0.26f)),
            kf(0.58f, rp(0.18f, 0.08f, 0.00f, -0.32f, 0.12f, 0.22f, -0.06f, -0.14f, -0.20f, 0.04f, 0.00f, 0.04f, 0.14f))
    };

    // R-B: Wind Domain — clear bilateral outward push on open; flare-out then below-chest centripetal close on collapse (strict head/neck clearance).
    private static final Keyframe[] TRACK_DOMAIN = {
            kf(0.20f, rp(0.06f, 0.12f, 0.00f, -0.82f, -0.22f, 0.24f, -0.82f, 0.22f, -0.24f, 0.10f, 0.00f, 0.05f, 0.12f)),
            kf(0.48f, rp(0.22f, 0.08f, 0.00f, -1.18f, 0.64f, 0.72f, -1.14f, -0.60f, -0.68f, 0.36f, 0.00f, 0.28f, 0.20f)),
            kf(0.70f, rp(0.22f, 0.08f, 0.00f, -1.14f, 0.60f, 0.68f, -1.10f, -0.56f, -0.64f, 0.34f, 0.00f, 0.25f, 0.18f))
    };

    private static final Keyframe[] TRACK_DOMAIN_COLLAPSE = {
            kf(0.24f, rp(0.24f, 0.08f, 0.00f, -1.10f, 0.58f, 0.68f, -1.08f, -0.54f, -0.66f, 0.32f, 0.00f, 0.24f, 0.14f)),
            kf(0.52f, rp(-0.18f, 0.18f, 0.00f, -0.82f, -0.26f, 0.22f, -0.82f, 0.24f, -0.22f, 0.14f, 0.10f, -0.05f, 0.24f)),
            kf(0.72f, rp(-0.12f, 0.14f, 0.00f, -0.74f, -0.18f, 0.22f, -0.72f, 0.18f, -0.22f, 0.10f, 0.05f, 0.00f, 0.18f))
    };

    // Showcase emotes (spawn / idle breeze / inspect / victory) using the same safe rig.
    private static final Keyframe[] TRACK_SPAWN = {
            kf(0.28f, rp(0.32f, 0.16f, 0.01f, -0.92f, 0.28f, 0.36f, -0.54f, -0.24f, -0.30f, 0.20f, 0.00f, 0.12f, 0.24f)),
            kf(0.64f, rp(0.20f, 0.06f, 0.00f, -0.46f, 0.16f, 0.24f, -0.26f, -0.16f, -0.22f, 0.08f, 0.00f, 0.06f, 0.12f))
    };

    private static final Keyframe[] TRACK_INSPECT = {
            kf(0.22f, rp(0.26f, 0.04f, 0.01f, -1.04f, 0.24f, 0.34f, -0.62f, -0.24f, -0.28f, 0.26f, 0.05f, 0.14f, 0.12f)),
            kf(0.76f, rp(0.24f, 0.04f, 0.01f, -0.98f, 0.20f, 0.32f, -0.56f, -0.22f, -0.26f, 0.24f, -0.05f, 0.12f, 0.10f))
    };

    private static final Keyframe[] TRACK_IDLE_WIND = {
            kf(0.35f, rp(0.22f, 0.04f, 0.00f, -0.62f, 0.18f, 0.28f, -0.42f, -0.20f, -0.24f, 0.12f, 0.00f, 0.08f, 0.10f)),
            kf(0.68f, rp(0.18f, 0.03f, 0.00f, -0.52f, 0.14f, 0.24f, -0.36f, -0.18f, -0.22f, 0.10f, 0.00f, 0.06f, 0.08f))
    };

    private SulanHeldView() {}

    private static RigPose rp(float bodyY, float bodyX, float bodyZ,
                              float mainX, float mainY, float mainZ,
                              float freeX, float freeY, float freeZ,
                              float wristX, float wristY, float wristZ, float stride) {
        return new RigPose(bodyY, bodyX, bodyZ, mainX, mainY, mainZ, freeX, freeY, freeZ, wristX, wristY, wristZ, stride);
    }

    private static Keyframe kf(float u, RigPose pose) {
        return new Keyframe(u, pose);
    }

    private static AbstractClientPlayer actor(ArmedEntityRenderState s) {
        var mc = Minecraft.getInstance();
        if (!(s instanceof AvatarRenderState a) || a.isSpectator || a.isInvisible || mc.level == null
                || !ClientDataHolder.modEnabled() || !s.getMainHandItemStack().is(ModItems.FENGREN.get())
                || !(HeroStage.actor(a) instanceof AbstractClientPlayer p) || !p.isAlive()
                || (p != mc.player && !HeroStage.isPreview(a) && !FogOfWarClient.shouldRenderPlayer(a.id))) {
            return null;
        }
        return p;
    }

    private static RigPose sampleRig(SulanMotion.Frame f, int side) {
        float rb = smooth(Math.clamp(f.runBlend(), 0f, 1f));
        RigPose base = IDLE.lerp(RUN, rb);

        // Gentle breathing sway at idle + subtle stop/landing cushion.
        float idleFade = 1f - rb;
        float breathe = (float) Math.sin(f.clock() * 0.14f) * idleFade;
        float stop = Math.clamp(f.stop(), 0f, 1f);
        float land = Math.clamp(f.land(), 0f, 1f);
        float lat = Math.clamp(f.lateral(), -1f, 1f) * side;
        base = new RigPose(
                base.bodyY + 0.14f * lat,
                base.bodyX + 0.018f * breathe + 0.11f * stop + 0.08f * land,
                base.bodyZ - 0.04f * lat,
                base.mainX + 0.022f * breathe - 0.14f * stop + 0.06f * land,
                base.mainY,
                base.mainZ + 0.015f * breathe + 0.04f * stop,
                base.freeX - 0.018f * breathe + 0.10f * stop,
                base.freeY,
                base.freeZ - 0.015f * breathe - 0.04f * stop,
                base.wristX - 0.04f * stop,
                base.wristY,
                base.wristZ,
                base.stride + 0.24f * stop + 0.16f * land);

        if (f.cue() == SulanMotion.Cue.BOOMERANG_HOLD) {
            // Smoothly blend airy core hold over standing base, yielding gracefully to sprinting.
            return base.lerp(BOOMERANG_HOLD_RIG, (1f - 0.55f * rb) * f.weight());
        }

        Keyframe[] track = trackFor(f.cue());
        if (track == null) return base;
        return sampleTrack(base, track, f.progress());
    }

    private static Keyframe[] trackFor(SulanMotion.Cue cue) {
        return switch (cue) {
            case CUT1 -> TRACK_CUT1;
            case CUT2 -> TRACK_CUT2;
            case CUT3 -> TRACK_CUT3;
            case EMPOWER_PA -> TRACK_EMPOWER_PA;
            case EMPOWER_PB -> TRACK_EMPOWER_PB;
            case DASH -> TRACK_DASH1;
            case DASH2 -> TRACK_DASH2;
            case DASH3 -> TRACK_DASH3;
            case DASH_FINISH -> TRACK_DASH_FINISH;
            case THROW -> TRACK_THROW;
            case WALL -> TRACK_WALL;
            case BOOMERANG -> TRACK_BOOMERANG;
            case BOOMERANG_CATCH -> TRACK_BOOMERANG_CATCH;
            case BOOMERANG_DISSIPATE -> TRACK_BOOMERANG_DISSIPATE;
            case WINDUP -> TRACK_WINDUP;
            case ULT_DASH -> TRACK_ULT_DASH;
            case ULT_FINISH -> TRACK_ULT_FINISH;
            case ULT_STOP -> TRACK_ULT_STOP;
            case DOMAIN -> TRACK_DOMAIN;
            case DOMAIN_COLLAPSE -> TRACK_DOMAIN_COLLAPSE;
            case SPAWN -> TRACK_SPAWN;
            case INSPECT, VICTORY -> TRACK_INSPECT;
            case IDLE_WIND -> TRACK_IDLE_WIND;
            default -> null;
        };
    }

    private static RigPose sampleTrack(RigPose base, Keyframe[] track, float progress) {
        float u = Math.clamp(progress, 0f, 1f);
        float prevU = 0f;
        RigPose prevPose = base;
        for (Keyframe k : track) {
            if (u <= k.u) {
                float span = Math.max(1e-4f, k.u - prevU);
                return prevPose.lerp(k.pose, smooth((u - prevU) / span));
            }
            prevU = k.u;
            prevPose = k.pose;
        }
        float tail = Math.max(1e-4f, 1f - prevU);
        return prevPose.lerp(base, smooth((u - prevU) / tail));
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s) {
        var p = actor(s);
        if (p == null) return;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        var f = SulanMotion.frame(p, partial);
        pose(model, s, f, p.getOffhandItem().isEmpty());
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s, SulanMotion.Frame f, boolean offEmpty) {
        int side = s.mainArm == HumanoidArm.RIGHT ? 1 : -1;
        var main = side == 1 ? model.rightArm : model.leftArm;
        var free = side == 1 ? model.leftArm : model.rightArm;
        RigPose rig = sampleRig(f, side);

        // Preserve crouch baseline while completely overriding vanilla WHACK punch jitter on body and arms.
        float ageScale = s.ageScale > 0f ? s.ageScale : 1.0f;
        float baseBodyY = s.isCrouching ? 3.2f * ageScale : 0f;
        float crouchPitch = s.isCrouching ? 0.45f : 0f;

        model.body.setPos(0f, baseBodyY, 0f);
        model.body.yRot = side * rig.bodyY;
        model.body.xRot = crouchPitch + rig.bodyX;
        model.body.zRot = side * rig.bodyZ;

        // Torso-shoulder pivot coupling: rotate both shoulder sockets with the exact torso matrix (zero shoulder gaps).
        Quaternionf bodyRot = new Quaternionf().rotationZYX(model.body.zRot, model.body.yRot, model.body.xRot);
        Vector3f rightShoulder = bodyRot.transform(new Vector3f(-5.0f * ageScale, 2.0f * ageScale, 0f));
        Vector3f leftShoulder = bodyRot.transform(new Vector3f(5.0f * ageScale, 2.0f * ageScale, 0f));
        model.rightArm.setPos(model.body.x + rightShoulder.x, model.body.y + rightShoulder.y, model.body.z + rightShoulder.z);
        model.leftArm.setPos(model.body.x + leftShoulder.x, model.body.y + leftShoulder.y, model.body.z + leftShoulder.z);

        // Counter-rotate head gently so gaze stays focused on target instead of snapping rigidly with the torso.
        model.head.y = s.isCrouching ? 4.2f * ageScale : 0f;
        model.head.yRot -= model.body.yRot * 0.42f;

        // Completely own the main arm so vanilla punch jitter and vanilla sprint swing never clip the blade into the right leg.
        main.xRot = rig.mainX;
        main.yRot = side * rig.mainY;
        main.zRot = side * rig.mainZ;

        if (offEmpty) {
            float runSwing = !f.combat() ? (float) Math.sin(f.clock() * 0.55f) * 0.24f * f.runBlend() : 0f;
            free.xRot = rig.freeX + runSwing;
            free.yRot = side * rig.freeY;
            free.zRot = side * rig.freeZ;
        }

        // Cross-step & landing stride blended smoothly with vanilla walk cycle.
        float combatStride = f.combat() || f.stop() > 0.05f || f.land() > 0.05f ? 1f : 0.45f;
        float stride = rig.stride * combatStride;
        model.leftLeg.xRot += side * stride;
        model.rightLeg.xRot -= side * stride;
        float latRoll = 0.07f * f.lateral();
        model.leftLeg.zRot -= latRoll;
        model.rightLeg.zRot -= latRoll;
    }

    public static Vector3f palm(PlayerModel model, AvatarRenderState s, HumanoidArm arm) {
        var stack = new PoseStack();
        model.translateToHand(s, arm, stack);
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        return stack.last().pose().transformPosition(new Vector3f(-side * 0.0625f, 0.52f, -0.04f));
    }

    /** Computes the authoritative third-person held blade matrix from the posed PlayerModel and SulanMotion.Frame. */
    public static Matrix4f bladeMatrix(PlayerModel model, AvatarRenderState s, SulanMotion.Frame f, HumanoidArm arm) {
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        RigPose rig = sampleRig(f, side);
        var handStack = new PoseStack();
        model.translateToHand(s, arm, handStack);
        // Model +Y = shaft, +X = leading cutting edge, -X = rear feather plates.
        // rotateY(-90 deg) maps +X leading edge onto arm +Z (forward-down strike face) for BOTH right & left hands
        // without inverting triangle winding (det > 0).
        Quaternionf bladeRot = new Quaternionf()
                .rotationZYX(side * (BASE_RZ + rig.wristZ), side * rig.wristY, BASE_RX + rig.wristX)
                .rotateY((float) Math.toRadians(-90f));
        return new Matrix4f(handStack.last().pose())
                .translate(-side * 0.0625f, 0.52f, -0.04f)
                .rotate(bladeRot)
                .scale(BLADE_SCALE);
    }

    public static boolean submit(
            Object parent, ArmedEntityRenderState s, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm != s.mainArm || !item.is(ModItems.FENGREN.get())) {
            return false;
        }
        var p = actor(s);
        if (p == null) return false;
        var a = (AvatarRenderState) s;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        var f = SulanMotion.frame(p, partial);
        boolean left = arm == HumanoidArm.LEFT;

        Matrix4f itemPose = bladeMatrix(model, a, f, arm);
        var mc = Minecraft.getInstance();
        double distance = mc.player == null ? 0.0 : mc.player.distanceTo(p);
        SulanBladeDetails.submit(p, item, stack, out, light, itemPose, null, f,
                f.clock(), false, left, !p.getOffhandItem().isEmpty(), distance);

        if (!HeroStage.isPreview(a) && distance <= 32.0 && ClientPreferences.Option.SULAN_COSMETICS.on()) {
            submitCosmetics(model, p, f, stack, out, light, distance);
        }
        return true;
    }

    private static void submitCosmetics(
            PlayerModel model, AbstractClientPlayer p, SulanMotion.Frame f,
            PoseStack stack, SubmitNodeCollector out, int light, double distance) {
        var kit = new GarbKit(p, stack, out, light);
        boolean slim = p.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        int quality = LobbyClient.reducedMotion() ? 0 : ClientPreferences.Option.SULAN_QUALITY.value();

        if (!hasHelmet) {
            float hairPitch = 0.14f + 0.55f * f.speed() + 0.24f * f.land() + 0.16f * f.stop()
                    + 0.05f * (float) Math.sin(f.clock() * 0.22);
            float hairRoll = f.ribbonLag() * 0.42f;
            kit.part(model.head, "bow", 0f, -6.5f, 4.25f, 0f, 0f, 1f);
            kit.part(model.head, "ponytail", 0f, -6.5f, 4.25f, hairPitch, hairRoll, 1f);
            if (distance <= 24.0) {
                submitHeadRibbons(model.head, f, stack, out, quality);
            }
        }

        float capePitch = 0.09f + 0.48f * f.speed() + 0.20f * f.stop() + 0.14f * f.land()
                + 0.04f * (float) Math.sin(f.clock() * 0.17 + 1.2);
        float capeRoll = f.capeLag() * 0.28f;
        kit.part(model.body, "cape", 0f, 0.5f, 2.5f, capePitch, capeRoll, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, armWidth);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, armWidth);
    }

    private static void submitHeadRibbons(
            ModelPart head, SulanMotion.Frame f, PoseStack stack, SubmitNodeCollector out, int quality) {
        int segs = Math.min(7, 1 + 2 * quality);
        stack.pushPose();
        try {
            head.translateAndRotate(stack);
            var quads = new ArrayList<Quad>();
            for (int side : new int[]{-1, 1}) {
                Vec3 node = new Vec3(side * 0.08, -0.40, 0.29);
                double len = side < 0 ? 0.88 : 0.72;
                for (int i = 1; i <= segs; i++) {
                    double u = (double) i / segs;
                    double wave = (0.16 + 0.36 * f.speed()) * Math.sin(f.clock() * 0.25 - i * 0.55 + side);
                    Vec3 dir = new Vec3(
                            side * (0.18 + 0.22 * u) + f.ribbonLag() * 0.55 + wave * 0.45,
                            0.55 - 0.38 * f.speed() - 0.18 * f.land(),
                            0.68 + 0.75 * f.speed() + 0.25 * f.stop()
                    ).normalize();
                    Vec3 end = node.add(dir.scale(len / segs));
                    Vec3 across = new Vec3(0.036 - 0.015 * u, 0.008 * side, 0);
                    int color = u < 0.35 ? 0x287C77 : (u < 0.75 ? 0x8BDAC5 : 0xF1F5EA);
                    strip(quads, node, end, across, color, (float) (0.92 - 0.14 * u));
                    node = end;
                }
            }
            AttackTrailRenderer.submit(stack, out, quads);
        } finally {
            stack.popPose();
        }
    }

    private static void strip(List<Quad> q, Vec3 a, Vec3 b, Vec3 v, int color, float alpha) {
        q.add(new Quad(a.subtract(v), b.subtract(v), b.add(v), a.add(v), color, alpha, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        q.add(new Quad(a.add(v), b.add(v), b.subtract(v), a.subtract(v), color, alpha, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }

    private static float smooth(float t) {
        float c = Math.clamp(t, 0f, 1f);
        return c * c * (3f - 2f * c);
    }

    private record GarbKit(AbstractClientPlayer p, PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z, float pitch, float roll, float width) {
            var mesh = ModItems.FENGREN.get().getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", "sulan_garb_" + name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x / 16f, y / 16f, z / 16f);
                stack.mulPose(new Matrix4f().rotateZ(roll).rotateX(pitch).scale(width, -1f, -1f));
                ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, stack, out, light);
            } finally {
                stack.popPose();
            }
        }
    }
}
