package com.myriad.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PolishDraw;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Paint the shipped surfaces with fixed state inputs. Actual keyboard and pointer paths run separately in PanelGallery. */
final class ButtonExamples extends Screen {
    private static final String[][] STATES = {
            {"常态","悬停","焦点","按下","选中","禁用"},
            {"Idle","Hover","Focus","Press","Selected","Disabled"}
    };
    private static final String[][] LABELS = {
            {"确认","详情","移除","返回","技能","","+","近期","档案","选择","动效","分支","训练","购买"},
            {"Apply","Details","Remove","Back","Skills","","+","Recent","Profile","Select","Motion","Path","Practice","Buy"}
    };
    private final int language, page;

    ButtonExamples(boolean english,int page) {
        super(Component.literal("MYRIAD"));
        this.language = english ? 1 : 0;
        this.page = page;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        g.fill(0,0,width,height,PolishDraw.INK);
        int col = Math.min(122,(width-16)/6);
        int row = Math.min(32,(height-40)/7);
        int left = (width-col*6)/2, top=(height-row*7)/2;
        for(int state=0;state<6;state++) {
            int cx=left+state*col+col/2;
            var name=Component.literal(STATES[language][state]);
            g.text(font,name,cx-font.width(name)/2,top-18,PolishDraw.GOLD,false);
            for(int n=0;n<7;n++) {
                int index=page*7+n;
                Face face=Face.values()[index];
                int y=top+n*row, h=row-5;
                int w=face==Face.ICON || face==Face.COMPACT ? h : col-5;
                int x=cx-w/2;
                ButtonSkin.draw(g,face,x,y,w,h,state!=5,state==1,state==4,state==3,state==2);
                if (face==Face.ICON) {
                    Astral.icon(g,"settings",cx-6,y+h/2-6,12);
                } else {
                    var label=Component.literal(LABELS[language][index]);
                    g.text(font,label,cx-font.width(label)/2,y+(h-8)/2,state==5?PolishDraw.MUTED:PolishDraw.TEXT,false);
                }
            }
        }
    }
}
