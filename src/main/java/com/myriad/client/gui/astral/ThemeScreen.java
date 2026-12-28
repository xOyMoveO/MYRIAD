package com.myriad.client.gui.astral;

import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.HudEditorScreen;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.QueueStrip;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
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
    private static final List<Option> OPTIONS=List.of(UI_MODE,UI_QUALITY,UI_ACCENT,HUD_OPACITY,UI_BACKGROUND,UI_PARTICLES,UI_BLUR,
            ANIMATIONS,FLASH_LIMIT,UI_SPEED,UI_INTRO,UI_VOLUME,MATCH_BGM,ANNOUNCER_VOLUME,HERO_VOLUME,
            AUDIO_CAPTIONS,UI_MENU,UI_PAUSE,UI_INVENTORY,UI_CHAT,UI_LOADING,UI_DEATH,UI_LISTS);
    private final Screen parent;
    private final EnumMap<Option,Integer> original=new EnumMap<>(Option.class);
    private final List<Option> filtered=new ArrayList<>();
    private EditBox search;
    private AstralButton retry;
    private int headerRight;
    private QueueStrip queueStrip;
    private static final Element[] PREVIEW = {Element.INFO, Element.MINIMAP, Element.BELT, Element.TEAM,
            Element.COMBAT, Element.KILL_FEED, Element.FEEDBACK};
    private record PreviewBox(int x, int y, int w, int h) {}
    private final List<PreviewBox> previewBoxes=new ArrayList<>();
    private void reserveQueueStrip(int stripLeft) {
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
    private final long openedAtMs = MenuMotion.nowMs();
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
        preview=space>=370 && height>=258 ? space*36/100:0;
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
        if(preview>0) {
            collectPreview();
            int x=width-left-preview;
            int bw=preview-2*gap;
            var edit=addRenderableWidget(LobbyTheme.primaryButton(x+4,bottom-row-gap,Math.max(24,bw-8),row,
                    Component.translatable("myriad.options.editor"),b->open(new HudEditorScreen(this))));
            edit.setTooltip(Tooltip.create(Component.translatable("myriad.options.editor.hint")));
        }
        int foot=height-row-gap, fw=Math.min((width-2*left)/5,Math.max(72,4*row));
        addRenderableWidget(LobbyTheme.button(left,foot,fw,row,text("defaults"),b->open(new ConfirmScreen(ok->{
            if(ok) reset(true);
            open(this);
        },text("defaults"),text("reset_prompt")))));
        addRenderableWidget(LobbyTheme.button(left+fw+gap,foot,fw,row,text("undo"),b->{reset(false);rebuildWidgets();}));
        addRenderableWidget(LobbyTheme.primaryButton(width-left-fw,foot,fw,row,Component.translatable("gui.done"),b->onClose()));
        int px=left+2*fw+gap*2;
        for(int d:new int[]{-1,1}) {
            var btn=addRenderableWidget(LobbyTheme.button(px,foot,row+4,row,Component.literal(d==-1?"‹":"›"),b->page(d*count)));
            btn.active=d<0?offset>0:offset+count<filtered.size();
            px+=row+gap+4;
        }
        if (preview==0 && width-left-fw-gap-px>=32) {
            var edit=addRenderableWidget(LobbyTheme.button(px,foot,width-left-fw-gap-px,row,
                    text("hud_edit"),b->open(new HudEditorScreen(this))));
            edit.setTooltip(Tooltip.create(Component.translatable("myriad.options.editor.hint")));
        }
        queueStrip=addRenderableWidget(new QueueStrip(width-left,Math.max(3,(top-row)/2),
                Math.min(width/3,Math.max(156,row*7)),Math.min(row,top-2*gap)));
        reserveQueueStrip(queueStrip.visible ? queueStrip.getX() : width);
    }
    private int previewHeight() {
        return Math.min((preview-2*gap)*9/16, bottom-first-4*row-2*gap);
    }

    /** Scale the player's saved geometry. Never render live entities, hidden units or fake HP here. */
    private void collectPreview() {
        previewBoxes.clear();
        int w=preview-2*gap, h=previewHeight();
        for(var element:PREVIEW) {
            var saved=HudLayoutConfig.state(element);
            if(!saved.visible()) continue;
            var box=HudEditorScreen.previewBounds(element,width,height);
            if (box.w()<=0 || box.h()<=0) continue;
            int bw=Math.min(w, Math.max(3,Math.round((float)box.w()*w/width)));
            int bh=Math.min(h, Math.max(2,Math.round((float)box.h()*h/height)));
            previewBoxes.add(new PreviewBox(Math.clamp(Math.round((float)box.x()*w/width),0,w-bw),
                    Math.clamp(Math.round((float)box.y()*h/height),0,h-bh),bw,bh));
        }
    }

    private void drawPreview(GuiGraphicsExtractor g,int x,int y,int w,int h) {
        g.enableScissor(x,y,x+w,y+h);
        int sw=Math.max(w,Math.round(h*16f/9)), sh=Math.max(h,Math.round(w*9f/16));
        image(g,"title",x+w-sw,y+(h-sh)/2,sw,sh);
        if (motion() && UI_BACKGROUND.on() && UI_PARTICLES.on()) {
            g.pose().pushMatrix().translate(x,y);
            float t=(System.nanoTime()%60_000_000_000L)/1e9f*UI_SPEED.value()/100f;
            Opening.stars(g,w,h,t,UI_PARTICLES.value()*UI_QUALITY.value()/5);
            g.pose().popMatrix();
        }
        int tint=(HUD_OPACITY.value()*232/100 << 24) | 0x061125;
        for (var box:previewBoxes) {
            int bx=x+box.x,by=y+box.y;
            g.fill(bx,by,bx+box.w,by+box.h,tint);
            g.outline(bx,by,box.w,box.h,accent());
        }
        g.disableScissor();
        g.outline(x-1,y-1,w+2,h+2,GOLD);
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
        queueStrip.refresh();
        reserveQueueStrip(queueStrip.visible?queueStrip.getX():width);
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
        g.pose().pushMatrix();
        float openDy = MenuMotion.openOffsetY(openedAtMs);
        if (openDy > 0.05f) g.pose().translate(0f, openDy);
        int right=width-left;
        image(g,"sigil",left,gap,top-2*gap,top-2*gap);
        var prefs=ClientPreferences.get();
        boolean queued=headerRight<right;
        boolean compact=prefs.failed() || queued && headerRight-left-top<side+146 && restrictedReason()!=null;
        if(!compact) label(g,heading(title),left+top+side/2,top/2,side,top*.047f,LobbyTheme.GOLD);
        LobbyTheme.divider(g,left,top-gap,right-left);
        LobbyTheme.panel(g,false,left,top,side,bottom-top);
        LobbyTheme.panel(g,false,col,top,right-col,bottom-top);
        label(g,heading(text("interface")),col+(control-col)/2,top+gap+row/2,control-col-2*gap,row*.052f,LobbyTheme.GOLD);
        LobbyTheme.divider(g,col+gap,first-gap,right-col-2*gap);
        Component reason=restrictedReason();
        if(filtered.isEmpty()) label(g,text("no_hits"),(col+right-preview)/2,first+row,right-preview-col-gap,1,MUTED);
        for(int i=0;i<count && offset+i<filtered.size();i++) {
            int y=first+i*row;
            int rowH=row-gap;
            boolean rowHot=mx>=col+gap && mx<right-preview-gap && my>=y && my<y+rowH;
            if (rowHot) LobbyTheme.subpanel(g,col+gap,y-1,right-preview-col-2*gap,rowH+2,true);
            else g.fill(col+gap,y+row-gap/2,right-preview-gap,y+row-gap/2+1,0x337ec5df);
            var item=filtered.get(offset+i);
            int textColor=reason!=null && motionSetting(item)?MUTED:rowHot?LobbyTheme.GOLD:WHITE;
            label(g,body(text(key(item))),(col+control)/2,y+rowH/2,control-col-3*gap,Math.max(1,row*.036f),textColor);
        }
        if(preview>0) {
            int x=right-preview,w=preview-2*gap,h=previewHeight();
            LobbyTheme.subpanel(g,x-4,first-4,w+8,bottom-first-row-gap,false);
            drawPreview(g,x,first,w,h);
            label(g,heading(text("hud_preview")),x+w/2,first+h+row/2,w,row*.043f,LobbyTheme.GOLD);
            LobbyTheme.divider(g,x+4,first+h+row-2,w-8);
            label(g,body(valueOf(UI_MODE)),x+w/2,first+h+row*3/2,w,row*.038f,WHITE);
            label(g,body(valueOf(UI_ACCENT).copy().append("  ·  ").append(valueOf(HUD_OPACITY))),
                    x+w/2,first+h+row*5/2,w,row*.036f,accent());
        }
        if(filtered.size()>count) {
            int length=bottom-first-gap;
            LobbyTheme.scrollbar(g,right-preview-gap,first,length,offset,Math.max(1,filtered.size()-count),count);
        }
        int page=filtered.isEmpty()?0:1+(offset+count-1)/count;
        int pages=(filtered.size()+count-1)/count;
        boolean paginate=!prefs.failed() && !queued && pages>1;
        int noticeLeft=left+top+(compact?0:side+gap);
        int noticeRight=headerRight-(retry.visible?retry.getWidth()+gap:paginate?side:0);
        if (paginate) {
            LobbyTheme.pill(g,font,right,Math.max(4,top/2-6),digits(Component.literal(page+" / "+pages)),LobbyTheme.GOLD);
        }
        if (prefs.failed() || reason!=null) {
            Component notice=prefs.failed() ? prefs.canRetrySave() ?
                    Component.translatable("myriad.options.failed") : text("save_protected") : reason;
            label(g,body(notice),(noticeLeft+noticeRight)/2,top/2,noticeRight-noticeLeft,
                    Math.max(1,row*.034f),prefs.failed()?RED:GOLD);
        }
        super.extractRenderState(g,mx,my,dt);
        g.pose().popMatrix();
    }
    /** Secondary navigation stays quiet until it is current, hovered or focused. */
    private static final class Navigation extends Button {
        private final boolean current;
        private float hoverLevel;
        private long lastMs;
        Navigation(int x,int y,int w,int h,Component label,boolean current,Runnable action) {
            super(x,y,w,h,label,b->action.run(),DEFAULT_NARRATION);
            this.current=current;
        }
        @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial) {
            int x=getX(),y=getY(),w=getWidth(),h=getHeight(),size=Math.max(6,h/3);
            boolean hot=isHoveredOrFocused();
            long now=MenuMotion.nowMs();
            float dt=lastMs==0L?0.016f:Math.clamp((now-lastMs)/1000f,0.001f,0.1f);
            lastMs=now;
            if (MenuMotion.reducedMotion()) hoverLevel=hot?1f:0f;
            else hoverLevel+=((hot?1f:0f)-hoverLevel)*Math.min(1f,dt*14f);
            if(current || hoverLevel>0.03f) {
                LobbyTheme.subpanel(g,x,y,w,h,current || hot);
                int barA=Math.round((current?1f:hoverLevel)*255);
                g.fill(x+1,y+3,x+3,y+h-3,(barA<<24)|((current?accent():LobbyTheme.GOLD)&0x00FFFFFF));
                if (current) MenuMotion.drawButtonFx(g,x,y,w,h,true,true,0.35f,0L);
                else MenuMotion.drawButtonFx(g,x,y,w,h,true,false,hoverLevel,0L);
            }
            icon(g,"gem",x+Math.max(5,h/4),y+(h-size)/2,size);
            label(g,body(getMessage()),x+w/2+size/4,y+h/2,w-h-4,Math.max(1,h*.0375f),current?LobbyTheme.GOLD:hot?WHITE:MUTED);
        }
    }

    /** Native buttons preserve Tab order and narration when a value changes. */
    private static final class Setting extends Button {
        private final Option option;
        private float hoverLevel;
        private long lastMs;
        private long clickMs;
        Setting(int x,int y,int w,int h,Option item) {
            super(x,y,w,h,text(key(item)),b->((Setting)b).change(),DEFAULT_NARRATION);
            option=item;
            setTooltip(Tooltip.create(text(key(item)).copy().append("  ").append(valueOf(item))));
        }
        private void change() {
            if (option.max >= 3) {
                Dropdown.open(this, option.max + 1, option.value(), i -> text(key(option) + "." + i), this::apply);
            } else apply((option.value()+1)%(option.max+1));
        }
        private void apply(int value) {
            option.set(value);
            clickMs=MenuMotion.nowMs();
            setTooltip(Tooltip.create(createNarrationMessage()));
        }
        @Override protected net.minecraft.network.chat.MutableComponent createNarrationMessage() {
            return getMessage().copy().append("  ").append(valueOf(option));
        }
        @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
            int x=getX(),y=getY(),w=getWidth(),h=getHeight();
            boolean hot=isHoveredOrFocused();
            long now=MenuMotion.nowMs();
            float step=lastMs==0L?0.016f:Math.clamp((now-lastMs)/1000f,0.001f,0.1f);
            lastMs=now;
            if (MenuMotion.reducedMotion()) hoverLevel=hot?1f:0f;
            else hoverLevel+=((hot?1f:0f)-hoverLevel)*Math.min(1f,step*14f);
            int cy=y+h/2;
            float scale=Math.max(1,h*.041f);
            if(option.max==1) {
                LobbyTheme.subpanel(g,x,y,w,h,hot);
                MenuMotion.drawButtonFx(g,x,y,w,h,active,false,hoverLevel,clickMs);
                int tx=x+w-30, ty=cy-6;
                if (w >= 46) {
                    LobbyTheme.toggleAnimated(g,tx,ty,option.on(),active,option);
                    label(g,body(valueOf(option)),x+(w-32)/2,cy,w-38,scale,option.on()?LobbyTheme.JADE:MUTED);
                } else {
                    LobbyTheme.toggleAnimated(g,x+(w-26)/2,ty,option.on(),active,option);
                }
            } else {
                LobbyTheme.drawButtonSurface(g,x,y,w,h,active,hot,false);
                MenuMotion.drawButtonFx(g,x,y,w,h,active,false,hoverLevel,clickMs);
                label(g,body(valueOf(option)),x+w/2-h/5,cy,w-h,scale,hot?LobbyTheme.GOLD:WHITE);
                icon(g,"drop",x+w-h*3/4,y+h/4,h/2);
            }
            if(isFocused()) g.outline(x-1,y-1,w+2,h+2,accent());
        }
    }

    private static final class Gauge extends AbstractSliderButton {
        private final Option option;
        private final int valueWidth;
        private float hoverLevel;
        private long lastMs;
        Gauge(int x,int y,int w,int h,Option option) {
            // Match the native slider's 4 px inset and pointer range to the track, excluding the label.
            super(x,y,w*2/3,h,text(key(option)),(option.value()-option.min)/(double)(option.max-option.min));
            this.option=option;
            this.valueWidth=w-getWidth();
            updateMessage();
        }
        @Override protected void updateMessage() { setMessage(text(key(option)).copy().append(" ").append(valueOf(option))); }
        @Override public void onRelease(net.minecraft.client.input.MouseButtonEvent event) {
            if (option==UI_VOLUME) UiSounds.confirm.run();
            else super.onRelease(event);
        }
        @Override protected void applyValue() {
            int n=option.min+(int)Math.round(value*(option.max-option.min));
            if(n!=option.value()) option.set(n);
        }
        @Override public void extractWidgetRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
            int x=getX(),y=getY(),w=getWidth(),h=getHeight(),cy=y+h/2;
            boolean hot=active && isHoveredOrFocused();
            long now=MenuMotion.nowMs();
            float step=lastMs==0L?0.016f:Math.clamp((now-lastMs)/1000f,0.001f,0.1f);
            lastMs=now;
            if (MenuMotion.reducedMotion()) hoverLevel=hot?1f:0f;
            else hoverLevel+=((hot?1f:0f)-hoverLevel)*Math.min(1f,step*14f);
            LobbyTheme.subpanel(g,x,y,w,h,hot);
            int trackH=Math.min(10,Math.max(6,h-8));
            LobbyTheme.sliderTrack(g,x+3,cy-trackH/2,Math.max(4,w-6),trackH,value);
            int thumbX=x+3+(int)Math.round(value*Math.max(0,w-14));
            LobbyTheme.sliderThumb(g,thumbX,cy-8,hot);
            MenuMotion.drawButtonFx(g,x,y,w,h,active,false,hoverLevel,0L);
            label(g,digits(valueOf(option)),x+w+valueWidth/2,cy,valueWidth-2,Math.max(1,h*.04f),hot?LobbyTheme.GOLD:WHITE);
            if (isFocused()) g.outline(x-1,y-1,w+2,h+2,accent());
        }
    }
}
