package com.myriad.game.realm.worlds;

import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.realm.SkyEncounter.Seat;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import com.myriad.network.RealmWire;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/** Transient experiment attached by the isolated fixture, after the ground transaction commits.
 * One authority for human and AI presses. The scene rechecks its own range, costs and phase.
 */
public final class RealmTrial {
    private static final int FRAME_INTERVAL = 4, MAX_AGE = 12, PRESS_INTERVAL = 4;

    private static final class Viewer {
        final ServerPlayer player;
        final ArrayDeque<Long> tickets = new ArrayDeque<>();
        Hint hint;
        com.myriad.game.realm.RealmGate.Window window;
        net.minecraft.core.Direction up;
        String pending;

        Viewer(ServerPlayer player) { this.player = player; }

        void revoke() {
            tickets.clear();
            hint = null;
            window = null;
            up = null;
            pending = null;
        }
    }

    private final String key;
    private final RealmScene scene;
    private final Site site;
    private final long start;
    private final UUID match;
    private final Map<UUID, Faction> roster = new LinkedHashMap<>();
    // A new connection receives a new set of tickets, never a new action allowance.
    private final Map<UUID, Long> ready = new HashMap<>();
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Map<UUID, TrialPilot> pilots = new HashMap<>();
    // A same-tick reconnect still has to pass through a scene update without its old body.
    private final Set<UUID> departed = new HashSet<>();
    private final Set<UUID> interrupted = new HashSet<>();
    private long tick = -1;
    private boolean closed;
    private long intents;

    /** Delivered to the scene for its final legality check. Does not imply a successful claim. */
    public long intents() { return intents; }

    public RealmTrial(String key, RealmScene scene, Site site, long start, List<Seat> seats) {
        this.key = key;
        this.scene = scene;
        this.site = site;
        this.start = start;
        var gm = GameManager.get();
        if (seats.isEmpty() || seats.size() != gm.participantCount() || !gm.isQueuedMatch()
                || gm.getPhase() != GameManager.Phase.PLAYING || start < 0)
            throw new IllegalArgumentException("Trial requires a live locked roster");
        var first = gm.seat(seats.getFirst().id());
        if (first == null) throw new IllegalArgumentException("Unknown trial roster");
        match = first.matchId();
        for (var seat : seats) {
            var registered = gm.seat(seat.id());
            if (registered == null || !match.equals(registered.matchId()) || seat.team() != registered.faction()
                    || seat.team() != gm.queueFaction(seat.id()) || roster.put(seat.id(), seat.team()) != null)
                throw new IllegalArgumentException("Invalid trial seat");
        }
    }

    public Site site() { return site; }
    public String key() { return key; }
    public long tick() { return tick; }
    public Hint hint(UUID actor) {
        var view = viewers.get(actor);
        return view == null ? null : view.hint;
    }

    public boolean allows(ServerPlayer viewer, ServerPlayer target) {
        return closed || viewer.level() != site.level() || target.level() != site.level()
                || !roster.containsKey(target.getUUID()) || scene.allows(viewer, target);
    }

    /** Entity tracking and combat visibility must agree. Auxiliary bodies may only narrow
     * their owner's authorization. This never grants extra range or overrides normal fog. */
    public boolean allowsBody(ServerPlayer viewer, Entity target) {
        if (viewer == target || closed || viewer.level() != site.level() || target.level() != site.level())
            return true;
        var owner = TwinState.owner(target);
        if (owner == null || viewer == owner || !roster.containsKey(owner.getUUID())) return true;
        return scene.allows(viewer,owner) && (owner == target || scene.allowsBody(viewer,target));
    }

    /** A crew lease owns combat input, including the gunner and engineer. A normal ferry
     * ride or a scouting companion must not share this restriction. */
    public static boolean crewControls(ServerPlayer player) {
        var trial=GameManager.realmTrial();
        return trial!=null && trial.key.equals("machinecity") && trial.seated(player.getUUID());
    }

    public boolean seated(UUID actor) { return !closed && roster.containsKey(actor) && scene.seated(actor); }

    private boolean live(ServerPlayer p) {
        if (p == null || p.level() != site.level() || !CloudforgeEvents.live(p)) return false;
        var registered = GameManager.get().seat(p.getUUID());
        return registered != null && match.equals(registered.matchId()) && roster.get(p.getUUID()) == registered.faction();
    }

    private static boolean usable(Hint hint) { return hint != null && hint.actionable(); }

    public static void request(ServerPlayer player, UUID session, long tick) {
        var trial = GameManager.realmTrial();
        if (trial == null || trial.closed || !trial.site.session().equals(session)
                || !player.level().getServer().isSameThread()) return;
        var id = player.getUUID();
        var view = trial.viewers.get(id);
        if (view == null || view.player != player || view.pending != null || trial.tick < trial.ready.getOrDefault(id, 0L)
                || !usable(view.hint) || tick < trial.tick - MAX_AGE || !view.tickets.contains(tick)
                || !trial.live(player) || !CloudforgeEvents.canAct(player) || player.hurtTime > 0
                || trial.interrupted.contains(id)) return;
        view.pending = view.hint.key();
        trial.ready.put(id, trial.tick + PRESS_INTERVAL);
        // Accept at most one intent from any of the frames issued before this press.
        view.tickets.clear();
    }

    public boolean guide(ServerPlayer player, long now) {
        if (closed || GameManager.realmTrial() != this || !live(player) || !CloudforgeEvents.canAct(player))
            return false;
        return pilots.computeIfAbsent(player.getUUID(), id -> new TrialPilot()).tick(player, this, now);
    }

    /** Invalidate both pending directions without treating control transfer as a logout.
     * A crew seat and a live sub-arena visit still belong to this body. */
    public void handoff(ServerPlayer player) {
        var id=player.getUUID();
        if (closed || !roster.containsKey(id)) return;
        interrupt(player);
        pilots.remove(id);
        RealmWire.clear(player,site.session(),Math.max(0,tick));
    }

    public void disconnect(ServerPlayer player) {
        var id = player.getUUID();
        var view = viewers.get(id);
        if (view == null || view.player != player) return;
        scene.disconnect(player);
        departed.add(id);
        view.revoke();
        viewers.remove(id);
        pilots.remove(id);
    }

    public void interrupt(ServerPlayer player) {
        var id = player.getUUID();
        if (closed || !roster.containsKey(id)) return;
        var view = viewers.get(id);
        if (view != null && view.player != player) return;
        interrupted.add(id);
        if (view != null) view.revoke();
    }

    public void tick(ServerLevel level, long elapsed) {
        if (closed || GameManager.realmTrial() != this || level != site.level()
                || elapsed < start || elapsed - start <= tick) return;
        long now = elapsed - start;
        if (now != tick + 1) viewers.values().forEach(Viewer::revoke);
        tick = now;
        var members = new ArrayList<Member>();
        var presses = new HashMap<UUID,String>();
        for (var seat : roster.entrySet()) {
            var id = seat.getKey();
            var player = GameManager.get().participantPlayer(id);
            if (departed.remove(id) || !live(player)) {
                hide(id, player);
                continue;
            }
            var view = viewers.get(id);
            if (view == null || view.player != player) {
                pilots.remove(id);
                viewers.put(id, view = new Viewer(player));
            }
            boolean hit = interrupted.contains(id) || player.hurtTime > 0;
            var member = new Member(player, seat.getValue() == Faction.GUARDIAN, CloudforgeEvents.canAct(player), hit);
            members.add(member);
            if (member.canAct() && !hit && view.pending != null) {
                var current = scene.hint(member);
                if (usable(current) && view.pending.equals(current.key())) presses.put(id, view.pending);
            }
            view.pending = null;
        }
        interrupted.clear();
        intents += presses.size();
        scene.tick(Frame.live(site, now, members, presses));
        if (closed || GameManager.realmTrial() != this) return;
        for (var member : members) {
            var player = member.player();
            if (!live(player)) {
                hide(member.id(), player);
                continue;
            }
            var hint = scene.hint(member);
            var viewer = viewers.get(member.id());
            // A freshly changed action can otherwise light up while the preceding input is
            // still throttled. Only advertise a press when this seat can actually submit it.
            if (usable(hint) && (tick < ready.getOrDefault(member.id(), 0L) || member.interrupted()
                    || interrupted.contains(member.id()) || !CloudforgeEvents.canAct(player)))
                hint = new Hint(hint.key(), hint.point(), hint.remaining(), false);
            publish(viewer, hint);
        }
    }

    private void publish(Viewer view, Hint next) {
        var prior = view.hint;
        boolean changed = prior == null || next == null || !prior.key().equals(next.key())
                || prior.actionable() != next.actionable();
        boolean human = !(view.player instanceof AiHeroPlayer);
        var window=human && next!=null && next.key().equals("gate.beam") ? scene.window(view.player) : null;
        if (changed || prior!=null && next!=null && next.key().equals("gate.beam") && !prior.point().equals(next.point()))
            view.tickets.clear();
        changed|=!java.util.Objects.equals(view.window,window);
        var up=human && next!=null ? scene.localUp(view.player) : null;
        if (view.up!=up) {
            view.tickets.clear();
            view.up=up;
            changed=true;
        }
        view.window=window;
        view.hint = next;
        boolean send=changed || tick % (window==null?FRAME_INTERVAL:2) == 0;
        if (human && !send && !com.myriad.game.ai.MatchControl.driving(view.player)) return;
        if (human && send) RealmWire.publish(view.player,site.session(),tick,next,scene.water(view.player),window,up,scene.beast(view.player));
        if (usable(next)) {
            while (!view.tickets.isEmpty() && view.tickets.getFirst() < tick - MAX_AGE) view.tickets.removeFirst();
            view.tickets.addLast(tick);
        }
    }

    private void hide(UUID id, ServerPlayer player) {
        var view = viewers.remove(id);
        pilots.remove(id);
        if (view != null && player != null && view.player == player && !player.isRemoved()
                && !(player instanceof AiHeroPlayer)) RealmWire.hide(player, site.session(), tick);
    }

    public void close() {
        if (closed) return;
        closed = true;
        try {
            scene.close(site);
        } finally {
            for (var id : roster.keySet()) {
                var player = GameManager.get().participantPlayer(id);
                if (player != null && !player.isRemoved() && !(player instanceof AiHeroPlayer))
                    RealmWire.clear(player, site.session(), Math.max(0, tick));
            }
            viewers.clear();
            ready.clear();
            departed.clear();
            pilots.clear();
            interrupted.clear();
        }
    }
}
