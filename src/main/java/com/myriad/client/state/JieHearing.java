package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Convert sounds before the volume gate, including muted output. No entity lookup or persistent tracking. */
public final class JieHearing {
    private record Echo(int direction, int elevation, double strength, long time, boolean breath) {}
    private static final List<Echo> ECHOES = new ArrayList<>();
    private static boolean wasRiftActive = false;
    private static long riftEnterMs = 0L;
    private static long riftExitMs = 0L;
    private JieHearing() {}

    public static void reset() {
        ECHOES.clear();
        wasRiftActive = false;
        riftEnterMs = 0L;
        riftExitMs = 0L;
    }

    public static boolean active() {
        return ClientDataHolder.buffTicks("jie_rift") > 0;
    }

    public static void heard(SoundInstance sound) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.player == null || mc.level == null || !active() || sound.isRelative()) return;
        String name = sound.getIdentifier().getPath();
        int range = name.contains("breath") ? 5 : name.endsWith(".step") ? 8 : name.contains("sprint") ? 12
                : name.contains("splash") || name.contains("fall") || name.contains("attack") ? 14
                : name.contains("explode") || sound.getIdentifier().getNamespace().equals("myriad") ? 18 : 0;
        if (range == 0) return;
        var source = new Vec3(sound.getX(), sound.getY(), sound.getZ());
        var pos = mc.player.position();
        var offset = source.subtract(pos);
        double distance = offset.length();
        if (distance >= range || offset.horizontalDistance() < .45 && Math.abs(offset.y) < 2) return;
        var ray = new ClipContext(mc.player.getEyePosition(), source.add(0,.25,0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player);
        double strength = (1 - distance/range) * (mc.level.clip(ray).getType() == HitResult.Type.MISS ? 1 : .4);
        long now = mc.level.getGameTime();
        int direction = (int)Math.round(Math.atan2(-offset.x, offset.z) * 4 / Math.PI);
        ECHOES.removeIf(e -> e.time > now || now - e.time >= 7);
        ECHOES.add(new Echo(direction, Math.abs(offset.y) > 2 ? (int)Math.signum(offset.y) : 0, strength, now, name.contains("breath")));
        ECHOES.sort(Comparator.comparingDouble(Echo::strength).reversed());
        int recent = 0;
        for (var it = ECHOES.iterator(); it.hasNext();) {
            if (now - it.next().time < 2 && ++recent > 2) it.remove();
        }
    }

    public static void draw(GuiGraphicsExtractor gui, Font font) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gui.hud.isHidden()) return;
        int x = gui.guiWidth()/2, y = gui.guiHeight()/2;
        int duel=ClientDataHolder.buffTicks("jie_duel");
        if (duel>0) {
            String label=String.format(java.util.Locale.ROOT,"◇ %.1f ◇",duel/20.0);
            gui.text(font,label,x-font.width(label)/2,32,duel>20?0xffdabdff:0xffffaa77);
        }
        boolean inRift = active();
        long wallNow = System.currentTimeMillis();
        boolean quiet = com.myriad.client.LobbyClient.reducedMotion();
        if (inRift && !wasRiftActive) {
            riftEnterMs = wallNow;
        } else if (!inRift && wasRiftActive) {
            riftExitMs = wallNow;
        }
        wasRiftActive = inRift;

        int w = gui.guiWidth(), h = gui.guiHeight();
        if (!inRift) {
            ECHOES.clear();
            // Crisp void-shatter flash along the outer screen flanks right after emerging from the rift.
            long exitAge = wallNow - riftExitMs;
            if (!quiet && exitAge >= 0L && exitAge < 300L) {
                double u = exitAge / 300.0;
                double fadeOut = Math.pow(1.0 - u, 1.7);
                int edgeW = (int) Math.max(2, (w * 0.14) * (1.0 - 0.55 * u));
                int edgeH = (int) Math.max(2, (h * 0.10) * (1.0 - 0.55 * u));
                int darkA = (int) (72 * fadeOut);
                if (darkA > 2) {
                    drawVignetteBands(gui, w, h, edgeW, edgeH, darkA, 0x160634);
                }
                // Twin silver-violet dimensional shear lines flying outward across left/right edges (crosshair stays clear).
                int slashA = (int) (220 * fadeOut);
                int glowA = (int) (130 * fadeOut);
                if (slashA > 4) {
                    int coreCol = (slashA << 24) | 0xFAF4FF;
                    int auraCol = (glowA << 24) | 0x9E6BFF;
                    int spread = (int) (w * (0.24 + 0.24 * u));
                    int spanH = (int) (h * 0.52);
                    int yTop = y - spanH / 2;
                    for (int sgn : new int[]{-1, 1}) {
                        int baseX = x + sgn * spread;
                        for (int step = 0; step < 12; step++) {
                            int segY0 = yTop + (spanH * step) / 12;
                            int segY1 = yTop + (spanH * (step + 1)) / 12 + 1;
                            int skew = (int) (sgn * (step - 5.5) * 4.5);
                            int px = baseX + skew;
                            gui.fill(px - 3, segY0, px + 4, segY1, auraCol);
                            gui.fill(px - 1, segY0, px + 2, segY1, coreCol);
                        }
                    }
                }
            }
            if (ClientDataHolder.buffTicks("jie_crescent") > 0) {
                gui.fill(x-12, y+13, x+12, y+15, 0xffdbc0ff);
            }
            return;
        }
        long now = mc.level.getGameTime();
        int remaining = ClientDataHolder.buffTicks("jie_rift");
        boolean returning = ClientDataHolder.buffTicks("jie_return") > 0;
        // Clear center vision with layered deep-void vignette borders instead of a flat opaque purple sheet.
        gui.fill(0, 0, w, h, returning ? 0x221C0A46 : 0x161B0B3E);
        double pulse = quiet ? 0.0 : Math.sin(wallNow * (returning ? 0.024 : 0.005)) * 0.5 + 0.5;
        int vW = (int) (w * (returning ? 0.19 + 0.03 * pulse : 0.15));
        int vH = (int) (h * (returning ? 0.16 + 0.025 * pulse : 0.12));
        drawVignetteBands(gui, w, h, vW, vH, returning ? 128 : 96, 0x12052E);
        // Subtle dimensional rift frame lines along left/right flanks; intensify sharply during exit buildup.
        int railAlpha = (int) (returning ? (120 + 95 * pulse) : (48 + 30 * pulse));
        int railCol = (railAlpha << 24) | (returning ? 0xF4E8FF : 0x9E6BFF);
        int railInset = returning ? (int) (w * (0.045 + 0.015 * pulse)) : (int) (w * 0.025);
        gui.fill(railInset, h / 6, railInset + 2, h - h / 6, railCol);
        gui.fill(w - railInset - 2, h / 6, w - railInset, h - h / 6, railCol);
        // Brief inward-closing dark-silver shear flash when first slipping into the rift.
        long enterAge = wallNow - riftEnterMs;
        if (!quiet && enterAge >= 0L && enterAge < 240L) {
            double u = enterAge / 240.0;
            double fade = 1.0 - u;
            int flashA = (int) (185 * fade);
            int inset = (int) (w * (0.06 + 0.22 * u));
            int lineCol = (flashA << 24) | 0xEAD8FF;
            gui.fill(inset, h / 8, inset + 2, h - h / 8, lineCol);
            gui.fill(w - inset - 2, h / 8, w - inset, h - h / 8, lineCol);
        }
        String label = returning ? "◇" : String.format(java.util.Locale.ROOT, "%.1f", Math.max(0, remaining-(duel>0?4:8))/20.0);
        gui.text(font, label, x-font.width(label)/2, y+20, returning ? 0xfffff4ff : 0xffe9defe);
        for (var e : ECHOES) {
            long age = now-e.time;
            if (age < 0 || age >= 7) continue;
            double angle = e.direction*Math.PI/4 - Math.toRadians(mc.player.getYRot());
            int color = ((int)((90+165*e.strength)*(7-age)/7)<<24) | 0xbceaff;
            double r = 43 + age*1.5;
            for (int i=-10; i<=10; i++) {
                double a = angle + i*.022;
                int u = x + (int)(Math.sin(a)*r), v = y - (int)(Math.cos(a)*r);
                gui.fill(u-1,v-1,u+1,v+1,color);
                if(e.breath) {
                    int dx=(int)Math.round(5*Math.sin(a)), dy=(int)Math.round(-5*Math.cos(a));
                    gui.fill(u-1+dx,v-1+dy,u+1+dx,v+1+dy,color);
                }
                if (i == 0 && e.elevation != 0)
                    gui.text(font,e.elevation > 0 ? "↑":"↓",u-2,v-4-e.elevation*8,color);
            }
        }
    }

    private static void drawVignetteBands(GuiGraphicsExtractor gui, int w, int h, int edgeW, int edgeH, int maxAlpha, int rgb) {
        final int steps = 4;
        for (int i = 0; i < steps; i++) {
            int a = (maxAlpha * (steps - i)) / (steps * 2 + 1);
            if (a <= 0) continue;
            int col = (a << 24) | (rgb & 0xFFFFFF);
            int x0 = (edgeW * i) / steps, x1 = (edgeW * (i + 1)) / steps;
            int y0 = (edgeH * i) / steps, y1 = (edgeH * (i + 1)) / steps;
            gui.fill(0, y0, w, y1, col);
            gui.fill(0, h - y1, w, h - y0, col);
            gui.fill(x0, y1, x1, h - y1, col);
            gui.fill(w - x1, y1, w - x0, h - y1, col);
        }
    }
}
