package com.myriad.client.firstperson.hand;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.FirstPersonArmVisibility;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.SupplyUsePayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/**
 * Pure armless first-person idle poses, micro-motion, and use animations for the 5 tactical supplies.
 * Supports both mainhand and offhand with sagittal mirroring, preserves tail frames when the last item
 * is consumed, and aborts immediately on hotbar switch or item swap.
 */
public final class SupplyHandView {
    private static final float CONSUME_SECONDS = 0.45f;
    private static final float DEPLOY_SECONDS = 0.38f;
    private static final float ACTIVATE_SECONDS = 0.48f;

    private static final class HandAnim {
        int kind = -1;
        long startNanos;
        int slot = -1;
        ItemStack ghost = ItemStack.EMPTY;

        void clear() {
            kind = -1;
            startNanos = 0L;
            slot = -1;
            ghost = ItemStack.EMPTY;
        }

        boolean active() {
            return kind >= 0 && !ghost.isEmpty();
        }
    }

    private static final HandAnim MAIN = new HandAnim();
    private static final HandAnim OFF = new HandAnim();
    private static LocalPlayer owner;
    private static ClientLevel world;

    private SupplyHandView() {}

    public static void reset() {
        MAIN.clear();
        OFF.clear();
        owner = null;
        world = null;
    }

    public static void onUse(SupplyUsePayload payload) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        Item item = itemForKind(payload.kind());
        if (item == null) return;
        attach(mc);
        HandAnim anim = payload.offhand() ? OFF : MAIN;
        anim.kind = payload.kind();
        anim.startNanos = System.nanoTime();
        anim.slot = mc.player.getInventory().getSelectedSlot();
        anim.ghost = new ItemStack(item);
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !ClientDataHolder.modEnabled()
                || !FirstPersonArmVisibility.hidePlayerArms()
                || !player.isAlive() || player.isSpectator()
                || mc.getCameraEntity() != player || !mc.options.getCameraType().isFirstPerson()
                || RespawnSpectatorView.isActive() || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            reset();
            return false;
        }
        attach(mc);

        InteractionHand hand = event.getHand();
        HandAnim anim = hand == InteractionHand.OFF_HAND ? OFF : MAIN;
        ItemStack held = event.getItemStack();
        int heldKind = kindOf(held);

        // Interrupt tail-frame animation immediately if player switched hotbar slot or swapped to another item.
        if (anim.active()) {
            boolean slotChanged = hand == InteractionHand.MAIN_HAND
                    && player.getInventory().getSelectedSlot() != anim.slot;
            boolean switchedItem = !held.isEmpty() && heldKind != anim.kind;
            float duration = durationOf(anim.kind);
            float elapsed = (System.nanoTime() - anim.startNanos) * 1e-9f;
            if (slotChanged || switchedItem || elapsed >= duration) {
                anim.clear();
            }
        }

        int renderKind = anim.active() ? anim.kind : heldKind;
        if (renderKind < 0) {
            return false;
        }

        ItemStack renderStack = anim.active() ? anim.ghost : held;
        boolean playing = anim.active();
        float progress = playing
                ? Mth.clamp((System.nanoTime() - anim.startNanos) * 1e-9f / durationOf(renderKind), 0f, 1f)
                : 0f;
        boolean consumedLast = playing && held.isEmpty();

        boolean mainLeft = player.getMainArm() == HumanoidArm.LEFT;
        boolean left = hand == InteractionHand.MAIN_HAND ? mainLeft : !mainLeft;
        float side = left ? -1f : 1f;

        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            WeaponMicroMotion.apply(event, 0.72, playing);

            float time = player.tickCount + Mth.clamp(event.getPartialTick(), 0f, 1f);
            float equipDrop = playing ? 0f : -0.45f * event.getEquipProgress();

            // Base right-authored idle pose in camera space (+X right, +Y up, -Z forward)
            float x = 0.42f;
            float y = -0.34f + equipDrop;
            float z = -0.78f;
            float rotX = 8f;
            float rotY = -18f;
            float rotZ = 0f;
            float scale = 0.92f;

            switch (renderKind) {
                case SupplyUsePayload.BLOOD_PILL, SupplyUsePayload.MANA_PILL -> {
                    y += 0.012f * Mth.sin(time * 0.14f);
                    rotZ = -4f + 1.5f * Mth.sin(time * 0.11f);
                }
                case SupplyUsePayload.SPIRIT_SNARE -> {
                    x = 0.44f;
                    y = -0.38f + equipDrop + 0.010f * Mth.sin(time * 0.13f);
                    z = -0.82f;
                    rotX = 24f;
                    rotY = -22f;
                    scale = 0.88f;
                }
                case SupplyUsePayload.SCOUT_TOTEM -> {
                    x = 0.44f;
                    y = -0.36f + equipDrop + 0.014f * Mth.sin(time * 0.15f);
                    z = -0.84f;
                    rotX = 6f;
                    rotY = -20f + 5f * Mth.sin(time * 0.08f);
                    scale = 0.95f;
                }
                case SupplyUsePayload.TRUE_SIGHT_CHARM -> {
                    x = 0.42f;
                    y = -0.31f + equipDrop + 0.016f * Mth.sin(time * 0.16f);
                    z = -0.80f;
                    rotX = 4f;
                    rotY = -14f + 12f * Mth.sin(time * 0.10f);
                    scale = 0.90f;
                }
                default -> {}
            }

            if (playing) {
                switch (renderKind) {
                    case SupplyUsePayload.BLOOD_PILL, SupplyUsePayload.MANA_PILL -> {
                        // Drink / imbue: lift toward lower-center, tilt to pour, shiver, then settle or fade.
                        float lift = smoothstep(0f, 0.32f, progress);
                        float settle = smoothstep(0.72f, 1f, progress);
                        float arc = lift * (1f - settle);
                        float buzz = (progress > 0.30f && progress < 0.76f)
                                ? Mth.sin(progress * 52f) * 0.012f : 0f;
                        x = Mth.lerp(arc, x, 0.14f) + buzz;
                        y = Mth.lerp(arc, y, -0.16f) + Math.abs(buzz) * 0.5f;
                        z = Mth.lerp(arc, z, -0.58f);
                        rotX += arc * 26f;
                        rotY += arc * 28f;
                        rotZ += arc * 48f;
                        if (consumedLast) {
                            scale *= 1f - 0.92f * smoothstep(0.68f, 1f, progress);
                        } else {
                            scale *= 1f - 0.14f * arc;
                        }
                    }
                    case SupplyUsePayload.SPIRIT_SNARE, SupplyUsePayload.SCOUT_TOTEM -> {
                        // Deploy: crisp pull-back windup, then brisk forward-downward push/plant.
                        float pull = smoothstep(0f, 0.28f, progress) * (1f - smoothstep(0.28f, 0.46f, progress));
                        float push = smoothstep(0.26f, 0.68f, progress);
                        float fade = smoothstep(0.62f, 1f, progress);
                        x = x + pull * 0.05f - push * 0.18f;
                        y = y + pull * 0.08f - push * 0.22f;
                        z = z + pull * 0.12f - push * 0.48f;
                        rotX += pull * -14f + push * (renderKind == SupplyUsePayload.SPIRIT_SNARE ? 34f : 22f);
                        rotY += push * 14f;
                        if (consumedLast) {
                            scale *= 1f - 0.94f * fade;
                        } else {
                            scale *= 1f - 0.25f * push * (1f - fade * 0.5f);
                        }
                    }
                    case SupplyUsePayload.TRUE_SIGHT_CHARM -> {
                        // Activate: raise toward center-front, spin rapidly with tremor, pulse & dissolve.
                        float raise = smoothstep(0f, 0.28f, progress);
                        float burst = smoothstep(0.75f, 1f, progress);
                        float spin = smoothstep(0.18f, 0.88f, progress);
                        float shake = (progress > 0.25f && progress < 0.80f)
                                ? Mth.sin(progress * 68f) * 0.010f : 0f;
                        x = Mth.lerp(raise, x, 0.12f) + shake;
                        y = Mth.lerp(raise, y, -0.14f);
                        z = Mth.lerp(raise, z, -0.66f) - burst * 0.18f;
                        rotY += spin * 420f;
                        rotX += raise * -8f;
                        float pulse = 1f + 0.24f * Mth.sin(burst * Mth.PI);
                        scale *= consumedLast ? pulse * (1f - 0.94f * smoothstep(0.78f, 1f, progress)) : pulse;
                    }
                    default -> {}
                }
            }

            // Apply sagittal mirroring for left hand (ADR 0009: X -> -X, rotY -> -rotY, rotZ -> -rotZ)
            pose.translate(side * x, y, z);
            pose.mulPose(new Matrix4f()
                    .rotateY((float) Math.toRadians(side * rotY))
                    .rotateX((float) Math.toRadians(rotX))
                    .rotateZ((float) Math.toRadians(side * rotZ)));
            if (scale > 0.01f) {
                pose.scale(scale, scale, scale);
                ItemDisplayContext ctx = left
                        ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                        : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
                ClientItemRenderer.submit(player, renderStack, ctx, pose,
                        event.getSubmitNodeCollector(), event.getPackedLight());
            }
        } finally {
            pose.popPose();
        }
        event.setCanceled(true);
        return true;
    }

    private static void attach(Minecraft mc) {
        if (owner != mc.player || world != mc.level) {
            reset();
            owner = mc.player;
            world = mc.level;
        }
    }

    private static float durationOf(int kind) {
        return switch (kind) {
            case SupplyUsePayload.BLOOD_PILL, SupplyUsePayload.MANA_PILL -> CONSUME_SECONDS;
            case SupplyUsePayload.SPIRIT_SNARE, SupplyUsePayload.SCOUT_TOTEM -> DEPLOY_SECONDS;
            case SupplyUsePayload.TRUE_SIGHT_CHARM -> ACTIVATE_SECONDS;
            default -> CONSUME_SECONDS;
        };
    }

    private static float smoothstep(float edge0, float edge1, float value) {
        float t = Mth.clamp((value - edge0) / (edge1 - edge0), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static int kindOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return -1;
        if (stack.is(ModItems.BLOOD_PILL.get())) return SupplyUsePayload.BLOOD_PILL;
        if (stack.is(ModItems.MANA_PILL.get())) return SupplyUsePayload.MANA_PILL;
        if (stack.is(ModItems.SPIRIT_SNARE.get())) return SupplyUsePayload.SPIRIT_SNARE;
        if (stack.is(ModItems.SCOUT_TOTEM.get())) return SupplyUsePayload.SCOUT_TOTEM;
        if (stack.is(ModItems.TRUE_SIGHT_CHARM.get())) return SupplyUsePayload.TRUE_SIGHT_CHARM;
        return -1;
    }

    private static Item itemForKind(int kind) {
        return switch (kind) {
            case SupplyUsePayload.BLOOD_PILL -> ModItems.BLOOD_PILL.get();
            case SupplyUsePayload.MANA_PILL -> ModItems.MANA_PILL.get();
            case SupplyUsePayload.SPIRIT_SNARE -> ModItems.SPIRIT_SNARE.get();
            case SupplyUsePayload.SCOUT_TOTEM -> ModItems.SCOUT_TOTEM.get();
            case SupplyUsePayload.TRUE_SIGHT_CHARM -> ModItems.TRUE_SIGHT_CHARM.get();
            default -> null;
        };
    }
}
