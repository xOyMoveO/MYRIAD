package com.myriad.game.duel;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.game.GameManager;
import com.myriad.game.ai.*;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.game.match.*;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.RoomProtocol.Op;
import com.myriad.player.PlayerDataProvider;
import java.util.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

/** Real server ticks, rooms, arena and bout adjudication. AI exhibitions do not write human reports. */
public final class DuelExperiment {
    private static DuelExperiment running;
    private final List<DuelReport.Bout> bouts = new ArrayList<>();
    private final List<List<Sample>> rounds = new ArrayList<>();
    private final Experiment.Plan[] seats;
    private final long seed;
    private final boolean swap;

    private DuelExperiment() {
        var config = Experiment.input();
        seats = Experiment.JSON.fromJson(config.get("seats"),Experiment.Plan[].class);
        seed = config.get("seed").getAsLong();
        swap = config.get("swap").getAsBoolean();
        if (seats.length!=2) throw new IllegalArgumentException("two seats required");
        if (swap) Collections.swap(Arrays.asList(seats),0,1);
    }

    public static boolean active() { return running!=null; }

    public static void finish(DuelReport.Bout bout) {
        if (active()) running.bouts.add(bout);
    }

    public static DuelBuild prepare(ServerPlayer player, CharacterType hero, CharacterType foe, DuelBuild original) {
        var ai = (AiHeroPlayer)player;
        int i = ai.seatIndex();
        var plan = running.seats[i];
        var id = player.getUUID();
        var seat = AiMatchRuntime.seat(id);
        if (hero!=plan.type() || plan.difficulty()!=seat.difficulty() || !AiStatAssist.NONE.equals(seat.statAssist()))
            throw new IllegalStateException("draft mismatch");
        var old = (AiTacticalBrain)AiMatchRuntime.controller(id);
        var tactics = old.duelTactics();
        var router = plan.automatic() ? (AiHeroCombatRouter)old.heroPlugin()
                : new AiHeroCombatRouter(hero,plan.route(),null,null);
        long stream = running.seed ^ ((running.swap ? 1-i : i)*0x9E3779B97F4A7C15L) ^ tactics.round();
        var brain = new AiTacticalBrain(seat,stream).withHeroPlugin(router).withDuelTactics(tactics);
        AiMatchRuntime.setController(id,brain);
        brain.onSpawn(ai,seat);
        var draft = plan.automatic() ? original : plan.duel(foe,tactics);
        var sample = new Sample();
        sample.actions = new ExperimentActions(id,router,plan.strategy());
        sample.adaptation = Map.of("rangedPressure",tactics.rangedPressure(),"holdCenter",tactics.holdCenter(),
                "needMana",tactics.needMana(),"alternate",tactics.alternate(),"autonomous",plan.automatic());
        sample.encoding = draft.completed().encode();
        sample.belt = java.util.stream.IntStream.range(0,5).map(draft::supply).toArray();
        if (i==0) running.rounds.add(new ArrayList<>());
        running.rounds.getLast().add(sample);
        return draft;
    }

    private static final class Sample {
        ExperimentActions actions;
        Map<String,Boolean> adaptation;
        String encoding, side;
        int[] belt;
        Map<String,Object> actual;
        int visibleTicks, comboWindows, followUps, exits, receivedWindows, responses, damageTicks, controlHits;
        float manaLeft;
        private final Map<String,Integer> mechanisms = new LinkedHashMap<>();
        private transient boolean brace, hitDuringBrace;
        private transient int comboUntil, responseUntil, damage, taken, lastCasts;
        private transient boolean controlled;

        void observe(ServerPlayer player, ServerPlayer enemy, int tick) {
            var id = player.getUUID();
            var brain = (AiTacticalBrain)AiMatchRuntime.controller(id);
            var gm = GameManager.get();
            if (actual==null) {
                actual = Experiment.actual(player);
                side = player.distanceToSqr(DuelArena.spawn(true)) < player.distanceToSqr(DuelArena.spawn(false)) ? "blue":"red";
                var draft = Objects.requireNonNull(DuelBuild.decode(encoding));
                var d=PlayerDataProvider.get(player);
                for (int k=-1;k<4;k++)
                    if (d.skillLevel(draft.node(k).getId())!=draft.rank(k))
                        throw new IllegalStateException("duel rank mismatch");
                if (!actual.get("gold").equals(draft.remaining()) || !actual.get("level").equals(15))
                    throw new IllegalStateException("duel budget mismatch");
                damage=gm.heroDamageOf(id);
                taken=gm.damageTakenOf(id);
            }
            var obs=brain.reactionBuffer().latestAvailable();
            if (obs!=null && obs.visibleEnemies().stream().anyMatch(e->e.id().equals(enemy.getUUID()))) visibleTicks++;
            var decision=brain.lastMicroDecision();
            int casts=actions.casts();
            if (comboUntil>=tick && tick>0) {
                if (casts>lastCasts) { followUps++; comboUntil=0; }
                else if (decision!=null && decision.stance()==com.myriad.game.ai.engine.AiMicroEngine.Stance.RETREAT) {
                    exits++; comboUntil=0;
                }
            } else if (casts>lastCasts) { comboWindows++; comboUntil=tick+20; }
            lastCasts=casts;
            if (gm.damageTakenOf(id)>taken && tick>responseUntil) { receivedWindows++; responseUntil=tick+20; }
            if (gm.heroDamageOf(id)>damage) {
                damageTicks++;
                if (responseUntil>=tick && tick>0) { responses++; responseUntil=0; }
            }
            damage=gm.heroDamageOf(id);
            taken=gm.damageTakenOf(id);
            boolean active=com.myriad.combat.effect.ControlStatusSystem.controls(enemy).active();
            if (active && !controlled) controlHits++;
            controlled=active;
            manaLeft=PlayerDataProvider.get(player).getMana();
            if (ChixiaoValor.isChixiao(player)) {
                boolean now=ChixiaoValor.isBracing(player);
                if (now && !brace) {
                    mechanisms.merge("braceWindows",1,Integer::sum);
                    hitDuringBrace=false;
                }
                if (now && !hitDuringBrace && ChixiaoValor.tookBraceHit(player)) {
                    mechanisms.merge("braceHits",1,Integer::sum);
                    hitDuringBrace=true;
                }
                brace=now;
            }
        }
    }

    public static void run(GameTestHelper h) {
        var s = new ArenaFixtureChecks.Suite(h.getLevel().getServer());
        var server = s.server;
        try {
            s.install();
            s.command("myriad mod on");
            s.command("myriad arena 3v3");
            TrainingMode.setEnabled(false);
            s.check((DuelArena.verify(server) || DuelArena.create(server)) && DuelArena.verify(server),"court");
            var viewer=s.player(615);
            MatchRooms.manage(server,"fixture","grant "+viewer.getUUID());
            var test=running=new DuelExperiment();
            MatchRoomChecks.action(s,viewer,Op.HOST,0,0,"1v1");
            for (int i=0;i<2;i++) {
                var p=test.seats[i];
                MatchRoomChecks.action(s,viewer,Op.AI,i,0,p.tier()+","+p.hero()+",100,100,100,100");
            }
            MatchRoomChecks.action(s,viewer,Op.START,0,0,"");
            s.check(Duels.active() && Duels.spectator(viewer.getUUID()) && Duels.publicRoles().isEmpty(),"blind draft");
            var match=Duels.matchId();
            h.startSequence().thenWaitUntil(()->{
                if (Duels.fighting()) {
                    if (Duels.elapsed()==0 && !Duels.publicRoles().equals(Arrays.stream(test.seats)
                            .map(Experiment.Plan::hero).toList())) throw new AssertionError("revealed roles changed");
                    var players=Duels.players();
                    var samples=test.rounds.getLast();
                    for (int i=0;i<2;i++) samples.get(i).observe(players.get(i),players.get(1-i),Duels.elapsed());
                }
                h.assertTrue(!Duels.active() || h.getTick()>14000,"waiting for official result");
            }).thenExecute(()->{
                try {
                    int[] wins=new int[2];
                    int draws=0;
                    for (var bout:test.bouts) {
                        if (bout.winner()<0) draws++; else wins[bout.winner()]++;
                    }
                    s.check(!Duels.active() && !AiMatchRuntime.hasSeats() && test.bouts.size()==test.rounds.size()
                            && (Math.max(wins[0],wins[1])==2 || draws==2),"incomplete series");
                    Experiment.result(Map.of("matchId",match,"bouts",test.bouts,"rounds",test.rounds,"wins",wins,
                            "winner",draws==2 ? -1 : wins[0]==2 ? 0:1));
                    h.succeed();
                } finally {
                    MatchRooms.manage(server,"fixture","revoke "+viewer.getUUID());
                    cleanup(s);
                }
            });
        } catch (Exception | AssertionError failure) {
            cleanup(s);
            throw new IllegalStateException(failure);
        }
    }

    private static void cleanup(ArenaFixtureChecks.Suite s) {
        running=null;
        ExperimentActions.clear();
        Duels.abort(s.server);
        DuelLobby.clear();
        AiMatchRuntime.cleanup(s.server);
        s.removePlayers();
    }
}
