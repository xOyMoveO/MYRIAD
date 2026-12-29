package com.myriad.client.gui.polish;

import com.myriad.client.gui.astral.Dropdown;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Instantiate on the accepting screen only. No global widget skin or input hooks. */
public final class PolishControls {
    public enum Cue { HOVER, PRESS, SELECT, SUCCESS, FAILURE }

    private final Consumer<Cue> sound;

    public PolishControls(Consumer<Cue> sound) {
        this.sound = Objects.requireNonNull(sound);
    }

    public PolishButton button(int x, int y, int w, int h, Component label, PolishButton.Kind kind, Runnable action) {
        return new PolishButton(x, y, w, h, label, kind, sound, b -> action.run());
    }

    public PolishButton icon(int x, int y, int size, Component name, String astralIcon, Runnable action) {
        if (name.getString().isBlank()) throw new IllegalArgumentException("An icon needs an accessible name");
        return button(x, y, size, size, name, PolishButton.Kind.ICON, action).icon(astralIcon);
    }

    public PolishButton card(int x, int y, int w, int h, Component title, Component subtitle,
                             Identifier portrait, Runnable action) {
        return button(x, y, w, h, title, PolishButton.Kind.CARD, action).card(subtitle, portrait);
    }

    public PolishButton toggle(int x, int y, int w, int h, Component label, boolean initial, Consumer<Boolean> changed) {
        return new PolishButton(x, y, w, h, label, PolishButton.Kind.TOGGLE, sound, b -> {
            b.selected(!b.isSelected());
            changed.accept(b.isSelected());
        }).selected(initial);
    }

    public PolishButton dropdown(int x, int y, int w, int h, List<? extends Component> choices, int selected, IntConsumer changed) {
        var options = List.copyOf(choices);
        return new PolishButton(x, y, w, h, options.get(selected), PolishButton.Kind.DROPDOWN, sound,
                new Consumer<>() {
                    private int current = selected;

                    @Override public void accept(PolishButton anchor) {
                        var screen = Minecraft.getInstance().gui.screen();
                        if (screen == null) return;
                        Dropdown.open(anchor, options.size(), current, options::get, i -> {
                            if (screen != Minecraft.getInstance().gui.screen() || !screen.children().contains(anchor)) return;
                            current = i;
                            anchor.setMessage(options.get(i));
                            sound.accept(Cue.SELECT);
                            changed.accept(i);
                        });
                    }
                });
    }

    /** One toggle per opening. The existing modal owns Esc, Tab, scrolling and focus restoration. */
    public PolishButton multiSelect(int x, int y, int w, int h, Component label, List<? extends Component> choices,
                                    Set<Integer> selected, Consumer<Set<Integer>> changed) {
        var options = List.copyOf(choices);
        if (options.isEmpty()) throw new IllegalArgumentException("Empty choices");
        var checked = new HashSet<>(selected);
        checked.forEach(i -> Objects.checkIndex(i, options.size()));
        return new PolishButton(x, y, w, h, count(label, checked.size()), PolishButton.Kind.DROPDOWN, sound, anchor -> {
            var screen = Minecraft.getInstance().gui.screen();
            if (screen == null) return;
            Dropdown.open(anchor, options.size(), -1,
                    i -> Component.literal(checked.contains(i) ? "[x] " : "[ ] ").append(options.get(i)), i -> {
                        if (screen != Minecraft.getInstance().gui.screen() || !screen.children().contains(anchor)) return;
                        if (!checked.add(i)) checked.remove(i);
                        anchor.setMessage(count(label, checked.size()));
                        sound.accept(Cue.SELECT);
                        changed.accept(Set.copyOf(checked));
                    });
        });
    }

    private static Component count(Component label, int size) {
        return label.copy().append(" (" + size + ")");
    }

    public PolishSearch search(int x, int y, int w, int h, Component hint, String initial, Consumer<String> changed) {
        return new PolishSearch(x, y, w, h, hint, initial, changed, sound);
    }

    public PolishSlider slider(int x, int y, int w, int h, Component label, int min, int max, int step,
                               int initial, IntFunction<Component> valueLabel, IntConsumer changed) {
        return new PolishSlider(x, y, w, h, label, min, max, step, initial, valueLabel, changed, sound);
    }

    /** Zero-based page. Only create and register the visible rows. Recompute when filtering or resizing. */
    public record Page(int index, int count, int first, int end) {
        public static Page of(int items, int size, int requested) {
            if (size < 1 || items < 0) throw new IllegalArgumentException("Invalid list dimensions");
            int count = Math.ceilDiv(items, size);
            int page = Math.clamp(requested, 0, Math.max(0, count - 1));
            int first = page * size;
            return new Page(page, count, first, first + Math.min(items - first, size));
        }

        public boolean hasPrevious() { return index > 0; }
        public boolean hasNext() { return index + 1 < count; }
    }

    public List<PolishButton> rows(int x, int y, int w, int rowHeight, Page page, IntFunction<Component> label,
                                   int selected, IntConsumer choose) {
        return java.util.stream.IntStream.range(page.first, page.end).mapToObj(i ->
                button(x, y + (i - page.first) * rowHeight, w, rowHeight, label.apply(i),
                        PolishButton.Kind.ROW, () -> choose.accept(i)).selected(i == selected)).toList();
    }
}
