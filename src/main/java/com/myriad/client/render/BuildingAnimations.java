package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.Myriad;
import com.myriad.client.LobbyClient;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Client-side layered animation engine for lane defense towers (Tiers 1-3) and base crystals.
 * Preserves single-entity ItemDisplays and full static item icons while animating crown prisms,
 * astrolabe rings, mid-shaft halos, floating wing blades, and sanctuary guard crystals at 60/120fps.
 * Honors LobbyClient.reducedMotion() and responds to vanilla lock-on / fire entity events.
 */
public final class BuildingAnimations {
    private static final float TOWER_CORE_Y = (24.0F - 8.0F) / 16.0F;   // +1.0F  (world Y = 7.0 muzzle)
    private static final float TOWER_MID_Y = (6.2F - 8.0F) / 16.0F;     // -0.1125F
    private static final float CRYSTAL_CORE_Y = (11.2F - 8.0F) / 16.0F; // +0.20F
    private static final float GUARD_GEM_Y = (9.0F - 8.0F) / 16.0F;     // +0.0625F
    private static final float GUARD_GEM_R = 6.0F / 16.0F;              // 0.375F
    private static final float[][] GUARD_OFFSETS = {
            {0.0F, -GUARD_GEM_R},
            {0.0F, GUARD_GEM_R},
            {GUARD_GEM_R, 0.0F},
            {-GUARD_GEM_R, 0.0F},
    };

    public enum Kind {
        TOWER_1_BLUE("tower_01_qingque", 1, new String[]{"core", "ring_a", "ring_b"}),
        TOWER_1_RED("tower_01_qingque_red", 1, new String[]{"core", "ring_a", "ring_b"}),
        TOWER_2_BLUE("tower_02_yunlei", 2, new String[]{"core", "ring_a", "ring_b", "mid_halo", "shards"}),
        TOWER_2_RED("tower_02_yunlei_red", 2, new String[]{"core", "ring_a", "ring_b", "mid_halo", "shards"}),
        TOWER_3_BLUE("tower_03_tianque", 3, new String[]{"core", "ring_a", "ring_b", "ring_c", "wings"}),
        TOWER_3_RED("tower_03_tianque_red", 3, new String[]{"core", "ring_a", "ring_b", "ring_c", "wings"}),
        CRYSTAL_BLUE("crystal_lingyuan", 0, new String[]{"core", "ring_a", "ring_b", "guard_gem"}),
        CRYSTAL_RED("crystal_lingyuan_red", 0, new String[]{"core", "ring_a", "ring_b", "guard_gem"});

        final String folder;
        final int tier;
        final String[] layerNames;
        private ItemStack baseStack;
        private ItemStack[] layerStacks;

        Kind(String folder, int tier, String[] layerNames) {
            this.folder = folder;
            this.tier = tier;
            this.layerNames = layerNames;
        }

        ItemStack baseStack() {
            if (baseStack == null) {
                baseStack = paperModel("building_anim/" + folder + "/base");
            }
            return baseStack;
        }

        ItemStack[] layerStacks() {
            if (layerStacks == null) {
                layerStacks = new ItemStack[layerNames.length];
                for (int i = 0; i < layerNames.length; i++) {
                    layerStacks[i] = paperModel("building_anim/" + folder + "/" + layerNames[i]);
                }
            }
            return layerStacks;
        }
    }

    private static final class PulseState {
        float prevCharge;
        float charge;
        int chargeHoldTicks;
        float prevFire;
        float fire;
        float prevExtraSpin;
        float extraSpin;
        int idleTicks;
    }

    private static float prevTicks;
    private static float currentTicks;
    private static final Map<Integer, PulseState> PULSES = new HashMap<>();

    private BuildingAnimations() { }

    private static ItemStack paperModel(String path) {
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(Myriad.MODID, path));
        return stack;
    }

    public static Kind resolve(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        Item item = stack.getItem();
        if (item == ModItems.TOWER_01_BLUE.get()) return Kind.TOWER_1_BLUE;
        if (item == ModItems.TOWER_01_RED.get()) return Kind.TOWER_1_RED;
        if (item == ModItems.TOWER_02_BLUE.get()) return Kind.TOWER_2_BLUE;
        if (item == ModItems.TOWER_02_RED.get()) return Kind.TOWER_2_RED;
        if (item == ModItems.TOWER_03_BLUE.get()) return Kind.TOWER_3_BLUE;
        if (item == ModItems.TOWER_03_RED.get()) return Kind.TOWER_3_RED;
        if (item == ModItems.CRYSTAL_BLUE.get()) return Kind.CRYSTAL_BLUE;
        if (item == ModItems.CRYSTAL_RED.get()) return Kind.CRYSTAL_RED;
        return null;
    }

    public static void onCharge(int entityId) {
        PulseState pulse = PULSES.computeIfAbsent(entityId, ignored -> new PulseState());
        pulse.chargeHoldTicks = 6;
        pulse.idleTicks = 0;
    }

    public static void onFire(int entityId) {
        PulseState pulse = PULSES.computeIfAbsent(entityId, ignored -> new PulseState());
        pulse.fire = 1.0F;
        pulse.chargeHoldTicks = 0;
        pulse.idleTicks = 0;
    }

    public static void tick(Minecraft client) {
        if (client == null || client.level == null) {
            reset();
            return;
        }
        if (client.isPaused() || LobbyClient.reducedMotion()) {
            prevTicks = currentTicks;
            for (PulseState p : PULSES.values()) {
                p.prevCharge = p.charge;
                p.prevFire = p.fire;
                p.prevExtraSpin = p.extraSpin;
            }
            return;
        }
        prevTicks = currentTicks;
        currentTicks += 1.0F;
        if (currentTicks > 1_000_000.0F) {
            prevTicks -= 1_000_000.0F;
            currentTicks -= 1_000_000.0F;
        }
        Iterator<Map.Entry<Integer, PulseState>> it = PULSES.entrySet().iterator();
        while (it.hasNext()) {
            PulseState p = it.next().getValue();
            p.prevCharge = p.charge;
            p.prevFire = p.fire;
            p.prevExtraSpin = p.extraSpin;
            if (p.chargeHoldTicks > 0) {
                p.chargeHoldTicks--;
                p.charge = Math.min(1.0F, p.charge + 0.14F);
            } else {
                p.charge *= 0.80F;
                if (p.charge < 0.004F) p.charge = 0.0F;
            }
            p.fire *= 0.84F;
            if (p.fire < 0.004F) p.fire = 0.0F;
            // Integrate angular velocity monotonically so acceleration & decay never spin backward
            p.extraSpin += p.charge * 0.055F + p.fire * 0.185F;
            if (p.charge == 0.0F && p.fire == 0.0F) {
                p.idleTicks++;
                if (p.idleTicks > 200) it.remove();
            } else {
                p.idleTicks = 0;
            }
        }
    }

    public static void reset() {
        prevTicks = 0.0F;
        currentTicks = 0.0F;
        PULSES.clear();
    }

    /**
     * Prepare layered sub-models when animations are active; returns true if base replaced state.item.
     */
    public static boolean extract(
            Display.ItemDisplay entity,
            ItemModelResolver resolver,
            ItemStackRenderState baseTarget,
            BuildingAnimRenderState animState,
            float partialTick) {
        if (LobbyClient.reducedMotion()) {
            animState.myriad$setBuildingKind(null);
            return false;
        }
        Display.ItemDisplay.ItemRenderState renderSub = entity.itemRenderState();
        if (renderSub == null) {
            animState.myriad$setBuildingKind(null);
            return false;
        }
        Kind kind = resolve(renderSub.itemStack());
        if (kind == null) {
            animState.myriad$setBuildingKind(null);
            return false;
        }
        ItemDisplayContext ctx = renderSub.itemTransform();
        resolver.updateForNonLiving(baseTarget, kind.baseStack(), ctx, entity);

        ItemStack[] stacks = kind.layerStacks();
        ItemStackRenderState[] layers = animState.myriad$buildingLayers();
        if (layers == null || layers.length != stacks.length) {
            layers = new ItemStackRenderState[stacks.length];
            for (int i = 0; i < stacks.length; i++) {
                layers[i] = new ItemStackRenderState();
            }
            animState.myriad$setBuildingLayers(layers);
        }
        for (int i = 0; i < stacks.length; i++) {
            resolver.updateForNonLiving(layers[i], stacks[i], ctx, entity);
        }
        animState.myriad$setBuildingKind(kind);
        animState.myriad$setBuildingEntityId(entity.getId());
        animState.myriad$setBuildingPartialTick(partialTick);
        return true;
    }

    public static void submitDynamicLayers(
            BuildingAnimRenderState animState,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            int packedLight,
            int outlineColor) {
        Kind kind = animState.myriad$buildingKind();
        if (kind == null) return;
        ItemStackRenderState[] layers = animState.myriad$buildingLayers();
        if (layers == null || layers.length != kind.layerNames.length) return;

        float pt = animState.myriad$buildingPartialTick();
        float time = Mth.lerp(pt, prevTicks, currentTicks);
        float phase = (animState.myriad$buildingEntityId() * 1.37F) % (Mth.TWO_PI);

        PulseState pulse = PULSES.get(animState.myriad$buildingEntityId());
        float charge = pulse == null ? 0.0F : Mth.lerp(pt, pulse.prevCharge, pulse.charge);
        float fire = pulse == null ? 0.0F : Mth.lerp(pt, pulse.prevFire, pulse.fire);
        float extraSpin = pulse == null ? 0.0F : Mth.lerp(pt, pulse.prevExtraSpin, pulse.extraSpin);

        if (kind.tier == 0) {
            submitBaseCrystal(layers, poseStack, collector, packedLight, outlineColor, time, phase, charge, fire, extraSpin);
        } else {
            submitTower(kind.tier, layers, poseStack, collector, packedLight, outlineColor, time, phase, charge, fire, extraSpin);
        }
    }

    private static void submitTower(
            int tier,
            ItemStackRenderState[] layers,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            int light,
            int outline,
            float time,
            float phase,
            float charge,
            float fire,
            float extraSpin) {
        // 0: core prism (gentle hover + stately spin + fire pulse)
        float coreBob = Mth.sin(time * 0.055F + phase) * 0.032F;
        float coreScale = 1.0F + charge * 0.06F + fire * 0.22F;
        submitPart(layers[0], poseStack, collector, light, outline,
                0.0F, TOWER_CORE_Y + coreBob, 0.0F,
                time * 0.011F + extraSpin * 1.35F + phase, 0.0F, 0.0F,
                coreScale, coreScale, coreScale);

        // 1: ring_a (stately clockwise astrolabe spin + subtle nutation)
        float ringAScale = 1.0F + charge * 0.03F + fire * 0.07F;
        submitPart(layers[1], poseStack, collector, light, outline,
                0.0F, TOWER_CORE_Y, 0.0F,
                time * 0.0095F + extraSpin * 1.10F + phase,
                Mth.sin(time * 0.030F + phase) * 0.08F,
                0.0F,
                ringAScale, ringAScale, ringAScale);

        // 2: ring_b (counter-rotating astrolabe ring)
        float ringBScale = 1.0F + charge * 0.025F + fire * 0.055F;
        submitPart(layers[2], poseStack, collector, light, outline,
                0.0F, TOWER_CORE_Y, 0.0F,
                -(time * 0.0075F + extraSpin * 0.90F) + phase * 0.7F,
                0.0F,
                Mth.cos(time * 0.027F + phase) * 0.08F,
                ringBScale, ringBScale, ringBScale);

        if (tier == 2) {
            // 3: mid_halo (floating horizontal mid-shaft bronze halo)
            float haloBob = Mth.sin(time * 0.045F + phase) * 0.020F;
            submitPart(layers[3], poseStack, collector, light, outline,
                    0.0F, TOWER_MID_Y + haloBob, 0.0F,
                    -(time * 0.0065F + extraSpin * 0.45F) + phase,
                    0.0F, 0.0F, 1.0F, 1.0F, 1.0F);
            // 4: shards (4 orbiting micro-crystal shards around crown)
            float shardBob = Mth.sin(time * 0.070F + phase + 1.0F) * 0.030F;
            float shardScale = 1.0F + fire * 0.14F;
            submitPart(layers[4], poseStack, collector, light, outline,
                    0.0F, TOWER_CORE_Y + shardBob, 0.0F,
                    time * 0.014F + extraSpin * 1.25F + phase,
                    0.0F, 0.0F, shardScale, shardScale, shardScale);
        } else if (tier == 3) {
            // 3: ring_c (third outer sovereign ring at contrasting speed)
            float ringCScale = 1.0F + charge * 0.035F + fire * 0.085F;
            submitPart(layers[3], poseStack, collector, light, outline,
                    0.0F, TOWER_CORE_Y, 0.0F,
                    time * 0.0135F + extraSpin * 1.45F + phase * 1.3F,
                    Mth.cos(time * 0.035F + phase) * 0.10F,
                    0.0F,
                    ringCScale, ringCScale, ringCScale);
            // 4: wings (4 flanking floating wing blades with serene breath & slight fire flare)
            float wingBob = Mth.sin(time * 0.048F + phase) * 0.032F;
            float wingFlare = 1.0F + charge * 0.04F + fire * 0.09F;
            submitPart(layers[4], poseStack, collector, light, outline,
                    0.0F, TOWER_MID_Y + wingBob, 0.0F,
                    0.0F, 0.0F, 0.0F,
                    wingFlare, 1.0F, wingFlare);
        }
    }

    private static void submitBaseCrystal(
            ItemStackRenderState[] layers,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            int light,
            int outline,
            float time,
            float phase,
            float charge,
            float fire,
            float extraSpin) {
        // 0: giant suspended nexus monolith
        float coreBob = Mth.sin(time * 0.045F + phase) * 0.035F;
        float coreScale = 1.0F + charge * 0.05F + fire * 0.16F;
        submitPart(layers[0], poseStack, collector, light, outline,
                0.0F, CRYSTAL_CORE_Y + coreBob, 0.0F,
                time * 0.0085F + extraSpin * 1.25F + phase, 0.0F, 0.0F,
                coreScale, coreScale, coreScale);

        // 1: first grand octagonal astrolabe ring
        float ringAScale = 1.0F + charge * 0.025F + fire * 0.06F;
        submitPart(layers[1], poseStack, collector, light, outline,
                0.0F, CRYSTAL_CORE_Y, 0.0F,
                time * 0.0072F + extraSpin * 0.95F + phase,
                Mth.sin(time * 0.024F + phase) * 0.06F,
                0.0F,
                ringAScale, ringAScale, ringAScale);

        // 2: counter-rotating second grand astrolabe ring
        float ringBScale = 1.0F + charge * 0.02F + fire * 0.05F;
        submitPart(layers[2], poseStack, collector, light, outline,
                0.0F, CRYSTAL_CORE_Y, 0.0F,
                -(time * 0.0058F + extraSpin * 0.80F) + phase * 0.6F,
                0.0F,
                Mth.cos(time * 0.022F + phase) * 0.06F,
                ringBScale, ringBScale, ringBScale);

        // 3: four cardinal guard pillar mini crystals spinning in place with staggered hover phase
        float gemScale = 1.0F + charge * 0.04F + fire * 0.15F;
        for (int k = 0; k < GUARD_OFFSETS.length; k++) {
            float gPhase = phase + k * Mth.HALF_PI;
            float gBob = Mth.sin(time * 0.065F + gPhase) * 0.024F;
            submitPart(layers[3], poseStack, collector, light, outline,
                    GUARD_OFFSETS[k][0], GUARD_GEM_Y + gBob, GUARD_OFFSETS[k][1],
                    time * 0.018F + extraSpin * 1.50F + gPhase,
                    0.0F, 0.0F,
                    gemScale, gemScale, gemScale);
        }
    }

    private static void submitPart(
            ItemStackRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            int light,
            int outline,
            float tx,
            float ty,
            float tz,
            float yawRad,
            float pitchRad,
            float rollRad,
            float sx,
            float sy,
            float sz) {
        if (state.isEmpty()) return;
        poseStack.pushPose();
        poseStack.translate(tx, ty, tz);
        if (yawRad != 0.0F) poseStack.rotate(Axis.YP, yawRad);
        if (pitchRad != 0.0F) poseStack.rotate(Axis.XP, pitchRad);
        if (rollRad != 0.0F) poseStack.rotate(Axis.ZP, rollRad);
        if (sx != 1.0F || sy != 1.0F || sz != 1.0F) poseStack.scale(sx, sy, sz);
        state.submit(poseStack, collector, light, OverlayTexture.NO_OVERLAY, outline);
        poseStack.popPose();
    }
}
