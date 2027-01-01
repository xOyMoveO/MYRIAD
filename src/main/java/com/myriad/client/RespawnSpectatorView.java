package com.myriad.client;

import com.myriad.MyriadClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.DeathRecapStore;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.SpectatorTargetPayload;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** 死亡等待期间锁定第一人称附体视角，并保存/恢复玩家原先的相机模式。 */
public final class RespawnSpectatorView {
    private static CameraType previousCameraType;
    private static boolean active;
    private static String targetName = "";
    private static DeathRecapPayload priorLife;
    private static Summary summary;
    private static final int[] DAMAGE_COLORS = {0xFFFFAD7D, 0xFF83BFFF, 0xFFF1F4FF, 0xFFB9C2CF};

    private RespawnSpectatorView() { }

    private static long summaryUntil;
    private static SpectatorTargetPayload target;
    private static int receivedTick;
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private record Panel(Player subject, float yaw, SpectatorTargetPayload snapshot, int received) {}
    private static final ScopedValue<Panel> PANEL = ScopedValue.newInstance();

    public static void update(SpectatorTargetPayload next) {
        if (!next.active()) {
            reset();
            return;
        }
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (active && world != mc.level) reset();
        if (!active) {
            previousCameraType = mc.options.getCameraType();
            priorLife = DeathRecapStore.latest();
            summaryUntil = Util.getMillis() + 5000L;
        }
        if (!active || !targetName.equals(next.targetName())) CombatHudOverlay.resetMotion();
        active = true;
        world = mc.level;
        targetName = next.targetName();
        target = next;
        receivedTick = mc.player.tickCount;
        enforceFirstPerson();
    }

    // The vanilla camera packet can arrive before the tracked ally spawns on this client.
    public static void enforceFirstPerson() {
        if (!active) return;
        var mc = Minecraft.getInstance();
        if (mc.level != world || mc.player == null) {
            reset();
            return;
        }
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        var hud = target.hud();
        if (hud == null) {
            if (mc.getCameraEntity() != mc.player) mc.setCameraEntity(mc.player);
            return;
        }
        if (!world.dimension().identifier().equals(hud.dimension())) return;
        var entity = world.getEntity(hud.ownerEntityId());
        if (entity instanceof net.minecraft.world.entity.player.Player ally && ally.isAlive()
                && ally.getName().getString().equals(targetName) && mc.getCameraEntity() != ally)
            mc.setCameraEntity(ally);
    }

    /** Only the combat panel reads the ally. Input, menus and respawn timers always belong to the viewer. */
    public static <T> T combatPanel(java.util.function.Supplier<T> draw) {
        if (PANEL.isBound()) return draw.get();
        var mc = Minecraft.getInstance();
        if (!active) {
            if (mc.player == null) return draw.get();
            var local = new Panel(mc.player, mc.player.getYRot(), null, 0);
            return ScopedValue.where(PANEL, local).call(draw::get);
        }
        var hud = target.hud();
        if (hud == null || mc.level != world || mc.player == null || mc.player.tickCount < receivedTick || mc.player.tickCount - receivedTick > 12
                || !(mc.getCameraEntity() instanceof net.minecraft.world.entity.player.Player ally)
                || ally == mc.player || !ally.isAlive() || ally.getId() != hud.ownerEntityId()
                || world.getEntity(hud.ownerEntityId()) != ally || !ally.getName().getString().equals(targetName)
                || !world.dimension().identifier().equals(hud.dimension())) return null;
        var selected = new Panel(ally, ally.getYRot(), target, receivedTick);
        return ScopedValue.where(PANEL, selected).call(draw::get);
    }

    public static SpectatorTargetPayload panel() { return PANEL.isBound() ? PANEL.get().snapshot() : null; }
    public static int snapshotTick(int ownerTick) { return panel() == null ? ownerTick : PANEL.get().received(); }
    public static Player subject() { return PANEL.isBound() ? PANEL.get().subject() : Minecraft.getInstance().player; }
    public static float panelYaw() { return PANEL.get().yaw(); }

    /** Teammate packets contain no private directional input. */
    public static int hoverChoice(java.util.function.IntSupplier localInput) {
        return panel() == null ? localInput.getAsInt() : -1;
    }

    static boolean summaryVisible(long now) { return active && now < summaryUntil; }

    public static boolean isActive() {
        return active;
    }

    public static String targetName() {
        return targetName;
    }

    public static void reset() {
        if (active && previousCameraType != null) {
            var mc = Minecraft.getInstance();
            if (mc.level == world && mc.player != null && mc.getCameraEntity() != mc.player)
                mc.setCameraEntity(mc.player);
            mc.options.setCameraType(previousCameraType);
            CombatHudOverlay.resetMotion();
        }
        previousCameraType = null;
        active = false;
        target = null;
        world = null;
        summaryUntil = 0;
        targetName = "";
        priorLife = null;
        summary = null;
    }

    public static com.myriad.client.hud.CombatHudLayout.Bounds occupied(int width, int height) {
        if (!active || ClientDataHolder.buffTicks("hero_respawn") <= 0) return null;
        if (summaryVisible(Util.getMillis())) {
            var e = com.myriad.client.hud.HudLayoutConfig.Element.PROMPTS;
            var state = com.myriad.client.hud.HudLayoutConfig.state(e);
            if (!state.visible()) return null;
            var box = com.myriad.client.hud.HudGeometry.at(e, state, width, height);
            return new com.myriad.client.hud.CombatHudLayout.Bounds(box.x(), box.y(), box.w(), box.h());
        }
        int w = Math.min(272, width - 8);
        return new com.myriad.client.hud.CombatHudLayout.Bounds((width-w)/2, 31, w, 16);
    }

    public static int renderCompact(GuiGraphicsExtractor gui, Font font, int minimumTop) {
        if (!active || summaryVisible(Util.getMillis()) || ClientDataHolder.currentPlayerSnapshot(Minecraft.getInstance()) == null) return 0;
        int ticks = ClientDataHolder.buffTicks("hero_respawn");
        if (ticks <= 0) return 0;
        var line = Component.translatable("hud.myriad.hero_respawn", Math.ceilDiv(ticks, 20))
                .append("  ·  ").append(targetName.isBlank() ? Component.translatable("hud.myriad.spectating_none")
                        : Component.translatable("hud.myriad.respawn.follow", fitName(font, targetName, 90)));
        int x = gui.guiWidth() / 2;
        int w = Math.min(272, Math.min(gui.guiWidth() - 8, font.width(line) + 16));
        int top = Math.max(31, minimumTop);
        CombatHudOverlay.plate(gui, x - w / 2, top, w, 16);
        Astral.label(gui, line, x, top + 8, w - 8, 1, Astral.GOLD);
        return top + 19;
    }

    /** Called inside the movable 174 × 97 PROMPTS group. Leave its centre open for the ally's view. */
    public static void render(GuiGraphicsExtractor gui, Font font) {
        if (!summaryVisible(Util.getMillis()) || ClientDataHolder.currentPlayerSnapshot(Minecraft.getInstance()) == null) return;
        int ticks = ClientDataHolder.buffTicks("hero_respawn");
        if (ticks <= 0) return;
        int x = gui.guiWidth() / 2, y = gui.guiHeight() / 2;
        Component countdown = Component.translatable("hud.myriad.hero_respawn", Math.ceilDiv(ticks, 20));
        var recap = DeathRecapStore.latest();
        if (recap == priorLife) recap = null;
        boolean decorated = Astral.enabled() && Option.UI_DEATH.on() && Option.HUD_DECOR.on();
        Component target = targetName.isBlank() ? Component.translatable("hud.myriad.spectating_none")
                : Component.translatable(decorated ? "hud.myriad.respawn.follow" : "hud.myriad.spectating",
                        fitName(font, targetName, 90));
        var key = MyriadClient.KEY_DEATH_RECAP;
        var binding = key.isUnbound() ? Component.literal("/myriad recap") : key.getTranslatedKeyMessage();
        if (!decorated) {
            gui.fill(x - 87, y - 32, x + 87, y - 12, 0xD0101722);
            Astral.label(gui, countdown, x, y - 22, 162, 1, 0xFFFFD782);
            gui.fill(x - 87, y + 11, x + 87, y + 27, 0xB8101722);
            Astral.label(gui, target, x, y + 19, 162, 1, 0xFFB9DFFF);
            if (recap != null) Astral.label(gui, Component.translatable("recap.myriad.hint", binding),
                    x, y + 35, 162, 1, 0xFFFFD48B);
            return;
        }
        CombatHudOverlay.eventPlate(gui, x - 87, y - 32, 174, 23);
        crystal(gui, x - 69, y - 21, ticks);
        Astral.label(gui, countdown, x + 14, y - 21, 130, 1.18f, Astral.GOLD);
        if (recap != null && (summary == null || summary.source != recap)) summary = summarize(recap);
        int h = 17;
        if (recap != null) h += 11 + (summary.cause == null ? 0 : 11) + (summary.types > 0 ? 15 : 0);
        CombatHudOverlay.eventPlate(gui, x - 87, y + 9, 174, h);
        int line = y + 18;
        Astral.label(gui, target, x, line, 162, 1, Astral.JADE);
        if (recap == null) return;
        if (summary.cause != null) {
            line += 11;
            Astral.label(gui, summary.cause, x, line, 162, 1, 0xFFFFAC9B);
        }
        if (summary.types > 0) {
            line += 11;
            damage(gui, summary, x, line);
            line += 4;
        }
        Component hint = Component.translatable(recap.limited() ? "hud.myriad.respawn.limited" : "hud.myriad.respawn.recap",
                binding, DeathRecapPayload.WINDOW / 20);
        Astral.label(gui, hint, x, line + 11, 162, 1, Astral.GOLD);
    }

    private static String fitName(Font font, String name, int width) {
        return font.width(name) <= width ? name : font.plainSubstrByWidth(name, width - font.width("…")) + "…";
    }

    /** Four facets settle over the final three seconds. No guessed total, local clock or delayed callback. */
    private static void crystal(GuiGraphicsExtractor g, int x, int y, int ticks) {
        boolean animate = Astral.motion() && !Option.FLASH_LIMIT.on() && Option.UI_PARTICLES.on();
        float gap = animate ? Math.clamp((ticks - 1) / 60f, 0, 1) : 0;
        var pose = g.pose();
        pose.pushMatrix().translate(x, y).scale(.82f, 1f).rotate((float) (Math.PI / 4));
        pose.pushMatrix().translate(-gap * 2, -gap * 2);
        g.fillGradient(-5, -5, 0, 0, 0xFFFCFFF2, 0xFF89FFF5);
        pose.popMatrix();
        pose.pushMatrix().translate(gap * 2, -gap * 2);
        g.fillGradient(0, -5, 5, 0, 0xFF44D6DB, 0xFF166B95);
        pose.popMatrix();
        pose.pushMatrix().translate(gap * 2, gap * 2);
        g.fillGradient(0, 0, 5, 5, 0xFF2FADB1, 0xFF18486B);
        pose.popMatrix();
        pose.pushMatrix().translate(-gap * 2, gap * 2);
        g.fillGradient(-5, 0, 0, 5, 0xFF93FFEF, 0xFF2CC7B4);
        pose.popMatrix();
        pose.popMatrix();
    }

    private record Summary(DeathRecapPayload source, Component cause, double[] amounts, double total, int types) {}

    /** Compute once per immutable recap. A last hit without the fatal flag is not a kill attribution. */
    private static Summary summarize(DeathRecapPayload recap) {
        Component cause = null;
        if (recap.voidKiller() != null) {
            cause = recap.voidKiller().isEmpty() ? Component.translatable("recap.myriad.void")
                    : Component.translatable("recap.myriad.void_credit", recap.voidKiller());
        }
        double[] amounts = new double[DAMAGE_COLORS.length];
        double total = 0;
        int types = 0;
        for (var hit : recap.hits()) {
            double amount = (double) hit.health() + hit.shield();
            if (amount > 0 && amounts[hit.kind()] == 0) types++;
            amounts[hit.kind()] += amount;
            total += amount;
            if (cause == null && hit.fatal()) {
                var source = hit.source();
                var name = switch (source.category()) {
                    case 0 -> Component.literal(source.name());
                    case 4 -> Component.translatable(source.name());
                    default -> Component.translatable("recap.myriad.source." + source.category());
                };
                cause = Component.translatable("recap.myriad.fatal").append(" ").append(name);
            }
        }
        return new Summary(recap, cause, amounts, total, types);
    }

    private static void damage(GuiGraphicsExtractor g, Summary s, int x, int y) {
        int width = 160 / s.types;
        int slot = 0, left = x - 80;
        double sum = 0;
        for (int i = 0; i < s.amounts.length; i++) {
            double amount = s.amounts[i];
            if (amount <= 0) continue;
            sum += amount;
            int right = x - 80 + (int) Math.round(sum * 160 / s.total);
            if (right > left) g.fill(left, y + 6, right, y + 8, DAMAGE_COLORS[i]);
            left = right;
            var label = Component.translatable("hud.myriad.respawn.kind." + i, Math.round(amount * 100 / s.total));
            Astral.label(g, label, x - 80 + width * slot++ + width / 2, y, width - 2, 1, DAMAGE_COLORS[i]);
        }
    }
}
