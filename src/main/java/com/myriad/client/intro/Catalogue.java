package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.character.CharacterType;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.game.intro.Exercise;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;

final class Catalogue extends Screen {
    private final Screen parent;
    private final List<Exercise> courses=List.copyOf(Exercise.all().values());
    private final CharacterType[] heroes=CharacterType.playableValues();
    private int start, hero, top, left, w;
    private Exercise.Mode mode=Exercise.Mode.STANDARD;
    private Exercise selection;

    Catalogue(Screen parent) { super(Component.literal(intro("course_selection"))); this.parent=parent; }
    private void add(int column,int row,String name,Runnable action) {
        int size=(w-6)/2;
        addRenderableWidget(new AstralButton(left+column*(size+6),top+36+row*23,size,20,Component.literal(name),false,action).material(Face.SECONDARY));
    }
    @Override protected void init() {
        w=Math.min(width-42,350);
        left=(width-w)/2;
        top=Math.max(0,height/2-85);
        if (selection==null) {
            for (int i=0;i<8;i++) {
                var card=courses.get(start+i);
                add(i%2,i/2,card.id().toUpperCase(java.util.Locale.ROOT)+"  "+card.localizedTitle(),()->{
                    selection=card;
                    hero=List.of(heroes).indexOf(CharacterType.byId(card.hero()));
                    rebuildWidgets();
                });
            }
            add(0,4,start==0?intro("view_8_challenges"):intro("view_8_chapters"),()->{ start=8-start; rebuildWidgets(); });
            add(1,4,intro("back"),this::onClose);
        } else {
            var role=heroes[hero];
            var choose = addRenderableWidget(Dropdown.panelButton(left, top + 82, (w - 6) / 2, 20,
                    Component.literal(selection.fixedHero() ? intro("fixed") : intro("switch")).append(Component.translatable(role.nameKey())),
                    heroes.length, hero, i -> Component.translatable(heroes[i].nameKey()),
                    i -> { hero = i; rebuildWidgets(); }));
            choose.active = !selection.fixedHero();
            add(1,2,intro("mode")+List.of(intro("guided"),intro("standard"),intro("challenge")).get(mode.ordinal()),()->{
                mode=Exercise.Mode.values()[(mode.ordinal()+1)%3]; rebuildWidgets();
            });
            add(0,4,intro("review_keys"),()->minecraft.gui.setScreen(new TrialScreen(this,selection.id(),role.getId(),mode)));
            add(1,4,intro("back"),this::onClose);
        }
    }
    @Override public void onClose() {
        if (selection!=null) { selection=null; rebuildWidgets(); }
        else minecraft.gui.setScreen(parent);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt) {
        scene(g,"title",width,height);
        panel(g,left-12,top,w+24,164);
        label(g,selection==null?title:Component.literal(selection.localizedTitle()),width/2,top+18,w,1.25f,GOLD);
        if (selection!=null) {
            for (int i=0;i<selection.goals().size();i++) label(g,Component.literal(TrialClient.keys(selection.goal(i))),
                    width/2,top+38+i*15,w,1,WHITE);
            String rule=selection.id().equals("p06")?intro("warm_up_then_lead_across_lanes_30")
                    :selection.challenge()?intro("5_pts_each_missing_a_required_goal"):intro("pass_all_three_steps_retry_after_a");
            label(g,Component.literal(rule),width/2,top+114,w,1,JADE);
        }
        super.extractRenderState(g,x,y,dt);
    }
}
