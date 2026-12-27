package com.myriad.client.intro;

import com.myriad.MyriadClient;
import com.myriad.client.gui.SkillKeyScreen;
import com.myriad.client.gui.astral.AstralButton;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;

public final class TrialScreen extends Screen {
    enum Page { WELCOME, KEYS, PAUSE }
    private final Screen parent;
    private final Page page;
    private int top, span;

    TrialScreen(Screen parent, Page page) {
        super(Component.literal("万象初境 · 新手教学"));
        this.parent = parent;
        this.page = page;
    }

    private void option(int row, String label, Runnable action) {
        addRenderableWidget(new AstralButton((width-span)/2, top+82+22*row, span, 20,
                Component.literal(label), row == 0, action));
    }

    @Override protected void init() {
        top = Math.max(1, (height-166)/2);
        span = Math.min(218, width-36);
        switch (page) {
            case WELCOME -> {
                option(0, TrialClient.resume() ? "继续初境" : "开始新手教程",
                        () -> minecraft.gui.setScreen(new TrialScreen(this, Page.KEYS)));
                option(1, "稍后再说", this::onClose);
                option(2, "跳过教程", () -> {
                    try {
                        var store = TrialClient.profile();
                        var p = store.read();
                        p.skipped = true;
                        store.save(p);
                        onClose();
                    } catch (Exception e) { TrialClient.problem(e); }
                });
            }
            case KEYS -> {
                option(0, "确认并进入初境", () -> TrialClient.start(this));
                option(1, "快捷绑定技能 / 修改按键", () -> minecraft.gui.setScreen(new SkillKeyScreen(this, null)));
                option(2, "返回", this::onClose);
            }
            case PAUSE -> {
                option(0, "继续练习", this::onClose);
                option(1, "查看按键", () -> minecraft.gui.setScreen(new SkillKeyScreen(this, null)));
                option(2, "退出初境", () -> minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
            }
        }
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    private String key(KeyMapping mapping) { return mapping.getTranslatedKeyMessage().getString(); }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float dt) {
        if (page != Page.PAUSE) scene(g, "title", width, height);
        g.fill(0,0,width,height,0x8c030917);
        int cx = width/2, w = Math.min(width-14, 352);
        panel(g, cx-w/2, top, w, 163);
        label(g, title, cx, top+17, w-18, 1.25f, GOLD);
        String a = "欢迎来到万象，我是引星者·星璃。", b = "给我两分钟，我们一起打完第一场试炼。";
        if (page == Page.KEYS) {
            a = "攻击 " + key(minecraft.options.keyAttack) + "   界枢 " + key(minecraft.options.keyInventory)
                    + "   回城 " + key(MyriadClient.KEY_RECALL) + "   腰带 " + key(MyriadClient.KEY_SUPPLY_POTION);
            b = "信号 " + key(MyriadClient.KEY_SIGNAL) + "   地图 " + key(MyriadClient.KEY_TACTICAL_MAP);
            label(g, Component.literal("技能   " + key(MyriadClient.KEY_SKILL_Q) + " / " + key(MyriadClient.KEY_SKILL_W)
                    + " / " + key(MyriadClient.KEY_SKILL_E) + " / " + key(MyriadClient.KEY_SKILL_R)), cx, top+34,w-20,1,JADE);
        } else if (page == Page.PAUSE) {
            a = "练习已暂停";
            b = "退出将回收临时世界";
        }
        label(g, Component.literal(a), cx, top+49,w-20,1,WHITE);
        label(g, Component.literal(b), cx, top+64,w-20,1,WHITE);
        label(g, Component.literal(TrialClient.warning), cx, top+155,w-20,1,0xffffa674);
        super.extractRenderState(g,x,y,dt);
    }
}
