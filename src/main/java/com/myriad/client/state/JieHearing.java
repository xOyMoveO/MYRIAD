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
    private JieHearing() {}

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
        if (!active()) {
            ECHOES.clear();
            if (ClientDataHolder.buffTicks("jie_crescent") > 0) {
                gui.fill(x-12, y+13, x+12, y+15, 0xffdbc0ff);
            }
            return;
        }
        long now = mc.level.getGameTime();
        gui.fill(0, 0, gui.guiWidth(), gui.guiHeight(), 0x34241254);
        int remaining = ClientDataHolder.buffTicks("jie_rift");
        boolean returning = ClientDataHolder.buffTicks("jie_return") > 0;
        String label = returning ? "◇" : String.format(java.util.Locale.ROOT, "%.1f", Math.max(0, remaining-(duel>0?4:8))/20.0);
        gui.text(font, label, x-font.width(label)/2, y+20, 0xffe9defe);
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
}
