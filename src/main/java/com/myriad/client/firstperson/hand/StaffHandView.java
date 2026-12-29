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
    private static int herbInspectStage;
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
        herbInspectStage = 0;
    }

    public static void clearOwner(int entity) {
        if (owner != null && owner.getId() == entity) reset();
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        int value = available(mc);
        if (value == 0) { if (owner != null) reset(); return; }
        attach(mc, value);
        if (mc.player.isSprinting()) motion().cancelInspect(mc.player.tickCount);
        if (mc.gameMode != null && mc.gameMode.isDestroying() || ClientDataHolder.buffTicks("g1_stun") > 0)
            motion().abort(mc.player.tickCount);
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if ("qingluo".equals(ClientDataHolder.characterId())) {
            HerbStaffView.inspect();
            return;
        }
        int value = available(mc);
        if ((value != FROST && value != HERB) || mc.player.isSprinting()
                || mc.gameMode != null && mc.gameMode.isDestroying()
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        attach(mc, value);
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (value == FROST) {
            if (FROST_MOTION.inspect(now) && mc.level != null) {
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        com.myriad.registry.ModSounds.foley("ice"), net.minecraft.sounds.SoundSource.PLAYERS, .30f, 1.04f, false);
            }
        } else if (HERB_MOTION.inspect(now) && mc.level != null) {
            herbInspectStage = 0;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.foley("wood"), net.minecraft.sounds.SoundSource.PLAYERS, .26f, 1.12f, false);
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
            double inspectProg = HERB_MOTION.inspectProgress(now);
            if (inspectProg <= 0) {
                herbInspectStage = 0;
            } else {
                if (inspectProg >= 0.72 && herbInspectStage < 2 && mc.level != null) {
                    herbInspectStage = 2;
                    mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                            com.myriad.registry.ModSounds.foley("wood"),
                            net.minecraft.sounds.SoundSource.PLAYERS, .24f, 0.94f, false);
                } else if (inspectProg >= 0.24 && herbInspectStage < 1 && mc.level != null) {
                    herbInspectStage = 1;
                    mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                            com.myriad.registry.ModSounds.foley("water"),
                            net.minecraft.sounds.SoundSource.PLAYERS, .22f, 1.28f, false);
                    mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                            net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                            net.minecraft.sounds.SoundSource.PLAYERS, .15f, 1.46f, false);
                }
                int pbStacks = ClientDataHolder.syncedCounter("g2_qingluo_pb_stacks");
                int ripeBuds = ClientDataHolder.syncedCounter("g2_qingluo_buds_ripe");
                int totalBuds = ClientDataHolder.syncedCounter("g2_qingluo_buds");
                boolean ward = ClientDataHolder.buffTicks("g2_qingluo_ub_ward") > 0;
                boolean overdraft = ClientDataHolder.buffTicks("g2_qingluo_ub_overdraft") > 0;
                com.myriad.client.firstperson.AttackTrailRenderer.submit(event,
                        inspectHerbBloom(item, inspectProg, now, pbStacks, ripeBuds, totalBuds,
                                ward, overdraft, com.myriad.client.LobbyClient.reducedMotion()));
            }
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

    /**
     * Pure-math living dew-cup halo, orbiting spirit buds, and falling canopy leaves for Qingluo's
     * 「丹心 · 倾叶承露」 weapon inspect, linked to live Dew stacks, Spirit Buds, and Borrowed Life state.
     */
    public static java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> inspectHerbBloom(
            org.joml.Matrix4f item, double progress, double now,
            int pbStacks, int ripeBuds, int totalBuds, boolean ward, boolean overdraft, boolean reduced) {
        if (progress < 0.14 || progress > 0.90) return java.util.List.of();
        var cupF = item.transformPosition(new Vector3f(0f, 0.94f, -0.02f));
        var cup = new net.minecraft.world.phys.Vec3(cupF.x, cupF.y, cupF.z);
        if (!Double.isFinite(cup.x) || !Double.isFinite(cup.y) || !Double.isFinite(cup.z) || cup.z > -0.15) {
            return java.util.List.of();
        }
        var out = new java.util.ArrayList<com.myriad.character.ability.AbilityVfxGeometry.Quad>(48);
        int coreColor = overdraft ? 0xFFB05C : ward ? 0xD8FFF0 : (ripeBuds > 0 ? 0xFFF4B0 : 0xB8F5D4);
        int accentColor = overdraft ? 0xFF7B42 : ward ? 0xA8F5C8 : 0x8CF2AE;
        int frame = (int) Math.floor(now * 0.45);

        // 1. Living leaf-cup lotus rim & rising dew pearl (0.16..0.54, clears before twirl leaves).
        if (progress >= 0.16 && progress <= 0.54) {
            double u = (progress - 0.16) / 0.38;
            float env = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            double rimSize = 0.135 + 0.050 * env + (ward ? 0.032 : 0.0);
            addHerbBillboard(out, cup.add(0, 0.025 * env, 0.035), rimSize, rimSize,
                    com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_RIM, frame, coreColor, 0.88f * env);

            // Central buoyant dewdrop rising from the tilted leaf cup.
            double dewLift = 0.04 + 0.085 * Math.sin(Math.PI * Math.min(1.0, u * 1.15));
            double dewSize = (ripeBuds > 0 ? 0.068 : 0.056) + 0.020 * env;
            addHerbBillboard(out, cup.add(0, dewLift, 0.05), dewSize, dewSize * 1.12,
                    com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_DEW, frame + 1, coreColor, 0.95f * env);

            // Orbiting spirit buds & dew petals scaled by live pbStacks + ripeBuds/totalBuds.
            int liveBonus = Math.min(3, Math.max(0, pbStacks) + (ripeBuds > 0 ? 1 : 0) + (totalBuds >= 3 ? 1 : 0));
            int count = reduced ? Math.min(3, 2 + (liveBonus > 0 ? 1 : 0)) : 3 + liveBonus;
            double orbitR = 0.155 + 0.045 * env;
            double spin = now * (overdraft ? 0.24 : 0.17);
            for (int i = 0; i < count; i++) {
                double a = spin + i * (Math.PI * 2.0 / count);
                var pt = cup.add(Math.cos(a) * orbitR,
                        0.02 + Math.sin(a * 1.5 + u * 3.0) * 0.038 + 0.035 * env,
                        Math.sin(a) * orbitR * 0.30 + 0.04);
                if (pt.z > -0.15) continue;
                boolean ripeSlot = (ripeBuds > 0 && i < ripeBuds) || (pbStacks > 0 && i < pbStacks);
                int mat = (i % 2 == 0)
                        ? com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_PETAL
                        : com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_DEW;
                int tint = overdraft ? (i % 2 == 0 ? 0xFFB05C : 0xFFE394)
                        : (ripeSlot ? 0xFFF4B0 : accentColor);
                double sz = (ripeSlot ? 0.058 : 0.042) * (0.76 + 0.24 * env);
                addHerbBillboard(out, pt, sz, sz, mat, frame + i, tint, 0.92f * env);
            }
            if (ward) {
                addHerbBillboard(out, cup.add(0, 0.015, 0.02), rimSize * 1.38, rimSize * 1.38,
                        com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_RIM, frame + 2, 0xD8FFF0, 0.72f * env);
            }
        }

        // 2. Fluttering canopy leaves shed cleanly during the botanical baton twirl (0.48..0.80).
        if (!reduced && progress >= 0.48 && progress <= 0.80) {
            double u = (progress - 0.48) / 0.32;
            float fade = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            for (int i = 0; i < 4; i++) {
                double drop = Math.clamp(u * 0.95 + i * 0.14, 0.06, 0.96);
                double driftX = Math.sin(now * 0.22 + i * 1.9) * 0.095 + (i - 1.5) * 0.095;
                var pt = cup.add(driftX, 0.10 - drop * 0.28, 0.065 + (i % 2 == 0 ? 0.02 : -0.01));
                if (pt.z > -0.15) continue;
                double sz = 0.064 * (1.0 - 0.22 * drop);
                addHerbBillboard(out, pt, sz * 1.18, sz * 0.86,
                        com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_LEAF,
                        frame + i, overdraft ? 0xFFB05C : (ripeBuds > 0 && i == 0 ? 0xFFF4B0 : 0x62F095),
                        (float) (0.96 * fade * (1.0 - 0.35 * drop)));
            }
        }

        // 3. Soft rooted tap sprout-ring rising along the heartwood shaft (0.71..0.89).
        if (progress >= 0.71 && progress <= 0.89) {
            double u = (progress - 0.71) / 0.18;
            float fade = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            float shaftY = (float) (0.22 + 0.72 * u);
            var ringF = item.transformPosition(new Vector3f(0f, shaftY, 0f));
            if (ringF.z < -0.15f) {
                double sz = 0.075 + 0.045 * u;
                addHerbBillboard(out, new net.minecraft.world.phys.Vec3(ringF.x, ringF.y, ringF.z),
                        sz, sz * 0.58, com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_RIM,
                        frame, coreColor, 0.78f * fade);
            }
        }
        return out;
    }

    private static void addHerbBillboard(
            java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> out,
            net.minecraft.world.phys.Vec3 at, double hw, double hh,
            int material, int frame, int tint, float alpha) {
        if (alpha < 0.01f) return;
        float u0 = (Math.floorMod(frame, 4) * 128 + 0.5f) / 512f;
        float u1 = u0 + 127f / 512f;
        float v0 = 0.5f / 128f;
        float v1 = 1f - v0;
        var a = at.add(-hw, -hh, 0);
        var b = at.add(hw, -hh, 0);
        var c = at.add(hw, hh, 0);
        var d = at.add(-hw, hh, 0);
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(a, b, c, d, tint, alpha, material, false, u0, u1, v0, v1));
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(d, c, b, a, tint, alpha, material, true, u0, u1, v0, v1));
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
