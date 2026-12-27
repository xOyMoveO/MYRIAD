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
import net.minecraft.client.gui.components.Button;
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
    private AstralButton retry;
    private int headerRight;
    /** The optional queue strip is registered by LobbyClient after the native screen has been built. */
    public void reserveQueueStrip(int stripLeft) {
        headerRight=Math.min(width-left,stripLeft-gap);
        retry.setX(headerRight-retry.getWidth());
    }

    private static Component restrictedReason() {
        if (UI_MODE.value()!=0) return text("motion_mode", valueOf(UI_MODE));
        if (UI_QUALITY.value()==0) return text("motion_quality");
        if (!ANIMATIONS.on()) return text("motion_off");
        return null;
    }
    private static boolean motionSetting(Option item) {
        return switch(item) {
            case UI_BACKGROUND, UI_PARTICLES, UI_BLUR, UI_SPEED, UI_INTRO -> true;
            case ANIMATIONS -> UI_MODE.value()!=0 || UI_QUALITY.value()==0;
            default -> false;
        };
    }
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
        addRenderableWidget(new Navigation(left+gap,top+gap+i*space,side-gap*2,space-2,text(label),i==4,task));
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
        headerRight=width-left;
        int retryWidth=Math.clamp(side*2/3,46,98);
        int retryHeight=Math.min(top-2*gap,row);
        retry=addRenderableWidget(new AstralButton(width-left-retryWidth,(top-retryHeight)/2,
                retryWidth,retryHeight,text("retry"),false,()->{
            ClientPreferences.get().save();
            syncRetry();
        }));
        retry.setTooltip(Tooltip.create(Component.translatable("myriad.options.failed")));
        syncRetry();
        var o=minecraft.options;
        link(0,"base",()->open(new OptionsScreen(this,o)));
        link(1,"video",()->open(new VideoSettingsScreen(this,minecraft,o)));
        link(2,"sound",()->open(new SoundOptionsScreen(this,o)));
        link(3,"keys",()->open(new ControlsScreen(this,o)));
        link(4,"interface",()->{query="";offset=0;rebuildWidgets();});
        link(5,"myriad",()->open(parent instanceof ClientOptionsScreen?parent:new ClientOptionsScreen(this)));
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
                addRenderableWidget(new Setting(control,y,w,h,item));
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
    private void syncRetry() {
        retry.visible=retry.active=ClientPreferences.get().canRetrySave();
        if (!retry.visible && retry.isFocused()) setInitialFocus(search);
    }
    @Override public void tick() {
        syncRetry();
        if(refresh) { refresh=false; rebuildWidgets(); setInitialFocus(search); }
    }
    @Override public boolean keyPressed(KeyEvent e) {
        if(e.key()==com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE && !query.isEmpty()) {
            search.setValue("");
            return true;
        }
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
        if(motion() && UI_BLUR.on()) {
            g.nextStratum();
            g.blurBeforeThisStratum();
            Astral.sharpLayer(g,width,height,100-UI_BLUR.value());
        }
        g.fill(0,0,width,height,0xc4080f20);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        int right=width-left;
        image(g,"sigil",left,gap,top-2*gap,top-2*gap);
        var prefs=ClientPreferences.get();
        boolean queued=headerRight<right;
        boolean compact=prefs.failed() || queued && headerRight-left-top<side+146 && restrictedReason()!=null;
        if(!compact) label(g,heading(title),left+top+side/2,top/2,side,top*.047f,WHITE);
        g.fill(left,top-gap,right,top-gap+1,0x99e8c17a);
        panel(g,left,top,side,bottom-top);
        panel(g,col,top,right-col,bottom-top);
        label(g,heading(text("interface")),col+(control-col)/2,top+gap+row/2,control-col-2*gap,row*.055f,GOLD);
        Component reason=restrictedReason();
        if(filtered.isEmpty()) label(g,text("no_hits"),(col+right-preview)/2,first+row,right-preview-col-gap,1,MUTED);
        for(int i=0;i<count && offset+i<filtered.size();i++) {
            int y=first+i*row;
            var item=filtered.get(offset+i);
            label(g,body(text(key(item))),(col+control)/2,y+(row-gap)/2,control-col-3*gap,Math.max(1,row*.036f),reason!=null && motionSetting(item)?MUTED:WHITE);
            g.fill(col+gap,y+row-gap/2,right-preview-gap,y+row-gap/2+1,0x337ec5df);
        }
        if(preview>0) {
            int x=right-preview, w=preview-2*gap, h=w*9/16;
            image(g,"title",x,first,w,h);
            if (motion() && UI_BACKGROUND.on() && UI_PARTICLES.on()) {
                g.enableScissor(x,first,x+w,first+h);
                g.pose().pushMatrix().translate(x,first);
                float t=(System.nanoTime()%60_000_000_000L)/1e9f*UI_SPEED.value()/100f;
                Opening.stars(g,w,h,t,UI_PARTICLES.value()*UI_QUALITY.value()/5);
                g.pose().popMatrix();
                g.disableScissor();
            }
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
        int page=filtered.isEmpty()?0:1+(offset+count-1)/count;
        int pages=(filtered.size()+count-1)/count;
        boolean paginate=!prefs.failed() && !queued && pages>1;
        int noticeLeft=left+top+(compact?0:side+gap);
        int noticeRight=headerRight-(retry.visible?retry.getWidth()+gap:paginate?side:0);
        if (paginate) {
            label(g,digits(Component.literal(page+" / "+pages)),right-side/2,top/2,side,Math.max(1,row*.034f),MUTED);
        }
        if (prefs.failed() || reason!=null) {
            Component notice=prefs.failed() ? prefs.canRetrySave() ?
                    Component.translatable("myriad.options.failed") : text("save_protected") : reason;
            label(g,body(notice),(noticeLeft+noticeRight)/2,top/2,noticeRight-noticeLeft,
                    Math.max(1,row*.034f),prefs.failed()?RED:GOLD);
        }
        super.extractRenderState(g,mx,my,dt);
    }
    /** Secondary navigation stays quiet until it is current, hovered or focused. */
    private static final class Navigation extends Button {
        private final boolean current;
        Navigation(int x,int y,int w,int h,Component label,boolean current,Runnable action) {
            super(x,y,w,h,label,b->action.run(),DEFAULT_NARRATION);
            this.current=current;
        }
        @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial) {
            int x=getX(),y=getY(),w=getWidth(),h=getHeight(),size=Math.max(6,h/3);
            if(current || isHoveredOrFocused()) {
                button(g,x,y,w,h,true,isHovered(),current,false,isFocused());
            } else {
                icon(g,"gem",x+h/4,y+(h-size)/2,size);
            }
            label(g,body(getMessage()),x+w/2,y+h/2,w-h,Math.max(1,h*.0375f),current?WHITE:isHoveredOrFocused()?GOLD:MUTED);
        }
    }

    /** Native buttons preserve Tab order and narration when a value changes. */
    private static final class Setting extends Button {
        private final Option option;
        private long changed;
        Setting(int x,int y,int w,int h,Option item) {
            super(x,y,w,h,text(key(item)),b->((Setting)b).change(),DEFAULT_NARRATION);
            option=item;
            setTooltip(Tooltip.create(text(key(item)).copy().append("  ").append(valueOf(item))));
        }
        private void change() {
            option.set((option.value()+1)%(option.max+1));
            changed=System.nanoTime();
            setTooltip(Tooltip.create(createNarrationMessage()));
        }
        @Override protected net.minecraft.network.chat.MutableComponent createNarrationMessage() {
            return getMessage().copy().append("  ").append(valueOf(option));
        }
        @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
            int x=getX(),y=getY(),w=getWidth(),h=getHeight();
            boolean hot=isHoveredOrFocused();
            int cy=y+h/2;
            float scale=Math.max(1,h*.041f);
            if(option.max==1) {
                int tw=Math.min(w/2,h*2),th=Math.max(6,h/2),tx=x+w-tw-3;
                g.fill(tx,cy-th/2,tx+tw,cy-th/2+th,option.on()?0xff167777:0xff112439);
                g.outline(tx,cy-th/2,tw,th,hot?JADE:GOLD);
                float progress=motion() && changed>0?Timeline.ease(Math.clamp((System.nanoTime()-changed)/145000000f,0,1)):1;
                int center=tx+th/2+Math.round((tw-th)*(option.on()?progress:1-progress));
                icon(g,"gem",center-h/2,y,h);
                label(g,body(valueOf(option)),x+(w-tw)/2,cy,w-tw-6,scale,option.on()?JADE:MUTED);
            } else {
                g.fill(x,y,x+w,y+h,0xd0061428);
                g.outline(x,y,w,h,hot?JADE:0x997f775d);
                label(g,body(valueOf(option)),x+w/2-h/4,cy,w-h,scale,GOLD);
                icon(g,"drop",x+w-h*3/4,y+h/4,h/2);
            }
            if(isFocused()) g.outline(x-1,y-1,w+2,h+2,JADE);
        }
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
