package com.myriad.client.overlay;

import com.myriad.character.skills.keheng.TimeTheft;
import com.myriad.character.skills.yike.RainbowCalibration;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.CombatHudSkillRules;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.payload.ControlStatusPayload;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/** Compact, stacked reason cards. All flags come from the owner's server snapshot, never an animation. */
public final class ControlStatusOverlay {
    private ControlStatusOverlay() {}
    private static final ControlStatusPayload EMPTY = ControlStatusPayload.empty();
    private static ControlStatusPayload latest = EMPTY;
    private enum Covered { STUN, ROOT, IMMUNE, UNSTOPPABLE, GUARD }
    private static final EnumSet<Covered> drawn = EnumSet.noneOf(Covered.class);
    private static final List<Badge> badges = new ArrayList<>();
    private static HudGeometry.Box footprint;
    private static int[] widths = new int[4];
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private static long received;
    private static final Set<Integer> towers = new HashSet<>();
    private static net.minecraft.client.multiplayer.ClientLevel towerWorld;
    public static void towerLock(com.myriad.network.payload.TowerLockPayload lock) {
        var level = Minecraft.getInstance().level;
        if (level != towerWorld) towers.clear();
        towerWorld = level;
        if (!lock.locked()) {
            towers.remove(lock.tower());
        } else if (towers.add(lock.tower()) && Minecraft.getInstance().player != null) {
            KillAnnouncementOverlay.interrupt();
            Minecraft.getInstance().player.playSound(net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE, .45F, 1.12F);
        }
    }
    public static void reset() {
        footprint = null;
        towers.clear();
        towerWorld = null;
        latest = EMPTY;
        world = null;
        received = 0;
        drawn.clear();
        badges.clear();
    }
    public static void receive(ControlStatusPayload p) {
        var mc = Minecraft.getInstance(); latest = p; world = mc.level; received = world == null ? 0 : world.getGameTime();
    }
    public static ControlStatusPayload current() {
        var mc = Minecraft.getInstance();
        if (!ClientDataHolder.modEnabled() || mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.level == null || mc.level != world || !latest.role().equals(ClientDataHolder.characterId())
                || !latest.dimension().equals(mc.level.dimension().identifier().toString())) return EMPTY;
        long age = com.myriad.client.duel.DuelClient.holdingHud() ? 0 : mc.level.getGameTime() - received;
        if (age < 0 || age > ControlStatusPayload.STALE_TICKS) return EMPTY;
        return age == 0 || !latest.active() ? latest : latest.elapsed((int) age);
    }
    private record Row(Component text, int color) {}

    /** HudOverlay draws this strip before the classic buff list in the same frame. */
    public static boolean replacesBuff(String key) {
        return switch (key) {
            case "g1_stun" -> drawn.contains(Covered.STUN);
            case "g1_root" -> drawn.contains(Covered.ROOT);
            case "g1_control_immune" -> drawn.contains(Covered.IMMUNE);
            case "g1_unstoppable" -> drawn.contains(Covered.UNSTOPPABLE);
            case "g1_guard12", "g1_guard25", "g1_guard18", "g1_guard_ink_sub" -> drawn.contains(Covered.GUARD);
            default -> false;
        };
    }

    private static Component movement(ControlStatusPayload s) {
        String key = "cendu".equals(s.role()) && !com.myriad.client.input.TideInput.rushing()
                ? "control.myriad.cendu_motion"
                : "rivet".equals(s.role()) && ClientDataHolder.syncedCounter("g1_rivet_tier") > 0
                ? "control.myriad.tow" : "control.myriad.motion";
        return Component.translatable(key);
    }

    private static String seconds(int ticks) { return String.format(Locale.ROOT, "%.1f", ticks / 20d); }
    /** Screen-space footprint for this frame, so a projected tower cannot obscure the lock warning. */
    public static HudGeometry.Box drawnBounds() { return footprint; }

    public static HudGeometry.Box footprint() {
        // The tactical map draws controls after the world plates, so never reuse the previous frame.
        if (com.myriad.client.input.TacticalMapInput.isOpen()
                || com.myriad.client.render.MinimapOverlay.isHeld()) return null;
        return footprint;
    }

    public static void render(GuiGraphicsExtractor gui, Font font, boolean combatPanel) {
        footprint = null;
        drawn.clear();
        badges.clear();
        var s = current();
        var client = Minecraft.getInstance();
        if (client.level != towerWorld || client.player == null || !client.player.isAlive()
                || client.player.isSpectator() || !ClientDataHolder.canFight()) towers.clear();
        if (Option.HUD_DECOR.on() && Astral.enabled()) {
            var owner = ClientDataHolder.currentPlayerSnapshot(client);
            if (owner != null && owner.modEnabled() && owner.combatActive() && client.player.isAlive()
                    && !client.player.isSpectator() && !client.gui.hud.isHidden() && ClientDataHolder.buffTicks("hero_respawn") == 0)
                drawStrip(gui, font, owner, s, combatPanel);
            return;
        }
        if (!s.active() && towers.isEmpty()) return;
        var rows = new ArrayList<Row>();
        if (!towers.isEmpty()) rows.add(new Row(Component.translatable("hud.myriad.tower_locked"), 0xFFFF926D));
        if (!combatPanel && s.stun() > 0) rows.add(new Row(Component.translatable("control.myriad.stun", seconds(s.stun())), 0xFFFFCC6A));
        if (s.root() > 0) rows.add(new Row(Component.translatable("control.myriad.root", seconds(s.root())), 0xFF9CDFFF));
        if (!combatPanel && s.silence() > 0) rows.add(new Row(Component.translatable("control.myriad.silence", seconds(s.silence())), 0xFFD5AEFF));
        if (s.actionRate() < 1) rows.add(new Row(Component.translatable("control.myriad.action_slow", Math.max(1, Math.round(s.actionRate() * 100))), 0xFF92EAE5));
        if (s.charge() == 0 && s.motion() > 0) rows.add(new Row(movement(s), 0xFFB5CFFF));
        if (rows.isEmpty()) return;
        var mc = Minecraft.getInstance();
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        float hudScale = com.myriad.client.hud.HudGeometry.viewportScale(sw, sh);
        int limit = Math.max(80, Math.min(312, Math.round((sw - 18) / Math.max(0.5f, hudScale))));
        // Keep tower and control warnings above the open map without a wide bar across its legend.
        int width = com.myriad.client.input.TacticalMapInput.isOpen()
                ? Math.clamp(rows.stream().mapToInt(row -> font.width(row.text) + 16).max().orElse(80), 80, limit)
                : limit;
        var wrapped = rows.stream().map(row -> font.split(row.text, width - 16)).toList();
        int height = wrapped.stream().mapToInt(p -> p.size() * 11 + 9).sum() + 5;
        float scale = Math.min(hudScale, sh * .32f / Math.max(1, height));
        float x = sw * .5f, top = sh * .14f;
        if (com.myriad.client.duel.DuelClient.active()) top = Math.max(top, com.myriad.client.duel.DuelHud.reserve(sw,sh));
        gui.pose().pushMatrix(); gui.pose().translate(x, top); gui.pose().scale(scale);
        int left = -width / 2; gui.fill(left, 0, left + width, height, 0xE5101926);
        int y = 5;
        for (int i = 0; i < rows.size(); i++) {
            gui.fill(left, y-1, left+2, y + wrapped.get(i).size() * 11, rows.get(i).color);
            for (var line : wrapped.get(i)) { gui.text(font, line, left+8, y, rows.get(i).color); y += 11; }
            y += 9;
        }
        gui.pose().popMatrix();
        footprint = bounds(sw, top, width, height, scale);
    }

    private static HudGeometry.Box bounds(int screenWidth, float top, int width, int height, float scale) {
        int w = (int) Math.ceil(width * scale);
        return new HudGeometry.Box((screenWidth - w) / 2, (int) top, w, (int) Math.ceil(height * scale), scale);
    }

    private static final int STUN = 0xFFFFCC6A, ROOT = 0xFF9CDFFF, SILENCE = 0xFFD5AEFF;
    private static final int TICK_SECOND = 20;
    private static final int[] RING_X = {0, 4, 7, 8, 7, 4, 0, -4, -7, -8, -7, -4};
    private static final int[] RING_Y = {-8, -7, -4, 0, 4, 7, 8, 7, 4, 0, -4, -7};
    private record Badge(String label, int color, int ticks, int dial, int width) {}

    /** Only a known window or the explicitly labelled last second may drive a dial. */
    private static void badge(List<Badge> list, Font font, String label, int color, int ticks, int window) {
        if (ticks > 0) label += " " + CombatHudSkillRules.cooldownText(ticks) + "s";
        int dial = ticks > 0 && ticks <= window && Astral.motion() && !Option.FLASH_LIMIT.on() ? window : 0;
        list.add(new Badge(label, color, ticks, dial, font.width(label) + (dial > 0 ? 32 : 12)));
    }

    private static void timed(List<Badge> list, Font font, String key, int color, int ticks) {
        if (ticks > 0) badge(list, font, Language.getInstance().getOrDefault(key, key), color, ticks, TICK_SECOND);
    }

    private static void visibleEffect(List<Badge> list, Font font, MobEffectInstance effect, String key, int color) {
        if (effect != null && effect.showIcon() && (effect.isInfiniteDuration() || effect.getDuration() > 0))
            badge(list, font, Language.getInstance().getOrDefault(key, key), color, effect.getDuration(), TICK_SECOND);
    }

    private static void marks(List<Badge> list, Font font, String role) {
        if ("keheng".equals(role)) {
            int count = ClientDataHolder.syncedCounter("g1_keheng_marks");
            int ticks = ClientDataHolder.buffTicks("g1_keheng_mark_window");
            if (count > 0 && ticks > 0) badge(list, font, Component.translatable("control.myriad.time_marks", count).getString(),
                    Astral.GOLD, ticks, TimeTheft.MARK_WINDOW_TICKS);
        } else if ("luoxia".equals(role)) {
            int count = ClientDataHolder.syncedCounter("g1_luoxia_chase_stacks");
            int ticks = ClientDataHolder.buffTicks("g1_luoxia_chase_ticks");
            if (count > 0 && ticks > 0) badge(list, font, Component.translatable("control.myriad.chase", count).getString(),
                    Astral.GOLD, ticks, TICK_SECOND);
        } else if ("yike".equals(role)) {
            // The server takes independent maxima. The longest window may belong to a different target.
            int peak = ClientDataHolder.syncedCounter(RainbowCalibration.MARKS_COUNTER);
            if (peak > 0 && ClientDataHolder.buffTicks(RainbowCalibration.MARK_WINDOW_COUNTER) > 0)
                badge(list, font, Component.translatable("control.myriad.peak_marks", peak).getString(), Astral.JADE, 0, 0);
        }
    }

    private static void drawStrip(GuiGraphicsExtractor g, Font font, PlayerDataPayload owner,
                                  ControlStatusPayload s, boolean combatPanel) {
        var player = Minecraft.getInstance().player;
        var list = badges;
        if (!towers.isEmpty()) badge(list, font, Component.translatable("hud.myriad.tower_locked").getString(), 0xFFFF926D, 0, 0);
        timed(list, font, "recap.myriad.control.5", STUN, s.stun());
        timed(list, font, "recap.myriad.control.4", ROOT, s.root());
        timed(list, font, "recap.myriad.control.6", SILENCE, s.silence());
        if (s.actionRate() < 1) badge(list, font, Component.translatable("control.myriad.action_rate",
                Math.max(1, Math.round(s.actionRate() * 100))).getString(), Astral.JADE, 0, 0);
        visibleEffect(list, font, player.getEffect(MobEffects.SLOWNESS), "effect.minecraft.slowness", ROOT);
        int immune = 0, unstoppable = 0;
        boolean guard = false;
        if (HudLayoutConfig.state(HudLayoutConfig.Element.BUFFS).visible()) {
            immune = ClientDataHolder.buffTicks("g1_control_immune");
            unstoppable = ClientDataHolder.buffTicks("g1_unstoppable");
            timed(list, font, "control.myriad.immune", Astral.JADE, immune);
            timed(list, font, "control.myriad.unstoppable", Astral.GOLD, unstoppable);
            if (!combatPanel && owner.shield() > 0) badge(list, font, Component.translatable("control.myriad.shield",
                    (long) Math.ceil(owner.shield())).getString(), Astral.GOLD, 0, 0);
            // Overlapping arrays apply the strongest reduction. Their short leases refresh while inside.
            guard = ClientDataHolder.buffTicks("g1_guard25") > 0 || ClientDataHolder.buffTicks("g1_guard18") > 0
                    || ClientDataHolder.buffTicks("g1_guard_ink_sub") > 0
                    || ClientDataHolder.buffTicks("g1_guard12") > 0;
            if (guard) badge(list, font, Component.translatable("control.myriad.guard").getString(), Astral.JADE, 0, 0);
            marks(list, font, owner.characterId());
            visibleEffect(list, font, player.getEffect(MobEffects.POISON), "effect.minecraft.poison", 0xFFBBE992);
            visibleEffect(list, font, player.getEffect(MobEffects.WITHER), "effect.minecraft.wither", SILENCE);
        }
        boolean moving = s.charge() == 0 && s.motion() > 0;
        if (list.isEmpty() && !moving) return;
        int sw = g.guiWidth(), sh = g.guiHeight();
        float scale = HudGeometry.viewportScale(sw, sh);
        int width = Math.clamp((int) (sw / scale) - 2 * (HudGeometry.TEAM_WIDTH + 12), 180, 348);
        var hint = moving ? font.split(movement(s), width - 12) : null;
        if (widths.length < list.size()) widths = new int[list.size()];
        int lines = 0;
        for (int i = 0; i < list.size(); i++) {
            int w = Math.min(list.get(i).width, width);
            if (lines == 0 || widths[lines - 1] + 3 + w > width) widths[lines++] = w;
            else widths[lines - 1] += 3 + w;
        }
        int height = lines * 24 + (hint == null ? 0 : 7 + 11 * hint.size());
        float top = Math.max(104 * scale, sh * .25f);
        scale = Math.min(scale, (sh * .42f - top) / height);
        if (scale <= 0) return;
        int background = (Option.HUD_OPACITY.value() * 234 / 100 << 24) | 0x07162B;
        g.pose().pushMatrix().translate(sw * .5f, top).scale(scale);
        int index = 0, y = 0;
        for (int line = 0; line < lines; line++, y += 24) {
            int x = -widths[line] / 2, end = x + widths[line];
            while (x < end) {
                Badge b = list.get(index++);
                int w = Math.min(b.width, width), inset = b.dial > 0 ? 26 : 6;
                g.fill(x, y, x + w, y + 21, background);
                g.fill(x, y + 2, x + 2, y + 19, b.color);
                if (b.dial > 0) dial(g, font, x + 13, y + 10, b);
                String text = b.width <= width ? b.label : font.plainSubstrByWidth(b.label, w - inset - 5);
                g.text(font, text, x + inset, y + 6, b.color);
                x += w + 3;
            }
        }
        if (hint != null) {
            g.fill(-width / 2, y, width / 2, height, background);
            for (var part : hint) {
                g.text(font, part, -width / 2 + 6, y + 4, 0xFFB5CFFF);
                y += 11;
            }
        }
        g.pose().popMatrix();
        if (s.stun() > 0) drawn.add(Covered.STUN);
        if (s.root() > 0) drawn.add(Covered.ROOT);
        if (immune > 0) drawn.add(Covered.IMMUNE);
        if (unstoppable > 0) drawn.add(Covered.UNSTOPPABLE);
        if (guard) drawn.add(Covered.GUARD);
        int span = hint == null ? 0 : width;
        for (int i = 0; i < lines; i++) span = Math.max(span, widths[i]);
        footprint = bounds(sw, top, span, height, scale);
    }

    private static void dial(GuiGraphicsExtractor g, Font font, int x, int y, Badge b) {
        for (int i = 0; i < RING_X.length; i++) {
            int px = x + RING_X[i], py = y + RING_Y[i];
            g.fill(px - 1, py - 1, px + 1, py + 1, i * b.dial < b.ticks * RING_X.length ? b.color : 0xFF38516A);
        }
        g.centeredText(font, b.dial / TICK_SECOND + "s", x, y - 4, Astral.WHITE);
    }
}
