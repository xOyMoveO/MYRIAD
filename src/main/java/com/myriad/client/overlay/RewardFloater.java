package com.myriad.client.overlay;
import com.myriad.network.payload.RewardFloatPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
public final class RewardFloater {
    // Entity ids are local to the level. Never merge merely because projections happen to overlap.
    private record Entry(RewardFloatPayload reward, long born, net.minecraft.client.multiplayer.ClientLevel level) {}
    private static final java.util.List<Entry> ENTRIES = new java.util.ArrayList<>();

    public static RewardFloatPayload merge(RewardFloatPayload a, RewardFloatPayload b, long age) {
        if (age < 0 || age > 4 || a.target() != b.target()
                || (long)a.gold() + b.gold() > Integer.MAX_VALUE || (long)a.xp() + b.xp() > Integer.MAX_VALUE) return null;
        return new RewardFloatPayload(a.target(), a.x(), a.y(), a.z(), a.gold() + b.gold(), a.xp() + b.xp());
    }

    public static void add(RewardFloatPayload p) {
        var level = Minecraft.getInstance().level;
        if (level == null || !com.myriad.client.state.ClientPreferences.Option.FLOAT_REWARDS.on()) return;
        long now = level.getGameTime();
        for (int i = ENTRIES.size() - 1; i >= 0; i--) {
            var e = ENTRIES.get(i);
            var sum = e.level == level ? merge(e.reward, p, now - e.born) : null;
            if (sum != null) {
                ENTRIES.set(i, new Entry(sum, e.born, level));
                return;
            }
        }
        ENTRIES.add(new Entry(p, now, level));
        if (ENTRIES.size() > 32) ENTRIES.removeFirst();
    }

    public static void render(GuiGraphicsExtractor gui, Font font) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || ENTRIES.isEmpty()) return;
        long now = mc.level.getGameTime();
        ENTRIES.removeIf(e -> e.level != mc.level || now < e.born || now - e.born >= 20);
        var placed = new java.util.ArrayList<net.minecraft.client.gui.navigation.ScreenRectangle>();
        for (var e : ENTRIES.reversed()) {
            var r = e.reward;
            long age = now - e.born;
            double lift = com.myriad.client.gui.astral.Astral.motion() ? age * .025 : 0;
            var point = new Vec3(r.x(), r.y() + lift, r.z());
            var camera = mc.gameRenderer.mainCamera();
            if (point.subtract(camera.position()).dot(new Vec3(camera.forwardVector())) <= 0) continue;
            var p = mc.gameRenderer.projectPointToScreen(point);
            int x = (int)((p.x + 1) * .5 * gui.guiWidth()), y = (int)((1 - p.y) * .5 * gui.guiHeight());
            String gold = r.gold() > 0 ? Component.translatable("hud.myriad.reward_gold", r.gold()).getString() : "";
            String xp = r.xp() > 0 ? Component.translatable("hud.myriad.reward_xp", r.xp()).getString() : "";
            int width = Math.max(font.width(gold), font.width(xp)) + 4;
            int height = gold.isEmpty() || xp.isEmpty() ? 11 : 22;
            for (int i = 0; i < placed.size(); i++) {
                var b = placed.get(i);
                if (x + width / 2 > b.left() && x - width / 2 < b.right() && y < b.bottom() && y + height > b.top()) {
                    y = b.top() - height;
                    i = -1;
                }
            }
            placed.add(new net.minecraft.client.gui.navigation.ScreenRectangle(x - width / 2, y, width, height));
            int alpha = Math.min(255, (int)(20 - age) * 32) << 24;
            if (!gold.isEmpty()) gui.centeredText(font, gold, x, y, alpha | 0xFFD34F);
            if (!xp.isEmpty()) gui.centeredText(font, xp, x, gold.isEmpty() ? y : y + 11, alpha | 0x91E6FF);
        }
    }
}
