package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.state.MatchHistory;
import com.myriad.client.state.MatchHistory.Game;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.astral.Astral.*;

/** The archive never grants live actions. All disk operations run on the history worker. */
public final class MatchHistoryScreen extends ResultView {
    private static final List<Integer> LIMITS = List.of(100, 500, 1000);
    private final Screen parent;
    private final MatchHistory history;
    private final PageArt art = new PageArt();
    private final Map<String, AbstractWidget> controls = new LinkedHashMap<>();
    private MatchHistory.Library library;
    private List<Game> visible = List.of();
    private String mode, role, focus;
    private LocalDate start, end;
    private int page, rows, x, w, type, proposed;
    private boolean busy, stars, confirmClear, removing, discarding, error;
    private String message = "", summary = "", detail = "", build = "";
    private Game editing;
    private String draft = "";
    private int[] trend = new int[0];

    public MatchHistoryScreen(Screen parent, MatchHistory history) {
        super("history");
        this.parent = parent;
        this.history = history;
    }

    private static Component ux(String key, Object... args) { return tr("historyUi." + key, args); }
    private boolean browsing() { return editing == null && !confirmClear && proposed == 0; }
    private boolean filtered() {
        return mode != null || role != null || type != 0 || start != null || end != null || stars;
    }

    private <T extends AbstractWidget> T bind(String id, T widget) {
        controls.put(id, widget);
        return widget;
    }
    private void remember() {
        controls.forEach((id, widget) -> { if (widget == getFocused()) focus = id; });
    }
    @Override protected void rebuildWidgets() {
        remember();
        super.rebuildWidgets();
    }
    private void refresh(String target) {
        focus = target;
        if (minecraft.gui.screen() == this) super.rebuildWidgets();
    }
    @Override protected void setInitialFocus() {
        var target = controls.get(focus);
        if (target == null || !target.active) target = controls.get(firstMatch() ? "back" : !browsing() ? "cancel" : "mode");
        if (target != null && target.active && focus != null) setFocused(target);
        else if (target != null && target.active && minecraft.getLastInputType().isKeyboard()) setInitialFocus(target);
        else super.setInitialFocus();
    }
    @Override public void tick() {
        // A pointer activation may leave the old, already rebuilt widget focused until release.
        if (getFocused() != null && !children().contains(getFocused())) setInitialFocus();
    }

    private void read(String target) {
        busy = true;
        history.library().whenCompleteAsync((list, failure) -> {
            busy = false;
            library = list;
            if (failure != null) {
                feedback(ux("readError"), true);
                refresh("retry");
            } else refresh(target);
        }, minecraft);
    }

    private void feedback(Component text, boolean failed) {
        message = text.getString();
        error = failed;
    }

    private void submit(Supplier<CompletableFuture<Boolean>> write, String success, String target) {
        if (busy) return;
        busy = true;
        refresh(null);
        write.get().whenCompleteAsync((ok, failure) -> {
            busy = false;
            proposed = 0;
            confirmClear = removing = false;
            if (failure != null || !Boolean.TRUE.equals(ok)) {
                if (editing != null) {
                    feedback(ux("saveError"), true);
                    refresh("note");
                } else {
                    feedback(ux(failure == null ? "changed" : "writeError"), true);
                    read(target);
                }
                return;
            }
            editing = null;
            draft = "";
            feedback(ux(success), false);
            read(target);
        }, minecraft);
    }

    private boolean firstMatch() { return library != null && browsing() && library.games().isEmpty(); }

    @Override protected void init() {
        controls.clear();
        x = Math.max(10, (width - 620) / 2);
        w = width - x * 2;
        if (firstMatch()) {
            w = Math.min(w, 328);
            x = (width - w) / 2;
            int y = height / 2;
            bind("limit", addRenderableWidget(Dropdown.panelButton(x+8, y+16, w/2-12, 19, tr("cap", library.limit()),
                    LIMITS.size(), LIMITS.indexOf(library.limit()), i -> tr("cap", LIMITS.get(i)), i -> {
                        proposed = LIMITS.get(i);
                        message = "";
                        refresh("cancel");
                    }))).active = !busy;
            bind("back", action(x+w/2+4, y+16, w/2-12, 19, Component.translatable("gui.back"), Face.BACK, this::onClose));
            return;
        }
        rows = Math.max(1, (height - 159) / 22);
        bind("back", action(x+w-68, 8, 68, 18, Component.translatable("gui.back"), Face.BACK, this::onClose))
                .active = !busy || browsing();
        if (library == null) {
            if (!busy && !error) read("mode");
            if (!busy && error) bind("retry", action(x+w/2-55, height/2+10, 110, 19, ux("retry"), Face.PRIMARY, () -> {
                message = "";
                error = false;
                read("mode");
                refresh(null);
            }));
            return;
        }
        if (editing != null) { editor(); return; }
        if (!browsing()) { confirmation(); return; }
        filters();
        matches();
        footer();
    }

    private void editor() {
        var id = editing.report().round();
        if (removing || discarding) {
            bind("cancel", action(x+w/2+4, 108, w/2-12, 20, ux("continue"), Face.BACK, this::onClose)).active = !busy;
            bind("confirm", action(x+8, 108, w/2-12, 20, removing ? tr("remove_yes") : ux("discard"), Face.DANGER, () -> {
                if (removing) submit(() -> history.star(editing, false, ""), "removed", "star." + id);
                else leaveEditor();
            })).active = !busy;
            return;
        }
        var note = bind("note", addRenderableWidget(new EditBox(font, x+8, 75, w-16, 20, tr("note"))));
        note.setHint(tr("note"));
        note.setMaxLength(96);
        note.setValue(draft);
        note.setResponder(value -> {
            draft = value;
            message = "";
            error = false;
        });
        note.setEditable(!busy);
        note.active = !busy;
        bind("save", action(x+8, 108, w/2-12, 20, tr("keep"), Face.PRIMARY, this::saveNote)).active = !busy;
        bind("remove", action(x+w/2+4, 108, w/2-12, 20, tr("unstar"), Face.DANGER, () -> {
            removing = true;
            message = "";
            refresh("cancel");
        })).active = !busy && library.stars().contains(id);
    }

    private void edit(Game game) {
        if (busy) return;
        var id = game.report().round();
        if (!library.stars().contains(id) && library.stars().size() >= MatchHistory.STAR_LIMIT) {
            feedback(ux("full", MatchHistory.STAR_LIMIT), true);
            return;
        }
        editing = game;
        draft = library.notes().getOrDefault(id, "");
        message = "";
        refresh("note");
    }

    private void saveNote() {
        if (editing == null || busy || removing || discarding) return;
        if (draft.chars().anyMatch(c -> c < 32 || c == 167)) {
            feedback(ux("invalid"), true);
            return;
        }
        submit(() -> history.star(editing, true, draft), "saved", "star." + editing.report().round());
    }

    private void leaveEditor() {
        var id = editing.report().round();
        editing = null;
        draft = message = "";
        discarding = removing = false;
        refresh("star." + id);
    }

    private void confirmation() {
        boolean discards = confirmClear || proposed < library.ordinary().size();
        bind("cancel", action(x+8, 114, w/2-12, 20, Component.translatable("gui.cancel"), Face.BACK, this::onClose))
                .active = !busy;
        bind("confirm", action(x+w/2+4, 114, w/2-12, 20,
                confirmClear ? ux("confirmAll", library.ordinary().size()) : ux("apply", proposed),
                discards ? Face.DANGER : Face.PRIMARY, () -> {
                    if (confirmClear) submit(() -> history.clear(library), "cleared", "mode");
                    else submit(() -> history.retain(library, proposed), "capacity", "limit");
                })).active = !busy;
    }

    private <T> void choice(String id, int left, int top, int width, T current, List<T> values,
                            Function<T, String> name, Consumer<T> select) {
        int selected = current == null ? 0 : values.contains(current) ? 1 + values.indexOf(current) : -1;
        var title = tr(id, current == null ? tr("all") : name.apply(current));
        var field = Dropdown.panelButton(left, top, width, 18, title, values.size()+1, selected,
                i -> i == 0 ? tr("all") : Component.literal(name.apply(values.get(i-1))), i -> {
                    select.accept(i == 0 ? null : values.get(i-1));
                    filter(id);
                });
        bind(id, addRenderableWidget(field)).active = !busy && (current != null || !values.isEmpty());
    }

    private void filters() {
        bind("reset", action(x+w-173, 8, 100, 18, ux("reset"), Face.SECONDARY, this::resetFilters))
                .active = !busy && filtered();
        controls.get("reset").setTooltip(Tooltip.create(ux("resetHint")));
        int col = w/3;
        var games = library.games();
        var arenas = games.stream().map(g -> g.report().arena()).distinct().sorted().toList();
        var roles = games.stream().map(g -> g.self().character()).distinct().sorted(java.util.Comparator.comparing(ResultView::hero)).toList();
        var dates = games.stream().map(Game::date).distinct().sorted(java.util.Comparator.reverseOrder()).toList();
        choice("mode", x, 32, col-3, mode, arenas, ResultView::map, value -> mode = value);
        choice("hero", x+col, 32, col-3, role, roles, ResultView::hero, value -> role = value);
        bind("type", addRenderableWidget(Dropdown.panelButton(x+2*col, 32, w-2*col, 18, tr("type"+type),
                3, type, i -> tr("type"+i), i -> { type = i; filter("type"); }))).active = !busy && !games.isEmpty();
        choice("fromDay", x, 53, col-3, start, dates.stream().filter(d -> end == null || !d.isAfter(end)).toList(),
                LocalDate::toString, value -> start = value);
        choice("toDay", x+col, 53, col-3, end, dates.stream().filter(d -> start == null || !d.isBefore(start)).toList(),
                LocalDate::toString, value -> end = value);
        bind("stars", action(x+2*col, 53, w-2*col, 18, ux(stars ? "only" : "stars", library.stars().size()),
                Face.TOGGLE, stars, () -> { stars = !stars; filter("stars"); })).active = !busy && !games.isEmpty();
    }

    private void matches() {
        visible = library.games().stream().filter(g -> (!stars || library.stars().contains(g.report().round()))
                && (mode == null || g.report().arena().equals(mode)) && (role == null || role.equals(g.self().character()))
                && (type == 0 || g.sheet().hasAi() == (type == 2)) && (start == null || !g.date().isBefore(start))
                && (end == null || !g.date().isAfter(end))).toList();
        summarize();
        page = Math.clamp(page, 0, Math.max(0, (visible.size()-1)/rows));
        if (visible.isEmpty() && filtered()) {
            bind("emptyReset", action(x+w/2-61, 111, 122, 20, ux("reset"), Face.PRIMARY, this::resetFilters))
                    .active = !busy;
        }
        for (int i = 0; i < rows && page*rows+i < visible.size(); i++) {
            var game = visible.get(page*rows+i);
            var key = game.report().round();
            int y = 117 + 22*i;
            var line = Component.literal(game.date()+"  "+map(game.report().arena())+(game.sheet().hasAi() ? " AI" : "")+"  ")
                    .append(tr("interrupted".equals(game.sheet().aiSummary())?"interrupted":game.sheet().winner().isEmpty() ? "draw" : game.victory() ? "win" : "loss"))
                    .append("  "+hero(game.self().character())+"  "+kda(game.self())+"  "+clock(game.sheet().durationSeconds()));
            var row = bind("row."+key, textButton(x, y, w-33, 20, line, Face.ROW, false, () -> {
                focus = "row."+key;
                minecraft.gui.setScreen(new MatchResultsScreen(game.sheet(),game.report(),game.recap(),this,false)
                        .withLives(game.lives()).build(game.loadout()));
            }));
            row.setTooltip(Tooltip.create(line.copy().append("\n"+library.notes().getOrDefault(key,""))));
            row.active = !busy;
            boolean starred = library.stars().contains(key);
            var star = bind("star."+key, action(x+w-30, y, 30, 20, Component.literal(starred ? "★" : "☆"),
                    Face.ICON, starred, () -> edit(game)));
            star.active = !busy;
            star.setTooltip(Tooltip.create(ux(starred ? "edit" : "add")));
        }
    }

    private void footer() {
        int y = height-27;
        var prev = bind("previous", action(x, y, 21, 19, Component.literal("‹"), Face.COMPACT, () -> turn(-1)));
        prev.active = !busy && page > 0;
        prev.setTooltip(Tooltip.create(ux("previous")));
        var next = bind("next", action(x+61, y, 21, 19, Component.literal("›"), Face.COMPACT, () -> turn(1)));
        next.active = !busy && (page+1)*rows < visible.size();
        next.setTooltip(Tooltip.create(ux("next")));
        int bw = (w-85)/3;
        bind("limit", addRenderableWidget(Dropdown.panelButton(x+85, y, bw-2, 19, tr("cap", library.limit()),
                LIMITS.size(), LIMITS.indexOf(library.limit()), i -> tr("cap", LIMITS.get(i)), i -> {
                    proposed = LIMITS.get(i);
                    message = "";
                    refresh("cancel");
                }))).active = !busy;
        var export = bind("export", action(x+85+bw, y, bw-2, 19, ux("export", visible.size()),
                Face.SECONDARY, this::export));
        export.active = !busy && !visible.isEmpty();
        export.setTooltip(Tooltip.create(ux("exportHint", visible.size())));
        var clear = bind("clear", action(x+85+2*bw, y, bw, 19, ux("clear"), Face.DANGER, () -> {
            confirmClear = true;
            message = "";
            refresh("cancel");
        }));
        clear.active = !busy && !library.ordinary().isEmpty();
        clear.setTooltip(Tooltip.create(ux("clearHint", library.ordinary().size())));
    }

    private void export() {
        if (busy || visible.isEmpty()) return;
        busy = true;
        refresh(null);
        history.export(visible).whenCompleteAsync((path, failure) -> {
            busy = false;
            feedback(failure == null ? tr("exported", path.getFileName().toString()) : ux("writeError"), failure != null);
            refresh("export");
        }, minecraft);
    }

    private String average(java.util.function.ToIntFunction<Game> value){
        var avg=visible.stream().mapToInt(value).filter(n->n>=0).average();
        return avg.isPresent()?String.format(Locale.ROOT,"%.1f",avg.getAsDouble()):"—";
    }
    private String common(Function<Game,String> key){
        return visible.stream().map(key).filter(s->!s.isBlank()).collect(Collectors.groupingBy(s->s,Collectors.counting()))
                .entrySet().stream().max(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey).orElse("");
    }
    private void summarize(){
        if(visible.isEmpty()){summary=detail=build="";trend=new int[0];return;}
        long n=visible.stream().filter(g->!g.sheet().winner().isBlank()).count();
        var rate=n==0?"—":String.format(Locale.ROOT,"%.1f%%",100d*visible.stream().filter(Game::victory).count()/n);
        var kda=average(g->g.self().kills())+" / "+average(g->g.self().deaths())+" / "+average(g->g.self().assists());
        summary=tr("sample",visible.size(),rate,n,kda).getString();
        long best=visible.stream().filter(g->g.report().seats().get(g.report().self()).honors().stream()
                .anyMatch(s->s.equals("mvp")||s.equals("svp"))).count();
        detail=tr("means",average(g->g.self().heroDamage()),average(g->g.self().damageTaken()),
                average(g->g.report().seats().get(g.report().self()).healing()),best).getString();
        String pattern=role==null?"":common(Game::loadout);
        build=tr("pattern",hero(common(g->g.self().character())),visible.getFirst().date(),
                role==null?tr("filterFirst"):pattern.isEmpty()?tr("missing"):pattern).getString();
        trend=visible.stream().limit(12).mapToInt(g->g.self().heroDamage()).toArray();
    }
    private void filter(String id) {
        page = 0;
        message = "";
        refresh(id);
    }
    private void resetFilters() {
        mode = role = null;
        type = 0;
        start = end = null;
        stars = false;
        filter("mode");
    }
    private void turn(int by) {
        if (page+by < 0 || (page+by)*rows >= visible.size()) return;
        page += by;
        message = "";
        refresh("row." + visible.get(page*rows).report().round());
    }

    @Override public void onClose() {
        if (busy && !browsing()) return;
        if (removing || discarding) {
            removing = discarding = false;
            refresh("note");
        } else if (editing != null) {
            if (draft.equals(library.notes().getOrDefault(editing.report().round(), ""))) leaveEditor();
            else {
                discarding = true;
                message = "";
                refresh("cancel");
            }
        } else if (proposed > 0 || confirmClear) {
            String target = confirmClear ? "clear" : "limit";
            proposed = 0;
            confirmClear = false;
            refresh(target);
        } else minecraft.gui.setScreen(parent);
    }
    @Override public void removed() { art.close(); super.removed(); }

    @Override public boolean keyPressed(KeyEvent key) {
        if (!busy && !Dropdown.active(this)) {
            if (editing != null && controls.get("note") == getFocused() && !removing && !discarding
                    && (key.key() == InputConstants.KEY_RETURN || key.key() == InputConstants.KEY_NUMPADENTER)) {
                saveNote();
                return true;
            }
            if (browsing() && library != null) {
                if (key.key() == InputConstants.KEY_R && (key.hasControlDown() || key.hasControlDownWithQuirk())) {
                    resetFilters();
                    return true;
                }
                if (key.key() == InputConstants.KEY_PAGEUP || key.key() == InputConstants.KEY_PAGEDOWN) {
                    turn(key.key() == InputConstants.KEY_PAGEUP ? -1 : 1);
                    return true;
                }
            }
        }
        return super.keyPressed(key);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (firstMatch() || dy == 0 || busy || library == null || !browsing() || Dropdown.active(this)) return false;
        turn(dy > 0 ? -1 : 1);
        return true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        art.draw(g, width, height, PageArt.Theme.REPORT);
        if (firstMatch()) {
            int y = height / 2;
            PolishDraw.panel(g, x - 4, y - 47, w + 8, 94);
            heading(g, title.getString(), x + 8, y - 32, w - 16, GOLD, 1.25f);
            center(g, ux("noGames").getString(), x + 6, y - 10, w - 12, MUTED);
            if (!message.isEmpty()) center(g, message, x + 4, y + 3, w - 8, error ? PolishDraw.DANGER : JADE);
            super.extractRenderState(g, mx, my, dt);
            return;
        }
        PolishDraw.panel(g, x-6, 4, w+12, height-8);
        heading(g, title.getString(), x+6, 17, library != null && browsing() ? w-183 : w-84, GOLD, 1.35f);
        if (library == null) {
            center(g, busy ? tr("loading").getString() : message, x+8, height/2-9, w-16, busy ? MUTED : PolishDraw.DANGER);
        } else {
            if (busy || !message.isEmpty()) center(g, busy ? ux("working").getString() : message, x, height-36, w,
                    !busy && error ? PolishDraw.DANGER : JADE);
            if (editing != null) {
                label(g, editing.date()+" · "+hero(editing.self().character())+" · "+kda(editing.self()), x+9, 42, w-18, GOLD);
                if (removing || discarding) {
                    var prompt = discarding ? ux("discardHint") : library.ordinary().contains(editing.report().round())
                            ? ux("removeCopy") : ux("removeLast");
                    PolishDraw.wrapped(g, prompt, x+9, 60, w-18, 43, PolishDraw.DANGER);
                } else {
                    label(g, tr("noteHint").getString(), x+9, 60, w-78, MUTED);
                    center(g, draft.length()+"/96", x+w-68, 60, 60, draft.length()==96 ? GOLD : JADE);
                }
            } else if (confirmClear || proposed > 0) {
                int size = library.ordinary().size();
                var prompt = confirmClear ? ux("scope", size, library.stars().size())
                        : tr("evict", size, proposed, Math.max(0,size-proposed));
                PolishDraw.wrapped(g, prompt, x+12, 46, w-24, 60, GOLD);
            } else if (visible.isEmpty()) {
                center(g, filtered() ? ux("noMatches").getString() : ux("noGames").getString(), x+6, 94, w-12, MUTED);
            } else {
                int sw = w > 425 ? w-100 : w;
                label(g, summary, x, 81, sw, GOLD);
                label(g, detail, x, 95, sw, JADE);
                label(g, build, x, 108, w, WHITE);
                if (sw < w && trend.length > 0) {
                    int max = Math.max(1, java.util.Arrays.stream(trend).max().orElse(1));
                    for (int i = 0; i < trend.length; i++) {
                        int px = x+w-6-i*7;
                        g.fill(px, 100-22*trend[i]/max, px+4, 100, i == 0 ? GOLD : JADE);
                    }
                    if (mx > x+sw && my >= 76 && my < 103) g.setTooltipForNextFrame(font.split(tr("trend"),144),mx,my);
                }
            }
            if (browsing()) center(g, (page+1)+"/"+Math.max(1,Math.ceilDiv(visible.size(),rows)),x+22,height-17,38,MUTED);
        }
        super.extractRenderState(g, mx, my, dt);
    }
}
