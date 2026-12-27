package com.myriad.client.gui;

import com.myriad.client.hud.BattleScore;
import com.myriad.client.hud.HudOverlay;
import com.myriad.client.hud.CastProgressBar;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudGeometry.Box;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.TeamHudOverlay;
import com.myriad.client.overlay.CombatStatsPanel;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.MinimapOverlay;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Examples for transient overlays never enter a live combat queue or network snapshot. */
final class HudSamples {
    private HudSamples() {}
    static void draw(GuiGraphicsExtractor g,Font f,Element e,Box b) {
        switch(e) {
            case COMBAT -> CombatHudOverlay.drawEditor(g,f);
            case BELT -> HudLayoutConfig.transform(g,e,()->com.myriad.client.hud.TacticalBeltOverlay.drawEditor(g,f));
            case TEAM -> HudLayoutConfig.transform(g,e,()->TeamHudOverlay.preview(g,f));
            case MINIMAP -> HudLayoutConfig.transform(g,e,()->MinimapOverlay.renderPreview(g,f,0,0));
            case TAB -> HudLayoutConfig.transform(g,e,()->MatchTabOverlay.preview(g,f));
            case COMBAT_STATS -> HudLayoutConfig.transform(g,e,()->CombatStatsPanel.render(g,f));
            case PROMPTS -> HudLayoutConfig.transform(g,e,()->CastProgressBar.draw(g,f,
                    ClientOptionsScreen.text("recall").getString(),.64f));
            default -> {
                g.pose().pushMatrix();
                g.pose().translate(b.x(),b.y());
                g.pose().scale(b.scale());
                int w=Math.round(b.w()/b.scale()), h=Math.round(b.h()/b.scale());
                int cx=w/2, cy=h/2;
                switch (e) {
                    case INFO -> {
                        var sample = new BattleScore(false, 372, 3, 2);
                        String side = Component.translatable("faction.myriad.guardian").getString();
                        HudOverlay.infoText(g, f, sample.title(side), 0, 0, 0xff55ffff);
                        HudOverlay.infoText(g, f, sample.line(), 0, 12, 0xffffffff);
                    }
                    case DPS -> {
                        g.fill(0,0,w,h,0xb510131a);
                        g.fill(0,0,2,h,0xffff7043);
                        g.text(f,Component.translatable("hud.myriad.dps",328),5,3,0xffffb067);
                    }
                    case FEEDBACK -> {
                        for(int i=3;i<9;i++) for(int sign:new int[]{-1,1}) {
                            int x=cx+i*sign;
                            g.fill(x,cy+i,x+1,cy+i+1,0xffffffff);
                            g.fill(x,cy-i,x+1,cy-i+1,0xffffffff);
                        }
                    }
                    case FLOATERS -> {
                        g.text(f,"−186",cx-32,cy-10,0xffff7364);
                        g.text(f,"+75",cx+4,cy+3,0xff68eb91);
                    }
                    case TARGET,OBJECTIVE -> {
                        g.centeredText(f,e==Element.TARGET?"Aster   1560 / 2000":ClientOptionsScreen.text("objective").getString(),cx,4,0xffffffff);
                        g.fill(12,17,w-12,22,0xc91c2a32);
                        g.fill(12,17,12+(int)((w-24)*.78),22,e==Element.TARGET?0xff65db71:0xff61cefa);
                    }
                    case BUFFS -> {
                        g.text(f,ClientOptionsScreen.text("buff"),w-92,2,0xff7dead2);
                        g.text(f,"+15%   00:08",w-92,15,0xffffffff);
                    }
                    case KILL_FEED -> com.myriad.client.overlay.KillAnnouncementOverlay.preview(g, f, w);
                    case ANNOUNCEMENTS -> {
                        g.fill(12,4,w-12,h-4,0xc0182126);
                        g.centeredText(f,Component.translatable("hud.myriad.tower_warning"),cx,cy-4,0xffffcd78);
                    }
                    default -> {}
                }
                g.pose().popMatrix();
            }
        }
    }
}
