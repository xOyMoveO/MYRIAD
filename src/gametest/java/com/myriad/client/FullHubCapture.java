package com.myriad.client;

import com.myriad.client.gui.choice.*;
import com.myriad.game.training.TrainingActions;
import com.myriad.player.PlayerDataProvider;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.input.MouseButtonEvent;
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
        press(ctx,false,0);press(ctx,false,1);
        ctx.waitForScreen(HubOrder.class);
        ctx.waitTicks(4);ctx.takeScreenshot("hub-exclusive");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(FirstGroupScreen.class);
        if(!server.computeOnServer(s->PlayerDataProvider.get(s.getPlayerList().getPlayers().getFirst()).getSkillLevels().isEmpty()))
            throw new AssertionError("Cancelled branch submitted");
        show(ctx,1);
        int gold=ctx.computeOnClient(mc->ClientDataHolder.get().gold());
        press(ctx,true,0);
        ctx.waitForScreen(HubOrder.class);
        ctx.waitTicks(4);
        if(ctx.computeOnClient(mc->ClientDataHolder.get().gold())!=gold)throw new AssertionError("Preview charged gold");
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
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(FirstGroupScreen.class);
        show(ctx,2);
        press(ctx,false,2);
        ctx.waitTicks(4);ctx.takeScreenshot("hub-ledger");
        locales(ctx);
        ctx.runOnClient(mc->LobbyClient.send("return",""));
        ctx.waitFor(mc->!LobbyClient.snapshot().training(),120);
        System.out.println("[hub] cancelled branch, uncharged preview, two acknowledged purchases. Debit "+expected);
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
