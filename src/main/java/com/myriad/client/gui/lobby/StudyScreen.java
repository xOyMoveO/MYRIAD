package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.*;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import com.myriad.network.payload.PracticeReport;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** The client persists chapter choices only. Training events and sample records come from the owner channel. */
public final class StudyScreen extends PanelScreen {
    private static PracticeReport a,b;
    private static long sequence;
    private final boolean stats;
    private final Screen parent;
    private final Path file;
    private PracticeReport live;
    private long waiting,requestedAt;
    private int x,y,w,h,chapter,experience=-1,done,skipped,page,frames;
    private boolean readOnly,showDemo,error;
    static Component t(String k,Object... args){return Component.translatable("myriad.study."+k,args);}
    public StudyScreen(Screen parent,boolean stats){
        super(t(stats?"stats":"course"),PanelAudio.Scene.TRAINING);
        this.parent=parent;this.stats=stats;
        file=minecraft.gameDirectory.toPath().resolve("config/myriad-lessons/"+minecraft.getUser().getProfileId()+".txt");
        if(Files.exists(file))try{
            if(Files.size(file)>100)throw new IOException();
            String raw=Files.readString(file);
            if(!raw.matches("1 [0-2] [0-6] [0-9]{1,3} [0-9]{1,3}"))throw new IOException();
            var fields=raw.split(" ");
            experience=Integer.parseInt(fields[1]);chapter=Integer.parseInt(fields[2]);
            done=Integer.parseInt(fields[3]);skipped=Integer.parseInt(fields[4]);
            if((done|skipped)>127)throw new IOException();
        }catch(IOException|RuntimeException ex){readOnly=true;experience=-1;done=skipped=0;}
    }
    private void persist(){
        if(experience<0||readOnly)return;
        try{
            Files.createDirectories(file.getParent());
            Path temp=Files.createTempFile(file.getParent(),"study",".tmp");
            try{
                Files.writeString(temp,"1 "+experience+" "+chapter+" "+done+" "+skipped);
                Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(temp);}
        }catch(IOException ex){readOnly=true;}
    }
    public static void clear(){a=b=null;}
    private void query(String op){
        if(!TrainingConsole.available())return;
        waiting=++sequence;requestedAt=MenuMotion.nowMs();
        Packets.sendToServer(new LobbyNetworking.Action("practice_stats",op,waiting));
    }
    public static void receive(PracticeReport r){
        if(!(Minecraft.getInstance().gui.screen() instanceof StudyScreen s)||!TrainingConsole.available()
                ||r.request()!=s.waiting)return;
        s.waiting=0;s.error=false;
        if(s.live!=null&&s.live.session()!=r.session())s.page=0;
        s.live=r;
        if(!s.stats&&r.chapter()==s.chapter&&r.complete()&&(s.done&(1<<s.chapter))==0){
            s.done|=1<<s.chapter;s.skipped&=~(1<<s.chapter);s.persist();
        }
        s.rebuildWidgets();
    }
    @Override public void tick(){
        var state=LobbyClient.snapshot();
        if(state==null||state.participant()||stats&&!TrainingConsole.available()){minecraft.gui.setScreen(null);return;}
        if(waiting!=0&&MenuMotion.nowMs()-requestedAt>3000){waiting=0;error=true;}
        if(TrainingConsole.available()&&waiting==0&&frames++%30==0)query("read");
    }
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    private com.myriad.client.gui.polish.PolishButton button(String id,int x,int y,int w,Component label,Runnable action){
        return place(id,ui.button(x,y,w,19,label,Kind.SECONDARY,action));
    }
    @Override protected void buildPanel(){
        boolean empty = stats && !sample() && a == null && b == null;
        boolean start = !stats && experience < 0;
        w=Math.min(start || empty ? 414 : 578,width-16);
        h=Math.min(start ? 190 : empty ? 135 : 336,height-12);x=(width-w)/2;y=(height-h)/2;
        button("close",x+w-70,y+5,62,Component.translatable("gui.back"),this::onClose);
        if(stats){statsButtons();return;}
        if(experience<0){
            for(int i=0;i<3;i++){
                int n=i;
                button("choice"+i,x+12,y+68+28*i,w-24,t("experience"+i),()->{
                    experience=n;chapter=new int[]{0,2,6}[n];persist();rebuildWidgets();
                });
            }
            button("skip",x+12,y+h-34,w-24,Component.translatable("myriad.ui.later"), this::onClose);
            return;
        }
        int rail=Math.min(142,w/3),cx=x+rail+14,span=w-rail-24;
        for(int i=0;i<7;i++){
            int n=i;
            String mark=(done&(1<<i))!=0?"✓ ":(skipped&(1<<i))!=0?"– ":"";
            place("chapter"+i,ui.button(x+8,y+31+i*((h-45)/7),rail,(h-45)/7-3,
                    Component.literal(mark+(i+1)+"  ").append(t("name"+i)),Kind.TAB,()->{
                chapter=n;showDemo=false;persist();rebuildWidgets();
            }).selected(i==chapter));
        }
        int bar=y+h-56,half=(span-4)/2;
        boolean active=live!=null&&live.chapter()==chapter;
        if(active&&(chapter==4||chapter==5)){
            for(int i=0;i<3;i++){
                int k=i;
                button("step"+i,cx+i*(span/3),bar-24,span/3-2,t("step"+chapter+i),()->query("step"+chapter+k));
            }
        }
        button("demo",cx,bar,half,t(showDemo?"goal":"demo"),()->{showDemo=!showDemo;rebuildWidgets();});
        button("start",cx+half+4,bar,half,t(!TrainingConsole.available()?"enter":active?"retry":"start"),()->{
            if(!TrainingConsole.available()){
                persist();LobbyClient.send("train","");minecraft.gui.setScreen(parent);
            }else{
                done&=~(1<<chapter);skipped&=~(1<<chapter);persist();
                query("start"+chapter);
            }
        });
        button("skip",cx,bar+23,half,t("skip"),()->{
            if(active)query("leave");
            if((done&(1<<chapter))==0)skipped|=1<<chapter;
            chapter=(chapter+1)%7;persist();rebuildWidgets();
        });
        button("world",cx+half+4,bar+23,half,t("practice"),()->minecraft.gui.setScreen(null));
    }
    private boolean sample() { return live != null && !live.conditions().isEmpty(); }
    private void statsButtons(){
        int n=(w-20)/5;
        for(int i=0;i<5;i++){
            int index=i;
            place("chart"+i,ui.button(x+10+n*i,y+31,n-2,19,t("view"+i),Kind.TAB,
                    ()->{page=index;rebuildWidgets();})).selected(i==page);
        }
        int bw=(w-22)/3;
        button("a",x+8,y+h-28,bw,t("save","A"),()->{if(sample()){a=live;page=1;rebuildWidgets();}}).active=sample();
        button("b",x+11+bw,y+h-28,bw,t("save","B"),()->{if(sample()){b=live;page=2;rebuildWidgets();}}).active=sample();
        button("reset",x+14+2*bw,y+h-28,bw,t("clear"),()->{page=0;query("reset");}).active=sample();
    }
    static String number(double n){return String.format(Locale.ROOT,"%.2f",n);}
    static String ratio(double n,double d){return d<=0?"—":number(n/d);}
    private Component report(){
        var r=page==1?a:page==2?b:live;
        if(page==3){
            if(a==null||b==null)return t("missing");
            boolean comparable=a.conditions().equals(b.conditions())&&a.ticks()==b.ticks()&&!a.mixed()&&!b.mixed();
            return t(comparable?"similar":"different").copy().append("\n\n")
                    .append(t("delta",number(a.health()),number(b.health()),comparable&&a.health()>0?
                            number(100*(b.health()-a.health())/a.health())+"%":"—")).append("\nA  "+number(a.ticks()/20d)+"s · "+a.conditions()+"\nB  "+number(b.ticks()/20d)+"s · "+b.conditions());
        }
        if(r==null)return t("missing");
        if(page==4){
            var lines=Component.empty();
            for(var part:r.sources()){
                var name=part.skill().isBlank()?t("basic"):Component.translatableWithFallback("skill.myriad."+part.skill(),part.skill());
                lines.append(name).append(" · ").append(t("type"+Math.clamp(part.type(),-1,3))).append("   "+number(part.total())+"\n");
            }
            return r.sources().isEmpty()?t("empty"):lines;
        }
        if(r.conditions().isEmpty())return com.myriad.character.FirstGroupSkills.active(com.myriad.client.ClientDataHolder.characterId())
                ? Component.translatable("myriad.ui.sample") : t("empty");
        return t("data",number(r.ticks()/20d),number(r.health()),number(r.shield()),number(r.overflow()),
                ratio(20*r.health(),r.ticks()),number(r.peak()),number(r.largest()),r.hits(),r.critical(),
                number(r.incoming()),number(r.healing()),number(r.controlled()/20d),number(r.mana()),ratio(r.health(),r.mana()))
                .copy().append("\n\n").append(t(r.mixed()?"mixed":"conditions")).append(" "+r.conditions());
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.TRAINING);panel(g,x,y,w,h);
        text(g,title.copy().append(done==127?"  ✦":""),x+10,y+10,w-95,GOLD);
        if(stats)wrapped(g,report(),x+12,y+59,w-24,h-92,TEXT);
        else if(experience<0)wrapped(g,t("intro"),x+12,y+34,w-24,30,JADE);
        else{
            int rail=Math.min(142,w/3),cx=x+rail+14,span=w-rail-24;
            boolean active=live!=null&&live.chapter()==chapter;
            text(g,t("name"+chapter),cx,y+38,span,GOLD);
            wrapped(g,t((showDemo?"demo":"goal")+chapter),cx,y+57,span,h-166,TEXT);
            var status=active?t(live.complete()?"done":"active",live.progress()):t("resume");
            wrapped(g,status,cx,y+h-106,span,24,JADE);
        }
        if(readOnly||error)text(g,t("error"),x+80,y+10,w-160,DANGER);
        super.extractRenderState(g,mx,my,dt);
    }
}
