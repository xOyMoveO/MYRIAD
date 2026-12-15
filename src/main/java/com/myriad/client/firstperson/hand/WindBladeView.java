package com.myriad.client.firstperson.hand;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.HandedView;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.NightDaggerArmModel;
import com.myriad.client.platform.AttackInput;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static com.myriad.character.skills.sulan.WindCastAnimation.*;

/** Armless first-person pass for Sulan's Celadon Feather Blade (ADR 0009 single-frame read-only composition). */
public final class WindBladeView {
    private static final WindHandMotion MOTION = new WindHandMotion();
    private static final SulanBladeContact CONTACT = new SulanBladeContact();
    private static Object owner, world;
    private static ModelPart wideArms, slimArms;
    private static long latestCue = Long.MIN_VALUE;
    private static double equippedAt = Double.NEGATIVE_INFINITY;
    private static float initialEquipDrop;

    private WindBladeView() {}

    private static boolean isLocalSulan(Minecraft mc) {
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled()
                && "sulan".equals(ClientDataHolder.characterId()) && mc.player.isAlive() && !mc.player.isSpectator()
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.player.getMainHandItem().is(ModItems.FENGREN.get());
    }

    private static boolean enabled(Minecraft mc) {
        return isLocalSulan(mc) && mc.getCameraEntity() == mc.player && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean useVanillaPose(Minecraft mc) {
        return mc.gui.screen() != null || mc.player.isUsingItem()
                || mc.gameMode != null && mc.gameMode.isDestroying();
    }

    private static boolean busy(Minecraft mc) {
        return useVanillaPose(mc) || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0;
    }

    private static void checkOwner(Minecraft mc) {
        if (owner == mc.player && world == mc.level) return;
        reset();
        owner = mc.player;
        world = mc.level;
    }

    private static void resetFirstPersonOnly() {
        MOTION.reset();
        CONTACT.reset();
        latestCue = Long.MIN_VALUE;
        equippedAt = Double.NEGATIVE_INFINITY;
        initialEquipDrop = 0f;
        owner = null;
        world = null;
    }

    public static void reset() {
        resetFirstPersonOnly();
        SulanMotion.reset();
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isLocalSulan(mc) || busy(mc)) return;
        if (enabled(mc)) checkOwner(mc);
        SulanMotion.triggerInspect(mc.player);
    }

    public static void clearOwner(int entity) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.getId() == entity) reset();
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        SulanMotion.tick(mc);
        if (!isLocalSulan(mc)) {
            if (owner != null) reset();
            return;
        }
        if (!enabled(mc) || useVanillaPose(mc)) {
            // Switching to third-person must NOT wipe SulanMotion's active third-person combat/boomerang track.
            if (owner != null) resetFirstPersonOnly();
            return;
        }
        checkOwner(mc);
        if (ClientDataHolder.buffTicks("g1_stun") > 0) {
            MOTION.interrupt(mc.player.tickCount);
            CONTACT.cancel();
        }
    }

    private static int localEmpoweredKind() {
        if (ClientDataHolder.buffTicks(WindComboBladeSkill.READY_BUFF) > 0
                || ClientDataHolder.buffTicks(WindComboBladeSkill.LEGACY_BUFF) > 0) {
            return 2;
        }
        if (ClientDataHolder.syncedCounter(WindWalkingBladeSkill.READY_BUFF) > 0) {
            return 1;
        }
        return 0;
    }

    public static void onAttack(AttackInput event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !event.shouldSwingHand() || !isLocalSulan(mc) || busy(mc)
                || mc.player.getAttackStrengthScale(.5f) < 1
                || !event.isMeleeAssist() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) return;
        int empowered = localEmpoweredKind();
        SulanMotion.onLocalAttack(mc.player, empowered);
        if (!enabled(mc)) return;
        checkOwner(mc);
        double now = mc.player.tickCount;
        initialEquipDrop = 0f;
        MOTION.attack(now, mc.player.getCurrentItemAttackStrengthDelay(), empowered);
        CONTACT.startBasic(now, now + WindHandMotion.CUT_FROM, now + WindHandMotion.CUT_TO + 1.5);
    }

    /** Predict only a small blade windup while the cast request makes its round trip. */
    public static void prepare(int slot) {
        var mc = Minecraft.getInstance();
        var data = ClientDataHolder.get();
        if (data == null || !enabled(mc) || busy(mc) || ClientDataHolder.cooldownTicks(slot) > 0) return;
        var resolved = FirstGroupSkills.resolve(CharacterType.SULAN, slot, data.skillLevels());
        if (!(resolved instanceof AbilitySkill skill) || !data.noMana() && data.mana() < skill.manaCost(data.skillLevels().getOrDefault(skill.getId(), 0))
                || data.skillLevels().getOrDefault(skill.getId(), 0) <= 0) return;
        checkOwner(mc);
        initialEquipDrop = 0f;
        MOTION.prepare(skill.index(), mc.player.tickCount);
    }

    public static void receive(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        if (!enabled(mc) || cue.owner() != mc.player.getId() || useVanillaPose(mc)) return;
        checkOwner(mc);
        if (basicContact(cue)) {
            if (ClientPreferences.Option.HIT_STOP.on()) {
                CONTACT.receiveBasic(cue.started(), mc.player.tickCount, cue.radius() > 1.15f);
            }
            return;
        }
        int signal = (int) cue.angle();
        if (signal == BASIC_SWING) {
            int empowered = Math.clamp(cue.variant(), 0, 2);
            if (empowered > 0) MOTION.upgradeActiveBasic(mc.player.tickCount, empowered);
            return;
        }
        if (cue.started() < latestCue) return;
        latestCue = cue.started();
        if (signal != BOOMERANG_HOLD) {
            CONTACT.cancel();
            initialEquipDrop = 0f;
        }
        Vec3 aim = cue.variant() == 3 ? markOffset(mc, cue.to().subtract(cue.from())) : Vec3.ZERO;
        int stage = switch (signal) {
            case BOOMERANG_HOLD -> Math.clamp(Math.round(cue.radius()), 0, 2);
            case BOOMERANG_CATCH, BOOMERANG_DISSIPATE -> cue.radius() >= 0.5f ? 1 : 0;
            case DASH_START, DASH_HOLD, DASH_STOP -> cue.variant() == 2
                    ? Math.clamp(Math.round(cue.radius()), 1, 3)
                    : (cue.variant() == 6 && signal == DASH_STOP && cue.radius() >= 0.5f ? 1 : 0);
            case CAST -> (cue.variant() == 7 && cue.radius() >= 0.5f) ? 1 : 0;
            default -> 0;
        };
        double progress = signal == WINDUP ? cue.radius() / 16.0 : 0.0;
        MOTION.cue(cue.variant(), signal, mc.player.tickCount, cue.life(), progress, aim, stage);
    }

    private static float sampledEquip(double realNow, float vanillaEquip, boolean active) {
        if (active) {
            initialEquipDrop = 0f;
            return 0f;
        }
        if (!Double.isFinite(equippedAt)) {
            equippedAt = realNow;
            initialEquipDrop = Float.isFinite(vanillaEquip) ? Math.clamp(vanillaEquip, 0f, 1f) : 0f;
        }
        double age = Math.max(0.0, realNow - equippedAt);
        if (initialEquipDrop <= 1e-4f || age >= 4.5) {
            initialEquipDrop = 0f;
            return 0f;
        }
        float t = (float) Math.clamp(age / 4.5, 0.0, 1.0);
        return initialEquipDrop * (1f - t) * (1f - t);
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (event.isCanceled() || !enabled(mc) || useVanillaPose(mc)) return false;
        checkOwner(mc);
        if (event.getHand() == InteractionHand.OFF_HAND) {
            return false;
        }
        if (!event.getItemStack().is(ModItems.FENGREN.get())) return false;

        double realNow = mc.player.tickCount + event.getPartialTick();
        double now = CONTACT.animationTime(realNow);
        var frame = SulanMotion.frame(mc.player, event.getPartialTick());
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        boolean offOccupied = !mc.player.getOffhandItem().isEmpty();
        double runBlend = frame.runBlend();
        boolean domainActive = frame.domainActive();
        var hands = MOTION.poseAt(now, runBlend, domainActive);

        PoseStack stack = event.getPoseStack();
        boolean active = (MOTION.hasSkill(now) && MOTION.signal(now) != BOOMERANG_HOLD)
                || (MOTION.combo() >= 0 && now >= MOTION.attackStart() && now < MOTION.attackStart() + MOTION.recovery());
        boolean reduced = LobbyClient.reducedMotion();
        WeaponMicroMotion.apply(event, reduced ? .32 : .68, active);
        event.holdEquipped();
        float equip = sampledEquip(realNow, event.getEquipProgress(), active);
        Matrix4f weapon = WindHandRig.weapon(MOTION, now, equip, runBlend, domainActive);

        // Restrained locomotion inertia (zero sudden-stop sink!) + offhand clearance + confirmed-hit vibration.
        float inertiaW = (!ClientPreferences.Option.SULAN_CAMERA.on() || reduced) ? 0.0f : (active ? 0.18f : 0.72f);
        float vib = ClientPreferences.Option.HIT_STOP.on() ? (float) CONTACT.vibration(realNow) : 0f;
        float offShift = offOccupied ? 0.045f : 0f;
        weapon.translateLocal(
                offShift + inertiaW * (0.022f * frame.lateral() - 0.018f * frame.turn()) + vib,
                inertiaW * (-0.012f * frame.land()),
                -inertiaW * (0.022f * frame.stop()) + vib * 0.45f);
        weapon.rotateLocalY(inertiaW * (0.055f * frame.turn()));

        submitArm(event, mc, hands, false, left, equip, weapon);
        Matrix4f handed = HandedView.weapon(weapon, left);
        SulanBladeDetails.submit(mc.player, event.getItemStack(), stack, event.getSubmitNodeCollector(),
                event.getPackedLight(), handed, MOTION, frame, realNow, true, left, offOccupied, 0.0);
        AttackTrailRenderer.submit(event, HandedView.effects(
                WindHandVfx.geometry(MOTION, now, equip, runBlend, domainActive), left));
        event.setCanceled(true);
        return true;
    }

    private static void submitArm(HandRenderContext event, Minecraft mc, WindHandMotion.Pose hands,
                                  boolean off, boolean mainLeft, float equip, Matrix4f weapon) {
        if (FirstPersonArmVisibility.hidePlayerArms()) return;
        boolean left = mainLeft != off;
        boolean slim = mc.player.getSkin().model() == PlayerModelType.SLIM;
        if (slim && slimArms == null) slimArms = NightDaggerArmModel.bake(true);
        if (!slim && wideArms == null) wideArms = NightDaggerArmModel.bake(false);
        String side = left ? "left" : "right";
        ModelPart arm = (slim ? slimArms : wideArms).getChild(side + "_arm");
        arm.getChild(side + "_sleeve").visible = mc.player.isModelPartShown(
                left ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
        var type = RenderTypes.entityTranslucent(mc.player.getSkin().body().texturePath());
        PoseStack stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(HandedView.arm(WindHandRig.arm(hands, off, slim, equip, weapon), mainLeft));
            event.getSubmitNodeCollector().submitModelPart(arm, stack, type, event.getPackedLight(), OverlayTexture.NO_OVERLAY, null);
        } finally {
            stack.popPose();
        }
    }

    private static Vec3 markOffset(Minecraft mc, Vec3 aim) {
        Vec3 forward = mc.player.getLookAngle();
        double yaw = Math.toRadians(mc.player.getYRot());
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 up = right.cross(forward);
        return new Vec3(Math.clamp((mc.player.getMainArm() == HumanoidArm.LEFT ? -1 : 1) * aim.dot(right) * .68, -.34, .34),
                Math.clamp(aim.dot(up) * .62, -.24, .22), 0);
    }
}
