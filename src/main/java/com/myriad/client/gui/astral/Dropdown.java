package com.myriad.client.gui.astral;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.mixin.client.GuiGraphicsExtractorAccessor;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;

/** One modal list on the current screen. Keep the screen alive (drafts, search, timers and focus). */
public final class Dropdown {
    private static Dropdown current;
    private final Screen owner;
    /** Only custom panel anchors request the panel palette. */
    interface PanelAnchor {}
    private final AbstractWidget anchor;
    private final List<Component> labels;
    private final IntConsumer select;
    private final int selected, x, y, width, row, visible;
    private int cursor, first;

    public static Button button(int x, int y, int w, int h, Component title, int count, int selected,
                                IntFunction<Component> label, IntConsumer select) {
        return trigger(x,y,w,h,title,count,selected,label,select);
    }

    public static Button panelButton(int x, int y, int w, int h, Component title, int count, int selected,
                                     IntFunction<Component> label, IntConsumer select) {
        return trigger(x,y,w,h,title,count,selected,label,select).material(Face.FIELD);
    }

    private static AstralButton trigger(int x, int y, int w, int h, Component title, int count, int selected,
                                        IntFunction<Component> label, IntConsumer select) {
        return new AstralButton(x, y, w, h, title.copy().append(" ▾"), false, null,
                b -> open(b, count, selected, label, select));
    }

    public static void open(AbstractWidget anchor, int count, int selected, IntFunction<Component> label,
                            IntConsumer select) {
        Screen screen = Minecraft.getInstance().gui.screen();
        if (screen == null || !anchor.active || !anchor.visible || count < 1) return;
        current = new Dropdown(screen, anchor, IntStream.range(0, count).mapToObj(label).toList(), selected, select);
    }

    private Dropdown(Screen owner, AbstractWidget anchor, List<Component> labels, int selected, IntConsumer select) {
        this.owner = owner;
        this.anchor = anchor;
        this.labels = labels;
        this.selected = selected;
        this.select = select;
        var font = Minecraft.getInstance().font;
        int widest = labels.stream().mapToInt(font::width).max().orElse(0);
        width = Math.min(owner.width - 8, Math.max(anchor.getWidth(), widest + 24));
        x = Math.clamp(anchor.getX(), 4, owner.width - width - 4);
        int above = anchor.getY() - 7;
        int below = owner.height - anchor.getBottom() - 7;
        row = Math.clamp(anchor.getHeight(), 14, 23);
        visible = Math.clamp(Math.max(above, below) / row, 1, Math.min(10, labels.size()));
        int top = below >= visible * row ? anchor.getBottom() + 3 : anchor.getY() - 3 - visible * row;
        y = Math.clamp(top, 4, owner.height - visible * row - 4);
        cursor = Math.max(0, selected);
        scroll(cursor - visible / 2);
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (active(screen)) current = null;
            if (!screen.getClass().getPackageName().startsWith("com.myriad.client.")
                    && !(screen instanceof JoinMultiplayerScreen) && !ScreenDecorations.isSettingsScreen(screen)) return;
            ScreenEvents.remove(screen).register(s -> { if (active(s)) current = null; });
            ScreenEvents.afterForeground(screen).register((s, g, mx, my, dt) -> {
                if (active(s)) current.draw(g, mx, my);
            });
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, key) -> {
                if (!active(s)) return true;
                current.key(key.key(), key.hasShiftDown());
                return false;
            });
            ScreenKeyboardEvents.allowCharType(screen).register((s, event) -> !active(s));
            ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
                if (!active(s)) return true;
                current.finish(event.button() == InputConstants.MOUSE_BUTTON_LEFT ? current.hit(event.x(), event.y()) : -1);
                return false;
            });
            ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, dx, dy) -> {
                if (!active(s)) return true;
                current.scroll(-(int) Math.copySign(Math.ceil(Math.abs(dy)), dy));
                current.cursor = Math.clamp(current.cursor, current.first, current.first + current.visible - 1);
                return false;
            });
        });
    }

    public static boolean active(Screen screen) {
        return current != null && current.owner == screen;
    }

    private void scroll(int delta) {
        first = Math.clamp(first + delta, 0, labels.size() - visible);
    }

    private void key(int key, boolean shift) {
        switch (key) {
            case InputConstants.KEY_ESCAPE -> { finish(-1); return; }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_SPACE -> {
                finish(cursor); return;
            }
            case InputConstants.KEY_HOME -> cursor = 0;
            case InputConstants.KEY_END -> cursor = labels.size() - 1;
            case InputConstants.KEY_UP -> cursor--;
            case InputConstants.KEY_DOWN -> cursor++;
            case InputConstants.KEY_TAB -> cursor += shift ? -1 : 1;
            case InputConstants.KEY_PAGEUP -> cursor = Math.max(0, cursor - visible);
            case InputConstants.KEY_PAGEDOWN -> cursor = Math.min(labels.size() - 1, cursor + visible);
            default -> { return; }
        }
        cursor = Math.floorMod(cursor, labels.size());
        first = Math.clamp(first, cursor - visible + 1, cursor);
    }

    private int hit(double mx, double my) {
        if (mx < x || mx >= x + width || my < y || my >= y + visible * row) return -1;
        return first + (int) (my - y) / row;
    }

    private void finish(int index) {
        current = null;
        if (index >= 0 && index != selected && anchor.active && anchor.visible) select.accept(index);
        // A setting can rebuild its widgets. Restore keyboard focus on the replacement in that slot.
        if (Minecraft.getInstance().gui.screen() != owner) return;
        for (var child : owner.children()) {
            if (child instanceof AbstractWidget w && w.active && w.visible
                    && w.getX() == anchor.getX() && w.getY() == anchor.getY()) {
                owner.setFocused(w);
                break;
            }
        }
    }

    private void draw(GuiGraphicsExtractor g, int mx, int my) {
        if (!anchor.active || !anchor.visible) { current = null; return; }
        ((GuiGraphicsExtractorAccessor) g).myriad$setDeferredTooltip(null);
        g.nextStratum();
        int bottom = y + visible * row, hot = hit(mx, my);
        g.fill(x - 2, y - 2, x + width + 2, bottom + 2, 0xff081728);
        g.outline(x - 2, y - 2, width + 4, bottom - y + 4, Astral.GOLD);
        for (int i = first; i < first + visible; i++) {
            int top = y + (i - first) * row;
            if (anchor instanceof PanelAnchor || anchor instanceof com.myriad.client.gui.polish.PolishButton ||
                    anchor instanceof AstralButton b && b.usesMaterial()) {
                ButtonSkin.draw(g, Face.ROW,x,top,width,row,true,i == hot,i == selected,false,
                        i == cursor && Minecraft.getInstance().getLastInputType().isKeyboard());
            } else {
                if (i == hot || i == cursor) g.fill(x, top, x + width, top + row,
                        i == hot ? 0xff265668 : 0xff18344c);
                if (i == selected) g.fill(x + 2, top + 3, x + 5, top + row - 3, Astral.JADE);
            }
            Astral.label(g, labels.get(i), x + width / 2, top + row / 2, width - 16, 1,
                    i == selected ? Astral.JADE : i == hot ? Astral.GOLD : Astral.WHITE);
        }
        if (visible < labels.size()) {
            int length = bottom - y;
            int thumb = Math.max(4, length * visible / labels.size());
            int start = y + (length - thumb) * first / (labels.size() - visible);
            g.fill(x + width - 3, start, x + width - 1, start + thumb, Astral.GOLD);
        }
    }
}
