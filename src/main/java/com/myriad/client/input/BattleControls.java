package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.state.MatchScene;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Both controls screens share vanilla bindings. The server owns both phase transitions. */
public final class BattleControls {
    static final KeyMapping UPGRADE = new KeyMapping("key.myriad.upgrade_modifier",
            InputConstants.KEY_LALT, MyriadClient.KEY_CATEGORY);
    static final KeyMapping MAP = new KeyMapping("key.myriad.map_zoom",
            InputConstants.UNKNOWN.getValue(), MyriadClient.KEY_CATEGORY);
    private static boolean opened;
    private static Object connection;

    private BattleControls() {}

    public static void register() {
        KeyMappingHelper.registerKeyMapping(UPGRADE);
        KeyMappingHelper.registerKeyMapping(MAP);
    }

    public static void tick(Minecraft mc) {
        if (connection != mc.getConnection()) {
            connection = mc.getConnection();
            opened = false;
        }
        if (!com.myriad.client.render.MinimapOverlay.isHeld() || mc.level == null)
            com.myriad.client.render.MinimapOverlay.releasePointer();
        var screen = mc.gui.screen();
        if (!MatchScene.preparing()) {
            opened = false;
            if (screen instanceof FirstGroupScreen hub && (hub.isQuick() || MatchScene.cinematic()))
                hub.onClose();
            return;
        }
        if (screen instanceof FirstGroupScreen) opened = true;
        if (opened || screen != null || mc.player == null || mc.player.isSpectator()) return;
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        if (data == null || !data.modEnabled() || !FirstGroupSkills.active(data.characterId())) return;
        opened = true;
        mc.setScreenAndShow(FirstGroupScreen.quick());
    }

    public static boolean mapHeld() {
        var mc = Minecraft.getInstance();
        if (com.myriad.client.duel.DuelClient.active() || !MAP.isDown() || TacticalMapInput.isOpen() || MatchScene.cinematic() || mc.gui.screen() != null) return false;
        var key = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(MAP);
        return !key.equals(InputConstants.UNKNOWN) && TacticalMapKeys.conflict(mc.options, key, true) == null;
    }

    public static boolean tryUpgrade(int slot) {
        if (com.myriad.client.duel.DuelClient.active() || slot < 0 || slot > 3 || !UPGRADE.isDown() || MatchScene.cinematic()
                || Minecraft.getInstance().gui.screen() != null
                || !FirstGroupSkills.active(ClientDataHolder.characterId())) return false;
        FirstGroupScreen.upgrade(slot);
        return true;
    }
}
