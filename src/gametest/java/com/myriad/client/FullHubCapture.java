package com.myriad.client;

import com.myriad.client.gui.choice.*;
import com.myriad.game.training.TrainingActions;
import com.myriad.player.PlayerDataProvider;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.MouseButtonInfo;

final class FullHubCapture {
    private static void press(ClientGameTestContext ctx,boolean shift,int action){
        ctx.runOnClient(mc->{
            var screen=mc.gui.screen();
            var layout=NexusLayout.create(screen.width,screen.height,false,false);
            var list=layout.list();
            int x=list.x()+22,y=list.y()+55;
            if(action==1){x=layout.details().right()-80;y=layout.details().bottom()-23;}
            if(action==2){x=layout.w()-238;y=13;}
            if(!screen.mouseClicked(new MouseButtonEvent(layout.x()+x*layout.scale(),layout.y()+y*layout.scale(),
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,shift?InputConstants.MOD_SHIFT:0)),false))
                throw new AssertionError("Missing full hub target "+action);
        });
    }
    private static void show(ClientGameTestContext ctx,int tab){
        ctx.runOnClient(mc->mc.gui.setScreen(new FirstGroupScreen(tab)));
        ctx.waitTicks(6);
        ctx.takeScreenshot("hub-tab-"+tab);
    }
    static void check(ClientGameTestContext ctx,TestServerContext server){
        server.runOnServer(s->TrainingActions.apply(s.getPlayerList().getPlayers().getFirst(),"gold",true));
        ctx.waitFor(mc->ClientDataHolder.get().gold()>=10000,100);
        show(ctx,0);
        press(ctx,false,0);
        ctx.waitTicks(2);
        press(ctx,false,1);
        ctx.waitForScreen(HubOrder.class);
        ctx.waitTicks(4);ctx.takeScreenshot("hub-exclusive");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(FirstGroupScreen.class);
        if(!server.computeOnServer(s->PlayerDataProvider.get(s.getPlayerList().getPlayers().getFirst()).getSkillLevels().isEmpty()))
            throw new AssertionError("Cancelled branch submitted");
        show(ctx,1);
        int gold=ctx.computeOnClient(mc->ClientDataHolder.get().gold());
        ctx.runOnClient(mc -> {
            var hub = mc.gui.screen();
            var layout = NexusLayout.create(hub.width,hub.height,false,false);
            // Change the preview, then activate the previously painted confirmation before the next frame.
            arrow(hub, InputConstants.KEY_RIGHT);
            hub.mouseClicked(new MouseButtonEvent(layout.x() + (layout.details().right()-80) * layout.scale(),
                    layout.y() + (layout.details().bottom()-23) * layout.scale(),
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,0)),false);
            if (FirstGroupScreen.progressGate().pending()) throw new AssertionError("Unpainted selection purchased");
            arrow(hub, InputConstants.KEY_LEFT);
        });
        ctx.waitTicks(2);
        press(ctx,true,0);
        ctx.waitForScreen(HubOrder.class);
        ctx.waitTicks(4);
        if(ctx.computeOnClient(mc->ClientDataHolder.get().gold())!=gold)throw new AssertionError("Preview charged gold");
        server.runOnServer(s -> TrainingActions.apply(s.getPlayerList().getPlayers().getFirst(),"nogold",true));
        ctx.waitFor(mc -> ClientDataHolder.get().noGoldCost(), 100);
        ctx.waitFor(mc -> available(mc.gui.screen(),"myriad.order.review"), 50);
        ctx.takeScreenshot("hub-quote-changed");
        server.runOnServer(s -> TrainingActions.apply(s.getPlayerList().getPlayers().getFirst(),"nogold",false));
        ctx.waitFor(mc -> !ClientDataHolder.get().noGoldCost(), 100);
        ctx.runOnClient(mc -> {
            if (available(mc.gui.screen(),"myriad.order.confirm")) throw new AssertionError("Stale quote armed");
            InterfaceCapture.press(mc.gui.screen(),"myriad.order.review");
            var fresh = mc.gui.screen();
            for (var child : fresh.children()) {
                if (child instanceof Button b && b.getMessage().getString().equals(Component.translatable("myriad.order.confirm").getString()))
                    fresh.mouseClicked(new MouseButtonEvent(b.getX()+5, b.getY()+5,
                            new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), true);
            }
            if (FirstGroupScreen.progressGate().pending() || ClientDataHolder.get().gold() != gold
                    || !available(mc.gui.screen(),"myriad.order.confirm")) throw new AssertionError("Review must be a fresh preview");
        });
        ctx.runOnClient(mc->{
            var screen=mc.gui.screen();
            for(var child:screen.children())if(child instanceof com.myriad.client.gui.polish.PolishSlider slider)
                slider.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RIGHT,0,0));
        });
        ctx.waitTicks(3);ctx.takeScreenshot("hub-quote");
        ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.order.confirm"));
        ctx.waitFor(mc->ClientDataHolder.syncedCounter("g1_attribute_strength")==2,160);
        ctx.waitTicks(4);ctx.takeScreenshot("hub-paid");
        int expected=(int)(com.myriad.character.FirstGroupGrowth.price("strength",0)+com.myriad.character.FirstGroupGrowth.price("strength",1));
        if(gold-ctx.computeOnClient(mc->ClientDataHolder.get().gold())!=expected)throw new AssertionError("Wrong batch debit");
        ctx.runOnClient(mc -> {
            if (available(mc.gui.screen(),"myriad.order.confirm") || !available(mc.gui.screen(),"myriad.order.ledger"))
                throw new AssertionError("Paid order still exposes submission or has no log");
        });
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(FirstGroupScreen.class);
        ctx.waitTicks(4);
        checkReturnAndSingle(ctx, gold - expected);
        show(ctx,2);
        press(ctx,false,2);
        ctx.waitTicks(4);ctx.takeScreenshot("hub-ledger");
        locales(ctx);
        ctx.runOnClient(mc->LobbyClient.send("return",""));
        ctx.waitFor(mc->!LobbyClient.snapshot().training(),120);
        System.out.println("[hub] cancelled branch, uncharged preview, two acknowledged purchases. Debit "+expected);
    }
    private static boolean available(Screen screen, String key) {
        var expected = Component.translatable(key).getString();
        return screen != null && screen.children().stream().anyMatch(child -> child instanceof Button button &&
                button.active && button.getMessage().getString().equals(expected));
    }

    private static void arrow(Screen screen, int code) {
        var key = new KeyEvent(code, 0, 0);
        if (!screen.keyPressed(key)) throw new AssertionError("Full hub key not handled " + code);
        screen.keyReleased(key);
    }

    private static void checkReturnAndSingle(ClientGameTestContext ctx, int balance) {
        press(ctx,true,0);
        ctx.waitForScreen(HubOrder.class);
        ctx.runOnClient(mc -> {
            var order = mc.gui.screen();
            for (var child : order.children()) if (child instanceof com.myriad.client.gui.polish.PolishSlider slider) {
                slider.keyPressed(new KeyEvent(InputConstants.KEY_RIGHT,0,0));
                if (slider.value() != 2) throw new AssertionError("Expected a two-point quote");
            }
            InterfaceCapture.press(order,"myriad.order.confirm");
            if (!FirstGroupScreen.progressGate().pending() || available(order,"myriad.order.confirm"))
                throw new AssertionError("Pending order not locked");
            InterfaceCapture.press(order,"gui.back");
            if (!(mc.gui.screen() instanceof FirstGroupScreen) || !FirstGroupScreen.progressGate().pending())
                throw new AssertionError("Back abandoned an in-flight receipt");
        });
        ctx.waitFor(mc -> ClientDataHolder.syncedCounter("g1_attribute_strength") == 3 &&
                !FirstGroupScreen.progressGate().pending(), 160);
        ctx.waitTicks(6);
        int third = Math.toIntExact(com.myriad.character.FirstGroupGrowth.price("strength", 2));
        if (balance - ctx.computeOnClient(mc -> ClientDataHolder.get().gold()) != third)
            throw new AssertionError("Returning from a batch must stop its unsent items");
        ctx.takeScreenshot("hub-return-after-send");
        ctx.runOnClient(mc -> arrow(mc.gui.screen(), InputConstants.KEY_RIGHT));
        ctx.waitTicks(3);
        if (ctx.computeOnClient(mc -> ClientDataHolder.syncedCounter("g1_attribute_wisdom")) != 0)
            throw new AssertionError("Arrow preview changed the purchase");
        press(ctx,false,1);
        ctx.waitFor(mc -> ClientDataHolder.syncedCounter("g1_attribute_wisdom") == 1 &&
                !FirstGroupScreen.progressGate().pending(), 160);
        ctx.waitTicks(3);
        int single = Math.toIntExact(com.myriad.character.FirstGroupGrowth.price("wisdom", 0));
        if (balance - ctx.computeOnClient(mc -> ClientDataHolder.get().gold()) != third + single)
            throw new AssertionError("Direct purchase charged the wrong item");
        ctx.takeScreenshot("hub-single-receipt");
    }

    static void locales(ClientGameTestContext ctx){
        ctx.getInput().resizeWindow(1280,960);
        var reload=ctx.computeOnClient(mc->{
            mc.options.guiScale().set(4);mc.resizeGui();
            mc.getLanguageManager().setSelected("en_us");
            return mc.reloadResourcePacks();
        });
        ctx.waitFor(mc->reload.isDone()&&mc.gui.overlay()==null,400);
        reload.join();
        ctx.waitTicks(8);
        ctx.takeScreenshot("hub-english-4x3-scale4");
        ctx.runOnClient(mc->mc.gui.setScreen(new FirstGroupScreen(1)));
        ctx.waitTicks(6);
        ctx.takeScreenshot("hub-attributes-english-4x3-scale4");
        press(ctx,true,0);
        ctx.waitForScreen(HubOrder.class);
        ctx.waitTicks(4);
        ctx.takeScreenshot("hub-quote-english-4x3-scale4");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(FirstGroupScreen.class);
        ctx.runOnClient(mc->mc.gui.setScreen(new com.myriad.client.gui.lobby.TrainingConsole(null,false)));
        ctx.waitTicks(6);
        ctx.takeScreenshot("training-english-4x3-scale4");
        ctx.runOnClient(mc->mc.gui.setScreen(new com.myriad.client.gui.lobby.HeroArchiveScreen(null)));
        ctx.waitTicks(6);
        ctx.takeScreenshot("archive-english-4x3-scale4");
        ctx.getInput().resizeWindow(2560,720);
        ctx.runOnClient(mc->{mc.options.guiScale().set(2);mc.resizeGui();});
        ctx.waitTicks(6);
        ctx.takeScreenshot("archive-english-32x9-scale2");
        ctx.runOnClient(mc->mc.gui.setScreen(new com.myriad.client.gui.lobby.LobbyScreen()));
        ctx.waitTicks(8);
        ctx.takeScreenshot("lobby-english-32x9-scale2");
    }
}
