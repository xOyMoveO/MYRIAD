package com.myriad.client.gui;

import static com.myriad.client.gui.astral.Astral.*;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.state.MatchHistory;
import com.myriad.client.state.MatchHistory.Game;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The archive has no requeue, praise or invite actions. */
public final class MatchHistoryScreen extends ResultView {
    private final Screen parent;
    private final MatchHistory history;
    private List<Game> games, visible = List.of();
    private String mode, role;
    private LocalDate date;
    private int page, rows, x, w;
    private boolean confirm, busy;
    private String message = "", summary = "", best = "";

    public MatchHistoryScreen(Screen parent, MatchHistory history) {
        super("history");
        this.parent = parent;
        this.history = history;
    }

    @Override protected void init() {
        x = Math.max(10, (width - 600) / 2);
        w = width - x*2;
        rows = Math.max(1, (height - 127) / 21);
        if (games == null && !busy) {
            busy = true;
            history.read().whenCompleteAsync((list, error) -> {
                games = list == null ? List.of() : list;
                busy = false;
                if (error != null) message = tr("io_error").getString();
                refresh();
            }, Minecraft.getInstance());
        }
        action(x + w - 63, 10, 63, 18, Component.translatable("gui.back"), false, this::onClose);
        if (games == null) return;
        visible = games.stream().filter(r -> r.matches(mode, role, date)).toList();
        int count = visible.size();
        int col = w / 3;
        action(x, 34, col - 2, 18, tr("mode", mode == null ? tr("all") : modeName(mode)), mode != null, () -> {
            mode = next(mode, Game::mode); filter();
        });
        action(x + col, 34, col - 2, 18, tr("hero", role == null ? tr("all") : hero(role)), role != null, () -> {
            role = next(role, g -> g.self().character()); filter();
        });
        action(x + col*2, 34, col - 2, 18, tr("date", date == null ? tr("all") : date.toString()), date != null, () -> {
            date = next(date, Game::date); filter();
        });
        summary = best = "";
        if (count > 0) {
            var top = visible.stream().collect(Collectors.groupingBy(g -> g.self().character(), Collectors.counting()))
                    .entrySet().stream().max(java.util.Map.Entry.comparingByValue()).orElseThrow().getKey();
            int max = visible.stream().mapToInt(g -> g.self().heroDamage()).max().orElse(0);
            String averages = String.format(Locale.ROOT, "%.1f / %.1f / %.1f",
                    visible.stream().mapToInt(g -> g.self().kills()).average().orElseThrow(),
                    visible.stream().mapToInt(g -> g.self().deaths()).average().orElseThrow(),
                    visible.stream().mapToInt(g -> g.self().assists()).average().orElseThrow());
            summary = tr("summary", count, Math.round(100.0 * visible.stream().filter(Game::victory).count() / count),
                    averages).getString();
            best = tr("best", hero(top), fmt(max)).getString();
        }
        page = Math.clamp(page, 0, Math.max(0, (count-1)/rows));
        for (int i = 0; i < rows && page*rows+i < count; i++) {
            var game = visible.get(page*rows+i);
            String outcome = game.sheet().winner().isEmpty() ? "draw" : game.victory() ? "win" : "loss";
            var label = Component.literal(game.date() + "   " + modeName(game.mode()) + "   " + tr(outcome).getString()
                    + "    " + hero(game.self().character()) + "    " + kda(game.self()) + "    " + clock(game.sheet().durationSeconds()));
            tab(x, 84 + i*21, w, 20, label, false, () -> minecraft.setScreenAndShow(
                    new MatchResultsScreen(game.sheet(), game.report(), game.recap(), this, false)));
        }
        action(x, height-29, 26, 19, Component.literal("‹"), false, () -> turn(-1)).active = page > 0;
        action(x+70, height-29, 26, 19, Component.literal("›"), false, () -> turn(1)).active = (page+1)*rows < count;
        int button = Math.min(104, (w-105)/2);
        action(x+w-2*button-4, height-29, button, 19, tr("export"), false, () -> {
            busy = true; confirm = false; rebuildWidgets();
            history.export(visible).whenCompleteAsync((path, error) -> {
                message = error == null ? tr("exported", path.getFileName().toString()).getString() : tr("io_error").getString();
                busy = false; refresh();
            }, Minecraft.getInstance());
        }).active = count > 0 && !busy;
        action(x+w-button, height-29, button, 19, tr(confirm ? "confirm_clear" : "clear"), confirm, () -> {
            if (!confirm) { confirm = true; rebuildWidgets(); return; }
            busy = true; confirm = false; rebuildWidgets();
            history.clear().whenCompleteAsync((unused, error) -> {
                busy = false;
                if (error == null) { games = List.of(); mode = role = null; date = null; message = ""; }
                else message = tr("io_error").getString();
                refresh();
            }, Minecraft.getInstance());
        }).active = !busy && !games.isEmpty();
    }

    private String modeName(String key) { return map(key.replace("_ai", "")) + (key.endsWith("_ai") ? " AI" : ""); }
    private void refresh() { if (Minecraft.getInstance().gui.screen() == this) rebuildWidgets(); }
    private <T> T next(T current, Function<Game,T> key) {
        var values = games.stream().map(key).distinct().toList();
        int index = current == null ? 0 : values.indexOf(current)+1;
        return index < values.size() ? values.get(index) : null;
    }
    private void filter() { page = 0; turn(0); }
    private void turn(int step) { page += step; confirm = false; message = ""; rebuildWidgets(); }
    @Override public void onClose() {
        if (confirm) { confirm = false; rebuildWidgets(); }
        else minecraft.setScreenAndShow(parent);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0 || confirm || games == null) return false;
        turn(dy > 0 ? -1 : 1); return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
        g.fillGradient(0, 0, width, height, INK, 0xff102e47);
        Astral.panel(g, x-6, 4, w+12, height-8);
        heading(g, title.getString(), x+6, 20, w-80, GOLD, 1.4f);
        if (games == null || visible.isEmpty()) center(g, tr(games == null ? "loading" : "empty").getString(),
                x, height/2 + 10, w, MUTED);
        center(g, summary, x, 63, w, WHITE);
        center(g, best, x, 76, w, GOLD);
        center(g, confirm ? tr("clear_scope").getString() : message, x, height-37, w, confirm ? RED : JADE);
        center(g, (page+1) + "/" + Math.max(1, (visible.size()+rows-1)/rows), x+26, height-19, 44, MUTED);
        super.extractRenderState(g,mx,my,tick);
    }
}
