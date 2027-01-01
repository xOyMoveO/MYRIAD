package com.myriad.client.render;

import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.payload.EnemyHealthPayload.Entry;
import com.myriad.network.payload.EnemyHealthPayload.Kind;
import com.myriad.network.payload.EnemyHealthPayload.Resource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;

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

    static final int HERO_LEVEL_BADGE_WIDTH = 16;
    private static final Identifier TOWER_GLYPH = Identifier.fromNamespaceAndPath("myriad", "minimap/tower");
    private static final Identifier CRYSTAL_GLYPH = Identifier.fromNamespaceAndPath("myriad", "minimap/crystal");

    static int width(Kind kind) {
        return switch (kind) {
            case HERO -> 64;
            case DUMMY -> 70;
            case MINION -> 34;
            case MONSTER -> 50;
            case BOSS -> 112;
            case TOWER -> 76;
            case CRYSTAL -> 96;
        };
    }

    static String number(Entry e, boolean focus) {
        if (e.kind() == Kind.CRYSTAL || !HealthOptions.enabled(Toggle.NUMBERS) || (e.kind() == Kind.HERO || e.kind() == Kind.MINION) && !focus) return "";
        String hp = Integer.toString(Math.max(1, Math.round(e.health())));
        if (e.kind() == Kind.MINION) return hp;
        if (e.kind() == Kind.TOWER) return hp + "/" + Math.round(e.maximum());
        return hp + " / " + Math.round(e.maximum()) + (e.shield() > 0 ? " +" + Math.max(1, Math.round(e.shield())) : "");
    }

    private static int tone(int rgb, int alpha) {
        return (Math.clamp(alpha, 0, 255) << 24) | (rgb & 0xffffff);
    }

    private static int scaleColorAlpha(int argb, int alpha) {
        int a = Math.clamp(Math.round(((argb >>> 24) & 0xff) * (alpha / 255f)), 0, 255);
        return (a << 24) | (argb & 0xffffff);
    }

    static void draw(GuiGraphicsExtractor g, Font font, Entry e, String name, String number,
                     boolean self, boolean compact, Motion motion, long now) {
        draw(g, font, e, name, number, self, compact, motion, now, 255);
    }

    static void draw(GuiGraphicsExtractor g, Font font, Entry e, String name, String number,
                     boolean self, boolean compact, Motion motion, long now, int baseAlpha) {
        boolean hero = e.kind() == Kind.HERO;
        boolean boss = e.kind() == Kind.BOSS;
        boolean marked = e.has(LAST_HIT) && HealthOptions.enabled(Toggle.LAST_HIT);
        boolean immune = e.has(IMMUNE | PROTECTED);
        boolean faded = e.has(UNTARGETABLE);
        int alpha = faded ? Math.min(baseAlpha, 0x88) : Math.clamp(baseAlpha, 0, 255);
        boolean soft = faded || alpha < 0xC8;
        boolean trailOn = HealthOptions.enabled(Toggle.TRAIL);
        int shakeX = trailOn && Option.ANIMATIONS.on() && !compact
                ? motion.anim.shakeOffsetPx(now, boss ? 2.0F : 1.5F) : 0;
        int w = width(e.kind()), l = -w/2 + shakeX, r = w/2 + shakeX;
        int h = boss || e.kind() == Kind.TOWER ? 11 : e.kind() == Kind.CRYSTAL ? 8 : hero || e.kind() == Kind.DUMMY ? 7 : e.kind() == Kind.MINION ? 4 : 5;
        int ink = tone(0x101720, alpha), metal = tone(immune || marked ? 0xffeb86 : 0xc39860, alpha);
        int fill = tone(marked ? 0xff962d : boss ? 0xffc139 : e.kind() == Kind.MONSTER ? 0xe9982d
                : self ? 0x94fa52 : e.ally() ? 0x45db91 : 0xf3515b, alpha);
        float unit = w / e.capacity();
        int hp = Math.clamp(Math.round(e.health() * unit), 1, w);
        int shield = shieldPixels(e.shield(), e.capacity(), w);
        if (shield > 0) hp = Math.min(hp, w-1);
        boolean barSkin = HealthBarSkin.available();
        int end = l + hp;
        if (barSkin) {
            HealthBarSkin.Frame frame = boss ? HealthBarSkin.Frame.BOSS
                    : e.kind() == Kind.TOWER ? HealthBarSkin.Frame.HERO_STONE
                    : e.kind() == Kind.CRYSTAL ? HealthBarSkin.Frame.HERO_GOLD
                    : hero ? (immune || marked ? HealthBarSkin.Frame.HERO_GOLD
                            : compact ? HealthBarSkin.Frame.HERO_STONE : HealthBarSkin.Frame.HERO)
                    : e.kind() == Kind.DUMMY ? (immune || marked ? HealthBarSkin.Frame.HERO_GOLD
                            : HealthBarSkin.Frame.HERO_STONE)
                    : e.kind() == Kind.MONSTER ? (immune || marked ? HealthBarSkin.Frame.HERO_GOLD
                            : HealthBarSkin.Frame.MONSTER)
                    : marked ? HealthBarSkin.Frame.MINION_EXECUTE : HealthBarSkin.Frame.MINION;
            HealthBarSkin.drawFrameAlpha(g, frame, l - 2, -2, w + 4, h + 4, alpha);
        } else {
            g.fill(l-2,-2,r+2,h+2,ink);
            if (immune || marked || (hero || boss) && !compact) g.fill(l-1,-1,r+1,h+1,metal);
            g.fill(l,0,r,h,tone(0x29303a,alpha));
        }
        float flash = trailOn ? motion.anim.flashAlpha(now) : 0.0F;
        if (trailOn) {
            int trail = Math.min(r, l + Math.round(motion.anim.trailValue(e.health(), now) * unit));
            if (trail > end) {
                HealthBarFx.drawDamageTrail(g, l, 0, h, end, trail, flash, soft);
            }
        }
        if (barSkin) {
            HealthBarSkin.Fill fillKind = marked ? HealthBarSkin.Fill.LAST_HIT
                    : boss ? HealthBarSkin.Fill.BOSS
                    : e.kind() == Kind.MONSTER ? HealthBarSkin.Fill.MONSTER
                    : self ? HealthBarSkin.Fill.SELF
                    : e.ally() ? HealthBarSkin.Fill.ALLY : HealthBarSkin.Fill.ENEMY;
            HealthBarSkin.drawFillAlpha(g, fillKind, l, 0, hp, h, alpha);
            if (hp > 2 && hp < w && shield == 0 && !soft && h >= 4) {
                g.fill(end - 1, 0, end, h, scaleColorAlpha(0x50FFFDF0, alpha));
            }
        } else {
            g.fill(l,0,end,h,fill);
            g.fill(l,0,end,1,scaleColorAlpha(0x55ffffff, alpha));
            g.fill(l,h-1,end,h,scaleColorAlpha(0x44000000, alpha));
        }
        if (!compact && e.kind().building()) building(g, e.kind(), l, end, r, alpha, immune);
        float healAlpha = motion.anim.healAlpha(now);
        if (healAlpha > 0.0F && motion.anim.healedFrom() < e.health()) {
            int x = l + Math.round(motion.anim.healedFrom() * unit);
            HealthBarFx.drawHealPulse(g, l, 0, h, x, end, healAlpha, soft);
        }
        if (!compact && (hero || e.kind() == Kind.DUMMY)) {
            int step = 250;
            while (step * unit < 3 && step < 1000000) step *= 2;
            for (int value = step; value < Math.min(e.health(), 1000000); value += step) {
                int x = l + Math.round(value * unit);
                if (x < end) {
                    boolean major = value % 1000 == 0;
                    g.fill(x, 0, x + 1, major ? h : h / 2,
                            scaleColorAlpha(major ? 0xC80B141C : 0xAA0E1924, alpha));
                    if (major && !soft && x + 1 < end) {
                        g.fill(x + 1, 1, x + 2, h - 1, scaleColorAlpha(0x2EFFFFFF, alpha));
                    }
                }
            }
        }
        if (shield > 0) {
            int right = Math.min(r,end+shield);
            if (barSkin) {
                HealthBarSkin.drawShieldAlpha(g, HealthBarSkin.Shield.CYAN, end, 0, right - end, h, alpha);
                if (right > end) {
                    g.fill(end, 0, end + 1, h, scaleColorAlpha(0xDDE8FFFF, alpha));
                }
            } else {
                g.fill(end,0,right,h,tone(0x73daff,alpha));
                for (int y=0; y<h; y++) for (int x=end+(h-y)%5; x<right; x+=5)
                    g.fill(x,y,Math.min(right,x+2),y+1,tone(0xe8ffff,alpha));
            }
        } else {
            float shRem = motion.anim.shieldBreakRemaining(now);
            if (shRem > 0.0F) {
                HealthBarFx.drawShieldBreak(g, 0, h, end, r, Math.min(w, motion.anim.brokenShield() * unit), shRem);
            }
        }
        if (!self && "keheng".equals(com.myriad.client.ClientDataHolder.characterId())) {
            int bits=com.myriad.client.ClientDataHolder.syncedCounter("g1_keheng_due/"+e.playerId());
            float pending=Float.intBitsToFloat(bits);
            if(Float.isFinite(pending)&&pending>0){
                float left=Math.max(0,e.health()-Math.max(0,pending-e.shield()));
                int forecast=l+Math.clamp(Math.round(left*unit),0,hp);
                g.fill(forecast,0,end,h,0xAAEAC577);
                g.fill(forecast,0,forecast+1,h,0xFFFFF5DB);
                number=Math.round(e.health())+" → "+Math.round(left);
                if(left==0){
                    int cx=r+7;
                    for(int i=0;i<12;i++){
                        double a=i*Math.PI/6;
                        int x=cx+(int)Math.round(5*Math.sin(a)),y=h/2-(int)Math.round(5*Math.cos(a));
                        g.fill(x,y,x+1,y+1,0xFFFFCC66);
                    }
                    g.fill(cx,h/2-4,cx+1,h/2+1,0xFFFFF5DB);
                    g.fill(cx-2,h/2+1,cx,h/2+2,0xFFEAC577);
                }
            }
        }
        if (flash > 0.30F && !soft && (hero || boss || e.kind() == Kind.DUMMY)) {
            int rimA = Math.clamp(Math.round(130 * flash * (alpha / 255f)), 0, 155);
            g.fill(l - 1, -1, r + 1, 0, (rimA << 24) | 0xFFF2CC);
        }
        if (hero && e.level() > 0 && !compact) {
            int bw = HERO_LEVEL_BADGE_WIDTH;
            if (barSkin) {
                HealthBarSkin.drawLevelBadgeAlpha(g, l - bw, -3, bw, h + 6, immune || marked, alpha);
            } else {
                g.fill(l-bw+1,-3,l,h+3,ink);
                g.fill(l-bw+2,-2,l-1,h+2,metal);
                g.fill(l-bw+3,-1,l-2,h+1,ink);
            }
            g.centeredText(font,Integer.toString(e.level()),l-bw/2,0,tone(0xffffff,alpha));
            if (e.resource() != Resource.NONE && HealthOptions.enabled(Toggle.RESOURCE)) {
                int pixels = Math.round(e.percent()*w/100f);
                if (barSkin) {
                    HealthBarSkin.drawFrameAlpha(g, HealthBarSkin.Frame.SLIM_RES, l - 1, h + 2, w + 2, 4, alpha);
                    if (pixels > 0) {
                        HealthBarSkin.Fill resFill = switch (e.resource()) {
                            case HEAT -> HealthBarSkin.Fill.HEAT;
                            case OVERHEAT -> HealthBarSkin.Fill.OVERHEAT;
                            default -> HealthBarSkin.Fill.MANA;
                        };
                        HealthBarSkin.drawFillAlpha(g, resFill, l, h + 3, pixels, 2, alpha);
                    }
                } else {
                    g.fill(l-1,h+2,r+1,h+6,ink);
                    int color = switch(e.resource()) {
                        case HEAT -> 0xff902c;
                        case OVERHEAT -> 0xff3948;
                        default -> 0x46b8ff;
                    };
                    if (pixels > 0) g.fill(l,h+3,l+pixels,h+5,tone(color,alpha));
                }
            }
        }
        if (immune) {
            if (barSkin) {
                HealthBarSkin.drawImmuneShieldAlpha(g, r + 2, -2, 10, alpha);
            } else {
                g.fill(r+3,-2,r+12,5,ink);
                g.fill(r+4,-1,r+11,4,metal);
                g.fill(r+5,4,r+10,6,metal);
                g.fill(r+7,6,r+8,7,metal);
            }
        }
        if (boss && !compact) {
            if (barSkin) {
                HealthBarSkin.drawBossCapLeftAlpha(g, l - 8, -3, 15, 17, alpha);
                HealthBarSkin.drawBossCapRightAlpha(g, r - 7, -3, 15, 17, alpha);
            } else {
                for (int cx : new int[]{l,r}) for (int y=-6; y<=6; y++) {
                    int d = 6-Math.abs(y);
                    g.fill(cx-d-1,y+5,cx+d+2,y+6,ink);
                    g.fill(cx-d,y+5,cx+d+1,y+6,metal);
                    if (d>=2) g.fill(cx-d+2,y+5,cx+d-1,y+6,tone(y<0?0xeca5ff:0xa751e4,alpha));
                }
            }
        }
        int white = tone(0xffffff,alpha);
        if (e.kind() == Kind.TOWER) {
            if (!name.isEmpty()) {
                int half = font.width(name) / 2 + 2;
                g.fill(-half, -14, half, -3, tone(0x101720, alpha * 4 / 5));
                g.centeredText(font, name, 0, -12, white);
            }
            if (!number.isEmpty()) g.centeredText(font, number, 0, 2, white);
            return;
        }
        if (!number.isEmpty()) g.centeredText(font,number,0,boss ? 1 : -12,white);
        if (!name.isEmpty()) {
            int ty=number.isEmpty() || boss?-12:-22;
            var controller = com.myriad.client.gui.lobby.SeatMarks.controller(e.playerId());
            boolean automated = controller != null;
            if (automated) {
                name=com.myriad.client.gui.lobby.SeatMarks.display(name);
                controller.draw(g, font.width(name)/2-3, ty, alpha);
            }
            g.centeredText(font,name,automated?-6:0,ty,white);
        }
    }

    /** Stone battlements and a glass bevel. Keep both map glyphs outside the health scale. */
    private static void building(GuiGraphicsExtractor g, Kind kind, int l, int end, int r, int alpha, boolean shieldIcon) {
        boolean tower = kind == Kind.TOWER;
        int rim = tone(tower ? 0xb59d78 : 0xeed298, alpha);
        if (tower) {
            for (int x = l + 5; x < r - 3; x += 8) g.fill(x, -2, x + 4, 0, rim);
            g.fill(l, 4, end, 5, scaleColorAlpha(0x40142538, alpha));
        } else {
            g.fill(l + 3, -2, r - 3, -1, rim);
            g.fillGradient(l, 0, end, 4, scaleColorAlpha(0x68ffffff, alpha), 0x00ffffff);
            g.fill(l, 6, end, 7, scaleColorAlpha(0x45dfffff, alpha));
        }
        var glyph = tower ? TOWER_GLYPH : CRYSTAL_GLYPH;
        var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
        if (atlas.getSprite(glyph) == atlas.missingSprite()) return;
        buildingCap(g, glyph, l - 14, rim, alpha);
        if (!shieldIcon) buildingCap(g, glyph, r + 2, rim, alpha);
    }

    private static void buildingCap(GuiGraphicsExtractor g, Identifier glyph, int x, int rim, int alpha) {
        g.fill(x + 1, -2, x + 11, 10, rim);
        g.fill(x, -1, x + 12, 9, rim);
        g.fill(x + 1, -1, x + 11, 9, tone(0x0c1a2b, alpha));
        g.blitSprite(RenderPipelines.GUI_TEXTURED, glyph, x + 1, -1, 10, 10, HealthBarSkin.tintAlpha(alpha));
    }
}
