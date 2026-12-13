package com.myriad.client.render;

import com.myriad.client.state.ClientPreferences.Option;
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
        final HealthBarMotion anim = new HealthBarMotion();
        void update(Entry e, long now) {
            anim.sample(e.health(), e.maximum(), e.shield(), now);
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
        boolean trailOn = HealthOptions.enabled(Toggle.TRAIL);
        int shakeX = trailOn && Option.ANIMATIONS.on() && !compact
                ? motion.anim.shakeOffsetPx(now, boss ? 2.0F : 1.5F) : 0;
        int w = width(e.kind()), l = -w/2 + shakeX, r = w/2 + shakeX;
        int h = boss ? 11 : hero || e.kind() == Kind.DUMMY ? 7 : e.kind() == Kind.MINION ? 4 : 5;
        int ink = tone(0x101720, faded), metal = tone(immune || marked ? 0xffeb86 : 0xc39860, faded);
        int fill = tone(marked ? 0xff962d : boss ? 0xffc139 : e.kind() == Kind.MONSTER ? 0xe9982d
                : self ? 0x94fa52 : e.ally() ? 0x45db91 : 0xf3515b, faded);
        float unit = w / e.capacity();
        int hp = Math.clamp(Math.round(e.health() * unit), 1, w);
        int shield = shieldPixels(e.shield(), e.capacity(), w);
        if (shield > 0) hp = Math.min(hp, w-1);
        boolean barSkin = HealthBarSkin.available();
        int end = l + hp;
        if (barSkin) {
            HealthBarSkin.Frame frame = boss ? HealthBarSkin.Frame.BOSS
                    : hero ? (immune || marked ? HealthBarSkin.Frame.HERO_GOLD
                            : compact ? HealthBarSkin.Frame.HERO_STONE : HealthBarSkin.Frame.HERO)
                    : e.kind() == Kind.DUMMY ? (immune || marked ? HealthBarSkin.Frame.HERO_GOLD
                            : HealthBarSkin.Frame.HERO_STONE)
                    : e.kind() == Kind.MONSTER ? (immune || marked ? HealthBarSkin.Frame.HERO_GOLD
                            : HealthBarSkin.Frame.MONSTER)
                    : marked ? HealthBarSkin.Frame.MINION_EXECUTE : HealthBarSkin.Frame.MINION;
            HealthBarSkin.drawFrame(g, frame, l - 2, -2, w + 4, h + 4, faded);
        } else {
            g.fill(l-2,-2,r+2,h+2,ink);
            if (immune || marked || (hero || boss) && !compact) g.fill(l-1,-1,r+1,h+1,metal);
            g.fill(l,0,r,h,tone(0x29303a,faded));
        }
        float flash = trailOn ? motion.anim.flashAlpha(now) : 0.0F;
        if (trailOn) {
            int trail = Math.min(r, l + Math.round(motion.anim.trailValue(e.health(), now) * unit));
            if (trail > end) {
                HealthBarFx.drawDamageTrail(g, l, 0, h, end, trail, flash, faded);
            }
        }
        if (barSkin) {
            HealthBarSkin.Fill fillKind = marked ? HealthBarSkin.Fill.LAST_HIT
                    : boss ? HealthBarSkin.Fill.BOSS
                    : e.kind() == Kind.MONSTER ? HealthBarSkin.Fill.MONSTER
                    : self ? HealthBarSkin.Fill.SELF
                    : e.ally() ? HealthBarSkin.Fill.ALLY : HealthBarSkin.Fill.ENEMY;
            HealthBarSkin.drawFill(g, fillKind, l, 0, hp, h, faded);
            if (hp > 2 && hp < w && shield == 0 && !faded && h >= 4) {
                g.fill(end - 1, 0, end, h, 0x50FFFDF0);
            }
        } else {
            g.fill(l,0,end,h,fill);
            g.fill(l,0,end,1,0x55ffffff);
            g.fill(l,h-1,end,h,0x44000000);
        }
        float healAlpha = motion.anim.healAlpha(now);
        if (healAlpha > 0.0F && motion.anim.healedFrom() < e.health()) {
            int x = l + Math.round(motion.anim.healedFrom() * unit);
            HealthBarFx.drawHealPulse(g, l, 0, h, x, end, healAlpha, faded);
        }
        if (!compact && (hero || e.kind() == Kind.DUMMY)) {
            int step = 250;
            while (step * unit < 3 && step < 1000000) step *= 2;
            for (int value = step; value < Math.min(e.health(), 1000000); value += step) {
                int x = l + Math.round(value * unit);
                if (x < end) {
                    boolean major = value % 1000 == 0;
                    g.fill(x, 0, x + 1, major ? h : h / 2, major ? 0xC80B141C : 0xAA0E1924);
                    if (major && !faded && x + 1 < end) {
                        g.fill(x + 1, 1, x + 2, h - 1, 0x2EFFFFFF);
                    }
                }
            }
        }
        if (shield > 0) {
            int right = Math.min(r,end+shield);
            if (barSkin) {
                HealthBarSkin.drawShield(g, HealthBarSkin.Shield.CYAN, end, 0, right - end, h, faded);
                if (right > end) {
                    g.fill(end, 0, end + 1, h, (faded ? 0x66 : 0xDD) << 24 | 0xE8FFFF);
                }
            } else {
                g.fill(end,0,right,h,tone(0x73daff,faded));
                for (int y=0; y<h; y++) for (int x=end+(h-y)%5; x<right; x+=5)
                    g.fill(x,y,Math.min(right,x+2),y+1,tone(0xe8ffff,faded));
            }
        } else {
            float shRem = motion.anim.shieldBreakRemaining(now);
            if (shRem > 0.0F) {
                HealthBarFx.drawShieldBreak(g, 0, h, end, r, Math.min(w, motion.anim.brokenShield() * unit), shRem);
            }
        }
        if (flash > 0.30F && !faded && (hero || boss || e.kind() == Kind.DUMMY)) {
            int rimA = Math.clamp(Math.round(130 * flash), 0, 155);
            g.fill(l - 1, -1, r + 1, 0, (rimA << 24) | 0xFFF2CC);
        }
        if (hero && e.level() > 0 && !compact) {
            if (barSkin) {
                HealthBarSkin.drawLevelBadge(g, l - 18, -3, 18, h + 6, immune || marked, faded);
            } else {
                g.fill(l-17,-3,l,h+3,ink);
                g.fill(l-16,-2,l-1,h+2,metal);
                g.fill(l-15,-1,l-2,h+1,ink);
            }
            g.centeredText(font,Integer.toString(e.level()),l-9,0,tone(0xffffff,faded));
            if (e.resource() != Resource.NONE && HealthOptions.enabled(Toggle.RESOURCE)) {
                int pixels = Math.round(e.percent()*w/100f);
                if (barSkin) {
                    HealthBarSkin.drawFrame(g, HealthBarSkin.Frame.SLIM_RES, l - 1, h + 2, w + 2, 4, faded);
                    if (pixels > 0) {
                        HealthBarSkin.Fill resFill = switch (e.resource()) {
                            case HEAT -> HealthBarSkin.Fill.HEAT;
                            case OVERHEAT -> HealthBarSkin.Fill.OVERHEAT;
                            default -> HealthBarSkin.Fill.MANA;
                        };
                        HealthBarSkin.drawFill(g, resFill, l, h + 3, pixels, 2, faded);
                    }
                } else {
                    g.fill(l-1,h+2,r+1,h+6,ink);
                    int color = switch(e.resource()) {
                        case HEAT -> 0xff902c;
                        case OVERHEAT -> 0xff3948;
                        default -> 0x46b8ff;
                    };
                    if (pixels > 0) g.fill(l,h+3,l+pixels,h+5,tone(color,faded));
                }
            }
        }
        if (immune) {
            if (barSkin) {
                HealthBarSkin.drawImmuneShield(g, r + 2, -2, 10, faded);
            } else {
                g.fill(r+3,-2,r+12,5,ink);
                g.fill(r+4,-1,r+11,4,metal);
                g.fill(r+5,4,r+10,6,metal);
                g.fill(r+7,6,r+8,7,metal);
            }
        }
        if (boss && !compact) {
            if (barSkin) {
                HealthBarSkin.drawBossCapLeft(g, l - 8, -3, 15, 17, faded);
                HealthBarSkin.drawBossCapRight(g, r - 7, -3, 15, 17, faded);
            } else {
                for (int cx : new int[]{l,r}) for (int y=-6; y<=6; y++) {
                    int d = 6-Math.abs(y);
                    g.fill(cx-d-1,y+5,cx+d+2,y+6,ink);
                    g.fill(cx-d,y+5,cx+d+1,y+6,metal);
                    if (d>=2) g.fill(cx-d+2,y+5,cx+d-1,y+6,y<0?0xffeca5ff:0xffa751e4);
                }
            }
        }
        int white = tone(0xffffff,faded);
        if (!number.isEmpty()) g.centeredText(font,number,0,boss ? 1 : -12,white);
        if (!name.isEmpty()) g.centeredText(font,name,0,number.isEmpty() || boss ? -12 : -22,white);
    }
}
