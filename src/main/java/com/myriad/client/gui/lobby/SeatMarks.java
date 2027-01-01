package com.myriad.client.gui.lobby;

import com.myriad.client.gui.astral.Astral;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Small pixel silhouettes on the same grid as the vanilla name font. Color never carries status alone. */
public enum SeatMarks {
    HOST(GOLD, 0x010,0x038,0x111,0x1bb,0x1ff,0x0fe,0x0fe,0,0x0fe),
    BOT(JADE, 0x010,0x010,0x0fe,0x082,0x1ab,0x183,0x0ba,0x082,0x0fe),
    OFFLINE(DANGER, 0x101,0x082,0x044,0x028,0x010,0x028,0x044,0x082,0x101),
    AWAY(0xffc7b3f6, 0x038,0x060,0x0c0,0x0c0,0x0c2,0x0e6,0x07c,0x038,0),
    TAKEOVER(0xFFFFD47B, 0x07C,0x082,0x139,0x145,0x16D,0x145,0x139,0x082,0x07C),
    ASSIST(0xffffc36d,0x010,0x038,0x054,0x092,0x111,0x092,0x054,0x038,0x010);
    private final int tint;
    private final int[] pixels;
    SeatMarks(int tint,int... pixels) { this.tint=tint; this.pixels=pixels; }
    public static SeatMarks controller(java.util.UUID id) {
        if (id == null) return null;
        var view = RoomClient.snapshot();
        if (view != null) for (var row : view.observed()) if (id.equals(row.id())) return TAKEOVER;
        for (var row : com.myriad.client.overlay.MatchTabOverlay.players()) if (id.equals(row.id()))
            return row.ai() ? BOT : row.aiTag() != null && !row.aiTag().isBlank() ? TAKEOVER : null;
        return null;
    }
    public static String display(String raw) { return raw.startsWith("[AI] ")?raw.substring(5):raw; }
    public void draw(GuiGraphicsExtractor g,int x,int y) { draw(g,x,y,255); }
    public void draw(GuiGraphicsExtractor g,int x,int y,int alpha) {
        int color = (alpha << 24) | (tint & 0xFFFFFF);
        for (int row=0;row<pixels.length;row++) {
            int mask=pixels[row];
            for (int col=0;col<9;col++) {
                if ((mask & 1<<col)==0) continue;
                int start=col;
                while ((mask & 1<<(col+1))!=0) col++;
                g.fill(x+start,y+row,x+col+1,y+row+1,color);
            }
        }
    }
    public static void name(GuiGraphicsExtractor g,Component name,int cx,int cy,int max,float scale,SeatMarks... icons) {
        int reserved=0;
        for (var icon:icons) if (icon!=null) reserved+=12;
        int available=Math.max(1,max-reserved);
        int span=Math.min(available,Math.round(Minecraft.getInstance().font.width(name)*scale));
        int left=cx-(span+reserved)/2;
        Astral.label(g,name,left+span/2,cy,available,scale,TEXT);
        for (var icon:icons) if (icon!=null) {
            icon.draw(g,left+span+3,cy-4);
            left+=12;
        }
    }
}
