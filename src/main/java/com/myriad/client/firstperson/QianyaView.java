package com.myriad.client.firstperson;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.QianyaKinematics.Pose;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * ADR 0009 weapon-only first-person renderer for Qianya (千牙):
 * delegates 6-DOF kinematics to {@link QianyaKinematics} and shared client state to
 * {@link QianyaPoseTracker} so first-person, third-person ({@link QianyaHeldView}), and
 * exoskeleton cosmetics stay synchronized with zero protocol changes.
 */
public final class QianyaView {
    public record Sample(Vector3f grip, Quaternionf rotation, float scale) {}

    private QianyaView() {}

    /** World-only impact camera roll (strictly <= 0.72 deg, real-time unscaled decay). */
    public static void applyImpact(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getCameraEntity() != mc.player
                || !mc.options.getCameraType().isFirstPerson() || mc.gui.screen() != null
                || !ClientDataHolder.modEnabled() || !"yinzhe".equals(ClientDataHolder.characterId())
                || LobbyClient.reducedMotion() || QianyaPoseTracker.cameraStrength() <= 0f) {
            return;
        }
        float roll = QianyaPoseTracker.sampleCameraRoll();
        if (roll != 0f) {
            stack.rotateDegrees(Axis.ZP, mc.player.getMainArm() == HumanoidArm.LEFT ? -roll : roll);
        }
    }

    public static boolean receive(AbilityVfxPayload packet) {
        return QianyaPoseTracker.receiveVfx(packet);
    }

    public static int stage(Entity actor, boolean mark) {
        return QianyaPoseTracker.stage(actor, mark);
    }

    static void receivePose(WeaponPosePayload packet, LivingEntity actor) {
        QianyaPoseTracker.receivePose(packet, actor);
    }

    public static boolean testStaleFence() {
        return QianyaPoseTracker.testStaleFence();
    }

    public static void inspect() {
        QianyaPoseTracker.startInspect();
    }

    public static void tick() {
        QianyaPoseTracker.tick();
    }

    public static void reset() {
        QianyaPoseTracker.resetAll();
    }

    /** Deterministic camera-space pose sampler preserving existing HeroGarbChecks contract. */
    public static Sample samplePose(Move move, double t, boolean leftHand) {
        var s = QianyaKinematics.sampleMovePose(move, t, leftHand);
        return new Sample(s.grip(), s.rotation(), s.scale());
    }

    private static void addRibbonQuad(List<Quad> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                                      int color, float alpha, int material, float u0, float u1, boolean leftHand) {
        if (alpha <= 0.01f) return;
        if (leftHand) {
            out.add(new Quad(b, a, d, c, color, alpha, material, false, u1, u0));
            out.add(new Quad(c, d, a, b, color, alpha, material, true, u1, u0));
        } else {
            out.add(new Quad(a, b, c, d, color, alpha, material, false, u0, u1));
            out.add(new Quad(d, c, b, a, color, alpha, material, true, u0, u1));
        }
    }

    private static Vec3 arcPoint(double f, Move move, boolean full, boolean leftHand, boolean outer) {
        boolean reverse = move == Move.SECOND;
        boolean thrust = move == Move.THIRD || move == Move.NEEDLE || move == Move.PURSUE;
        boolean wide = move == Move.CLEAVE || move == Move.FINAL || move == Move.LINE || move == Move.BOUNDARY || full;
        double u = reverse ? (1.0 - f) : f;
        double x, y, z;
        if (thrust) {
            double r = outer ? 0.16 : 0.05;
            x = 0.22 - 0.14 * u + (outer ? r : -r * 0.4);
            y = -0.26 + 0.09 * u + (outer ? 0.05 : -0.04);
            z = -0.62 - 0.86 * u;
        } else {
            double ang = (u - 0.5) * (wide ? 2.30 : 1.90);
            double rad = (outer ? 0.72 : 0.45) + (wide ? 0.08 : 0.0);
            x = Math.sin(ang) * rad + 0.04;
            y = -0.24 + (reverse ? 0.28 * (u - 0.5) : -0.16 * (u - 0.5)) - 0.10 * Math.cos(ang);
            z = -0.78 - Math.cos(ang) * (outer ? 0.36 : 0.18);
        }
        return new Vec3(leftHand ? -x : x, y, z);
    }

    private static void renderSlashTrail(HandRenderContext e, Move move, double t, boolean full, boolean leftHand) {
        if (move == null || LobbyClient.reducedMotion() || ClientPreferences.Option.EFFECTS.value() <= 0) return;
        boolean slash = switch (move) {
            case FIRST, SECOND, THIRD, FINAL, CLEAVE, NEEDLE, PURSUE, STEP, LINE, BOUNDARY, CLOSE_FIELD -> true;
            default -> false;
        };
        if (!slash) return;
        double startT = 0.14, endT = 0.84;
        if (t <= startT || t >= endT) return;
        double phase = (t - startT) / (endT - startT);
        double env = Math.sin(Math.PI * Math.clamp(phase, 0.0, 1.0)) * (1.0 - 0.28 * phase);
        if (env <= 0.02) return;

        int segs = 10;
        double head = Math.min(1.0, phase * 1.52);
        double tail = Math.max(0.0, head - 0.68);
        if (head - tail < 0.05) return;

        List<Quad> quads = new ArrayList<>(segs * 6);
        int mat = AbilityVfxMaterials.YINZHE_SLASH;
        int innerCol = move == Move.BOUNDARY ? 0x7A21B8 : (full ? 0x621899 : 0x2A0B4A);
        int edgeCol = switch (move) {
            case LINE -> 0xF78CFF;
            case BOUNDARY -> 0xFFE07A;
            case PURSUE -> 0xB87CFF;
            default -> full ? 0x86FFD0 : 0x4BF8B4;
        };
        for (int i = 0; i < segs; i++) {
            double f0 = tail + (head - tail) * (i / (double) segs);
            double f1 = tail + (head - tail) * ((i + 1) / (double) segs);
            double s0 = Math.sin(Math.PI * (i / (double) segs));
            double s1 = Math.sin(Math.PI * ((i + 1) / (double) segs));
            Vec3 o0 = arcPoint(f0, move, full, leftHand, true);
            Vec3 o1 = arcPoint(f1, move, full, leftHand, true);
            Vec3 i0 = arcPoint(f0, move, full, leftHand, false);
            Vec3 i1 = arcPoint(f1, move, full, leftHand, false);
            Vec3 m0 = i0.lerp(o0, 0.56);
            Vec3 m1 = i1.lerp(o1, 0.56);
            float aSeg = (float) (env * (0.34 + 0.66 * (s0 + s1) * 0.5));
            float u0 = (float) (i / (double) segs);
            float u1 = (float) ((i + 1) / (double) segs);
            addRibbonQuad(quads, m0, m1, i1, i0, innerCol, aSeg * 0.80f, mat, u0, u1, leftHand);
            addRibbonQuad(quads, o0, o1, m1, m0, edgeCol, aSeg * 0.96f, mat, u0, u1, leftHand);
            Vec3 g0 = i0.lerp(o0, 1.15);
            Vec3 g1 = i1.lerp(o1, 1.15);
            addRibbonQuad(quads, g0, g1, o1, o0, 0xF9DA82, aSeg * 0.58f, mat, u0, u1, leftHand);
        }
        AttackTrailRenderer.submit(e, quads);
    }

    public static boolean render(HandRenderContext e) {
        var p = Minecraft.getInstance().player;
        if (p == null || e.isCanceled() || e.getHand() != InteractionHand.MAIN_HAND
                || !e.getItemStack().is(ModItems.QIANYA.get()) || !ClientDataHolder.modEnabled()) {
            return false;
        }
        // Prevent vanilla equipProgress dip when swapping between qianya and qianya_open models.
        e.holdEquipped();

        double now = p.tickCount + e.getPartialTick();
        boolean leftHand = p.getMainArm() == HumanoidArm.LEFT;
        int side = leftHand ? -1 : 1;
        var track = QianyaPoseTracker.getOrCreate(p);

        boolean full = QianyaPoseTracker.isTransformed(p);
        boolean reduced = LobbyClient.reducedMotion();
        float motion = reduced ? 0.45f : 1.0f;

        double activeT = 0.0;
        boolean activeMove = false;
        double vibe = track.hitVibe(now, motion);
        if (track.move != null) {
            double rawT = track.rawProgress(now);
            if (rawT >= 0.0 && rawT < 1.0) {
                activeT = rawT;
                activeMove = true;
            } else if (rawT >= 1.0) {
                track.move = null;
            }
        }

        float swing = !activeMove ? e.getSwingProgress() : 0f;
        boolean sprinting = p.isSprinting() && !activeMove && swing == 0f;
        if (activeMove || swing > 0f || sprinting || ClientDataHolder.buffTicks("g1_stun") > 0) {
            track.inspect = -100.0;
        }
        track.stepWeights(now, sprinting, full);

        double inspectU = (!activeMove && swing == 0f) ? track.inspectProgress(now) : -1.0;
        boolean inspecting = inspectU >= 0.0 && inspectU <= 1.0;

        Pose target;
        if (activeMove) {
            target = QianyaKinematics.sampleMove(track.move, activeT);
        } else if (swing > 0f) {
            int step = ClientDataHolder.syncedCounter("yz_stage");
            Move airMove = switch (step) {
                case 1 -> Move.SECOND;
                case 2 -> Move.THIRD;
                case 3 -> Move.FINAL;
                default -> Move.FIRST;
            };
            target = QianyaKinematics.sampleMove(airMove, swing);
        } else if (inspecting) {
            target = QianyaKinematics.sampleInspect(inspectU, reduced);
        } else {
            target = Pose.ZERO;
        }

        double blendU = (now - track.blendStart) / QianyaPoseTracker.BLEND_TICKS;
        Pose poseDelta = blendU >= 0.0 && blendU < 1.0
                ? track.blendFrom.lerp(target, QianyaKinematics.smooth(blendU))
                : target;
        track.lastPose = poseDelta;

        double breathAmp = (full ? 0.015 : 0.010) * motion;
        double breath = Math.sin(now * (full ? 0.145 : 0.095)) * breathAmp;
        double wHoldQuiver = (ClientDataHolder.buffTicks("yz_hook") > 0
                || (activeMove && (track.move == Move.FOLLOW_READY || track.move == Move.LINE_READY))) && !reduced
                ? Math.sin(now * 1.65) * 0.013 : 0.0;

        // Pass the smoothly-decayed sprintWeight directly so sprinting straight into an attack
        // or skill blends smoothly out of sprint over ~2.5 ticks instead of snapping on frame 0.
        double walkPhase = p.walkAnimation.position(e.getPartialTick()) * 0.6662;
        var sample = QianyaKinematics.compose(poseDelta, track.sprintWeight, track.formWeight, walkPhase,
                inspecting ? inspectU : -1.0, vibe, breath, wHoldQuiver, motion, leftHand);

        var pose = e.getPoseStack();
        pose.pushPose();
        try {
            WeaponMicroMotion.apply(e, 0.52, activeMove || swing > 0f || inspecting);
            pose.translate(sample.grip().x, sample.grip().y, sample.grip().z);
            pose.rotate(sample.rotation());
            float size = sample.scale();
            pose.scale(size, size, size);

            boolean jawsOpen = track.jawsOpen(now, full);
            var mesh = e.getItemStack().copy();
            if (jawsOpen) {
                mesh.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:qianya_open"));
            }
            ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, pose, e.getSubmitNodeCollector(), e.getPackedLight());

            // Living-chitin inspect: baby Gu beetle crawls cleanly out of the open maw channel & flutters toward camera.
            if (inspecting) {
                var bug = QianyaKinematics.sampleInspectBug(inspectU, reduced);
                if (bug.visible()) {
                    pose.pushPose();
                    try {
                        pose.translate(bug.localOffset().x * side, bug.localOffset().y, bug.localOffset().z);
                        pose.rotate(Axis.YP.rotation(bug.yawRad() * side));
                        pose.rotate(Axis.XP.rotation(bug.pitchRad()));
                        pose.rotate(Axis.ZP.rotation(bug.rollRad() * side));
                        pose.scale(bug.scale(), bug.scale(), bug.scale());
                        var bugMesh = e.getItemStack().copy();
                        bugMesh.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:yinzhe_garb_child"));
                        ClientItemRenderer.submit(p, bugMesh, ItemDisplayContext.NONE, pose,
                                e.getSubmitNodeCollector(), e.getPackedLight());
                    } finally {
                        pose.popPose();
                    }
                }
            }
        } finally {
            pose.popPose();
        }

        if (activeMove) {
            renderSlashTrail(e, track.move, activeT, full, leftHand);
        }
        e.setCanceled(true);
        return true;
    }
}
