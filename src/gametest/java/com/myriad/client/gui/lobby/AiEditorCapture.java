package com.myriad.client.gui.lobby;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.lobby.AiLobbyConfig;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Starts from H in an isolated, unpublished integrated world, with real mouse and keyboard input. */
@SuppressWarnings("UnstableApiUsage")
public final class AiEditorCapture {
    private final ClientGameTestContext ctx;

    private AiEditorCapture(ClientGameTestContext ctx) { this.ctx = ctx; }

    private static Button find(Screen screen, String key) {
        if (screen != null) for (var child : screen.children()) {
            if (child instanceof Button b && b.visible && b.getMessage().getContents() instanceof TranslatableContents c
                    && key.equals(c.getKey())) return b;
        }
        return null;
    }

    private void click(String key) {
        var point = ctx.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            var b = find(screen, key);
            if (b == null || !b.active) throw new AssertionError("Missing or disabled " + key);
            double x = b.getX()+b.getWidth()/2d, y = b.getY()+b.getHeight()/2d;
            if (screen.getChildAt(x,y).orElse(null) != b) throw new AssertionError("Obstructed " + key);
            return new double[]{x*mc.getWindow().getScreenWidth()/screen.width,y*mc.getWindow().getScreenHeight()/screen.height};
        });
        ctx.getInput().setCursorPos(point[0],point[1]);
        ctx.waitTick();
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
    }

    private void choose(String key, int direction) {
        click(key);
        ctx.waitFor(mc -> Dropdown.active(mc.gui.screen()),40);
        ctx.getInput().pressKey(direction);
        ctx.getInput().pressKey(InputConstants.KEY_RETURN);
        ctx.waitFor(mc -> !Dropdown.active(mc.gui.screen()),40);
    }

    private void shot(String scene) {
        ctx.getInput().setCursorPos(1,1);
        ctx.waitTicks(4);
        System.out.println("[ai-editor] " + scene + " " + ctx.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            var view = LobbyClient.aiSnapshot();
            return "screen=" + (screen == null ? "world" : screen.getClass().getSimpleName())
                    + " solo=" + view.soloMode() + " invite=" + view.inviteActive() + " drafting=" + LobbyClient.drafting()
                    + " available=" + view.aiAvailable() + " feedback=" + view.lastFeedback();
        }) + " " + ctx.takeScreenshot("ai-editor-" + scene));
    }

    public static void capture(ClientGameTestContext ctx) {
        new AiEditorCapture(ctx).run();
    }

    private void run() {
        ctx.waitFor(mc -> LobbyClient.aiSnapshot() != null && LobbyClient.aiSnapshot().soloMode()
                && find(mc.gui.screen(),"lobby.myriad.ai_solo") != null,100);
        shot("entry");
        click("lobby.myriad.ai_solo");
        ctx.waitForScreen(AiLobbyScreen.class);
        var parent = ctx.computeOnClient(mc -> (AiLobbyScreen)mc.gui.screen());
        var initial = ctx.computeOnClient(mc -> LobbyClient.aiSnapshot().configJson());
        click("lobby.myriad.ai.custom");
        choose("lobby.myriad.ai.difficulty_btn", InputConstants.KEY_END);
        shot("roster");
        click("lobby.myriad.ai.bot");
        choose("lobby.myriad.ai.auto_role", InputConstants.KEY_DOWN);
        choose("lobby.myriad.ai.difficulty_btn", InputConstants.KEY_HOME);
        shot("edit");
        click("gui.done");
        shot("done");
        var first = AiLobbyConfig.defaults().setGlobalDifficulty(AiDifficulty.HARD)
                .setSlotPinnedRole(1, "chixiao").setSlotDifficulty(1, AiDifficulty.EASY);
        check(parent, first, initial);
        click("lobby.myriad.ai.bot");
        choose("lobby.myriad.ai.auto_role", InputConstants.KEY_DOWN);
        choose("lobby.myriad.ai.assist_dmg", InputConstants.KEY_DOWN);
        click("gui.cancel");
        check(parent, first, initial);
        shot("cancel");
        click("character.myriad.chixiao");
        click("lobby.myriad.ai.restore");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(3);
        check(parent, first, initial);
        click("lobby.myriad.ai.bot");
        choose("lobby.myriad.ai.auto_role", InputConstants.KEY_DOWN);
        ctx.runOnClient(mc -> {
            LobbyClient.sendAiAction("refresh",0,"","");
            mc.resizeGui();
        });
        ctx.waitTicks(6);
        click("gui.done");
        check(parent, first.copy().setSlotPinnedRole(2, "fenjue"), initial);
        shot("second");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(LobbyScreen.class);
        // MatchResultsScreen can also open this page without a parent.
        ctx.runOnClient(mc -> mc.setScreenAndShow(new AiLobbyScreen(null)));
        ctx.waitForScreen(AiLobbyScreen.class);
        click("lobby.myriad.ai.custom");
        click("lobby.myriad.ai.bot");
        choose("lobby.myriad.ai.auto_role", InputConstants.KEY_DOWN);
        click("gui.done");
        shot("parentless-done");
        if (!ctx.computeOnClient(mc -> find(mc.gui.screen(),"lobby.myriad.ai.solo_start")!=null))
            throw new AssertionError("Parentless AI page lost its roster");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitFor(mc -> mc.gui.screen() == null, 40);
        System.out.println("[ai-editor] PASS Done, Cancel, Esc, second AI, refresh, parentless and no submission");
    }

    private void check(AiLobbyScreen parent, AiLobbyConfig expected, String initial) {
        ctx.runOnClient(mc -> {
            var view = LobbyClient.aiSnapshot();
            if (mc.gui.screen() != parent || find(parent,"lobby.myriad.ai.solo_start") == null
                    || !(find(parent,"lobby.myriad.ai.custom") instanceof PolishButton tab) || !tab.isSelected())
                throw new AssertionError("Done left the custom AI lineup instead of returning to start");
            var plan = parent.plan("check");
            if (!expected.equals(plan.validated(true)) || !"manual".equals(plan.split()))
                throw new AssertionError("Unexpected lineup " + plan.config());
            if (!view.soloMode() || view.inviteActive() || LobbyClient.drafting()
                    || !initial.equals(view.configJson())) throw new AssertionError("Premature AI submission");
        });
    }
}
