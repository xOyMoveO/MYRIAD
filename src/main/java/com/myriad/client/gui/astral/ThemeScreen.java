package com.myriad.client.gui.astral;

import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.options.*;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;
import static com.myriad.client.state.ClientPreferences.Option.*;

/** Settings stay operable even with the theme itself disabled. Vanilla pages own their side effects. */
public final class ThemeScreen extends Screen {
    private static final List<Option> OPTIONS=List.of(UI_MODE,UI_QUALITY,UI_BACKGROUND,UI_PARTICLES,UI_BLUR,
            ANIMATIONS,FLASH_LIMIT,UI_SPEED,UI_FONT,UI_INTRO,UI_VOLUME,MATCH_BGM,ANNOUNCER_VOLUME,HERO_VOLUME,
            AUDIO_CAPTIONS,UI_MENU,UI_PAUSE,UI_INVENTORY,UI_CHAT,UI_LOADING,UI_DEATH,UI_LISTS);
    private final Screen parent;
    private final EnumMap<Option,Integer> original=new EnumMap<>(Option.class);
    private final List<Option> filtered=new ArrayList<>();
    private EditBox search;
    private String query="";
    private int gap,top,bottom,left,side,row,offset,count,col,control,first,preview;
    private boolean refresh;
    public ThemeScreen(Screen parent) {
        super(Component.translatable("menu.options"));
        this.parent=parent;
        OPTIONS.forEach(o->original.put(o,o.value()));
    }
    @Override public void onClose() {
        minecraft.gui.setScreen(parent instanceof TitleScreen?new TitleScreen(false):parent);
    }
    private static String key(Option o) { return o.name().toLowerCase(Locale.ROOT); }
    private static Component valueOf(Option o) {
        if (o.max==1) return Component.translatable(o.on()?"options.on":"options.off");
        return o.max>3?Component.literal(o.value()+"%"):text(key(o)+"."+o.value());
    }
    private void link(int i,String label,Runnable task) {
        int space=(bottom-top-2*gap)/9;
        addRenderableWidget(new AstralButton(left+gap,top+gap+i*space,side-gap*2,space-2,text(label),i==4,task));
    }
    private void open(Screen next) { minecraft.gui.setScreen(next); }
    private void page(int d) { offset=Math.clamp(offset+d,0,Math.max(0,filtered.size()-count)); rebuildWidgets(); }
    @Override protected void init() {
        gap=Math.clamp(height/55,4,16);
        row=Math.clamp(height/14,16,58);
        left=Math.max(gap,(width-Math.min(width-4*gap,2*height))/2);
        side=Math.max(74,(width-2*left)/5);
        top=Math.max(25,height/7); bottom=height-row-3*gap;
        col=left+side+gap;
        int space=width-left-col;
        preview=space>=370?space*36/100:0;
        control=col+(space-preview)*55/100;
        first=top+row+3*gap;
        count=Math.max(1,Math.min(7,(bottom-first-gap)/row));
        var o=minecraft.options;
        link(0,"base",()->open(new OptionsScreen(this,o)));
        link(1,"video",()->open(new VideoSettingsScreen(this,minecraft,o)));
        link(2,"sound",()->open(new SoundOptionsScreen(this,o)));
        link(3,"keys",()->open(new ControlsScreen(this,o)));
        link(4,"interface",()->{query="";offset=0;rebuildWidgets();});
        link(5,"myriad",()->open(new ClientOptionsScreen(this)));
        link(6,"resources",()->open(new PackSelectionScreen(minecraft.getResourcePackRepository(),repo->{
            o.updateResourcePacks(repo); open(this);
        },minecraft.getResourcePackDirectory(),Component.translatable("resourcePack.title"))));
        link(7,"language",()->open(new LanguageSelectScreen(this,o,minecraft.getLanguageManager())));
        link(8,"accessibility",()->open(new AccessibilityOptionsScreen(this,o)));
        int sw=Math.clamp(space/3,88,260);
        search=addRenderableWidget(new EditBox(font,width-left-gap-sw,top+gap,sw,row,text("search")));
        search.setHint(text("search"));
        search.setValue(query);
        search.setResponder(s->{ query=s; offset=0; refresh=true; });
        filtered.clear();
        String needle=query.strip().toLowerCase(Locale.ROOT);
        for(var item:OPTIONS) if(text(key(item)).getString().toLowerCase(Locale.ROOT).contains(needle)
                || key(item).contains(needle)) filtered.add(item);
        offset=Math.clamp(offset,0,Math.max(0,filtered.size()-count));
        for(int i=0;i<count && offset+i<filtered.size();i++) {
            var item=filtered.get(offset+i);
            int y=first+i*row,w=width-left-preview-control-2*gap,h=row-gap;
            if (item.max>3) addRenderableWidget(new Gauge(control,y,w,h,item));
            else {
                var b=addRenderableWidget(new AstralButton(control,y,w,h,valueOf(item),item.max==1 && item.on(),()->{
                    item.set((item.value()+1)%(item.max+1));
                    rebuildWidgets();
                    for (var c:children()) if (c instanceof AstralButton target && target.getY()==y && target.getX()==control)
                        setInitialFocus(target);
                }));
                b.setTooltip(Tooltip.create(text(key(item))));
            }
        }
        int foot=height-row-gap, fw=Math.min((width-2*left)/5,Math.max(72,4*row));
        addRenderableWidget(new AstralButton(left,foot,fw,row,text("defaults"),false,()->open(new ConfirmScreen(ok->{
            if(ok) reset(true);
            open(this);
        },text("defaults"),text("reset_prompt")))));
        addRenderableWidget(new AstralButton(left+fw+gap,foot,fw,row,text("undo"),false,()->{reset(false);rebuildWidgets();}));
        addRenderableWidget(new AstralButton(width-left-fw,foot,fw,row,Component.translatable("gui.done"),true,this::onClose));
        int px=left+2*fw+gap*2;
        for(int d:new int[]{-1,1}) {
            var btn=addRenderableWidget(new AstralButton(px,foot,row+4,row,Component.literal(d==-1?"‹":"›"),false,()->page(d*count)));
            btn.active=d<0?offset>0:offset+count<filtered.size();
            px+=row+gap+4;
        }
    }
    private void reset(boolean defaults) {
        var values=new EnumMap<>(original);
        if(defaults) values.replaceAll((o,v)->o.initial);
        ClientPreferences.get().updateOptions(values);
    }
    @Override public void tick() {
        if(refresh) { refresh=false; rebuildWidgets(); setInitialFocus(search); }
    }
    @Override public boolean keyPressed(KeyEvent e) {
        if(!search.isFocused() && e.keycode()==47) { setInitialFocus(search); return true; }
        return super.keyPressed(e);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(dy==0 || filtered.size()<=count) return false;
        page(dy<0?1:-1);
        return true;
    }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float d) {
        scene(g,"title",width,height);
        if(motion() && UI_BLUR.on()) { g.nextStratum(); g.blurBeforeThisStratum(); }
        g.fill(0,0,width,height,0xc4080f20);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        int right=width-left;
        image(g,"sigil",left,gap,top-2*gap,top-2*gap);
        label(g,heading(title),left+top+side/2,top/2,side,top*.047f,WHITE);
        g.fill(left,top-gap,right,top-gap+1,0x99e8c17a);
        panel(g,left,top,side,bottom-top);
        panel(g,col,top,right-col,bottom-top);
        label(g,heading(text("interface")),col+(control-col)/2,top+gap+row/2,control-col-2*gap,row*.055f,GOLD);
        if(filtered.isEmpty()) label(g,text("no_hits"),(col+right-preview)/2,first+row,right-preview-col-gap,1,MUTED);
        for(int i=0;i<count && offset+i<filtered.size();i++) {
            int y=first+i*row;
            var item=filtered.get(offset+i);
            label(g,body(text(key(item))),(col+control)/2,y+(row-gap)/2,control-col-3*gap,Math.max(1,row*.036f),WHITE);
            g.fill(col+gap,y+row-gap/2,right-preview-gap,y+row-gap/2+1,0x337ec5df);
        }
        if(preview>0) {
            int x=right-preview, w=preview-2*gap, h=w*9/16;
            image(g,"title",x,first,w,h);
            g.outline(x,first,w,h,GOLD);
            label(g,heading(text("theme")),x+w/2,first+h+row/2,w,row*.048f,GOLD);
            label(g,body(valueOf(UI_MODE)),x+w/2,first+h+row*3/2,w,row*.038f,WHITE);
            label(g,body(valueOf(UI_QUALITY)),x+w/2,first+h+row*5/2,w,row*.036f,JADE);
        }
        if(filtered.size()>count) {
            int length=bottom-first-gap;
            int sy=first+length*offset/filtered.size();
            g.fill(right-preview-gap,sy,right-preview-gap+2,sy+length*count/filtered.size(),JADE);
        }
        if(ClientPreferences.get().failed()) g.text(font,Component.translatable("myriad.options.failed"),width/2,gap,RED);
        super.extractRenderState(g,mx,my,dt);
    }
    private static final class Gauge extends AbstractSliderButton {
        private final Option option;
        Gauge(int x,int y,int w,int h,Option option) {
            super(x,y,w,h,text(key(option)),(option.value()-option.min)/(double)(option.max-option.min));
            this.option=option;
        }
        @Override protected void updateMessage() { setMessage(text(key(option)).copy().append(" ").append(valueOf(option))); }
        @Override protected void applyValue() {
            int n=option.min+(int)Math.round(value*(option.max-option.min));
            if(n!=option.value()) option.set(n);
        }
        @Override public void extractWidgetRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
            int x=getX(),y=getY()+getHeight()/2,w=getWidth()*2/3,k=x+4+(int)((w-8)*value);
            g.fill(x,y-1,x+w,y+1,0xff4a5b70);
            g.fill(x,y-1,k,y+1,JADE);
            int s=Math.min(getHeight(),18);
            icon(g,"gem",k-s/2,y-s/2,s);
            label(g,valueOf(option),x+(w+getWidth())/2,y,getWidth()-w-1,Math.max(1,getHeight()*.04f),GOLD);
            if (isFocused() || isHovered()) g.outline(x,getY(),getWidth(),getHeight(),GOLD);
        }
    }
}
