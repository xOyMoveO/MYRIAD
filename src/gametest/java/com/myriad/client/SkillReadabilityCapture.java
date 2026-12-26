package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.client.gui.choice.CharacterChoiceLayout;
import com.myriad.client.gui.choice.CharacterGuideScreen;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.choice.SkillChoiceLayout;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Captures live Chinese in-game screenshots of all skill description surfaces for visual inspection. */
@SuppressWarnings("UnstableApiUsage")
final class SkillReadabilityCapture {
    private static final String[] GROUPS = {"passive", "regular", "main", "ultimate"};

    private SkillReadabilityCapture() {}

    static void record(ClientGameTestContext context) {
        try (TestSingleplayerContext singleplayer = context.worldBuilder().setUseConsistentSettings(true).create()) {
            context.getInput().resizeWindow(1280, 720);
            var reload = context.computeOnClient(mc -> {
                mc.options.guiScale().set(2);
                mc.getLanguageManager().setSelected("zh_cn");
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

            // 1. FirstGroupScreen hover card: Jie (multi-phase summary + 2 damage segments + limit)
            selectHero(context, server, CharacterType.JIE, 8);
            openFirstGroupAndHover(context, 2, "skill-ui-hover-jie");

            // 2. FirstGroupScreen hover card: Yingxiao (dense fields split cleanly + damage + limit)
            selectHero(context, server, CharacterType.YINGXIAO, 10);
            openFirstGroupAndHover(context, 6, "skill-ui-hover-yingxiao");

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

            context.runOnClient(mc -> mc.setScreenAndShow(null));
        }
        System.out.println("[MYRIAD-SKILL-READABILITY-CAPTURE] PASS: captured 5 live UI screenshots");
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

    private static void openFirstGroupAndHover(ClientGameTestContext context, int skillIndex, String shotName) {
        context.runOnClient(mc -> mc.setScreenAndShow(new FirstGroupScreen(false)));
        context.waitForScreen(FirstGroupScreen.class);
        context.waitTicks(4);
        context.runOnClient(mc -> {
            var screen = mc.gui.screen();
            if (screen == null) return;
            var font = mc.font;
            int labelWidth = Math.max(font.width(Component.translatable("screen.myriad.g1.one_short").getString()),
                    font.width(Component.translatable("screen.myriad.g1.both_short").getString()));
            for (String g : GROUPS) {
                labelWidth = Math.max(labelWidth, font.width(Component.translatable("screen.myriad.g1." + g).getString()));
            }
            var layout = SkillChoiceLayout.create(screen.width, screen.height, 0, labelWidth);
            var icon = layout.skillIcon(skillIndex);
            moveGuiCursor(mc, screen, icon.x() + icon.w() * 0.5, icon.y() + icon.h() * 0.5);
        });
        context.waitTicks(4);
        context.takeScreenshot(shotName);
    }

    private static void moveGuiCursor(Minecraft mc, Screen screen, double guiX, double guiY) {
        var window = mc.getWindow();
        double rawX = guiX * window.getScreenWidth() / Math.max(1.0, screen.width);
        double rawY = guiY * window.getScreenHeight() / Math.max(1.0, screen.height);
        mc.mouseHandler.onMove(window.handle(), rawX, rawY, 0.0, 0.0);
    }
}
