package com.myriad.client.gui.lobby;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.game.match.ArenaFixtureChecks;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;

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

    private void shot(String scene) {
        ctx.getInput().setCursorPos(1,1);
        ctx.waitTicks(4);
        System.out.println("[ai-editor] "+scene+" "+ctx.takeScreenshot("ai-editor-"+scene));
    }
    public static void capture(ClientGameTestContext ctx,TestServerContext server) {
        new AiEditorCapture(ctx).run(server);
    }

    private static EditBox nameField(Screen screen) {
        return screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private void players(TestServerContext server) {
        var fixture=server.computeOnServer(ArenaFixtureChecks.Suite::new);
        try {
            server.runOnServer(s->{
                var host=s.getPlayerList().getPlayers().getFirst();
                fixture.player(51);
                fixture.player(52);
                host.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(fixture.players));
            });
            click("room.myriad.invite");
            ctx.waitFor(mc->find(mc.gui.screen(),"room.myriad.players")!=null,100);
            click("room.myriad.players");
            ctx.waitFor(mc->Dropdown.active(mc.gui.screen()),40);
            shot("invite-list");
            ctx.getInput().pressKey(InputConstants.KEY_RETURN);
            ctx.waitFor(mc->"ArenaFixture51".equals(nameField(mc.gui.screen()).getValue()),40);
            click("room.myriad.sendInvite");
            ctx.waitFor(mc->find(mc.gui.screen(),"room.myriad.invite")!=null,100);
            server.runOnServer(s->{
                if (MatchRooms.view(fixture.players.getFirst()).prompts().size()!=1 ||
                        !MatchRooms.view(fixture.players.getLast()).prompts().isEmpty()) throw new AssertionError("Single invite");
            });
            click("room.myriad.invite");
            ctx.runOnClient(mc->nameField(mc.gui.screen()).setValue("51"));
            shot("invite-filter");
            click("room.myriad.inviteAll");
            ctx.waitFor(mc->find(mc.gui.screen(),"room.myriad.invite")!=null,100);
            server.runOnServer(s->{
                if (fixture.players.stream().anyMatch(p->MatchRooms.view(p).prompts().size()!=1))
                    throw new AssertionError("Broadcast restricted by search or duplicated an invite");
            });
            click("room.myriad.settings");
            click("room.myriad.manage");
            ctx.runOnClient(mc->{
                var screen=mc.gui.screen();
                var name=nameField(screen);
                screen.setFocused(name);
                name.setValue("tUrE52");
            });
            ctx.getInput().pressKey(InputConstants.KEY_DOWN);
            ctx.waitFor(mc->Dropdown.active(mc.gui.screen()),40);
            shot("admin-search");
            ctx.getInput().pressKey(InputConstants.KEY_RETURN);
            ctx.waitFor(mc->"ArenaFixture52".equals(nameField(mc.gui.screen()).getValue()),40);
            click("room.myriad.allow");
            click("room.myriad.cancel");
            if (!ctx.computeOnClient(mc->"ArenaFixture52".equals(nameField(mc.gui.screen()).getValue())))
                throw new AssertionError("Cancelled admin action lost selection");
            shot("admin-selection");
            click("room.myriad.cancel");
            click("room.myriad.cancel");
        } finally {
            server.runOnServer(s->fixture.removePlayers());
        }
    }

    private void run(TestServerContext server) {
        ctx.waitFor(mc -> RoomClient.snapshot()!=null && find(mc.gui.screen(),"room.myriad.create")!=null,100);
        shot("entry");
        click("room.myriad.create");
        // A fresh profile may have no skill keys. Continue through the same guide as a player.
        if (ctx.computeOnClient(mc -> mc.gui.screen() instanceof com.myriad.client.gui.SkillKeyScreen))
            click("myriad.skill_keys.later");
        ctx.waitForScreen(RoomScreen.class);
        if (ctx.computeOnClient(mc->find(mc.gui.screen(),"room.myriad.participate")!=null)) click("room.myriad.participate");
        ctx.waitFor(mc -> RoomClient.member(),100);
        players(server);
        click("room.myriad.fill");
        click("lobby.myriad.ai.diff.hard");
        ctx.waitFor(mc -> RoomClient.snapshot().full(),100);
        shot("roster");
        click("room.myriad.auto");
        click("room.myriad.edit");
        ctx.waitForScreen(RoomEditor.class);
        shot("edit");
        click("room.myriad.auto");
        click("character.myriad.chixiao");
        click("room.myriad.cancel");
        ctx.waitForScreen(RoomScreen.class);
        ctx.runOnClient(mc->{
            if (RoomClient.snapshot().seats().stream().anyMatch(s->s.bot()!=null && !s.bot().hero().isEmpty()))
                throw new AssertionError("Cancel changed an AI");
        });
        shot("cancel");
    }
}
