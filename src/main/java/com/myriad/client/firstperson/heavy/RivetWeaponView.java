package com.myriad.client.firstperson.heavy;

import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.character.skills.rivet.RivetWeaponMotion;
import com.myriad.character.skills.rivet.RivetWeaponRig;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.input.MeleeAttackBuffer;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;

import static com.myriad.character.ability.AbilityVfxGeometry.BURST;

/** Local first-person impact hammer. Existing skill cues retain their own authored poses. */
public final class RivetWeaponView {
    private static final RivetHammerPrototype HAMMER = new RivetHammerPrototype();
    private static final RivetHammerContact CONTACT = new RivetHammerContact();
    private static final RivetWeaponMotion SKILLS = new RivetWeaponMotion();
    private static final RivetMechanism MACHINE = new RivetMechanism();
    private static double lastMotion, stopped, landed;
    private static boolean moving, airborne;
    private static Object owner, world;
    private static int slot = -1;
    private static HumanoidArm arm;
    private static boolean equipPending, cameraPlayed;
    private static double equippedAt;
    private static float equipDrop;

    // hammer.spec.json cable exit (-7,16,0), after the item renderer's half-block centering.
    static org.joml.Vector3f cablePort(Matrix4f item) {
        return item.transformPosition(new org.joml.Vector3f(-7f/16-.5f,.5f,-.5f));
    }

    private static org.joml.Vector3f port;

    static org.joml.Vector3f localPort() { return port; }

    private RivetWeaponView() {}

    private static boolean enabled(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isSpectator()
                && ClientDataHolder.modEnabled() && "rivet".equals(ClientDataHolder.characterId())
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.player.getMainHandItem().is(ModItems.RIVET_HAMMER.get())
                && mc.getCameraEntity() == mc.player && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean usable(Minecraft mc) {
        return mc.gui.screen() == null && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    public static void reset() {
        port = null;
        cancelStroke();
        CONTACT.reset();
        SKILLS.reset();
        RivetHeldView.clearAll();
        RivetClientAudio.reset();
        com.myriad.client.input.RivetInput.clearBasicBuffer();
        owner = world = null;
        moving = airborne = false;
        lastMotion = stopped = landed = Double.NEGATIVE_INFINITY;
        arm = null; slot = -1; equipDrop = 0; equipPending = false;
    }

    private static void cancelStroke() {
        MACHINE.cancel(); HAMMER.reset(); CONTACT.cancel(); RivetImpactCamera.reset(); cameraPlayed = false;
    }

    private static void checkOwner(Minecraft mc) {
        int selected = mc.player.getInventory().getSelectedSlot();
        var hand = mc.player.getMainArm();
        if (owner == mc.player && world == mc.level && slot == selected && arm == hand) return;
        port = null;
        if (owner == mc.player && world == mc.level) {
            cancelStroke();
            SKILLS.reset();
        } else reset();
        owner = mc.player; world = mc.level; slot = selected; arm = hand; equipPending = true;
    }

    private static double now(Minecraft mc) {
        return mc.level.getGameTime() + (double)mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!enabled(mc) || !usable(mc) || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType()!=0 || ClientDataHolder.buffTicks("g1_stun")>0) return;
        checkOwner(mc);
        double time = now(mc);
        if (!HAMMER.active(CONTACT.animationTime(time)) && SKILLS.sample(time,0,false).equals(RivetWeaponMotion.IDLE)) {
            MACHINE.inspect(time);
            RivetClientAudio.playInspect();
        }
    }

    public static void attack(Minecraft mc) {
        if (!enabled(mc) || !usable(mc) || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) return;
        checkOwner(mc);
        double time = now(mc);
        double oldTime = CONTACT.animationTime(time);
        SKILLS.reset();
        MACHINE.cancel();
        int rate = ClientDataHolder.syncedCounter("g1_keheng_rate");
        HAMMER.attack(time, mc.player.getCurrentItemAttackStrengthDelay(), oldTime, rate>0 ? rate/100.0 : 1);
        RivetClientAudio.playLocalSwing(HAMMER.cut());
        CONTACT.start(time, HAMMER.contactOpen(), HAMMER.contactClose());
        RivetImpactCamera.reset(); cameraPlayed = false;
        equipDrop = 0; equipPending = false;
    }

    public static void receive(AbilityVfxPayload p) {
        var mc = Minecraft.getInstance();
        RivetHeldView.receive(p);
        RivetClientAudio.onVfx(mc, p);
        com.myriad.client.input.RivetInput.trackOwnDeviceVfx(mc, p);
        if (!enabled(mc) || p.owner() != mc.player.getId()) return;
        checkOwner(mc);
        double time = now(mc);
        if (RivetVfx.ownerContact(p,mc.player.getId())) {
            if (usable(mc) && ClientDataHolder.buffTicks("g1_stun") <= 0) CONTACT.receive(p.started(), time, p.variant());
            return;
        }
        // Passive rhythm owns its world effects. It cannot replace its triggering basic stroke.
        if (p.theme() == RivetVfx.THEME && p.kind() == BURST && p.variant() == 1
                && p.angle() == RivetVfx.RHYTHM_HIT && HAMMER.active(CONTACT.animationTime(time))) return;
        if (p.theme() == RivetVfx.THEME && p.kind() == BURST) {
            if (p.variant() == 7 && p.angle() == RivetVfx.BARRICADE_SHATTER) RivetImpactCamera.impulse(time, 1.0f);
            else if (p.angle() == RivetVfx.ANCHOR_HIT) RivetImpactCamera.impulse(time, 0.80f);
            else if (p.angle() == RivetVfx.WALL_HIT) RivetImpactCamera.impulse(time, 0.55f);
        }
        if (SKILLS.accept(p,time)) {
            cancelStroke(); equipDrop = 0; equipPending = false;
        }
    }

    /** The world and hand passes can sample the same confirmed event in either order. */
    public static void updateImpactCamera(double time) {
        var mc = Minecraft.getInstance();
        if (!enabled(mc)) { if (owner != null) reset(); return; }
        checkOwner(mc);
        if (!usable(mc) || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) {
            cancelStroke();
            return;
        }
        if (HAMMER.cut() != 2 || cameraPlayed) return;
        double age = CONTACT.impactAge(time);
        if (age >= 0) {
            RivetImpactCamera.confirmedSmash(time - age);
            cameraPlayed = true;
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!enabled(mc)) { if (owner != null) reset(); return false; }
        checkOwner(mc);
        if (event.getHand()==InteractionHand.OFF_HAND && !mc.player.isUsingItem()) {
            event.setCanceled(true);
            return true;
        }
        if (event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND
                || !event.getItemStack().is(ModItems.RIVET_HAMMER.get())) return false;
        if (!usable(mc)) { cancelStroke(); return false; }
        double time = mc.level.getGameTime() + (double)event.getPartialTick();
        updateImpactCamera(time);
        boolean left = arm == HumanoidArm.LEFT;
        if (equipPending) {
            equippedAt = time; equipDrop = event.getEquipProgress(); equipPending = false;
        }
        double weaponTime = CONTACT.animationTime(time);
        var pose = HAMMER.item(weaponTime,left,CONTACT.vibration(time));
        boolean energized = ClientDataHolder.buffTicks("g1_rivet_rhythm") > 0
                || ClientDataHolder.buffTicks("g1_rivet_inertia") > 0
                || ClientDataHolder.buffTicks("g1_rivet_shield_crush") > 0;
        var skillPose = SKILLS.sample(time,0,energized && !HAMMER.active(weaponTime));
        if (!skillPose.equals(RivetWeaponMotion.IDLE)) {
            // Express existing skill offsets relative to the original rest frame.
            pose.mul(RivetWeaponRig.item(RivetWeaponMotion.IDLE,left).invert())
                    .mul(RivetWeaponRig.item(skillPose,left));
        }
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            var camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
            stack.setIdentity();
            stack.mulPose(new Matrix4f(camera.viewRotationMatrix).invert());
            var motion = microMotion(mc, time, event.getPartialTick(), HAMMER.microWeight(weaponTime), left);
            motion.translate(0,-.46f*(float)Math.max(0,equipDrop-.4*(time-equippedAt)),0);
            MACHINE.pose(motion,time,left);
            double recoil = CONTACT.recoilAge(time);
            if (recoil>=0 && CONTACT.surface()==RivetVfx.PARRY)
                motion.translate(0,0,.15f*(float)Math.sin(Math.PI*recoil/4));
            var item = motion.mul(pose);
            port = cablePort(item);
            float travel;
            stack.pushPose();
            try {
                stack.mulPose(item);
                travel = MACHINE.render(event,time,weaponTime,HAMMER,recoil,energized,SKILLS.pressure(time));
            } finally { stack.popPose(); }
            if (recoil >= 0) MeleeBladeLight.hammer(event,
                    RivetHammerPrototype.strikingFace(item.translate(travel/16,0,0)),left?-1:1,recoil,
                    CONTACT.surface(),HAMMER.cut()==2);
        } finally { stack.popPose(); }
        event.setCanceled(true);
        return true;
    }

    private static double rebound(double t) {
        return t>=0 && t<9 ? Math.sin(t*1.3)*Math.exp(-.42*t) : 0;
    }

    private static Matrix4f microMotion(Minecraft mc,double time,float partial,double weight,boolean left) {
        var player = mc.player;
        var walk = player.walkAnimation;
        double step = .76*walk.position(partial);
        double walkAmount = mc.options.bobView().get() ? Math.min(1,walk.speed(partial)) : 0;
        if (time > lastMotion) {
            boolean inMotion = player.getDeltaMovement().horizontalDistanceSqr() > .0025;
            if (moving && !inMotion) stopped = time;
            if (airborne && player.onGround()) landed = time;
            moving = inMotion;
            airborne = !player.onGround();
            lastMotion = time;
        }
        double brake = rebound(time-stopped);
        double land = rebound(time-landed);
        double run = player.isSprinting() ? walkAmount : 0;
        double breathing = Math.sin(time*.073);
        double yaw = Math.clamp(Mth.wrapDegrees(player.getViewYRot(partial) - Mth.rotLerp(partial,player.yBobO,player.yBob)), -15,15);
        double pitch = Math.clamp(player.getViewXRot(partial)-Mth.lerp(partial,player.xBobO,player.xBob),-12,12);
        double rise = Math.clamp(player.getDeltaMovement().y,-.5,.5);
        double side = left ? -1 : 1;
        double prep = MeleeAttackBuffer.preparation(mc,partial)*weight;
        return new Matrix4f()
                .translate((float)(side*.030*walkAmount*Math.sin(step)*weight),
                        (float)((.006*breathing-.04*land-.026*walkAmount-.085*run+.024*walkAmount*Math.sin(2*step)-.045*rise)*weight+.032*prep),
                        (float)((.009*breathing+.07*run-.055*brake-.027*rise)*weight+.025*prep))
                .rotateXYZ((float)Math.toRadians((.45*breathing-.32*pitch)*weight-3.2*prep),
                        (float)Math.toRadians(.40*yaw*weight),(float)Math.toRadians(side*1.1*walkAmount*Math.sin(step)*weight));
    }
}
