package com.myriad.client.gui.polish;

import static com.myriad.client.gui.polish.PolishDraw.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Opt-in paint only. The widget owns activation, focus, tooltip, narration and its full rectangular hit area.
 * Source artboards are 400 × 96, with 84 px end caps. Tall cards use a separate vertical split.
 */
public final class ButtonSkin {
    public enum Face {
        PRIMARY, SECONDARY, DANGER, BACK, TAB, ICON, COMPACT, ROW, CARD, FIELD, TOGGLE, SLOT, RAIL, PRIMARY_SMALL
    }
    public enum Mark { ROSTER, POSE, ARCHIVE, MACHINE, PRACTICE, WATCH, PEOPLE, LESSON }
    private static final Identifier SHEET = Identifier.parse("myriad:textures/gui/polish/buttons.png");
    private static final Identifier MARKS = Identifier.parse("myriad:textures/gui/polish/emblems.png");
    private static final int W = 400, H = 96, END = 84, CUT = 28, TW = W * 5, TH = H * Face.values().length;
    private static ResourceManager owner;
    private static boolean available, marks;

    private ButtonSkin() {}

    public static Face action(Component name, boolean main) {
        if (name.getContents() instanceof TranslatableContents t) {
            String key = t.getKey();
            if (key.equals("gui.back") || key.equals("gui.cancel") || key.endsWith(".back")
                    || key.endsWith(".cancel") || key.equals("myriad.settings461.undo")) return Face.BACK;
        }
        return main ? Face.PRIMARY : Face.SECONDARY;
    }

    /** Only reduce the ornament. Keep type, hit area and narration intact. */
    public static Face fitFace(Face face,int width,int height,int textWidth) {
        if (face == Face.PRIMARY && textWidth + height + 5 > width) return Face.PRIMARY_SMALL;
        if (face == Face.BACK && textWidth + height + 2 > width) return Face.COMPACT;
        if (face == Face.SECONDARY && textWidth + height/2 + 4 > width) return Face.COMPACT;
        return face;
    }

    private static boolean loaded() {
        var resources = Minecraft.getInstance().getResourceManager();
        if (resources != owner) {
            owner = resources;
            available = resources.getResource(SHEET).isPresent();
            marks = resources.getResource(MARKS).isPresent();
        }
        return available;
    }

    public static void draw(GuiGraphicsExtractor g, Face face, int x, int y, int w, int h,
                            boolean enabled, boolean hot, boolean selected, boolean pressed, boolean focused) {
        draw(g, face, x, y, w, h, enabled, hot ? 1f : 0f, selected, pressed, focused);
    }

    public static void draw(GuiGraphicsExtractor g, Face face, int x, int y, int w, int h,
                            boolean enabled, float hover, boolean selected, boolean pressed, boolean focused) {
        if (w <= 0 || h <= 0) return;
        float level = enabled ? Math.clamp(hover, 0f, 1f) : 0;
        if (face == Face.SECONDARY && (w < 38 || w <= 2 * h)) face = Face.COMPACT;
        boolean down = pressed && enabled;
        int state = !enabled ? 4 : down ? 3 : selected ? 2 : 0;
        if (w < 7 || h < 7 || !loaded()) {
            g.fill(x, y, x+w, y+h, !enabled ? PANEL : down ? INK : selected || level > .4f ? 0xff135963 : RAISED);
            if (w > 2 && h > 2) g.outline(x, y, w, h, focused ? TEXT : !enabled ? MUTED
                    : face == Face.DANGER ? DANGER : selected ? GOLD : JADE);
            return;
        }
        if (!down && !selected && level >= .995f) state = 1;
        surface(g, face, x, y, w, h, state, 255);
        if (level > .015f && !down && state != 1) {
            surface(g, face, x, y, w, h, 1, Math.round((selected ? 95 : 255)*level));
        }
        // Visual selection survives hover/press. The keyboard cursor has its own paired brackets.
        if (selected && w >= 12) {
            int center = x + w/2, length = Math.clamp(w/6, 3, 24), bottom = y+h-2;
            if (face == Face.ROW || face == Face.TOGGLE) {
                g.fill(x+1,y+3,x+3,y+h-3,JADE);
            } else {
                g.fill(center-length,bottom,center+length,bottom+1,GOLD);
                if (face == Face.TAB && h >= 14) diamond(g,center,bottom-1,GOLD,true);
            }
        }
        if (focused && w >= 10 && h >= 8) {
            int dx = Math.min(w/5, Math.max(3,face==Face.PRIMARY ? h*3/4 : h/2)), dy = Math.clamp(h/5,2,5);
            int l = x+dx, r = x+w-dx, top = y+1, bottom=y+h-1;
            int len = Math.min(Math.max(2,w/7),11);
            for (int i=0;i<2;i++) {
                int a = i==0 ? l : r-1;
                g.fill(a,top,a+1,top+dy,TEXT);
                g.fill(a,bottom-dy,a+1,bottom,TEXT);
                int b = i==0 ? l : r-len;
                g.fill(b,top,b+len,top+1,TEXT);
                g.fill(b,bottom-1,b+len,bottom,TEXT);
            }
        }
    }

    private static void surface(GuiGraphicsExtractor g, Face face, int x, int y, int w, int h, int state, int opacity) {
        int u = W*state, v = H*face.ordinal(), color = opacity<<24 | 0xffffff;
        if (face == Face.ICON) {
            int size = Math.min(w,h);
            piece(g,x+(w-size)/2,y+(h-size)/2,size,size,u,v,H,H,color);
            return;
        }
        boolean card = face == Face.CARD || face == Face.SLOT;
        int end = Math.min((w-1)/2, card ? Math.min(20,w/3) :
                Math.min(w/3, Math.max(2,h*END/H)));
        if (card && h > 26) {
            int dy = Math.min(7,h/4);
            strip(g,x,y,w,dy,end,u,v,CUT,color);
            strip(g,x,y+dy,w,h-2*dy,end,u,v+CUT,H-2*CUT,color);
            strip(g,x,y+h-dy,w,dy,end,u,v+H-CUT,CUT,color);
        } else strip(g,x,y,w,h,end,u,v,H,color);
    }

    private static void strip(GuiGraphicsExtractor g, int x,int y,int w,int h,int end,int u,int v,int sh,int color) {
        piece(g,x,y,end,h,u,v,END,sh,color);
        piece(g,x+end,y,w-2*end,h,u+END,v,W-2*END,sh,color);
        piece(g,x+w-end,y,end,h,u+W-END,v,END,sh,color);
    }

    private static void piece(GuiGraphicsExtractor g,int x,int y,int w,int h,int u,int v,int sw,int sh,int color) {
        g.blit(RenderPipelines.GUI_TEXTURED,SHEET,x,y,u,v,w,h,sw,sh,TW,TH,color);
    }

    /** Optional emblems yield to the full label before any elision or font reduction. */
    static void caption(GuiGraphicsExtractor g, Face face, Mark mark, Component msg,
                        int x,int y,int w,int h,int color) {
        var font = Minecraft.getInstance().font;
        int safe = Math.min(6, Math.max(1,(w-7)/2));
        if (face == Face.COMPACT || w < 38) safe = Math.min(2,safe);
        int size = Math.clamp(h-7,9,13), width = font.width(msg);
        boolean show = mark != null && h >= 15 && width+size+5 <= w-2*safe && loaded() && marks;
        int reserve = show ? size+5 : 0;
        var label = fit(font,msg,w-2*safe-reserve);
        int start=x+(w-font.width(label)-reserve)/2;
        if (face == Face.RAIL && show) start=x+Math.min(8,(w-width-reserve)/2);
        if (show) g.blit(RenderPipelines.GUI_TEXTURED, MARKS, start,y+(h-size)/2,mark.ordinal()*64,0,
                size,size,64,64,512,64,color == MUTED ? MUTED : face==Face.RAIL ? JADE : GOLD);
        g.text(font,label,start+reserve,y+(h-8)/2,color,false);
    }
}
