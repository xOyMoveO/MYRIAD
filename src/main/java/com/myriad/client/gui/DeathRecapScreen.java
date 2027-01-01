package com.myriad.client.gui;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Page;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.client.state.RecapAnalysis;
import com.myriad.client.state.RecapAnalysis.By;
import com.myriad.client.state.RecapAnalysis.Group;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.DeathRecapPayload.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;

/** One owner's frozen receipts. No live enemy lookup, camera controls or gameplay requests. */
public final class DeathRecapScreen extends PanelScreen {
    private static final List<Integer> WINDOWS = List.of(10, 5, 3, 1);
    private static final int[] DAMAGE = {0xffffaf86, 0xff8fc7ff, 0xffeee5ff, MUTED};
    private static final int SHIELD = 0xff8fc7ff;
    private static final int[] ACCENTS = {DANGER, SHIELD, JADE, GOLD, VIOLET};
    private final Screen parent;
    private final List<DeathRecapPayload> lives;
    private final Object connection;
    private final UUID owner;
    private By by = By.TIME;
    private int life, window, index = Integer.MAX_VALUE, returnIndex;
    private RecapAnalysis analysis;
    private Group filter;
    private Page page;
    private int left, top, span, foot, rowTop, rowHeight;
    private long changed = MenuMotion.nowMs();
    private Component status;
    private int statusColor;
    private final List<Component> metrics = new ArrayList<>();
    private final List<Component> labels = new ArrayList<>();
    private final List<Component> descriptions = new ArrayList<>();
    private record Row(Component heading, Component value, Component body, int color, double fraction) {}

    public DeathRecapScreen(DeathRecapPayload recap) { this(recap, null); }
    public DeathRecapScreen(DeathRecapPayload recap, Screen parent) { this(List.of(recap), parent); }

    public DeathRecapScreen(List<DeathRecapPayload> lives, Screen parent) {
        super(t("title"), parent == null ? PanelAudio.Scene.MATCH : PanelAudio.Scene.HISTORY);
        this.parent = parent;
        connection = minecraft.getConnection();
        owner = minecraft.player == null ? null : minecraft.player.getUUID();
        this.lives = lives.stream().filter(r -> r.present() && r.belongsTo(owner)).toList();
        life = this.lives.size() - 1;
    }

    private static Component t(String key, Object... args) { return Component.translatable("recap.myriad." + key, args); }
    private static String number(double n) {
        return String.format(Locale.ROOT, n == Math.rint(n) ? "%.0f" : "%.2f", n);
    }
    private static Component seconds(int ticks) { return t("seconds", number(ticks / 20d)); }
    private DeathRecapPayload recap() { return lives.get(life); }

    public boolean live() { return parent == null; }
    private boolean authorized() {
        return !lives.isEmpty() && connection == minecraft.getConnection() && minecraft.player != null
                && minecraft.player.getUUID().equals(owner);
    }

    @Override public void tick() {
        if (!authorized()) minecraft.setScreenAndShow(null);
    }

    @Override public void onClose() {
        if (filter != null && authorized()) {
            filter = null;
            refresh(returnIndex);
        } else minecraft.setScreenAndShow(authorized() ? parent : null);
    }

    private void refresh(int targetPage) {
        changed = MenuMotion.nowMs();
        index = targetPage;
        rebuildWidgets();
    }

    private void show(By next) {
        filter = null;
        by = next;
        refresh(next == By.TIME ? Integer.MAX_VALUE : 0);
    }

    private void move(int direction) {
        if (page != null && (direction > 0 ? page.hasNext() : page.hasPrevious())) refresh(index + direction);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
            move(event.key() == InputConstants.KEY_PAGEUP ? -1 : 1);
            return true;
        }
        return super.keyPressed(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return super.mouseScrolled(x, y, dx, dy);
        move(dy > 0 ? -1 : 1);
        return true;
    }

    @Override protected void buildPanel() {
        if (!authorized()) return;
        int seconds = WINDOWS.get(window);
        analysis = RecapAnalysis.of(recap(), seconds * 20);
        left = Math.max(10, (width - 660) / 2);
        top = Math.max(9, (height - 378) / 2);
        foot = height - top - 19;
        span = width - left * 2;
        int right = left + span;
        place("close", ui.icon(right - 19, top, 19, Component.translatable("gui.done"), "close",
                () -> minecraft.setScreenAndShow(authorized() ? parent : null)));
        int select = Math.min(102, Math.max(68, span / 4));
        place("life", ui.dropdown(right - select - 80, top, select, 19,
                IntStream.range(0, lives.size()).mapToObj(i -> t("life", i + 1, lives.size())).toList(), life,
                i -> { life = i; show(by); }));
        place("period", ui.dropdown(right - 76, top, 53, 19,
                WINDOWS.stream().map(i -> seconds(i * 20)).toList(), window,
                i -> { window = i; show(by); }));

        labels.clear(); metrics.clear(); descriptions.clear();
        String unknown = t("unmeasured").getString();
        metric("loss", number(analysis.health()));
        metric("absorbed", number(analysis.absorbed()));
        metric("healing", analysis.measured() ? number(analysis.healing()) : unknown);
        metric("granted", analysis.measured() ? number(analysis.granted()) : unknown);
        metric("duration", seconds(analysis.controlledTicks()).getString());

        var fatal = recap().hits().stream().filter(Hit::fatal).findFirst();
        status = recap().voidKiller() != null ? voidCause()
                : fatal.map(hit -> t("cause", source(hit.source()))).orElse(t("no_cause"));
        statusColor = fatal.isPresent() || recap().voidKiller() != null ? DANGER : MUTED;
        Component cause = status;
        if (filter != null) { status = t("filtered", label(filter), filter.hits().size()); statusColor = JADE; }
        if (!analysis.measured()) { status = t("legacy"); statusColor = GOLD; }
        if (recap().limited()) {
            status = analysis.measured() ? t("clipped") : t("clipped_legacy");
            statusColor = GOLD;
        }

        if (status != cause) status = cause.copy().append(" · ").append(status);
        int tabTop = top + 71;
        for (By mode : By.values()) {
            int x = left + span * mode.ordinal() / 4;
            int end = left + span * (mode.ordinal() + 1) / 4;
            place("tab." + mode, ui.button(x, tabTop, end - x, 18, t("by." + mode.name().toLowerCase(Locale.ROOT)),
                    Kind.TAB, () -> show(mode)).selected(mode == by));
        }
        primary("tab." + by);
        rowTop = tabTop + 22;
        rowHeight = height < 240 ? 25 : 31;
        var groups = analysis.groups(by);
        boolean chart = by != By.TIME && filter == null;
        List<? extends Receipt> events = filter == null ? analysis.events() : filter.hits();
        boolean direct = by == By.TIME && fatal.isEmpty();
        int count = chart ? groups.size() : events.size() + (direct ? 1 : 0);
        page = Page.of(count, Math.max(1, (foot - rowTop - 3) / rowHeight), index);
        index = page.index();
        for (int i = page.first(); i < page.end(); i++) {
            Group group = chart ? groups.get(i) : null;
            Row row = chart ? groupRow(group) : i < events.size() ? eventRow(events.get(i))
                    : new Row(t("death").copy().append(" · ").append(cause), seconds(0), t("death_tick"), DANGER, Double.NaN);
            int y = rowTop + (i - page.first()) * rowHeight;
            place("row." + by + "." + i, new ReceiptButton(y, row, group));
        }
        place("back", ui.button(left, foot, Math.min(94, span / 3), 19,
                filter != null ? t("all") : Component.translatable("gui.back"), Kind.SECONDARY, this::onClose).material(Face.BACK));
        place("prev", ui.button(right - 95, foot, 26, 19, Component.literal("<"), Kind.SECONDARY, () -> move(-1)).material(Face.COMPACT))
                .active = page.hasPrevious();
        place("next", ui.button(right - 26, foot, 26, 19, Component.literal(">"), Kind.SECONDARY, () -> move(1)).material(Face.COMPACT))
                .active = page.hasNext();
    }

    private void metric(String key, String value) {
        labels.add(t("metric." + key));
        metrics.add(Component.literal(value));
        descriptions.add(t("note." + key, value));
    }

    private Component voidCause() {
        return recap().voidKiller().isEmpty() ? t("void") : t("void_credit", recap().voidKiller());
    }

    private static Component actor(Source source) {
        return switch (source.category()) {
            case 0 -> Component.literal(source.name()).append(" · ").append(Component.translatable("character.myriad." + source.role()));
            case 4 -> Component.translatable(source.name());
            default -> t("source." + source.category());
        };
    }
    private static Component ability(Source source) {
        if (source.category() == 5) return t("environment." + switch (source.name()) {
            case "fall" -> "fall";
            case "inFire", "onFire", "lava", "hotFloor" -> "fire";
            case "drown" -> "drown";
            case "outOfWorld" -> "void";
            case "mob", "magic", "indirectMagic" -> "field";
            default -> "other";
        });
        if (source.category() != 0) return actor(source);
        if (source.basic()) return t("basic");
        return source.skill().isBlank() ? t("skill") : Component.translatable("skill.myriad." + source.skill());
    }
    private static Component source(Source s) {
        return s.category() == 0 || s.category() == 5 ? actor(s).copy().append(" / ").append(ability(s)) : actor(s);
    }
    private Component label(Group group) {
        var hit = group.hits().getFirst();
        return switch (by) {
            case ATTACKER -> actor(hit.source());
            case SKILL -> hit.source().category() == 0
                    ? Component.translatable("character.myriad." + hit.source().role()).append(" / ").append(ability(hit.source()))
                    : ability(hit.source());
            case TYPE -> t("kind." + hit.kind());
            default -> throw new IllegalStateException();
        };
    }
    private Row groupRow(Group group) {
        double fraction = analysis.fraction(group);
        return new Row(label(group), t("portion", number(group.total()), number(100 * fraction)),
                t("split", number(group.health()), number(group.absorbed()), group.hits().size()),
                by == By.TYPE ? DAMAGE[group.hits().getFirst().kind()] : JADE, fraction);
    }

    private Row eventRow(Receipt event) {
        var time = (event.before() == 0 ? t("death_tick").copy() : Component.literal("−").append(seconds(event.before()))).append("  ");
        return switch (event) {
            case Hit hit -> {
                var from = hit.source();
                var tag = hit.fatal() ? t("fatal") : t("kind." + hit.kind());
                var heading = hit.fatal() ? tag.copy().append(" · ").append(source(from)).append("  ").append(time)
                        : time.append(tag).append("  ").append(source(from));
                var details = !analysis.measured() ? t("totals", number(hit.health()), number(hit.shield()))
                        : hit.shield() > 0 ? t("spent", number(hit.shield()), number(hit.healthAfter()))
                        : t("pool", number(hit.healthAfter() + hit.health()), number(hit.healthAfter()));
                if (hit.fatal()) details = t("kind." + hit.kind()).copy().append("  ").append(details);
                yield new Row(heading, Component.literal("−" + number(hit.total())), details,
                        hit.fatal() ? DANGER : hit.shield() > 0 ? SHIELD : DAMAGE[hit.kind()], Double.NaN);
            }
            case Control control -> new Row(time.append(t("control." + control.kind())), seconds(control.ticks()),
                    source(control.source()), VIOLET, Double.NaN);
            case Vital v -> {
                String key = v.change().name().toLowerCase(Locale.ROOT);
                yield new Row(time.append(t("change." + key)), Component.literal((v.delta() > 0 ? "+" : "") + number(v.delta())),
                        t(v.change() == Change.SHIELD ? "shield_pool" : "pool", number(v.from()), number(v.to())),
                        v.change() == Change.SHIELD ? GOLD : v.change() == Change.HEAL ? JADE : MUTED, Double.NaN);
            }
        };
    }

    private void drill(Group group) {
        if (group == null) return;
        PanelAudio.play(PanelAudio.Cue.TAB);
        returnIndex = index;
        filter = group;
        refresh(0);
    }

    private final class ReceiptButton extends ResultView.ReportButton {
        private final Row row;
        private final boolean chart;
        private boolean hovered;
        ReceiptButton(int y, Row row, Group group) {
            super(left, y, span, rowHeight - 1, row.heading().copy().append("  ").append(row.value()).append("\n").append(row.body()),
                    button -> drill(group));
            this.row = row;
            chart = group != null;
            var detail = getMessage().copy();
            if (chart) detail.append("\n").append(t("trace"));
            else if (analysis.measured()) {
                List<? extends Receipt> events = filter == null ? analysis.events() : filter.hits();
                int slot = page.first() + (y - rowTop) / rowHeight;
                if (slot < events.size()) {
                    var event = events.get(slot);
                    detail.append("\n").append(t("receipt", recap().life().tick() - event.before(), event.order()));
                }
            }
            setTooltip(Tooltip.create(detail));
        }
        @Override public void playDownSound(SoundManager sounds) {}
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float dt) {
            int x = getX(), y = getY(), h = getHeight(), right = x + getWidth();
            boolean focus = isHoveredOrFocused();
            if (chart && focus && !hovered) PanelAudio.play(PanelAudio.Cue.HOVER);
            hovered = focus;
            ButtonSkin.draw(g, Face.ROW, x, y, getWidth(), h, active, hoverStrength(focus), false,
                    chart && showingPress(), isFocused());
            int room = Math.min(font.width(row.value()), span / 2);
            text(g, row.heading(), x + 8, y + 3, span - room - 22, row.color() == DANGER ? DANGER : TEXT);
            text(g, row.value(), right - room - 7, y + 3, room, row.color());
            text(g, row.body(), x + 8, y + h - 11, span - 22, MUTED);
            if (chart) {
                progress(g, x + 6, y + h - 2, span - 12, 1, row.fraction(), row.color());
                text(g, Component.literal(">"), right - 10, y + h - 12, 8, GOLD);
            }
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        if (!authorized() || page == null) return;
        g.fill(0, 0, width, height, 0x92030c19);
        panel(g, left - 7, top - 6, span + 14, foot - top + 31);
        Astral.icon(g, "lock", left + 1, top + 3, 13);
        text(g, title, left + 18, top + 5, span - Math.min(102, Math.max(68, span / 4)) - 103, GOLD);
        int y = top + 24;
        for (int i = 0; i < labels.size(); i++) {
            int x = left + span * i / 5;
            int end = left + span * (i + 1) / 5 - 1;
            g.fillGradient(x, y, end, y + 28, RAISED, PANEL);
            text(g, labels.get(i), x + 4, y + 3, end - x - 7, MUTED);
            text(g, metrics.get(i), x + 4, y + 15, end - x - 7, ACCENTS[i]);
            if (mx >= x && mx < end && my >= y && my < y + 28)
                g.setTooltipForNextFrame(font.split(descriptions.get(i), Math.min(210, span - 20)), mx, my);
        }
        text(g, status, left + 3, top + 57, span - 6, statusColor);
        if (my >= top + 55 && my < top + 69 && mx >= left && mx < left + span)
            g.setTooltipForNextFrame(font.split(status, Math.min(240, span - 14)), mx, my);
        int progress = Math.round(span * PolishMotion.TAB.progress(changed));
        g.fill(left, rowTop - 3, left + progress, rowTop - 2, EDGE);
        if (page.count() == 0) wrapped(g, t("no_damage"), left + 4, rowTop + 5, span - 8, foot - rowTop - 6, MUTED);
        text(g, Component.literal((page.count() == 0 ? 0 : index + 1) + "/" + page.count()),
                left + span - 65, foot + 5, 39, TEXT);
        int offset = Math.min(94, span / 3) + 6;
        text(g, t(by == By.TIME || filter != null ? "ordered" : "trace"), left + offset,
                foot + 5, span - offset - 99, MUTED);
        super.extractRenderState(g, mx, my, partial);
    }
}
