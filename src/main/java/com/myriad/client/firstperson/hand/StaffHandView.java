package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.dagger.NightDaggerArmModel;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;

import static com.myriad.character.ability.StaffHandCues.*;

public final class StaffHandView {
    private static final StaffHandMotion FROST_MOTION = new StaffHandMotion(true);
    private static final StaffHandMotion HERB_MOTION = new StaffHandMotion(false);
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static int theme;
    private static long newest = Long.MIN_VALUE;
    private static boolean inspectBloomPlayed;
    private static ModelPart slimArms, wideArms;

    private StaffHandView() {}

    private static int available(Minecraft mc) {
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()
                || !mc.player.isAlive() || mc.player.isSpectator() || mc.getCameraEntity() != mc.player
                || !mc.options.getCameraType().isFirstPerson() || RespawnSpectatorView.isActive()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0
                || mc.gui.screen() != null || mc.player.isUsingItem()) return 0;
        int value = switch (ClientDataHolder.characterId()) {
            case "hanze" -> FROST;
            case "qingluo" -> HERB;
            case null, default -> 0;
        };
        return matches(mc.player.getMainHandItem(), value) ? value : 0;
    }

    private static boolean matches(ItemStack item, int value) {
        return value == FROST && item.is(ModItems.SHUANGBING.get())
                || value == HERB && item.is(ModItems.QINGLUO_STAFF.get());
    }

    private static StaffHandMotion motion() { return theme == FROST ? FROST_MOTION : HERB_MOTION; }

    private static void attach(Minecraft mc, int value) {
        if (owner != mc.player || world != mc.level || theme != value) {
            reset();
            owner = mc.player;
            world = mc.level;
            theme = value;
        }
    }

    public static void reset() {
        FROST_MOTION.reset();
        HERB_MOTION.reset();
        owner = null;
        world = null;
        theme = 0;
        newest = Long.MIN_VALUE;
        inspectBloomPlayed = false;
    }

    public static void clearOwner(int entity) {
        if (owner != null && owner.getId() == entity) reset();
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        int value = available(mc);
        if (value == 0) { if (owner != null) reset(); return; }
        attach(mc, value);
        if (value == FROST && mc.player.isSprinting()) FROST_MOTION.cancelInspect(mc.player.tickCount);
        if (mc.gameMode != null && mc.gameMode.isDestroying() || ClientDataHolder.buffTicks("g1_stun") > 0)
            motion().abort(mc.player.tickCount);
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (available(mc) != FROST || mc.player.isSprinting()
                || mc.gameMode != null && mc.gameMode.isDestroying()
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        attach(mc, FROST);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (FROST_MOTION.inspect(now) && mc.level != null) {
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("ice"), net.minecraft.sounds.SoundSource.PLAYERS, .30f, 1.04f, false);
        }
    }

    public static void receive(AbilityVfxPayload cue) {
        var mc = Minecraft.getInstance();
        int value = available(mc);
        if (value == 0 || value != cue.theme() || mc.player.getId() != cue.owner()) return;
        attach(mc, value);
        if (cue.started() < newest) return;
        newest = cue.started();
        motion().cue(cue.variant(), (int) cue.angle(), mc.player.tickCount, cue.life(),
                cue.radius(), ClientDataHolder.magicBulletCooldownMax());
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        int value = available(mc);
        if (event.isCanceled() || value == 0 || mc.gameMode != null && mc.gameMode.isDestroying()) return false;
        attach(mc, value);
        double now = mc.player.tickCount + event.getPartialTick();
        var pose = motion().pose(now);
        boolean offHand = pose.palm().y > -1.20 && mc.player.getOffhandItem().isEmpty();
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (offHand) event.setCanceled(true);
            return offHand;
        }
        if (!matches(event.getItemStack(), theme)) return false;
        WeaponMicroMotion.apply(event,theme == FROST ? .59 : .78,motion().active(now));
        if (motion().active(now)) event.holdEquipped();
        boolean mirrored = mc.player.getMainArm() == HumanoidArm.LEFT;
        float equip = event.getEquipProgress();
        boolean frost = theme == FROST;
        var item = StaffHandRig.item(pose, frost, mirrored, equip);
        drawArm(event, mc.player, pose, mirrored, false, equip);
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(item);
            ClientItemRenderer.submit(mc.player, event.getItemStack(), ItemDisplayContext.NONE,
                    stack, event.getSubmitNodeCollector(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
        if (frost) {
            WeaponCastLight.submit(event, item, new Vector3f(0, (float) StaffHandMotion.FROST_LIGHT_Y, 0),
                    new Vector3f(0, -1, 0), motion().releaseAge(now), 2.5, StaffHandMotion.FROST_LIGHT_LEN, .022, 0x9DDDFF);
            double inspectProg = FROST_MOTION.inspectProgress(now);
            if (inspectProg <= 0) {
                inspectBloomPlayed = false;
            } else {
                if (inspectProg >= 0.28 && !inspectBloomPlayed && mc.level != null) {
                    inspectBloomPlayed = true;
                    mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                            com.myriad.registry.ModSounds.HANZE_PASSIVE_PROC.get(),
                            net.minecraft.sounds.SoundSource.PLAYERS, .18f, 1.32f, false);
                }
                com.myriad.client.firstperson.AttackTrailRenderer.submit(event,
                        inspectFrostBloom(item, inspectProg, now, com.myriad.client.LobbyClient.reducedMotion()));
            }
        } else {
            WeaponCastLight.submit(event, item, new Vector3f(0, 1.18f, 0), new Vector3f(.45f, .3f, -.55f),
                    motion().releaseAge(now), 3.5, .09, .031, 0xA5F1AD);
        }
        if (offHand) drawArm(event, mc.player, pose, mirrored, true, equip);
        event.setCanceled(true);
        return true;
    }

    /** Purely cosmetic crystalline halo & drifting frost motes orbiting the staff crown during inspect. */
    private static java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> inspectFrostBloom(
            org.joml.Matrix4f item, double progress, double now, boolean reduced) {
        if (progress < 0.20 || progress > 0.74) return java.util.List.of();
        double u = (progress - 0.20) / 0.54;
        float fade = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
        var centerF = item.transformPosition(new Vector3f(0f, 1.05f, 0f));
        var center = new net.minecraft.world.phys.Vec3(centerF.x, centerF.y, centerF.z);
        if (center.z > -0.15) return java.util.List.of();
        var out = new java.util.ArrayList<com.myriad.character.ability.AbilityVfxGeometry.Quad>(18);
        int petals = reduced ? 4 : 6;
        double spin = now * 0.22;
        double radius = 0.145 + 0.045 * Math.sin(Math.PI * u);
        for (int i = 0; i < petals; i++) {
            double a = spin + i * (Math.PI * 2.0 / petals);
            var p = center.add(Math.cos(a) * radius, Math.sin(a * 2.0) * 0.025, Math.sin(a) * radius * 0.45);
            float sz = (0.022f + 0.008f * fade) * (i % 2 == 0 ? 1.0f : 0.78f);
            int color = i % 2 == 0 ? 0xD8F6FF : 0x7FD4FF;
            out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                    p.add(-sz, 0, 0), p.add(0, sz, 0), p.add(sz, 0, 0), p.add(0, -sz, 0),
                    color, 0.85f * fade, 0, false));
        }
        // Drifting snowflakes descending softly below the tilted crystal crown.
        if (!reduced) {
            for (int i = 0; i < 4; i++) {
                double drop = Math.max(0.0, u * 1.2 - i * 0.14);
                if (drop <= 0.0 || drop >= 1.0) continue;
                double driftX = Math.sin(now * 0.18 + i * 2.1) * 0.06 + (i - 1.5) * 0.045;
                var p = center.add(driftX, -drop * 0.28, (i % 2 == 0 ? 0.02 : -0.02));
                float sz = (float) (0.014 * (1.0 - drop));
                out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                        p.add(-sz, -sz, 0), p.add(sz, -sz, 0), p.add(sz, sz, 0), p.add(-sz, sz, 0),
                        0xFFFFFF, (float) (0.78 * fade * (1.0 - drop)), 0, false));
            }
        }
        return out;
    }

    private static void drawArm(HandRenderContext event, LocalPlayer player, StaffHandMotion.Pose pose,
                                boolean mirrored, boolean offHand, float equip) {
        if (FirstPersonArmVisibility.hidePlayerArms()) return;
        boolean slim = player.getSkin().model() == PlayerModelType.SLIM;
        if (slim && slimArms == null) slimArms = NightDaggerArmModel.bake(true);
        if (!slim && wideArms == null) wideArms = NightDaggerArmModel.bake(false);
        boolean left = mirrored != offHand;
        String side = left ? "left" : "right";
        var arm = (slim ? slimArms : wideArms).getChild(side + "_arm");
        arm.getChild(side + "_sleeve").visible = player.isModelPartShown(
                left ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.mulPose(StaffHandRig.arm(pose, mirrored, offHand, slim, equip));
            var texture = RenderTypes.entityTranslucent(player.getSkin().body().texturePath());
            event.getSubmitNodeCollector().submitModelPart(arm, stack, texture,
                    event.getPackedLight(), OverlayTexture.NO_OVERLAY, null);
        } finally {
            stack.popPose();
        }
    }
}
