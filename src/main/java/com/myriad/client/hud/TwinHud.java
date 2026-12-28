package com.myriad.client.hud;

import com.myriad.MyriadClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.hud.CombatHudRoleStatus.Row;
import com.myriad.client.state.TwinClient;
import com.myriad.network.payload.TwinViewPayload;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import static com.myriad.client.state.ClientPreferences.Option.*;

final class TwinHud {
    private TwinHud() {}
    static int sec(int ticks) { return (ticks+19)/20; }
    static Component text(String key,Object... args) { return Component.translatable("opera."+key,args); }
    static List<Row> rows(CombatHudState.Snapshot state) {
        var v=TwinClient.view();
        if (v==null) return List.of();
        int a=v.body()==0?v.hp():v.reserve(),b=v.body()==1?v.hp():v.reserve();
        Row zuo = new Row(text("zuo",v.body()==0?"◆":"◇",a,sec(v.q1()),sec(v.w1()),sec(v.e1())),
                0xFFFF9978,a/(float)Math.max(1,v.max()));
        Row wei = new Row(text("wei",v.body()==1?"◆":"◇",b,sec(v.q2()),sec(v.w2()),sec(v.e2())),
                0xFF72ECE0,b/(float)Math.max(1,v.max()));
        if (v.solo()>0) return List.of(zuo,wei);
        var pair = text("pair",arrow(v),v.distance(),text("cmd"+v.mode()),sec(v.r()),v.attack());
        return List.of(zuo,wei,new Row(pair,0xFFFFD884));
    }

    private static String arrow(TwinViewPayload v) {
        var player = RespawnSpectatorView.subject();
        if (player==null || (!TWIN_ARROWS.on() && v.solo()==0)) return "";
        // The HUD editor also builds rows outside the scoped combat panel.
        float yaw = RespawnSpectatorView.panel() == null ? player.getYRot() : RespawnSpectatorView.panelYaw();
        float angle = net.minecraft.util.Mth.wrapDegrees(v.bearing()-yaw);
        int direction = Math.floorMod(Math.round(angle/45),8);
        return "↑↗→↘↓↙←↖".substring(direction,direction+1);
    }

    private static final Identifier SWAP = Identifier.fromNamespaceAndPath("myriad", "textures/gui/twin_swap.png");

    static void drawSwap(GuiGraphicsExtractor g, Font font, CombatHudLayout.Layout panel) {
        var v = TwinClient.view();
        if (v == null || v.solo() > 0) return;
        int w = g.guiWidth(), h = g.guiHeight();
        var slot = CombatHudLayout.twinSwap(panel, w, h, CombatHudOverlay.hotbar(w, h));
        if (slot == null) return;
        int x = slot.x(), y = slot.y(), size = slot.width();
        boolean toWei = v.body() == 0;
        boolean casting = v.progress() > 0;
        int left = casting ? v.progress() : v.swap();
        int accent = toWei ? 0xFF89FFF0 : 0xFFFFAC80;

        // Top row: the destination mask. Lower row: circular shade and nameplate.
        g.blit(RenderPipelines.GUI_TEXTURED, SWAP, x, y, toWei ? 128 : 0, 0, size, size,
                128, 128, 256, 256, -1);
        if (left > 0) {
            float remaining = Math.clamp(left / (float)Math.max(1, v.duration()), 0f, 1f);
            int cover = Math.round(size * remaining);
            if (cover > 0) {
                g.blit(RenderPipelines.GUI_TEXTURED, SWAP, x, y, 0, 128, size, cover,
                        128, Math.round(128 * remaining), 256, 256, -1);
            }
            g.blit(RenderPipelines.GUI_TEXTURED, SWAP, x, y, 0, 128, size, size,
                    128, 128, 256, 256, 0xA0FFFFFF);
            caption(g, font, CombatHudOverlay.seconds(left), x+size/2, y+size/2-1,
                    size, casting ? 0xFFFFDA77 : 0xFFFFF4DE, true);
        }
        int band = Math.round(size * .35f);
        g.blit(RenderPipelines.GUI_TEXTURED, SWAP, x, slot.bottom()-band, 128, 128, size, band,
                128, 40, 256, 256, -1);
        String name = text(casting ? "switching" : toWei ? "swap_wei" : "swap_zuo").getString();
        caption(g, font, name, x+size/2, slot.bottom()-band/2, size, casting ? 0xFFFFDA77 : accent, false);
        var key = MyriadClient.KEY_SKILL_F;
        if (!key.isUnbound()) {
            CombatHudTrim.drawCornerKeyTag(g, font, x+1, y+7,
                    CombatHudOverlay.keyCap(font, key.getTranslatedKeyMessage(), size/2), left == 0);
        }
    }

    private static void caption(GuiGraphicsExtractor g, Font font, String value, int cx, int cy, int size, int color, boolean timer) {
        float scale = Math.min(size / (timer ? 27f : 33f), size * .68f / Math.max(1, font.width(value)));
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(scale);
        g.text(font, value, -font.width(value)/2, -4, color, timer);
        g.pose().popMatrix();
    }

    static void draw(GuiGraphicsExtractor g,Font font) {
        var v=TwinClient.view();
        if (v==null) return;
        int x=g.guiWidth()/2,y=g.guiHeight()/2;
        int gold=0xFFFFD884;
        if (v.command()>=6) {
            int choice = RespawnSpectatorView.hoverChoice(TwinClient::choice);
            for(int i=0;i<5;i++) g.centeredText(font,text("cmd"+i),x+(i==1?-55:i==2?55:0),
                    y+(i==0?-34:i==3?34:i==4?13:0),choice==6+i?gold:-1);
            return;
        }
        if (v.solo()>0) {
            var msg = text("solo",sec(v.solo()),arrow(v),v.distance(),v.channel()*100/40);
            g.centeredText(font,msg,x,y+29,0xFFFF9978);
        }
        if (v.solo()==0 && v.alert()!=0) g.centeredText(font,text("alert"+Integer.numberOfTrailingZeros(v.alert())),x,y-36,0xFFFF754A);
        if (v.fatigue()>0) g.centeredText(font,text("tired",sec(v.fatigue())),x,y-49,gold);
        if (TWIN_RELAY.on() && (v.mark()>0 || v.finish()>0)) g.centeredText(font,text(v.finish()>0?"finish":"mark",sec(v.finish()>0?v.finish():v.mark())),x,y-24,gold);
        if (v.solo()==0 && TWIN_LESSONS.on() && v.lesson()>0 && v.lesson()<=7) g.centeredText(font,text("lesson"+v.lesson()),x,Math.max(18,y-75),0xFFFFE6B3);
    }
}
