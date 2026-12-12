package com.myriad.client.render;

import com.myriad.network.payload.EnemyHealthPayload.Entry;
import com.myriad.network.payload.EnemyHealthPayload.Kind;
import com.myriad.network.payload.EnemyHealthPayload.Resource;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import static com.myriad.client.render.HealthOptions.Toggle;
import static com.myriad.network.payload.EnemyHealthPayload.*;

/** All geometry is in GUI pixels relative to the bar's top centre. */
final class HealthPlate {
    private HealthPlate() {}
    static final class Motion {
        float previous = -1, from, healedFrom, shield, broken;
        long hurtAt, healAt, brokenAt;
        float trail(float hp, long now) {
            return Math.max(hp, hp + (from - hp) * Math.clamp((hurtAt + 450 - now) / 300f, 0, 1));
        }
        void update(Entry e, long now) {
            if (previous > e.health()) {
                from = trail(previous, now);
                hurtAt = now;
            } else if (previous >= 0 && previous < e.health()) {
                healedFrom = previous;
                healAt = now;
                from = 0;
            }
            if (shield > 0 && e.shield() == 0) {
                broken = shield;
                brokenAt = now;
            }
            previous = e.health();
            shield = e.shield();
        }
    }

    static int width(Kind kind) {
        return switch (kind) {
            case HERO, DUMMY -> 76;
            case MINION -> 38;
            case MONSTER -> 54;
            case BOSS -> 112;
        };
    }

    static String number(Entry e, boolean focus) {
        if (!HealthOptions.enabled(Toggle.NUMBERS) || e.kind() == Kind.HERO && !focus) return "";
        String hp = Integer.toString(Math.max(1, Math.round(e.health())));
        if (e.kind() == Kind.MINION) return hp;
        return hp + " / " + Math.round(e.maximum()) + (e.shield() > 0 ? " +" + Math.max(1, Math.round(e.shield())) : "");
    }

    private static int tone(int rgb, boolean faded) {
        return (faded ? 0x88000000 : 0xff000000) | (rgb & 0xffffff);
    }

    static void draw(GuiGraphicsExtractor g, Font font, Entry e, String name, String number,
                     boolean self, boolean compact, Motion motion, long now) {
        boolean hero = e.kind() == Kind.HERO;
        boolean boss = e.kind() == Kind.BOSS;
        boolean marked = e.has(LAST_HIT) && HealthOptions.enabled(Toggle.LAST_HIT);
        boolean immune = e.has(IMMUNE | PROTECTED);
        boolean faded = e.has(UNTARGETABLE);
        int w = width(e.kind()), l = -w/2, r = w/2;
        int h = boss ? 11 : hero || e.kind() == Kind.DUMMY ? 7 : e.kind() == Kind.MINION ? 4 : 5;
        int ink = tone(0x101720, faded), metal = tone(immune || marked ? 0xffeb86 : 0xc39860, faded);
        int fill = tone(marked ? 0xff962d : boss ? 0xffc139 : e.kind() == Kind.MONSTER ? 0xe9982d
                : self ? 0x94fa52 : e.ally() ? 0x45db91 : 0xf3515b, faded);
        float unit = w / e.capacity();
        int hp = Math.clamp(Math.round(e.health() * unit), 1, w);
        int shield = shieldPixels(e.shield(), e.capacity(), w);
        if (shield > 0) hp = Math.min(hp, w-1);
        int end = l + hp;
        g.fill(l-2,-2,r+2,h+2,ink);
        if (immune || marked || (hero || boss) && !compact) g.fill(l-1,-1,r+1,h+1,metal);
        g.fill(l,0,r,h,tone(0x29303a,faded));
        if (HealthOptions.enabled(Toggle.TRAIL)) {
            int trail = Math.min(r, l + Math.round(motion.trail(e.health(),now)*unit));
            if (trail > end) g.fill(end,0,trail,h,tone(0xffeee0,faded));
        }
        g.fill(l,0,end,h,fill);
        g.fill(l,0,end,1,0x55ffffff);
        g.fill(l,h-1,end,h,0x44000000);
        if (motion.healAt > 0 && now - motion.healAt < 230 && motion.healedFrom < e.health()) {
            int x = l + Math.round(motion.healedFrom * unit);
            if (x < end) g.fill(x,0,end,h,0x996aff82);
        }
        if (!compact && (hero || e.kind() == Kind.DUMMY)) {
            int step = 250;
            while (step * unit < 3 && step < 1000000) step *= 2;
            for (int value = step; value < Math.min(e.health(), 1000000); value += step) {
                int x = l + Math.round(value * unit);
                if (x < end) g.fill(x,0,x+1,value % 1000 == 0 ? h : h/2,0xaa142331);
            }
        }
        if (shield > 0) {
            int right = Math.min(r,end+shield);
            g.fill(end,0,right,h,tone(0x73daff,faded));
            for (int y=0; y<h; y++) for (int x=end+(h-y)%5; x<right; x+=5)
                g.fill(x,y,Math.min(right,x+2),y+1,tone(0xe8ffff,faded));
        } else if (now - motion.brokenAt < 140 && motion.broken > 0) {
            int length = Math.min(w,Math.round(motion.broken*unit*(1-(now-motion.brokenAt)/140f)));
            if (length > 0) g.fill(Math.min(end,r-length),0,Math.min(r,end+length),h,0x88a7f6ff);
        }
        if (hero && e.level() > 0 && !compact) {
            g.fill(l-17,-3,l,h+3,ink);
            g.fill(l-16,-2,l-1,h+2,metal);
            g.fill(l-15,-1,l-2,h+1,ink);
            g.centeredText(font,Integer.toString(e.level()),l-9,0,tone(0xffffff,faded));
            if (e.resource() != Resource.NONE && HealthOptions.enabled(Toggle.RESOURCE)) {
                g.fill(l-1,h+2,r+1,h+6,ink);
                int color = switch(e.resource()) {
                    case HEAT -> 0xff902c;
                    case OVERHEAT -> 0xff3948;
                    default -> 0x46b8ff;
                };
                int pixels = Math.round(e.percent()*w/100f);
                if (pixels > 0) g.fill(l,h+3,l+pixels,h+5,tone(color,faded));
            }
        }
        if (immune) {
            g.fill(r+3,-2,r+12,5,ink);
            g.fill(r+4,-1,r+11,4,metal);
            g.fill(r+5,4,r+10,6,metal);
            g.fill(r+7,6,r+8,7,metal);
        }
        if (boss && !compact) {
            for (int cx : new int[]{l,r}) for (int y=-6; y<=6; y++) {
                int d = 6-Math.abs(y);
                g.fill(cx-d-1,y+5,cx+d+2,y+6,ink);
                g.fill(cx-d,y+5,cx+d+1,y+6,metal);
                if (d>=2) g.fill(cx-d+2,y+5,cx+d-1,y+6,y<0?0xffeca5ff:0xffa751e4);
            }
        }
        int white = tone(0xffffff,faded);
        if (!number.isEmpty()) g.centeredText(font,number,0,boss ? 1 : -12,white);
        if (!name.isEmpty()) g.centeredText(font,name,0,number.isEmpty() || boss ? -12 : -22,white);
    }
}
