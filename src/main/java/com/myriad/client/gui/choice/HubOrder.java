package com.myriad.client.gui.choice;

import com.myriad.character.*;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.*;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchScene;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.ProgressAction;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Full view only. The shop validates the exact rank and price again for every submitted item. */
public final class HubOrder extends PanelScreen {
    private record Purchase(long sequence,String id,int rank,long paid,long tick){}
    private static final List<Purchase> ledger=new ArrayList<>();
    private static Object connection;
    private static Purchase pending;
    private static String scope="";
    private static long hitUntil;
    private final FirstGroupScreen parent;
    private final String id,role;
    private final int initial;
    private final boolean batch,training,free;
    private final Object owner;
    private final List<Long> quotes=new ArrayList<>();
    private int x,y,w,h,quantity=1,applied,scroll;
    private long paid,started;
    private boolean running,awaiting,advance,stopped;
    private PlayerDataPayload before;
    private float hp;
    private static Component t(String key,Object... args){return Component.translatable("myriad.order."+key,args);}
    private static int rank(PlayerDataPayload d,String id){
        return id.startsWith(ProgressAction.ATTRIBUTE)?d.buffs().getOrDefault(id,0):d.skillLevels().getOrDefault(id,0);
    }
    private static Component name(String id){
        var a=FirstGroupSkills.byId(id);
        if(a!=null)return Component.literal(SkillTooltipDescriptions.abilityName(a));
        var spec=AttributeSpecializations.fromAction(id);
        if(spec!=null)return Component.translatable(spec.nameKey());
        return Component.translatable(id.startsWith(ProgressAction.ATTRIBUTE)?
                "screen.myriad.g1.attribute."+id.substring(ProgressAction.ATTRIBUTE.length()):"item.myriad."+id);
    }
    static boolean exclusive(PlayerDataPayload d,String id){
        if(!Option.BRANCH_PROMPT.on())return false;
        var a=FirstGroupSkills.byId(id);
        return a!=null&&FirstGroupSkills.opposite(a.index())>=0&&rank(d,id)==0
                ||AttributeSpecializations.fromAction(id)!=null;
    }
    HubOrder(FirstGroupScreen parent,PlayerDataPayload d,String id,boolean batch){
        super(t(id.isEmpty()?"ledger":batch?"batch":"choice"),PanelAudio.Scene.ARCHIVE);
        this.parent=parent;this.id=id;this.batch=batch;role=d.characterId();training=d.training();
        free=training&&d.noGoldCost();initial=rank(d,id);owner=minecraft.getConnection();
        hp=minecraft.player==null?0:minecraft.player.getHealth();
        if(batch){
            String key=id.substring(ProgressAction.ATTRIBUTE.length());
            int gold=d.gold();
            for(int i=0;i<20;i++){
                int r=initial+i;
                if(r<0||FirstGroupGrowth.purchaseError(CharacterType.byId(role),d.level(),key,r,gold,free,
                        d.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX+key,0),
                        FirstGroupScreen.movementSpeedPerPoint(d))!=null)break;
                long cost=free?0:FirstGroupGrowth.price(key,r);
                quotes.add(cost);gold-=Math.toIntExact(cost);
            }
        }
    }
    public static void clear(){ledger.clear();pending=null;connection=null;scope="";hitUntil=0;}
    static void observe(PlayerDataPayload d){
        var current=Minecraft.getInstance().getConnection();
        String next=d.training()?"training":d.characterId();
        if(current!=connection||!scope.equals(next)){clear();connection=current;scope=next;}
    }
    static void submitted(long sequence,PlayerDataPayload d,String id,int previous,long quote){
        observe(d);
        pending=new Purchase(sequence,id,previous,Math.max(0,quote),0);
    }
    public static void receipt(long sequence,boolean ok){
        var submitted=pending;
        if(submitted==null||submitted.sequence()!=sequence)return;
        pending=null;
        var mc=Minecraft.getInstance();
        if(mc.getConnection()!=connection||mc.level==null)return;
        var data=ClientDataHolder.currentPlayerSnapshot(mc);
        if(ok&&data!=null){
            ledger.addFirst(new Purchase(sequence,submitted.id(),rank(data,submitted.id()),submitted.paid(),mc.level.getGameTime()));
            if(ledger.size()>512)ledger.removeLast();
        }
        if(mc.gui.screen() instanceof HubOrder order&&order.awaiting&&order.id.equals(submitted.id())){
            order.awaiting=false;
            if(!ok||data==null){order.stop();return;}
            order.applied++;order.paid+=submitted.paid();
            if(!order.batch){order.onClose();return;}
            if(order.applied==order.quantity){order.running=false;order.rebuildWidgets();}
            else order.advance=true;
        }
    }
    public static void hit(){
        var mc=Minecraft.getInstance();
        if(mc.gui.screen() instanceof FirstGroupScreen view && view.isFullView() ||mc.gui.screen() instanceof HubOrder){
            hitUntil=net.minecraft.util.Util.getMillis()+2000;
            if(Option.HUB_AUTO_CLOSE.on())mc.gui.setScreen(null);
        }
    }
    static boolean warning(){return net.minecraft.util.Util.getMillis()<hitUntil;}
    private void stop(){running=awaiting=advance=false;stopped=true;rebuildWidgets();}
    private void submit(){
        var d=ClientDataHolder.currentPlayerSnapshot(minecraft);
        if(!running||awaiting||owner!=minecraft.getConnection()||minecraft.gui.screen()!=this||d==null
                ||!d.characterId().equals(role)||training!=d.training()||free!=(d.training()&&d.noGoldCost())
                ||FirstGroupScreen.error(id)!=null||rank(d,id)!=initial+applied||before==d||
                batch&&(applied>=quotes.size()||(!free&&quotes.get(applied)!=FirstGroupGrowth.price(
                        id.substring(ProgressAction.ATTRIBUTE.length()),initial+applied)))){stop();return;}
        before=d;awaiting=true;started=net.minecraft.util.Util.getMillis();
        FirstGroupScreen.send(d,id);
        if(!FirstGroupScreen.progressGate().pending())stop();
    }
    @Override public void tick(){
        var p=minecraft.player;
        if(owner!=minecraft.getConnection()||p==null||MatchScene.cinematic()||!role.equals(ClientDataHolder.characterId())){
            minecraft.gui.setScreen(null);return;
        }
        if(hp>0&&p.getHealth()<=0){minecraft.gui.setScreen(null);return;}
        if(p.getHealth()<hp)hit();
        hp=p.getHealth();
        if(awaiting&&net.minecraft.util.Util.getMillis()-started>5000){
            if(pending!=null&&pending.id().equals(id)){
                FirstGroupScreen.progressGate().receive(pending.sequence());
                pending=null;
            }
            stop();
        }
        if(advance&&running){advance=false;submit();}
    }
    @Override public void removed(){running=awaiting=advance=false;super.removed();}
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        scroll=Math.clamp(scroll-(int)Math.signum(dy),0,Math.max(0,ledger.size()-1));return true;
    }
    @Override protected void buildPanel(){
        w=Math.min(402,width-16);h=Math.min(height-16,id.isEmpty()?280:195);
        x=(width-w)/2;y=(height-h)/2;
        int half=(w-24)/2;
        place("back",ui.button(x+8,y+h-29,half,20,Component.translatable("gui.back"),Kind.SECONDARY,this::onClose));
        if(id.isEmpty()){
            place("suggest",ui.toggle(x+8,y+28,half,19,t("suggest"),Option.HUB_SUGGEST.on(),v->Option.HUB_SUGGEST.set(v?1:0)));
            place("auto",ui.toggle(x+14+half,y+28,half,19,t("auto"),Option.HUB_AUTO_CLOSE.on(),v->Option.HUB_AUTO_CLOSE.set(v?1:0)));
            place("branch",ui.toggle(x+14+half,y+h-29,half,20,t("prompt"),Option.BRANCH_PROMPT.on(),v->Option.BRANCH_PROMPT.set(v?1:0)));
            return;
        }
        if(batch&&quotes.size()>1)place("count",ui.slider(x+10,y+53,w-20,20,t("batch"),1,quotes.size(),1,
                quantity,v->t("qty",v),v->quantity=v)).active=!running&&!stopped&&applied==0;
        if(!batch)place("prompt",ui.toggle(x+10,y+96,w-20,20,t("prompt"),Option.BRANCH_PROMPT.on(),
                v->Option.BRANCH_PROMPT.set(v?1:0)));
        place("confirm",ui.button(x+16+half,y+h-29,half,20,t("confirm"),Kind.PRIMARY,()->{
            if(running||stopped||applied>0)return;
            running=true;rebuildWidgets();submit();
        })).active=!running&&!stopped&&applied==0&&(!batch||!quotes.isEmpty());
    }
    private Component lost(){
        var a=FirstGroupSkills.byId(id);
        if(a!=null)return name(FirstGroupSkills.node(role,FirstGroupSkills.opposite(a.index())).getId());
        var option=AttributeSpecializations.fromAction(id);
        return AttributeSpecializations.choices(option.attribute).stream().filter(o->o!=option)
                .findFirst().map(o->Component.translatable(o.nameKey())).orElseThrow();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        g.fill(0,0,width,height,0xb6051122);panel(g,x,y,w,h);
        text(g,warning()?t("hit"):title,x+10,y+10,w-20,warning()?DANGER:GOLD);
        if(id.isEmpty()){
            if(ledger.isEmpty())text(g,t("empty"),x+10,y+57,w-20,MUTED);
            int cy=y+56;
            for(int i=scroll;i<ledger.size()&&cy<y+h-42;i++){
                var p=ledger.get(i);
                text(g,t("entry",p.tick(),name(p.id()),p.rank(),p.paid()),x+10,cy,w-20,TEXT);cy+=15;
            }
        }else{
            text(g,name(id),x+10,y+32,w-20,JADE);
            if(batch){
                long total=quotes.stream().limit(quantity).mapToLong(Long::longValue).sum();
                text(g,t("total",quantity,total),x+10,y+82,w-20,GOLD);
                wrapped(g,Component.literal(quotes.stream().limit(quantity).map(Object::toString)
                        .collect(java.util.stream.Collectors.joining(" + "))),x+10,y+97,w-20,32,MUTED);
            }else wrapped(g,t("lose",lost()),x+10,y+55,w-20,36,DANGER);
            text(g,t(stopped?"stopped":"progress",applied,paid,quantity-applied),x+10,y+h-47,w-20,stopped?DANGER:TEXT);
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
