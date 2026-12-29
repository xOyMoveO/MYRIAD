package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.gui.lobby.TrainingConsole;
import com.myriad.client.gui.polish.PolishSlider;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.PracticeLab;
import com.myriad.game.training.TrainingActions;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.InputType;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/** Requires the personal training visit created by the world UI matrix. */
@SuppressWarnings("UnstableApiUsage")
final class TrainingConsoleChecks {
    private TrainingConsoleChecks() {}

    private static Button button(Screen page, String key, Object... args) {
        String display = Component.translatable(key, args).getString();
        return page.children().stream().filter(c -> c instanceof Button b && b.visible && b.active
                && b.getMessage().getString().equals(display)).map(Button.class::cast).findFirst()
                .orElseThrow(() -> new AssertionError("Missing training control " + key + " on " + page.getClass()));
    }

    private static void click(ClientGameTestContext ctx, String key, Object... args) {
        ctx.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var target = button(screen, key, args);
            var mouse = new MouseButtonEvent(target.getX() + target.getWidth() / 2., target.getY() + target.getHeight() / 2.,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            if (!screen.mouseClicked(mouse, false)) throw new AssertionError("Non-interactive " + key);
            screen.mouseReleased(mouse);
        });
    }

    private static void review(ClientGameTestContext ctx, String name) {
        ctx.waitTicks(5);
        ctx.runOnClient(mc -> {
            var dialog = mc.gui.screen();
            if (dialog == null || dialog.children().size() != 2 || dialog.getFocused() != button(dialog, "gui.cancel"))
                throw new AssertionError("Review must isolate the two choices and focus cancel: " + name);
        });
        ctx.takeScreenshot("training-" + name);
    }

    private static PolishSlider slider(Screen screen) {
        return screen.children().stream().filter(PolishSlider.class::isInstance)
                .map(PolishSlider.class::cast).findFirst().orElseThrow();
    }

    private static void target(ClientGameTestContext ctx, int key) {
        ctx.runOnClient(mc -> {
            var screen = mc.gui.screen();
            mc.setLastInputType(InputType.KEYBOARD_TAB);
            screen.setFocused(slider(screen));
        });
        ctx.getInput().pressKey(key);
        ctx.waitTicks(2);
    }

    static void check(ClientGameTestContext ctx, TestServerContext server) {
        click(ctx, "myriad.lab.tab0");
        int start = ctx.computeOnClient(mc -> ClientDataHolder.get().level());
        if (start >= 20) throw new AssertionError("Expected a new training visit");
        target(ctx, InputConstants.KEY_END);
        if (ctx.computeOnClient(mc -> ClientDataHolder.get().level()) != start)
            throw new AssertionError("Draft immediately applied");
        ctx.takeScreenshot("training-level-draft");
        click(ctx, "myriad.lab.raise", 20);
        ctx.waitFor(mc -> mc.gui.screen() instanceof TrainingConsole && ClientDataHolder.get().level() == 20, 120);
        ctx.waitTicks(3);
        server.runOnServer(s -> TrainingActions.apply(s.getPlayerList().getPlayers().getFirst(), "level:19", true));
        ctx.waitFor(mc -> ClientDataHolder.get().level() == 19 && slider(mc.gui.screen()).value() == 19, 100);
        server.runOnServer(s -> {
            if (!PracticeLab.action(s.getPlayerList().getPlayers().getFirst(), "preset,2"))
                throw new AssertionError("Could not apply max-level preset");
        });
        ctx.waitFor(mc -> ClientDataHolder.get().level() == 20 && slider(mc.gui.screen()).value() == 20, 100);
        String skill = FirstGroupSkills.node("tianxing", 2).getId();
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var data = PlayerDataProvider.get(player);
            data.setSkillLevel(skill, 1);
            data.setSkillPoints(19);
            PlayerDataProvider.syncToClient(player);
        });
        ctx.waitFor(mc -> ClientDataHolder.get().skillLevels().getOrDefault(skill, 0) == 1, 100);
        target(ctx, InputConstants.KEY_HOME);
        click(ctx, "myriad.lab.lower", 1);
        review(ctx, "lower-review");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(TrainingConsole.class);
        if (!ctx.computeOnClient(mc -> slider(mc.gui.screen()).value() == 1))
            throw new AssertionError("Cancellation lost the level draft");
        click(ctx, "myriad.lab.reset_skills");
        review(ctx, "reset-review");
        ctx.getInput().pressKey(InputConstants.KEY_RETURN);
        ctx.waitForScreen(TrainingConsole.class);
        click(ctx, "myriad.lab.more");
        ctx.waitForScreen(TrainScreen.class);
        click(ctx, "screen.myriad.train.reset");
        review(ctx, "all-tools-reset");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(TrainScreen.class);
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(TrainingConsole.class);
        if (!server.computeOnServer(s -> {
            var data = PlayerDataProvider.get(s.getPlayerList().getPlayers().getFirst());
            return data.getLevel() == 20 && data.skillLevel(skill) == 1;
        })) throw new AssertionError("Dismissed training review changed server state");

        click(ctx, "myriad.lab.lower", 1);
        review(ctx, "lower-confirm");
        ctx.getInput().pressKey(InputConstants.KEY_TAB);
        ctx.getInput().pressKey(InputConstants.KEY_RETURN);
        ctx.waitFor(mc -> mc.gui.screen() instanceof TrainingConsole && ClientDataHolder.get().level() == 1
                && ClientDataHolder.get().skillPoints() == 1 && ClientDataHolder.get().skillLevels().getOrDefault(skill, 0) == 0, 100);
        ctx.waitTicks(3);
        ctx.takeScreenshot("training-level-synced");

        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            if (!PracticeLab.action(player, "dummy,1200,20,20,0,1,1,0,0,0") || JiarenManager.remaining(player) != 9)
                throw new AssertionError("Expected a single personal training dummy");
        });
        ctx.runOnClient(mc -> mc.gui.setScreen(new TrainingConsole(mc.gui.screen(), true)));
        click(ctx, "screen.myriad.train.clear_owned_dummies");
        review(ctx, "quick-clear");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(TrainingConsole.class);
        click(ctx, "screen.myriad.train.health");
        ctx.waitForScreen(TrainingConsole.class);
        click(ctx, "myriad.lab.tab3");
        click(ctx, "myriad.lab.clear");
        review(ctx, "clear-review");
        if (!server.computeOnServer(s -> JiarenManager.remaining(s.getPlayerList().getPlayers().getFirst()) == 9))
            throw new AssertionError("Unconfirmed clear removed a personal dummy");
        click(ctx, "myriad.lab.clear");
        ctx.waitForScreen(TrainingConsole.class);
        ctx.waitTicks(14);
        if (!server.computeOnServer(s -> JiarenManager.remaining(s.getPlayerList().getPlayers().getFirst()) == 10))
            throw new AssertionError("Confirmed clear did not remove the personal dummy");
        System.out.println("[training] level draft, server-applied raise/drop, cancel, legacy reset, quick and full clear");
    }
}
