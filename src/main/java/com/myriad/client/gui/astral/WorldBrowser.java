package com.myriad.client.gui.astral;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList.WorldListEntry;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import net.minecraft.world.level.storage.LevelStorageException;
import net.minecraft.world.level.storage.LevelSummary;

import static com.myriad.client.gui.astral.Astral.*;

/** Paginated, searchable single-player library. A native list owns entry actions and all world validation. */
public final class WorldBrowser extends Screen {
    private final Screen parent;
    private final WorldLibrary library = WorldLibrary.get();
    private final WorldCovers covers = new WorldCovers();
    private WorldSelectionList host;
    private CompletableFuture<List<LevelSummary>> pending;
    private List<LevelSummary> levels = List.of();
    private LevelSummary selected;
    private EditBox search;
    private AstralButton play, manage;
    private String query = "", selectedId;
    private boolean dirty, favorites, manageMode, failed;
    private int page, pages, gap, unit, left, widthUsed, bar, floor, centerY;
    private Component message;
    private CompletableFuture<Long> size;

    public WorldBrowser(Screen parent) {
        super(Component.translatable("selectWorld.title"));
        this.parent = parent;
    }

    static Component tr(String key, Object... args) { return text("world." + key, args); }

    /** Also used when the vanilla edit and delete flows request a fresh list. */
    public CompletableFuture<List<LevelSummary>> scan() {
        if (pending != null) return pending;
        var storage = minecraft.getLevelSource();
        failed = false;
        levels = List.of();
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                return storage.findLevelCandidates();
            } catch (LevelStorageException error) {
                throw new CompletionException(error);
            }
        }, Util.ioPool()).thenCompose(storage::loadLevelSummaries);
        return pending;
    }

    @Override public void tick() {
        covers.tick(minecraft);
        if (pending != null && pending.isDone()) {
            try {
                levels = pending.join();
            } catch (CompletionException error) {
                LogUtils.getLogger().warn("Unable to load world summaries", error.getCause());
                failed = true;
            }
            dirty = true;
            pending = null;
        }
        if (dirty) {
            dirty = false;
            boolean typing = search != null && search.isFocused();
            rebuildWidgets();
            if (typing && !manageMode) setFocused(search);
        }
    }

    @Override public void removed() {
        covers.close();
        host = null;
        pending = null;
        selected = null;
        manageMode = false;
        message = null;
    }

    @Override public void onClose() {
        if (manageMode) {
            manageMode = false;
            message = null;
            rebuildWidgets();
        } else minecraft.gui.setScreen(parent);
    }

    private AstralButton action(int x, int y, int w, Component label, boolean primary, Runnable press) {
        return addRenderableWidget(new AstralButton(x, y, w, unit, label, primary, press));
    }

    private void toggle(String key) {
        if (!library.toggle(key)) message = tr("save_error");
        rebuildWidgets();
    }

    private void pageBy(int change) {
        int next = Math.clamp(page + change, 0, pages - 1);
        if (page != next) {
            page = next;
            rebuildWidgets();
        }
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (manageMode || dy == 0 || y < bar || y >= floor) return super.mouseScrolled(x, y, dx, dy);
        pageBy(dy > 0 ? -1 : 1);
        return true;
    }

    @Override protected void init() {
        if (host == null) {
            host = new WorldSelectionList.Builder(minecraft, this).width(width).height(height).build();
        }
        unit = Math.clamp(height / 15, 16, 44);
        gap = Math.clamp(height / 64, 4, 16);
        left = Math.max(gap * 2, (width - 2 * height) / 2);
        widthUsed = width - 2 * left;
        bar = gap * 4 + unit * 2;
        floor = height - gap * 2 - unit;
        centerY = height / 2;
        if (manageMode && selected != null) {
            management();
            return;
        }
        select(null);
        int head = Math.min(widthUsed / 4, unit * 4);
        action(width - left - 2 * head - gap, gap, head, tr("vanilla"), false,
                () -> minecraft.gui.setScreen(new SelectWorldScreen(this)));
        action(width - left - head, gap, head, CommonComponents.GUI_BACK, false, this::onClose);
        int y = unit + 3 * gap, choice = Math.min(widthUsed / 5, unit * 5);
        search = addRenderableWidget(new EditBox(font, left, y, widthUsed - 3 * (choice + gap), unit,
                search, Component.translatable("selectWorld.search")));
        search.setHint(Component.translatable("gui.selectWorld.search"));
        search.setMaxLength(128);
        search.setResponder(value -> { query = value; page = 0; dirty = true; });
        boolean compact = library.has("compact"), names = library.has("names");
        int x = width - left - choice;
        action(x, y, choice, tr(compact ? "cards" : "compact"), false, () -> { page = 0; toggle("compact"); });
        action(x - choice - gap, y, choice, tr(names ? "by_name" : "by_date"), false,
                () -> { page = 0; toggle("names"); });
        action(x - 2 * (choice + gap), y, choice, tr("favorites"), favorites,
                () -> { favorites = !favorites; page = 0; rebuildWidgets(); });

        var filtered = library.filter(levels, query, favorites, names);
        var grid = WorldLibrary.Grid.of(widthUsed, floor - bar - gap, unit, gap, compact);
        int cols = grid.columns(), capacity = grid.rows() * cols;
        int cardW = grid.w(), cardH = grid.h();
        pages = Math.max(1, Math.ceilDiv(filtered.size(), capacity));
        page = Math.min(page, pages - 1);
        var visible = new HashSet<String>();
        for (int i = 0; i < capacity && page * capacity + i < filtered.size(); i++) {
            var level = filtered.get(page * capacity + i);
            visible.add(level.getLevelId());
            covers.prepare(level);
            addRenderableWidget(new Card(left + i % cols * (cardW + gap), bar + i / cols * (cardH + gap),
                    cardW, cardH, level, compact));
            if (level.getLevelId().equals(selectedId)) selected = level;
        }
        covers.retain(visible);
        if (selected == null && !visible.isEmpty()) selected = filtered.get(page * capacity);
        if (visible.isEmpty() && pending == null && (failed || !levels.isEmpty())) {
            action(width / 2 - head, (bar + floor) / 2 + gap, 2 * head, tr(failed ? "retry" : "reset"), true, () -> {
                if (failed) scan();
                favorites = false;
                search.setValue("");
                rebuildWidgets();
            });
        }

        int pager = 2 * unit + Math.max(40, 3 * unit);
        action(left, floor, unit, Component.literal("‹"), false, () -> pageBy(-1)).active = page > 0;
        action(left + pager - unit, floor, unit, Component.literal("›"), false, () -> pageBy(1)).active = page + 1 < pages;
        int bw = (widthUsed - pager - 3 * gap) / 3;
        int end = width - left;
        action(end - 3 * bw - 2 * gap, floor, bw, tr("new"), selected == null,
                () -> minecraft.gui.setScreen(new WorldPresets(this)));
        manage = action(end - 2 * bw - gap, floor, bw, tr("manage"), false, this::startManagement);
        play = action(end - bw, floor, bw, LevelSummary.PLAY_WORLD, true, this::open);
        select(selected);
    }

    private void select(LevelSummary world) {
        selected = world;
        if (world != null) selectedId = world.getLevelId();
        if (play == null) return;
        manage.active = world != null;
        play.active = world != null && world.primaryActionActive();
        if (world != null) {
            play.setMessage(world.primaryActionMessage());
            play.setTooltip(Tooltip.create(world.getInfo()));
        }
    }

    private void open() {
        if (selected != null && selected.primaryActionActive()) invoke(WorldListEntry::joinWorld);
    }

    private void invoke(Consumer<WorldListEntry> action) {
        // The entry retains its own summary across asynchronous vanilla screens.
        // Its short-lived favicon is not needed after the action has been dispatched.
        try (var entry = host.new WorldListEntry(host, selected)) {
            action.accept(entry);
        }
    }

    private void startManagement() {
        if (selected == null) return;
        Path root = minecraft.getLevelSource().getLevelPath(selectedId);
        size = CompletableFuture.supplyAsync(() -> WorldLibrary.size(root), Util.ioPool());
        manageMode = true;
        message = null;
        rebuildWidgets();
    }

    private void management() {
        int w = Math.min(widthUsed, 20 * unit), x = (width - w) / 2, col = (w - gap) / 2;
        int y = centerY - unit - gap;
        boolean pinned = library.has("pin", selectedId), favorite = library.has("favorite", selectedId);
        action(x, y, col, tr(pinned ? "unpin" : "pin"), pinned, () -> toggle("pin." + ReturnTargets.key(selectedId)));
        action(x + col + gap, y, col, tr(favorite ? "unstar" : "star"), favorite,
                () -> toggle("favorite." + ReturnTargets.key(selectedId)));
        y += unit + gap;
        action(x, y, col, tr("edit"), false, () -> invoke(WorldListEntry::editWorld)).active = selected.canEdit();
        action(x + col + gap, y, col, Component.translatable("selectWorld.recreate"), false,
                () -> invoke(WorldListEntry::recreateWorld)).active = selected.canRecreate();
        y += unit + gap;
        boolean auto = library.has("auto");
        action(x, y, col, tr(auto ? "auto_on" : "auto_off"), auto, () -> toggle("auto"))
                .setTooltip(Tooltip.create(tr("auto_tip")));
        action(x + col + gap, y, col, tr("remove_cover"), false, () -> {
            try {
                Files.deleteIfExists(WorldCovers.path(selectedId, true));
                Files.deleteIfExists(WorldCovers.path(selectedId, false));
                covers.close();
                message = tr("removed");
            } catch (java.io.IOException error) {
                message = tr("save_error");
            }
        });
        y += unit + gap;
        action(x, y, col, Component.translatable("selectWorld.delete"), false,
                () -> invoke(WorldListEntry::deleteWorld)).active = selected.canDelete();
        action(x + col + gap, y, col, CommonComponents.GUI_BACK, true, this::onClose);
    }

    @Override public void onFilesDrop(List<Path> files) {
        if (!manageMode || selected == null || files.size() != 1) return;
        Path dest = WorldCovers.path(selectedId, true);
        String id = selectedId;
        message = tr("loading");
        CompletableFuture.supplyAsync(() -> WorldCovers.importPng(files.getFirst(), dest), Util.ioPool())
                .thenAcceptAsync(ok -> {
                    if (ok) covers.close();
                    if (manageMode && id.equals(selectedId)) message = tr(ok ? "imported" : "import_error");
                    else dirty = true;
                }, screenExecutor);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float dt) {
        scene(g, "title", width, height);
        g.fill(0, 0, width, height, 0xc9081125);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        if (manageMode) {
            int half = Math.min(widthUsed, 20 * unit) / 2;
            panel(g, width / 2 - half - gap, centerY - 5 * unit - gap, 2 * half + 2 * gap, 10 * unit + 2 * gap);
            label(g, heading(Component.literal(selected.getLevelName())), width / 2, centerY - 4 * unit,
                    2 * half - gap, Math.max(1.1F, unit * .072F), GOLD);
            long bytes = size.getNow(-2L);
            String value = bytes == -2 ? "…" : bytes < 0 ? "—" : String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576D);
            label(g, body(Component.literal(selectedId + "  ·  " + value)), width / 2, centerY - 3 * unit,
                    2 * half - gap, Math.max(1F, unit * .044F), MUTED);
            label(g, body(message != null ? message : tr("drop")), width / 2, centerY - 2 * unit,
                    2 * half - gap, Math.max(1F, unit * .044F), JADE);
        } else {
            image(g, "mark", left, gap, unit, unit);
            int room = Math.min(widthUsed / 4, 4 * unit);
            label(g, heading(getTitle()), left + unit + gap + room / 2, gap + unit / 2,
                    room, Math.max(1f, unit * .066f), GOLD);
            int pager = 2 * unit + Math.max(40, 3 * unit);
            label(g, digits(Component.literal((page + 1) + " / " + pages)), left + pager / 2, floor + unit / 2,
                    pager - 2 * unit - 2, Math.max(1F, unit * .045F), WHITE);
            if (message != null) {
                label(g, body(message), width / 2, gap + unit / 2, widthUsed / 4, 1F, RED);
            }
            if (selected == null) {
                String key = pending != null ? "loading" : failed ? "error" : levels.isEmpty() ? "empty" : "no_results";
                label(g, body(tr(key)), width / 2, (bar + floor) / 2 - unit / 2,
                        widthUsed, Math.max(1F, unit * .06F), failed ? RED : WHITE);
            }
        }
        super.extractRenderState(g, mx, my, dt);
    }

    private final class Card extends Button {
        private final LevelSummary level;
        private final boolean compact;
        private final Component name, detail, timestamp;

        Card(int x, int y, int w, int h, LevelSummary level, boolean compact) {
            super(x, y, w, h, Component.literal(level.getLevelName()), b -> WorldBrowser.this.select(level), DEFAULT_NARRATION);
            this.level = level;
            this.compact = compact;
            String id = level.getLevelId();
            String prefix = (library.has("pin", id) ? "◆ " : "") + (library.has("favorite", id) ? "★ " : "");
            name = heading(Component.literal(prefix + level.getLevelName()));
            detail = body(level.getInfo());
            String date = level.getLastPlayed() < 0 ? "" : WorldSelectionList.DATE_FORMAT.format(
                    Instant.ofEpochMilli(level.getLastPlayed()).atZone(ZoneId.systemDefault()));
            timestamp = body(Component.literal(date));
            setTooltip(Tooltip.create(Component.literal(level.getLevelName() + "  ·  " + id + "\n")
                    .append(detail).append("\n").append(timestamp)));
        }

        @Override public void onPress(net.minecraft.client.input.InputWithModifiers input) {
            boolean repeat = selected == level && !(input instanceof MouseButtonEvent);
            super.onPress(input);
            if (repeat) open();
        }

        @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
            boolean repeat = selected == level && doubleClick;
            super.onPress(event);
            if (repeat) open();
        }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float dt) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            int pad = Math.max(3, gap);
            panel(g, x, y, w, h);
            int iw = compact ? Math.min(w / 4, (h - 2 * pad) * 16 / 9) : w - 2 * pad;
            float scale = Math.max(1F, Math.min(unit * .045F, compact ? h / 24F : h / 80F));
            int line = Math.round(11 * scale);
            int ih = compact ? h - 2 * pad : Math.max(10, h - 3 * pad - 3 * line);
            covers.draw(g, level.getLevelId(), x + pad, y + pad, iw, ih);
            int start = compact ? x + iw + 2 * pad : x + pad;
            int room = x + w - pad - start;
            int mid = start + room / 2, baseline = compact ? y + h / 2 : y + h - pad - 3 * line / 2;
            boolean hot = isHoveredOrFocused();
            if (compact) {
                label(g, name, start + room / 5, baseline, room * 2 / 5 - gap, 1.1F * scale, WHITE);
                label(g, detail, start + room * 3 / 5, baseline, room * 2 / 5 - gap, scale, MUTED);
                label(g, timestamp, start + room * 9 / 10, baseline, room / 5 - gap, scale, GOLD);
            } else {
                label(g, name, mid, baseline - line, room, 1.1F * scale, WHITE);
                label(g, detail, mid, baseline, room, scale, MUTED);
                label(g, timestamp, mid, baseline + line, room, scale, GOLD);
            }
            if (selected == level || hot) {
                g.outline(x, y, w, h, hot ? WHITE : JADE);
                if (selected == level) icon(g, "gem", x + pad, y + pad, Math.min(16, ih));
            }
        }
    }
}
