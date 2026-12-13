package com.myriad.client.gui;

import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ClientOptionsScreen extends Screen {
    private final Screen parent;
    private int page, offset, maxOffset;

    public ClientOptionsScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }
    static Component text(String key,Object... args) {
        return Component.translatable("myriad.options."+key,args);
    }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    private Button button(Component label,int x,int y,int w,Runnable action) {
        return addRenderableWidget(Button.builder(label,b -> action.run()).bounds(x,y,w,20).build());
    }
    private static Component toggle(String key, boolean on) {
        return text(key,Component.translatable(on ? "options.on" : "options.off"));
    }
    private record Item(String key, Option option, Element element) {}
    private List<Item> items() {
        var list = new ArrayList<Item>();
        if (page==0) {
            list.add(new Item("editor",null,null));
            list.add(new Item("hud_reset",null,null));
            list.add(new Item("minimap",null,Element.MINIMAP));
            list.add(new Item("team",null,Element.TEAM));
            list.add(new Item("stats",null,Element.COMBAT_STATS));
            list.add(new Item("dps",null,Element.DPS));
        }
        if (page==1) list.add(new Item("bars",null,Element.WORLD_BARS));
        if (page==2) list.add(new Item("hit",null,Element.FEEDBACK));
        for (var o : Option.values()) if (o.page==page)
            list.add(new Item(o.name().toLowerCase(Locale.ROOT),o,null));
        return list;
    }
    @Override protected void init() {
        clearWidgets();
        int w=Math.min(360,width-12), x=(width-w)/2, third=(w-8)/3, half=(w-4)/2;
        for (int i=0;i<3;i++) {
            int tab=i;
            button(text("page"+i),x+i*(third+4),25,third,()->{ page=tab;offset=0;init(); }).active=i!=page;
        }
        var items=items();
        int rows=Math.max(1,(height-98)/24);
        maxOffset=Math.max(0,(items.size()+1)/2-rows);
        offset=Math.clamp(offset,0,maxOffset);
        for (int i=0; i<rows*2 && i+offset*2<items.size();i++) {
            Item item=items.get(i+offset*2);
            int left=x+(i%2)*(half+4),y=52+i/2*24;
            String key=item.key();
            var o=item.option();
            var hint=Tooltip.create(text(key+".hint"));
            if (o!=null && o.max>2) {
                var slider=new AbstractSliderButton(left,y,half,20,text(key,o.value()),(o.value()-o.min)/(double)(o.max-o.min)) {
                    private int percent() { return o.min+(int)Math.round(value*(o.max-o.min)); }
                    @Override protected void updateMessage() { setMessage(text(key,percent())); }
                    @Override protected void applyValue() { if (o.value()!=percent()) o.set(percent()); }
                };
                slider.setTooltip(hint);
                addRenderableWidget(slider);
                continue;
            }
            Component label=item.element()!=null ? toggle(key,HudLayoutConfig.state(item.element()).visible())
                    : o==Option.EFFECTS ? text(key,text("quality"+o.value()))
                    : o!=null ? toggle(key,o.on()) : text(key);
            button(label,left,y,half,()->{
                if (key.equals("editor")) { minecraft.gui.setScreen(new HudEditorScreen(this)); return; }
                if (key.equals("hud_reset")) { confirm(key, HudLayoutConfig::resetAll); return; }
                if (item.element()!=null) HudLayoutConfig.toggle(item.element());
                else if (o==Option.EFFECTS) o.set((o.value()+1)%3);
                else o.toggle();
                init();
            }).setTooltip(hint);
        }
        button(text("reset_page"),x,height-26,third,()->confirm("reset_page",()->ClientPreferences.get().resetPage(page)));
        button(text("reset_all"),x+third+4,height-26,third,()->confirm("reset_all",ClientPreferences.get()::resetAll));
        button(Component.translatable("gui.done"),x+2*(third+4),height-26,third,this::onClose);
    }

    private void confirm(String key,Runnable action) {
        minecraft.gui.setScreen(new ConfirmScreen(ok -> {
            if (ok) action.run();
            minecraft.gui.setScreen(this);
        },text(key),text(key+".confirm")));
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if (maxOffset==0 || dy==0) return super.mouseScrolled(x,y,dx,dy);
        offset+=dy>0?-1:1;
        init();
        return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor gui,int mx,int my,float dt) {
        super.extractRenderState(gui,mx,my,dt);
        gui.centeredText(font,title,width/2,9,0xffffffff);
        if (ClientPreferences.get().failed()) gui.centeredText(font,text("failed"),width/2,height-39,0xffff8787);
        else if (maxOffset>0) gui.centeredText(font,text("scroll",offset+1,maxOffset+1),width/2,height-39,0xffdddddd);
    }
}
