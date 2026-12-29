package com.myriad.client.state;

import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.UiFeedback;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.hud.CombatHudState;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.registry.ModItems;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Live Minecraft client bridge for {@link TacticalBeltPolicy}. */
@Environment(EnvType.CLIENT)
public final class TacticalBeltClient {
    private TacticalBeltClient() {}

    public static boolean replacesVanillaHotbar() {
        Minecraft mc = Minecraft.getInstance();
        return TacticalBeltPolicy.replacesVanillaHotbar(
                ClientDataHolder.modEnabled(),
                LobbyHudPolicy.isInLobby(),
                CombatHudState.suppressesVanillaStatus(),
                isCreativeOrSpectator(mc));
    }

    public static boolean locksHotbar() {
        Minecraft mc = Minecraft.getInstance();
        return TacticalBeltPolicy.locksHotbar(
                ClientDataHolder.modEnabled(),
                CombatHudState.suppressesVanillaStatus(),
                !ClientDataHolder.characterId().isEmpty(),
                isCreativeOrSpectator(mc));
    }

    public static boolean showsBelt() {
        Minecraft mc = Minecraft.getInstance();
        return TacticalBeltPolicy.showsBelt(
                ClientDataHolder.modEnabled(),
                LobbyHudPolicy.isInLobby(),
                CombatHudState.suppressesVanillaStatus(),
                isCreativeOrSpectator(mc));
    }

    public static boolean isInTrainingGround(Minecraft mc) {
        if (mc == null) return false;
        if (mc.level != null && mc.level.dimension().equals(TrainingGroundMap.KEY)) return true;
        var snap = LobbyClient.snapshot();
        return snap != null && snap.training();
    }

    public static boolean interceptsInventoryKey(Minecraft mc) {
        if (mc == null || mc.player == null) return false;
        return TacticalBeltPolicy.interceptsInventoryKey(
                ClientDataHolder.modEnabled(),
                LobbyHudPolicy.isInLobby(),
                isInTrainingGround(mc),
                isCreativeOrSpectator(mc),
                mc.gui.screen() != null);
    }

    /** Opens the context-appropriate panel when E is intercepted (Lobby / Training / Smart Hub). */
    public static void openSmartHub(Minecraft mc) {
        if (mc == null || mc.player == null) return;
        if (com.myriad.client.duel.DuelClient.phase("PREPARE")) {
            com.myriad.client.duel.DuelClient.open();
            return;
        }
        TacticalBeltPolicy.EKeyDestination dest = TacticalBeltPolicy.resolveEKeyDestination(
                ClientDataHolder.modEnabled(),
                LobbyHudPolicy.isInLobby(),
                isInTrainingGround(mc),
                isCreativeOrSpectator(mc),
                false);
        switch (dest) {
            case LOBBY -> LobbyClient.open();
            case TRAINING -> mc.setScreenAndShow(new TrainScreen());
            case SMART_HUB -> {
                if (FirstGroupSkills.active(ClientDataHolder.characterId())) {
                    mc.setScreenAndShow(FirstGroupScreen.openSmart());
                }
            }
            case NONE -> {}
        }
    }

    /** Resolves the smart initial tab for the local player's current state. */
    public static int resolveSmartHubTab() {
        var data = ClientDataHolder.get();
        if (data == null || !FirstGroupSkills.active(data.characterId())) {
            return TacticalBeltPolicy.TAB_SKILLS;
        }
        boolean legacyBudget = data.buffs().containsKey("g1_legacy_skill_budget");
        boolean hasLearnable = false;
        if (data.skillPoints() > 0) {
            for (var skill : FirstGroupSkills.candidates(data.characterId())) {
                if (FirstGroupSkills.learnError(data.characterId(), data.skillLevels(),
                        data.skillPoints(), data.level(), skill.getId(), !legacyBudget) == null) {
                    hasLearnable = true;
                    break;
                }
            }
        }
        var access = UiFeedback.shopAccess();
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc != null ? mc.player : null;
        boolean hasPotion = countItem(player, ModItems.BLOOD_PILL.get()) + countItem(player, ModItems.MANA_PILL.get()) > 0;
        boolean hasVision = countItem(player, ModItems.SCOUT_TOTEM.get()) + countItem(player, ModItems.TRUE_SIGHT_CHARM.get()) > 0;
        return TacticalBeltPolicy.smartHubTab(
                data.skillPoints(),
                hasLearnable,
                access.supplies(),
                access.attributes(),
                data.gold(),
                data.training() && data.noGoldCost(),
                hasPotion,
                hasVision);
    }

    public static int countItem(LocalPlayer player, Item item) {
        if (player == null || item == null) return 0;
        int total = 0;
        if (player.getOffhandItem().is(item)) total += player.getOffhandItem().getCount();
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static boolean isCreativeOrSpectator(Minecraft mc) {
        if (mc == null || mc.player == null) return true;
        return mc.player.isCreative() || mc.player.isSpectator();
    }
}
