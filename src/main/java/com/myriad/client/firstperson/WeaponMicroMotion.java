package com.myriad.client.firstperson;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.input.MeleeAttackBuffer;
import com.myriad.client.platform.HandRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Local viewmodel motion in camera space. All render passes sample the same tick state. */
public final class WeaponMicroMotion {
    private static final double FREQUENCY = .64;
    private static LocalPlayer owner;
    private static Object level;
    private static Item weapon;
    private static String role;
    private static HumanoidArm arm;
    private static float yaw, pitch;
    private static double vertical;
    private static double lastFrame = Double.NaN;
    private static double activityWeight = 1;
    private static Vec3 position = Vec3.ZERO;
    private static Vec3 previous = Vec3.ZERO;
    private static Vec3 velocity = Vec3.ZERO;

    private WeaponMicroMotion() {}

    public static void tick(LocalPlayer player) {
        var mc = Minecraft.getInstance();
        if (!FirstPersonArmVisibility.hidePlayerArms() || !player.isAlive()) {
            owner = null;
            return;
        }
        if (mc.isPaused()) return;
        float nextYaw = player.getYRot(), nextPitch = player.getXRot();
        double nextVertical = player.getDeltaMovement().y;
        var nextWeapon = player.getMainHandItem().getItem();
        var nextRole = ClientDataHolder.characterId();
        var nextArm = player.getMainArm();
        if (owner != player || level != mc.level || weapon != nextWeapon || arm != nextArm
                || !java.util.Objects.equals(role, nextRole)) {
            owner = player;
            level = mc.level;
            weapon = nextWeapon;
            role = nextRole;
            arm = nextArm;
            position = previous = velocity = Vec3.ZERO;
            lastFrame = Double.NaN;
            activityWeight = 1;
        } else {
            Vec3 target = new Vec3(-clamp(Mth.wrapDegrees(nextYaw - yaw) * .0017, .062),
                    clamp((nextPitch - pitch) * .0015, .045),
                    clamp((nextVertical - vertical) * .042, .025));
            previous = position;
            Vec3 error = position.subtract(target);
            Vec3 step = velocity.add(error.scale(FREQUENCY));
            double decay = Math.exp(-FREQUENCY);
            position = target.add(error.add(step).scale(decay));
            velocity = velocity.subtract(step.scale(FREQUENCY)).scale(decay);
        }
        yaw = nextYaw;
        pitch = nextPitch;
        vertical = nextVertical;
    }

    public static void apply(HandRenderContext event, double amplitude, boolean active) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || !FirstPersonArmVisibility.hidePlayerArms()) return;
        float partial = Math.clamp(event.getPartialTick(),0,1);
        var stack = event.getPoseStack();
        var camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        stack.setIdentity();
        stack.mulPose(new Matrix4f(camera.viewRotationMatrix).invert());
        int side = player.getMainArm() == HumanoidArm.LEFT ? -1 : 1;
        float prep = MeleeAttackBuffer.preparation(mc,partial);
        stack.translate(side * .025 * prep, .065 * prep, .055 * prep);
        if (player != owner || mc.level != level || !mc.options.bobView().get()) return;
        double time = player.tickCount + partial;
        double walk = Math.clamp(player.walkAnimation.speed(partial),0,1);
        double phase = player.walkAnimation.position(partial);
        Vec3 lag = previous.lerp(position,partial);
        double target = active ? .19 : 1;
        if (!Double.isFinite(lastFrame) || time < lastFrame) {
            activityWeight = target;
        } else if (time > lastFrame) {
            activityWeight += (target - activityWeight) * (1 - Math.exp(-1.35 * (time - lastFrame)));
        }
        lastFrame = time;
        double weight = amplitude * activityWeight;
        stack.translate(weight * (lag.x + side * .012 * walk * Math.sin(phase)),
                weight * (lag.y + .010 * Math.sin(time * .15) - .012 * walk * Math.abs(Math.cos(phase))),
                weight * lag.z);
        stack.mulPose(new Matrix4f().rotateY((float)Math.toRadians(weight * lag.x * 22))
                .rotateX((float)Math.toRadians(weight * lag.y * 23)));
    }

    private static double clamp(double value, double limit) {
        return Math.clamp(value, -limit, limit);
    }
}
