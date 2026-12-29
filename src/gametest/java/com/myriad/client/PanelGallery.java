package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishButton.State;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.InputType;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Only in the GameTest source set. The specimen has no networking, roster or fabricated gameplay data. */
@SuppressWarnings("UnstableApiUsage")
final class PanelGallery extends PanelScreen {
    private final Screen parent;
    private final boolean en;
    private int left, top, span, col, row;
    private int presses;
    private boolean enabled = true;
    private String query = "";
    private PolishButton next, failed;
    private int volume = 70, theme;

    private PanelGallery(Screen parent, boolean en) {
        super(Component.literal("MYRIAD"), PanelAudio.Scene.LOBBY);
        this.parent = parent;
        this.en = en;
    }
    private Component label(String zh, String english) { return Component.literal(en ? english : zh); }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    @Override protected void buildPanel() {
        span = Math.min(width - 28, Math.min(height * 2 - 28, 620));
        left = (width - span) / 2;
        col = (span - 12) / 2;
        row = Math.clamp((height - 84) / 6, 23, 32);
        top = (height - row * 6) / 2;
        int a = left + 10, b = a + col + 12, w = col - 20, h = row - 5;
        int y = top + row;
        place("search", ui.search(a, y, w, h, label("搜索设置", "Find a setting"), query, s -> query = s));
        place("theme", ui.dropdown(a, y + row, w, h,
                List.of(label("自动轮换","Automatic"), label("晨雾","Dawn"), label("星夜","Night")), theme, i -> theme = i));
        place("motion", ui.toggle(a, y + 2 * row, w, h, label("界面动效","Menu motion"), enabled, v -> enabled = v));
        place("volume", ui.slider(a, y + 3 * row, w, h, label("音量","Volume"), 0, 100, 5,
                volume, v -> Component.literal(v + "%"), v -> volume = v));
        next = place("next", ui.button(a, y + 4 * row, w, h, !(parent instanceof PanelGallery)
                ? label("查看详情", "View details") : label("返回","Back"), Kind.PRIMARY, () -> {
                    presses++;
                    if (parent instanceof PanelGallery) onClose();
                    else minecraft.gui.setScreen(new PanelGallery(this, en));
                }));
        primary("next");
        sample(b, y, w, h, label("加载中", "Loading"), State.LOADING);
        sample(b, y + row, w, h, label("等待回执", "Waiting for reply"), State.WAITING);
        sample(b, y + row * 2, w, h, label("已失效", "Expired"), State.EXPIRED);
        failed = sample(b, y + row * 3, w, h, label("失败 · 重试", "Failed · Retry"), State.FAILED);
        place("reset", ui.button(b, y + 4 * row, w, h, label("重置本页", "Reset this page"), Kind.DANGER,
                () -> { query = ""; theme = 0; volume = 70; enabled = true; rebuildWidgets(); }));
        for (var child : children()) if (child instanceof net.minecraft.client.gui.components.AbstractWidget button) {
            if (button.getX() < 0 || button.getY() < 0 || button.getRight() > width || button.getBottom() > height)
                throw new AssertionError("Panel control outside screen");
        }
    }
    private PolishButton sample(int x, int y, int w, int h, Component name, State state) {
        return place(state.name(), ui.button(x,y,w,h,name,Kind.SECONDARY, () -> {
            if (state != State.FAILED) throw new AssertionError("Disabled sample activated");
            failed.feedback(State.SUCCESS, label("已恢复", "Recovered"));
        }).state(state, name));
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        art.draw(g, width, height, PageArt.Theme.SETTINGS);
        int ty = top - 29;
        Astral.icon(g, "gem", left, ty, 18);
        Astral.label(g, label("万象  /  控件样张", "MYRIAD  /  Controls"), left + 86, ty + 9, 129, 1.22f, PolishDraw.GOLD);
        var tag = Component.literal(width + " × " + height + "    /    GUI");
        g.text(font, tag, left + span - font.width(tag), ty + 5, PolishDraw.MUTED, false);
        int right = left + col + 12;
        for (int x : new int[]{left,right}) {
            PolishDraw.panel(g,x,top,col,6*row+6);
            PolishDraw.text(g,x == left ? label("偏好预览","Preferences") : label("操作反馈","Action states"),
                    x + 10, top + (row-9)/2, col - 20, x == left ? PolishDraw.JADE : PolishDraw.GOLD);
        }
        PolishDraw.text(g, label("仅供测试    /    Tab 切换焦点    ·    Enter 选择    ·    Esc 返回",
                "Test only    /    Tab focus    ·    Enter select    ·    Esc back"), left,top + row * 6 + 17,span,PolishDraw.MUTED);
        super.extractRenderState(g,mx,my,dt);
    }

    static void record(ClientGameTestContext ctx) {
        var original = ctx.computeOnClient(mc -> mc.getLanguageManager().getSelected());
        var quality = ctx.computeOnClient(mc -> Option.UI_QUALITY.value());
        var motion = ctx.computeOnClient(mc -> Option.ANIMATIONS.value());
        var scale = ctx.computeOnClient(mc -> mc.options.guiScale().get());
        try {
            example(ctx, 1280, 960, 3, false, false);
            example(ctx, 2560, 720, 3, true, true);
        } finally {
            ctx.runOnClient(mc -> {
                mc.gui.setScreen(null);
                Option.UI_QUALITY.set(quality);
                Option.ANIMATIONS.set(motion);
                mc.options.guiScale().set(scale);
                mc.getLanguageManager().setSelected(original);
            });
        }
    }

    private static void example(ClientGameTestContext ctx, int w, int h, int scale, boolean en, boolean lite) {
        var input = ctx.getInput();
        input.resizeWindow(w, h);
        var future = ctx.computeOnClient(mc -> {
            mc.options.guiScale().set(scale);
            mc.resizeGui();
            Option.UI_QUALITY.set(lite ? 0 : 2);
            Option.ANIMATIONS.set(lite ? 0 : 1);
            mc.getLanguageManager().setSelected(en ? "en_us" : "zh_cn");
            return mc.reloadResourcePacks();
        });
        ctx.waitFor(mc -> future.isDone() && mc.gui.overlay() == null, 400);
        future.join();
        ctx.runOnClient(mc -> {
            var checks = new ClientAssertions();
            com.myriad.client.audio.PanelAudioChecks.verifyLoaded(checks);
            System.out.println("[panel-gallery] loaded audio assertions=" + checks.count());
        });
        for (int i=0;i<2;i++) {
            int page=i;
            ctx.runOnClient(mc -> mc.gui.setScreen(new ButtonExamples(en,page)));
            ctx.waitTicks(3);
            ctx.takeScreenshot("button-surfaces-"+page+"-"+w+"x"+h);
            ctx.runOnClient(mc -> mc.gui.setScreen(null));
        }
        input.setCursorPos(1,1);
        var root = ctx.computeOnClient(mc -> {
            mc.setLastInputType(InputType.KEYBOARD_TAB);
            var panel = new PanelGallery(mc.gui.screen(), en);
            mc.gui.setScreen(panel);
            return panel;
        });
        ctx.waitTicks(8);
        if (!ctx.computeOnClient(mc -> root.next.isFocused())) throw new AssertionError("Missing primary keyboard focus");
        var path = ctx.takeScreenshot("controls-" + w + "x" + h);
        System.out.printf("[panel-gallery] %dx%d GUI %dx%d low=%s en=%s %s%n",w,h,root.width,root.height,lite,en,path);
        input.pressKey(InputConstants.KEY_RETURN);
        ctx.waitFor(mc -> mc.gui.screen() instanceof PanelGallery && mc.gui.screen()!=root, 50);
        var reload = ctx.computeOnClient(mc -> mc.reloadResourcePacks());
        ctx.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 400);
        reload.join();
        input.pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitFor(mc -> mc.gui.screen() == root, 60);
        ctx.runOnClient(mc -> {
            if (root.presses != 1 || !root.next.isFocused()) throw new AssertionError("Focus lost across reload or duplicate submit");
        });
        input.pressKey(InputConstants.KEY_TAB);
        ctx.waitTicks(2);
        ctx.runOnClient(mc -> {
            if (root.getFocused() == root.next || root.getFocused() == null)
                throw new AssertionError("Tab did not navigate");
        });
        var point = ctx.computeOnClient(mc -> new double[]{
                (root.failed.getX()+root.failed.getWidth()/2.) * mc.getWindow().getScreenWidth()/root.width,
                (root.failed.getY()+root.failed.getHeight()/2.) * mc.getWindow().getScreenHeight()/root.height});
        input.setCursorPos(point[0],point[1]);
        ctx.waitTicks(4);
        ctx.takeScreenshot("controls-hover-" + w + "x" + h);
        input.pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitFor(mc -> mc.gui.screen() == root.parent, 60);
    }
}
