package com.myriad.client.gui.polish;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishButton.State;
import com.myriad.client.gui.polish.PolishControls.Cue;
import com.myriad.client.gui.polish.PolishControls.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/** Run with the initialized client. No screen changes, real profile, network, sounds or disk writes. */
public final class PolishControlChecks {
    private PolishControlChecks() {}

    public static void run() { verify(new ClientAssertions()); }

    public static void verify(ClientAssertions h) {
        ButtonAccentChecks.verify(h);
        materials(h);
        geometry(h);
        actions(h);
        fields(h);
    }

    private static void materials(ClientAssertions h) {
        String root = "/assets/myriad/textures/gui/polish/";
        for (String file : List.of("buttons.png","emblems.png")) {
            try (var in = ButtonSkin.class.getResourceAsStream(root+file)) {
                h.assertTrue(in!=null,"Missing button art "+file);
                try (var pixels = com.mojang.blaze3d.platform.NativeImage.read(in)) {
                    if (file.equals("buttons.png")) {
                        h.assertTrue(pixels.getWidth()==2000 && pixels.getHeight()==96*ButtonSkin.Face.values().length,
                                "Button material atlas dimensions");
                        for (var face : ButtonSkin.Face.values()) for (int state=0;state<5;state++) {
                            int u=state*400,v=face.ordinal()*96;
                            h.assertTrue(pixels.getPixel(u,v)>>>24==0,"Clipped corners are transparent "+face);
                            int middle=face==ButtonSkin.Face.ICON ? 48 : 200;
                            boolean ink=false;
                            for (int y=0;y<96;y++) ink |= pixels.getPixel(u+middle,v+y)>>>24!=0;
                            h.assertTrue(ink,"Empty surface "+face+" "+state);
                        }
                    } else {
                        h.assertTrue(pixels.getWidth()==ButtonSkin.Mark.values().length*64 && pixels.getHeight()==64,
                                "Emblem atlas dimensions");
                        for (var mark : ButtonSkin.Mark.values()) {
                            int count=0;
                            for(int y=0;y<64;y++) for(int x=0;x<64;x++)
                                if(pixels.getPixel(mark.ordinal()*64+x,y)>>>24>80) count++;
                            h.assertTrue(count>160 && count<3000,"Distinct emblem foreground "+mark);
                        }
                    }
                }
            } catch(java.io.IOException ex) { throw new AssertionError(file,ex); }
        }
        var primary=ButtonSkin.Face.PRIMARY;
        h.assertTrue(ButtonSkin.fitFace(primary,68,20,56)==ButtonSkin.Face.PRIMARY_SMALL,
                "Short button sheds side gems before clipping text");
        h.assertTrue(ButtonSkin.fitFace(primary,112,20,56)==primary,"Large button retains the inlay");
        h.assertTrue(ButtonSkin.action(Component.translatable("gui.back"),false)==ButtonSkin.Face.BACK,
                "Back is recognized by key, independent of language");
    }

    static void geometry(ClientAssertions h) {
        var t = new PolishMotion.Transition(PolishMotion.HOVER);
        h.assertTrue(t.sample(false, 10, false) == 0 && t.sample(true, 20, false) == 0, "hover begins at rest");
        float halfway = t.sample(true, 80, false);
        h.assertTrue(halfway > 0 && halfway < 1 && t.sample(false, 80, false) == halfway,
                "reversal resumes at the painted value");
        h.assertTrue(t.sample(false, 205, false) == 0, "hover settles without queued frames");
        h.assertTrue(t.sample(true, 206, true) == 1 && t.sample(true, 207, false) == 1, "reduced motion snaps");
        for (var timing : PolishMotion.values()) {
            h.assertTrue(timing.progress(100, 100, true) == 1, "immediate reduced " + timing);
            h.assertTrue(timing.progress(100, 100 + timing.durationMs, false) == 1, "finite timing " + timing);
        }
        h.assertTrue(PolishDraw.extent(-1, 40) == 0 && PolishDraw.extent(2, 40) == 40, "clamp progress");
        h.assertTrue(PolishDraw.extent(Double.NaN, 40) == 0 && PolishDraw.extent(.25, 40) == 10, "missing sample");
        h.assertTrue(Page.of(0, 5, 5).equals(new Page(0, 0, 0, 0)), "empty list");
        h.assertTrue(Page.of(12, 5, 99).equals(new Page(2, 3, 10, 12)), "last page after filtering");
        h.assertTrue(Page.of(10, 5, -1).equals(new Page(0, 2, 0, 5)), "negative page");
        h.assertTrue(Page.of(Integer.MAX_VALUE, 6, Integer.MAX_VALUE).end() == Integer.MAX_VALUE, "page arithmetic");
    }

    private static void actions(ClientAssertions h) {
        var sounds = new ArrayList<Cue>();
        var ui = new PolishControls(sounds::add);
        var clicks = new ArrayList<Integer>();
        var label = Component.literal("Join");
        var status = Component.literal("Awaiting receipt");
        var button = ui.button(5, 5, 84, 20, label, Kind.PRIMARY, () -> clicks.add(1)).waitFor(status);
        var enter = key(InputConstants.KEY_RETURN);
        button.setFocused(true);
        h.assertTrue(button.keyPressed(enter) && button.state() == State.WAITING && !button.active, "acquire on Enter");
        button.onPress(enter);
        button.mouseClicked(mouse(8, 8), true);
        h.assertTrue(!button.keyPressed(enter) && clicks.size() == 1 && sounds.equals(List.of(Cue.PRESS)),
                "held key, direct calls and clicks cannot duplicate a request or sound");
        var reason = Component.literal("Try again");
        button.feedback(State.FAILED, reason).feedback(State.FAILED, reason);
        h.assertTrue(button.isFocused() && button.active && button.detail().equals(reason), "preserve focus and reason");
        h.assertTrue(button.mouseClicked(mouse(8, 8), false) && clicks.size() == 2, "retry with mouse");
        button.feedback(State.SUCCESS, label).state(State.SUCCESS, label);
        h.assertTrue(sounds.equals(List.of(Cue.PRESS, Cue.FAILURE, Cue.PRESS, Cue.SUCCESS)), "one cue per transition");
        for (var state : List.of(State.DISABLED, State.LOADING, State.WAITING, State.EXPIRED)) {
            button.state(state, status);
            button.onPress(enter);
            h.assertTrue(!button.active && !button.keyPressed(enter) && clicks.size() == 2, "inert " + state);
        }
        button.state(State.READY, Component.empty()).visible = false;
        button.onPress(enter);
        h.assertTrue(clicks.size() == 2, "hidden action cannot submit");
        var values = new ArrayList<Boolean>();
        var toggle = ui.toggle(0, 0, 80, 20, label, false, values::add);
        toggle.keyPressed(key(InputConstants.KEY_SPACE));
        toggle.keyPressed(enter);
        h.assertTrue(!toggle.isSelected() && values.equals(List.of(true, false)), "motion never delays input");
        var icon = ui.icon(0, 0, 20, label, "missing", () -> {});
        h.assertTrue(icon.getMessage().equals(label), "icon retains its name without its texture");
        var page = Page.of(8, 3, 2);
        var rows = ui.rows(1, 5, 90, 18, page, i -> Component.literal("" + i), 7, clicks::add);
        rows.getLast().keyPressed(enter);
        h.assertTrue(rows.size() == 2 && rows.getLast().isSelected() && rows.getLast().getY() == 23
                && clicks.getLast() == 7 && !page.hasNext() && page.hasPrevious(), "visible rows use absolute indices");
    }

    private static void fields(ClientAssertions h) {
        var ui = new PolishControls(cue -> {});
        var label = Component.literal("A long searchable title / 万象设置");
        var font = Minecraft.getInstance().font;
        for (int w : new int[] {0, 1, 12, 40, 108}) {
            h.assertTrue(font.width(PolishDraw.fit(font, label, w)) <= w, "default font width " + w);
        }
        var edits = new ArrayList<String>();
        var search = ui.search(0, 0, 90, 20, label, "A", edits::add);
        h.assertTrue(edits.isEmpty() && search.getValue().equals("A"), "restoring search is silent");
        search.insertText("界");
        h.assertTrue(edits.equals(List.of("A界")), "native text editor");
        search.state(State.LOADING, label);
        h.assertTrue(!search.canConsumeInput() && !search.active, "inactive edit field");
        var options = List.of(Component.literal("A"), Component.literal("B"));
        h.assertTrue(ui.dropdown(0, 0, 90, 20, options, 1, i -> {}).getMessage().equals(options.getLast()),
                "single-select restoration");
        h.assertTrue(ui.multiSelect(0, 0, 90, 20, label, options, Set.of(0, 1), set -> {})
                .getMessage().getString().endsWith("(2)"), "multi-select restoration");
        for (int width : new int[] {64, 120, 260}) {
            var values = new ArrayList<Integer>();
            var slider = ui.slider(4, 0, width, 20, label, -50, 100, 5, 0, i -> Component.literal(i + "%"), values::add);
            slider.keyPressed(key(InputConstants.KEY_RIGHT));
            slider.keyPressed(key(InputConstants.KEY_END));
            slider.keyPressed(key(InputConstants.KEY_RIGHT));
            slider.keyPressed(key(InputConstants.KEY_HOME));
            h.assertTrue(values.equals(List.of(5, 100, -50)), "fixed keyboard step and endpoint deduplication " + width);
            slider.mouseClicked(mouse(9, 8), false);
            slider.mouseDragged(mouse(width + 30, 8), 1, 0);
            slider.mouseReleased(mouse(width + 30, 8));
            h.assertTrue(slider.value() == 100, "bounded drag " + width);
            slider.state(State.WAITING, label).keyPressed(key(InputConstants.KEY_HOME));
            slider.mouseClicked(mouse(9, 8), false);
            h.assertTrue(slider.value() == 100, "disabled slider " + width);
        }
    }

    private static KeyEvent key(int code) { return new KeyEvent(code, 0, 0); }
    private static MouseButtonEvent mouse(int x, int y) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
    }
}
