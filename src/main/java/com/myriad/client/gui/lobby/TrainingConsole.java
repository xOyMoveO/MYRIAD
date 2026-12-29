package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.polish.*;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

public final class TrainingConsole extends PanelScreen {
    private final Screen parent;
    private final boolean quick;
    private int tab,x,y,w,h,row,body,span,preset,behavior,ability,formation,motion,flags;
    private int hp=1200,armor=20,mr=20,count=1,gap=2,level=1;
    private boolean friendly,confirm;
    private QueueStrip strip;
    private String summary="";
    private final Object connection;
    public TrainingConsole(Screen parent,boolean quick){
        super(t("title"),PanelAudio.Scene.TRAINING);
        this.parent=parent;this.quick=quick;connection=minecraft.getConnection();
        if(ClientDataHolder.get()!=null)level=ClientDataHolder.get().level();
    }
    static Component t(String k,Object... args){return Component.translatable("myriad.lab."+k,args);}
    static Component old(String k){return Component.translatable("screen.myriad.train."+k);}
    public static boolean available(){
        var s=LobbyClient.snapshot();
        var mc=Minecraft.getInstance();
        return s!=null&&s.training()&&!s.participant()&&mc.level!=null&&mc.level.dimension().equals(TrainingGroundMap.KEY);
    }
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    private boolean valid(){return available()&&minecraft.getConnection()==connection&&minecraft.gui.screen()==this;}
    private void send(String action,boolean flag){
        if(!valid())return;
        Packets.sendToServer(new NetworkSetup.TrainActionPayload(action,flag));
        if(quick)onClose();
    }
    private void practice(String value){
        if(valid())LobbyClient.send("practice",value);
    }
    private String status(){
        return ClientDataHolder.characterId()+":"+ClientDataHolder.noMana()+":"+ClientDataHolder.noCooldown()+":"
                +ClientDataHolder.noGoldCost()+":"+(LobbyClient.snapshot()!=null && LobbyClient.snapshot().sparring());
    }
    @Override public void tick(){
        if(!valid()){minecraft.gui.setScreen(null);return;}
        if(strip!=null)strip.refresh();
        if(!summary.equals(status())){confirm=false;rebuildWidgets();}
    }
    private int cy(int n){return y+34+n*row;}
    private void button(String id,int n,Component name,Runnable press){
        place(id,ui.button(body,cy(n),span,row-3,name,Kind.SECONDARY,press));
    }
    private void drop(String id,int n,int size,int selected,IntConsumer update){
        place(id,ui.dropdown(body,cy(n),span,row-3,IntStream.range(0,size).mapToObj(i->t(id+i)).toList(),selected,update));
    }
    private void slider(String id,int n,int min,int max,int step,int current,IntConsumer update){
        place(id,ui.slider(body,cy(n),span,row-3,t(id),min,max,step,current,v->t(id).copy().append(" "+v),update));
    }
    private void toggle(String id,int n,boolean value){
        place(id,ui.toggle(body,cy(n),span,row-3,old(id),value,v->send(id,v)));
    }
    private void pair(int n,String a,String b,Runnable first,Runnable second){
        int half=(span-4)/2;
        place(a,ui.button(body,cy(n),half,row-3,t(a),Kind.SECONDARY,first));
        place(b,ui.button(body+half+4,cy(n),half,row-3,t(b),Kind.SECONDARY,second));
    }
    @Override protected void buildPanel(){
        summary=status();
        w=Math.min(quick?220:558,width-16);h=Math.min(quick?159:346,height-12);x=(width-w)/2;y=(height-h)/2;
        if(quick){
            for(int i=0;i<5;i++){
                String k=List.of("health","mana","refresh","dummy","clear_owned_dummies").get(i);
                place(k,ui.button(x+8,y+25+25*i,w-16,22,old(k),Kind.SECONDARY,()->send(k,true)));
            }
            return;
        }
        int rail=Math.clamp(w/4,73,126);
        body=x+rail+11;span=w-rail-20;row=(h-68)/9;
        strip=place("queue",new QueueStrip(x+w-9,y+6,Math.min(160,w/2),18));
        for(int i=0;i<7;i++){
            int index=i;
            place("tab"+i,ui.button(x+8,cy(i),rail-4,row-3,t("tab"+i),Kind.TAB,()->{
                tab=index;confirm=false;rebuildWidgets();
            }).selected(i==tab));
        }
        place("legacy",ui.button(x+8,cy(7),rail-4,row-3,t("more"),Kind.SECONDARY,
                ()->minecraft.gui.setScreen(new TrainScreen(this))));
        place("close",ui.button(x+8,cy(8),rail-4,row-3,Component.translatable("gui.back"),Kind.SECONDARY,this::onClose));
        switch(tab){
            case 0->{
                button("choose",0,old("choose"),()->minecraft.gui.setScreen(new CharacterSelectScreen(this,false)));
                button("archive",1,Component.translatable("lobby.myriad.guide"),()->minecraft.gui.setScreen(new HeroArchiveScreen(this)));
                slider("level",2,1,20,1,level,v->level=v);
                button("apply",3,old("apply"),()->send("level:"+level,true));
                pair(4,"guardian","destruction",()->send("faction_guardian",true),()->send("faction_destruction",true));
                String role=ClientDataHolder.characterId();
                var journal=HeroJournal.get();
                var plan=journal.plan(role,journal.active(role));
                if(plan!=null&&FirstGroupSkills.active(role)){
                    button("plan",5,t(confirm?"confirmPlan":"applyPlan",plan.name()),()->{
                        if(!confirm){confirm=true;rebuildWidgets();return;}
                        var indices=new StringBuilder();
                        for(String id:HeroPlans.route(role,plan))indices.append(FirstGroupSkills.byId(id).index());
                        practice("plan,"+role+","+indices);confirm=false;rebuildWidgets();
                    });
                }
                button("presets",6,t("presets"),()->{tab=6;rebuildWidgets();});
            }
            case 1->{
                button("gold",0,old("gold"),()->send("gold",true));
                toggle("nogold",1,ClientDataHolder.noGoldCost());
                toggle("nomana",2,ClientDataHolder.noMana());
                button("mana",3,old("mana"),()->send("mana",true));
                button("health",4,old("health"),()->send("health",true));
            }
            case 2->{
                toggle("nocooldown",0,ClientDataHolder.noCooldown());
                button("reset",1,old("reset_skills"),()->send("reset_skills",true));
                button("refresh",2,old("refresh"),()->send("refresh",true));
                button("hub",3,t("hub"),()->minecraft.gui.setScreen(new com.myriad.client.gui.choice.FirstGroupScreen(true)));
            }
            case 3->{
                int third=span/3;
                for(int i=0;i<3;i++){
                    int k=i;
                    place("type"+k,ui.button(body+third*i,cy(0),third-2,row-3,t("type"+i),Kind.TAB,()->{
                        hp=new int[]{1200,2500,5000}[k];armor=mr=new int[]{20,60,120}[k];rebuildWidgets();
                    }));
                }
                slider("hp",1,100,10000,100,hp,v->hp=v);
                slider("armor",2,0,1000,10,armor,v->armor=v);
                slider("mr",3,0,1000,10,mr,v->mr=v);
                slider("count",4,1,10,1,count,v->count=v);
                slider("gap",5,1,4,1,gap,v->gap=v);
                int half=span/2;
                place("formation",ui.dropdown(body,cy(6),half-2,row-3,List.of(t("line"),t("file"),t("wedge")),formation,i->formation=i));
                place("motion",ui.dropdown(body+half,cy(6),half-2,row-3,List.of(t("still"),t("patrol"),t("orbit")),motion,i->motion=i));
                place("flags",ui.dropdown(body,cy(7),half-2,row-3,List.of(t("cycle"),t("lock"),t("regen")),flags,i->flags=i));
                place("friendly",ui.toggle(body+half,cy(7),half-2,row-3,t("friendly"),friendly,v->friendly=v));
                pair(8,"spawn","clear",()->practice("dummy,"+hp+","+armor+","+mr+","+(friendly?1:0)+","+count+","+gap+","+formation+","+motion+","+flags),
                        ()->send("clear_owned_dummies",true));
            }
            case 4->{
                drop("behavior",0,7,behavior,i->behavior=i);
                place("ability",ui.dropdown(body,cy(1),span,row-3,IntStream.of(2,3,4,6)
                        .mapToObj(i->Component.literal(HeroPlans.skill("tianxing",i))).toList(),ability,i->ability=i));
                pair(2,"start","stop",()->practice("bot,"+behavior+","+ability),()->practice("stop"));
                toggle("sparring",3,LobbyClient.snapshot()!=null&&LobbyClient.snapshot().sparring());
            }
            case 5->{
                button("trainingStats",0,t("samples"),()->minecraft.gui.setScreen(new StudyScreen(this,true)));
                button("lessons",1,StudyScreen.t("course"),()->minecraft.gui.setScreen(new StudyScreen(this,false)));
            }
            case 6->{
                drop("preset",0,7,preset,i->{preset=i;rebuildWidgets();});
                button("applyPreset",1,t("apply"),()->practice("preset,"+preset));
            }
        }
        int cell=(w-16)/4;
        for(int i=0;i<4;i++){
            String k=List.of("restore","refresh","reset_skills","exit").get(i);
            place("fixed"+k,ui.button(x+8+cell*i,y+h-27,cell-2,20,t(k),i==3?Kind.DANGER:i==0?Kind.PRIMARY:Kind.SECONDARY,()->{
                if(k.equals("exit")){if(valid())LobbyClient.send("return","");}
                else send(k,true);
            }));
        }
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        if(!quick)art.draw(g,width,height,PageArt.Theme.TRAINING);
        panel(g,x,y,w,h);
        var data=ClientDataHolder.get();
        text(g,title.copy().append(data==null?"":"   Lv."+data.level()),x+10,y+10,quick?w-20:w/2-14,GOLD);
        if(!quick&&tab!=3){
            var note=tab==6?t("hint"+preset):tab==4?t("partnerHint"):tab==0?old("level_hint"):t("scope");
            wrapped(g,note,body,cy(tab==0?7:5),span,2*row,JADE);
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
