package com.myriad.client.firstperson;

import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.MeleeAttackBuffer;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Local, weapon-only first-person pose for the tide spear. */
public final class CenduSpearView {
    private enum Move { THRUST, BRACE, INTERCEPT, STEP, SWEEP, CHARGE }
    private static Move move;
    private static double started;
    private static Object player, level;

    private CenduSpearView() {}

    private static boolean ready(Minecraft mc) {
        if (mc.player != player || mc.level != level) {
            player = mc.player;
            level = mc.level;
            move = null;
        }
        boolean usable = mc.player != null && mc.level != null && mc.player.isAlive()
                && !mc.player.isSpectator() && ClientDataHolder.modEnabled()
                && "cendu".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get())
                && mc.getCameraEntity() == mc.player && mc.options.getCameraType().isFirstPerson();
        if (!usable || ClientDataHolder.buffTicks("g1_stun") > 0) move = null;
        return usable;
    }

    private static void start(Minecraft mc, Move next) {
        move = next;
        started = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    public static void attack(Minecraft mc) {
        if (ready(mc) && ClientDataHolder.buffTicks("g1_stun") <= 0 && !ClientDataHolder.isChanneling())
            start(mc, Move.THRUST);
    }

    public static void receive(AbilityVfxPayload p) {
        var mc = Minecraft.getInstance();
        boolean cancelOwner = p.kind() == CANCEL && p.angle() == 0;
        if ((p.theme() != CenduVfx.THEME && !cancelOwner) || !ready(mc) || p.owner() != mc.player.getId()) return;
        if (p.kind() == CANCEL) { move = null; return; }
        if (p.kind() == CHARGE) { start(mc, Move.CHARGE); return; }
        if (p.kind() == BURST && p.variant() == 4) { start(mc, Move.INTERCEPT); return; }
        if (p.kind() == TRAIL && (p.variant() == 3 || p.variant() == 5 || p.variant() == 7)) {
            if (move != Move.STEP) start(mc, Move.STEP);
        } else if (p.kind() == ARC && p.variant() == 6) {
            if (p.life() > 3) start(mc, Move.SWEEP);
            else if (move != Move.SWEEP && move != Move.CHARGE) start(mc, Move.CHARGE);
        } else if (p.kind() == BEAM) {
            if (p.variant() == 4) { if (move != Move.BRACE) start(mc, Move.BRACE); }
            else if (p.angle() == CenduVfx.LOCKED) {
                if (move != Move.CHARGE) start(mc, Move.CHARGE);
            } else if (p.variant() == 2 || p.variant() == 5 || p.variant() == 7) start(mc, Move.THRUST);
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!ready(mc) || event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND
                || !event.getItemStack().is(ModItems.LIANGCHAO_SPEAR.get())) return false;
        float side = mc.player.getMainArm() == HumanoidArm.LEFT ? -1 : 1;
        double time = mc.level.getGameTime() + event.getPartialTick(), age = Math.max(0, time - started);
        float x = .50f, y = -.31f, z = -.68f, pitch = -1.03f, yaw = .19f, roll = .31f;
        float prep = MeleeAttackBuffer.preparation(mc, event.getPartialTick());
        z += .035f * prep;
        y += .028f * prep + .005f * (float)Math.sin(time * .09);
        if (move != null) {
            float thrust = pulse(age, 2.25, 7);
            switch (move) {
                case THRUST -> { z -= .32f * thrust; x -= .115f * thrust; pitch -= .28f * thrust; }
                case BRACE -> { float brace = Math.min(1, (float)age / 3);
                    if (!ClientDataHolder.isChanneling()) brace = 0;
                    x -= .12f * brace; y += .10f * brace; pitch -= .35f * brace; }
                case INTERCEPT -> { float intercept = pulse(age, 1.25, 6);
                    x -= .21f * intercept; y += .08f * intercept; z -= .16f * intercept; yaw += .44f * intercept; }
                case STEP -> { float step = pulse(age, 2, 7); x += .07f * step; y -= .10f * step; roll += .16f * step; }
                case SWEEP -> { float sweep = pulse(age, 3.5, 10);
                    yaw += (.95f - .24f * (float)age) * sweep; x -= .24f * sweep; z -= .11f * sweep; }
                case CHARGE -> { float charge = ClientDataHolder.isChanneling() ? Math.min(1, (float)age / 3) : 0;
                    z += .13f * charge; y -= .075f * charge; pitch += .18f * charge; }
            }
        }
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            var camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
            stack.setIdentity();
            stack.mulPose(new Matrix4f(camera.viewRotationMatrix).invert());
            stack.mulPose(new Matrix4f().translate(side * x, y - .32f * event.getEquipProgress(), z)
                    .rotateY(side * yaw).rotateX(pitch).rotateZ(side * roll).scale(.47f));
            ClientItemRenderer.submit(mc.player, event.getItemStack(), ItemDisplayContext.NONE, stack,
                    event.getSubmitNodeCollector(), event.getPackedLight());
        } finally { stack.popPose(); }
        event.setCanceled(true);
        return true;
    }

    private static float pulse(double age, double contact, double end) {
        double weight = age <= contact ? age / contact : (end - age) / (end - contact);
        weight = Math.clamp(weight, 0, 1);
        return (float)(weight * weight * (3 - 2 * weight));
    }
}
