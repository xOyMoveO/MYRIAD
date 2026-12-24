package com.myriad.client;

import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.state.MinimapClientState;
import com.myriad.client.state.MinimapConfig;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

public final class KeyHintClientChecks implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext client) {
        if (!Boolean.getBoolean("myriad.keyHintClientTest")) return;
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            server.runOnServer(mc -> QueueLobby.sync(mc.getPlayerList().getPlayers().getFirst()));
            client.waitFor(mc -> LobbyClient.snapshot() != null && mc.gui.screen() == null && mc.gui.overlay() == null, 200);
            client.runOnClient(mc -> {
                check(!ClientDataHolder.modEnabled(), "Mod starts disabled");
                check(KeyHintOverlay.current(mc) == null, "Disabled mod hides the menu hint even with lobby data");
            });
            server.runOnServer(mc -> {
                ModState.setEnabled(true);
                if (GameManager.get() == null) {
                    GameManager.create();
                    GameManager.get().setServer(mc);
                }
                PlayerDataProvider.syncToClient(mc.getPlayerList().getPlayers().getFirst());
            });
            client.waitFor(mc -> KeyHintOverlay.current(mc) == KeyHintOverlay.Hint.LOBBY, 200);
            client.runOnClient(mc -> {
                check(KeyHintOverlay.keyName(MyriadClient.KEY_LOBBY).getString().equals("H"), "Default lobby key");
                clientGeometry();
            });
            client.takeScreenshot("key-hint-lobby");
            client.getInput().pressKey(MyriadClient.KEY_LOBBY);
            client.waitForScreen(LobbyScreen.class);
            client.runOnClient(mc -> {
                check(KeyHintOverlay.current(mc) == null, "Existing H opens the lobby and hides its hint");
                mc.setScreenAndShow(null);
                bind(MyriadClient.KEY_LOBBY, InputConstants.UNKNOWN);
                check(KeyHintOverlay.keyName(MyriadClient.KEY_LOBBY).getString().equals("Not Bound"), "Unbind never displays H");
            });
            client.takeScreenshot("key-hint-lobby-unbound");
            client.runOnClient(mc -> bind(MyriadClient.KEY_LOBBY, MyriadClient.KEY_LOBBY.getDefaultKey()));
            server.runOnServer(mc -> queue(mc, "join"));
            client.waitFor(mc -> LobbyClient.snapshot() != null && LobbyClient.snapshot().position() > 0, 200);
            client.runOnClient(mc -> {
                check(KeyHintOverlay.current(mc) == KeyHintOverlay.Hint.LOBBY, "Queued player keeps the menu hint");
            });
            server.runOnServer(mc -> queue(mc, "leave"));
            client.waitFor(mc -> LobbyClient.snapshot() != null && LobbyClient.snapshot().position() == 0);
            client.runOnClient(mc -> {
                for (var binding : skillKeys()) bind(binding, InputConstants.UNKNOWN);
                check(KeyHintOverlay.unboundSkills().size() == 4, "Four unbound slots, excluding F");
                ClientDataHolder.updatePickState(pick(0, -1));
                check(KeyHintOverlay.current(mc) == null, "Draft hides the hint");
                ClientDataHolder.updatePickState(pick(1, Long.MAX_VALUE));
                check(KeyHintOverlay.current(mc) == null, "Preparation countdown hides the hint");
                ClientDataHolder.updatePickState(null);
                LobbyClient.clear();
                check(KeyHintOverlay.current(mc) == null, "No lobbystate: do not identify an ordinary world as a lobby");
            });
            server.runOnServer(KeyHintClientChecks::startMatch);
            client.waitFor(mc -> KeyHintOverlay.current(mc) == KeyHintOverlay.Hint.INFO, 200);
            client.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
            client.takeScreenshot("key-hint-skills-unbound");
            client.runOnClient(mc -> {
                check(KeyHintOverlay.unboundSkills().stream().allMatch(slot -> KeyHintOverlay.hotbarConflict(mc.options, slot)),
                        "All four default number keys are occupied by the hotbar");
                bind(MyriadClient.KEY_SKILL_Q, keyboard(InputConstants.KEY_U));
                bind(MyriadClient.KEY_SKILL_E, keyboard(InputConstants.KEY_I));
                check(KeyHintOverlay.unboundSkills().stream().map(KeyHintOverlay.SkillHint::slot).toList().equals(List.of(2, 4)),
                        "Only W and R are recommended after two binds");
                bind(mc.options.keyHotbarSlots[1], InputConstants.UNKNOWN);
                var missing = KeyHintOverlay.unboundSkills();
                check(!KeyHintOverlay.hotbarConflict(mc.options, missing.getFirst())
                                && KeyHintOverlay.hotbarConflict(mc.options, missing.getLast())
                                && KeyHintOverlay.otherConflict(mc.options, missing.getFirst()) == null,
                        "Conflict disappears only for the number that was freed");
                var originalDrop = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mc.options.keyDrop);
                bind(mc.options.keyDrop, keyboard(InputConstants.KEY_2));
                check(KeyHintOverlay.otherConflict(mc.options, missing.getFirst()) != null,
                        "A user binding on a recommended digit is also reported");
                bind(mc.options.keyDrop, originalDrop);
                bind(mc.options.keyHotbarSlots[1], mc.options.keyHotbarSlots[1].getDefaultKey());
            });
            client.takeScreenshot("key-hint-skills-partial");
            client.runOnClient(mc -> {
                bind(MyriadClient.KEY_SKILL_W, keyboard(InputConstants.KEY_O));
                check(KeyHintOverlay.unboundSkills().stream().map(KeyHintOverlay.SkillHint::slot).toList().equals(List.of(4)),
                        "Only the ultimate is recommended");
                bind(MyriadClient.KEY_SKILL_R, keyboard(InputConstants.KEY_K));
                check(KeyHintOverlay.unboundSkills().isEmpty(), "All bound removes reminders immediately");
            });
            client.takeScreenshot("key-hint-info");
            client.getInput().pressKey(MyriadClient.KEY_INFO);
            client.waitForScreen(FirstGroupScreen.class);
            client.runOnClient(mc -> {
                check(KeyHintOverlay.current(mc) == null, "Existing C opens the panel and hides its hint");
                mc.setScreenAndShow(null);
                var mouse = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_4);
                bind(MyriadClient.KEY_INFO, mouse);
                check(KeyHintOverlay.keyName(MyriadClient.KEY_INFO).getString().equals(mouse.getDisplayName().getString()),
                        "Rebound mouse key uses the current game's translation");
            });
            client.takeScreenshot("key-hint-info-mouse");
            client.runOnClient(mc -> {
                bind(MyriadClient.KEY_INFO, MyriadClient.KEY_INFO.getDefaultKey());
                bind(MyriadClient.KEY_SKILL_R, InputConstants.UNKNOWN);
                check(KeyHintOverlay.unboundSkills().size() == 1, "Unbinding again restores the reminder");
                mc.setScreenAndShow(new ChatScreen("", false));
                check(KeyHintOverlay.current(mc) == null, "Chat hides the hint");
                mc.setScreenAndShow(null);
            });
            client.getInput().holdKey(options -> options.keyPlayerList);
            client.waitFor(mc -> MatchTabOverlay.active() && KeyHintOverlay.current(mc) == null);
            client.getInput().releaseKey(options -> options.keyPlayerList);
            client.getInput().pressKey(InputConstants.KEY_F1);
            client.waitFor(mc -> mc.gui.hud.isHidden() && KeyHintOverlay.current(mc) == null);
            client.getInput().pressKey(InputConstants.KEY_F1);
            client.waitFor(mc -> KeyHintOverlay.current(mc) == KeyHintOverlay.Hint.INFO);
            var backdrop = Identifier.parse("myriad:minimap/maps/cherry_rift_frontline_3v3_v2");
            server.runOnServer(mc -> {
                var map = mc.getPlayerList().getPlayers().getFirst();
                Packets.sendToPlayer(map, new NetworkSetup.MinimapBackdropPayload(backdrop));
                Packets.sendToPlayer(map, new NetworkSetup.MinimapSnapshotPayload(true,
                        -145.5F, -112.5F, 146.5F, -112.5F, 146.5F, 110.5F, -145.5F, 110.5F,
                        List.of(), List.of(), List.of()));
            });
            client.waitFor(mc -> backdrop.equals(MinimapClientState.backdrop()));
            client.runOnClient(mc -> {
                var window = mc.getWindow();
                MinimapConfig.x(window.getGuiScaledWidth(), MinimapOverlay.SIZE);
                MinimapConfig.placeAt(window.getGuiScaledWidth(), window.getGuiScaledHeight(),
                        window.getGuiScaledWidth(), window.getGuiScaledHeight(), MinimapOverlay.SIZE);
            });
            client.takeScreenshot("key-hint-minimap-avoidance");
            client.getInput().resizeWindow(480, 320);
            client.waitTicks(3);
            client.takeScreenshot("key-hint-minimap-narrow");
            client.getInput().resizeWindow(854, 480);
            var reload = client.computeOnClient(mc -> {
                mc.getLanguageManager().setSelected("zh_cn");
                return mc.reloadResourcePacks();
            });
            client.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 200);
            reload.join();
            client.runOnClient(mc -> check(net.minecraft.network.chat.Component.translatable(KeyHintOverlay.Hint.INFO.label)
                    .getString().equals("个人信息"), "Visible button label reacts to a language reload"));
            client.takeScreenshot("key-hint-minimap-zh");
            server.runOnServer(mc -> HeroRespawnSystem.begin(mc.getPlayerList().getPlayers().getFirst()));
            client.waitFor(mc -> mc.player.isSpectator() && KeyHintOverlay.current(mc) == null);
            client.runOnClient(mc -> {
                MinimapConfig.reset();
                for (var binding : skillKeys()) bind(binding, binding.getDefaultKey());
            });
            server.runOnServer(mc -> {
                HeroRespawnSystem.reset(mc);
                GameManager.get().resetToLobby(mc, false);
                QueueLobby.sync(mc.getPlayerList().getPlayers().getFirst());
            });
            client.waitFor(mc -> KeyHintOverlay.current(mc) == KeyHintOverlay.Hint.LOBBY, 200);
            client.takeScreenshot("key-hint-lobby-zh");
        }
        client.waitFor(mc -> KeyHintOverlay.current(mc) == null && LobbyClient.snapshot() == null);
        System.out.println("[MYRIAD-KEY-HINTS] PASS: scene switches, original H/C actions, bound labels, conflict checks, hidden surfaces and HUD fit");
    }

    private static void clientGeometry() {
        var map = new ScreenRectangle(300, 110, 120, 90);
        var hotbar = new ScreenRectangle(150, 190, 210, 20);
        check(KeyHintOverlay.findTop(330, 420, 210, 15, List.of(hotbar, map)) == 89,
                "A bottom-right map moves the hint above the visible frame with a gap");
        check(KeyHintOverlay.findTop(330, 420, 210, 15, List.of(new ScreenRectangle(300, 10, 130, 200))) < 0,
                "No safe room means hide rather than cover another element");
        check(KeyHintOverlay.findTop(365, 420, 210, 15, List.of(hotbar)) == 169,
                "A horizontally adjacent element still gets the configured gap");
    }

    private static NetworkSetup.PickStatePayload pick(int state, long countdown) {
        return new NetworkSetup.PickStatePayload(state, "guardian", "", "", -1, countdown, Map.of(), Map.of());
    }

    private static void queue(MinecraftServer server, String action) {
        var player = server.getPlayerList().getPlayers().getFirst();
        QueueLobby.handle(player, new LobbyNetworking.Action(action, "", QueueLobby.snapshot(player).queueToken()));
    }

    private static void startMatch(MinecraftServer server) {
        var player = server.getPlayerList().getPlayers().getFirst();
        var state = GameManager.snapshot().getAsJsonObject();
        state.addProperty("phase", "PLAYING");
        state.addProperty("matchStartTime", server.overworld().getGameTime());
        state.getAsJsonObject("factions").addProperty(player.getUUID().toString(), "guardian");
        GameManager.restore(state, server);
        var data = PlayerDataProvider.get(player);
        data.setFaction(Faction.GUARDIAN);
        data.setCharacterId("fenjue");
        data.setModMaxHealth(1000);
        data.setModHealthInitialized(true);
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        player.setHealth(1000);
        player.setGameMode(GameType.ADVENTURE);
        BlockPos floor = BlockPos.containing(player.getX(), player.getY() - 1, player.getZ());
        if (server.overworld().getBlockState(floor).isAir()) {
            server.overworld().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        }
        PlayerDataProvider.syncToClient(player);
        QueueLobby.sync(player);
    }

    private static List<KeyMapping> skillKeys() {
        return List.of(MyriadClient.KEY_SKILL_Q, MyriadClient.KEY_SKILL_W, MyriadClient.KEY_SKILL_E, MyriadClient.KEY_SKILL_R);
    }

    private static InputConstants.Key keyboard(int keyCode) {
        return InputConstants.Type.KEYBOARD.getOrCreate(keyCode);
    }

    private static void bind(KeyMapping mapping, InputConstants.Key key) {
        mapping.setKey(key);
        KeyMapping.resetMapping();
    }

    private static void check(boolean value, String error) {
        if (!value) throw new AssertionError(error);
    }
}
