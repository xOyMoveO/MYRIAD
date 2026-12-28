package com.myriad.client.gui.astral;

import com.myriad.client.integration.RealmClientParticipation;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Client-only. Gameplay panels remain available with the vanilla shell. */
public final class Astral {
    public static final int GOLD=0xffe8c17a, JADE=0xff51e6da, WHITE=0xfff5f0df,
            MUTED=0xffb3c7de, RED=0xffe85c64, INK=0xff080f20;
    private static final boolean REALM=FabricLoader.getInstance().isModLoaded("zero_realm");
    private static final Map<String,Identifier> textures=new HashMap<>();
    private static ResourceManager owner;
    private Astral() {}
    public static boolean enabled() {
        return (!REALM || RealmClientParticipation.inRealmGame()) && Option.UI_MODE.value()!=2;
    }
    public static boolean title() {
        return !REALM && enabled() && Option.UI_MENU.on() && !Minecraft.getInstance().isDemo();
    }
    /** Cosmetic focus color only. Enemy, ally, resource and warning colors stay semantic. */
    public static int accent() {
        return switch (Option.UI_ACCENT.value()) {
            case 1 -> 0xff85c8ff;
            case 2 -> 0xffffcd7c;
            default -> JADE;
        };
    }

    public static boolean motion() {
        return Option.UI_MODE.value()==0 && Option.UI_QUALITY.value()>0 && Option.ANIMATIONS.on();
    }
    public static Component text(String key,Object... args) {
        return Component.translatable("myriad.ui."+key,args);
    }
    // Keep semantic roles for layout and color. All three inherit the game's current font.
    public static Component heading(Component label) { return label; }
    public static Component body(Component label) { return label; }
    public static Component digits(Component label) { return label; }

    public static void invalidate() { textures.clear(); owner=null; }
    private static Identifier texture(String name) {
        var resources=Minecraft.getInstance().getResourceManager();
        if (owner!=resources) { textures.clear(); owner=resources; }
        if (!textures.containsKey(name)) {
            var id=Identifier.fromNamespaceAndPath("myriad","textures/gui/astral/"+name+".png");
            boolean preloaded = name.equals("starfield") || name.equals("loading_crystal");
            textures.put(name,preloaded || resources.getResource(id).isPresent()?id:null);
        }
        return textures.get(name);
    }
    public static boolean hasTexture(String name) { return texture(name)!=null; }
    public static void image(GuiGraphicsExtractor g,String name,int x,int y,int w,int h) {
        var id=texture(name);
        if (id!=null && w>0 && h>0) g.blit(RenderPipelines.GUI_TEXTURED,id,x,y,0,0,w,h,w,h);
    }
    public static void icon(GuiGraphicsExtractor g,String name,int x,int y,int size) {
        image(g,"icons/"+name,x,y,size,size);
    }
    public static void scene(GuiGraphicsExtractor g,String name,int w,int h) {
        g.fillGradient(0,0,w,h,0xff091529,0xff142541);
        int sw, sh, x, y;
        if (name.equals("starfield")) {
            float cover=Math.max(w/16f,h/9f);
            sw=Math.max(w,Math.round(cover*16f));
            sh=Math.max(h,Math.round(cover*9f));
            x=(w-sw)/2;
            y=(h-sh)/2;
        } else {
            sw=Math.round(h*16f/9);
            boolean fit=name.equals("lobby") && sw>w;
            if (fit) sw=w;
            sh=fit?Math.round(sw*9f/16):h;
            x=name.equals("title")?w-sw:(w-sw)/2;
            y=(h-sh)/2;
        }
        g.enableScissor(0,0,w,h);
        image(g,name,x,y,sw,sh);
        if(x>0) {
            int fade=Math.min(sw/5,120);
            g.pose().pushMatrix().translate(x,h).rotate(-(float)Math.PI/2);
            g.fillGradient(0,0,h,fade,0xff091529,0x00091529);
            g.pose().popMatrix();
        }
        g.disableScissor();
    }
    /** Layered atmospheric vignette that preserves painted mid-ground detail while framing center/footer UI. */
    public static void vignette(GuiGraphicsExtractor g,int w,int h,float strength) {
        if (w<=0 || h<=0 || strength<=0f) return;
        float k=Math.clamp(strength,0f,1.4f);
        int topA=Math.min(255,Math.round(115*k));
        int midA=Math.min(255,Math.round(42*k));
        int botA=Math.min(255,Math.round(200*k));
        int band=h*38/100;
        g.fillGradient(0,0,w,band,(topA<<24)|0x060d1c,(midA<<24)|0x081326);
        g.fillGradient(0,band,w,h,(midA<<24)|0x081326,(botA<<24)|0x050b18);
    }
    static void sharpLayer(GuiGraphicsExtractor g,int w,int h,int percent) {
        var id=texture("title");
        if(id==null || percent<=0) return;
        int sw=Math.round(h*16f/9);
        int tint=(Math.clamp(percent,0,100)*255/100)<<24 | 0xffffff;
        g.blit(RenderPipelines.GUI_TEXTURED,id,w-sw,0,0,0,sw,h,sw,h,tint);
    }
    public static void panel(GuiGraphicsExtractor g,int x,int y,int w,int h) {
        int corner=Math.clamp(h/10,6,12);
        nine(g,"panel",x,y,w,h,128,128,48,48,corner,corner,0xee10213b);
    }
    public static void button(GuiGraphicsExtractor g,int x,int y,int w,int h,boolean active,
                              boolean hovered,boolean selected,boolean pressed,boolean focused) {
        String name=!active?"button_disabled":pressed?"button_pressed":focused?"button_focus":
                hovered?"button_hover":selected?"button_selected":"button_normal";
        nine(g,name,x,y,w,h,256,96,64,36,Math.min(w/4,2*h/3),3*h/8,
                active && (hovered||focused||selected)?0xff115661:0xff142541);
        if (active && (focused || selected) && w > 12 && h > 5) {
            int inset = Math.min(w/3, h);
            g.fill(x+inset,y+h-3,x+w-inset,y+h-2,accent());
        }
    }
    private static void nine(GuiGraphicsExtractor g,String name,int x,int y,int w,int h,
                             int sw,int sh,int sx,int sy,int dx,int dy,int fallback) {
        if (w<=0 || h<=0) return;
        var id=texture(name);
        if (id==null) { g.fill(x,y,x+w,y+h,fallback); g.outline(x,y,w,h,GOLD); return; }
        dx=Math.min(dx,w/2); dy=Math.min(dy,h/2);
        for(int row=0;row<3;row++) for(int col=0;col<3;col++) {
            int dw=col==1?w-2*dx:dx, dh=row==1?h-2*dy:dy;
            if (dw==0 || dh==0) continue;
            g.blit(RenderPipelines.GUI_TEXTURED,id,x+(col==2?w-dx:col*dx),y+(row==2?h-dy:row*dy),
                    col==2?sw-sx:col*sx,row==2?sh-sy:row*sy,dw,dh,col==1?sw-2*sx:sx,row==1?sh-2*sy:sy,sw,sh);
        }
    }
    public static void label(GuiGraphicsExtractor g,Component text,int cx,int cy,int maxWidth,float scale,int color) {
        var f=Minecraft.getInstance().font;
        if(maxWidth<1) return;
        int width=f.width(text);
        float limit=maxWidth/(float)Math.max(1,width);
        // Snap to physical pixels including the parent card's GUI transform. A tight fit should
        // use the available width, not lose half the glyph height at a two-pixel GUI scale.
        float pixels=Minecraft.getInstance().getWindow().getGuiScale() * Math.abs(g.pose().m00());
        float k=Math.min(scale, limit);
        if (pixels>0) {
            float snapped=Math.round(k*pixels)/pixels;
            if (snapped<=limit && Math.abs(k-snapped)<=k*.12f) k=snapped;
        }
        var pose=g.pose();
        pose.pushMatrix().translate(cx,cy).scale(k,k);
        g.text(f,text,-width/2,-4,color,false);
        pose.popMatrix();
    }
}
