package com.myriad.client.gui.astral;

import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import static com.myriad.client.gui.astral.Astral.*;

/** Resource loading and the skippable title sequence share a clock but never own the reload. */
public final class Opening {
    private static boolean first=true;
    private static long loadingStarted;
    private Timeline sequence;
    public static void loading(GuiGraphicsExtractor g,float progress) {
        if (loadingStarted==0) loadingStarted=System.nanoTime();
        int w=g.guiWidth(), h=g.guiHeight(), cx=w/2, cy=h/2;
        // No textures or fonts until the resource manager has finished applying the packs.
        g.fillGradient(0,0,w,h,INK,0xff152946);
        float t=motion()?(System.nanoTime()-loadingStarted)/1e9f:0;
        stars(g,w,h,t,72);
        int r=Math.max(9,h/12);
        for(int i=0;i<42;i++) {
            double angle=2*Math.PI*i/42+t*.5;
            int x=(int)(cx+Math.cos(angle)*r*2), y=(int)(cy+Math.sin(angle)*r*.62-(x-cx)*.35);
            g.fill(x,y,x+2,y+1,i<progress*42?GOLD:0x6066aaa8);
        }
        var pose=g.pose();
        pose.pushMatrix().translate(cx,cy).scale(.56f,1).rotate(.785398f);
        g.fill(-r,-r,r,r,0xff218293);
        g.fill(-r,-r,0,0,JADE);
        g.fill(0,0,r,r,0xff10536d);
        g.outline(-r,-r,r*2,r*2,GOLD);
        pose.popMatrix();
        int l=w/3;
        g.fill(l,h*4/5,w-l,h*4/5+2,0xff33445b);
        if(Float.isFinite(progress)) g.fill(l,h*4/5,l+(int)((w-2*l)*Math.clamp(progress,0,1)),h*4/5+2,JADE);
    }
    public void enter() {
        if(!first) return;
        first=false;
        boolean full=!Option.UI_SEEN.on() && Option.UI_INTRO.value()==0;
        if(!Option.UI_SEEN.on()) Option.UI_SEEN.set(1);
        if(Option.UI_INTRO.value()==2 || !motion()) return;
        long spent=loadingStarted==0?0:(System.nanoTime()-loadingStarted)/1_000_000;
        int ms=full?(int)Math.max(0,7000-spent):1900;
        if(ms>0) start(ms);
    }
    public void replay() { start(7000); }
    private void start(int ms) {
        skip();
        sequence=new Timeline(ms).at(ms/3,UiSounds.crystal).at(ms*5/6,UiSounds.open);
    }
    public boolean skip() {
        if(sequence==null) return false;
        UiSounds.skip.run();
        sequence.close();
        sequence=null;
        return true;
    }
    public static void stars(GuiGraphicsExtractor g,int w,int h,float seconds,int count) {
        for(int i=0;i<count;i++) {
            int x=(i*7919+17)%w, y=h-1-(int)((i*577L+seconds*(2+i%8))%h);
            int size=i%13==0?2:1;
            g.fill(x,y,x+size,y+size,(i%5==0?0xb5f5df96:0x8851e6da));
        }
    }
    public void draw(GuiGraphicsExtractor g,int w,int h,int lx,int ly,int lw,int lh) {
        if (sequence==null) return;
        float t=sequence.advance(motion(),Option.UI_SPEED.value()/100f);
        if(t>=1) { skip(); return; }
        float fade=1-Math.clamp((t-.7f)/.3f,0,1);
        g.nextStratum();
        g.fill(0,0,w,h,(int)(fade*255)<<24 | 0x080f20);
        stars(g,w,h,t*7,100);
        int s=h/3;
        float in=Timeline.ease(Math.clamp((t-.12f)*2.5f,0,1));
        for(int i=0;i<48;i++) {
            double a=i*2.4+t*2, radius=(1-in)*h*.53;
            int x=(int)(w/2+Math.cos(a)*radius), y=(int)(h/2+Math.sin(a)*radius*.72);
            if(in<1) g.fill(x,y,x+3,y+3,i%4==0?GOLD:JADE);
        }
        if(t<.72f) {
            int d=(int)(s*in);
            image(g,"sigil",w/2-d/2,h/2-d/2,d,d);
        } else {
            float move=Timeline.ease((t-.72f)/.28f);
            image(g,"logo",Math.round((w-lw)/2f*(1-move)+lx*move),
                    Math.round((h-lh)/2f*(1-move)+ly*move),lw,lh);
        }
        label(g,text("skip"),w/2,h-16,w-20,1,MUTED);
    }
}
