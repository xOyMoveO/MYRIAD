package com.myriad.client.duel;

import static com.myriad.client.duel.DuelClient.*;
import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.DuelView;
import com.myriad.game.duel.DuelView.Side;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Fixed seat order. Team colours, not the player's wins or portrait, change with the physical gate. */
public final class DuelHud {
    private static final int GOLD=0xffffd987, BLUE=0xff7fcaff, RED=0xffff957e, INK=0xf0071b22;
    private DuelHud() {}

    private static float scale(int width,int height) {
        return Math.min(Math.min((width-8)/446f,height/280f),1.55f);
    }

    public static int reserve(int width,int height) { return (int)Math.ceil(42*scale(width,height))+20; }

    public static void draw(GuiGraphicsExtractor g) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || mc.level==null || mc.gui.hud.isHidden() || view()==null) return;
        var v=view();
        if (!active()) {
            if (offer() && mc.gui.screen()==null) banner(g,22,text("offer",MyriadClient.KEY_LOBBY.getTranslatedKeyMessage()),GOLD);
            return;
        }
        if (owns(mc.gui.screen())) return;
        int sw=g.guiWidth(), sh=g.guiHeight();
        float scale=scale(sw,sh);
        g.pose().pushMatrix().translate(sw/2f,2).scale(scale,scale);
        g.fillGradient(-220,1,220,38,0xfb183a40,0xf30c232c);
        g.fill(-221,0,221,1,0xffeab671);
        g.fill(-215,37,215,38,0xffbc8647);
        for(int sign:new int[]{-1,1}) {
            for(int i=0;i<6;i++) {
                int x=sign*(220-i), edge=sign*221;
                g.fill(Math.min(x,edge),1+i*6,Math.max(x,edge),7+i*6,0xffb9854f);
            }
        }
        g.fill(-46,35,46,41,0xfb0d2630);
        g.fill(-45,41,45,42,0xffd8a568);
        side(g,v,v.self(),true);
        side(g,v,v.rival(),false);
        int seconds=Math.ceilDiv(Math.max(v.ticks(),0),20);
        Astral.label(g,text(v.replay()?"replay":"round",v.round()),0,10,84,1f,GOLD);
        String time=seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;
        Astral.label(g,Component.literal(time),0,26,78,1.85f,seconds<=5 && phase("FIGHT") ? RED : GOLD);
        g.pose().popMatrix();
        int below=(int)Math.ceil(42*scale)+11;
        var hint=hint(v);
        if (hint!=null) banner(g,below,hint,phase("FIGHT") && outside(v) ? RED : GOLD);
        if (mc.options.keyPlayerList.isDown() && mc.gui.screen()==null) tab(g,v);
        if (v.spectating()) {
            banner(g,sh-17,text("camera.hint",MyriadClient.KEY_LOBBY.getTranslatedKeyMessage(),
                    text("camera."+v.camera())),Astral.JADE);
        }
        var caption=DuelAudio.caption();
        if (caption!=null) banner(g,v.spectating()?sh-36:sh*2/3,caption,Astral.WHITE);
    }

    private static Component hint(DuelView v) {
        return switch(v.phase()) {
            case "COUNTDOWN" -> text("countdown");
            case "PREPARE" -> text(v.self().ready() || v.spectating() ? "prepare.wait" : "prepare",
                    MyriadClient.KEY_INFO.getTranslatedKeyMessage());
            case "PAUSE" -> text("pause");
            case "RESUME" -> text("resume");
            case "BREAK" -> !v.spectating() || v.status().endsWith("draw") ? text("result."+v.status())
                    : text(v.status().startsWith("final_")?"result.champion":"result.player",
                            v.status().endsWith("win")?v.self().name():v.rival().name());
            case "FIGHT" -> {
                if (outside(v)) yield text("outside");
                if (v.elapsed()>=1700) yield text("final");
                if (v.elapsed()>=1200) yield text("shrink",Math.round(v.radius()*10)/10.0);
                if (v.elapsed()>=1000) yield text("warning",Math.ceilDiv(1200-v.elapsed(),20));
                yield null;
            }
            default -> null;
        };
    }

    private static boolean outside(DuelView v) {
        if (v.spectating() || v.elapsed()<1200) return false;
        var p=Minecraft.getInstance().player;
        var c=DuelArena.center();
        double dx=p.getX()-c.x, dz=p.getZ()-c.z;
        return dx*dx+dz*dz>v.radius()*v.radius();
    }

    public static boolean opponentVisible() {
        return active() && visible(view(),view().rival(),false);
    }

    /** No stale bar, interpolation, recovery trail or unreadable sliver can bridge a loss of sight. */
    private static boolean visible(DuelView v,Side side,boolean first) {
        if (!side.visible() || !fresh() || side.maxHp()<=0) return false;
        var mc=Minecraft.getInstance();
        if (first && !v.spectating()) return mc.player.getUUID().equals(side.id());
        var target=mc.level.getPlayerByUUID(side.id());
        var camera=mc.getCameraEntity();
        if (target==null || !target.isAlive() || target.isSpectator() || camera==null) return false;
        if (v.spectating()) {
            var followed=switch(v.camera()) {
                case "left" -> v.self().id();
                case "right" -> v.rival().id();
                default -> mc.player.getUUID();
            };
            if (!camera.getUUID().equals(followed)) return false;
        } else if (camera!=mc.player || !mc.player.hasLineOfSight(target) || mc.player.distanceToSqr(target)>1600)
            return false;
        return FogOfWarClient.view().heroHealth(target.getId(),target.isInvisible(),
                target.isInvisibleTo(mc.player),false,target.isCurrentlyGlowing());
    }

    private static void side(GuiGraphicsExtractor g,DuelView v,Side s,boolean first) {
        int x=first ? -179 : 55, photo=first ? -211 : 184;
        int accent=s.blue()?BLUE:RED;
        g.fill(photo,5,photo+27,32,accent);
        g.fill(photo+1,6,photo+26,31,INK);
        CharacterPortrait.draw(g,CharacterType.byId(s.hero()),photo+1,6,25,1);
        Astral.label(g,hero(s.hero()),first?x+45:x+79,10,90,1.07f,accent);
        for (int i=0;i<2;i++) {
            int center=(first?-1:1)*(61+12*i);
            gem(g,center,10,s.score()>i);
        }
        g.fill(x,17,x+124,31,INK);
        if (!visible(v,s,first)) {
            Astral.label(g,text("hidden"),x+62,24,117,1,Astral.MUTED);
            return;
        }
        float total=Math.max(s.maxHp(),s.hp()+s.shield());
        int hp=length(s.hp(),total), shield=length(s.hp()+s.shield(),total);
        g.fill(x,17,x+hp,24,first?0xff71d9b5:0xffee8b72);
        if (shield>hp) g.fill(x+hp,17,x+shield,24,0xffcffaff);
        if (s.maxResource()>0) {
            int tint="fenjue".equals(s.hero()) ? s.resource()>=s.maxResource()?0xfffe6242:0xffffb653 : 0xff70acf3;
            g.fill(x,27,x+length(s.resource(),s.maxResource()),30,tint);
        }
    }

    private static int length(float value,float total) { return Math.clamp(Math.round(124*value/total),0,124); }

    private static void gem(GuiGraphicsExtractor g,int x,int y,boolean lit) {
        for(int i=-4;i<=4;i++) {
            int half=4-Math.abs(i);
            g.fill(x-half,y+i,x+half+1,y+i+1,GOLD);
            if (half>0) g.fill(x-half+1,y+i,x+half,y+i+1,lit?(i<=0?0xfffff4c7:0xffec9e35):INK);
        }
    }

    private static void banner(GuiGraphicsExtractor g,int y,Component msg,int tint) {
        int cx=g.guiWidth()/2,w=Math.min(g.guiWidth()-10,Minecraft.getInstance().font.width(msg)+16);
        g.fill(cx-w/2,y-7,cx+w/2,y+7,INK);
        g.fill(cx-w/2,y-7,cx-w/2+2,y+7,tint);
        Astral.label(g,msg,cx,y,w-10,1,tint);
    }

    private static void tab(GuiGraphicsExtractor g,DuelView v) {
        int w=Math.min(g.guiWidth()-20,368),cx=g.guiWidth()/2,cy=g.guiHeight()/2;
        PolishDraw.panel(g,cx-w/2,cy-43,w,86);
        Astral.label(g,text("title"),cx,cy-30,w-22,1.2f,GOLD);
        for(int i=0;i<2;i++) {
            var player=i==0?v.self():v.rival();
            int x=cx+(i==0?-w/4:w/4);
            Astral.label(g,Component.literal(player.name()),x,cy-9,w/2-15,1.1f,player.blue()?BLUE:RED);
            Astral.label(g,hero(player.hero()),x,cy+7,w/2-18,1,Astral.WHITE);
        }
        Astral.label(g,Component.literal(v.self().score()+" : "+v.rival().score()),cx,cy,44,1.2f,GOLD);
        Astral.label(g,v.ai()?modifiers(v):text(v.open()?"watch.on":"watch.off"),cx,cy+28,w-20,1,Astral.MUTED);
    }
}
