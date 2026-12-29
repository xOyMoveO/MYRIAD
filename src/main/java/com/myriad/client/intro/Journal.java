package com.myriad.client.intro;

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
    private String status="本地荣誉 · 无竞技权限";
    private boolean tools;

    Journal(Screen parent) { super(Component.literal("试炼档案")); this.parent=parent; }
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
            var choices=List.of("导出","导入","恢复备份","重置断点","重置成绩","重置荣誉","恢复询问","重置进度","返回");
            for (int i=0;i<choices.size();i++) {
                String label=choices.get(i);
                button(left+i%3*(third+4),top+47+i/3*22,third,label,()->change(label));
            }
            return;
        }
        try {
            var p=TrialClient.profile().read();
            rows.add("天刑 "+mark(p.completed)+"   落霞 "+mark(p.practised.contains("intro.sunset"))+
                    "   青萝 "+mark(p.practised.contains("intro.dew")));
            for(int i=0;i<RecordBook.REWARDS.size();i++)
                rows.add(mark(p.book.badges.contains(i))+"  "+RecordBook.REWARDS.get(i)+"  ·  "+RecordBook.RULES.get(i));
            p.book.records.forEach((key,history)->{
                String[] k=key.split("/");
                String name=Exercise.all().get(k[0]).title();
                String role=Component.translatable(com.myriad.character.CharacterType.byId(k[1]).nameKey()).getString();
                var best=history.best;
                rows.add(name+" · "+role+" · "+k[2]+(k[4].equals("assist")?" 辅助":"")+" · "
                        +RecordBook.grade(best.score())+" "+best.score()+" 分");
                rows.add("尝试 "+history.attempts+" · 最快 "+history.fastest/20.+" 秒 · 连续 "+history.longest+" · 首次满分 "+history.firstPerfect);
                rows.add("近期 "+history.recent.stream().map(r->String.valueOf(r.score())).collect(java.util.stream.Collectors.joining("  ")));
            });
        } catch (Exception ex) { status="档案读取失败，原文件已保留"; }
        int last=Math.max(0,(rows.size()-1)/count);
        page=Math.min(last,page);
        button(left,foot,third,"上一页",()->{ page=Math.max(0,page-1); rebuildWidgets(); });
        if (minecraft.level==null) button(left+third+4,foot,third,"档案管理",()->{ tools=true; rebuildWidgets(); });
        else button(left+third+4,foot,third,"返回",this::onClose);
        button(left+2*(third+4),foot,third,"下一页",()->{ page=Math.min(last,page+1); rebuildWidgets(); });
    }
    private static String mark(boolean value) { return value?"已获":"待达成"; }

    private void change(String name) {
        if (name.equals("返回")) { tools=false; rebuildWidgets(); return; }
        try {
            var store=TrialClient.profile();
            if (name.equals("导出")) { store.exportProfile(); status="已写入身份目录 export.json"; return; }
            var next=switch(name) {
                case "导入","恢复备份" -> store.preview(name.equals("恢复备份"));
                case "重置进度" -> new TrialStore.Progress();
                default -> store.read();
            };
            switch(name) {
                case "重置断点" -> { next.checkpoint=""; next.checkpoints.clear(); }
                case "重置成绩" -> next.book.records.clear();
                case "重置荣誉" -> next.book.badges.clear();
                case "恢复询问" -> { next.offers=0; next.skipped=false; next.started=false; }
            }
            var current=store.read();
            String changes="记录 "+current.book.records.size()+" → "+next.book.records.size()+" · 荣誉 "
                    +current.book.badges.size()+" → "+next.book.badges.size()+"。覆盖前将备份当前档案。";
            minecraft.gui.setScreen(new ConfirmScreen(yes->{
                if (yes) {
                    try { store.replace(next); status="已保存，原档案可从备份恢复"; }
                    catch (Exception ex) { status="保存失败，请检查目录权限"; }
                }
                minecraft.gui.setScreen(this);
            },Component.literal("确认"+name+"？"),Component.literal(changes)));
        } catch (Exception ex) { status="操作失败，请检查 import.json、版本和内容"; }
    }

    @Override public void onClose() { if (tools) change("返回"); else minecraft.gui.setScreen(parent); }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt) {
        scene(g,"title",width,height);
        panel(g,left-10,top,w+20,Math.max(151,76+count*13));
        label(g,title,width/2,top+14,w,1.2f,GOLD);
        label(g,Component.literal(status+" · Esc 返回"),width/2,top+28,w,1,JADE);
        if (!tools) for(int i=0;i<count && i+page*count<rows.size();i++)
            label(g,Component.literal(rows.get(i+page*count)),width/2,top+44+i*13,w,1,WHITE);
        else label(g,Component.literal("导入读取本机身份目录中的 import.json"),width/2,top+128,w,1,WHITE);
        super.extractRenderState(g,x,y,dt);
    }
}
