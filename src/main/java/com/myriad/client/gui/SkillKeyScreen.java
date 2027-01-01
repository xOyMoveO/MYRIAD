package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Cue;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.client.input.BindingProfiles;
import com.myriad.client.input.SkillKeyDraft;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;
import static com.myriad.client.input.SkillKeyGuide.label;

/** Automatic offers keep the empty-slot wizard. Only explicit settings visits expose replacement and presets. */
public final class SkillKeyScreen extends PanelScreen {
    private enum View { KEYBOARD, LIST, PRESETS, ADVANCED, REVIEW }
    private static final int[][] ROWS = {
            {InputConstants.KEY_1, InputConstants.KEY_2, InputConstants.KEY_3, InputConstants.KEY_4,
                    InputConstants.KEY_5, InputConstants.KEY_6, InputConstants.KEY_7, InputConstants.KEY_8,
                    InputConstants.KEY_9, InputConstants.KEY_0, InputConstants.KEY_MINUS, InputConstants.KEY_EQUALS},
            {InputConstants.KEY_Q, InputConstants.KEY_W, InputConstants.KEY_E, InputConstants.KEY_R,
                    InputConstants.KEY_T, InputConstants.KEY_Y, InputConstants.KEY_U, InputConstants.KEY_I,
                    InputConstants.KEY_O, InputConstants.KEY_P, InputConstants.KEY_LBRACKET, InputConstants.KEY_RBRACKET},
            {InputConstants.KEY_A, InputConstants.KEY_S, InputConstants.KEY_D, InputConstants.KEY_F,
                    InputConstants.KEY_G, InputConstants.KEY_H, InputConstants.KEY_J, InputConstants.KEY_K,
                    InputConstants.KEY_L, InputConstants.KEY_SEMICOLON, InputConstants.KEY_APOSTROPHE},
            {InputConstants.KEY_Z, InputConstants.KEY_X, InputConstants.KEY_C, InputConstants.KEY_V,
                    InputConstants.KEY_B, InputConstants.KEY_N, InputConstants.KEY_M,
                    InputConstants.KEY_COMMA, InputConstants.KEY_PERIOD, InputConstants.KEY_SLASH}
    };
    private static final Option[] ADVANCED = {Option.MAP_TOGGLE, Option.TEAM_SIGNALS, Option.BRANCH_PROMPT,
            Option.HUB_AUTO_CLOSE, Option.KEY_GUIDE};
    private final Screen parent;
    private final boolean settings;
    private final long entryToken;
    private Runnable next;
    private BindingProfiles profiles;
    private SkillKeyDraft draft;
    private View view;
    private int slot, first, capacity, source = 1, target = 1, armed;
    private int left, top, span, bottom, body, step;
    private Key inspected;
    private String code = "";
    private Component feedback;
    private boolean error, listening;
    private long entered = MenuMotion.nowMs();
    private List<Integer> rows;
    private final java.util.List<Cap> caps = new java.util.ArrayList<>();

    public SkillKeyScreen(Screen parent, Runnable next) {
        super(label("title"), null);
        this.parent = parent;
        this.next = next;
        settings = next == null && (parent instanceof ClientOptionsScreen || parent instanceof com.myriad.client.intro.TrialScreen);
        view = settings ? View.KEYBOARD : View.LIST;
        var lobby = LobbyClient.snapshot();
        entryToken = lobby == null ? 0 : lobby.queueToken();
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("myriad.bindings." + key, args);
    }
    private static Component keyName(Key key) {
        return key.equals(InputConstants.UNKNOWN) ? label("empty") : key.getDisplayName();
    }
    private PolishButton button(String id, Component title, int x, int y, int w, int h, Kind kind, Runnable action) {
        return place(id, ui.button(x, y, w, h, title, kind, action));
    }

    @Override public boolean isPauseScreen() { return parent instanceof com.myriad.client.intro.TrialScreen; }

    @Override protected void buildPanel() {
        if (draft == null) {
            draft = settings ? SkillKeyDraft.editor(minecraft.options) : new SkillKeyDraft(minecraft.options);
            inspected = draft.proposed(slot);
        }
        if (profiles == null) profiles = new BindingProfiles(minecraft.gameDirectory.toPath().resolve("config"));
        span = Math.min(664, width - 28);
        left = (width - span) / 2;
        top = Math.max(9, (height - 412) / 2);
        bottom = height - top;
        body = top + (settings ? 43 : 26);
        int end = bottom - 43;
        step = Math.clamp((end - body) / 7, 15, 32);
        caps.clear();
        if (settings) {
            for (var tab : View.values()) {
                int i = tab.ordinal(), w = (span + 3) / View.values().length;
                button(tab.name(), t(tab.name().toLowerCase(Locale.ROOT)), left + w * i, top + 18, w - 3, 19,
                        Kind.TAB, () -> page(tab)).selected(tab == view);
            }
        }
        switch (view) {
            case KEYBOARD -> keyboard();
            case LIST, REVIEW -> list(end);
            case PRESETS -> presets();
            case ADVANCED -> advanced();
        }
        int w = (span + 4) / 3, y = bottom - 21;
        button("back", next == null ? Component.translatable("gui.cancel") : label("later"),
                left, y, w - 4, 19, Kind.SECONDARY, this::finish);
        if (settings) {
            button("revert", t("revert"), left + w, y, w - 4, 19, Kind.SECONDARY,
                    () -> { draft.revert(); page(View.KEYBOARD); }).active = draft.changed();
        } else {
            button("manual", Component.translatable("controls.keybinds.title"), left + w, y, w - 4, 19,
                    Kind.SECONDARY, this::vanilla);
        }
        boolean review = settings && view != View.REVIEW;
        var apply = button("apply", review ? t("review") : label(next == null ? "apply" : "continue"),
                left + 2 * w, y, span - 2 * w, 19, Kind.PRIMARY, () -> {
                    if (review) { page(View.REVIEW); return; }
                    if (!activeSession()) return;
                    boolean ok = settings ? draft.applyEditor(profiles) : draft.apply(ClientPreferences.get(), SkillKeyGuide.profile());
                    if (ok) { sound(Cue.SUCCESS); finish(); }
                    else report(label("failed"), true);
                });
        apply.active = !listening && draft.changed() && (review || draft.valid() && (settings || SkillKeyGuide.enabled()));
        if (!review && !draft.valid()) apply.setTooltip(Tooltip.create(label("failed")));
    }

    private void page(View tab) {
        view = tab;
        first = tab == View.LIST ? slot : 0;
        entered = MenuMotion.nowMs();
        feedback = null;
        armed = 0;
        if (tab == View.KEYBOARD) inspected = draft.proposed(slot);
        rebuildWidgets();
    }

    private void report(Component value, boolean failure) {
        feedback = value;
        error = failure;
        if (failure) sound(Cue.FAILURE);
    }

    private record Cap(PolishButton button, int color, String marker) {}

    private void keyboard() {
        int gap = Math.max(2, step / 8), h = step - gap, w = (span + gap) / 12;
        place("action", ui.dropdown(left, body, span / 2 - 2, h, IntStream.range(0, draft.size())
                .mapToObj(i -> Component.translatable("myriad.ui.editing",draft.name(i)).append("  ·  ").append(keyName(draft.proposed(i)))).toList(), slot,
                i -> { slot = i; inspected = draft.proposed(i); feedback = null; rebuildWidgets(); }));
        primary("action");
        int quarter = span / 4;
        button("assign", t("assign"), left + span / 2 + 2, body, quarter - 3, h, Kind.SECONDARY,
                () -> choose(inspected)).active = inspected != null && !inspected.equals(InputConstants.UNKNOWN);
        button("listen", listening ? Component.translatable("myriad.ui.reading") : t("listen"), left + span - quarter, body,
                quarter, h, Kind.SECONDARY, () -> capture(slot));
        for (int r = 0; r < ROWS.length; r++) {
            int[] row = ROWS[r];
            int x = left + (span - w * row.length + gap) / 2;
            for (int i = 0; i < row.length; i++) {
                Key key = InputConstants.Type.KEYBOARD.getOrCreate(row[i]);
                cap(key, key.getDisplayName().getString(), x + w * i, body + step * (r + 1), w - gap, h);
            }
        }
        int y = body + step * 5;
        int mouseWidth = span / 10;
        for (int i = 0; i < 5; i++) {
            int code = InputConstants.MOUSE_BUTTON_LEFT + i;
            cap(InputConstants.Type.MOUSE.getOrCreate(code), "M" + code, left + i * mouseWidth, y, mouseWidth - gap, h);
        }
        var free = draft.recommend(slot);
        button("suggest", t("suggest", free == null ? "—" : keyName(free)), left + span / 2, y, span / 4 - gap, h,
                Kind.SECONDARY, () -> choose(free)).active = free != null;
        button("clear", label("empty"), left + span * 3 / 4, y, span / 4, h, Kind.SECONDARY, () -> choose(InputConstants.UNKNOWN));
    }

    private void cap(Key key, String glyph, int x, int y, int w, int h) {
        var owners = draft.owners(key);
        int index = draft.ownerSlot(key);
        int status = owners.size() > 1 ? 4 : owners.isEmpty() ? 0 : index < 0 ? 3 : index < 5 ? 1 : 2;
        boolean selected = key.equals(inspected);
        var button = button(key.getName(), Component.literal(glyph), x, y, w, h, Kind.SECONDARY, () -> {
            inspected = key;
            feedback = null;
            rebuildWidgets();
        }).material(com.myriad.client.gui.polish.ButtonSkin.Face.COMPACT).selected(selected);
        var hint = owners.isEmpty() ? keyName(key).copy().append("  ·  ").append(t("legend0"))
                : Component.translatable("myriad.ui.bound",keyName(key)).withColor(GOLD);
        for (var owner : owners) hint.append("\n").append(owner.copy().withColor(owners.size() > 1 ? DANGER : JADE));
        button.setTooltip(Tooltip.create(hint));
        if (status != 0) caps.add(new Cap(button, switch (status) {
            case 1 -> JADE;
            case 2 -> GOLD;
            case 3 -> MUTED;
            default -> DANGER;
        }, switch (status) { case 1 -> "S"; case 2 -> "F"; case 3 -> "·"; default -> "!"; }));
    }

    private void list(int end) {
        boolean review = view == View.REVIEW;
        rows = IntStream.range(0, draft.size()).filter(i -> !review || draft.changed(i)).boxed().toList();
        int bottom = end - 22;
        capacity = Math.max(1, (bottom - body - 12) / step);
        first = Math.clamp(first, 0, Math.max(0, rows.size() - capacity));
        int a = span * 32 / 100, b = span * 20 / 100;
        for (int r = first; r < Math.min(first + capacity, rows.size()); r++) {
            int i = rows.get(r), y = body + 13 + step * (r - first);
            var conflict = draft.conflict(i);
            var select = button("select" + i, draft.name(i), left, y, a - 2, step - 2, Kind.ROW, () -> {
                slot = i;
                if (settings) page(View.KEYBOARD);
            }).selected(i == slot);
            select.active = settings;
            if (i == slot) primary("select" + i);
            var bind = button("bind" + i, listening && slot == i ? Component.translatable("myriad.ui.reading") : keyName(draft.proposed(i)),
                    left + a + b, y, b - 3, step - 2, Kind.SECONDARY, () -> capture(i));
            bind.active = draft.editable(i) && (settings || SkillKeyGuide.enabled());
            bind.setTooltip(Tooltip.create(conflict == null ? label("edit_hint") : label("conflict", conflict)));
        }
        if (!settings) guideButtons(bottom, span);
        else {
            int third = span / 3;
            button("prev", Component.literal("‹"), left, bottom, 25, 17, Kind.SECONDARY,
                    () -> scroll(-capacity)).active = first > 0;
            button("next", Component.literal("›"), left + 28, bottom, 25, 17, Kind.SECONDARY,
                    () -> scroll(capacity)).active = first + capacity < rows.size();
            if (review) {
                button("previous", t("previous"), left + span - third, bottom, third, 17, Kind.SECONDARY,
                        () -> load(0)).active = profiles.exists(0);
            } else {
                button("manual", Component.translatable("controls.keybinds.title"), left + span - third, bottom,
                        third, 17, Kind.SECONDARY, this::vanilla).active = !draft.changed();
            }
        }
    }

    private void vanilla() {
        draft = null;
        feedback = null;
        minecraft.gui.setScreen(new KeyBindsScreen(this, minecraft.options));
    }

    private void guideButtons(int y, int width) {
        var undo = button("undo", label("undo"), left, y, width / 2 - 2, 18, Kind.SECONDARY, () -> {
            if (draft.undo(ClientPreferences.get(), SkillKeyGuide.profile())) reload("undone");
            else report(label("failed"), true);
        });
        undo.active = !SkillKeyGuide.state().assigned().isEmpty() && (!settings || !draft.changed());
        undo.setTooltip(Tooltip.create(label("undo_hint")));
        button("retry", label("retry"), left + width / 2 + 2, y, width / 2 - 2, 18, Kind.SECONDARY, () -> {
            if (SkillKeyGuide.retry()) reload("retried");
            else report(label("failed"), true);
        }).active = SkillKeyGuide.enabled() && SkillKeyGuide.state().completed() && (!settings || !draft.changed());
    }

    private void reload(String status) {
        draft = null;
        report(label(status), false);
        rebuildWidgets();
    }

    private void scroll(int amount) {
        first += amount;
        rebuildWidgets();
    }

    private void presets() {
        int w = (span + 3) / 3;
        for (var preset : SkillKeyDraft.Preset.values()) {
            String key = preset.name().toLowerCase(Locale.ROOT);
            button(key, t(key), left + w * preset.ordinal(), body, w - 3, step - 2, Kind.TAB, () -> {
                draft.preset(preset);
                page(View.REVIEW);
            }).setTooltip(Tooltip.create(t("preset_hint")));
        }
        var choices = IntStream.rangeClosed(1, BindingProfiles.LIMIT)
                .mapToObj(i -> t("slot", i, profiles.exists(i) ? "◆" : "◇")).toList();
        place("source", ui.dropdown(left, body + step * 2, w - 3, step - 2, choices, source - 1,
                i -> { source = i + 1; armed = 0; feedback = null; rebuildWidgets(); }));
        button("load", t("load"), left + w, body + step * 2, w - 3, step - 2, Kind.SECONDARY,
                () -> load(source)).active = profiles.exists(source);
        button("save", t("save"), left + 2 * w, body + step * 2, w - 3, step - 2, Kind.SECONDARY,
                () -> save(false));
        place("target", ui.dropdown(left, body + step * 3, w - 3, step - 2, choices, target - 1,
                i -> { target = i + 1; armed = 0; feedback = null; rebuildWidgets(); }));
        button("copy", t("copy", source, target), left + w, body + step * 3, w * 2 - 3, step - 2, Kind.SECONDARY,
                () -> save(true)).active = source != target && profiles.exists(source);
        var field = place("code", new EditBox(font, left, body + step * 5, span, step - 2, t("code")));
        field.setHint(t("code"));
        field.setMaxLength(8193);
        field.setValue(code);
        field.setResponder(value -> { code = value; armed = 0; feedback = null; });
        button("export", t("export"), left, body + step * 6, span / 2 - 2, step - 2, Kind.SECONDARY, () -> {
            try {
                field.setValue(BindingProfiles.encode(draft.snapshot()));
                setFocused(field);
                field.setHighlightPos(0);
                report(t("copiable"), false);
            } catch (IllegalArgumentException ex) { report(t("bad"), true); }
        });
        button("import", t("import"), left + span / 2 + 2, body + step * 6, span / 2 - 2, step - 2, Kind.SECONDARY, () -> {
            try {
                draft.preview(BindingProfiles.decode(code, draft.actions()));
                page(View.REVIEW);
            } catch (IOException ex) { report(t("bad"), true); }
        });
    }

    private void save(boolean copy) {
        int destination = copy ? target : source;
        int operation = copy ? -destination : destination;
        if (profiles.exists(destination) && armed != operation) {
            armed = operation;
            report(t("overwrite", destination), true);
            return;
        }
        armed = 0;
        try {
            profiles.save(destination, copy ? profiles.load(source, draft.actions()) : draft.snapshot());
            report(t("saved", destination), false);
            rebuildWidgets();
        } catch (IOException | IllegalArgumentException ex) { report(t("bad"), true); }
    }

    private void load(int index) {
        try {
            draft.preview(profiles.load(index, draft.actions()));
            page(View.REVIEW);
        } catch (IOException ex) { report(t("bad"), true); }
    }

    private void advanced() {
        boolean pending = draft.changed();
        if (pending) report(t("finish_keys"), false);
        for (int i = 0; i < ADVANCED.length; i++) {
            Option option = ADVANCED[i];
            var jump = button(option.name(), t(option.name().toLowerCase(Locale.ROOT),
                    Component.translatable(option.on() ? "options.on" : "options.off")), left, body + step * i, span / 2 - 3,
                    step - 2, Kind.ROW, () -> {
                        if (parent instanceof ClientOptionsScreen options) options.openOption(option);
                        else new ClientOptionsScreen(this).openOption(option);
                    });
            jump.active = !pending;
            jump.setTooltip(Tooltip.create(t(pending ? "finish_keys" : "jump")));
        }
        guideButtons(body + step * 6, span);
    }

    private void capture(int index) {
        slot = index;
        listening = true;
        feedback = null;
        rebuildWidgets();
    }

    private void choose(Key key) {
        listening = false;
        feedback = null;
        if (key != null) {
            if (BindingProfiles.supported(key)) {
                if (!draft.editable(slot)) return;
                int other = draft.ownerSlot(key);
                var owners = draft.owners(key);
                if (!key.equals(draft.proposed(slot)) && !owners.isEmpty()) {
                    if (owners.size() == 1 && other >= 0 && draft.editable(other) && draft.editable(slot)) {
                        int target = slot;
                        var previous = draft.proposed(target);
                        var action = Component.translatable("myriad.ui.exchange");
                        var detail = Component.translatable("myriad.ui.key_swap", draft.name(target), keyName(key),
                                draft.name(other), keyName(previous));
                        minecraft.gui.setScreen(new com.myriad.client.gui.polish.ActionReview(this, action, detail, action, () -> {
                            if (!activeSession() || !draft.proposed(other).equals(key) || !draft.proposed(target).equals(previous)) return;
                            draft.choose(other, previous);
                            draft.choose(target, key);
                            inspected = key;
                            rebuildWidgets();
                        }));
                        return;
                    }
                    var list = Component.empty();
                    for (var owner : owners) list.append(owner).append(" ");
                    report(Component.translatable("myriad.ui.conflict", keyName(key), list), true);
                } else {
                    draft.choose(slot, key);
                    inspected = key;
                }
            } else report(t("bad"), true);
        }
        rebuildWidgets();
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (!listening) return super.mouseClicked(event, twice);
        choose(InputConstants.Type.MOUSE.getOrCreate(event.button()));
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (!listening && (view == View.LIST || view == View.REVIEW) && dy != 0) {
            scroll(dy > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (!listening) return super.keyPressed(event);
        switch (event.key()) {
            case InputConstants.KEY_ESCAPE -> choose(null);
            case InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> choose(InputConstants.UNKNOWN);
            default -> choose(InputConstants.getKey(event));
        }
        return true;
    }
    private boolean activeSession() {
        if (minecraft.gui.screen() != this) return false;
        if (SkillKeyGuide.locked()) {
            next = null;
            LobbyClient.open();
            return false;
        }
        var lobby = LobbyClient.snapshot();
        if (!settings && (lobby == null || !ClientDataHolder.modEnabled() || lobby.participant())) {
            next = null;
            minecraft.gui.setScreen(null);
            return false;
        }
        if (next != null && (lobby == null || lobby.position() > 0 || lobby.queueToken() != entryToken
                || LobbyClient.party().offer() != 0 || "disabled".equals(lobby.reason()))) {
            onClose();
            return false;
        }
        return true;
    }

    /** An offer takes priority. A retained screen may resume editing, never a stale join or a key capture. */
    public void suspendForOffer() {
        next = null;
        listening = false;
    }

    @Override public void tick() { activeSession(); }

    private void finish() {
        if (!activeSession()) return;
        Runnable action = next;
        onClose();
        if (action != null) action.run();
    }

    @Override public void onClose() {
        next = null;
        minecraft.gui.setScreen(parent);
    }

    private void drawList(GuiGraphicsExtractor g) {
        int a = span * 32 / 100, b = span * 20 / 100;
        int[] starts = {0, a, a + b, a + 2 * b, span};
        for (int i = 0; i < 4; i++) {
            text(g, i == 0 && settings ? t("action") : label("column" + i),
                    left + starts[i], body, starts[i + 1] - starts[i] - 2, MUTED);
        }
        for (int r = first; r < Math.min(rows.size(), first + capacity); r++) {
            int i = rows.get(r), y = body + 13 + (r - first) * step + (step - 10) / 2;
            var conflict = draft.conflict(i);
            text(g, keyName(draft.current(i)), left + a, y, b - 3, draft.changed(i) ? GOLD : MUTED);
            text(g, conflict != null ? label("conflict", conflict) : label(draft.changed(i) ? "ready" : "keep"),
                    left + a + b * 2, y, span - a - 2 * b, conflict == null ? JADE : DANGER);
        }
        if (settings) text(g, Component.literal(rows.isEmpty() ? "0 / 0"
                        : (first + 1) + " – " + Math.min(first + capacity, rows.size()) + " / " + rows.size()),
                left + 61, bottom - 61, span / 2, MUTED);
    }

    private void drawDetails(GuiGraphicsExtractor g) {
        Component status = feedback;
        int color = feedback == null ? MUTED : error ? DANGER : JADE;
        if (view == View.KEYBOARD) {
            int y = body + 6 * step + (step - 9) / 2;
            int third = span / 4;
            for (int i = 0; i < 4; i++) {
                text(g, t("legend" + (i + 1)), left + i * third, y, third - 1,
                        switch (i) { case 0 -> JADE; case 1 -> GOLD; case 2 -> MUTED; default -> DANGER; });
            }
            if (status == null && inspected != null && !inspected.equals(InputConstants.UNKNOWN)) {
                var owners = draft.owners(inspected);
                var summary = keyName(inspected).copy().append("  ·  ");
                if (owners.isEmpty()) summary.append(t("legend0"));
                else for (var owner : owners) summary.append(owner).append("  ");
                status = summary;
                color = owners.size() > 1 ? DANGER : JADE;
            }
        } else if (view == View.PRESETS) {
            text(g, t("custom"), left, body + step + (step - 8) / 2, span, GOLD);
            text(g, t("share"), left, body + 4 * step + (step - 8) / 2, span, GOLD);
        } else if (view == View.ADVANCED) {
            int x = left + span / 2 + 4;
            text(g, t("hold"), x, body + 2, span / 2 - 8, GOLD);
            wrapped(g, t("gestures"), x, body + 16, span / 2 - 8, step * 6 - 17, TEXT);
        } else drawList(g);
        if (status == null) {
            status = !settings ? label(SkillKeyGuide.enabled() ? "edit_hint" : "disabled")
                    : view == View.REVIEW && !draft.valid() ? label("failed")
                    : t("help_" + view.name().toLowerCase(Locale.ROOT));
            if (view == View.REVIEW && !draft.valid()) color = DANGER;
        }
        if (listening) { status = label("listen_hint"); color = GOLD; }
        wrapped(g, status, left, bottom - 43, span, 22, color);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        art.draw(g, width, height, PageArt.Theme.SETTINGS);
        panel(g, left - 9, top - 6, span + 18, bottom - top + 12);
        text(g, settings ? t("title") : title, left, top + 2, span / 2, TEXT);
        text(g, settings ? t("count", IntStream.range(0, draft.size()).filter(draft::changed).count())
                : label("only_empty"), left + span / 2, top + 2, span / 2, GOLD);
        int line = Math.round(span * PolishMotion.TAB.progress(entered));
        g.fill(left, top + 14, left + line, top + 15, RULE);
        drawDetails(g);
        super.extractRenderState(g, mx, my, delta);
        for (var cap : caps) {
            int x = cap.button.getX(), y = cap.button.getY(), w = cap.button.getWidth();
            int inset = cap.button.isFocused() ? w / 3 : 2;
            g.fill(x + inset, y + 1, x + w - inset, y + 2, cap.color);
            if (w >= 25) g.text(font, cap.marker, x + 2, y + 3, cap.color, false);
            else {
                int bars = switch (cap.marker) { case "S" -> 3; case "F" -> 2; default -> 1; };
                for (int i = 0; i < bars; i++) g.fill(x + 1, y + 3 + i * 3, x + 3, y + 5 + i * 3, cap.color);
                if (cap.marker.equals("!")) g.text(font, "!", x + 2, y + 2, DANGER, false);
            }
        }
    }
}
