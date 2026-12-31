package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.signal.TacticalMap;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.MapSignalRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;

/** Scripted HUMAN seats only. No combat input, teleport, extra income or bot conversion. */
final class AiMixedFixture {
    private final List<ServerPlayer> callers = new ArrayList<>();
    private final Set<Long> replies = new HashSet<>();
    private final Set<Long> actions = new HashSet<>();
    private final Set<Long> arrivals = new HashSet<>();
    private int sent;
    private int next;
    private final int count;

    AiMixedFixture(int count) {
        if (count < 0 || count > 2) throw new IllegalArgumentException("use zero, one or two callers");
        this.count = count;
    }

    List<ServerPlayer> install(ArenaFixtureChecks.Suite suite, List<MatchSeat.Spec> specs) {
        for (int i = 0; i < count; i++) {
            var p = suite.player(i + 2);
            callers.add(p);
            specs.set(2 - i, MatchSeat.Spec.human(p.getUUID(), p.getName().getString(), Faction.GUARDIAN));
        }
        return callers;
    }

    int aiCount() { return 6 - count; }

    void tick(GameManager gm, List<String> draft, long elapsed) {
        if (callers.isEmpty()) return;
        if (gm.getPhase() == GameManager.Phase.PICKING) {
            for (int i = 0; i < count; i++) {
                var player = callers.get(i);
                if (player.getUUID().equals(gm.queueCurrentPicker())) gm.queueLock(player, draft.get(2 - i));
            }
            return;
        }
        if (gm.getPhase() != GameManager.Phase.PLAYING || elapsed < 20) return;
        var point = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN);
        if (elapsed >= next) {
            next = (int) elapsed + 400;
            var caller = callers.get(sent % callers.size());
            var map = TacticalMap.forPlayer(caller);
            if (map != null) {
                // A nearby rendezvous at the exit, then alternating front and warning calls.
                var at = point.get(sent == 0 ? 0 : point.size() / 2);
                var uv = map.projection().project(at.getX() + .5, at.getZ() + .5);
                var kind = sent % 3 == 2 ? TeamSignalKind.DANGER : TeamSignalKind.GATHER;
                if (uv != null && TeamSignals.request(caller, new MapSignalRequest(map.version(), uv[0], uv[1], kind.ordinal())))
                    sent++;
            }
        }
        for (var actor : AiMatchRuntime.aiPlayers()) {
            var seat = AiMatchRuntime.seat(actor.getUUID());
            if (seat.faction() != Faction.GUARDIAN) continue;
            for (var order : TeamSignals.ordersFor(actor)) {
                for (var human : callers) {
                    if (!order.sender().equals(human.getUUID()) || !TeamSignals.answered(human, order.serial(), actor)) continue;
                    replies.add(order.serial());
                    if (AiMatchRuntime.controller(actor.getUUID()) instanceof AiTacticalBrain brain
                            && brain.macroAdvisor() instanceof AiMacroPlanner planner
                            && planner.lastPlan().origin() == AiMacroPlanner.Origin.MAP_ORDER) {
                        actions.add(order.serial());
                        if (planner.acknowledgedArrival(order.serial(), actor.position())) arrivals.add(order.serial());
                    }
                }
            }
        }
    }

    void verify(ArenaFixtureChecks.Suite suite) {
        if (count == 0) return;
        Myriad.LOGGER.info("[macro-mixed] humanSlots={} signals={} replied={} followed={} arrived={}", count, sent, replies.size(), actions.size(), arrivals.size());
        suite.check(sent > 0 && !replies.isEmpty() && !actions.isEmpty() && !arrivals.isEmpty(),
                "live signal reply, adopted action and verified arrival");
    }
}
