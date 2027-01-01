package com.myriad.client.gui;

import static com.myriad.client.gui.astral.Astral.*;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.MatchReportPayload;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** No render targets or per-frame textures. A matrix-transformed quad per line segment. */
record ResultCharts(GuiGraphicsExtractor g, Font font, MatchResultsPayload sheet, MatchReportPayload report, int i) {
    void draw(int x, int y, int w, int h) {
        var seat = report.seats().get(i);
        int r = Math.min(46, Math.min((h - 31) / 2, (w - 146) / 4));
        boolean radar = r >= 8 && report.seats().stream().noneMatch(v -> v.building() < 0);
        int cx = x+w-r-24, cy = y+(h-11)/2;
        int gw = radar ? w-2*r-56 : w;
        int ringSpace=gw>170?46:0;
        gw-=ringSpace;
        int gold = 0, xp = 0;
        for (var point : seat.samples()) {
            gold = Math.max(gold, point.gold());
            xp = Math.max(xp, point.xp());
        }
        int base = y + h - 24;
        int start = y + 11;
        g.fill(x, start, x+gw, base, 0x59000000);
        com.myriad.client.gui.astral.Astral.label(g, net.minecraft.network.chat.Component.translatable("myriad.ui.normalized"),
                x + gw/2, y + 4, gw, 1, MUTED);
        for (int tick = 0; tick < 3; tick++) {
            int time = (int)(sheet.durationSeconds() * (tick / 2d));
            com.myriad.client.gui.astral.Astral.label(g, net.minecraft.network.chat.Component.literal(ResultView.clock(time)),
                    x + gw * (1 + 2*tick) / 6, base + 7, gw/3-2, .9f, MUTED);
        }
        if (seat.samples().size() == 1)
            g.centeredText(font, ResultView.clock(seat.samples().getFirst().second()), x+gw/2, y+h/2-11, MUTED);
        int prevX = -1, prevG = 0, prevXp = 0;
        for (var point : seat.samples()) {
            int px = x + (int)(gw * point.second() / (double)Math.max(1, sheet.durationSeconds()));
            int py = base - Math.round(point.gold()*(base-start-1f)/Math.max(1, gold));
            int pe = base - Math.round(point.xp()*(base-start-1f)/Math.max(1, xp));
            if (prevX >= x) {
                line(prevX, prevG, px, py, GOLD);
                line(prevX, prevXp, px, pe, JADE);
            } else {
                g.fill(px, py, px+2, py+2, GOLD);
                g.fill(px, pe, px+2, pe+2, JADE);
            }
            prevX = px; prevG = py; prevXp = pe;
        }
        int damage = seat.basicDamage() + seat.skillDamage();
        if (damage > 0 && seat.basicDamage()>=0&&seat.skillDamage()>=0) {
            if(ringSpace>0){
                int center=x+gw+23;
                int radius=Math.min(18,(h-20)/2);
                for(int arc=0;arc<72;arc++){
                    float a=(float)(Math.PI*2*arc/72);
                    g.pose().pushMatrix().translate(center,y+radius+4).rotate(a);
                    g.fill(-1,-radius,1,4-radius,arc<72L*seat.basicDamage()/damage?0xffffa656:0xff9784f7);
                    g.pose().popMatrix();
                }
                g.centeredText(font,Math.round(seat.basicDamage()*100f/damage)+"%",center,y+radius,WHITE);
            }
            int split = x+(int)(gw*(long)seat.basicDamage()/damage);
            g.fill(x, base, split, base+2, 0xffffa656);
            g.fill(split, base, x+gw, base+2, 0xff9784f7);
        }
        g.text(font, "G " + gold, x, y+h-10, GOLD);
        g.text(font, "XP " + xp, x+gw/2, y+h-10, JADE);
        var user = sheet.entries().get(i);
        if (!radar) return;
        double[] axes = { user.heroDamage(), user.damageTaken(), user.gold(), user.kills()+user.assists(), seat.building() };
        for (int j = 0; j < axes.length; j++) {
            int peak = 1;
            for (int k = 0; k < sheet.entries().size(); k++) {
                var row = sheet.entries().get(k);
                peak = Math.max(peak, switch (j) {
                    case 0 -> row.heroDamage();
                    case 1 -> row.damageTaken();
                    case 2 -> row.gold();
                    case 3 -> row.kills()+row.assists();
                    default -> report.seats().get(k).building();
                });
            }
            axes[j] /= peak;
        }
        for (int j = 0; j < axes.length; j++) {
            int k = (j+1)%axes.length;
            double a = 2*Math.PI*j/axes.length, b = 2*Math.PI*k/axes.length;
            float dx = r*(float)Math.sin(a), dy = -r*(float)Math.cos(a);
            float nx = r*(float)Math.sin(b), ny = -r*(float)Math.cos(b);
            var key = net.minecraft.network.chat.Component.translatable("myriad.ui.axis" + j);
            int tx = cx + (int)Math.round((r + 10) * Math.sin(a));
            int ty = cy - (int)Math.round((r + 6) * Math.cos(a));
            com.myriad.client.gui.astral.Astral.label(g, key, tx, ty, 24, .85f, WHITE);
            line(cx, cy, cx+dx, cy+dy, 0x80477285);
            line(cx+dx, cy+dy, cx+nx, cy+ny, 0x8055788c);
            line(cx+dx*axes[j], cy+dy*axes[j], cx+nx*axes[k], cy+ny*axes[k], JADE);
        }
        com.myriad.client.gui.astral.Astral.label(g, net.minecraft.network.chat.Component.translatable("myriad.ui.radar"),
                cx, y+h-5, 2*r+44, .85f, MUTED);
    }
    private void line(double x, double y, double u, double v, int color) {
        g.pose().pushMatrix();
        g.pose().translate((float)x, (float)y).rotate((float)Math.atan2(v-y, u-x));
        g.fill(0, 0, (int)Math.ceil(Math.hypot(u-x,v-y)), 1, color);
        g.pose().popMatrix();
    }
}
