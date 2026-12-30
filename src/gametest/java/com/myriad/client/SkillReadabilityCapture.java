package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.client.gui.choice.CharacterChoiceLayout;
import com.myriad.client.gui.choice.CharacterGuideScreen;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.choice.NexusLayout;
import com.myriad.client.hud.TermHints;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Verifies nested term hints in three live window layouts. Run once for each language. */
@SuppressWarnings("UnstableApiUsage")
final class SkillReadabilityCapture {
    private SkillReadabilityCapture() {}

    static void record(ClientGameTestContext context) {
        try (TestSingleplayerContext singleplayer = context.worldBuilder().setUseConsistentSettings(true).create()) {
            boolean narrow = "en_us".equals(System.getenv("MYRIAD_BUILD_LANG"));
            context.getInput().resizeWindow(narrow ? 1080 : 1280, narrow ? 780 : 720);
            var reload = context.computeOnClient(mc -> {
                mc.options.guiScale().set(narrow ? 3 : 2);
                mc.resizeGui();
                mc.getLanguageManager().setSelected(System.getenv().getOrDefault("MYRIAD_BUILD_LANG", "zh_cn"));
                return mc.reloadResourcePacks();
            });
            context.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 200);
            reload.join();
            context.waitTicks(4);

            var server = singleplayer.getServer();
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                ModState.setEnabled(true, s);
                TrainingGround.enter(player);
            });
            context.waitFor(mc -> mc.player != null && ClientDataHolder.modEnabled(), 100);

            // 1. FirstGroupScreen selected detail: Jie (multi-phase summary + 2 damage segments + limit)
            selectHero(context, server, CharacterType.JIE, 8);
            selectInHub(context, 2, "skill-ui-detail-jie");

            // 2. FirstGroupScreen selected detail: Yingxiao (dense fields split cleanly + damage + limit)
            selectHero(context, server, CharacterType.YINGXIAO, 10);
            selectInHub(context, 6, "skill-ui-detail-yingxiao");

            // 3. CharacterGuideScreen: Tianxing (overview + structured skill cards + evaluated Lv formula)
            context.runOnClient(mc -> mc.setScreenAndShow(new CharacterGuideScreen(null, CharacterType.TIANXING)));
            context.waitForScreen(CharacterGuideScreen.class);
            context.waitTicks(4);
            context.takeScreenshot("skill-ui-guide-tianxing-top");
            context.runOnClient(mc -> {
                var screen = mc.gui.screen();
                if (screen != null) {
                    moveGuiCursor(mc, screen, screen.width / 2.0, screen.height / 2.0);
                    mc.mouseHandler.onScroll(mc.getWindow().handle(), 0, -4.5);
                }
            });
            context.waitTicks(3);
            context.takeScreenshot("skill-ui-guide-tianxing-skills");

            // 4. CharacterSelectScreen: Shuo (right-hand icon+summary list + rich hover tooltip)
            selectHero(context, server, CharacterType.SHUO, 6);
            context.runOnClient(mc -> mc.setScreenAndShow(new CharacterSelectScreen(null, true)));
            context.waitForScreen(CharacterSelectScreen.class);
            context.waitTicks(4);
            context.runOnClient(mc -> {
                var screen = mc.gui.screen();
                if (screen != null) {
                    var layout = CharacterChoiceLayout.create(screen.width, screen.height,
                            CharacterType.playableValues().length, 0);
                    var vp = layout.skillViewport();
                    moveGuiCursor(mc, screen, vp.x() + vp.w() * 0.45, vp.y() + 22);
                }
            });
            context.waitTicks(3);
            context.takeScreenshot("skill-ui-select-shuo");

            selectHero(context, server, CharacterType.QINGLUO, 6);
            for (int[] size : new int[][]{{1280, 720, 2}, {960, 720, 3}, {1920, 1080, 2}}) {
                context.getInput().resizeWindow(size[0], size[1]);
                context.runOnClient(mc -> {
                    mc.options.guiScale().set(size[2]);
                    mc.resizeGui();
                });
                context.waitTicks(4);
                checkTerm(context, size[0], narrow);
            }
            context.runOnClient(mc -> mc.setScreenAndShow(null));
        }
        System.out.println("[MYRIAD-SKILL-READABILITY-CAPTURE] PASS: captured live character, skill and term panels");
    }

    private static void selectHero(ClientGameTestContext context,
            net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
            CharacterType hero, int level) {
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            CharacterActions.chooseCharacter(player, hero);
            var data = PlayerDataProvider.get(player);
            data.setLevel(level);
            data.setSkillPoints(level);
            PlayerDataProvider.syncToClient(player);
        });
        context.waitFor(mc -> hero.getId().equals(ClientDataHolder.characterId())
                && ClientDataHolder.get() != null && ClientDataHolder.get().level() == level, 100);
        context.waitTicks(2);
    }

    private static void selectInHub(ClientGameTestContext context, int skillIndex, String shotName) {
        context.runOnClient(mc -> mc.setScreenAndShow(new FirstGroupScreen(false)));
        context.waitForScreen(FirstGroupScreen.class);
        context.waitTicks(4);
        context.runOnClient(mc -> {
            var screen = mc.gui.screen();
            if (screen == null) return;
            var layout = NexusLayout.create(screen.width, screen.height, false, false);
            var list = layout.list();
            int x = list.x() + 20 + (skillIndex % 2) * ((list.w() - 11) / 2);
            int y = list.y() + 52 + (skillIndex / 2) * ((list.h() - 38) / 4);
            var click = new MouseButtonEvent(layout.x() + x * layout.scale(), layout.y() + y * layout.scale(),
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            if (!screen.mouseClicked(click, false)) throw new AssertionError("Missing skill " + skillIndex);
        });
        context.waitTicks(4);
        context.takeScreenshot(shotName);
    }

    private static void checkTerm(ClientGameTestContext context, int width, boolean english) {
        context.runOnClient(mc -> mc.setScreenAndShow(new CharacterSelectScreen(null, true)));
        context.waitForScreen(CharacterSelectScreen.class);
        context.waitTicks(5);
        context.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var layout = CharacterChoiceLayout.create(screen.width, screen.height, CharacterType.playableValues().length, 0);
            var vp = layout.skillViewport();
            moveGuiCursor(mc, screen, vp.x() + 14, vp.y() + 22);
        });
        context.waitTicks(4);
        context.takeScreenshot("skill-ui-bud-" + width);
        var input = context.getInput();
        input.holdKey(InputConstants.KEY_LALT);
        try {
            context.waitTicks(3);
            int x = context.computeOnClient(mc -> TermHints.anchorX());
            context.runOnClient(mc -> {
                var screen = (CharacterSelectScreen) mc.gui.screen();
                var box = screen.skillPopover();
                if (box == null || box.y() < 0 || box.bottom() > screen.height || box.right() > screen.width)
                    throw new AssertionError("Skill popover not visible within window");
                moveGuiCursor(mc, screen, box.x() + 20, box.y() + 52);
            });
            context.waitTicks(4);
            context.takeScreenshot("skill-ui-pinned-" + width);
            context.runOnClient(mc -> {
                if (TermHints.anchorX() != x) throw new AssertionError("Alt did not pin the popover");
                if (!"bud".equals(TermHints.hoveredKey()))
                    throw new AssertionError("Expected Spirit Bud, got " + TermHints.hoveredKey());
            });
            if (english && width == 960) {
                context.runOnClient(mc -> {
                    var screen = (CharacterSelectScreen) mc.gui.screen();
                    var box = screen.skillPopover();
                    if (!screen.mouseScrolled(box.x() + 10, box.y() + 55, 0, -20))
                        throw new AssertionError("Long pinned panel must accept wheel input");
                });
                context.waitTicks(3);
                context.takeScreenshot("skill-ui-scroll-bottom");
            }
        } finally {
            input.releaseKey(InputConstants.KEY_LALT);
        }
        context.runOnClient(mc -> moveGuiCursor(mc, mc.gui.screen(), 1, 1));
        context.waitTicks(3);
        context.runOnClient(mc -> {
            if (TermHints.hoveredKey() != null || TermHints.anchorX() > 2) throw new AssertionError("Stale explanation after release");
        });
    }

    private static void moveGuiCursor(Minecraft mc, Screen screen, double guiX, double guiY) {
        var window = mc.getWindow();
        double rawX = guiX * window.getScreenWidth() / Math.max(1.0, screen.width);
        double rawY = guiY * window.getScreenHeight() / Math.max(1.0, screen.height);
        mc.mouseHandler.onMove(window.handle(), rawX, rawY, 0.0, 0.0);
    }
}
