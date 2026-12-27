package com.myriad.client.gui;

import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.DeathRecapPayload.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Non-pausing, wrapped and scrollable. Opens on request so it never interrupts death spectating. */
public final class DeathRecapScreen extends Screen {
    private final DeathRecapPayload recap;
    private final Screen parent;
    private int scroll, maximum;
    private int panelX, panelY, panelW, panelH;
    private final long openedAtMs = MenuMotion.nowMs();
    private record Line(Component text, int color) {}
    private record Key(Source source, int kind) {}
    public DeathRecapScreen(DeathRecapPayload recap) { this(recap, null); }
    public DeathRecapScreen(DeathRecapPayload recap, Screen parent) {
        super(Component.translatable("recap.myriad.title"));
        this.recap = recap;
        this.parent = parent;
    }
    @Override protected void init() {
        panelW = Math.max(180, Math.min(480, width - 24));
        panelH = Math.max(150, Math.min(308, height - 24));
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        addRenderableWidget(LobbyTheme.button(panelX + (panelW - 104) / 2, panelY + panelH - 27, 104, 19,
                Component.translatable("gui.done"), b -> onClose()));
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        scroll = Math.clamp(scroll - (int)(dy * 24), 0, maximum); return true;
    }
    private static String number(double value) { return String.format(Locale.ROOT, "%.1f", value); }
    private static Component source(Source s) {
        Component name = s.category() == 0 ? Component.literal(s.name())
                : s.category() == 4 ? Component.translatable(s.name()) : Component.translatable("recap.myriad.source." + s.category());
        var text = Component.empty().append(name);
        if (!s.role().isBlank()) text.append(" · ").append(Component.translatable("character.myriad." + s.role()));
        if (s.category() == 0) text.append(" / ").append(s.basic() ? Component.translatable("recap.myriad.basic")
                : s.skill().isBlank() ? Component.translatable("recap.myriad.skill") : Component.translatable("skill.myriad." + s.skill()));
        else if (s.category() == 5) text.append(" / ").append(Component.translatable("recap.myriad.environment." + switch (s.name()) {
            case "fall" -> "fall";
            case "inFire", "onFire", "lava", "hotFloor" -> "fire";
            case "drown" -> "drown";
            case "outOfWorld" -> "void";
            case "mob", "magic", "indirectMagic" -> "field";
            default -> "other";
        }));
        return text;
    }
    private List<Line> lines() {
        var lines = new ArrayList<Line>();
        double health = recap.hits().stream().mapToDouble(Hit::health).sum(), shield = recap.hits().stream().mapToDouble(Hit::shield).sum();
        lines.add(new Line(Component.translatable("recap.myriad.window", DeathRecapPayload.WINDOW / 20), 0xFFB4C8D8));
        if (recap.voidKiller() != null) {
            Component outcome = recap.voidKiller().isEmpty()
                    ? Component.translatable("recap.myriad.void")
                    : Component.translatable("recap.myriad.void_credit", recap.voidKiller());
            lines.add(new Line(outcome, 0xFFFF887C));
        }
        lines.add(new Line(Component.translatable("recap.myriad.totals", number(health), number(shield)), 0xFFF3E2BB));
        double[] kinds = new double[4];
        for (var hit : recap.hits()) kinds[hit.kind()] += hit.health() + hit.shield();
        int[] colors = {0xFFFFAD7D, 0xFF83BFFF, 0xFFF1F4FF, 0xFFB9C2CF};
        for (int i = 0; i < kinds.length; i++) if (kinds[i] > 0) lines.add(new Line(Component.translatable("recap.myriad.share",
                Component.translatable("recap.myriad.kind." + i), number(kinds[i]), number(100 * kinds[i] / (health + shield))), colors[i]));
        lines.add(new Line(Component.translatable("recap.myriad.scope"), 0xFF90A9BA));
        if (recap.limited()) lines.add(new Line(Component.translatable("recap.myriad.limited"), 0xFFFFBB66));
        lines.add(new Line(Component.translatable("recap.myriad.breakdown"), 0xFF8CD6F5));
        var groups = new LinkedHashMap<Key, double[]>();
        for (var hit : recap.hits()) {
            var totals = groups.computeIfAbsent(new Key(hit.source(), hit.kind()), ignored -> new double[2]);
            totals[0] += hit.health(); totals[1] += hit.shield();
        }
        var ranked = new ArrayList<>(groups.entrySet());
        ranked.sort(Comparator.<Map.Entry<Key, double[]>>comparingDouble(e -> e.getValue()[0] + e.getValue()[1]).reversed());
        for (var group : ranked) lines.add(new Line(Component.translatable("recap.myriad.damage_row", source(group.getKey().source),
                Component.translatable("recap.myriad.kind." + group.getKey().kind), number(group.getValue()[0]), number(group.getValue()[1])), 0xFFE3ECF4));
        if (groups.isEmpty()) lines.add(new Line(Component.translatable("recap.myriad.no_damage"), 0xFF90A9BA));
        lines.add(new Line(Component.translatable("recap.myriad.controls"), 0xFF8CD6F5));
        for (var control : recap.controls()) lines.add(new Line(Component.translatable("recap.myriad.control_row", number(control.before() / 20d),
                source(control.source()), Component.translatable("recap.myriad.control." + control.kind()), number(control.ticks() / 20d)), 0xFFD4B4EE));
        if (recap.controls().isEmpty()) lines.add(new Line(Component.translatable("recap.myriad.no_control"), 0xFF90A9BA));
        lines.add(new Line(Component.translatable("recap.myriad.timeline"), 0xFF8CD6F5));
        for (var hit : recap.hits()) lines.add(new Line(Component.translatable("recap.myriad.hit_row", number(hit.before() / 20d),
                source(hit.source()), Component.translatable("recap.myriad.kind." + hit.kind()), number(hit.health()), number(hit.shield()),
                hit.fatal() ? Component.translatable("recap.myriad.fatal") : Component.empty()), hit.fatal() ? 0xFFFF887C : 0xFFC4D1DC));
        return lines;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelX, panelY, panelW, panelH);
        LobbyTheme.header(gui, font, panelX, panelY, panelW, title, null, LobbyTheme.GOLD);
        int left = panelX + 10, top = panelY + 30;
        int innerW = Math.max(20, panelW - 20);
        int bottom = Math.max(top + 16, panelY + panelH - 35);
        int wrap = Math.max(1, innerW - 20);
        var paragraphs = lines();
        var wrapped = paragraphs.stream().map(l -> font.split(l.text, wrap)).toList();
        int total = wrapped.stream().mapToInt(p -> p.size() * 12 + 7).sum();
        int viewportH = Math.max(1, bottom - top - 8);
        maximum = Math.max(0, total - viewportH); scroll = Math.clamp(scroll, 0, maximum);
        LobbyTheme.subpanel(gui, left, top, innerW, bottom - top, false);
        gui.enableScissor(left + 3, top + 3, left + innerW - 7, bottom - 3);
        int y = top + 5 - scroll;
        for (int i = 0; i < paragraphs.size(); i++) {
            for (var text : wrapped.get(i)) { gui.text(font, text, left + 8, y, paragraphs.get(i).color); y += 12; }
            y += 7;
        }
        gui.disableScissor();
        LobbyTheme.scrollbar(gui, left + innerW - 5, top + 4, bottom - top - 8, scroll, maximum, viewportH);
        LobbyTheme.divider(gui, panelX + 10, panelY + panelH - 31, panelW - 20);
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        LobbyTheme.endFloating(gui);
    }
}
