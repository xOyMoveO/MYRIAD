package com.myriad.client.hud;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.myriad.character.skills.qinuo.OrbitRules;
import com.myriad.client.hud.CombatHudRoleStatus.Row;
import com.myriad.client.state.QinuoClient;
import java.util.*;
import com.myriad.client.RespawnSpectatorView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class QinuoHud {
    private static final int BLUE=0xFF62E4FF, ORANGE=0xFFFFA847;
    private QinuoHud() {}
    private static Component text(String id,Object... values) { return Component.translatable("qinuo."+id,values); }

    static List<Row> rows(CombatHudState.Snapshot state) {
        var v=QinuoClient.view();
        if (v==null) return List.of();
        var rows=new ArrayList<Row>();
        if (v.mode()==3) rows.add(new Row(text("armor",(v.timer()+19)/20,v.boost()),BLUE,v.timer()/240f));
        else if (v.core()>0) rows.add(new Row(text("fort",v.core(),v.wall(),(v.timer()+19)/20),ORANGE));
        else if (v.remote()) rows.add(new Row(text("link",(int)state.health(),(v.timer()+19)/20,skillCap(2)),ORANGE));
        else rows.add(new Row(text("energy",v.energy(),v.capacity(),v.charges()),BLUE));
        rows.add(new Row(text("guns",v.selected()==0?"▶":"",text("status."+v.left()/10),v.left()%10,
                v.selected()==1?"▶":"",text("status."+v.right()/10),v.right()%10),BLUE));
        return rows;
    }
    static void draw(GuiGraphicsExtractor gui,Font font) {
        var v=QinuoClient.view();
        if (v==null) return;
        int x=gui.guiWidth()/2, y=gui.guiHeight()/2;
        var gun=OrbitRules.Gun.values()[v.gun()];
        var title=v.mode()==0?text("gun."+v.gun()).copy().append("  "+v.ammo()+"/"+gun.capacity):text("mode."+v.mode(),skillCap(0),skillCap(1));
        gui.centeredText(font,title,x,y+24,0xFFE6F6FF);
        int gap=7+v.spread()+v.recoil();
        for (int sign:new int[]{-1,1}) {
            int px=x+gap*sign;
            gui.fill(px-2,y,px+2,y+1,0xBEA4EDFF);
        }
        gui.fill(x-51,y+35,x+51,y+40,0xCC091223);
        gui.fill(x-50,y+36,x-50+v.energy()*100/v.capacity(),y+39,BLUE);
        for (int threshold:new int[]{40,80}) {
            int px=x-50+threshold*100/v.capacity();
            gui.fill(px,y+34,px+1,y+41,ORANGE);
        }
        if (v.reload()>0 && v.mode()==0) {
            var source=OrbitRules.Gun.values()[v.source()];
            gui.fill(x-50,y+15,x+50,y+19,0xDD122132);
            gui.fill(x-50+(source.perfect-source.window)*100/source.reload,y+15,x-50+source.perfect*100/source.reload,y+19,BLUE);
            int latch=x-50+(v.reload()-1)*100/source.reload;
            gui.fill(latch-1,y+13,latch+1,y+21,0xFFFFFFFF);
        } else if ((v.left()/10==4 || v.right()/10==4) && v.energy()>=30
                && OrbitRules.tier(v.energy())>OrbitRules.tier(v.energy()-30)) gui.centeredText(font,text("repair"),x,y+13,ORANGE);
        if (v.alarm()!=0) gui.centeredText(font,text("alert"),x+Integer.signum(v.alarm())*58,y-8,ORANGE);
        if (v.damage()>0) {
            float yaw = com.myriad.client.state.RemotePilot.active()
                    ? com.myriad.client.state.RemotePilot.yaw() : RespawnSpectatorView.panelYaw();
            double bearing=Math.toRadians(v.damage()-181-yaw);
            int dx=x-(int)(Math.sin(bearing)*33),dy=y-(int)(Math.cos(bearing)*33);
            gui.fill(dx-3,dy-2,dx+3,dy+2,0xFFFF674E);
        }
        if (com.myriad.client.state.ClientPreferences.Option.QINUO_LESSONS.on() && v.lesson()>0 && v.lesson()<=8 && v.mode()==0 && v.core()==0 && v.assembly()==0) gui.centeredText(font,text("lesson."+(v.lesson()-1)),x,Math.max(25,y-84),BLUE);
    }
}
