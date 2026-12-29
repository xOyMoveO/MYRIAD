package com.myriad.client.intro;

import com.myriad.MyriadClient;
import com.myriad.client.gui.SkillKeyScreen;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;

public final class TrialScreen extends Screen {
    enum Page { WELCOME, KEYS, PAUSE, RESULT, ROUTES, HELP }
    private final Screen parent;
    private final Page page;
    private int top, span;
    private String route,hero;
    private com.myriad.game.intro.Exercise.Mode mode;
    TrialScreen(Screen parent,String route,String hero,com.myriad.game.intro.Exercise.Mode mode) {
        this(parent,Page.KEYS);
        this.route=route;
        this.hero=hero;
        this.mode=mode;
    }

    TrialScreen(Screen parent, Page page) {
        super(Component.literal("万象初境 · 新手教学"));
        this.parent = parent;
        this.page = page;
    }

    private void option(int row, String label, Runnable action) {
        addRenderableWidget(new AstralButton((width-span)/2, top+82+22*row, span, 20,
                Component.literal(label), row == 0, action).material(row==0 ? Face.PRIMARY : Face.SECONDARY));
    }

    private void pair(int row, int side,String label,Runnable action) {
        int w=(span-4)/2;
        addRenderableWidget(new AstralButton((width-span)/2+side*(w+4),top+82+22*row,w,20,
                Component.literal(label),false,action).material(Face.SECONDARY));
    }

    private void keys(String choice) {
        var next=new TrialScreen(this,Page.KEYS);
        next.route=choice;
        minecraft.gui.setScreen(next);
    }

    @Override protected void init() {
        top = Math.max(1, (height-166)/2);
        span = Math.min(218, width-36);
        switch (page) {
            case WELCOME -> {
                option(0, TrialClient.resume() ? "继续初境" : "开始新手教程",
                        () -> minecraft.gui.setScreen(new TrialScreen(this, Page.KEYS)));
                if (TrialClient.resume()) {
                    pair(1,0,"稍后再说",this::onClose);
                    pair(1,1,"课程选择",()->minecraft.gui.setScreen(new TrialScreen(this,Page.ROUTES)));
                } else option(1,"稍后再说",this::onClose);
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
            case ROUTES -> {
                pair(0,0,"天刑 · 唤雷",()->keys("intro.thunder"));
                pair(0,1,"落霞 · 射击",()->keys("intro.sunset"));
                pair(1,0,"青萝 · 保护",()->keys("intro.dew"));
                pair(1,1,"进阶与专项",()->{
                    try { minecraft.gui.setScreen(new Catalogue(this)); }
                    catch (RuntimeException ex) { TrialClient.problem(ex); }
                });
                option(2,"试炼档案",()->minecraft.gui.setScreen(new Journal(this)));
            }
            case HELP -> {
                pair(0,0,"观看示范",()->minecraft.gui.setScreen(new DemoScreen(this)));
                pair(0,1,"操作设置",()->minecraft.gui.setScreen(new SkillKeyScreen(this,null)));
                pair(1,0,"降低压力",()->{
                    var v=com.myriad.game.intro.Trial.view();
                    if (v!=null && v.step()==com.myriad.game.intro.Course.Step.DRILL)
                        minecraft.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(yes->{
                            if (yes) TrialClient.action("assist");
                            else minecraft.gui.setScreen(this);
                        }, Component.literal("以辅助模式重开本轮？"),Component.literal("本轮成绩将单独记录。")));
                    else TrialClient.action("assist");
                });
                pair(1,1,"跳步 · 不计分",()->TrialClient.action("skip"));
                option(2,"返回",this::onClose);
            }
            case KEYS -> {
                option(0, "确认并进入初境", () -> TrialClient.start(this,route,hero,mode));
                boolean missing=MyriadClient.KEY_SKILL_W.isUnbound() || MyriadClient.KEY_SKILL_R.isUnbound()
                        || MyriadClient.KEY_SKILL_Q.isUnbound() || MyriadClient.KEY_SKILL_E.isUnbound();
                if ("p06".equals(route) && (MyriadClient.KEY_TACTICAL_MAP.isUnbound()
                        || MyriadClient.KEY_SIGNAL.isUnbound()
                        || com.myriad.client.input.TacticalMapKeys.warning(minecraft.options)!=null))
                    option(1, "检查地图与信号按键", () -> minecraft.gui.setScreen(
                            new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(this, minecraft.options)));
                else option(1, missing ? "有技能未绑定 · 快捷绑键" : "快捷绑定技能 / 修改按键",
                        () -> minecraft.gui.setScreen(new SkillKeyScreen(this, null)));
                option(2, "返回", this::onClose);
            }
            case PAUSE -> {
                pair(0,0,"继续练习",this::onClose);
                pair(0,1,"重播指引",() -> { onClose(); Guide.replay(); });
                pair(1,0,"重试当前段",() -> TrialClient.action("reset"));
                pair(1,1,"示范 / 帮助",() -> minecraft.gui.setScreen(new TrialScreen(this,Page.HELP)));
                pair(2,0,"从头重练",() -> TrialClient.action("restart"));
                pair(2,1,"退出初境",() -> minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
            }
            case RESULT -> {
                option(0,"返回主菜单",() -> minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
                option(1,"重新练习",() -> TrialClient.action("restart"));
                pair(2,0,"查看场地",this::onClose);
                pair(2,1,"试炼档案",()->minecraft.gui.setScreen(new Journal(this)));
            }
        }
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    private String key(KeyMapping mapping) { return mapping.getTranslatedKeyMessage().getString(); }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float dt) {
        if (page == Page.KEYS || page==Page.WELCOME) scene(g, "title", width, height);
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
        } else if (page == Page.ROUTES) {
            a = "基础、进阶与专项";
            b = "按上次完成的步骤继续 · Esc 返回";
        } else if (page == Page.HELP) {
            a = "示范时暂停实战，可随时接管";
            b = "降低压力单独记录，跳步不写入完成";
        } else if (page == Page.PAUSE) {
            a = "练习已暂停";
            var v=com.myriad.game.intro.Trial.view();
            b = v!=null && !v.saved() ? "保存失败，请选择重试当前段" : "退出将回收临时世界";
        } else if (page == Page.RESULT) {
            var v=com.myriad.game.intro.Trial.view();
            a = v==null || v.debug() ? "观摩结束 · 不计入档案" : !v.saved() ? "未保存 · 暂停后重试" : "试炼结算";
            b = v==null ? "" : v.hint();
        }
        label(g, Component.literal(a), cx, top+49,w-20,1,WHITE);
        label(g, Component.literal(b), cx, top+64,w-20,1,WHITE);
        label(g, Component.literal(TrialClient.warning), cx, top+155,w-20,1,0xffffa674);
        super.extractRenderState(g,x,y,dt);
    }
}
