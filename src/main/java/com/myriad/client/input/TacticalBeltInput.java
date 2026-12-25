package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.lobby.TacticalSupplyWheel;
import com.myriad.client.platform.KeyInput;
import com.myriad.client.platform.MouseInput;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.client.state.TacticalBeltClient;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Coordinates two hold-to-act tactical belt interactions:
 * 1. Holding Z ({@link MyriadClient#KEY_SUPPLY_POTION}) opens {@link TacticalSupplyWheel}; quick tap uses smart potion.
 * 2. Holding the use key for placeable tactical items (X for Scout Totem, G for Spirit Snare, or right-click while
 *    holding either item) shows a live 3D ghost outline + effective range preview while the player aims freely,
 *    and places directly on release.
 */
public final class TacticalBeltInput {
    public enum PreviewKind {
        NONE,
        SCOUT_TOTEM,
        SPIRIT_SNARE;

        public double castRadius() {
            return this == SCOUT_TOTEM ? TacticalSupplySystem.WARD_CAST_RADIUS : TacticalSupplySystem.TRAP_CAST_RADIUS;
        }

        public double effectRadius() {
            return this == SCOUT_TOTEM ? TacticalSupplySystem.WARD_RADIUS : TacticalSupplySystem.TRAP_RADIUS;
        }

        public int payloadSlot() {
            return this == SCOUT_TOTEM ? UseSupplyPayload.ITEM_SCOUT_TOTEM : UseSupplyPayload.ITEM_SPIRIT_SNARE;
        }

        public Item item() {
            return this == SCOUT_TOTEM ? ModItems.SCOUT_TOTEM.get() : ModItems.SPIRIT_SNARE.get();
        }
    }

    public enum TriggerSource {
        NONE,
        BELT_VISION,
        BELT_TRAP,
        HELD_USE
    }

    private static final long WHEEL_HOLD_NANOS = 160_000_000L;

    private static boolean potionHeld;
    private static long potionPressedNanos;
    private static boolean potionWheelOpened;

    private static PreviewKind previewKind = PreviewKind.NONE;
    private static TriggerSource triggerSource = TriggerSource.NONE;
    private static Vec3 cachedTarget;

    private TacticalBeltInput() {}

    public static PreviewKind previewKind() {
        return previewKind;
    }

    public static TriggerSource triggerSource() {
        return triggerSource;
    }

    public static boolean isPreviewActive() {
        return previewKind != PreviewKind.NONE;
    }

    public static Vec3 currentTarget(Minecraft mc) {
        if (previewKind == PreviewKind.NONE || mc == null || mc.player == null || mc.level == null) {
            return null;
        }
        return previewKind == PreviewKind.SCOUT_TOTEM
                ? TacticalSupplySystem.resolveTotemPlacement(mc.level, mc.player)
                : TacticalSupplySystem.resolveTrapPlacement(mc.level, mc.player);
    }

    public static Vec3 cachedTarget() {
        return cachedTarget;
    }

    public static void reset() {
        TacticalSupplyWheel.cancel();
        potionHeld = false;
        potionPressedNanos = 0L;
        potionWheelOpened = false;
        clearPreview();
    }

    public static void onWheelClosed() {
        potionHeld = false;
        potionPressedNanos = 0L;
        potionWheelOpened = false;
    }

    public static void clearPreview() {
        previewKind = PreviewKind.NONE;
        triggerSource = TriggerSource.NONE;
        cachedTarget = null;
    }

    public static void tick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || !mc.isWindowActive()
                || !ClientDataHolder.modEnabled() || LobbyHudPolicy.isInLobby()
                || !mc.player.isAlive() || mc.player.isSpectator()
                || ClientDataHolder.syncedCounter("hero_respawn") > 0) {
            if (potionHeld || isPreviewActive()) reset();
            return;
        }

        // 1. Check Z hold threshold for consumable wheel
        if (potionHeld && !potionWheelOpened) {
            if (mc.gui.screen() != null || !TacticalBeltClient.showsBelt()) {
                potionHeld = false;
            } else if (System.nanoTime() - potionPressedNanos >= WHEEL_HOLD_NANOS) {
                potionWheelOpened = true;
                if (!TacticalSupplyWheel.open()) {
                    potionHeld = false;
                    potionWheelOpened = false;
                }
            }
        }

        // 2. Maintain active placement preview
        if (previewKind != PreviewKind.NONE) {
            if (mc.gui.screen() != null || !ownsPreviewItem(mc.player, previewKind)) {
                clearPreview();
                return;
            }
            if (triggerSource == TriggerSource.HELD_USE && !mc.options.keyUse.isDown()) {
                confirmPlacement();
                return;
            }
            if (triggerSource == TriggerSource.BELT_VISION && !MyriadClient.KEY_SUPPLY_VISION.isDown()) {
                confirmPlacement();
                return;
            }
            if (triggerSource == TriggerSource.BELT_TRAP && !MyriadClient.KEY_SUPPLY_TRAP.isDown()) {
                confirmPlacement();
                return;
            }
            cachedTarget = currentTarget(mc);
        }
    }

    /**
     * Handles press & release of Z / X / G (and Esc cancel).
     * Returns true if the event was consumed by the tactical belt input state machine.
     */
    public static boolean onKeyInput(Minecraft mc, KeyInput event) {
        if (mc == null || mc.player == null || mc.level == null) return false;

        // Release events always fire even if key was bound to mouse or screen transitioned
        if (event.getAction() == InputConstants.RELEASE) {
            if (event.matches(MyriadClient.KEY_SUPPLY_POTION)) {
                if (TacticalSupplyWheel.isOpen()) {
                    TacticalSupplyWheel.confirmAndClose();
                    return true;
                }
                if (potionHeld && !potionWheelOpened) {
                    potionHeld = false;
                    if (mc.gui.screen() == null && canUseBelt(mc)) {
                        Packets.sendToServer(new UseSupplyPayload(UseSupplyPayload.SLOT_POTION));
                    }
                    return true;
                }
                return false;
            }
            if (previewKind != PreviewKind.NONE) {
                if (triggerSource == TriggerSource.BELT_VISION && event.matches(MyriadClient.KEY_SUPPLY_VISION)) {
                    confirmPlacement();
                    return true;
                }
                if (triggerSource == TriggerSource.BELT_TRAP && event.matches(MyriadClient.KEY_SUPPLY_TRAP)) {
                    confirmPlacement();
                    return true;
                }
                if (triggerSource == TriggerSource.HELD_USE && event.matches(mc.options.keyUse)) {
                    confirmPlacement();
                    return true;
                }
            }
            return false;
        }

        if (event.getAction() != InputConstants.PRESS) {
            return false;
        }
        if (mc.gui.screen() != null) {
            return false;
        }
        if (previewKind != PreviewKind.NONE && event.getKey() == InputConstants.KEY_ESCAPE) {
            clearPreview();
            return true;
        }
        if (!canUseBelt(mc)) {
            return false;
        }

        // Z: press starts hold timer; release quickly -> instant potion, hold >= 160ms -> consumable wheel
        if (event.matches(MyriadClient.KEY_SUPPLY_POTION)) {
            while (MyriadClient.KEY_SUPPLY_POTION.consumeClick()) {}
            if (previewKind != PreviewKind.NONE) clearPreview();
            if (!potionHeld) {
                potionHeld = true;
                potionWheelOpened = false;
                potionPressedNanos = System.nanoTime();
            }
            return true;
        }

        // X: Scout Totem -> hold-to-preview placement; True Sight Charm -> instant activation
        if (event.matches(MyriadClient.KEY_SUPPLY_VISION)) {
            while (MyriadClient.KEY_SUPPLY_VISION.consumeClick()) {}
            if (TacticalBeltClient.countItem(mc.player, ModItems.SCOUT_TOTEM.get()) > 0) {
                startPreview(mc, PreviewKind.SCOUT_TOTEM, TriggerSource.BELT_VISION);
            } else {
                Packets.sendToServer(new UseSupplyPayload(UseSupplyPayload.SLOT_VISION));
            }
            return true;
        }

        // G: Spirit Snare -> hold-to-preview placement
        if (event.matches(MyriadClient.KEY_SUPPLY_TRAP)) {
            while (MyriadClient.KEY_SUPPLY_TRAP.consumeClick()) {}
            if (TacticalBeltClient.countItem(mc.player, ModItems.SPIRIT_SNARE.get()) > 0) {
                startPreview(mc, PreviewKind.SPIRIT_SNARE, TriggerSource.BELT_TRAP);
            } else {
                Packets.sendToServer(new UseSupplyPayload(UseSupplyPayload.SLOT_TRAP));
            }
            return true;
        }

        return false;
    }

    /**
     * Intercepts vanilla right-click {@code startUseItem} when the player is holding a placeable tactical item
     * (Scout Totem or Spirit Snare) in mainhand or offhand, entering hold-to-preview placement instead of instant drop.
     */
    public static boolean beginHeldItemPreview(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || mc.gui.screen() != null) return false;
        if (!canUseBelt(mc)) return false;
        PreviewKind held = placeableKindInHand(mc.player);
        if (held == PreviewKind.NONE) return false;
        if (previewKind == PreviewKind.NONE) {
            startPreview(mc, held, TriggerSource.HELD_USE);
        }
        return true;
    }

    /** Cancels an active placement preview on right-click (for X/G) or left-click (for held right-click). */
    public static boolean onMouseButton(MouseInput event) {
        if (previewKind == PreviewKind.NONE) return false;
        if (event.getAction() != InputConstants.PRESS) return false;
        if (triggerSource == TriggerSource.HELD_USE && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
            clearPreview();
            return true;
        }
        if ((triggerSource == TriggerSource.BELT_VISION || triggerSource == TriggerSource.BELT_TRAP)
                && event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
            clearPreview();
            return true;
        }
        return false;
    }

    private static void startPreview(Minecraft mc, PreviewKind kind, TriggerSource source) {
        potionHeld = false;
        potionWheelOpened = false;
        previewKind = kind;
        triggerSource = source;
        cachedTarget = currentTarget(mc);
    }

    private static void confirmPlacement() {
        PreviewKind kind = previewKind;
        clearPreview();
        if (kind != PreviewKind.NONE) {
            Packets.sendToServer(new UseSupplyPayload(kind.payloadSlot()));
        }
    }

    private static boolean canUseBelt(Minecraft mc) {
        return mc.player != null
                && mc.player.isAlive()
                && !mc.player.isSpectator()
                && ClientDataHolder.modEnabled()
                && !LobbyHudPolicy.isInLobby()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0;
    }

    private static boolean ownsPreviewItem(LocalPlayer player, PreviewKind kind) {
        if (player == null || kind == PreviewKind.NONE) return false;
        if (triggerSource == TriggerSource.HELD_USE) {
            return placeableKindInHand(player) == kind;
        }
        return TacticalBeltClient.countItem(player, kind.item()) > 0;
    }

    private static PreviewKind placeableKindInHand(LocalPlayer player) {
        PreviewKind main = kindOf(player.getMainHandItem());
        if (main != PreviewKind.NONE) return main;
        return kindOf(player.getOffhandItem());
    }

    private static PreviewKind kindOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return PreviewKind.NONE;
        if (stack.is(ModItems.SCOUT_TOTEM.get())) return PreviewKind.SCOUT_TOTEM;
        if (stack.is(ModItems.SPIRIT_SNARE.get())) return PreviewKind.SPIRIT_SNARE;
        return PreviewKind.NONE;
    }
}
