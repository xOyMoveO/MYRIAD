package com.myriad.client.firstperson.heavy;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Action;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.GarbDirective;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.registry.ModItems;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Third-person exact 3D Z-Y-X 12 px waist-pivoted skeletal rig, fist-centred flame changdao
 * renderer (unified across Normal / Red Blade / Overheat / Locked Red), and action-linked
 * iron-furnace garb renderer for Fenjue (火部·焚诀 / {@code lieyanjian}).
 *
 * <p>MC 26.3 {@link PlayerModel} sign conventions (right main arm, +X = player left):
 * <ul>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right (clear of torso); {@code < 0}: sweeps inward.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 *   <li>{@code body.yRot > 0}: twists right shoulder back; {@code < 0}: drives right shoulder forward.</li>
 *   <li>After {@code scale(sx, -sy, -sz).rotateY(-PI/2)}, model {@code +X} (the sharpened flame edge)
 *       faces arm-local {@code -Z} (knuckle-forward), with positive determinant on both main hands.</li>
 * </ul>
 */
public final class FlameHeldView {
    public static final float HELD_SCALE_X = 0.96f;
    public static final float HELD_SCALE_Y = 1.02f;
    public static final float HELD_SCALE_Z = 0.96f;

    public record RigPose(
            float bodyYaw,
            float bodyPitch,
            float bodyRoll,
            float mainX,
            float mainY,
            float mainZ,
            float offX,
            float offY,
            float offZ,
            float stride,
            float wristPitch,
            float wristYaw,
            float wristRoll) {

        public RigPose lerp(RigPose to, float w) {
            float t = Math.clamp(w, 0f, 1f);
            return new RigPose(
                    lerpF(bodyYaw, to.bodyYaw, t),
                    lerpF(bodyPitch, to.bodyPitch, t),
                    lerpF(bodyRoll, to.bodyRoll, t),
                    lerpF(mainX, to.mainX, t),
                    lerpF(mainY, to.mainY, t),
                    lerpF(mainZ, to.mainZ, t),
                    lerpF(offX, to.offX, t),
                    lerpF(offY, to.offY, t),
                    lerpF(offZ, to.offZ, t),
                    lerpF(stride, to.stride, t),
                    lerpF(wristPitch, to.wristPitch, t),
                    lerpF(wristYaw, to.wristYaw, t),
                    lerpF(wristRoll, to.wristRoll, t));
        }

        private static float lerpF(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    private FlameHeldView() {}

    static int remoteState(EnemyHealthPayload.Entry entry) {
        if (entry == null) return FurnaceHeat.STATE_NORMAL;
        if (entry.resource() == EnemyHealthPayload.Resource.OVERHEAT) return FurnaceHeat.STATE_OVERHEAT;
        if (entry.resource() != EnemyHealthPayload.Resource.HEAT) return FurnaceHeat.STATE_NORMAL;
        if (entry.has(EnemyHealthPayload.LOCKED_RED)) return FurnaceHeat.STATE_LOCKED_RED;
        return entry.percent() >= FurnaceHeat.RED_BLADE_THRESHOLD ? FurnaceHeat.STATE_RED_BLADE : FurnaceHeat.STATE_NORMAL;
    }

    /** Exact 3D Z-Y-X waist pivot compensation: keeps bottom of 12 px torso anchored over pelvis. */
    public static Vector3f waistOriginOffset(float bodyYaw, float bodyPitch, float bodyRoll, float ageScale) {
        float h = 12.0f * ageScale;
        Quaternionf rot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f rotatedBottom = rot.transform(new Vector3f(0f, h, 0f));
        return new Vector3f(-rotatedBottom.x, h - rotatedBottom.y, -rotatedBottom.z);
    }

    /** Pure-math third-person skeletal rig sampler shared by pose(), submit(), and MotionChecks. */
    public static RigPose sampleRig(Snapshot snap, boolean reduced) {
        float t = reduced ? 0f : (float) snap.clockTicks();
        float breath = reduced ? 0f : (float) Math.sin(t * 0.105f);
        float heat = (float) snap.overheatWeight();

        // Idle: fiery martial guard — right arm abducted outward (+0.24) so the 1.6-block changdao clears body & legs.
        RigPose idle = new RigPose(
                0.18f + 0.06f * heat,
                0.04f + 0.04f * heat + 0.015f * breath,
                0.02f,
                -0.46f - 0.08f * heat + 0.03f * breath,
                0.24f + 0.04f * heat,
                0.16f + 0.03f * heat,
                -0.28f - 0.06f * heat - 0.02f * breath,
                -0.16f,
                -0.14f,
                0.16f + 0.06f * heat,
                1.86f - 0.08f * heat,
                0.10f,
                0.08f);

        // Sprint: aggressive forward-leaning furnace dash carry — right arm abducted clear of hip, blade angled forward-low well off the ground.
        float phase = reduced ? 0f : snap.walkPos() * 0.6662f;
        float speed = reduced ? 0f : Math.min(1f, snap.walkSpeed());
        float swing = (float) Math.sin(phase) * speed;
        RigPose sprint = new RigPose(
                0.28f + 0.06f * swing,
                0.24f + 0.03f * Math.abs(swing),
                0.04f,
                0.36f + 0.14f * swing,
                0.40f,
                0.28f,
                -0.80f - 0.40f * swing,
                -0.14f,
                -0.18f,
                0.42f,
                1.48f + 0.05f * swing,
                0.18f,
                0.14f);

        RigPose base = idle.lerp(sprint, (float) FlameDaoPoseTracker.smooth(snap.sprintWeight()));

        if (snap.active()) {
            RigPose cur = sampleActionRig(base, snap.action(), snap.actionProgress(),
                    snap.leapDescending(), snap.leapDescentProgress(), heat, t, reduced);
            if (snap.blendAlpha() < 0.999) {
                RigPose from = snap.previousAction() != Action.NONE
                        ? sampleActionRig(base, snap.previousAction(), snap.previousProgress(),
                                snap.leapDescending(), snap.leapDescentProgress(), heat, t, reduced)
                        : base;
                cur = from.lerp(cur, (float) snap.blendAlpha());
            }
            return cur;
        }
        if (snap.inspectProgress() >= 0.0) {
            return sampleInspectRig(base, snap.inspectProgress());
        }
        if (snap.inspectCancelAlpha() < 0.999) {
            return sampleInspectRig(base, snap.inspectCancelFrom()).lerp(base, (float) snap.inspectCancelAlpha());
        }
        if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            RigPose from = sampleActionRig(base, snap.previousAction(), snap.previousProgress(),
                    snap.leapDescending(), snap.leapDescentProgress(), heat, t, reduced);
            return from.lerp(base, (float) snap.blendAlpha());
        }
        return base;
    }

    private static RigPose sampleActionRig(
            RigPose base, Action action, double u, boolean leapDesc, double leapDescProg,
            float heat, float t, boolean reduced) {
        return switch (action) {
            case BASIC_1 -> {
                // High right-shoulder descending diagonal cleave (blade angled back-high in windup)
                RigPose wind = new RigPose(
                        0.42f, -0.06f, 0.06f,
                        -2.10f, 0.36f, 0.32f,
                        -0.64f, 0.24f, -0.20f,
                        0.34f,
                        1.76f, 0.12f, -0.14f);
                RigPose strike = new RigPose(
                        -0.44f, 0.22f, -0.06f,
                        -0.60f, -0.34f, 0.16f,
                        0.32f, -0.34f, -0.26f,
                        -0.36f,
                        1.80f, -0.18f, 0.24f);
                yield threeBeat(base, wind, strike, u, 0.20, 0.56);
            }
            case BASIC_2 -> {
                // Low coiled rising return slash (left-low -> high-right)
                RigPose wind = new RigPose(
                        -0.36f, 0.20f, -0.05f,
                        -0.62f, -0.28f, 0.16f,
                        -0.54f, 0.20f, -0.24f,
                        -0.28f,
                        1.84f, -0.16f, 0.20f);
                RigPose strike = new RigPose(
                        0.44f, -0.08f, 0.07f,
                        -1.96f, 0.44f, 0.38f,
                        0.28f, -0.30f, -0.22f,
                        0.38f,
                        1.68f, 0.18f, -0.20f);
                yield threeBeat(base, wind, strike, u, 0.20, 0.56);
            }
            case BASIC_3 -> {
                // Wide fiery horizontal sweep
                RigPose wind = new RigPose(
                        0.50f, 0.08f, 0.08f,
                        -1.26f, 0.64f, 0.52f,
                        -0.78f, 0.28f, -0.22f,
                        0.40f,
                        1.62f, 0.22f, -0.46f);
                RigPose strike = new RigPose(
                        -0.52f, 0.18f, -0.07f,
                        -1.08f, -0.46f, 0.22f,
                        0.40f, -0.38f, -0.26f,
                        -0.42f,
                        1.68f, -0.26f, 0.48f);
                yield threeBeat(base, wind, strike, u, 0.22, 0.58);
            }
            case Q_SLASH -> {
                // Flame Slash: rapid opposite double cross-slash (right->left then left->right)
                RigPose wind1 = new RigPose(
                        0.46f, -0.06f, 0.06f,
                        -2.12f, 0.38f, 0.34f,
                        -0.72f, 0.26f, -0.20f,
                        0.36f,
                        1.74f, 0.14f, -0.18f);
                RigPose cut1 = new RigPose(
                        -0.46f, 0.20f, -0.06f,
                        -0.64f, -0.38f, 0.16f,
                        0.30f, -0.32f, -0.24f,
                        -0.36f,
                        1.80f, -0.20f, 0.30f);
                RigPose cut2 = new RigPose(
                        0.48f, 0.14f, 0.07f,
                        -1.56f, 0.52f, 0.44f,
                        0.34f, -0.36f, -0.24f,
                        0.40f,
                        1.64f, 0.22f, -0.36f);
                if (u < 0.14) yield base.lerp(wind1, (float) FlameDaoPoseTracker.smooth(u / 0.14));
                if (u < 0.44) yield wind1.lerp(cut1, easeOutCubic((u - 0.14) / 0.30));
                if (u < 0.74) yield cut1.lerp(cut2, easeOutCubic((u - 0.44) / 0.30));
                yield cut2.lerp(base, (float) FlameDaoPoseTracker.smooth((u - 0.74) / 0.26));
            }
            case W_DASH -> {
                // Flame Step dash hold: low aerodynamic furnace-jet crouch, blade angled cleanly clear of ground
                float vib = reduced ? 0f : (float) Math.sin(t * 2.0f) * 0.02f;
                RigPose dash = new RigPose(
                        0.38f, 0.34f + vib, 0.06f,
                        0.34f, 0.42f, 0.28f,
                        -1.18f, -0.18f, -0.20f,
                        0.50f,
                        1.54f, 0.20f, 0.14f);
                yield base.lerp(dash, (float) FlameDaoPoseTracker.smooth(Math.min(1.0, u / 0.22)));
            }
            case W_SLASH -> {
                // Flame Step endpoint cross-cut
                RigPose start = new RigPose(
                        0.38f, 0.32f, 0.06f,
                        0.34f, 0.42f, 0.28f,
                        -1.18f, -0.18f, -0.20f,
                        0.48f,
                        1.54f, 0.20f, 0.14f);
                RigPose finish = new RigPose(
                        -0.48f, 0.16f, -0.07f,
                        -1.16f, -0.44f, 0.24f,
                        0.38f, -0.36f, -0.24f,
                        -0.42f,
                        1.62f, -0.24f, 0.44f);
                yield chargeRelease(start, finish, base, u, 0.44);
            }
            case EA_AIM -> {
                // Lava Cage placement aim: left palm extended summoning ground seal, right dao braced low-outward
                float hum = reduced ? 0f : (float) Math.sin(t * 0.35f) * 0.02f;
                RigPose aim = new RigPose(
                        0.28f, 0.08f, 0.03f,
                        -0.22f, 0.34f, 0.24f,
                        -1.36f + hum, -0.12f, -0.18f,
                        0.22f,
                        1.96f, 0.14f, 0.08f);
                yield base.lerp(aim, (float) FlameDaoPoseTracker.smooth(Math.min(1.0, u / 0.25)));
            }
            case EA_CAST -> {
                // Lava Cage release: left palm thrusts down-forward while right changdao drives forward-outward
                RigPose wind = new RigPose(
                        0.30f, 0.06f, 0.03f,
                        -0.26f, 0.36f, 0.24f,
                        -1.42f, -0.10f, -0.18f,
                        0.24f,
                        1.94f, 0.14f, 0.08f);
                RigPose thrust = new RigPose(
                        -0.22f, 0.20f, -0.04f,
                        -0.98f, 0.20f, 0.22f,
                        -1.74f, 0.12f, -0.12f,
                        -0.24f,
                        1.66f, 0.06f, 0.14f);
                yield chargeRelease(wind, thrust, base, u, 0.36);
            }
            case EB_CHARGE -> {
                // Flame Burst 11t mobile charge: coil inward, crouch & compress furnace pressure
                float tremble = reduced ? 0f : (float) Math.sin(t * 2.5f) * 0.025f;
                RigPose coil = new RigPose(
                        0.12f + tremble, 0.22f, 0.02f,
                        -1.08f, -0.22f, 0.24f,
                        -1.12f, 0.36f, -0.18f,
                        0.26f,
                        1.52f, -0.16f, -0.18f);
                yield base.lerp(coil, (float) FlameDaoPoseTracker.smooth(Math.min(1.0, u / 0.28)));
            }
            case EB_ERUPT -> {
                // Flame Burst eruption: throw both arms wide & arch chest back releasing shockwave
                RigPose coil = new RigPose(
                        0.10f, 0.22f, 0.02f,
                        -1.08f, -0.22f, 0.24f,
                        -1.12f, 0.36f, -0.18f,
                        0.26f,
                        1.52f, -0.16f, -0.18f);
                RigPose burst = new RigPose(
                        -0.18f, -0.14f, -0.04f,
                        -1.42f, 0.62f, 0.68f,
                        -1.32f, -0.58f, -0.64f,
                        -0.30f,
                        1.48f, 0.24f, 0.28f);
                yield chargeRelease(coil, burst, base, u, 0.38);
            }
            case RA_AIM -> {
                // Heaven Fire Sea aim: deep coiled predator crouch
                RigPose crouch = new RigPose(
                        0.32f, 0.22f, 0.04f,
                        -0.36f, 0.36f, 0.28f,
                        -0.96f, 0.14f, -0.20f,
                        0.32f,
                        1.96f, 0.14f, 0.10f);
                yield base.lerp(crouch, (float) FlameDaoPoseTracker.smooth(Math.min(1.0, u / 0.25)));
            }
            case RA_LEAP -> {
                // Heaven Fire Sea airborne: rise taut -> raise changdao overhead in fiery two-hand descent guard
                RigPose ascend = new RigPose(
                        0.22f, 0.20f, 0.04f,
                        -0.92f, 0.32f, 0.26f,
                        -0.84f, -0.20f, -0.22f,
                        0.44f,
                        1.78f, 0.12f, 0.08f);
                RigPose descend = new RigPose(
                        0.12f, -0.14f, 0.02f,
                        -2.62f, 0.14f, 0.18f,
                        -2.46f, 0.28f, -0.16f,
                        0.52f,
                        1.26f, 0.04f, -0.08f);
                RigPose air = leapDesc
                        ? ascend.lerp(descend, (float) FlameDaoPoseTracker.smooth(leapDescProg))
                        : ascend;
                yield base.lerp(air, (float) FlameDaoPoseTracker.smooth(Math.min(1.0, u / 0.22)));
            }
            case RA_LAND -> {
                // Heaven Fire Sea crashing earth-cleave slam
                RigPose high = new RigPose(
                        0.12f, -0.12f, 0.02f,
                        -2.56f, 0.14f, 0.18f,
                        -2.42f, 0.26f, -0.16f,
                        0.48f,
                        1.28f, 0.04f, -0.08f);
                RigPose slam = new RigPose(
                        -0.28f, 0.36f, -0.05f,
                        -0.52f, -0.12f, 0.16f,
                        -0.46f, 0.24f, -0.20f,
                        -0.44f,
                        2.18f, -0.08f, 0.12f);
                yield chargeRelease(high, slam, base, u, 0.34);
            }
            case RB_ARMOR -> {
                // Flame Armor: draw blade & offhand together at chest -> flare wide igniting furnace plates
                RigPose join = new RigPose(
                        0.08f, 0.14f, 0.02f,
                        -1.18f, -0.26f, 0.22f,
                        -1.18f, 0.34f, -0.20f,
                        0.18f,
                        1.46f, -0.16f, -0.16f);
                RigPose flare = new RigPose(
                        -0.14f, -0.14f, -0.03f,
                        -1.54f, 0.56f, 0.62f,
                        -1.44f, -0.52f, -0.58f,
                        0.28f,
                        1.38f, 0.20f, 0.20f);
                if (u < 0.26) yield base.lerp(join, (float) FlameDaoPoseTracker.smooth(u / 0.26));
                if (u < 0.50) yield join;
                if (u < 0.74) yield join.lerp(flare, easeOutCubic((u - 0.50) / 0.24));
                yield flare.lerp(base, (float) FlameDaoPoseTracker.smooth((u - 0.74) / 0.26));
            }
            case NONE -> base;
        };
    }

    /** Third-person F5 inspect 「试炉 · 刮锋引焰」: present blade -> roll edge in molten wave -> ember-flick whip -> settle. */
    private static RigPose sampleInspectRig(RigPose base, double u) {
        RigPose present = new RigPose(
                0.24f, 0.04f, 0.02f,
                -1.12f, 0.18f, 0.24f,
                -0.88f, 0.26f, -0.16f,
                0.14f,
                1.48f, -0.12f, -0.26f);
        RigPose examine = new RigPose(
                0.16f, 0.02f, 0.01f,
                -1.26f, 0.14f, 0.28f,
                -1.18f, 0.34f, -0.14f,
                0.16f,
                1.36f, -0.18f, 0.68f);
        RigPose flick = new RigPose(
                -0.22f, 0.08f, -0.03f,
                -0.96f, 0.44f, 0.40f,
                -0.54f, -0.18f, -0.22f,
                0.22f,
                1.84f, 0.22f, -0.22f);
        if (u < 0.20) return base.lerp(present, (float) FlameDaoPoseTracker.smooth(u / 0.20));
        if (u < 0.56) return present.lerp(examine, (float) FlameDaoPoseTracker.smooth((u - 0.20) / 0.36));
        if (u < 0.74) return examine.lerp(flick, easeOutCubic((u - 0.56) / 0.18));
        return flick.lerp(base, (float) FlameDaoPoseTracker.smooth((u - 0.74) / 0.26));
    }

    private static RigPose chargeRelease(RigPose windup, RigPose strike, RigPose base, double u, double tStrike) {
        if (u <= tStrike) {
            return windup.lerp(strike, easeOutCubic(u / Math.max(1e-4, tStrike)));
        }
        return strike.lerp(base, (float) FlameDaoPoseTracker.smooth((u - tStrike) / Math.max(1e-4, 1.0 - tStrike)));
    }

    private static RigPose threeBeat(RigPose base, RigPose windup, RigPose strike, double u, double tWind, double tHold) {
        if (u <= tWind) {
            return base.lerp(windup, (float) FlameDaoPoseTracker.smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHold) {
            return windup.lerp(strike, easeOutCubic((u - tWind) / Math.max(1e-4, tHold - tWind)));
        }
        return strike.lerp(base, (float) FlameDaoPoseTracker.smooth((u - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    private static float easeOutCubic(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        double inv = 1.0 - t;
        return (float) (1.0 - inv * inv * inv);
    }

    /**
     * Exact changdao arm-local transform matrix shared by {@link #submit} and {@code FlameDaoMotionChecks}.
     * Centres the grip inside the fist on both Wide (4 px) and Slim (3 px) skins, with model {@code +X}
     * (sharp flame edge) facing knuckle-forward ({@code -Z}) and strictly positive determinant.
     */
    public static Matrix4f bladeArmLocalMatrix(RigPose rig, boolean left, boolean slim) {
        float mirror = left ? -1f : 1f;
        float mainSign = left ? 1f : -1f;
        float armCenterX = mainSign * (slim ? 0.5f : 1.0f);
        return new Matrix4f()
                .translate(armCenterX / 16f, 9.2f / 16f, -0.45f / 16f)
                .rotateY(rig.wristYaw() * mirror)
                .rotateZ(rig.wristRoll() * mirror)
                .rotateX(rig.wristPitch())
                .scale(HELD_SCALE_X, -HELD_SCALE_Y, -HELD_SCALE_Z)
                .rotateY((float) (-Math.PI * 0.5));
    }

    /** Applies Fenjue's exact 3D Z-Y-X 12 px waist-pivoted skeletal rig in {@code WeaponBodyPose}. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = FlameDaoPoseTracker.sample(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart mainArm = left ? model.leftArm : model.rightArm;
        ModelPart offArm = left ? model.rightArm : model.leftArm;

        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = rig.bodyYaw() * mirror;
        float bodyPitch = rig.bodyPitch() * leanScale;
        float bodyRoll = rig.bodyRoll() * mirror;

        model.body.yRot = bodyYaw;
        model.body.xRot = (state.isCrouching ? 0.5f : 0f) + bodyPitch;
        model.body.zRot = bodyRoll;

        // Exact 3D Z-Y-X 12 px waist-pivoted torso compensation + rigid-body shoulder/head welding.
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;
        Quaternionf torsoRot = new Quaternionf().rotateZ(bodyRoll).rotateY(bodyYaw).rotateX(bodyPitch);
        Vector3f waist = waistOriginOffset(bodyYaw, bodyPitch, bodyRoll, ageScale);
        float crouchY = state.isCrouching ? 3.2f : 0f;

        model.body.x = waist.x;
        model.body.y = crouchY + waist.y;
        model.body.z = waist.z;

        model.head.x = waist.x;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waist.y;
        model.head.z = waist.z;
        model.head.yRot -= bodyYaw * 0.42f;

        Vector3f rightShoulder = torsoRot.transform(new Vector3f(-5.0f * ageScale, 2.0f * ageScale, 0f));
        Vector3f leftShoulder = torsoRot.transform(new Vector3f(5.0f * ageScale, 2.0f * ageScale, 0f));
        model.rightArm.x = waist.x + rightShoulder.x;
        model.rightArm.y = crouchY + waist.y + rightShoulder.y;
        model.rightArm.z = waist.z + rightShoulder.z;
        model.leftArm.x = waist.x + leftShoulder.x;
        model.leftArm.y = crouchY + waist.y + leftShoulder.y;
        model.leftArm.z = waist.z + leftShoulder.z;

        mainArm.xRot = rig.mainX();
        mainArm.yRot = rig.mainY() * mirror + bodyYaw * 0.22f;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty()) {
            offArm.xRot = rig.offX();
            offArm.yRot = rig.offY() * mirror + bodyYaw * 0.30f;
            offArm.zRot = rig.offZ() * mirror;
        }

        // 78% pelvis & hip pivot follow so thighs stay flush beneath torso across all martial twists.
        if (!state.isPassenger) {
            float pelvisYaw = bodyYaw * 0.78f;
            float cosP = (float) Math.cos(pelvisYaw);
            float sinP = (float) Math.sin(pelvisYaw);
            float hipX = 1.9f * ageScale;
            float hipY = (state.isCrouching ? 12.2f : 12.0f) * ageScale;
            model.rightLeg.x = -hipX * cosP;
            model.rightLeg.z = hipX * sinP;
            model.rightLeg.y = hipY;
            model.leftLeg.x = hipX * cosP;
            model.leftLeg.z = -hipX * sinP;
            model.leftLeg.y = hipY;
            model.rightLeg.yRot += pelvisYaw;
            model.leftLeg.yRot += pelvisYaw;

            float combatBlend = snap.active() ? 1.0f : Math.clamp(1.0f - snap.walkSpeed() * 1.4f, 0f, 1f);
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (rig.stride() * 0.36f * mirror + bodyPitch * 0.14f);
                model.leftLeg.xRot += combatBlend * (-rig.stride() * 0.36f * mirror + bodyPitch * 0.14f);
            }
        }
    }

    /**
     * Unified third-person renderer for {@code lieyanjian} (all heat states) + action-linked
     * iron-furnace garb cosmetics (crown, back furnace + glow/exhaust, pauldrons, cloak).
     */
    public static boolean submit(Object parent, ArmedEntityRenderState state,
            ItemStack item, HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        if (arm != state.mainArm || !item.is(ModItems.LIEYANJIAN.get())
                || !(state instanceof AvatarRenderState avatar)
                || avatar.isInvisible || avatar.isSpectator
                || !ClientDataHolder.modEnabled()) {
            return false;
        }
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(HeroStage.actor(avatar) instanceof AbstractClientPlayer actor)
                || !actor.isAlive()) {
            return false;
        }
        if (actor != mc.player && !HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return false;

        int heat = actor == mc.player
                ? ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY)
                : remoteState(EnemyHealthBars.visible(actor));

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = FlameDaoPoseTracker.sample(actor, partial);
        boolean reduced = LobbyClient.reducedMotion();
        GarbDirective dir = FlameDaoPoseTracker.garbDirective(snap);

        double distance = mc.player == null ? 0.0 : mc.player.distanceTo(actor);
        if (!HeroStage.isPreview(avatar) && parent instanceof PlayerModel playerModel && distance <= 32.0
                && ClientPreferences.Option.FENJUE_COSMETICS.on()) {
            submitCosmetics(playerModel, avatar, actor, heat, dir, stack, collector, light, reduced);
        }

        if (!(parent instanceof PlayerModel playerModel)) return false;

        RigPose rig = sampleRig(snap, reduced);
        boolean left = state.mainArm == HumanoidArm.LEFT;
        boolean slim = actor.getSkin().model() == PlayerModelType.SLIM;
        ModelPart mainBone = left ? playerModel.leftArm : playerModel.rightArm;
        Matrix4f bladeM = bladeArmLocalMatrix(rig, left, slim);

        stack.pushPose();
        try {
            mainBone.translateAndRotate(stack);
            stack.mulPose(bladeM);
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);

            Matrix4f identity = new Matrix4f();
            if (heat != FurnaceHeat.STATE_NORMAL) {
                AttackTrailRenderer.submit(stack, collector,
                        FlameDaoHeat.mesh(identity, heat, state.ageInTicks));
            }
            if (snap.inspectProgress() >= 0.0) {
                AttackTrailRenderer.submit(stack, collector,
                        FlameDaoHeat.inspectMesh(identity, heat, snap.inspectProgress(), state.ageInTicks, reduced));
            }
        } finally {
            stack.popPose();
        }
        return true;
    }

    /** Computes action-linked cloak pitch & roll (always >= 0.08 rad rearward so it never clips legs). */
    public static float computeCloakPitch(float walkSpeed, float ageTicks, GarbDirective dir, boolean reduced) {
        float motion = reduced ? 0f : Math.clamp(walkSpeed, 0f, 1f);
        float sway = reduced ? 0f : 0.032f * (float) Math.sin(ageTicks * 0.16f);
        float boost = dir == null ? 0f : dir.cloakPitchBoost();
        return Math.clamp(0.10f + 0.36f * motion + boost + sway, 0.08f, 0.92f);
    }

    private static void submitCosmetics(
            PlayerModel model, AvatarRenderState avatar, AbstractClientPlayer actor, int heat,
            GarbDirective dir, PoseStack stack, SubmitNodeCollector out, int light, boolean reduced) {
        var kit = new GarbKit(actor, stack, out, light);
        boolean slim = actor.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !actor.getItemBySlot(EquipmentSlot.HEAD).isEmpty();

        if (!hasHelmet) {
            kit.part(model.head, "crown", 0f, -6.25f, 0f, 0f, 0f, 1f);
        }

        kit.part(model.body, "furnace", 0f, 4.0f, 2.25f, 0f, 0f, 1f);
        int effectiveGlowHeat = heat;
        if (effectiveGlowHeat == FurnaceHeat.STATE_NORMAL && dir.furnaceFlare() > 0.55f) {
            effectiveGlowHeat = FurnaceHeat.STATE_RED_BLADE;
        }
        if (effectiveGlowHeat != FurnaceHeat.STATE_NORMAL) {
            submitFurnaceGlow(model.body, effectiveGlowHeat, avatar.ageInTicks, reduced, stack, out);
        }

        float motion = reduced ? 0f : Math.clamp(avatar.walkAnimationSpeed, 0f, 1f);
        float cloakPitch = computeCloakPitch(avatar.walkAnimationSpeed, avatar.ageInTicks, dir, reduced);
        float cloakRoll = reduced ? 0f
                : Math.clamp(0.04f * motion * (float) Math.sin(avatar.ageInTicks * 0.24f) + dir.cloakRollKick(),
                        -0.28f, 0.28f);
        kit.part(model.body, "cloak", 0f, 6.75f, 2.625f, cloakPitch, cloakRoll, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        float lift = reduced ? 0f : Math.clamp(dir.pauldronLift(), 0f, 0.24f);
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f - lift * 0.8f, 0f, 0f, -lift * 0.45f, armWidth);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f - lift * 0.8f, 0f, 0f, lift * 0.45f, armWidth);
    }

    private static void submitFurnaceGlow(
            ModelPart body, int heat, float ageTicks, boolean reduced,
            PoseStack stack, SubmitNodeCollector out) {
        var quads = FlameDaoHeat.furnaceGlowQuads(heat, ageTicks, reduced);
        if (quads.isEmpty()) return;
        stack.pushPose();
        try {
            body.translateAndRotate(stack);
            AttackTrailRenderer.submit(stack, out, quads);
        } finally {
            stack.popPose();
        }
    }

    private record GarbKit(AbstractClientPlayer p, PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z, float pitch, float roll, float width) {
            var mesh = ModItems.LIEYANJIAN.get().getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", "fenjue_garb_" + name));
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
