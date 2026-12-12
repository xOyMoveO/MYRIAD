package com.myriad.client.hud;

import java.util.ArrayDeque;
import java.util.Map;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;

/** Each completed gesture owns one history entry. A reset is one gesture as well. */
public final class HudHistory {
    private final ArrayDeque<Map<Element,State>> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    public void record(Map<Element,State> before,Map<Element,State> after) {
        if (before.equals(after)) return;
        if (undo.size() == 30) undo.removeFirst();
        undo.addLast(before);
        redo.clear();
    }
    public Map<Element,State> step(Map<Element,State> current,boolean forward) {
        var source=forward?redo:undo;
        if (source.isEmpty()) return current;
        (forward?undo:redo).addLast(current);
        return source.removeLast();
    }
    public boolean available(boolean forward) { return !(forward?redo:undo).isEmpty(); }
}
