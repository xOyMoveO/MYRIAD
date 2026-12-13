package com.myriad.client.gui;

import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Compact selection and results poses for screens which obscure the avatar. */
public final class CenduEmblem {
    private CenduEmblem() {}

    public static void draw(GuiGraphicsExtractor g,int x,int y,int size,boolean victory) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || size<12) return;
        float tick=mc.player.tickCount+mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        double phase=tick*.11;
        float wave=(float)Math.sin(phase);
        int cy=y+(victory?size/2:size/5);
        int reach=(int)(size*(.32+.15*Math.cos(phase)));
        g.fill(x-reach,cy,x+reach,cy+1,0xC773D9D7);
        g.fill(x-reach/2,cy+2,x+reach/2,cy+3,0xAA478DA3);
        var pose=g.pose();
        pose.pushMatrix();
        try {
            pose.translate(x+(victory?0:wave*size*.13f),y+wave);
            pose.rotate((float)(victory?-.785:.785+.24*wave));
            pose.scale(size/16f);
            g.item(ModItems.LIANGCHAO_SPEAR.get().getDefaultInstance(),-8,-8);
        } finally {
            pose.popMatrix();
        }
    }
}
