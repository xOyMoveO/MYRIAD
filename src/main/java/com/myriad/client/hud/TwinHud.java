package com.myriad.client.hud;

import com.myriad.client.state.TwinClient;
import com.myriad.client.RespawnSpectatorView;
import static com.myriad.client.state.ClientPreferences.Option.*;
import com.myriad.client.hud.CombatHudRoleStatus.Row;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class TwinHud {
    private TwinHud() {}
    static int sec(int ticks) { return (ticks+19)/20; }
    static Component text(String key,Object... args) { return Component.translatable("opera."+key,args); }
    static List<Row> rows(CombatHudState.Snapshot state) {
        var v=TwinClient.view();
        if (v==null) return List.of();
        int a=v.body()==0?v.hp():v.reserve(),b=v.body()==1?v.hp():v.reserve();
        return List.of(new Row(text("zuo",v.body()==0?"◆":"◇",a,sec(v.q1()),sec(v.w1()),sec(v.e1())),0xFFFF9978,a/(float)Math.max(1,v.max())),
                new Row(text("wei",v.body()==1?"◆":"◇",b,sec(v.q2()),sec(v.w2()),sec(v.e2())),0xFF72ECE0,b/(float)Math.max(1,v.max())));
    }
    static void draw(GuiGraphicsExtractor g,Font font) {
        var v=TwinClient.view();
        if (v==null) return;
        int x=g.guiWidth()/2,y=g.guiHeight()/2;
        float angle=net.minecraft.util.Mth.wrapDegrees(v.bearing()-RespawnSpectatorView.panelYaw());
        String arrow="↑↗→↘↓↙←↖".substring(Math.floorMod(Math.round(angle/45),8),Math.floorMod(Math.round(angle/45),8)+1);
        if (!TWIN_ARROWS.on() && v.solo()==0) arrow="";
        int gold=0xFFFFD884;
        if (v.command()>=6) {
            int choice = RespawnSpectatorView.hoverChoice(TwinClient::choice);
            for(int i=0;i<5;i++) g.centeredText(font,text("cmd"+i),x+(i==1?-55:i==2?55:0),
                    y+(i==0?-34:i==3?34:i==4?13:0),choice==6+i?gold:-1);
            return;
        }
        Component msg=v.solo()>0?text("solo",sec(v.solo()),arrow,v.distance(),v.channel()*100/40):
                text("pair",arrow,v.distance(),text("cmd"+v.mode()),sec(v.swap()),sec(v.r()),v.attack());
        g.centeredText(font,msg,x,y+29,v.solo()>0?0xFFFF9978:gold);
        if (v.progress()>0) {
            g.fill(x-30,y+26,x+30,y+29,0xAA211920);
            g.fill(x-30,y+26,x+30-60*v.progress()/v.duration(),y+29,0xFFEB4D39);
        }
        if (v.solo()==0 && v.alert()!=0) g.centeredText(font,text("alert"+Integer.numberOfTrailingZeros(v.alert())),x,y-36,0xFFFF754A);
        if (v.fatigue()>0) g.centeredText(font,text("tired",sec(v.fatigue())),x,y-49,gold);
        if (TWIN_RELAY.on() && (v.mark()>0 || v.finish()>0)) g.centeredText(font,text(v.finish()>0?"finish":"mark",sec(v.finish()>0?v.finish():v.mark())),x,y-24,gold);
        if (v.solo()==0 && TWIN_LESSONS.on() && v.lesson()>0 && v.lesson()<=7) g.centeredText(font,text("lesson"+v.lesson()),x,Math.max(18,y-75),0xFFFFE6B3);
    }
}
