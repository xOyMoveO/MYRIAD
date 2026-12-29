package com.myriad.client.firstperson.ranged;

import com.myriad.character.skills.qinuo.OrbitRules;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.QinuoClient;
import com.myriad.registry.ModItems;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;

/**
 * First-person view for Qinuo's Orbit variable rifle and Sky Armor arms.
 * Delegates all camera-space math to {@link OrbitRifleKinematics} and reads synchronized
 * pose cues from {@link OrbitPoseTracker} for continuous, frame-idempotent rendering.
 */
public final class OrbitRifleView {
    private static final String[] GUNS = {"orbit_rifle", "orbit_pierce", "orbit_suppress", "orbit_rail"};

    private OrbitRifleView() {}

    public static void inspect() {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        var v = QinuoClient.view();
        if (p == null || v == null || v.mode() != 0 || v.assembly() > 0 || v.reload() > 0
                || p.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        double now = p.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var track = OrbitPoseTracker.get(p);
        if (track.inspectProgress(now) > 0.0) return;
        track.startInspect(now);
    }

    public static void interrupt() {
        var p = Minecraft.getInstance().player;
        if (p != null) {
            var track = OrbitPoseTracker.peek(p);
            if (track != null) track.cancelInspect();
        }
    }

    private static void part(HandRenderContext e, String id, double x, double y, double z, float scale) {
        if (scale <= 0.01f) return;
        var stack = e.getPoseStack();
        var item = e.getItemStack().copy();
        item.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:" + id));
        stack.pushPose();
        stack.translate(x, y, z);
        stack.scale(scale, scale, scale);
        ClientItemRenderer.submit(Minecraft.getInstance().player, item, ItemDisplayContext.NONE,
                stack, e.getSubmitNodeCollector(), e.getPackedLight());
        stack.popPose();
    }

    public static boolean render(HandRenderContext e) {
        var p = Minecraft.getInstance().player;
        var v = QinuoClient.view();
        if (p == null || v == null || e.isCanceled()) return false;
        if (e.getHand() == InteractionHand.OFF_HAND) {
            if (p.getOffhandItem().isEmpty() && p.getMainHandItem().is(ModItems.ORBIT.get())) {
                e.setCanceled(true);
                return true;
            }
            return false;
        }
        if (e.getHand() != InteractionHand.MAIN_HAND || !e.getItemStack().is(ModItems.ORBIT.get())) return false;
        e.setCanceled(true);
        if (v.remote()) return true;

        float partial = Math.clamp(e.getPartialTick(), 0f, 1f);
        double time = p.tickCount + partial;
        boolean reduced = LobbyClient.reducedMotion();
        boolean leftHand = p.getMainArm() == HumanoidArm.LEFT;

        OrbitPoseTracker.syncLocal(p, time);
        var track = OrbitPoseTracker.get(p);

        float liveArmorLock = QinuoClient.armor(p, partial);
        double armorLock = track.armorDisengageLock(time, liveArmorLock);
        double disengageProg = track.progress(track.disengageStart, OrbitRifleKinematics.DISENGAGE_TICKS, time);
        boolean armorVisible = v.mode() == 3 || v.assembly() > 0 || armorLock > 0.02;
        boolean rifleVisible = v.mode() != 3;

        double shotAge = track.age(track.shotStartTime, time);
        // Fallback if server recoil arrived before payload
        if (!Double.isFinite(shotAge) && v.recoil() > 0) {
            shotAge = Math.max(0.0, (4.0 - v.recoil()) + partial);
        }

        // Continuous reload progress combining tracker start time, authoritative reload state,
        // and smooth fast-forward completion when active/perfect reload ends early.
        double reloadProg = track.sampleReloadProgress(time, v.reload(), v.source(), partial);
        boolean reloading = reloadProg > 0.0;

        double inspectProg = (v.mode() == 0 && v.assembly() == 0 && !reloading) ? track.inspectProgress(time) : 0.0;
        double wFirstProg = track.progress(track.wFirstStart, track.wFirstDuration, time);
        double wSecondProg = track.progress(track.wSecondStart, track.wSecondDuration, time);
        // Safety fallback if blade window is active without packet
        if (v.mode() == 3 && wFirstProg <= 0.0 && wSecondProg <= 0.0 && v.w() > 68) {
            wSecondProg = Math.clamp((80.0 - v.w() + partial) / 12.0, 0.0, 0.999);
        }

        boolean wantSprint = p.isSprinting() && !reloading && inspectProg <= 0.0 && shotAge >= 4.5
                && v.assembly() == 0 && wFirstProg <= 0.0 && wSecondProg <= 0.0
                && track.progress(track.qChargeStart, track.qChargeDuration, time) <= 0.0
                && track.progress(track.rChargeStart, track.rChargeDuration, time) <= 0.0;
        double sprintBlend = track.sampleSprint(time, wantSprint);

        boolean active = inspectProg > 0.0 || reloading || shotAge < 5.0 || v.assembly() > 0
                || track.progress(track.qChargeStart, track.qChargeDuration, time) > 0.0
                || track.age(track.qFireStart, time) < 8.0
                || wFirstProg > 0.0 || wSecondProg > 0.0
                || track.progress(track.rChargeStart, track.rChargeDuration, time) > 0.0
                || track.age(track.dashStartTime, time) < 7.0;

        // Lock vanilla equip bob so ITEM_MODEL variant updates never drop the rifle; swapAge drives transitions.
        e.holdEquipped();

        var stack = e.getPoseStack();
        stack.pushPose();
        WeaponMicroMotion.apply(e, reduced ? 0.08 : 0.32, active);

        if (armorVisible) {
            var armorIn = new OrbitRifleKinematics.ArmorInput(
                    reduced,
                    liveArmorLock > 0.01 ? liveArmorLock : armorLock,
                    time,
                    sprintBlend,
                    track.age(track.leftArmorShotTime, time),
                    track.age(track.rightArmorShotTime, time),
                    track.progress(track.qChargeStart, track.qChargeDuration, time),
                    track.age(track.qFireStart, time),
                    wFirstProg,
                    wSecondProg,
                    track.age(track.dashStartTime, time),
                    track.progress(track.rChargeStart, track.rChargeDuration, time),
                    track.age(track.rFireStart, time),
                    liveArmorLock > 0.01 ? 0.0 : disengageProg);
            var pair = OrbitRifleKinematics.sampleArmor(armorIn);
            renderArmorSide(e, pair.left(), -1);
            renderArmorSide(e, pair.right(), 1);
        }

        if (rifleVisible) {
            var rifleIn = new OrbitRifleKinematics.RifleInput(
                    v.gun(),
                    leftHand,
                    reduced,
                    sprintBlend,
                    p.walkAnimation.position(partial),
                    Math.clamp(p.walkAnimation.speed(partial), 0f, 1f),
                    0.0,
                    shotAge,
                    v.gun(),
                    track.shotParity,
                    track.age(track.swapStartTime, time),
                    reloadProg,
                    reloading,
                    track.age(track.perfectPulseTime, time),
                    track.age(track.commandStartTime, time),
                    track.commandFormation,
                    track.age(track.dashStartTime, time),
                    track.dashSideRelative(p),
                    inspectProg,
                    v.assembly() > 0 ? liveArmorLock : 0.0,
                    disengageProg);
            var pose = OrbitRifleKinematics.sampleRifle(rifleIn);

            // Escort drones flanking above during inspection beat 3.
            if (pose.droneAlpha() > 0.03) {
                float dScale = (float) (pose.droneAlpha() * 0.46);
                renderInspectDrone(e, "orbit_falcon",
                        pose.leftDroneX(), pose.leftDroneY(), pose.leftDroneZ(),
                        pose.leftDroneYaw(), pose.leftDronePitch(), pose.leftDroneRoll(), dScale);
                renderInspectDrone(e, "orbit_chongming",
                        pose.rightDroneX(), pose.rightDroneY(), pose.rightDroneZ(),
                        pose.rightDroneYaw(), pose.rightDronePitch(), pose.rightDroneRoll(), dScale);
            }

            stack.pushPose();
            stack.translate(pose.x(), pose.y(), pose.z());
            stack.rotate(Axis.YP.rotation((float) pose.yaw()));
            stack.rotate(Axis.ZP.rotation((float) pose.roll()));
            stack.rotate(Axis.XP.rotation((float) pose.pitch()));
            // Place trigger in palm; magazine well shares this local basis.
            stack.translate(0.0, 0.103, -0.108);
            part(e, GUNS[pose.displayForm()], 0, 0, 0, (float) pose.scale());

            stack.pushPose();
            stack.translate(pose.magX(), pose.magY(), pose.magZ());
            stack.rotate(Axis.ZP.rotation((float) pose.magRoll()));
            stack.rotate(Axis.XP.rotation((float) pose.magPitch()));
            part(e, "orbit_mag", 0, 0, 0, (float) pose.magScale());
            stack.popPose();
            stack.popPose();
        }

        stack.popPose();
        return true;
    }

    private static void renderInspectDrone(HandRenderContext e, String modelId,
                                           double x, double y, double z,
                                           double yaw, double pitch, double roll, float scale) {
        var stack = e.getPoseStack();
        stack.pushPose();
        stack.translate(x, y, z);
        stack.rotate(Axis.YP.rotation((float) yaw));
        stack.rotate(Axis.ZP.rotation((float) roll));
        stack.rotate(Axis.XP.rotation((float) pitch));
        part(e, modelId, 0, 0, 0, scale);
        stack.popPose();
    }

    private static void renderArmorSide(HandRenderContext e, OrbitRifleKinematics.ArmorArmPose arm, int sign) {
        if (arm.armScale() <= 0.01 && arm.podScale() <= 0.01 && arm.barrelScale() <= 0.01) return;
        var stack = e.getPoseStack();
        stack.pushPose();
        stack.translate(arm.x(), arm.y(), arm.z());
        stack.rotate(Axis.ZP.rotation((float) arm.roll()));
        stack.rotate(Axis.YP.rotation((float) arm.yaw()));
        stack.rotate(Axis.XP.rotation((float) arm.pitch()));
        part(e, "qinuo_garb_arm", 0, 0, 0, (float) arm.armScale());
        part(e, "qinuo_garb_pod", arm.podX(), arm.podY(), arm.podZ(), (float) arm.podScale());
        part(e, sign < 0 ? "orbit_suppress" : "orbit_rail", 0, 0.06, arm.barrelZ(), (float) arm.barrelScale());
        if (arm.bladeVisible()) {
            stack.pushPose();
            stack.translate(arm.bladeX(), arm.bladeY(), arm.bladeZ());
            stack.rotate(Axis.YP.rotation((float) arm.bladeYaw()));
            stack.rotate(Axis.ZP.rotation((float) arm.bladeRoll()));
            stack.rotate(Axis.XP.rotation((float) arm.bladePitch()));
            part(e, "qinuo_garb_blade", 0, 0, 0, (float) arm.bladeScale());
            stack.popPose();
        }
        stack.popPose();
    }
}
