package com.myriad.client.state;

/**
 * Pure-state policy controlling MYRIAD hotbar replacement, main-hand weapon lock,
 * 3-slot tactical belt visibility, and E-key Smart Hub routing.
 *
 * Intentionally free of client-only Minecraft classes so server GameTests can verify
 * every state transition without triggering client classloading.
 */
public final class TacticalBeltPolicy {
    public enum EKeyDestination {
        NONE,
        LOBBY,
        TRAINING,
        SMART_HUB
    }

    public static final int TAB_SKILLS = 0;
    public static final int TAB_ATTRIBUTES = 1;
    public static final int TAB_SUPPLIES = 2;

    public static final int BELT_WIDTH = 100;
    public static final int BELT_HEIGHT = 40;

    private TacticalBeltPolicy() {}

    /** Whether MYRIAD replaces the vanilla 9-slot hotbar and held-item tooltip. */
    public static boolean replacesVanillaHotbar(
            boolean modEnabled, boolean inLobby, boolean combatEligible, boolean creativeOrSpectator) {
        return !creativeOrSpectator && (inLobby || (modEnabled && combatEligible));
    }

    /** Whether slot 0 (exclusive weapon) is locked against scroll and 1-9 hotbar switching. */
    public static boolean locksHotbar(
            boolean modEnabled, boolean combatEligible, boolean hasRole, boolean creativeOrSpectator) {
        return !creativeOrSpectator && modEnabled && combatEligible && hasRole;
    }

    /** Whether the 3-slot tactical belt HUD should be displayed. */
    public static boolean showsBelt(
            boolean modEnabled, boolean inLobby, boolean combatEligible, boolean creativeOrSpectator) {
        return !creativeOrSpectator && !inLobby && modEnabled && combatEligible;
    }

    /** Whether the vanilla inventory key (E) opens a MYRIAD panel instead of the vanilla 27-slot backpack. */
    public static boolean interceptsInventoryKey(
            boolean modEnabled, boolean inLobby, boolean creativeOrSpectator, boolean screenOpen) {
        return interceptsInventoryKey(modEnabled, inLobby, false, creativeOrSpectator, screenOpen);
    }

    public static boolean interceptsInventoryKey(
            boolean modEnabled, boolean inLobby, boolean inTrainingGround, boolean creativeOrSpectator, boolean screenOpen) {
        return resolveEKeyDestination(modEnabled, inLobby, inTrainingGround, creativeOrSpectator, screenOpen)
                != EKeyDestination.NONE;
    }

    /** Resolves which screen E opens: Lobby menu in lobby, Training panel in training ground, Smart Hub in combat. */
    public static EKeyDestination resolveEKeyDestination(
            boolean modEnabled, boolean inLobby, boolean inTrainingGround, boolean creativeOrSpectator, boolean screenOpen) {
        if (screenOpen || creativeOrSpectator) return EKeyDestination.NONE;
        if (inLobby) return EKeyDestination.LOBBY;
        if (inTrainingGround) return EKeyDestination.TRAINING;
        if (modEnabled) return EKeyDestination.SMART_HUB;
        return EKeyDestination.NONE;
    }

    /** Computes radial wheel sector index (0 at top, clockwise) or -1 inside the cancel deadzone. */
    public static int wheelSector(double dx, double dy, double deadzoneRadius, int count) {
        if (count <= 0) return -1;
        if (dx * dx + dy * dy < deadzoneRadius * deadzoneRadius) return -1;
        double angle = Math.atan2(dy, dx) + Math.PI / 2.0 + Math.PI / count;
        angle = ((angle % (Math.PI * 2.0)) + Math.PI * 2.0) % (Math.PI * 2.0);
        return Math.min(count - 1, (int) Math.floor(angle / (Math.PI * 2.0 / count)));
    }

    /** Player first-person arms are hidden during MYRIAD combat/training, but never inside the lobby. */
    public static boolean shouldHideFirstPersonArms(
            boolean modEnabled,
            boolean inLobby,
            boolean localFirstPersonCamera,
            boolean spectator,
            boolean respawnSpectating) {
        return modEnabled
                && !inLobby
                && localFirstPersonCamera
                && !spectator
                && !respawnSpectating;
    }

    /**
     * Picks the most useful initial tab when opening the Smart Hub via E:
     * 1. Unspent skill points with at least one learnable skill -> Skills.
     * 2. Fountain/training supply access while missing potions or vision, and either free training or
     *    enough gold for supplies (< attribute price or attributes unavailable) -> Supplies.
     * 3. Otherwise -> Attributes.
     */
    public static int smartHubTab(
            int skillPoints,
            boolean hasLearnableSkill,
            boolean canBuySupplies,
            boolean canBuyAttributes,
            int gold,
            boolean trainingNoGold,
            boolean hasPotion,
            boolean hasVision) {
        if (skillPoints > 0 && hasLearnableSkill) {
            return TAB_SKILLS;
        }
        if (canBuySupplies && (!hasPotion || !hasVision)
                && (trainingNoGold || (gold >= 60 && (!canBuyAttributes || gold < 360)))) {
            return TAB_SUPPLIES;
        }
        return TAB_ATTRIBUTES;
    }
}
