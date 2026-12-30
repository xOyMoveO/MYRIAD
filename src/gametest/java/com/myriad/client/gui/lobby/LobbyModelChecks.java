package com.myriad.client.gui.lobby;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

/** Open the real lobby via its binding and extract every model in a disposable client world. */
@SuppressWarnings("UnstableApiUsage")
public final class LobbyModelChecks {
    private LobbyModelChecks() {}

    public static void run(ClientGameTestContext ctx) {
        try (var world = ctx.worldBuilder().setUseConsistentSettings(true).create()) {
            world.getServer().runOnServer(server -> {
                var host = server.getPlayerList().getPlayers().getFirst();
                ModState.setEnabled(true, server);
                if (GameManager.get() == null) {
                    GameManager.create();
                    GameManager.get().setServer(server);
                }
                host.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                if (!LobbySystem.teleportToLobby(host)) throw new AssertionError("Lobby entry");
                PlayerDataProvider.broadcastModState(server);
                QueueLobby.sync(host);
            });
            ctx.waitFor(mc -> mc.level != null && mc.level.dimension().equals(LobbyMap.KEY) && mc.player != null
                    && ClientDataHolder.modEnabled() && LobbyClient.snapshot() != null, 400);
            // Let the dimension change and initial client hints settle before the native key.
            ctx.waitTicks(16);
            int offered = ctx.computeOnClient(mc -> Option.MAP_OFFERED.value());
            ctx.runOnClient(mc -> {
                mc.setScreenAndShow(null);
                Option.MAP_OFFERED.set(1);
            });
            ctx.getInput().pressKey(MyriadClient.KEY_LOBBY);
            ctx.waitTicks(3);
            ctx.runOnClient(mc -> System.out.println("[lobby-model] post-H " + mc.gui.screen()));
            ctx.waitForScreen(LobbyScreen.class);
            ctx.waitTicks(6);
            int previous = ctx.computeOnClient(mc -> Option.HERO_SKIN.value());
            var oldHero = ctx.computeOnClient(mc -> HeroJournal.get().showcase());
            try {
                for (int skin : new int[]{1, 0}) {
                    ctx.runOnClient(mc -> Option.HERO_SKIN.set(skin));
                    for (var hero : CharacterType.playableValues()) {
                        ctx.runOnClient(mc -> {
                            var lobby = (LobbyScreen) mc.gui.screen();
                            if (!lobby.saveHero(hero)) throw new AssertionError("Select " + hero);
                        });
                        ctx.waitTicks(3);
                        ctx.runOnClient(mc -> {
                            var screen = (LobbyScreen) mc.gui.screen();
                            var click = new MouseButtonEvent(screen.width / 2, screen.height / 2,
                                    new MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0));
                            if (!screen.mouseClicked(click, false) || !screen.mouseReleased(click))
                                throw new AssertionError("Click " + hero);
                        });
                        ctx.waitTicks(5);
                        if (skin == 1) ctx.takeScreenshot("lobby-model-" + hero.getId());
                        System.out.println("[lobby-model] rendered " + hero.getId() + " skin=" + skin);
                    }
                }
                ctx.waitTicks(48);
            } finally {
                ctx.runOnClient(mc -> {
                    Option.HERO_SKIN.set(previous);
                    Option.MAP_OFFERED.set(offered);
                    HeroJournal.get().showcase(oldHero);
                    mc.setScreenAndShow(null);
                });
            }
            ctx.getInput().pressKey(MyriadClient.KEY_LOBBY);
            ctx.waitForScreen(LobbyScreen.class);
            ctx.waitTicks(6);
            ctx.runOnClient(mc -> mc.setScreenAndShow(null));
            System.out.println("[lobby-model] PASS open, both skins, clicks and reopen");
        }
    }
}
