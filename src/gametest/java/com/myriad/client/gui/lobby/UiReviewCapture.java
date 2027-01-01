package com.myriad.client.gui.lobby;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.gui.HudEditorScreen;
import com.myriad.client.gui.JiarenSettingsScreen;
import com.myriad.client.gui.MapOptionsScreen;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.polish.ActionReview;
import com.myriad.game.arena.JiarenManager;
import com.myriad.network.NetworkSetup.MapFacilityEntry;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Synthetic training world only. No facility, HUD slot or personal plan is written. */
public final class UiReviewCapture {
    private UiReviewCapture() {}

    private static void press(Screen screen, String key) {
        var label = Component.translatable(key).getString();
        var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.visible && b.active && b.getMessage().getString().equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing " + key + " on " + screen));
        button.onPress(new KeyEvent(InputConstants.KEY_RETURN, 0, 0));
    }

    private static List<EditBox> fields(Screen screen) {
        return screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
    }

    private static void shot(ClientGameTestContext ctx, String id) {
        ctx.waitTicks(6);
        System.out.println("[ui-review] " + ctx.takeScreenshot("review-" + id));
    }

    public static void run(ClientGameTestContext ctx, TestServerContext server) {
        int dummy = server.computeOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            return JiarenManager.practice(p, p.position().add(2,0,0),1200,20,20,false,false).getId();
        });
        ctx.runOnClient(mc -> press(mc.gui.screen(), "myriad.lab.tab3"));
        shot(ctx,"training");
        ctx.runOnClient(mc -> press(mc.gui.screen(), "myriad.lab.clear"));
        shot(ctx,"dummy-count");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(TrainingConsole.class);
        ctx.runOnClient(mc -> {
            mc.gui.setScreen(new JiarenSettingsScreen(dummy,20,20));
            var fields = fields(mc.gui.screen());
            fields.getFirst().setValue("150");
            fields.getLast().setValue("");
            press(mc.gui.screen(),"gui.myriad.save");
            if (!fields.getFirst().getValue().equals("150") || mc.gui.screen().getFocused() != fields.getLast())
                throw new AssertionError("Invalid magic defense lost the physical input or focus");
        });
        shot(ctx,"dummy-invalid");
        ctx.runOnClient(mc -> {
            fields(mc.gui.screen()).getLast().setValue("80");
            press(mc.gui.screen(),"gui.myriad.save");
        });
        ctx.waitFor(mc -> mc.gui.screen() == null,100);
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            var target = (net.minecraft.world.entity.LivingEntity)p.level().getEntity(dummy);
            if (target == null || JiarenManager.physicalDefense(target) != 150 || JiarenManager.magicDefense(target) != 80)
                throw new AssertionError("Server defense mismatch");
        });
        ctx.getInput().holdKey(MyriadClient.KEY_SUPPLY_POTION);
        try {
            ctx.waitFor(mc -> TacticalSupplyWheel.isOpen(),60);
            shot(ctx,"wheel");
        } finally { ctx.getInput().releaseKey(MyriadClient.KEY_SUPPLY_POTION); }
        ctx.runOnClient(mc -> mc.gui.setScreen(new CharacterSelectScreen(null,false)));
        shot(ctx,"skills");
        ctx.runOnClient(mc -> {
            MapFacilityEditorScreen.receive(List.of(new MapFacilityEntry("brush","grove","",true,1,2,3,true,5,6,7)));
            press(mc.gui.screen(),"screen.myriad.map_editor.tab.brushes");
            fields(mc.gui.screen()).getFirst().setValue("bad id");
        });
        shot(ctx,"bad-id");
        ctx.runOnClient(mc -> press(mc.gui.screen(),"screen.myriad.map_editor.delete"));
        ctx.waitForScreen(ActionReview.class);
        shot(ctx,"facility-cancel");
        ctx.getInput().pressKey(InputConstants.KEY_RETURN);
        ctx.waitForScreen(MapFacilityEditorScreen.class);
        ctx.runOnClient(mc -> {
            if (!fields(mc.gui.screen()).getFirst().getValue().equals("bad id")) throw new AssertionError("Facility draft lost");
            mc.gui.setScreen(new PartyScreen(null));
        });
        shot(ctx,"party");
        ctx.runOnClient(mc -> mc.gui.setScreen(new StudyScreen(null,true)));
        shot(ctx,"sample");
        ctx.runOnClient(mc -> {
            mc.gui.setScreen(new MapOptionsScreen(null));
            press(mc.gui.screen(),"myriad.map_options.page1");
        });
        shot(ctx,"palette");
        ctx.runOnClient(mc -> {
            mc.gui.setScreen(new HudEditorScreen(null));
            press(mc.gui.screen(),"myriad.options.layouts.profiles");
        });
        shot(ctx,"profiles");
        ctx.runOnClient(mc -> {
            var editor = new PlanEditor(new HeroArchiveScreen(null),"tianxing",0,HeroPlans.official("tianxing",0));
            mc.gui.setScreen(editor);
            fields(editor).getFirst().setValue("Review");
            press(editor,"myriad.plan.advanced_on");
            press(editor,"myriad.plan.steps1");
            press(editor,"myriad.ui.clear_buy");
        });
        shot(ctx,"clear");
        ctx.runOnClient(mc -> press(mc.gui.screen(),"myriad.ui.undo_clear"));
        shot(ctx,"undo");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(2);
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(ActionReview.class);
        shot(ctx,"discard");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(PlanEditor.class);
        ctx.runOnClient(mc -> {
            mc.gui.setScreen(new CharacterSelectScreen(null, false));
            var restored = new PlanEditor(new HeroArchiveScreen(null),"tianxing",0,HeroPlans.official("tianxing",0));
            mc.gui.setScreen(restored);
            if (!fields(restored).getFirst().getValue().equals("Review")) throw new AssertionError("Draft not restored");
        });
        shot(ctx,"restored");
        ctx.getInput().resizeWindow(1280,960);
        ctx.runOnClient(mc -> {
            mc.options.guiScale().set(4);
            mc.resizeGui();
            mc.gui.setScreen(new TutorialScreen(null,false));
        });
        shot(ctx,"tutorial");
        ctx.runOnClient(mc -> mc.gui.setScreen(null));
    }
}
