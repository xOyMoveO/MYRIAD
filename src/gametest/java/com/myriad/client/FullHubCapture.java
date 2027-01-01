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
    static void buildMatch(ClientGameTestContext ctx) {
        try (var world = ctx.worldBuilder().setUseConsistentSettings(true).create()) {
            if (System.getenv("MYRIAD_BUILD_LANG") != null) {
                var reload = ctx.computeOnClient(mc -> {
                    mc.getLanguageManager().setSelected(System.getenv("MYRIAD_BUILD_LANG"));
                    return mc.reloadResourcePacks();
                });
                ctx.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 200);
                reload.join();
            }
            var server = world.getServer();
            var host = ctx.computeOnClient(mc -> mc.player.getUUID());
            server.runOnServer(s -> AiSkinCapture.startBuildMatch(s, host));
            ctx.waitFor(mc -> com.myriad.client.state.MatchScene.stage()
                    == com.myriad.network.payload.MatchScenePayload.Stage.OPENING
                    && com.myriad.client.gui.lobby.VersusCard.sixLocked()
                    && com.myriad.client.state.MatchScene.remainingTicks() <= 60, 800);
            ctx.takeScreenshot("build-six-locked");
            ctx.waitFor(mc -> mc.gui.screen() instanceof FirstGroupScreen screen && screen.isQuick()
                    && UiFeedback.shopAccess().attributes() && UiFeedback.shopAccess().supplies(), 800);
            ctx.waitTicks(8);
            ctx.takeScreenshot("build-preparation");
            int gold = ctx.computeOnClient(mc -> ClientDataHolder.get().gold());
            var quick = clickBuild(ctx, true);
            ctx.waitFor(mc -> ClientDataHolder.get().skillPoints() == 0 && ClientDataHolder.get().gold() == gold - 360
                    && !FirstGroupScreen.progressGate().pending(), 72);
            ctx.waitTicks(3);
            ctx.runOnClient(mc -> {
                if (mc.gui.screen() != quick) throw new AssertionError("Preparation screen replaced during application");
            });
            ctx.takeScreenshot("build-applied");
            server.runOnServer(s -> {
                var data = PlayerDataProvider.get(s.getPlayerList().getPlayer(host));
                if (data.getGold() != gold - 360 || data.getSkillPoints() != 0
                        || data.firstGroupAttribute("wisdom") != 1 || data.getSkillLevels().size() < 2)
                    throw new AssertionError("Opening build disagrees with authority");
            });
            server.runOnServer(s -> {
                if (s.getPlayerList().getPlayer(host).getInventory().countItem(com.myriad.registry.ModItems.BLOOD_PILL.get()) != 0)
                    throw new AssertionError("Build purchased a supply");
            });
            // The same supply remains available through the unchanged manual purchase UI.
            ctx.runOnClient(mc -> mc.gui.setScreen(new FirstGroupScreen(2)));
            ctx.waitTicks(5);
            press(ctx, false, 0);
            press(ctx, false, 0);
            ctx.waitFor(mc -> ClientDataHolder.get().gold() == gold - 420
                    && !FirstGroupScreen.progressGate().pending(), 50);
            ctx.takeScreenshot("build-manual-supply");
            ctx.waitFor(mc -> ClientDataHolder.phase() == com.myriad.game.GameManager.Phase.PLAYING, 340);
            ctx.runOnClient(mc -> mc.gui.setScreen(new FirstGroupScreen(false)));
            ctx.waitTicks(8);
            ctx.takeScreenshot("build-live");
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayer(host);
                PlayerDataProvider.get(p).setGold(500);
                PlayerDataProvider.syncToClient(p);
            });
            ctx.waitFor(mc -> ClientDataHolder.get().gold() >= 500, 60);
            // Repeat the same live purchase via the binding and stop on its own receipt.
            var shortcut = com.myriad.client.state.ClientPreferences.Option.HUB_DOUBLE_APPLY;
            int prior = ctx.computeOnClient(mc -> shortcut.value());
            ctx.runOnClient(mc -> {
                mc.gui.setScreen(null);
                shortcut.set(0);
            });
            ctx.getInput().pressKey(com.myriad.MyriadClient.KEY_INFO);
            ctx.getInput().pressKey(com.myriad.MyriadClient.KEY_INFO);
            ctx.waitTicks(4);
            ctx.runOnClient(mc -> {
                if (FirstGroupScreen.progressGate().pending() || ClientDataHolder.get().gold() < 500)
                    throw new AssertionError("Disabled shortcut spent gold");
                mc.gui.setScreen(null);
                shortcut.set(1);
            });
            ctx.getInput().pressKey(com.myriad.MyriadClient.KEY_INFO);
            ctx.runOnClient(mc -> {
                if (mc.gui.screen() != null) throw new AssertionError("Hub flashed on first tap");
            });
            ctx.getInput().pressKey(com.myriad.MyriadClient.KEY_INFO);
            ctx.runOnClient(mc -> {
                if (mc.gui.screen() != null) throw new AssertionError("Shortcut opened a screen");
            });
            ctx.waitFor(mc -> ClientDataHolder.get().buffs().getOrDefault("g1_attribute_wisdom", 0) == 2
                    && !FirstGroupScreen.progressGate().pending(), 80);
            ctx.waitTicks(4);
            ctx.runOnClient(mc -> {
                if (mc.gui.screen() != null) throw new AssertionError("Receipt changed screen");
            });
            ctx.takeScreenshot("build-continued");
            ctx.getInput().pressKey(com.myriad.MyriadClient.KEY_INFO);
            ctx.waitFor(mc -> mc.gui.screen() instanceof FirstGroupScreen, 40);
            ctx.runOnClient(mc -> shortcut.set(prior));
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayer(host);
                int count = p.getInventory().countItem(com.myriad.registry.ModItems.BLOOD_PILL.get());
                if (count != 1 || PlayerDataProvider.get(p).firstGroupAttribute("wisdom") != 2)
                    throw new AssertionError("Unexpected repeat purchase, pill count " + count);
            });
            // Switch to a saved slot with a different passive and primary attribute during live play.
            ctx.runOnClient(mc -> {
                com.myriad.client.gui.lobby.DuelBuildClientChecks.addMatchSlot();
                mc.gui.setScreen(new FirstGroupScreen(false));
            });
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayer(host);
                PlayerDataProvider.get(p).setGold(500);
                PlayerDataProvider.syncToClient(p);
            });
            ctx.waitTicks(5);
            ctx.runOnClient(mc -> {
                var screen = mc.gui.screen();
                var layout = NexusLayout.create(screen.width, screen.height, false, false);
                var click = new MouseButtonEvent(layout.x() + (layout.w() - 304) * layout.scale(),
                        layout.y() + 13 * layout.scale(), new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                if (!screen.mouseClicked(click, false)) throw new AssertionError("Build selector missing");
            });
            ctx.waitTicks(3);
            ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "myriad.apply.official",
                    Component.translatable("myriad.plan.style0").getString()));
            ctx.getInput().pressKey(InputConstants.KEY_HOME);
            ctx.getInput().pressKey(InputConstants.KEY_RETURN);
            ctx.waitTicks(4);
            ctx.takeScreenshot("build-switched");
            ctx.runOnClient(mc -> {
                if (ClientDataHolder.get().gold() < 500 || FirstGroupScreen.progressGate().pending())
                    throw new AssertionError("Selecting a plan spent resources");
                mc.gui.screen().onClose();
            });
            ctx.waitTicks(4);
            clickBuild(ctx, false);
            ctx.waitFor(mc -> ClientDataHolder.get().buffs().getOrDefault("g1_attribute_strength", 0) == 1
                    && !FirstGroupScreen.progressGate().pending(), 80);
            server.runOnServer(s -> {
                var data = PlayerDataProvider.get(s.getPlayerList().getPlayer(host));
                if (data.firstGroupAttribute("strength") != 1 || data.firstGroupAttribute("wisdom") != 2
                        || data.skillLevel(com.myriad.character.FirstGroupSkills.node("lingyuan", 1).getId()) == 0
                        || data.skillLevel(com.myriad.character.FirstGroupSkills.node("lingyuan", 0).getId()) != 0)
                    throw new AssertionError("Lost investment or replaced passive");
            });
            ctx.runOnClient(com.myriad.client.gui.lobby.DuelBuildClientChecks::openEditor);
            ctx.waitTicks(4);
            ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "myriad.plan.advanced_on"));
            for (int tab = 0; tab < 4; tab++) {
                int section = tab;
                ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "myriad.plan.steps" + section));
                ctx.waitTicks(4);
                ctx.takeScreenshot("build-editor-" + tab);
            }
            ctx.runOnClient(mc -> mc.gui.setScreen(null));
            System.out.println("[build-match] PASS inline preparation, live, authority, manual supply only, saved switch");
        }
    }

    private static FirstGroupScreen clickBuild(ClientGameTestContext ctx, boolean quick) {
        return ctx.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            var layout = NexusLayout.create(screen.width, screen.height, quick, false);
            int x = quick ? 212 : layout.w() - (ClientDataHolder.get().training() ? 290 : 232);
            var click = new MouseButtonEvent(layout.x() + x * layout.scale(), layout.y() + (quick ? 22 : 13) * layout.scale(),
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            if (!screen.mouseClicked(click, false) || mc.gui.screen() != screen || !FirstGroupScreen.progressGate().pending())
                throw new AssertionError("Apply button unavailable, quick=" + quick);
            mc.gui.screen().mouseClicked(click, true);
            if (mc.gui.screen() != screen) throw new AssertionError("Double-click changed screen");
            return (FirstGroupScreen) screen;
        });
    }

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
        trainingBuild(ctx, server);
        cooldown(ctx, server);
        show(ctx,2);
        press(ctx,false,2);
        ctx.waitTicks(4);ctx.takeScreenshot("hub-ledger");
        locales(ctx);
        ctx.runOnClient(mc->LobbyClient.send("return",""));
        ctx.waitFor(mc->!LobbyClient.snapshot().training(),120);
        System.out.println("[hub] cancelled branch, uncharged preview, two acknowledged purchases. Debit "+expected);
    }
    /** One real skill and the same open panel throughout the digit transitions. */
    private static void cooldown(ClientGameTestContext ctx, TestServerContext server) {
        show(ctx, 0);
        ctx.runOnClient(mc -> {
            var hub = mc.gui.screen();
            var layout = NexusLayout.create(hub.width, hub.height, false, false);
            var list = layout.list();
            int stride = (list.h() - 38) / 4;
            if (!hub.mouseClicked(new MouseButtonEvent(layout.x() + (list.x() + 22) * layout.scale(),
                    layout.y() + (list.y() + 55 + stride) * layout.scale(),
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false))
                throw new AssertionError("Missing Q tile");
        });
        for (int ticks : new int[]{2402, 206, 23, 0}) {
            server.runOnServer(s -> {
                var p = s.getPlayerList().getPlayers().getFirst();
                var skill = com.myriad.character.FirstGroupSkills.node("tianxing", 2);
                PlayerDataProvider.get(p).setCooldown(skill.getId(), ticks);
                PlayerDataProvider.syncToClient(p);
            });
            ctx.waitFor(mc -> {
                int cd = ClientDataHolder.cooldownTicks(0);
                return ticks == 0 ? cd == 0 : cd > ticks - 20 && cd <= ticks;
            }, 40);
            ctx.waitTicks(2);
            ctx.takeScreenshot("hub-cooldown-" + ticks);
            if (ticks == 206) {
                ctx.waitTicks(7);
                ctx.takeScreenshot("hub-cooldown-single-digit");
                ctx.runOnClient(mc -> {
                    var hub = mc.gui.screen();
                    var layout = NexusLayout.create(hub.width, hub.height, false, false);
                    hub.mouseScrolled(layout.x() + (layout.details().x() + 30) * layout.scale(),
                            layout.y() + (layout.details().y() + 60) * layout.scale(), 0, -30);
                });
                ctx.waitTicks(14);
                ctx.takeScreenshot("hub-scrolled-running");
            }
            if (ticks == 0) {
                ctx.waitTicks(5);
                ctx.takeScreenshot("hub-scrolled-ready");
            }
        }
    }

    private static void trainingBuild(ClientGameTestContext ctx, TestServerContext server) {
        // Existing manual orders bought three strength and one wisdom. Free training must leave both untouched.
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            TrainingActions.apply(p, "level:4", true);
            TrainingActions.apply(p, "nogold", true);
        });
        ctx.waitFor(mc -> ClientDataHolder.get().noGoldCost() && ClientDataHolder.get().skillPoints() == 4, 100);
        show(ctx, 0);
        int balance = ctx.computeOnClient(mc -> ClientDataHolder.get().gold());
        var screen = clickBuild(ctx, false);
        ctx.waitFor(mc -> ClientDataHolder.get().skillPoints() == 0 && !FirstGroupScreen.progressGate().pending(), 100);
        ctx.waitTicks(4);
        ctx.takeScreenshot("hub-training-free");
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            var data = PlayerDataProvider.get(p);
            if (data.getGold() != balance || data.firstGroupAttribute("strength") != 3
                    || data.firstGroupAttribute("wisdom") != 1 || data.spentSkillPoints() != 4)
                throw new AssertionError("Free training changed attributes or failed to learn skills");
            data.setGold(1600);
            TrainingActions.apply(p, "nogold", false);
        });
        ctx.waitFor(mc -> !ClientDataHolder.get().noGoldCost() && ClientDataHolder.get().gold() == 1600, 100);
        ctx.waitTicks(3);
        if (clickBuild(ctx, false) != screen) throw new AssertionError("Changed training screen");
        // Tianxing's starter plan buys wisdom from rank one to four and selects magic pierce.
        int price = Math.toIntExact(java.util.stream.IntStream.range(1, 4)
                .mapToLong(rank -> com.myriad.character.FirstGroupGrowth.price("wisdom", rank)).sum());
        ctx.waitFor(mc -> ClientDataHolder.syncedCounter("g1_attribute_wisdom") == 4
                && ClientDataHolder.syncedCounter("g1_attribute_specialization_wisdom") == 1
                && !FirstGroupScreen.progressGate().pending(), 100);
        ctx.waitTicks(4);
        ctx.takeScreenshot("hub-training-paid");
        server.runOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            var data = PlayerDataProvider.get(p);
            if (data.getGold() != 1600 - price || data.specialization("wisdom") != 1
                    || data.firstGroupAttribute("wisdom") != 4 || data.firstGroupAttribute("strength") != 3)
                throw new AssertionError("Finite training price or specialization mismatch");
            TrainingActions.apply(p, "gold", true);
        });
        System.out.println("[training-build] PASS skills-only with free gold, paid rank and specialization " + price);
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
