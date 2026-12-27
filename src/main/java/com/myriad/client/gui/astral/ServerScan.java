package com.myriad.client.gui.astral;

import com.myriad.network.ServerPresence;
import java.util.Locale;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.OnlineServerEntry;
import net.minecraft.client.multiplayer.ServerData;

/** Advance the native viewport only. Vanilla owns every ping, connection, timeout and result. */
public final class ServerScan {
    private final String query;
    private int ticks;
    private boolean running = true;
    private int total, checked, found;

    public ServerScan(String filter, ServerSelectionList list) {
        query = filter.strip().toLowerCase(Locale.ROOT);
        inspect(list, false);
    }

    public boolean running() { return running; }
    public boolean complete() { return checked == total; }
    public int total() { return total; }
    public int checked() { return checked; }
    public int found() { return found; }
    public void pause() { running = false; }
    public void resume() { ticks = 0; running = !complete(); }

    public void tick(ServerSelectionList list) {
        if (complete()) return;
        if (list.getSelected() != null || list.isFocused()) pause();
        if (++ticks % 10 != 0) return;
        if (ticks >= 600) pause();
        inspect(list, running && ticks % 20 == 0 && !list.isHovered());
    }

    private void inspect(ServerSelectionList list, boolean advance) {
        total = checked = found = 0;
        boolean busy = false;
        OnlineServerEntry target = null;
        for (var row : list.children()) {
            if (!(row instanceof OnlineServerEntry entry)) continue;
            var data = entry.getServerData();
            if (data.state() == ServerData.State.PINGING) busy = true;
            if (!query.isEmpty() && !data.name.toLowerCase(Locale.ROOT).contains(query)) continue;
            total++;
            switch (data.state()) {
                case INITIAL -> { if (target == null) target = entry; }
                case PINGING -> {}
                default -> {
                    checked++;
                    if (data.state() == ServerData.State.SUCCESSFUL && ServerPresence.get(data.players) != null) found++;
                }
            }
        }
        if (complete()) pause();
        // A failed legacy fallback can stay in PINGING indefinitely. Back off to one row every
        // four seconds while requests are pending instead of blocking all later rows forever.
        if (!advance || target == null || (busy && ticks % 80 != 0)) return;
        // Stepping across already checked rows is intentional. Jumping to the target directly
        // could otherwise wake a whole screen of previously unseen neighbours in one frame.
        int delta = step(target.getY(), target.getHeight(), list.getY(), list.getBottom(), busy);
        if (delta != 0) list.setScrollAmount(list.scrollAmount() + delta);
    }

    static int step(int rowY, int height, int top, int bottom, boolean busy) {
        int distance = rowY + height < top ? rowY - top : rowY > bottom ? rowY + height - bottom : 0;
        int limit = (busy ? 1 : 4) * height;
        return Math.clamp(distance, -limit, limit);
    }
}
