package com.myriad.client.gui.lobby;

import com.mojang.blaze3d.platform.InputConstants;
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

    private void shot(String scene) {
        ctx.getInput().setCursorPos(1,1);
        ctx.waitTicks(4);
        System.out.println("[ai-editor] "+scene+" "+ctx.takeScreenshot("ai-editor-"+scene));
    }
    public static void capture(ClientGameTestContext ctx) {
        new AiEditorCapture(ctx).run();
    }

    private void run() {
        ctx.waitFor(mc -> RoomClient.snapshot()!=null && find(mc.gui.screen(),"room.myriad.create")!=null,100);
        shot("entry");
        click("room.myriad.create");
        // A fresh profile may have no skill keys. Continue through the same guide as a player.
        if (ctx.computeOnClient(mc -> mc.gui.screen() instanceof com.myriad.client.gui.SkillKeyScreen))
            click("myriad.skill_keys.later");
        ctx.waitForScreen(RoomScreen.class);
        if (ctx.computeOnClient(mc->find(mc.gui.screen(),"room.myriad.participate")!=null)) click("room.myriad.participate");
        ctx.waitFor(mc -> RoomClient.member(),100);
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
