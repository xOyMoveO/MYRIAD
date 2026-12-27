package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.DpsTracker;
import com.myriad.client.hud.*;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.hud.HudGeometry.Box;
import com.myriad.client.state.ClientPreferences;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.ClientOptionsScreen.text;

public final class HudEditorScreen extends Screen {
    private static final List<Element> EDITABLE = Arrays.stream(Element.values()).filter(e -> e!=Element.WORLD_BARS).toList();
    private final Screen parent;
    private final HudHistory history=new HudHistory();
    private Element selected=Element.COMBAT;
    private Map<Element,State> beforeDrag;
    private boolean expanded;
    private int first, rows, guideX=-1,guideY=-1;
    private double dx,dy;

    public HudEditorScreen(Screen parent) {
        super(Component.translatable("screen.myriad.hud_editor.title"));
        this.parent=parent;
    }

    private Button add(Component title,int x,int y,int w,int h,Runnable action) {
        return addRenderableWidget(com.myriad.client.gui.lobby.LobbyTheme.button(x,y,w,h,title,b->action.run()));
    }

    @Override protected void init() {
        clearWidgets();
        int panel=Math.min(136, Math.max(78, width - 231));
        add(text("layouts.profiles"), panel + 8, 4, 62, 18,
                () -> minecraft.gui.setScreen(new HudProfilesScreen(this)));
        rows=Math.min(EDITABLE.size(),Math.max(1,(height-85)/16));
        first=Math.clamp(first,0,EDITABLE.size()-rows);
        add(text(expanded?"collapse":"components"),5,4,panel,18,()->{ expanded=!expanded;init(); });
        if (expanded) {
            for (int i=0;i<rows;i++) {
                Element e=EDITABLE.get(first+i);
                String prefix=(e==selected?"› ":"")+(HudLayoutConfig.state(e).visible()?"● ":"○ ");
                add(Component.literal(prefix+font.plainSubstrByWidth(label(e).getString(),panel-24)),
                        5,25+16*i,panel,15,()->{selected=e;init();});
            }
            if (rows<EDITABLE.size()) {
                add(Component.literal("▲"),5,26+16*rows,panel/2,14,()->{first--;init();}).active=first>0;
                add(Component.literal("▼"),5+panel/2,26+16*rows,panel/2,14,()->{first++;init();}).active=first+rows<EDITABLE.size();
            }
        }
        if (selected == Element.MINIMAP)
            add(text("map_options"), width-107, 25, 101, 18, () -> minecraft.gui.setScreen(new MapOptionsScreen(this)));
        int x=width-6;
        for (boolean redo : new boolean[]{true,false}) {
            x-=48;
            add(text(redo?"redo":"undo"),x,4,46,18,()->step(redo)).active=history.available(redo);
        }
        add(Component.literal("+"),x-23,4,21,18,()->scale(.05f));
        add(Component.literal("−"),x-46,4,21,18,()->scale(-.05f));
        int w=Math.min(100,(width-18)/4), left=(width-4*w-9)/2, y=height-23;
        add(text(HudLayoutConfig.state(selected).visible()?"hide":"show"),left,y,w,19,()->edit(()->HudLayoutConfig.toggle(selected)));
        add(text("reset_one"),left+w+3,y,w,19,()->edit(()->HudLayoutConfig.reset(selected)));
        add(text("hud_reset"),left+2*w+6,y,w,19,()->minecraft.gui.setScreen(new ConfirmScreen(ok->{
            if (ok) edit(HudLayoutConfig::resetAll);
            minecraft.gui.setScreen(this);
        },text("hud_reset"),text("hud_reset.confirm"))));
        add(Component.translatable("gui.done"),left+3*w+9,y,w,19,this::onClose);
    }

    private Component label(Element e) { return Component.translatable("screen.myriad.hud_editor.element."+e.id()); }
    void restoreLayout(Map<Element,State> layout) {
        edit(() -> ClientPreferences.get().restore(layout));
    }
    private void edit(Runnable change) {
        var prefs=ClientPreferences.get();
        var old=prefs.snapshot();
        change.run();
        history.record(old,prefs.snapshot());
        init();
    }
    private void step(boolean redo) {
        var prefs=ClientPreferences.get();
        if (history.available(redo)) prefs.restore(history.step(prefs.snapshot(),redo));
        init();
    }
    private void scale(float amount) {
        var s=HudLayoutConfig.state(selected);
        edit(()->HudLayoutConfig.set(selected,s.x(),s.y(),s.scale()+amount,s.visible()));
    }
    private void finishDrag() {
        if (beforeDrag==null) return;
        history.record(beforeDrag,ClientPreferences.get().snapshot());
        HudLayoutConfig.saveNow();
        beforeDrag=null;
        guideX=guideY=-1;
        setDragging(false);
    }
    @Override public void removed() { finishDrag(); }
    @Override public void onClose() { finishDrag(); minecraft.gui.setScreen(parent); }

    private Box rect(Element e) { return previewBounds(e,width,height); }
    /** Actual player layout in GUI coordinates, also used for the small theme preview. */
    public static Box previewBounds(Element e,int width,int height) {
        var s=HudLayoutConfig.state(e);
        if (e!=Element.COMBAT && e!=Element.DPS) return HudGeometry.at(e,s,width,height);
        var panel=CombatHudOverlay.preview(width,height);
        if (e==Element.COMBAT) {
            if (panel==null) return new Box(0,0,0,0,1);
            var b=panel.bounds();
            return new Box(b.x(),b.y(),b.width(),b.height(),panel.scale());
        }
        var b=DpsTracker.position(width,height,90,HudLayoutConfig.state(Element.COMBAT).visible()?panel:null,s);
        if (b==null) b=DpsTracker.position(width,height,90,null,s);
        return new Box(b.x(),b.y(),b.width(),b.height(),DpsTracker.effectiveScale(width,height,s.scale()));
    }
    private static boolean contains(Box b,double x,double y) {
        return x>=b.x() && x<b.x()+b.w() && y>=b.y() && y<b.y()+b.h();
    }
    private Element hit(double x,double y) {
        if (contains(rect(selected),x,y)) return selected;
        for (var e : EDITABLE.reversed()) {
            if (e!=Element.TAB && HudLayoutConfig.state(e).visible() && contains(rect(e),x,y)) return e;
        }
        return null;
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean twice) {
        if (super.mouseClicked(event,twice)) return true;
        var e=hit(event.x(),event.y());
        if (e==null) return false;
        selected=e;
        if (event.buttonInfo().button()==InputConstants.MOUSE_BUTTON_RIGHT) {
            edit(()->HudLayoutConfig.toggle(e));
            return true;
        }
        if (event.buttonInfo().button()!=InputConstants.MOUSE_BUTTON_LEFT) return false;
        var b=rect(e);
        dx=event.x()-b.x(); dy=event.y()-b.y();
        beforeDrag=ClientPreferences.get().snapshot();
        init();
        setDragging(true);
        return true;
    }
    private int snap(int start,int size,boolean horizontal) {
        int limit=horizontal?width:height;
        int best=5, result=start, guide=-1;
        for (int i=-1;i<EDITABLE.size();i++) {
            int a=0,b=limit;
            if (i>=0) {
                var e=EDITABLE.get(i);
                if (e==selected || e==Element.TAB || !HudLayoutConfig.state(e).visible()) continue;
                var box=rect(e);
                a=horizontal?box.x():box.y();
                b=a+(horizontal?box.w():box.h());
            }
            for (int edge : new int[]{a,(a+b)/2,b}) for (int offset : new int[]{0,size/2,size}) {
                int gap=Math.abs(edge-offset-start);
                if (gap<best) { best=gap;result=edge-offset;guide=edge; }
            }
        }
        if (horizontal) guideX=guide; else guideY=guide;
        return result;
    }
    private void move(int x,int y,boolean snap) {
        var b=rect(selected);
        var s=HudLayoutConfig.state(selected);
        guideX=guideY=-1;
        if (snap) { x=snap(x,b.w(),true); y=snap(y,b.h(),false); }
        x=Math.clamp(x,0,Math.max(0,width-b.w()));
        y=Math.clamp(y,0,Math.max(0,height-b.h()));
        float ax,ay;
        if (selected==Element.COMBAT) {
            ax=(x+b.w()*.5f)/(float)width; ay=(y+b.h())/(float)height;
        } else if (selected==Element.MINIMAP || selected==Element.BELT) {
            ax=(x-6f)/Math.max(1,width-b.w()-12); ay=(y-6f)/Math.max(1,height-b.h()-12);
        } else {
            float bx=4,by=height-21;
            if (selected!=Element.DPS) {
                var base=HudGeometry.base(selected,width,height);
                bx=base.x(); by=base.y();
            }
            ax=(x-(bx-selected.defaultX()*width)*b.scale())/width;
            ay=selected==Element.BUFFS
                    ? (y-by)/(float)height+selected.defaultY()
                    : (y-(by-selected.defaultY()*height)*b.scale())/height;
        }
        HudLayoutConfig.setTransient(selected,ax,ay,s.scale(),s.visible());
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double deltaX,double deltaY) {
        if (beforeDrag==null) return super.mouseDragged(e,deltaX,deltaY);
        move((int)Math.round(e.x()-dx),(int)Math.round(e.y()-dy),!e.hasShiftDown());
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent e) {
        if (beforeDrag==null) return super.mouseReleased(e);
        finishDrag();init();return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double sx,double sy) {
        if (sy==0 || beforeDrag!=null) return false;
        if (expanded && x<145) { first+=sy>0?-1:1;init();return true; }
        var e=hit(x,y);
        if (e!=null) selected=e;
        scale(sy>0?.05f:-.05f);
        return true;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (beforeDrag==null) {
            if ((event.hasControlDownWithQuirk() || event.hasControlDown()) && event.shortcutKey()=='z') {
                step(event.hasShiftDown());return true;
            }
            int x=event.isLeft()?-1:event.isRight()?1:0, y=event.isUp()?-1:event.isDown()?1:0;
            if (x!=0 || y!=0) {
                var b=rect(selected);
                edit(()->{move(b.x()+x,b.y()+y,false);HudLayoutConfig.saveNow();});
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float dt) {
        if (minecraft.level==null) super.extractBackground(g,x,y,dt);
        g.fill(0,0,width,height,0x75081018);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        for (var e : EDITABLE) {
            if (e!=selected && e!=Element.TAB && HudLayoutConfig.state(e).visible()) draw(g,e,false);
        }
        draw(g,selected,true);
        if (guideX>=0) g.fill(guideX,0,guideX+1,height,0xff71ecff);
        if (guideY>=0) g.fill(0,guideY,width,guideY+1,0xff71ecff);
        if (beforeDrag!=null) return;
        g.fill(0,0,width,25,0xba0a111a);
        g.fill(0,height-40,width,height,0xcf0a111a);
        if (expanded) g.fill(0,22,Math.min(136,width/3+10)+10,26+16*rows+(rows<EDITABLE.size()?16:0),0xde0a111a);
        var b=rect(selected);
        String status=label(selected).getString()+"  "+b.x()+", "+b.y()+"   "+Math.round(HudLayoutConfig.state(selected).scale()*100)+"%";
        g.centeredText(font,status,width/2,height-36,0xffffda87);
        if (width > 650) g.centeredText(font,font.plainSubstrByWidth(text("gestures").getString(),width-445),
                width/2 + 25,10,0xffdeefff);
        super.extractRenderState(g,mx,my,dt);
    }
    private void draw(GuiGraphicsExtractor g,Element e,boolean active) {
        var b=rect(e);
        if (b.w()<=0 || b.h()<=0) return;
        HudSamples.draw(g,font,e,b);
        int c=active?0xffffce67:0x6673bbd6;
        if (!HudLayoutConfig.state(e).visible()) {
            g.fill(b.x(),b.y(),b.x()+b.w(),b.y()+b.h(),0x99101010);
            c=0xffff8383;
        }
        int x=b.x(),y=b.y(),r=x+b.w(),bottom=y+b.h();
        g.fill(x,y,r,y+1,c);g.fill(x,bottom-1,r,bottom,c);
        g.fill(x,y,x+1,bottom,c);g.fill(r-1,y,r,bottom,c);
    }
}
