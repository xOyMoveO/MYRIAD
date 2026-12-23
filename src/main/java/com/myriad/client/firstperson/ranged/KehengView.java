package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.firstperson.WeaponHands;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.registry.ModItems;
import com.myriad.client.RespawnSpectatorView;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Vector3f;

/** Weapon-only first-person rapier view for 恒刻 driven by KehengRapierPose. */
public final class KehengView {
    private static Object ownerIdentity, world;
    private static final KehengRapierPose.Controller CONTROLLER = new KehengRapierPose.Controller();

    public static void clearStroke() {
        CONTROLLER.clear();
    }

    public static void reset() {
        CONTROLLER.resetAll();
        ownerIdentity = null;
        world = null;
    }

    public static void interruptStroke(double now) {
        CONTROLLER.interrupt(now);
    }

    public static void contact(long serverTick) {
        var mc = Minecraft.getInstance();
        if (!eligible(mc) || ownerIdentity != mc.player || world != mc.level) return;
        CONTROLLER.contact(serverTick, mc.player.tickCount);
    }

    public static void attack(Minecraft mc) {
        if (!eligible(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (ownerIdentity != mc.player || world != mc.level) clearStroke();
        ownerIdentity = mc.player;
        world = mc.level;
        CONTROLLER.attack(mc.player.tickCount, mc.player.getCurrentItemAttackStrengthDelay());
    }

    private KehengView() {}

    private static boolean eligible(Minecraft mc) {
        var owner = mc.player;
        return owner != null && mc.level != null && ClientDataHolder.modEnabled()
                && "keheng".equals(ClientDataHolder.characterId()) && owner.isAlive() && !owner.isSpectator()
                && mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity() == owner
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && owner.getMainHandItem().is(ModItems.HENGKE.get()) && mc.gui.screen() == null
                && !owner.isUsingItem() && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!eligible(mc)) {
            if (ownerIdentity != null) reset();
        } else if (ownerIdentity == mc.player && world == mc.level
                && ClientDataHolder.buffTicks("g1_stun") > 0) {
            interruptStroke(mc.player.tickCount);
        }
    }

    public static boolean render(HandRenderContext e) {
        var mc = Minecraft.getInstance();
        var owner = mc.player;
        if (!eligible(mc) || !e.getItemStack().is(ModItems.HENGKE.get()) || e.isCanceled()
                || e.getHand() != InteractionHand.MAIN_HAND) return false;

        if (ownerIdentity != owner || world != mc.level) {
            clearStroke();
            ownerIdentity = owner;
            world = mc.level;
        }
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        int side = left ? -1 : 1;
        var motion = WeaponBodyPose.firstPersonRapier(owner, e.getPartialTick());
        double now = owner.tickCount + e.getPartialTick();
        boolean active = CONTROLLER.isActive(now) || motion != WeaponBodyPose.IDLE;
        WeaponMicroMotion.apply(e, .72, active);
        if (active) e.holdEquipped();
        var stab = CONTROLLER.sample(now);
        float thrust = motion.thrust();
        var wrist = KehengRapierPose.wristMatrix(left, stab, motion.wrist(left), thrust, WeaponBodyPose.aimingTurn(owner));
        var palm = KehengRapierPose.gripPosition(wrist);
        WeaponHands.draw(e, left, palm, new Vector3f(side * .90f, -.90f, -.20f), side * KehengRapierPose.ARM_ROLL);
        WeaponHands.support(e, left, new Vector3f(-side * .24f, -.40f, -1.14f), motion.support());

        var item = KehengRapierPose.itemMatrix(left, stab, wrist, thrust);
        var pose = e.getPoseStack();
        pose.pushPose();
        try {
            pose.mulPose(item);
            ClientItemRenderer.submit(owner, e.getItemStack(), ItemDisplayContext.NONE, pose,
                    e.getSubmitNodeCollector(), e.getPackedLight());
        } finally {
            pose.popPose();
        }
        double age = CONTROLLER.effectiveAge(now);
        if (age > .35 && age < 2.4) {
            var tip = KehengRapierPose.tipPosition(item);
            MeleeBladeLight.needle(e, tip, side, age);
        }
        e.setCanceled(true);
        return true;
    }
}
