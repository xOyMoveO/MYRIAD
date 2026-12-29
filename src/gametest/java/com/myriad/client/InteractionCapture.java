package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.client.gui.polish.PolishButton;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;

/** The synthetic world has returned to the physical lobby. Drive only Fabric input, including Tab. */
@SuppressWarnings("UnstableApiUsage")
final class InteractionCapture {
    private static final String DRAWER = "archive.myriad.showcase";
    private static final String DIRECT = "archive.myriad.viewHero";
    private static final String GUIDE = "lobby.myriad.guide";
    private static final String SEARCH = "archive.myriad.search";
    private static final String SAVE = "archive.myriad.setDefault";
    private static final String RESET = "archive.myriad.reset";
    private static final String ROLE = "myriad.archive.role";
    private static final String OVERVIEW = "archive.myriad.overview";
    private static final String SKILLS = "archive.myriad.skills";

    private final ClientGameTestContext ctx;
    private final TestInput input;
    private final CharacterType original;

    private InteractionCapture(ClientGameTestContext ctx) {
        this.ctx = ctx;
        input = ctx.getInput();
        original = ctx.computeOnClient(mc -> HeroJournal.get().showcase());
    }

    static void capture(ClientGameTestContext ctx) {
        var test = new InteractionCapture(ctx);
        test.input.pressKey(MyriadClient.KEY_LOBBY);
        ctx.waitForScreen(LobbyScreen.class);
        test.input.setCursorPos(1, 1);
        test.drawer(test.original == CharacterType.TIANXING ? CharacterType.CHIXIAO : CharacterType.TIANXING);
        test.click(test.original.nameKey());
        ctx.waitFor(mc -> find(mc.gui.screen(), SEARCH) != null && find(mc.gui.screen(), SAVE) != null, 60);
        test.input.setCursorPos(1, 1);
        test.backToLobby(test.original.nameKey());
        test.direct();
        test.gallery();
        test.input.pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitFor(mc -> mc.gui.screen() == null, 60);
        System.out.println("[MYRIAD-INTERACTION] PASS drawer preview, direct back, gallery search, tabs and focus");
    }

    private void drawer(CharacterType candidate) {
        tabTo(DRAWER);
        shot("drawer-focus");
        input.pressKey(InputConstants.KEY_RETURN);
        expectFocus(SEARCH);
        input.typeChars("zzzz");
        ctx.waitFor(mc -> "zzzz".equals(search(mc.gui.screen()))
                && find(mc.gui.screen(), original.nameKey()) == null && !widget(mc.gui.screen(), SAVE).active, 60);
        expectFocus(SEARCH);
        shot("drawer-empty");

        click(RESET);
        expectFocus(RESET);
        searchFor(candidate);
        click(candidate.nameKey());
        expectFocus(candidate.nameKey());
        expectSelected(candidate.nameKey());
        if (!ctx.computeOnClient(mc -> widget(mc.gui.screen(), SAVE).active))
            throw new AssertionError("A new matching preview should enable Set default");
        shot("drawer-preview");
        backToLobby(DRAWER);
    }

    private void direct() {
        hover(DIRECT);
        shot("direct-hover");
        input.pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        if (!ctx.computeOnClient(mc -> mc.gui.screen() instanceof LobbyScreen))
            throw new AssertionError("Secondary click activated the profile");
        input.pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitForScreen(HeroArchiveScreen.class);
        ctx.runOnClient(mc -> widget(mc.gui.screen(), SKILLS));
        input.setCursorPos(1, 1);
        backToLobby(DIRECT);
        shot("direct-return");
    }

    private void gallery() {
        click(GUIDE);
        ctx.waitForScreen(HeroArchiveScreen.class);
        tabTo(ROLE);
        input.pressKey(InputConstants.KEY_RETURN);
        ctx.waitFor(mc -> Dropdown.active(mc.gui.screen()), 40);
        input.pressKey(InputConstants.KEY_DOWN);
        shot("gallery-filter");
        input.pressKey(InputConstants.KEY_ESCAPE);
        if (ctx.computeOnClient(mc -> Dropdown.active(mc.gui.screen())))
            throw new AssertionError("Esc left the gallery filter open");
        expectFocus(ROLE);

        var hero = CharacterType.TIANXING;
        searchFor(hero);
        tabTo(hero.nameKey());
        input.pressKey(InputConstants.KEY_RETURN);
        tabTo(OVERVIEW);
        input.pressKey(InputConstants.KEY_RIGHT);
        expectFocus(SKILLS);
        expectSelected(OVERVIEW);
        shot("gallery-tab-focus");
        input.pressKey(InputConstants.KEY_RETURN);
        expectFocus(SKILLS);
        expectSelected(SKILLS);
        shot("gallery-skills");

        input.pressKey(InputConstants.KEY_ESCAPE);
        expectFocus(hero.nameKey());
        if (!ctx.computeOnClient(mc -> hero.getId().equals(search(mc.gui.screen()))))
            throw new AssertionError("Returning to the gallery cleared the search");
        shot("gallery-return");
        backToLobby(GUIDE);
    }

    private void backToLobby(String opener) {
        input.pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitFor(mc -> mc.gui.screen() instanceof LobbyScreen, 60);
        expectFocus(opener);
        ctx.runOnClient(mc -> {
            var snapshot = LobbyClient.snapshot();
            if (snapshot == null || snapshot.participant() || snapshot.training() || snapshot.position() > 0
                    || HeroJournal.get().showcase() != original)
                throw new AssertionError("Browsing changed lobby participation or showcase via " + opener);
        });
    }

    private static AbstractWidget find(Screen screen, String key) {
        if (screen != null) for (var child : screen.children()) {
            if (child instanceof AbstractWidget w && w.visible
                    && w.getMessage().getContents() instanceof TranslatableContents text && key.equals(text.getKey()))
                return w;
        }
        return null;
    }

    private static AbstractWidget widget(Screen screen, String key) {
        var w = find(screen, key);
        if (w == null) throw new AssertionError("Missing visible control " + key + " on " + screen);
        return w;
    }

    private static String search(Screen screen) {
        return ((EditBox) widget(screen, SEARCH)).getValue();
    }

    private void searchFor(CharacterType hero) {
        click(SEARCH);
        input.typeChars(hero.getId());
        // The field updates synchronously. Its old unfiltered card may still exist until the next tick.
        ctx.waitTick();
        ctx.waitFor(mc -> hero.getId().equals(search(mc.gui.screen()))
                && find(mc.gui.screen(), hero.nameKey()) != null, 60);
        expectFocus(SEARCH);
    }

    private static boolean focused(Screen screen, String key) {
        var w = widget(screen, key);
        return w.active && w.isFocused() && screen.getFocused() == w;
    }

    private void tabTo(String key) {
        int remaining = ctx.computeOnClient(mc -> mc.gui.screen().children().size()) + 1;
        while (remaining-- > 0 && !ctx.computeOnClient(mc -> focused(mc.gui.screen(), key)))
            input.pressKey(InputConstants.KEY_TAB);
        expectFocus(key);
    }

    private void expectFocus(String key) {
        ctx.runOnClient(mc -> {
            var screen = mc.gui.screen();
            if (!focused(screen, key))
                throw new AssertionError("Expected active focus on " + key + ", found " + screen.getFocused());
        });
    }

    private void expectSelected(String key) {
        ctx.runOnClient(mc -> {
            if (!(widget(mc.gui.screen(), key) instanceof PolishButton b && b.isSelected()))
                throw new AssertionError("Expected selection on " + key);
        });
    }

    private void hover(String key) {
        var point = ctx.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            var w = widget(screen, key);
            double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
            if (!w.active || screen.getChildAt(x, y).orElse(null) != w)
                throw new AssertionError("Disabled or obstructed control " + key);
            return new double[] {x * mc.getWindow().getScreenWidth() / screen.width,
                    y * mc.getWindow().getScreenHeight() / screen.height};
        });
        input.setCursorPos(point[0], point[1]);
        ctx.waitFor(mc -> widget(mc.gui.screen(), key).isHovered(), 40);
    }

    private void click(String key) {
        hover(key);
        input.pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private void shot(String state) {
        ctx.waitTicks(3);
        var name = ctx.computeOnClient(mc -> "interaction-" + mc.getLanguageManager().getSelected() + "-"
                + mc.gui.screen().width + "x" + mc.gui.screen().height + "-" + state);
        System.out.println("[MYRIAD-INTERACTION] " + ctx.takeScreenshot(name));
    }
}
