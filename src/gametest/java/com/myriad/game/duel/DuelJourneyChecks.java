package com.myriad.game.duel;

import com.myriad.game.match.MatchRoomChecks;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.network.RoomProtocol.Op;

import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.game.match.DuelArenaChecks;
import com.myriad.game.match.DuelBuildChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.DuelActionPayload;
import com.myriad.network.payload.DuelReportPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;

/**
 * One isolated, clientless human seat against a real controller on the shipped court. C2S requests
 * use the registered codec and receiver. Only the final blows are injected to make scores deterministic.
 */
public final class DuelJourneyChecks {
    private final ArenaFixtureChecks.Suite suite;
    private final ServerPlayer human;
    private final List<DuelOutbox.Delivery> reports = new ArrayList<>();
    private DuelView view;
    private UUID match;

    private DuelJourneyChecks(ArenaFixtureChecks.Suite fixture) {
        suite = fixture;
        human = fixture.player(487);
        suite.onSend = (viewer, packet) -> {
            if (viewer != human || !(packet instanceof ClientboundCustomPayloadPacket custom)) return;
            if (custom.payload() instanceof DuelView snapshot) view = snapshot;
            if (custom.payload() instanceof DuelReportPayload delivery) {
                var decoded = DuelOutbox.Delivery.decode(delivery.report());
                suite.check(decoded != null, "readable duel report");
                reports.add(decoded);
            }
        };
    }

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        var before = GameManager.snapshot();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        long time = server.overworld().getGameTime();
        suite.check(!Duels.active() && !AiMatchRuntime.hasSeats(), "fixture requires exclusive match slot");
        try {
            suite.install();
            suite.command("myriad mod on");
            TrainingMode.setEnabled(false);
            DuelArenaChecks.withCourt(helper, () -> {
                var test = new DuelJourneyChecks(suite);
                try {
                    test.play();
                } finally {
                    Duels.abort(server);
                    if (test.match != null) DuelReport.ack(test.human, test.match.toString());
                }
            });
        } catch (Exception error) {
            throw new IllegalStateException("Duel journey failed after " + suite.passed.size() + " checks", error);
        } finally {
            DuelLobby.clear();
            QueueLobby.reset(server);
            AiMatchRuntime.cleanup(server);
            suite.removePlayers();
            suite.clock(time);
            GameManager.restore(before, server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }

    private void send(String command) {
        suite.receive(human, new DuelActionPayload(view == null ? 0 : view.revision(), command));
    }

    private void steps(int ticks) {
        for (int i = 0; i < ticks; i++) {
            suite.clock(suite.server.overworld().getGameTime() + 1);
            DuelClock.startTick(suite.server);
            Duels.tick(suite.server);
        }
    }

    private void phase(String name) {
        suite.check(view != null && name.equals(view.phase()),
                "expected " + name + ", received " + (view == null ? "no projection" : view.phase() + "/" + view.status()));
    }

    private void play() {
        var ordinary = MatchArena.active();
        send("refresh");
        phase("LOBBY");
        MatchRoomChecks.duel(suite,human,null,"",false);
        phase("PICK");
        match = Duels.matchId();
        suite.check(!GameManager.get().requestCoopEnd(human) && Duels.active(),
                "ordinary co-op votes cannot bypass a duel loss");
        var checkpoint = com.myriad.game.arena.MatchProgress.checkpoint();
        suite.check(!checkpoint.has("aiMatch") && checkpoint.getAsJsonObject("match")
                        .get("phase").getAsString().equals("WAITING")
                        && checkpoint.getAsJsonObject("match").getAsJsonArray("pendingRoundReset")
                                .contains(new com.google.gson.JsonPrimitive(human.getUUID().toString())),
                "restart returns only human duel seats without resuming an AI lane game");
        suite.check(match != null && Duels.players().size() == 2 && AiMatchRuntime.aiPlayers().size() == 1
                && view.rival().hero().isEmpty(), "one private bot seat before lock");
        var ai = AiMatchRuntime.aiPlayers().getFirst();
        suite.check(suite.server.getPlayerList().getPlayer(ai.getUUID()) == null, "no bot in vanilla player list");
        send("pick:rivet");
        send("lock");
        steps(1);
        phase("PREPARE");
        for (var contestant : Duels.players()) {
            var initial = PlayerDataProvider.get(contestant);
            suite.check(initial.getLevel() == 15 && initial.getGold() == 6500
                    && initial.getSkillPoints() == 15, "equal pre-purchase resources for both seats");
        }
        var opponent = view.rival().hero();
        suite.check(view.ticks() == 900 && view.ai() && view.difficulty() == 1 && view.rival().ready()
                && CharacterType.byId(opponent) != null, "public random opponent and 45 s first preparation");
        long firstDraft = view.revision();
        var sample = DuelBuild.of(CharacterType.RIVET, 5, new int[]{5,0,7,3}, new int[]{6,0,0,4,2,0},
                new int[]{2,0,0,1,0}, new int[]{1,0,1,0,0});
        send("build:plan:" + sample.encode());
        send("build:plan:" + sample.encode());
        send("build:supply+4");
        send("build:plan:" + DuelBuild.recommended(CharacterType.HANZE).encode());
        suite.check(sample.encode().equals(view.build()), "duplicate, overspend and cross-hero requests are atomic");
        steps(899);
        suite.check(!Duels.fighting() && view.phase().equals("PREPARE"), "first deadline not early");
        steps(1);
        phase("COUNTDOWN");
        suite.check(view.ticks() == 60 && PlayerDataProvider.get(human).getGold() == 43,
                "first timeout applies one preparation budget");
        steps(59);
        suite.check(!Duels.fighting(), "no early input before 60 ticks");
        steps(1);
        fight(ai, true, 1);
        DuelBuildChecks.applied(human);
        send("build:clear");
        suite.check(sample.encode().equals(view.build()) && PlayerDataProvider.get(human).getGold() == 43,
                "in-fight build edit rejected");

        // Double knockout, replay and two wins for the same seat, despite two gate changes.
        DuelCombat.died(human, null);
        DuelCombat.died(ai, null);
        steps(1);
        phase("BREAK");
        suite.check(view.self().score() == 0 && view.rival().score() == 0, "first double knockout awards no point");
        steps(60);
        phase("PREPARE");
        suite.check(view.replay() && view.bout() == 2 && view.round() == 1 && view.ticks() == 500
                && sample.encode().equals(view.build()), "25 s replay restores build but not items");
        suite.receive(human, new DuelActionPayload(firstDraft, "ready"));
        suite.check(!view.self().ready(), "old preparation token cannot lock a replay");
        steps(499);
        phase("PREPARE");
        steps(1);
        phase("COUNTDOWN");
        steps(60);
        fight(ai, false, 2);
        DuelCombat.died(ai, human);
        steps(1);
        phase("BREAK");
        suite.check(view.self().score() == 1 && view.rival().score() == 0, "point belongs to the red-side human");
        steps(60);
        phase("PREPARE");
        suite.check(view.round() == 2 && !view.replay() && view.self().score() == 1
                && opponent.equals(view.rival().hero()), "score and opponent survive another gate change");
        var next = sample.edit("branch1");
        send("build:plan:" + next.encode());
        send("ready");
        send("build:clear");
        suite.check(view.self().ready() && next.encode().equals(view.build()), "locked draft resists late edits");
        steps(1);
        phase("COUNTDOWN");
        steps(60);
        fight(ai, true, 3);
        DuelCombat.died(ai, human);
        steps(1);
        phase("BREAK");
        suite.check(view.self().score() == 2 && reports.isEmpty(), "wait for final scene before publishing");
        steps(60);
        phase("LOBBY");
        suite.check(!Duels.active() && !AiMatchRuntime.hasSeats() && AiMatchRuntime.aiPlayers().isEmpty()
                && GameManager.get().getPhase() == GameManager.Phase.WAITING && MatchArena.active() == ordinary
                && !DuelArena.inside(human.position()), "release AI and the match slot, return to lobby");
        suite.check(reports.size() == 1 && reports.getFirst().live(), "three bouts produce one live delivery");
        var report = reports.getFirst().report();
        suite.check(report.id().equals(match) && report.ai() && report.winner() == 0
                && report.seats().getFirst().wins() == 2 && report.seats().get(1).hero().equals(opponent)
                && report.bouts().size() == 3 && report.bouts().get(0).reason().equals("double_ko")
                && report.bouts().get(1).stats().getFirst().build().equals(sample.encode())
                && report.bouts().get(2).stats().getFirst().build().equals(next.encode()),
                "the original seats own per-bout builds and the final result");
        send("report_ack " + match);
        Duels.deliver(human, false);
        suite.check(reports.size() == 1, "acknowledged result cannot be delivered again");
        MatchRoomChecks.action(suite,human,Op.REMATCH,-1,0,"");
        var v=MatchRooms.view(human);
        suite.check(v.duel() && v.host() && !Duels.active() && v.seats().get(1).bot().assist().isDefault(),
                "rematch restores settings to a new waiting room");
        MatchRoomChecks.action(suite,human,Op.LEAVE,-1,0,"");
        suite.check(!MatchRooms.waiting(),"rematch room released");
    }

    private void fight(ServerPlayer ai, boolean blue, int bout) {
        phase("FIGHT");
        suite.check(Duels.fighting() && view.self().blue() == blue && view.bout() == bout
                && human.position().distanceToSqr(DuelArena.spawn(blue)) < .01
                && ai.position().distanceToSqr(DuelArena.spawn(!blue)) < .01,
                "mirrored gates at start of bout " + bout);
        var stats = PlayerDataProvider.get(ai);
        suite.check(stats.getLevel() == 15 && stats.getMatchGoldEarned() == 6500
                && stats.spentSkillPoints() == 15 && stats.getSkillPoints() == 0, "same bot budget in bout " + bout);
        steps(24);
        suite.check(Duels.fighting() && Duels.elapsed() == 24
                && AiMatchRuntime.controller(ai.getUUID()) instanceof AiTacticalBrain brain
                && brain.duelTactics() != null && brain.microEvaluations() > 0 && brain.macroEvaluations() == 0,
                "controller makes real delayed duel decisions without a lane plan in bout " + bout);
    }
}
