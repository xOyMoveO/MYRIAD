package com.myriad.client.render;

import com.myriad.network.payload.EnemyHealthPayload.*;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.network.payload.EnemyHealthPayload.*;

/** Synthetic, screen-local states. Does not touch the world or replace live snapshots. */
public final class HealthPreviewScreen extends Screen {
    private final HealthPlate.Motion[] motions = new HealthPlate.Motion[12];
    private final long start = System.nanoTime();

    public HealthPreviewScreen() {
        super(Component.translatable("health.myriad.preview"));
        for (int i=0;i<motions.length;i++) motions[i] = new HealthPlate.Motion();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g,mouseX,mouseY,partialTick);
        long now = (System.nanoTime()-start)/1000000L + 1000;
        int t = (int)(now % 6000);
        float scale = Math.min(width/516f,height/344f);
        int x0 = Math.round((width-510*scale)/2), y0 = Math.round((height-340*scale)/2);
        g.pose().pushMatrix();
        g.pose().translate(x0,y0);
        g.pose().scale(scale);
        g.fill(0,0,510,340,0xef0b151f);
        g.centeredText(font,title,255,10,0xffffdda0);
        var row = new OverheadControlRow();
        for (int i=0;i<12;i++) {
            int x = 87+i%3*168, y = 66+i/3*74;
            boolean hover = Math.abs((mouseX-x0)/scale-x)<82 && Math.abs((mouseY-y0)/scale-y+9)<36;
            g.fill(x-82,y-45,x+82,y+25,hover?0xff244357:0xff162835);
            g.fill(x-82,y+24,x+82,y+25,hover?0xffe1b06d:0xff355161);
            var e = sample(i,t);
            String name = switch (i) {
                case 0 -> "Aster";
                case 1 -> "Vesper";
                case 2 -> "焚诀";
                case 3 -> "Echo";
                case 4 -> "Sol";
                case 5 -> "Luna";
                case 9 -> "霜兔";
                case 10 -> "裂隙蟹";
                case 11 -> "灵偶";
                default -> "";
            };
            motions[i].update(e,now);
            g.pose().pushMatrix();
            g.pose().translate(x,y);
            HealthPlate.draw(g,font,e,name,HealthPlate.number(e,hover || i==1),i==0,false,motions[i],now);
            g.pose().popMatrix();
            row.offer(i,5,x,y-2,1,scale,e.controls(),0);
            g.centeredText(font,Component.translatable("health.myriad.example."+i),x,y+15,0xffabd0dc);
        }
        row.draw(g,width,height,0);
        g.centeredText(font,Component.translatable("health.myriad.help"),255,322,0xffb2c6ce);
        g.pose().popMatrix();
    }

    private static Entry sample(int i, int t) {
        Kind kind = i<6 ? Kind.HERO : i<9 ? Kind.MINION : i==9 ? Kind.MONSTER : i==10 ? Kind.BOSS : Kind.DUMMY;
        float hp = switch(i) {
            case 0 -> t<1600 ? 2000 : t<2600 ? 1280 : t<4000 ? 650 : 1650;
            case 1 -> 1800; case 2 -> 1370; case 3 -> 890; case 4 -> 2000; case 5 -> 1250;
            case 6 -> 615; case 7 -> 263; case 8 -> 48; case 9 -> 618; case 10 -> 5320;
            default -> 75760;
        };
        float max = i<6 ? 2000 : i<9 ? 665 : i==9 ? 950 : i==10 ? 7600 : 100000;
        Resource resource = i==2 ? t<3500 ? Resource.HEAT : Resource.OVERHEAT : i<6 ? Resource.MANA : Resource.NONE;
        int flags = switch(i) {
            case 4 -> IMMUNE | PROTECTED;
            case 5 -> UNTARGETABLE;
            case 8 -> LAST_HIT;
            default -> 0;
        };
        Controls controls = i==3 ? new Controls(40-t%2000/50,36,18) : Controls.NONE;
        return new Entry(i,new UUID(0,i),hp,max,i==0||i==4||i==6,i==1 && t<3800 ? 800:0,
                controls,kind,12,resource,i==2 ? Math.min(100,t/35) : 62,flags);
    }
}
