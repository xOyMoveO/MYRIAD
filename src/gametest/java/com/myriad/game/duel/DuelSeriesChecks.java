package com.myriad.game.duel;

import com.myriad.game.match.DuelBuildChecks;
import com.myriad.game.match.DuelReportChecks;
import com.myriad.network.payload.DuelActionPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import static com.myriad.game.duel.DuelSeries.*;

public final class DuelSeriesChecks {
    private DuelSeriesChecks() {}
    private static void require(boolean ok, String fact) {
        if (!ok) throw new AssertionError("1v1: " + fact);
    }
    public static void run() {
        DuelBuildChecks.run();
        DuelReportChecks.run();
        var many = new DuelLobby.Priority(3, 40, 5);
        var two = new DuelLobby.Priority(2, 20, 6);
        var one = new DuelLobby.Priority(1, 5, 1);
        require(many.compareTo(two) < 0 && two.compareTo(one) < 0, "actual humans outrank waiting time");
        require(two.compareTo(new DuelLobby.Priority(2, 21, 3)) < 0
                && two.compareTo(new DuelLobby.Priority(2, 20, 7)) < 0, "time and stable sequence");
        require(DuelLobby.Ai.parse("ai:random:0:50:200") != null
                && DuelLobby.Ai.parse("ai:mirror:1:55:205") == null
                && DuelLobby.Ai.parse("ai:rivet:2:56:100") == null
                && DuelLobby.Ai.parse("ai:none:1:100:100") == null, "AI input validation");
        require(radius(1199) == 24 && radius(1200) == 24 && radius(1450) == 15
                && radius(1700) == 6 && radius(1800) == 6, "linear ring timeline");
        var clock = new DuelSeries();
        clock.prepare();
        require(clock.remaining == 900 && clock.blue(0), "initial preparation");
        clock.elapsed = 1799;
        require(clock.judge(false,false,.8,.1) == PENDING, "no early timeout");
        clock.elapsed++;
        require(clock.judge(false,false,.500001,.5) == 0 && clock.judge(false,false,.5,.5) == DRAW
                && clock.judge(true,false,.9,.01) == 1 && clock.judge(true,true,.9,.01) == DRAW,
                "formal deaths precede exact unrounded ratios");
        clock.score(0);
        clock.prepare();
        require(clock.remaining == 500 && clock.blue(1) && clock.wins(0) == 1, "side swap keeps score");
        clock.score(DRAW);
        clock.prepare();
        require(clock.replay && clock.round == 2 && clock.bout == 3 && clock.blue(0), "one replay");
        clock.score(1);
        clock.prepare();
        require(!clock.replay && clock.round == 3 && clock.bout == 4, "fourth bout");
        clock.score(DRAW);
        require(clock.result == DRAW && clock.reason.equals("draw"), "second draw ends whole series");
        var paused = new DuelSeries();
        paused.enter(Phase.FIGHT, 21);
        long before = paused.revision;
        paused.leave(1);
        for (int i = 0; i < 599; i++) require(paused.pauseTick() == PENDING,"reconnection window");
        require(paused.reconnect(1) && paused.ticks() == 60 && paused.paused(), "resume countdown");
        for (int i = 0; i < 60; i++) paused.pauseTick();
        require(paused.fighting() && paused.remaining == 21 && before != paused.revision, "resume in place");
        paused.leave(1);
        require(paused.pauseTick() == 0, "second disconnect forfeits");
        var absent = new DuelSeries();
        absent.leave(0);
        absent.pauseTick();
        absent.leave(1);
        for (int i = 0; i < 599; i++) require(absent.pauseTick() == PENDING,"no offline winner");
        require(absent.pauseTick() == ABORT, "both offline no fault");
        var delayed = new DuelSeries();
        delayed.leave(0);
        for (int i = 0; i < 400; i++) delayed.pauseTick();
        delayed.leave(1);
        for (int i = 0; i < 300; i++) require(delayed.pauseTick() == PENDING, "respect both deadlines");
        require(!delayed.reconnect(0) && delayed.away(0), "late player cannot resume");
        require(delayed.reconnect(1) && delayed.pauseTick() == 1, "sole timely return wins");
        var codec = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var pick = new DuelActionPayload(42,"pick:huzuo");
            DuelActionPayload.CODEC.encode(codec,pick);
            require(pick.equals(DuelActionPayload.CODEC.decode(codec)), "action codec");
            var view = new DuelView("PICK",900,11,1,1,0,24,false,true,1,100,100,false,false,false,"",
                    DuelView.Side.EMPTY,DuelView.Side.EMPTY,"","",false,"");
            DuelView.CODEC.encode(codec,view);
            require(view.equals(DuelView.CODEC.decode(codec)) && !codec.isReadable(),"projection codec");
        } finally { codec.release(); }
    }
}
