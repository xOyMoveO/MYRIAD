package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.MeleeStrokeTiming;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.firstperson.WeaponHands;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.blade.ShuoRig;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.registry.ModItems;
import com.myriad.client.RespawnSpectatorView;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Both the sword and the skin hand follow the midpoint of 恒刻's leather grip. */
public final class KehengView {
    private static final float GRIP_Y = (5.7f - 8) / 16;
    private static final float SWORD_SCALE = 1.18f;
    private static final float ARM_ROLL = (float) Math.toRadians(22);
    private static final float BLADE_ROLL = (float) Math.toRadians(142);
    private static final float TIP_Y = (30f - 8f) / 16f;

    private static Object ownerIdentity, world;
    private static double start = Double.NEGATIVE_INFINITY, duration = 10;
    private static Stroke entry, entryVelocity;
    private static double cancelAt = Double.NEGATIVE_INFINITY;
    private static Stroke cancelPose;
    private record Stroke(float x,float y,float z,float aim) {
        Stroke mix(Stroke b,double v) {
            float t=(float)Math.clamp(v,0,1);
            t=t*t*(3-2*t);
            return new Stroke(x+(b.x-x)*t,y+(b.y-y)*t,z+(b.z-z)*t,aim+(b.aim-aim)*t);
        }
    }
    private static final Stroke REST = new Stroke(0,0,0,0);
    private static final Stroke READY = new Stroke(.015f,.016f,.06f,.35f);
    private static final Stroke HIT = new Stroke(-.10f,.035f,-.25f,.94f);
    private static final Stroke FOLLOW = new Stroke(-.12f,.025f,-.32f,1);
    private static final Stroke LOW = new Stroke(-.06f,-.09f,-.16f,.72f);

    public static void clearStroke() {
        start = cancelAt = Double.NEGATIVE_INFINITY;
        entry = entryVelocity = cancelPose = REST;
    }
    public static void reset() { clearStroke(); ownerIdentity=null; world=null; }

    public static void interruptStroke(double now) {
        if (now < start || now >= start + duration) return;
        cancelPose = stroke(now);
        cancelAt = now;
        start = Double.NEGATIVE_INFINITY;
    }
    private static Stroke stroke(double now) {
        if (now >= cancelAt && now < cancelAt + 3) return cancelPose.mix(REST, (now - cancelAt) / 3);
        double age=now-start;
        if (age<0 || age>=duration) return REST;
        if (age<.33) {
            double t = age / .33;
            double carry = .33 * t * (1 - t) * (1 - t);
            var base = entry.mix(READY, t);
            return new Stroke((float)(base.x + entryVelocity.x * carry), (float)(base.y + entryVelocity.y * carry),
                    (float)(base.z + entryVelocity.z * carry), (float)(base.aim + entryVelocity.aim * carry));
        }
        if (age<MeleeStrokeTiming.HIT) return READY.mix(HIT,(age-.33)/(MeleeStrokeTiming.HIT-.33));
        if (age<2) return HIT.mix(FOLLOW,(age-MeleeStrokeTiming.HIT)/(2-MeleeStrokeTiming.HIT));
        double t=(age-2)/(duration-2);
        return t<.42 ? FOLLOW.mix(LOW,t/.42) : LOW.mix(REST,(t-.42)/.58);
    }

    public static void attack(Minecraft mc) {
        if (!eligible(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (ownerIdentity!=mc.player || world!=mc.level) clearStroke();
        ownerIdentity=mc.player; world=mc.level;
        double now=mc.player.tickCount;
        entry = stroke(now);
        var prior = stroke(now - .02);
        entryVelocity = new Stroke((entry.x - prior.x) * 50, (entry.y - prior.y) * 50,
                (entry.z - prior.z) * 50, (entry.aim - prior.aim) * 50);
        start = now;
        cancelAt = Double.NEGATIVE_INFINITY;
        duration=MeleeStrokeTiming.recovery(mc.player.getCurrentItemAttackStrengthDelay());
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
        } else if (ownerIdentity == mc.player && world == mc.level && Double.isFinite(start)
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
        double now=owner.tickCount+e.getPartialTick();
        boolean active = now < start + duration || now < cancelAt + 3 || motion != WeaponBodyPose.IDLE;
        WeaponMicroMotion.apply(e,.72,active);
        if (active) e.holdEquipped();
        var stab=stroke(now);
        float thrust = motion.thrust();
        var wrist = new Matrix4f().translation(side * (.56f + stab.x - .14f * thrust), -.42f + stab.y + .04f * thrust, -1.22f + stab.z - .15f * thrust)
                .mul(motion.wrist(left)).rotateY(-WeaponBodyPose.aimingTurn(owner));
        var palm = wrist.transformPosition(new Vector3f());
        WeaponHands.draw(e, left, palm, new Vector3f(side * .90f, -.90f, -.20f), side * ARM_ROLL);
        WeaponHands.support(e, left, new Vector3f(-side * .24f, -.40f, -1.14f), motion.support());

        // Turn the blade at the grip so that extension brings the tip towards the sight line.
        var axis = new Vector3f(-side * .13f, .25f, -.96f)
                .lerp(new Vector3f(-side * .23f, .13f, -.96f), Math.max(thrust,stab.aim));
        var blade = ShuoRig.basis(new Vector3f(), axis, new Vector3f(1, 0, 0), false)
                .rotateY(side * BLADE_ROLL).scale(SWORD_SCALE).translate(0, -GRIP_Y, 0);
        var item = new Matrix4f(wrist).mul(blade);
        var pose = e.getPoseStack();
        pose.pushPose();
        try {
            pose.mulPose(item);
            ClientItemRenderer.submit(owner, e.getItemStack(), ItemDisplayContext.NONE, pose,
                    e.getSubmitNodeCollector(), e.getPackedLight());
        } finally {
            pose.popPose();
        }
        double age=now-start;
        if (age>.35 && age<2.4) {
            var tip = item.transformPosition(new Vector3f(0, TIP_Y, 0));
            MeleeBladeLight.needle(e,tip,side,age);
        }
        e.setCanceled(true);
        return true;
    }
}
