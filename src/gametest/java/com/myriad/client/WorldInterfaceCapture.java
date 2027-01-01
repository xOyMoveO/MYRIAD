package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.gui.astral.InventorySkin;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.PracticeLab;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.player.PlayerDataProvider;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/** Opt-in, disposable integrated world. Screens are driven by Fabric input, never by the desktop cursor. */
@SuppressWarnings("UnstableApiUsage")
final class WorldInterfaceCapture {
    private WorldInterfaceCapture() {}

    static void record(ClientGameTestContext context) {
        try (var world = context.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            var input = context.getInput();
            input.resizeWindow(1920, 1080);
            var reload = context.computeOnClient(mc -> {
                mc.options.guiScale().set(3);
                mc.resizeGui();
                mc.getLanguageManager().setSelected("zh_cn");
                return mc.reloadResourcePacks();
            });
            context.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null && mc.gui.screen() == null
                    && mc.level != null && mc.player != null, 400);
            reload.join();
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.SURVIVAL);
                var sword = Items.DIAMOND_SWORD.getDefaultInstance();
                sword.setDamageValue(73);
                player.getInventory().setItem(0, sword);
                player.getInventory().setItem(1, Items.GOLDEN_APPLE.getDefaultInstance());
                player.getInventory().setItem(9, Items.ENCHANTED_GOLDEN_APPLE.getDefaultInstance());
                player.inventoryMenu.broadcastChanges();
                // Vanilla hides TAB for a lone local player unless the server supplies a list objective.
                var score = s.getScoreboard();
                var health = score.addObjective("capture_health", ObjectiveCriteria.DUMMY,
                        Component.translatable("attribute.name.max_health"), ObjectiveCriteria.RenderType.INTEGER,
                        false, null);
                score.setDisplayObjective(DisplaySlot.LIST, health);
                score.getOrCreatePlayerScore(player, health).set((int)player.getHealth());
            });
            context.waitFor(mc -> !mc.player.isCreative() && !ClientDataHolder.modEnabled()
                    && mc.player.getInventory().getItem(0).is(Items.DIAMOND_SWORD)
                    && mc.level.getScoreboard().getDisplayObjective(DisplaySlot.LIST) != null, 120);
            input.pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(PauseScreen.class);
            shot(context, "pause");
            close(context);

            input.pressKey(o -> o.keyInventory);
            context.waitForScreen(InventoryScreen.class);
            context.runOnClient(mc -> {
                if (!InventorySkin.applies(mc.gui.screen())) throw new AssertionError("The inventory skin is disabled");
            });
            shot(context, "inventory");
            point(context, 176, 166, 16, 92);
            shot(context, "tooltip");
            close(context);

            boolean transferred = chest(context, server);
            input.holdKey(o -> o.keyPlayerList);
            try {
                context.waitFor(mc -> mc.options.keyPlayerList.isDown(), 40);
                shot(context, "tab");
            } finally {
                input.releaseKey(o -> o.keyPlayerList);
            }
            input.pressKey(o -> o.keyCommand);
            context.waitForScreen(ChatScreen.class);
            input.typeChars("time ");
            shot(context, "chat");
            close(context); // No command is submitted.

            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().setGameMode(GameType.CREATIVE));
            context.waitFor(mc -> mc.player.isCreative(), 80);
            input.pressKey(o -> o.keyInventory);
            context.waitForScreen(CreativeModeInventoryScreen.class);
            context.runOnClient(mc -> {
                if (InventorySkin.applies(mc.gui.screen())) throw new AssertionError("Creative inventory must remain native");
            });
            shot(context, "creative");
            close(context);
            returnToLobby(context, server);
            if (!transferred) throw new AssertionError("No server-confirmed chest quick transfer");
        }
        System.out.println("[MYRIAD-WORLD-UI] PASS: captured synthetic scenes. Visual approval remains manual.");
    }

    private static boolean chest(ClientGameTestContext context, TestServerContext server) {
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var chest = new SimpleContainer(27);
            chest.setItem(0, Items.EMERALD.getDefaultInstance());
            chest.setItem(4, Items.AMETHYST_SHARD.getDefaultInstance());
            chest.setItem(11, Items.ENDER_PEARL.getDefaultInstance());
            if (player.openMenu(new SimpleMenuProvider((id, inv, p) -> ChestMenu.threeRows(id, inv, chest),
                    Component.translatable("container.chest"))).isEmpty()) throw new AssertionError("No chest menu");
        });
        context.waitForScreen(ContainerScreen.class);
        context.waitFor(mc -> mc.player.containerMenu.getSlot(0).getItem().is(Items.EMERALD), 60);
        point(context, 176, 168, 16, 26);
        shot(context, "chest");
        context.getInput().holdShift();
        try {
            // Fabric TestInput.pressMouse supplies modifiers=0 in 26.3. The container checks
            // MouseButtonEvent.hasShiftDown(), so also carry the modifier on the native mouse event.
            context.runOnClient(mc -> {
                var button = new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOD_SHIFT);
                long handle = mc.getWindow().handle();
                try {
                    mc.mouseHandler.onButton(handle, button, InputConstants.PRESS);
                } finally {
                    mc.mouseHandler.onButton(handle, button, InputConstants.RELEASE);
                }
            });
        } finally {
            context.getInput().releaseShift();
        }
        context.waitTicks(8);
        boolean ok = server.computeOnServer(s -> {
            var p = s.getPlayerList().getPlayers().getFirst();
            return p.containerMenu instanceof ChestMenu menu && menu.getSlot(0).getItem().isEmpty()
                    && menu.getCarried().isEmpty()
                    && IntStream.range(0, 36).anyMatch(i -> p.getInventory().getItem(i).is(Items.EMERALD));
        });
        System.out.println("[MYRIAD-WORLD-UI] serverConfirmedQuickMove=" + ok);
        shot(context, "chest-after");
        close(context);
        return ok;
    }

    private static void returnToLobby(ClientGameTestContext context, TestServerContext server) {
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            player.setGameMode(GameType.SURVIVAL);
            ModState.setEnabled(true, s);
            if (GameManager.get() == null) {
                GameManager.create();
                GameManager.get().setServer(s);
            }
            if (!TrainingGround.enter(player)) throw new AssertionError("Training ground unavailable");
            PlayerDataProvider.syncToClient(player);
        });
        context.waitFor(mc -> mc.level != null && mc.level.dimension().equals(TrainingGroundMap.KEY)
                && ClientDataHolder.modEnabled() && LobbyClient.snapshot() != null && LobbyClient.snapshot().training(), 300);
        context.runOnClient(mc -> LobbyClient.send("return", ""));
        context.waitFor(mc -> mc.level != null && mc.level.dimension().equals(LobbyMap.KEY)
                && mc.gui.screen() == null && LobbyClient.snapshot() != null && !LobbyClient.snapshot().training(), 300);
        context.waitTicks(16);
        shot(context, "return");
        if ("1".equals(System.getenv("MYRIAD_INTERACTION_MATRIX"))) {
            InteractionCapture.capture(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_PANEL_BENCH"))) {
            PanelBenchmark.run(context);
            return;
        }
        if("1".equals(System.getenv("MYRIAD_SETTINGS_MATRIX"))){SettingsMatrix.capture(context);return;}
        if("1".equals(System.getenv("MYRIAD_RESULTS_MATRIX"))){ResultsMatrix.capture(context);return;}
        context.getInput().pressKey(MyriadClient.KEY_LOBBY);
        context.waitForScreen(LobbyScreen.class);
        if ("1".equals(System.getenv("MYRIAD_AI_EDITOR"))) {
            com.myriad.client.gui.lobby.AiEditorCapture.capture(context,server);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_UI_REVIEW")) || "1".equals(System.getenv("MYRIAD_LAB_MATRIX"))||"1".equals(System.getenv("MYRIAD_HUB_MATRIX"))) {
            context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"lobby.myriad.guide"));
            context.waitTicks(6);
            context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"character.myriad.tianxing"));
            context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"lobby.myriad.train"));
            context.runOnClient(mc->{
                if(mc.gui.screen() instanceof com.myriad.client.gui.SkillKeyScreen)
                    InterfaceCapture.press(mc.gui.screen(),"myriad.skill_keys.later");
            });
            context.waitTicks(20);
            shot(context,"lab-admission");
            context.waitForScreen(com.myriad.client.gui.lobby.TrainingConsole.class);
            context.waitFor(mc->"tianxing".equals(ClientDataHolder.characterId()),160);
            if ("1".equals(System.getenv("MYRIAD_UI_REVIEW"))) {
                com.myriad.client.gui.lobby.UiReviewCapture.run(context, server);
                return;
            }
            if("1".equals(System.getenv("MYRIAD_HUB_MATRIX"))){FullHubCapture.check(context,server);return;}
            for(int i=0;i<7;i++){
                int index=i;
                context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.lab.tab"+index));
                shot(context,"lab-"+i);
                if(i==5){
                    context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.lab.samples"));
                    context.waitTicks(10);
                    shot(context,"practice-data");
                    context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                    context.waitForScreen(com.myriad.client.gui.lobby.TrainingConsole.class);
                    context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.study.course"));
                    context.waitTicks(3);
                    shot(context,"practice-onboarding");
                    context.runOnClient(mc->{
                        var screen=mc.gui.screen();
                        if(screen.children().stream().anyMatch(c->c instanceof net.minecraft.client.gui.components.Button b
                                && b.getMessage().getString().equals(Component.translatable("myriad.study.experience0").getString())))
                            InterfaceCapture.press(screen,"myriad.study.experience0");
                    });
                    context.waitTicks(8);
                    shot(context,"practice-lessons");
                    context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                    context.waitForScreen(com.myriad.client.gui.lobby.TrainingConsole.class);
                }
            }
            TrainingConsoleChecks.check(context, server);
            server.runOnServer(s->{
                var p=s.getPlayerList().getPlayers().getFirst();
                if(!TrainingGround.isTraining(p)||PracticeLab.action(p,"dummy,500,0,0,0,11,1,0,0,0")
                        ||!PracticeLab.action(p,"dummy,1200,20,20,0,2,1,0,1,0")||JiarenManager.remaining(p)!=8)
                    throw new AssertionError("Practice dimension or owner cap failed");
                JiarenManager.clearOwned(p);
            });
            context.waitTicks(14);
            for(int mode=0;mode<7;mode++){
                int behavior=mode;
                server.runOnServer(s->{
                    var p=s.getPlayerList().getPlayers().getFirst();
                    if(!PracticeLab.action(p,"bot,"+behavior+",0")||p.level().players().stream().noneMatch(PracticeLab::partner))
                        throw new AssertionError("Partner mode "+behavior);
                    System.out.println("[lab] partner mode "+behavior);
                });
                context.waitTicks(14);
            }
            server.runOnServer(s->{
                var p=s.getPlayerList().getPlayers().getFirst();
                if(!PracticeLab.action(p,"stop")||p.level().players().stream().anyMatch(PracticeLab::partner))
                    throw new AssertionError("Partner not removed");
            });
            context.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.lab.exit"));
            context.waitFor(mc->mc.level.dimension().equals(LobbyMap.KEY),160);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_ARCHIVE_LABELS"))) {
            archiveLabels(context);
            System.out.println("[archive-labels] PASS zh_cn/en_us overview, pause, replay, static, tier and return");
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_SHOWCASE_MATRIX"))) showcase(context);
        if ("1".equals(System.getenv("MYRIAD_ARCHIVE_MATRIX"))) archive(context);
        shot(context, "lobby");
        context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"archive.myriad.modes"));
        context.waitTicks(4);
        shot(context, "modes");
        context.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var cards = screen.children().stream().filter(w -> w instanceof net.minecraft.client.gui.components.Button)
                    .map(w -> (net.minecraft.client.gui.components.Button)w).toList();
            var training = Component.translatable("archive.myriad.previewMode",
                    Component.translatable("training.myriad.map.ground")).getString();
            var card = cards.stream().filter(b -> b.getMessage().getString().equals(training))
                    .findFirst().orElseThrow();
            mc.setLastInputType(net.minecraft.client.InputType.KEYBOARD_TAB);
            screen.setFocused(card);
        });
        shot(context,"modes-focus");
        context.runOnClient(mc -> {
            var train = Component.translatable("lobby.myriad.train").getString();
            for (var w : mc.gui.screen().children())
                if (w instanceof net.minecraft.client.gui.components.Button b && b.getMessage().getString().equals(train))
                    throw new AssertionError("Preview changed the execution target");
        });
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(LobbyScreen.class);
        close(context);
    }

    /** Same hero, skill and controls at each size. Only the isolated client's language and GUI scale change. */
    private static void archiveLabels(ClientGameTestContext ctx) {
        ctx.getInput().setCursorPos(1, 1);
        for (String locale : java.util.List.of("zh_cn", "en_us")) {
            var reload = ctx.computeOnClient(mc -> {
                mc.getLanguageManager().setSelected(locale);
                return mc.reloadResourcePacks();
            });
            ctx.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 400);
            reload.join();
            for (int[] spec : new int[][]{{1920,1080,3},{1280,960,4},{854,480,2}}) {
                int scale = spec[2];
                String id = "guide-" + locale + "-" + scale + "-";
                ctx.getInput().resizeWindow(spec[0], spec[1]);
                ctx.runOnClient(mc -> {
                    mc.options.guiScale().set(scale);
                    mc.resizeGui();
                    InterfaceCapture.press(mc.gui.screen(), "lobby.myriad.guide");
                });
                ctx.waitForScreen(com.myriad.client.gui.lobby.HeroArchiveScreen.class);
                ctx.waitTicks(7);
                ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "character.myriad.tianxing"));
                shot(ctx, id + "overview");
                ctx.runOnClient(mc -> {
                    InterfaceCapture.press(mc.gui.screen(), "archive.myriad.skills");
                    InterfaceCapture.press(mc.gui.screen(), "myriad.skill.replay");
                });
                ctx.waitTicks(15);
                ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "myriad.skill.pause"));
                shot(ctx, id + "paused");
                ctx.runOnClient(mc -> {
                    InterfaceCapture.press(mc.gui.screen(), "myriad.skill.resume");
                    InterfaceCapture.press(mc.gui.screen(), "+");
                    InterfaceCapture.press(mc.gui.screen(), "myriad.skill.still");
                });
                shot(ctx, id + "static");
                ctx.runOnClient(mc -> {
                    InterfaceCapture.press(mc.gui.screen(), "−");
                    InterfaceCapture.press(mc.gui.screen(), "myriad.skill.replay");
                });
                shot(ctx, id + "playing");
                if (scale == 3) {
                    ctx.waitTicks(55);
                    shot(ctx, id + "end");
                    ctx.runOnClient(mc -> assertDemoControls(mc.gui.screen(), true));
                }
                if (scale == 4) {
                    var animations = com.myriad.client.state.ClientPreferences.Option.ANIMATIONS;
                    int original = ctx.computeOnClient(mc -> animations.value());
                    try {
                        ctx.runOnClient(mc -> {
                            animations.set(0);
                            mc.resizeGui();
                        });
                        shot(ctx, id + "reduced");
                        ctx.runOnClient(mc -> assertDemoControls(mc.gui.screen(), false));
                    } finally {
                        ctx.runOnClient(mc -> { animations.set(original); mc.resizeGui(); });
                    }
                }
                ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
                ctx.waitTicks(3);
                ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
                ctx.waitForScreen(LobbyScreen.class);
            }
        }
        close(ctx);
    }

    private static void assertDemoControls(Screen screen, boolean canReplay) {
        for (String key : java.util.List.of("pause", "replay", "still")) {
            var label = Component.translatable("myriad.skill." + key).getString();
            var button = screen.children().stream()
                    .filter(net.minecraft.client.gui.components.Button.class::isInstance)
                    .map(net.minecraft.client.gui.components.Button.class::cast)
                    .filter(b -> b.getMessage().getString().equals(label)).findFirst().orElseThrow();
            if (button.active != (canReplay && !key.equals("pause"))) throw new AssertionError("Invalid " + key);
        }
    }

    private static void archive(ClientGameTestContext ctx) {
        ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"lobby.myriad.guide"));
        ctx.waitForScreen(com.myriad.client.gui.lobby.HeroArchiveScreen.class);
        ctx.waitTicks(12);
        shot(ctx,"archive-wall");
        ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"character.myriad.tianxing"));
        for(var tab:java.util.List.of("overview","skills","build","combos","story","model","personal")){
            ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"archive.myriad."+tab));
            shot(ctx,"archive-"+tab);
            if(tab.equals("build")){
                ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.plan.style1"));
                ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.plan.editor"));
                shot(ctx,"archive-plan-editor");
                ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
                ctx.waitForScreen(com.myriad.client.gui.lobby.HeroArchiveScreen.class);
            }
            if(tab.equals("skills")){
                for(String action:java.util.List.of("pause","resume","replay","compare"))
                    ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.skill."+action));
                shot(ctx,"archive-compare");
                ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
                ctx.waitForScreen(com.myriad.client.gui.lobby.HeroArchiveScreen.class);
            }
        }
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(4);
        ctx.getInput().resizeWindow(1280,960);
        ctx.waitTicks(5);
        shot(ctx,"archive-wall-4x3");
        ctx.getInput().resizeWindow(1920,1080);
        ctx.waitTicks(4);
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(LobbyScreen.class);
    }

    private static void showcase(ClientGameTestContext ctx) {
        var input = ctx.getInput();
        var previous = ctx.computeOnClient(mc -> com.myriad.client.gui.lobby.HeroJournal.get().showcase());
        for (int i=0; i<20; i++) {
            ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"›"));
            var hero = ctx.computeOnClient(mc -> com.myriad.client.gui.lobby.HeroJournal.get().showcase());
            ctx.waitTicks(8);
            shot(ctx, "showcase-" + hero.getId());
        }
        if (!ctx.computeOnClient(mc -> com.myriad.client.gui.lobby.HeroJournal.get().showcase()==previous))
            throw new AssertionError("Display cycle changed the default");
        ctx.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"archive.myriad.showcase"));
        ctx.waitTicks(4);
        shot(ctx,"showcase-drawer");
        input.pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitForScreen(LobbyScreen.class);
        input.resizeWindow(1280,960);
        ctx.waitTicks(6);
        shot(ctx,"lobby-4x3");
        input.resizeWindow(2560,720);
        ctx.waitTicks(6);
        shot(ctx,"lobby-32x9");
        input.resizeWindow(1920,1080);
        ctx.waitTicks(4);
    }

    private static void close(ClientGameTestContext context) {
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitFor(mc -> mc.gui.screen() == null, 60);
        context.waitTicks(2);
    }

    private static void point(ClientGameTestContext context, int w, int h, int x, int y) {
        var point = context.computeOnClient(mc -> {
            var screen = mc.gui.screen();
            var window = mc.getWindow();
            return new double[] {
                    ((screen.width - w) / 2 + x) * window.getScreenWidth() / (double)screen.width,
                    ((screen.height - h) / 2 + y) * window.getScreenHeight() / (double)screen.height
            };
        });
        context.getInput().setCursorPos(point[0], point[1]);
        context.waitTicks(3);
    }

    private static void shot(ClientGameTestContext context, String name) {
        context.waitTicks(4);
        String state = context.computeOnClient(mc -> {
            var window = mc.getWindow();
            if (org.lwjgl.sdl.SDLMouse.SDL_GetWindowRelativeMouseMode(window.handle()))
                throw new AssertionError("Desktop mouse unexpectedly captured");
            return "screen=" + (mc.gui.screen() == null ? "hud" : mc.gui.screen().getClass().getSimpleName())
                    + " dimension=" + mc.level.dimension().identifier()
                    + " framebuffer=" + window.getWidth() + "x" + window.getHeight()
                    + " gui=" + window.getGuiScaledWidth() + "x" + window.getGuiScaledHeight()
                    + " scale=" + window.getGuiScale() + " tick=" + mc.player.tickCount;
        });
        var path = context.takeScreenshot("interface-world-" + name);
        System.out.println("[MYRIAD-WORLD-UI] " + name + " " + state + " " + path);
    }
}
