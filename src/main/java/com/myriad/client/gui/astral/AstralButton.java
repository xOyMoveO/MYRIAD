package com.myriad.client.gui.astral;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FriendsButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.client.sounds.SoundManager;
import static com.myriad.client.gui.astral.Astral.*;

/** Native focus, narration and keyboard/mouse dispatch. Decorations are never separate hit targets. */
public final class AstralButton extends Button {
    private static final int PRESS_MS=95, RIPPLE_MS=260;
    private final boolean selected;
    private final String symbol;
    private Button original;
    // Never inferred from the current screen: vanilla wrappers share this class.
    private Face material;
    public AstralButton material(Face face) {
        material = face;
        return this;
    }
    boolean usesMaterial() { return material != null; }
    private boolean inside;
    private long down;
    private float hoverLevel;
    private long lastFrameMs;
    public AstralButton(int x,int y,int w,int h,Component label,boolean selected,Runnable action) {
        this(x,y,w,h,label,selected,null,b->action.run());
    }
    public AstralButton(int x,int y,int w,int h,Component label,boolean selected,String symbol,OnPress action) {
        super(x,y,w,h,label,action,DEFAULT_NARRATION);
        this.selected=selected;
        this.symbol=symbol;
        if(symbol!=null || Minecraft.getInstance().font.width(label)>w-10) setTooltip(Tooltip.create(label));
    }
    public boolean isSelected() { return selected; }

    /** Keep native layout, state, narration, icon badges and input handlers on the original widget. */
    public interface NativeStyle {
        void myriad$useAstralStyle(String icon);
    }
    public static void style(Button button) {
        if (!(button instanceof NativeStyle widget)) return;
        if (button instanceof Button.Plain) widget.myriad$useAstralStyle(null);
        else if (button instanceof FriendsButton) widget.myriad$useAstralStyle("friends");
        // Disabled actions have a separate tinted label. Its translation key stays the same.
        else if (button.getMessage().getContents() instanceof TranslatableContents text) {
            switch (text.getKey()) {
                case "menu.reportBugs" -> widget.myriad$useAstralStyle("bug");
                case "menu.sendFeedback" -> widget.myriad$useAstralStyle("feedback");
                case "menu.playerReporting" -> widget.myriad$useAstralStyle("report");
            }
        }
    }

    /** Only for static vanilla actions. Preserve the delegate and original mouse or keyboard event. */
    public static AstralButton wrap(Button button) {
        var themed=new AstralButton(button.getX(),button.getY(),button.getWidth(),button.getHeight(),
                button.getMessage(),false,null,b->{});
        themed.original=button;
        themed.active=button.active;
        themed.visible=button.visible;
        return themed;
    }
    @Override public void playDownSound(SoundManager sounds) { UiSounds.confirm.run(); }
    @Override public void onPress(InputWithModifiers input) {
        down=System.nanoTime();
        if (original==null) super.onPress(input);
        else if (original.visible && original.active) original.onPress(input);
    }
    @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial) {
        float elapsed=active && down!=0?(System.nanoTime()-down)/1_000_000f:Float.POSITIVE_INFINITY;
        boolean hot=isHovered(), pressed=elapsed<PRESS_MS;
        boolean animate=material == null ? active && enabled() && motion() && !Option.FLASH_LIMIT.on()
                : active && !com.myriad.client.gui.polish.PolishMotion.reduced();
        long nowMs=MenuMotion.nowMs();
        float dt=lastFrameMs==0L?0.016f:Math.clamp((nowMs-lastFrameMs)/1000f,0.001f,0.1f);
        lastFrameMs=nowMs;
        boolean lit=active && (hot || isFocused());
        if (!animate) hoverLevel=lit?1f:0f;
        else hoverLevel+=((lit?1f:0f)-hoverLevel)*Math.min(1f,dt*14f);
        float wave=animate && down!=0?elapsed*Option.UI_SPEED.value()/(100f*RIPPLE_MS):1;
        if(!pressed && wave>=1) down=0;
        if (active && hot && !inside) UiSounds.hover.run();
        inside=hot;
        int x=getX(), y=getY()+(pressed && animate?1:0), w=getWidth(), h=getHeight();
        boolean focused=isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
        if (material != null) {
            h -= y-getY();
            Face fit = ButtonSkin.fitFace(material,w,h,Minecraft.getInstance().font.width(getMessage()));
            ButtonSkin.draw(g,fit,x,y,w,h,active,hoverLevel,selected && material!=Face.PRIMARY,pressed,focused);
            if (symbol != null) toolIcon(g,symbol,x,y,w,h,active);
            else label(g,getMessage(),x+w/2,y+h/2,w-Math.min(w/5,12),Math.max(1,h*.046f),active?WHITE:MUTED);
            return;
        }
        if(symbol!=null) {
            toolFrame(g,x,y,w,h,active,hot,pressed,focused);
            if(hoverLevel>0.03f && active) {
                int a=Math.round(hoverLevel*0x78);
                g.fill(x+2,y+1,x+w-2,y+2,(a<<24)|(GOLD&0x00ffffff));
            }
            if(wave<1) ripple(g,x,y,w,h,wave);
            toolIcon(g,symbol,x,y,w,h,active);
        } else {
            int room=drawAction(g,this,y,selected,pressed,focused);
            if(hoverLevel>0.03f && active) {
                MenuMotion.drawButtonFx(g,x,y,w,h,true,selected,hoverLevel,0L);
            }
            if(wave<1) {
                // Both inlays respond equally to keyboard and pointer activation. Keep the label clear.
                int edge=(w-room)/2;
                ripple(g,x,y,edge,h,wave);
                ripple(g,x+w-edge,y,edge,h,wave);
            }
        }
    }

    public static int drawAction(GuiGraphicsExtractor g,Button action,int y,boolean selected,boolean pressed,boolean focused) {
        int x=action.getX(),w=action.getWidth(),h=action.getHeight();
        button(g,x,y,w,h,action.active,action.isHovered(),selected,pressed,focused);
        int room=w-Math.min(w/3,h*4/3);
        label(g,heading(action.getMessage()),x+w/2,y+h/2,room,Math.max(1,h*.046f),action.active?WHITE:MUTED);
        return room;
    }

    public static void toolFrame(GuiGraphicsExtractor g,int x,int y,int w,int h,
                                 boolean active,boolean hot,boolean pressed,boolean focused) {
        g.fill(x,y,x+w,y+h,pressed?0xf1073041:active && (hot||focused)?0xd6195d70:0xb0081427);
        g.outline(x,y,w,h,!active?0x88607891:focused?accent():hot?GOLD:0x99937851);
    }

    public static void toolIcon(GuiGraphicsExtractor g,String symbol,int x,int y,int w,int h,boolean active) {
        int size=Math.min(w,h)*2/3;
        icon(g,symbol,x+(w-size)/2,y+(h-size)/2,size);
        if (!active) g.fill(x+1,y+1,x+w-1,y+h-1,0x88081427);
    }

    private static void ripple(GuiGraphicsExtractor g,int x,int y,int w,int h,float wave) {
        if(w<4 || h<6) return;
        g.enableScissor(x+1,y+1,x+w-1,y+h-1);
        var pose=g.pose();
        pose.pushMatrix().translate(x+w*.5f,y+h*.5f).scale(w/32f,h/32f).rotate((float)Math.PI/4);
        for(int i=0;i<2;i++) {
            float t=wave-i*.18f;
            if(t<0) break;
            int radius=2+Math.round(13*Timeline.ease(t));
            int alpha=Math.round((1-t)*(i==0?180:90));
            g.outline(-radius,-radius,radius*2,radius*2,alpha<<24 | 0xb3fff5);
        }
        pose.popMatrix();
        g.disableScissor();
    }
}
