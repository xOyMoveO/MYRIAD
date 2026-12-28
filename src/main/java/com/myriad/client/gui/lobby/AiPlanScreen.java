package com.myriad.client.gui.lobby;

import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;
import static com.myriad.client.gui.lobby.AiLobbyScreen.ai;

/** Saving, copying and deleting never send lobby actions. */
final class AiPlanScreen extends PanelScreen {
    private final AiLobbyScreen parent;
    private final AiPlans plans;
    private String name = "", confirmation = "", status = "";
    private int selected, left, top, span;

    AiPlanScreen(AiLobbyScreen parent) {
        super(ai("plans"), PanelAudio.Scene.AI);
        this.parent = parent;
        var mc = Minecraft.getInstance();
        plans = new AiPlans(mc.gameDirectory.toPath().resolve("config/myriad-ai-" + mc.getUser().getProfileId() + ".json"));
        select(0);
    }
    private void select(int i) {
        selected = i;
        name = i < plans.items().size() ? plans.items().get(i).name() : "";
        confirmation = status = "";
    }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override protected void buildPanel() {
        span=Math.min(width-24,360); left=(width-span)/2; top=(height-190)/2;
        var choices=new ArrayList<Component>();
        for(var plan:plans.items()) choices.add(Component.literal((choices.size()+1)+"  ·  "+plan.name()));
        if(choices.size()<AiPlans.LIMIT) choices.add(ai("new_plan"));
        int x=left+12, w=span-24, half=(w-6)/2;
        place("plan",ui.dropdown(x,top+33,w,20,choices,selected,i->{select(i);rebuildWidgets();}));
        var field=place("name",ui.search(x,top+59,w,20,ai("plan_name"),name,s->{name=s;confirmation="";}));
        field.setMaxLength(32);
        boolean exists=selected<plans.items().size();
        place("apply",ui.button(x,top+85,half,20,ai("apply"),Kind.PRIMARY,()->{
            if(parent.load(plans.items().get(selected))) onClose();
            else status="bad_plan";
        })).active=exists;
        place("save",ui.button(x+half+6,top+85,half,20,ai(exists?"overwrite":"save"),Kind.SECONDARY,
                ()->change("save",selected,parent.plan(name.strip())))).active=!plans.damaged();
        place("copy",ui.button(x,top+111,half,20,ai("copy"),Kind.SECONDARY,()-> {
            var source=plans.items().get(selected);
            change("copy",plans.items().size(),new AiPlans.Plan(name.strip(),source.split(),source.config()));
        })).active=exists && plans.items().size()<AiPlans.LIMIT;
        place("delete",ui.button(x+half+6,top+111,half,20,ai("delete"),Kind.DANGER,
                ()->change("delete",selected,null))).active=exists;
        place("back",ui.button(x,top+158,w,20,Component.translatable("gui.back"),Kind.SECONDARY,this::onClose));
    }
    private void change(String action,int index,AiPlans.Plan plan) {
        if(index<plans.items().size() && !confirmation.equals(action)) {
            confirmation=action;
            status="confirm_"+action;
            return;
        }
        confirmation="";
        if(!plans.change(index,plan)){status="save_error";return;}
        select(Math.clamp(index,0,Math.max(0,plans.items().size()-1)));
        status="saved";
        PanelAudio.play(PanelAudio.Cue.SAVE);
        rebuildWidgets();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.AI);
        panel(g,left,top,span,190);
        text(g,title.copy().append("   "+plans.items().size()+" / 10"),left+12,top+12,span-24,GOLD);
        String tip = plans.damaged()?"bad_plan":status;
        if(!tip.isEmpty()) text(g,ai(tip),left+12,top+140,span-24,tip.equals("saved")?JADE:DANGER);
        super.extractRenderState(g,mx,my,dt);
    }
}
