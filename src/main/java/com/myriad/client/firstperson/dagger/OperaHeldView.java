package com.myriad.client.firstperson.dagger;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Action;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Snapshot;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.TwinClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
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
import org.joml.Matrix4f;

/**
 * Third-person full-body skeletal rig and articulated wrist-mounted weapon renderer for Huzuo & Huwei
 * (诡戏双生·胡作、胡为).
 *
 * <p>Rotation sign convention verified on MC 26.3 {@code PlayerModel} (player facing -Z):
 * <ul>
 *   <li>{@code body.yRot > 0}: twists right shoulder back (right windup); {@code < 0}: drives right shoulder forward.</li>
 *   <li>{@code rightArm.yRot > 0}: abducts outward-right; {@code < 0}: sweeps inward across chest.</li>
 *   <li>{@code leftArm.yRot > 0}: sweeps inward across chest; {@code < 0}: abducts outward-left.</li>
 * </ul>
 * Uses waist-pivoted torso/shoulder welding so sleeves stay cleanly joined during twists, lunges, and sprints.
 */
public final class OperaHeldView {
    private OperaHeldView() {}

    /**
     * Right-handed third-person rig snapshot (mirrored automatically for LEFT main arm).
     * {@code mainX/Y/Z} drive the main arm, {@code offX/Y/Z} drive the off arm,
     * {@code mW*} / {@code oW*} drive main/off wrist pitch/yaw/roll in GarbKit wrist space.
     */
    public record RigPose(
            float bodyYaw, float bodyPitch, float bodyRoll,
            float mainX, float mainY, float mainZ,
            float offX, float offY, float offZ,
            float stride,
            float mWPitch, float mWYaw, float mWRoll,
            float oWPitch, float oWYaw, float oWRoll,
            float inspectMaskAlpha) {

        static RigPose lerp(RigPose a, RigPose b, float t) {
            float k = Math.clamp(t, 0f, 1f);
            return new RigPose(
                    Mth.lerp(k, a.bodyYaw, b.bodyYaw),
                    Mth.lerp(k, a.bodyPitch, b.bodyPitch),
                    Mth.lerp(k, a.bodyRoll, b.bodyRoll),
                    Mth.lerp(k, a.mainX, b.mainX),
                    Mth.lerp(k, a.mainY, b.mainY),
                    Mth.lerp(k, a.mainZ, b.mainZ),
                    Mth.lerp(k, a.offX, b.offX),
                    Mth.lerp(k, a.offY, b.offY),
                    Mth.lerp(k, a.offZ, b.offZ),
                    Mth.lerp(k, a.stride, b.stride),
                    Mth.lerp(k, a.mWPitch, b.mWPitch),
                    Mth.lerp(k, a.mWYaw, b.mWYaw),
                    Mth.lerp(k, a.mWRoll, b.mWRoll),
                    Mth.lerp(k, a.oWPitch, b.oWPitch),
                    Mth.lerp(k, a.oWYaw, b.oWYaw),
                    Mth.lerp(k, a.oWRoll, b.oWRoll),
                    Mth.lerp(k, a.inspectMaskAlpha, b.inspectMaskAlpha));
        }
    }

    // Hu Zuo (rope-dart opera trickster): elegant slight side-turn, main arm poised outer-right, off-hand raised lightly.
    private static final RigPose ZUO_IDLE = new RigPose(
            0.16f, 0.04f, 0.0f,
            -0.36f, 0.34f, 0.30f,
            -0.46f, 0.14f, -0.22f,
            0.14f,
            1.16f, 0.14f, 0.28f,
            0f, 0f, 0f,
            0f);

    private static final RigPose ZUO_SPRINT = new RigPose(
            0.12f, 0.14f, 0.02f,
            0.60f, 0.28f, 0.40f,
            -0.53f, -0.14f, -0.22f,
            0.0f,
            2.42f, 0.08f, 0.38f,
            0f, 0f, 0f,
            0f);

    // Hu Wei (dual-blade martial opera assassin): poised low side-stance; main long blade angled low-right,
    // off-hand short blade held in crisp reverse-guard across front-left.
    private static final RigPose WEI_IDLE = new RigPose(
            0.22f, 0.09f, 0.0f,
            -0.30f, 0.32f, 0.32f,
            -0.56f, 0.24f, -0.28f,
            0.22f,
            1.34f, 0.16f, 0.24f,
            2.42f, -0.22f, -0.34f,
            0f);

    private static final RigPose WEI_SPRINT = new RigPose(
            0.08f, 0.175f, 0.0f,
            0.65f, 0.32f, 0.44f,
            0.59f, -0.32f, -0.44f,
            0.0f,
            2.46f, 0.12f, 0.34f,
            2.52f, -0.12f, -0.34f,
            0f);

    private static final RigPose WEI_VEIL = new RigPose(
            0.26f, 0.24f, 0.0f,
            -0.54f, 0.12f, 0.18f,
            -0.74f, 0.34f, -0.16f,
            0.28f,
            1.56f, 0.18f, 0.28f,
            2.52f, -0.26f, -0.24f,
            0f);

    /** Pure rig evaluation (usable from both render path and headless verification checks). */
    public static RigPose sampleRig(Snapshot s, boolean reduced) {
        boolean wei = s.wei();
        RigPose base = wei ? WEI_IDLE : ZUO_IDLE;
        RigPose sprintPose = wei ? WEI_SPRINT : ZUO_SPRINT;

        // Subtle living breath sway.
        float breath = reduced ? 0f : (float) Math.sin(s.age() * 0.095) * 0.045f;
        RigPose idle = new RigPose(
                base.bodyYaw, base.bodyPitch + breath * 0.35f, base.bodyRoll,
                base.mainX + breath * 0.6f, base.mainY, base.mainZ + breath * 0.4f,
                base.offX - breath * 0.5f, base.offY, base.offZ - breath * 0.3f,
                base.stride,
                base.mWPitch + breath * 0.5f, base.mWYaw, base.mWRoll,
                base.oWPitch - breath * 0.4f, base.oWYaw, base.oWRoll,
                0f);

        if (wei && s.veilWeight() > 0.01) {
            idle = RigPose.lerp(idle, WEI_VEIL, (float) s.veilWeight());
        }

        float spMask = (s.isCombatActive() || s.isInspecting()) ? 0.12f : 1.0f;
        RigPose cur = RigPose.lerp(idle, sprintPose, (float) s.sprintWeight() * spMask);

        if (s.swapWeight() > 0.02 && !s.isCombatActive()) {
            float sw = (float) s.swapWeight();
            RigPose swapPose = new RigPose(
                    -0.18f, 0.14f, 0f,
                    -0.24f, 0.32f, 0.36f,
                    -1.22f, 0.38f, -0.12f,
                    0.18f,
                    1.05f, 0.15f, 0.35f,
                    2.20f, -0.18f, -0.25f,
                    sw);
            cur = RigPose.lerp(cur, swapPose, sw);
        }

        if (s.isCombatActive()) {
            RigPose movePose = wei
                    ? sampleWeiMove(s.action(), s.actionProgress())
                    : sampleZuoMove(s.action(), s.actionProgress());
            float env = (float) OperaKinematics.pulse(s.actionProgress(), 0.14, 0.78);
            cur = RigPose.lerp(cur, movePose, env);
        } else if (s.isInspecting()) {
            double p = s.inspectProgress();
            float lift = (float) OperaKinematics.pulse(p, 0.22, 0.78);
            float maskA = (float) OperaKinematics.pulse(p, 0.28, 0.68);
            float spin = reduced ? 0f : (float) Math.sin(p * Math.PI * 2.0) * 0.38f;
            RigPose insp = wei
                    ? new RigPose(
                            -0.10f, 0.02f, 0f,
                            -0.96f, 0.24f, 0.34f,
                            -1.12f, -0.22f, -0.32f,
                            0.18f,
                            0.82f + spin * 0.35f, 0.32f, 0.26f,
                            1.08f - spin * 0.45f, -0.32f, -0.30f,
                            maskA)
                    : new RigPose(
                            -0.10f, 0.02f, 0f,
                            -0.98f, 0.22f, 0.34f,
                            -1.20f, -0.18f, -0.28f,
                            0.14f,
                            0.74f + spin * 0.55f, 0.38f, 0.32f + spin * 0.3f,
                            0f, 0f, 0f,
                            maskA);
            cur = RigPose.lerp(cur, insp, lift);
        }
        return cur;
    }

    /** Each phase starts on a server beat. Brace for the partner, then cross the two sleeves. */
    private static RigPose duet(Action act,double p,boolean wei) {
        float snap=(float)OperaKinematics.smooth((p-.06)/.32);
        float sign=act==Action.R1_PHASE_2 ? -1 : 1;
        boolean cross=act==Action.R1_FINALE;
        float sweep=(1-2*snap)*sign;
        return new RigPose(.61f*sweep, .11f+.17f*snap, -.10f*sweep,
                -1.72f+.42f*snap, .72f*sweep, .32f+.27f*snap,
                cross ? -1.42f : -.63f+.21f*sweep, -.72f*sweep, -.48f,
                .41f+.38f*snap, 1.25f+.51f*snap, .18f*sweep,.61f*sweep,
                wei ? 1.48f+.24f*snap : 0, -.26f*sweep,-.52f*sweep,0);
    }

    private static RigPose scatter(double p,boolean wei) {
        float close=(float)OperaKinematics.smooth((p-.26)/.46);
        float spread=.98f-1.38f*close;
        return new RigPose(.26f-.52f*close, -.07f+.27f*close, .06f,
                -1.57f+.62f*close,spread,.75f-.5f*close,
                -1.62f+.44f*close,-spread,-.76f+.56f*close,
                .56f,1.16f+.55f*close,.25f*spread,.55f*spread,
                wei ? 1.7f : 0,-.24f*spread,-.46f*spread,0);
    }

    private static RigPose sampleZuoMove(Action act, double p) {
        float swing = (float) OperaKinematics.smooth(Math.clamp((p - 0.15) / 0.30, 0, 1));
        return switch (act) {
            case BASIC_1 -> new RigPose(
                    Mth.lerp(swing, 0.44f, -0.46f), 0.12f, 0f,
                    Mth.lerp(swing, -1.28f, -0.92f), Mth.lerp(swing, 0.54f, -0.62f), Mth.lerp(swing, 0.44f, -0.14f),
                    -0.44f, -0.26f, -0.24f,
                    0.34f,
                    Mth.lerp(swing, 0.72f, 1.88f), 0.18f, Mth.lerp(swing, 0.15f, 0.56f),
                    0f, 0f, 0f, 0f);
            case BASIC_2 -> new RigPose(
                    Mth.lerp(swing, -0.42f, 0.48f), 0.10f, 0f,
                    Mth.lerp(swing, -0.96f, -1.16f), Mth.lerp(swing, -0.58f, 0.62f), Mth.lerp(swing, -0.12f, 0.42f),
                    -0.58f, 0.18f, -0.22f,
                    0.32f,
                    Mth.lerp(swing, 1.72f, 1.24f), -0.24f, Mth.lerp(swing, -0.35f, 0.48f),
                    0f, 0f, 0f, 0f);
            case BASIC_3 -> {
                float yank = (float) OperaKinematics.smooth(Math.clamp((p - 0.58) / 0.24, 0, 1));
                yield new RigPose(
                        Mth.lerp(swing, 0.56f, -0.58f) + yank * 0.42f, 0.18f - yank * 0.10f, 0f,
                        Mth.lerp(swing, -1.52f, -1.26f) + yank * 0.48f,
                        Mth.lerp(swing, 0.62f, -0.36f) + yank * 0.56f,
                        Mth.lerp(swing, 0.48f, 0.08f) + yank * 0.30f,
                        -0.82f + yank * 0.25f, 0.28f, -0.24f,
                        0.48f,
                        Mth.lerp(swing, 0.65f, 1.96f) - yank * 0.95f, 0.20f, 0.35f,
                        0f, 0f, 0f, 0f);
            }
            case Q_CAST -> new RigPose(
                    Mth.lerp(swing, 0.42f, -0.38f), 0.16f, 0f,
                    Mth.lerp(swing, -1.15f, -1.67f), Mth.lerp(swing, 0.36f, -0.08f), 0.14f,
                    -0.52f, -0.28f, -0.28f,
                    0.46f,
                    Mth.lerp(swing, 0.92f, 1.66f), 0.06f, 0.12f,
                    0f, 0f, 0f, 0f);
            case Q_RECAST -> new RigPose(
                    0.48f, -0.06f, 0f,
                    -0.88f, 0.56f, 0.42f,
                    -1.08f, 0.48f, -0.18f,
                    -0.32f,
                    0.56f, 0.24f, 0.42f,
                    0f, 0f, 0f, 0f);
            case W_CAST -> new RigPose(
                    -0.28f, 0.06f, 0f,
                    -0.58f, 0.34f, 0.32f,
                    -1.42f, -0.08f, -0.14f,
                    0.26f,
                    0.96f, 0.22f, 0.36f,
                    0f, 0f, 0f, 0f);
            case W_LAND -> {
                float spring=(float)OperaKinematics.smooth((p-.19)/.43);
                yield new RigPose(.42f-.68f*spring,.43f-.39f*spring,.12f-.18f*spring,
                        -.32f-.94f*spring,.48f-.64f*spring,.54f,
                        -1.33f+.60f*spring,-.55f,.11f,
                        .94f-.65f*spring,1.75f-.86f*spring,.12f,.68f-.66f*spring,0,0,0,0);
            }
            case W_SWAP -> new RigPose(
                    0.34f, 0.14f, 0.08f,
                    -0.42f, 0.46f, 0.46f,
                    -0.96f, 0.38f, -0.22f,
                    0.38f,
                    1.34f, 0.18f, 0.44f,
                    0f, 0f, 0f, 0f);
            case E1_DASH -> new RigPose(
                    -.38f+.54f*swing, .38f-.13f*swing, -.11f,
                    -1.68f+.56f*swing, -.06f+.45f*swing, .14f,
                    0.46f, -0.28f, -0.34f,
                    0.54f,
                    1.62f, 0.05f, 0.16f,
                    0f, 0f, 0f, 0f);
            case E2_MASK -> new RigPose(
                    .28f-.54f*swing, .08f+.11f*swing, -.07f,
                    -1.10f-.48f*swing, .58f-1.04f*swing, .30f,
                    -1.64f, -.52f+.98f*swing, -.19f,
                    0.18f,
                    1.08f, 0.24f, 0.32f,
                    0f, 0f, 0f, 0.95f);
            case R1_OPEN -> new RigPose(
                    0.08f, -0.06f, 0f,
                    -1.68f, 0.48f, 0.42f,
                    -1.56f, -0.42f, -0.38f,
                    0.34f,
                    0.78f, 0.20f, 0.30f,
                    0f, 0f, 0f, 0f);
            case R1_PHASE_1, R1_PHASE_2, R1_FINALE -> duet(act,p,false);
            case R2_TOSS -> new RigPose(
                    -0.18f, -0.10f, 0f,
                    -0.66f, 0.34f, 0.32f,
                    -2.18f, 0.12f, -0.18f,
                    0.22f,
                    0.96f, 0.18f, 0.24f,
                    0f, 0f, 0f, 1.0f);
            case R2_SCATTER -> scatter(p,false);
            case SOLO_CURTAIN -> new RigPose(
                    -0.36f, 0.14f, 0f,
                    -1.12f, 0.64f, 0.56f,
                    -1.14f, -0.56f, -0.52f,
                    0.40f,
                    1.46f, 0.24f, 0.48f,
                    0f, 0f, 0f, 0f);
            case SOLO_HUNT -> sampleZuoMove(Action.E1_DASH, p);
            case SWAP_ARRIVE -> new RigPose(
                    0.28f, 0.08f, 0f,
                    -0.88f, 0.46f, 0.42f,
                    -0.96f, -0.22f, -0.32f,
                    0.34f,
                    0.92f, 0.22f, 0.34f,
                    0f, 0f, 0f, 0f);
        };
    }

    private static RigPose sampleWeiMove(Action act, double p) {
        float swing = (float) OperaKinematics.smooth(Math.clamp((p - 0.14) / 0.28, 0, 1));
        return switch (act) {
            case BASIC_1 -> new RigPose(
                    Mth.lerp(swing, 0.48f, -0.52f), 0.16f, 0f,
                    Mth.lerp(swing, -1.62f, -0.78f), Mth.lerp(swing, 0.48f, -0.66f), Mth.lerp(swing, 0.36f, -0.18f),
                    -0.38f, -0.28f, -0.32f,
                    0.42f,
                    Mth.lerp(swing, 0.92f, 1.92f), 0.22f, Mth.lerp(swing, 0.16f, 0.62f),
                    2.46f, -0.22f, -0.32f, 0f);
            case BASIC_2 -> new RigPose(
                    Mth.lerp(swing, -0.46f, 0.52f), 0.14f, 0f,
                    -0.22f, 0.42f, 0.38f,
                    Mth.lerp(swing, -0.64f, -1.48f), Mth.lerp(swing, -0.44f, 0.62f), Mth.lerp(swing, -0.34f, 0.16f),
                    0.38f,
                    1.72f, 0.16f, 0.26f,
                    Mth.lerp(swing, 2.32f, 1.26f), -0.26f, Mth.lerp(swing, -0.36f, -0.68f), 0f);
            case BASIC_3 -> new RigPose(
                    Mth.lerp(swing, 0.16f, -0.12f), 0.24f, 0f,
                    Mth.lerp(swing, -1.36f, -1.08f), Mth.lerp(swing, 0.74f, -0.62f), Mth.lerp(swing, 0.58f, -0.24f),
                    Mth.lerp(swing, -1.30f, -1.04f), Mth.lerp(swing, -0.72f, 0.62f), Mth.lerp(swing, -0.56f, 0.24f),
                    0.54f,
                    Mth.lerp(swing, 0.94f, 1.82f), 0.24f, Mth.lerp(swing, 0.22f, 0.64f),
                    Mth.lerp(swing, 1.12f, 1.84f), -0.24f, Mth.lerp(swing, -0.22f, -0.64f), 0f);
            case Q_CAST -> new RigPose(
                    -0.42f, 0.34f, 0f,
                    -1.56f, -0.06f, 0.08f,
                    0.52f, -0.36f, -0.42f,
                    0.62f,
                    1.62f, 0.04f, 0.10f,
                    2.58f, -0.18f, -0.34f, 0f);
            case Q_RECAST -> new RigPose(
                    Mth.lerp(swing, -0.56f, 0.54f), 0.26f, 0f,
                    -1.36f, Mth.lerp(swing, -0.34f, 0.48f), 0.22f,
                    -1.42f, Mth.lerp(swing, 0.38f, -0.44f), -0.22f,
                    0.58f,
                    1.66f, 0.12f, 0.34f,
                    1.68f, -0.14f, -0.36f, 0f);
            case W_CAST -> new RigPose(
                    0.24f, 0.26f, 0f,
                    -0.96f, -0.46f, -0.14f,
                    -0.98f, 0.46f, 0.14f,
                    0.34f,
                    1.42f, 0.28f, 0.42f,
                    2.26f, -0.28f, -0.42f, 0f);
            case E1_DASH, SOLO_HUNT -> new RigPose(
                    0.06f, 0.44f, 0f,
                    0.46f, 0.56f, 0.68f,
                    0.44f, -0.56f, -0.68f,
                    0.64f,
                    2.34f, 0.14f, 0.34f,
                    2.44f, -0.14f, -0.34f, 0f);
            case E2_MASK -> new RigPose(
                    0.38f, 0.20f, -0.14f,
                    0.26f, 0.42f, 0.44f,
                    -1.24f, 0.34f, -0.16f,
                    0.46f,
                    2.12f, 0.16f, 0.30f,
                    1.54f, -0.24f, -0.40f, 0f);
            case R1_OPEN -> new RigPose(
                    0.0f, -0.06f, 0f,
                    -1.58f, 0.64f, 0.58f,
                    -1.52f, -0.62f, -0.56f,
                    0.40f,
                    0.96f, 0.24f, 0.32f,
                    1.14f, -0.24f, -0.32f, 0f);
            case R1_PHASE_1, R1_PHASE_2, R1_FINALE -> duet(act,p,true);
            case R2_TOSS -> new RigPose(
                    -0.14f, -0.06f, 0f,
                    -0.52f, 0.42f, 0.42f,
                    -2.14f, 0.14f, -0.20f,
                    0.24f,
                    1.44f, 0.16f, 0.24f,
                    2.20f, -0.20f, -0.24f, 1.0f);
            case R2_SCATTER -> scatter(p,true);
            case W_LAND, W_SWAP, SOLO_CURTAIN -> new RigPose(
                    -0.18f, 0.16f, 0f,
                    -1.08f, 0.68f, 0.62f,
                    -1.04f, -0.66f, -0.60f,
                    0.44f,
                    1.56f, 0.22f, 0.44f,
                    1.64f, -0.22f, -0.44f, 0f);
            case SWAP_ARRIVE -> new RigPose(
                    0.22f, 0.14f, 0f,
                    -0.82f, 0.52f, 0.48f,
                    -0.92f, -0.44f, -0.44f,
                    0.42f,
                    1.18f, 0.22f, 0.36f,
                    2.12f, -0.22f, -0.36f, 0f);
        };
    }

    /** Applies the articulated third-person pose to {@link HumanoidModel} with waist-pivoted shoulder welding. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor == null || !actor.isAlive() || actor.isSpectator()
                || !actor.getMainHandItem().is(ModItems.RED_THREAD.get())) {
            return;
        }
        if (state.isFallFlying || state.swimAmount > 0.1f) return;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = OperaPoseTracker.sampleActor(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;

        float crouchXRot = state.isCrouching ? 0.48f : 0f;
        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = rig.bodyYaw() * mirror;
        float bodyPitch = rig.bodyPitch() * leanScale;
        float bodyRoll = rig.bodyRoll() * mirror * leanScale;

        model.body.yRot = bodyYaw;
        model.body.xRot = crouchXRot + bodyPitch;
        model.body.zRot = bodyRoll;

        // Waist-pivoted torso offset keeping legs anchored and shoulders welded.
        float waistDz = -10.0f * Mth.sin(bodyPitch);
        float waistDy = 10.0f * (1.0f - Mth.cos(bodyPitch));
        float waistDx = 10.0f * Mth.sin(bodyRoll);
        float ageScale = state.ageScale > 0f ? state.ageScale : 1.0f;

        model.body.x = waistDx;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;
        model.head.x = waistDx;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;
        model.head.yRot -= bodyYaw * 0.42f;

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + Mth.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - Mth.sin(bodyRoll) * 5.0f * ageScale;

        ModelPart mainArm = left ? model.leftArm : model.rightArm;
        ModelPart offArm = left ? model.rightArm : model.leftArm;

        // Blend walk swing gently into idle arms while keeping active combat crisp.
        float walkWeight = (snap.isCombatActive() || snap.isInspecting())
                ? 0.08f
                : Math.clamp(state.walkAnimationSpeed * 0.55f, 0f, 0.48f);
        float walkOsc = Mth.cos(state.walkAnimationPos * 0.6662f) * walkWeight;

        mainArm.xRot = rig.mainX() + walkOsc * 0.45f;
        mainArm.yRot = rig.mainY() * mirror;
        mainArm.zRot = rig.mainZ() * mirror;

        if (actor.getOffhandItem().isEmpty() || snap.wei()) {
            offArm.xRot = rig.offX() - walkOsc * 0.45f;
            offArm.yRot = rig.offY() * mirror;
            offArm.zRot = rig.offZ() * mirror;
        }

        if (!state.isPassenger) {
            float stand = Math.clamp(1f - state.walkAnimationSpeed * 1.4f, 0f, 1f);
            float combatBlend = (snap.isCombatActive() || snap.isInspecting()) ? Math.max(stand, 0.72f) : stand;
            if (combatBlend > 0.01f) {
                model.rightLeg.xRot += combatBlend * (rig.stride() * 0.34f * mirror - bodyPitch * 0.18f);
                model.leftLeg.xRot += combatBlend * (-rig.stride() * 0.34f * mirror + bodyPitch * 0.16f);
                model.rightLeg.yRot += combatBlend * bodyYaw * 0.30f;
                model.leftLeg.yRot += combatBlend * bodyYaw * 0.30f;
            }
        }
    }

    /**
     * Replaces vanilla static held rendering with articulated wrist-mounted weapon models
     * (Hu Zuo: {@code red_thread}; Hu Wei: {@code opera_long} in main hand + {@code opera_short} in off-hand)
     * plus optional inspect / mask-swap companion mask in third-person.
     */
    public static boolean submit(
            ArmedModel<?> parent, ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        if (!item.is(ModItems.RED_THREAD.get())
                || !(parent instanceof PlayerModel model)
                || !(state instanceof AvatarRenderState avatar)
                || avatar.isInvisible || avatar.isSpectator
                || !ClientDataHolder.modEnabled()) {
            return false;
        }
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(HeroStage.actor(avatar) instanceof LivingEntity actor) || !actor.isAlive()) {
            return false;
        }
        if (actor != mc.player && !HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return false;
        var costume = TwinClient.pose(avatar.id);
        if (costume == null) return false;

        // Only draw once on main-arm callback (draws main weapon, Wei's off-hand short blade, and inspect mask).
        if (arm != state.mainArm) return true;

        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        Snapshot snap = OperaPoseTracker.sampleActor(actor, partial);
        RigPose rig = sampleRig(snap, LobbyClient.reducedMotion());

        boolean left = state.mainArm == HumanoidArm.LEFT;
        float mirror = left ? -1f : 1f;
        ModelPart mainBone = left ? model.leftArm : model.rightArm;
        ModelPart offBone = left ? model.rightArm : model.leftArm;

        boolean wei = costume.wei();
        float mainSign = left ? 1f : -1f;
        float offSign = -mainSign;

        // 1. Main-hand weapon mounted cleanly at the wrist with dynamic articulation.
        renderWristPart(actor, mainBone, wei ? "opera_long" : "red_thread",
                mainSign * 0.8f, 10.0f, -2.1f,
                rig.mWPitch(), rig.mWYaw() * mirror, rig.mWRoll() * mirror,
                wei ? 0.86f : 0.88f, stack, collector, light);

        // 2. Hu Wei's off-hand short blade mounted on off-arm wrist (even when vanilla offhand stack is empty).
        if (wei) {
            renderWristPart(actor, offBone, "opera_short",
                    offSign * 0.8f, 10.0f, -2.1f,
                    rig.oWPitch(), rig.oWYaw() * mirror, rig.oWRoll() * mirror,
                    0.82f, stack, collector, light);
        }

        // 3. Companion mask during third-person inspect / E2 disguise / R2 toss / F swap.
        if (rig.inspectMaskAlpha() > 0.05f) {
            float mScale = 0.56f * (0.5f + 0.5f * rig.inspectMaskAlpha());
            renderWristPart(actor, offBone, wei ? "opera_zuo_mask" : "opera_wei_mask",
                    offSign * 1.4f, 10.8f, -3.2f,
                    0.22f, -0.35f * mirror, 0.14f * mirror,
                    mScale, stack, collector, light);
        }

        return true;
    }

    private static void renderWristPart(
            LivingEntity actor, ModelPart bone, String modelId,
            float xPx, float yPx, float zPx,
            float pitch, float yaw, float roll, float scale,
            PoseStack stack, SubmitNodeCollector collector, int light) {
        var mesh = ModItems.RED_THREAD.get().getDefaultInstance();
        mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", modelId));
        stack.pushPose();
        try {
            bone.translateAndRotate(stack);
            stack.translate(xPx / 16f, yPx / 16f, zPx / 16f);
            stack.mulPose(new Matrix4f()
                    .rotateY(yaw)
                    .rotateZ(roll)
                    .rotateX(pitch)
                    .scale(scale, -scale, -scale));
            ClientItemRenderer.submit(actor, mesh, ItemDisplayContext.NONE, stack, collector, light);
        } finally {
            stack.popPose();
        }
    }
}
