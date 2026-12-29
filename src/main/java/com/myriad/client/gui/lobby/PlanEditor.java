package com.myriad.client.gui.lobby;

import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.lobby.HeroJournal.Plan;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.HeroPlans.*;
import static com.myriad.client.gui.polish.PolishDraw.*;

final class PlanEditor extends PanelScreen {
    private final HeroArchiveScreen parent;
    private final HeroJournal journal=HeroJournal.get();
    private final String hero;
    private int source,target,branches,first,second,special,item,order,x,y,w,h,row;
    private String name,notes,code="",message="";
    private Plan armed;
    private boolean star,makeDefault;
    PlanEditor(HeroArchiveScreen parent,String hero,int slot,Plan draft){
        super(t("editor"),PanelAudio.Scene.ARCHIVE);
        this.parent=parent;this.hero=hero;source=target=slot;load(draft);
    }
    private void load(Plan p){
        name=p.name();notes=p.memo();branches=p.branches();first=p.attribute();second=p.secondary();
        special=p.spec();item=p.supply();order=p.order();star=p.starred();armed=null;
    }
    private Plan draft(){return new Plan(name.strip(),branches,first,second,special,item,order,notes,star);}
    private void change(){message="";armed=null;rebuildWidgets();}
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    private void save(){
        Plan p=draft();
        if(!p.valid()){message="bad";return;}
        if(journal.plan(hero,target)!=null&&!p.equals(armed)){armed=p;message="confirm";return;}
        if(!journal.store(hero,target,p,makeDefault)){message="error";return;}
        parent.readPlan(target);onClose();
    }
    private EditBox field(String id,int col,int r,int size,String initial,int max,java.util.function.Consumer<String> update){
        var box=place(id,new EditBox(font,col,y+26+row*r,size,row-3,t(id)));
        box.setHint(t(id));box.setMaxLength(max);box.setValue(initial);
        box.setResponder(value->{armed=null;message="";update.accept(value);});return box;
    }
    @Override protected void buildPanel(){
        w=Math.min(570,width-14);h=Math.min(322,height-10);x=(width-w)/2;y=(height-h)/2;
        row=(h-56)/9;
        int a=x+10,b=(w-24)/2,c=a+b+4,top=y+26;
        field("name",a,0,b,name,24,v->name=v);
        place("target",ui.dropdown(c,top,b,row-3,IntStream.range(0,HeroJournal.SLOTS).mapToObj(i->{
            var saved=journal.plan(hero,i);
            return t("target",i+1,saved==null?"—":saved.name());
        }).toList(),target,i->{target=i;change();}));
        int third=(w-20)/3;
        for(int i=0;i<3;i++){
            int bit=i,idx=new int[]{0,4,6}[i]+((branches>>i)&1);
            place("branch"+i,ui.button(a+third*i,top+row,third-2,row-3,Component.literal(skill(hero,idx)),Kind.SECONDARY,()->{
                branches^=1<<bit;change();
            }));
        }
        var attrs=IntStream.range(0,6).mapToObj(HeroPlans::attr).toList();
        place("first",ui.dropdown(a,top+2*row,b,row-3,attrs,first,i->{
            if(second==i)second=first;first=i;special=0;change();
        }));
        place("second",ui.dropdown(c,top+2*row,b,row-3,attrs,second,i->{
            if(first==i){first=second;special=0;}second=i;change();
        }));
        place("spec",ui.dropdown(a,top+3*row,b,row-3,IntStream.range(0,first==5?1:3)
                .mapToObj(i->spec(first,i)).toList(),special,i->{special=i;change();})).active=first!=5;
        place("item",ui.dropdown(c,top+3*row,b,row-3,IntStream.range(0,5).mapToObj(HeroPlans::supply).toList(),
                item,i->{item=i;change();}));
        place("order",ui.dropdown(a,top+4*row,b,row-3,ORDERS.stream().map(s->t("order",s.replace('0','Q')
                .replace('1','W').replace('2','E'))).toList(),order,i->{order=i;change();}));
        place("star",ui.toggle(c,top+4*row,b/2,row-3,t("star"),star,v->{star=v;armed=null;}));
        place("active",ui.toggle(c+b/2,top+4*row,b/2,row-3,t("default"),makeDefault,v->{makeDefault=v;armed=null;}));
        field("notes",a,5,w-20,notes,96,v->notes=v);
        var box=field("code",a,6,w-20,code,4097,v->code=v);
        place("export",ui.button(a,top+7*row,b,row-3,t("export"),Kind.SECONDARY,()->{
            box.setValue(encode(hero,draft()));setFocused(box);
            box.setHighlightPos(0);message=code.isEmpty()?"bad":"copy";
        }));
        place("preview",ui.button(c,top+7*row,b,row-3,t("import"),Kind.SECONDARY,()->{
            var parsed=decode(hero,code);
            if(parsed==null){message="bad";return;}
            load(parsed);message="preview";rebuildWidgets();
        }));
        place("cancel",ui.button(a,top+8*row,b,row-3,Component.translatable("gui.cancel"),Kind.SECONDARY,this::onClose));
        place("save",ui.button(c,top+8*row,b,row-3,HeroArchiveScreen.label("save"),Kind.PRIMARY,this::save));
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.ARCHIVE);panel(g,x,y,w,h);
        text(g,t("title",source+1,target+1),x+10,y+9,w-20,GOLD);
        wrapped(g,t(message.isBlank()?"hint":message),x+10,y+h-27,w-20,25,message.equals("bad")?DANGER:JADE);
        super.extractRenderState(g,mx,my,dt);
    }
}
