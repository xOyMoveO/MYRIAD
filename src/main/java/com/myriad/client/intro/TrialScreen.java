package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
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
        super(Component.literal(intro("first_realm_tutorial")));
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
                option(0, TrialClient.resume() ? intro("continue_first_realm") : intro("start_tutorial"),
                        () -> minecraft.gui.setScreen(new TrialScreen(this, Page.KEYS)));
                if (TrialClient.resume()) {
                    pair(1,0,intro("maybe_later"),this::onClose);
                    pair(1,1,intro("courses"),()->minecraft.gui.setScreen(new TrialScreen(this,Page.ROUTES)));
                } else option(1,intro("maybe_later"),this::onClose);
                option(2, intro("skip_tutorial_reopen_from_title"), () -> {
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
                pair(0,0,intro("tianxing_lightning"),()->keys("intro.thunder"));
                pair(0,1,intro("luoxia_archery"),()->keys("intro.sunset"));
                pair(1,0,intro("qingluo_protection"),()->keys("intro.dew"));
                pair(1,1,intro("chapters_and_challenges"),()->{
                    try { minecraft.gui.setScreen(new Catalogue(this)); }
                    catch (RuntimeException ex) { TrialClient.problem(ex); }
                });
                option(2,intro("trial_journal"),()->minecraft.gui.setScreen(new Journal(this)));
            }
            case HELP -> {
                pair(0,0,intro("watch_demo"),()->minecraft.gui.setScreen(new DemoScreen(this)));
                pair(0,1,intro("controls"),()->minecraft.gui.setScreen(new SkillKeyScreen(this,null)));
                pair(1,0,intro("enable_assist"),()->{
                    var v=com.myriad.game.intro.Trial.view();
                    if (v!=null && v.step()==com.myriad.game.intro.Course.Step.DRILL)
                        minecraft.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(yes->{
                            if (yes) TrialClient.action("assist");
                            else minecraft.gui.setScreen(this);
                        }, Component.literal(intro("restart_with_assist")),Component.literal(intro("this_score_will_be_recorded_separately"))));
                    else TrialClient.action("assist");
                });
                pair(1,1,intro("skip_step_no_credit"),()->TrialClient.action("skip"));
                option(2,intro("back"),this::onClose);
            }
            case KEYS -> {
                option(0, intro("enter_first_realm"), () -> TrialClient.start(this,route,hero,mode));
                boolean missing=MyriadClient.KEY_SKILL_W.isUnbound() || MyriadClient.KEY_SKILL_R.isUnbound()
                        || MyriadClient.KEY_SKILL_Q.isUnbound() || MyriadClient.KEY_SKILL_E.isUnbound();
                if ("p06".equals(route) && (MyriadClient.KEY_TACTICAL_MAP.isUnbound()
                        || MyriadClient.KEY_SIGNAL.isUnbound()
                        || com.myriad.client.input.TacticalMapKeys.warning(minecraft.options)!=null))
                    option(1, intro("review_map_and_signal_keys"), () -> minecraft.gui.setScreen(
                            new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(this, minecraft.options)));
                else option(1, missing ? intro("unbound_skills_quick_setup") : intro("quick_setup_edit_keys"),
                        () -> minecraft.gui.setScreen(new SkillKeyScreen(this, null)));
                option(2, intro("back"), this::onClose);
            }
            case PAUSE -> {
                pair(0,0,intro("resume_practice"),this::onClose);
                pair(0,1,intro("replay_guidance"),() -> { onClose(); Guide.replay(); });
                pair(1,0,intro("retry_step"),() -> TrialClient.action("reset"));
                pair(1,1,intro("demo_help"),() -> minecraft.gui.setScreen(new TrialScreen(this,Page.HELP)));
                pair(2,0,intro("restart_course"),() -> TrialClient.action("restart"));
                pair(2,1,intro("exit_to_title"),() -> minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
            }
            case RESULT -> {
                option(0,intro("return_to_title"),() -> minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
                option(1,intro("try_again"),() -> TrialClient.action("restart"));
                pair(2,0,intro("explore_area"),this::onClose);
                pair(2,1,intro("trial_journal"),()->minecraft.gui.setScreen(new Journal(this)));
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
        String a = intro("welcome_to_myriad_i_m_xingli_your"), b = intro("let_s_try_a_two_minute_trial");
        if (page == Page.KEYS) {
            a = intro("attack") + key(minecraft.options.keyAttack) + intro("hub") + key(minecraft.options.keyInventory)
                    + intro("recall") + key(MyriadClient.KEY_RECALL) + intro("belt") + key(MyriadClient.KEY_SUPPLY_POTION);
            b = intro("signal") + key(MyriadClient.KEY_SIGNAL) + intro("map") + key(MyriadClient.KEY_TACTICAL_MAP);
            label(g, Component.literal(intro("skills") + key(MyriadClient.KEY_SKILL_Q) + " / " + key(MyriadClient.KEY_SKILL_W)
                    + " / " + key(MyriadClient.KEY_SKILL_E) + " / " + key(MyriadClient.KEY_SKILL_R)), cx, top+34,w-20,1,JADE);
        } else if (page == Page.ROUTES) {
            a = intro("basics_chapters_and_challenges");
            b = intro("resume_at_the_last_checkpoint_esc_back");
        } else if (page == Page.HELP) {
            a = intro("practice_pauses_during_demos_take_over_at");
            b = intro("assist_is_scored_separately_skips_grant_no");
        } else if (page == Page.PAUSE) {
            a = intro("practice_paused");
            var v=com.myriad.game.intro.Trial.view();
            b = v!=null && !v.saved() ? intro("save_failed_retry_the_current_step") : intro("exiting_removes_the_temporary_world_saved_progress");
        } else if (page == Page.RESULT) {
            var v=com.myriad.game.intro.Trial.view();
            a = v==null || v.debug() ? intro("observation_ended_no_entry") : !v.saved() ? intro("unsaved_pause_and_retry") : intro("trial_results");
            b = v==null ? "" : v.hint();
        }
        label(g, Component.literal(a), cx, top+49,w-20,1,WHITE);
        label(g, Component.literal(b), cx, top+64,w-20,1,WHITE);
        label(g, Component.literal(TrialClient.warning), cx, top+155,w-20,1,0xffffa674);
        super.extractRenderState(g,x,y,dt);
    }
}
