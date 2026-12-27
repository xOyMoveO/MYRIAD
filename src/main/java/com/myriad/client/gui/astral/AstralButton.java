package com.myriad.client.gui.astral;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.client.sounds.SoundManager;
import static com.myriad.client.gui.astral.Astral.*;

/** Native focus, narration and keyboard/mouse dispatch. Decorations are never separate hit targets. */
public final class AstralButton extends Button {
    private final boolean selected;
    private final String symbol;
    private boolean inside;
    private long down;
    public AstralButton(int x,int y,int w,int h,Component label,boolean selected,Runnable action) {
        this(x,y,w,h,label,selected,null,b->action.run());
    }
    public AstralButton(int x,int y,int w,int h,Component label,boolean selected,String symbol,OnPress action) {
        super(x,y,w,h,label,action,DEFAULT_NARRATION);
        this.selected=selected;
        this.symbol=symbol;
        if(symbol!=null || Minecraft.getInstance().font.width(label)>w-10) setTooltip(Tooltip.create(label));
    }
    @Override public void playDownSound(SoundManager sounds) { UiSounds.confirm.run(); }
    @Override public void onPress(InputWithModifiers input) {
        down=System.nanoTime();
        super.onPress(input);
    }
    @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial) {
        boolean hot=isHovered(), pressed=down!=0 && System.nanoTime()-down<95_000_000L;
        if (active && hot && !inside) UiSounds.hover.run();
        inside=hot;
        int x=getX(), y=getY()+(pressed && motion()?1:0), w=getWidth(), h=getHeight();
        boolean focused=isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
        if(symbol!=null) {
            g.fill(x,y,x+w,y+h,hot||focused?0xd6195d70:0xb0081427);
            g.outline(x,y,w,h,focused?JADE:hot?GOLD:0x99937851);
            int size=h*2/3;
            icon(g,symbol,x+(w-size)/2,y+(h-size)/2,size);
        } else {
            button(g,x,y,w,h,active,hot,selected,pressed,focused);
            int room=w-Math.min(w/3,h*4/3);
            label(g,heading(getMessage()),x+w/2,y+h/2,room,Math.max(1,h*.046f),active?WHITE:MUTED);
        }
    }
}
