package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.game.intro.*;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;

final class Journal extends Screen {
    private final Screen parent;
    private final List<String> rows=new ArrayList<>();
    private int page, top, left, w, count;
    private String status=intro("local_honors_no_competitive_perks");
    private boolean tools;

    Journal(Screen parent) { super(Component.literal(intro("trial_journal"))); this.parent=parent; }
    private void button(int x,int y,int width,String name,Runnable action) {
        addRenderableWidget(new AstralButton(x,y,width,18,Component.literal(name),false,action).material(Face.SECONDARY));
    }

    @Override protected void init() {
        w=Math.min(420,width-36);
        left=(width-w)/2;
        top=Math.max(0,height/2-102);
        count=Math.min(9,Math.max(3,(height-94)/13));
        int foot=top+46+13*count;
        int third=(w-8)/3;
        rows.clear();
        if (tools) {
            var choices=List.of("export","import","restore_backup","reset_checkpoints","reset_scores","reset_honors","restore_prompt","reset_progress","back");
            for (int i=0;i<choices.size();i++) {
                String label=choices.get(i);
                button(left+i%3*(third+4),top+47+i/3*22,third,intro(label),()->change(label));
            }
            return;
        }
        try {
            var p=TrialClient.profile().read();
            rows.add(intro("tianxing")+mark(p.completed)+intro("luoxia")+mark(p.practised.contains("intro.sunset"))+
                    intro("qingluo")+mark(p.practised.contains("intro.dew")));
            for(int i=0;i<RecordBook.REWARDS.size();i++)
                rows.add(mark(p.book.badges.contains(i))+"  "+intro(RecordBook.REWARDS.get(i))+"  ·  "+intro(RecordBook.RULES.get(i)));
            p.book.records.forEach((key,history)->{
                String[] k=key.split("/");
                String name=Exercise.all().get(k[0]).localizedTitle();
                String role=Component.translatable(com.myriad.character.CharacterType.byId(k[1]).nameKey()).getString();
                var best=history.best;
                rows.add(name+" · "+role+" · "+k[2]+(k[4].equals("assist")?intro("assisted"):"")+" · "
                        +RecordBook.displayGrade(best.score())+" "+best.score()+intro("pts"));
                rows.add(intro("attempts")+history.attempts+intro("best")+history.fastest/20.+intro("s_streak")+history.longest+intro("first_perfect")+history.firstPerfect);
                rows.add(intro("recent")+history.recent.stream().map(r->String.valueOf(r.score())).collect(java.util.stream.Collectors.joining("  ")));
            });
        } catch (Exception ex) { status=intro("read_failed_original_file_retained"); }
        int last=Math.max(0,(rows.size()-1)/count);
        page=Math.min(last,page);
        button(left,foot,third,intro("previous"),()->{ page=Math.max(0,page-1); rebuildWidgets(); });
        if (minecraft.level==null) button(left+third+4,foot,third,intro("manage_journal"),()->{ tools=true; rebuildWidgets(); });
        else button(left+third+4,foot,third,intro("back"),this::onClose);
        button(left+2*(third+4),foot,third,intro("next"),()->{ page=Math.min(last,page+1); rebuildWidgets(); });
    }
    private static String mark(boolean value) { return value?intro("earned"):intro("pending"); }

    private void change(String name) {
        if (name.equals("back")) { tools=false; rebuildWidgets(); return; }
        try {
            var store=TrialClient.profile();
            if (name.equals("export")) { store.exportProfile(); status=intro("saved_export_json_to_profile"); return; }
            var next=switch(name) {
                case "import","restore_backup" -> store.preview(name.equals("restore_backup"));
                case "reset_progress" -> new TrialStore.Progress();
                default -> store.read();
            };
            switch(name) {
                case "reset_checkpoints" -> { next.checkpoint=""; next.checkpoints.clear(); }
                case "reset_scores" -> next.book.records.clear();
                case "reset_honors" -> next.book.badges.clear();
                case "restore_prompt" -> { next.offers=0; next.skipped=false; next.started=false; }
            }
            var current=store.read();
            String changes=intro("records")+current.book.records.size()+" → "+next.book.records.size()+intro("honors")
                    +current.book.badges.size()+" → "+next.book.badges.size()+intro("current_profile_will_be_backed_up");
            minecraft.gui.setScreen(new ConfirmScreen(yes->{
                if (yes) {
                    try { store.replace(next); status=intro("saved_previous_profile_backed_up"); }
                    catch (Exception ex) { status=intro("save_failed_check_folder_permissions"); }
                }
                minecraft.gui.setScreen(this);
            },Component.translatable("myriad.intro.confirm",intro(name)),Component.literal(changes)));
        } catch (Exception ex) { status=intro("check_import_json_its_version_and_contents"); }
    }

    @Override public void onClose() { if (tools) change("back"); else minecraft.gui.setScreen(parent); }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt) {
        scene(g,"title",width,height);
        panel(g,left-10,top,w+20,Math.max(151,76+count*13));
        label(g,title,width/2,top+14,w,1.2f,GOLD);
        label(g,Component.literal(status+intro("esc_back")),width/2,top+28,w,1,JADE);
        if (!tools) for(int i=0;i<count && i+page*count<rows.size();i++)
            label(g,Component.literal(rows.get(i+page*count)),width/2,top+44+i*13,w,1,WHITE);
        else label(g,Component.literal(intro("import_reads_import_json_from_this_profile")),width/2,top+128,w,1,WHITE);
        super.extractRenderState(g,x,y,dt);
    }
}
