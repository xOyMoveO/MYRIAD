package com.myriad.client;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.MapOptionsScreen;
import com.myriad.client.gui.SkillKeyScreen;
import com.myriad.client.gui.astral.ThemeScreen;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.player.PlayerDataProvider;
import java.net.InetAddress;
import java.net.ServerSocket;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.level.GameType;

/** Opt-in real-client screenshot & motion sequence capture for UI visual polish verification. */
@SuppressWarnings("UnstableApiUsage")
final class UiPolishCapture {
    private UiPolishCapture() {}

    static void record(ClientGameTestContext context) {
        context.getInput().resizeWindow(1920, 1080);
        var langReload = context.computeOnClient(mc -> {
            mc.options.guiScale().set(3);
            mc.resizeGui();
            mc.getLanguageManager().setSelected("zh_cn");
            return mc.reloadResourcePacks();
        });
        context.waitFor(mc -> langReload.isDone() && mc.gui.overlay() == null, 400);
        langReload.join();

        // 1. Loading / Connecting & Opening crystal backdrop on TitleScreen (before opening a world)
        try (var loopback = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int port = loopback.getLocalPort();
            context.runOnClient(mc -> {
                var target = new ServerData("MYRIAD", "127.0.0.1:" + port, ServerData.Type.OTHER);
                ConnectScreen.startConnecting(new TitleScreen(false), mc,
                        new ServerAddress("127.0.0.1", port), target, false, null);
            });
            context.waitTicks(12);
            shot(context, "01-loading-connect");
            context.runOnClient(mc -> {
                var title = new TitleScreen(false);
                mc.gui.setScreen(title);
                InterfaceCapture.press(title, "myriad.ui.replay");
            });
            context.waitTicks(38);
            shot(context, "01b-opening-loading");
            context.runOnClient(mc -> mc.gui.setScreen(new TitleScreen(false)));
            context.waitTicks(4);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        // 2. Settings screens showcase + ThemeScreen entrance & toggle motion
        context.runOnClient(mc -> mc.gui.setScreen(new ThemeScreen(new TitleScreen(false))));
        for (int f = 0; f < 5; f++) {
            context.waitTicks(1);
            context.takeScreenshot(String.format("polish-motion-theme-%02d", f));
        }
        context.waitTicks(6);
        shot(context, "02-settings-theme");
        context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "myriad.ui.ui_background"));
        for (int f = 5; f < 10; f++) {
            context.waitTicks(1);
            context.takeScreenshot(String.format("polish-motion-theme-%02d", f));
        }
        context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "myriad.ui.undo"));

        context.runOnClient(mc -> mc.gui.setScreen(new ClientOptionsScreen(new TitleScreen(false))));
        context.waitTicks(10);
        shot(context, "03-settings-myriad");

        context.runOnClient(mc -> mc.gui.setScreen(new VideoSettingsScreen(new TitleScreen(false), mc, mc.options)));
        context.waitTicks(10);
        shot(context, "04-settings-video");

        context.runOnClient(mc -> mc.gui.setScreen(new MapOptionsScreen(new TitleScreen(false))));
        context.waitTicks(10);
        shot(context, "05-settings-map");

        context.runOnClient(mc -> mc.gui.setScreen(new SkillKeyScreen(new ClientOptionsScreen(new TitleScreen(false)), null)));
        context.waitTicks(10);
        shot(context, "06-settings-keys");

        // 3. Offline Full 3D Hero Preview (HeroArchiveScreen model tab) for 4 distinct heroes + spin motion
        captureHeroModel(context, CharacterType.TIANXING, "07-hero-tianxing", true);
        captureHeroModel(context, CharacterType.CHIXIAO, "08-hero-chixiao", false);
        captureHeroModel(context, CharacterType.JIE, "09-hero-jie", false);
        captureHeroModel(context, CharacterType.QINUO, "10-hero-qinuo", false);

        // 4. Hero Archive structured inline skills tab
        context.runOnClient(mc -> mc.gui.setScreen(new HeroArchiveScreen(new TitleScreen(false), CharacterType.TIANXING)));
        context.waitTicks(10);
        shot(context, "11-archive-skills");
        context.runOnClient(mc -> mc.gui.setScreen(new TitleScreen(false)));
        context.waitTicks(3);

        // 5. Enter real integrated world -> Training Ground -> BattleHub (界枢) all 3 tabs + motion
        try (var world = context.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.SURVIVAL);
                ModState.setEnabled(true, s);
                if (GameManager.get() == null) {
                    GameManager.create();
                    GameManager.get().setServer(s);
                }
                if (!TrainingGround.enter(player)) throw new AssertionError("Training unavailable");
                var data = PlayerDataProvider.get(player);
                data.setCharacterId("tianxing");
                data.setLevel(10);
                data.setSkillPoints(6);
                data.setGold(2400);
                var q = FirstGroupSkills.node("tianxing", 2);
                var w = FirstGroupSkills.node("tianxing", 3);
                data.setSkillLevel(q.getId(), 2);
                data.setSkillLevel(w.getId(), 1);
                data.setBuff("g1_attribute_" + FirstGroupGrowth.ATTRIBUTES.getFirst(), 5);
                PlayerDataProvider.syncToClient(player);
            });
            context.waitFor(mc -> mc.level != null && mc.level.dimension().equals(TrainingGroundMap.KEY)
                    && ClientDataHolder.get() != null && "tianxing".equals(ClientDataHolder.get().characterId()), 300);
            context.waitTicks(10);

            context.runOnClient(mc -> mc.gui.setScreen(new FirstGroupScreen(0)));
            for (int f = 0; f < 4; f++) {
                context.waitTicks(1);
                context.takeScreenshot(String.format("polish-motion-nexus-%02d", f));
            }
            context.waitTicks(6);
            shot(context, "12-nexus-skills");

            context.runOnClient(mc -> mc.gui.setScreen(new FirstGroupScreen(1)));
            for (int f = 4; f < 8; f++) {
                context.waitTicks(1);
                context.takeScreenshot(String.format("polish-motion-nexus-%02d", f));
            }
            context.waitTicks(6);
            shot(context, "13-nexus-attributes");

            context.runOnClient(mc -> mc.gui.setScreen(new FirstGroupScreen(2)));
            for (int f = 8; f < 12; f++) {
                context.waitTicks(1);
                context.takeScreenshot(String.format("polish-motion-nexus-%02d", f));
            }
            context.waitTicks(6);
            shot(context, "14-nexus-supplies");

            context.runOnClient(mc -> mc.gui.setScreen(null));
        }
        System.out.println("[UI-POLISH-CAPTURE] PASS: captured all showcase screens and motion sequences.");
    }

    private static void captureHeroModel(ClientGameTestContext context, CharacterType hero, String name, boolean spin) {
        context.runOnClient(mc -> {
            var archive = new HeroArchiveScreen(new TitleScreen(false), hero);
            mc.gui.setScreen(archive);
            try {
                var tabField = HeroArchiveScreen.class.getDeclaredField("tab");
                tabField.setAccessible(true);
                tabField.setInt(archive, 5);
                archive.resize(archive.width, archive.height);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        context.waitTicks(14);
        shot(context, name);
        if (spin) {
            for (int f = 0; f < 12; f++) {
                final int step = f;
                context.runOnClient(mc -> {
                    if (mc.gui.screen() instanceof HeroArchiveScreen archive) {
                        try {
                            var stageField = HeroArchiveScreen.class.getDeclaredField("stage");
                            stageField.setAccessible(true);
                            var stage = (com.myriad.client.gui.lobby.HeroStage) stageField.get(archive);
                            stage.setYaw(-22f + step * 30f);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }
                });
                context.waitTicks(2);
                context.takeScreenshot(String.format("polish-motion-hero-%02d", f));
            }
        }
    }

    private static void shot(ClientGameTestContext context, String name) {
        context.waitTicks(4);
        var path = context.takeScreenshot("polish-" + name);
        System.out.println("[UI-POLISH-CAPTURE] " + name + " -> " + path);
    }
}
