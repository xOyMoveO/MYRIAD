package com.myriad.client.hud;

import com.myriad.MyriadClient;
import com.myriad.client.state.TwinClient;
import com.myriad.network.payload.TwinViewPayload;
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
    private static void swapMeter(GuiGraphicsExtractor g, Font font, TwinViewPayload v, int x, int y) {
        boolean casting = v.progress() > 0;
        int left = casting ? v.progress() : v.swap();
        int accent = casting ? 0xFFFFD884 : v.body() == 0 ? 0xFF72ECE0 : 0xFFFF9978;
        int tenths = (left + 1) / 2;
        Component status = casting ? text("switching") : left == 0 ? text("ready")
                : text("cooling", tenths / 10, tenths % 10);
        var key = MyriadClient.KEY_SKILL_F;
        var label = text(v.body() == 0 ? "swap_wei" : "swap_zuo",
                key.isUnbound() ? text("unbound") : key.getTranslatedKeyMessage(), status);
        int half = Math.max(43, font.width(label) / 2 + 6);
        int filled = Math.round(2 * half * Math.clamp(1f - left / (float)Math.max(1, v.duration()), 0f, 1f));
        g.fill(x-half-1, y-2, x+half+1, y+12, 0xCF131322);
        g.fill(x-half, y+9, x+half, y+11, 0xFF524550);
        if (filled > 0) g.fill(x-half, y+9, x-half+filled, y+11, accent);
        g.centeredText(font, label, x, y, left == 0 || casting ? accent : 0xFFFFF0D4);
    }

    static void draw(GuiGraphicsExtractor g,Font font) {
        var v=TwinClient.view();
        if (v==null) return;
        int x=g.guiWidth()/2,y=g.guiHeight()/2;
        float angle=net.minecraft.util.Mth.wrapDegrees(v.bearing()-net.minecraft.client.Minecraft.getInstance().player.getYRot());
        String arrow="↑↗→↘↓↙←↖".substring(Math.floorMod(Math.round(angle/45),8),Math.floorMod(Math.round(angle/45),8)+1);
        if (!TWIN_ARROWS.on() && v.solo()==0) arrow="";
        int gold=0xFFFFD884;
        if (v.solo()==0) swapMeter(g, font, v, x, y+13);
        if (v.command()>=6) {
            for(int i=0;i<5;i++) g.centeredText(font,text("cmd"+i),x+(i==1?-55:i==2?55:0),
                    y+(i==0?-34:i==3?34:0),TwinClient.choice()==6+i?gold:-1);
            return;
        }
        Component msg=v.solo()>0?text("solo",sec(v.solo()),arrow,v.distance(),v.channel()*100/40):
                text("pair",arrow,v.distance(),text("cmd"+v.mode()),sec(v.r()),v.attack());
        g.centeredText(font,msg,x,y+29,v.solo()>0?0xFFFF9978:gold);
        if (v.solo()==0 && v.alert()!=0) g.centeredText(font,text("alert"+Integer.numberOfTrailingZeros(v.alert())),x,y-36,0xFFFF754A);
        if (v.fatigue()>0) g.centeredText(font,text("tired",sec(v.fatigue())),x,y-49,gold);
        if (TWIN_RELAY.on() && (v.mark()>0 || v.finish()>0)) g.centeredText(font,text(v.finish()>0?"finish":"mark",sec(v.finish()>0?v.finish():v.mark())),x,y-24,gold);
        if (v.solo()==0 && TWIN_LESSONS.on() && v.lesson()>0 && v.lesson()<=7) g.centeredText(font,text("lesson"+v.lesson()),x,Math.max(18,y-75),0xFFFFE6B3);
    }
}
