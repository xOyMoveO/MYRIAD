package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.ai.MatchControl;
import com.myriad.network.RoomProtocol.Op;
import com.myriad.network.RoomProtocol.RoomRequest;
import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.RealmRun;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.worlds.MachineCity;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.TrialGround;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.player.PlayerDataProvider;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmClock.Stage.*;

/** Exercise the real match and player lifecycle using embedded connections on an imported map.
 * The one-world pool is explicitly injected here, never by a normal queue. */
final class RealmLifecycleChecks {
    private RealmLifecycleChecks() {}

    private static RealmFramePayload.Press press(RealmFramePayload f) {
        return new RealmFramePayload.Press(f.scope().session(),f.scope().view(),f.sequence(),f.tick());
    }

    private static void leave(ServerPlayer p) {
        PlayerDataProvider.onPlayerLoggedOut(p);
        var list=p.level().getServer().getPlayerList();
        list.getPlayers().remove(p);
        list.getPlayersByUUID().remove(p.getUUID(),p);
    }

    private static void enter(ServerPlayer p) {
        var list=p.level().getServer().getPlayerList();
        if (!list.getPlayers().contains(p)) list.getPlayers().add(p);
        list.getPlayersByUUID().put(p.getUUID(),p);
        PlayerDataProvider.onPlayerLoggedIn(p);
    }

    static void run(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        var gm=GameManager.get();
        var level=s.server.overworld();
        var root=Files.createDirectory(s.world.resolve("realm-lifecycle"));
        var file=root.resolve("session.json");
        var terrain=cherry ? SkyGarden.FRONTLINE : SkyApproach.CF1;
        var allowed=new RealmPlan.Pool(Set.of(RealmPlan.World.MACHINE),Set.of(RealmPlan.Tier.NORMAL),
                Set.of(RealmPlan.Anomaly.SPRING));
        var saved=s.onSend;
        var p=s.player(0);
        var id=p.getUUID();
        try {
            MatchRoomChecks.enter(s,java.util.List.of(p,s.player(1)));
            var order=gm.queuePickOrder();
            var match=gm.seat(id).matchId();
            var run=RealmRun.open(file,match,terrain,427,true,allowed).orElseThrow();
            var plan=run.snapshot().plan();
            s.check(gm.getPhase()==GameManager.Phase.PICKING && run.view().stage()==DRAFT
                    && run.view().visible().isEmpty(),"locked before picks");
            s.lobby(s.server.getPlayerList().getPlayer(order.getFirst()),"lock","tianxing");
            s.lobby(s.server.getPlayerList().getPlayer(order.getLast()),"lock","chixiao");
            s.clock(gm.queuePreparationDeadline());
            s.tick();
            s.check(gm.hasCurrentQueueSeat(p) && run.playing(gm.getMatchElapsedTicks(level.getGameTime()))
                    .orElseThrow()==OPEN,"opening time");
            long origin=gm.getMatchStartTime();
            s.clock(origin+4200);
            long elapsed=gm.getMatchElapsedTicks(level.getGameTime());
            s.check(run.playing(elapsed).orElseThrow()==ARRIVAL && run.playing(elapsed).isEmpty()
                    && run.playing(1799).isEmpty(),"one arrival despite clock skip");
            var site=TrialGround.site(level,match,cherry,false,427);
            var scene=new MachineCity();
            var ground=new TrialGround(root,site,scene);
            for (var c:ground.cells()) level.getChunkAt(c.pos());
            s.check(ground.install(run),"reserve and install matching trial");
            var trial=new RealmTrial("machinecity",scene,site,elapsed,gm.trialSeats());
            var frames=new RealmFramePayload[1];
            s.onSend=(actor,packet)->{
                if (actor==p && packet instanceof ClientboundCustomPayloadPacket envelope
                        && envelope.payload() instanceof RealmFramePayload f) frames[0]=f;
                saved.accept(actor,packet);
            };
            gm.attachRealmTrial(trial);
            var helm=site.center().add(-4.76,0,0);
            p.setPos(helm);
            p.setOnGround(true);
            p.setDeltaMovement(Vec3.ZERO);
            trial.tick(level,elapsed);
            var offered=frames[0];
            s.check(offered!=null && offered.hint().actionable()
                    && offered.hint().key().equals("machine.driver"),"initial helm request");
            var receipt=new RealmRun.Receipt("test",1,id);
            var wallet=PlayerDataProvider.get(p).getGold();
            s.check(run.award(receipt),"first receipt");
            s.receive(p,press(offered));
            // Even a same-tick departure and return must invalidate sent but unresolved input.
            leave(p);
            s.check(trial.hint(id)==null,"offer survived logout");
            enter(p);
            p.setPos(helm);
            p.setOnGround(true);
            trial.tick(level,elapsed+1);
            s.check(trial.hint(id)==null,"old body must leave the scene");
            trial.tick(level,elapsed+2);
            var after=frames[0];
            s.check(!trial.seated(id) && trial.intents()==0 && after!=null
                    && after.scope().view()!=offered.scope().view() && after.hint()!=null
                    && !after.hint().actionable(),"fresh connection, same input interval");
            run=RealmRun.open(file,match,terrain,999,false,RealmPlan.Pool.FULL).orElseThrow();
            s.check(run.snapshot().plan().equals(plan) && run.view().stage()==ARRIVAL
                    && !run.award(receipt) && run.receipts().size()==1 && gm.getMatchStartTime()==origin
                    && PlayerDataProvider.get(p).getGold()==wallet,"no reroll or duplicated purse");
            s.receive(p,press(offered));
            for (int i=3;i<=8;i++) trial.tick(level,elapsed+i);
            s.check(trial.intents()==0 && !trial.seated(id),"old view replay");
            s.receive(p,press(frames[0]));
            trial.tick(level,elapsed+9);
            s.check(trial.intents()==1 && trial.seated(id),"new view can board");
            leave(p);
            enter(p);
            p.setPos(helm);
            trial.tick(level,elapsed+10);
            s.check(!trial.seated(id),"offline seat released");
            trial.tick(level,elapsed+11);
            s.check(trial.intents()==1 && !trial.seated(id),"no automatic takeover");
            // Begin and end a real room takeover without losing the actor, vehicle rules,
            // award owner or wallet. The controller must never consume a prior operator's input.
            p.setPos(helm);
            p.setOnGround(true);
            // The train keeps its twelve-tick per-seat cooldown even over logout.
            for (int i=12;i<=24;i++) trial.tick(level,elapsed+i);
            var beforeLease=frames[0];
            s.check(MatchControl.active() && trial.hint(id).actionable(),"room controls "+MatchControl.active()+" current helm "+trial.hint(id));
            s.receive(p,press(beforeLease));
            long change=level.getGameTime()+1201;
            s.clock(change);
            s.check(MatchControl.allowAction(s.players.getLast()),"other seat remains active");
            MatchControl.tick(s.server,change);
            s.check(MatchControl.driving(p) && MatchControl.decisionSeat(id).isAi() && gm.seat(id).isHuman()
                    && !MatchControl.driving(s.players.getLast()),"same human seat with temporary controller");
            for (int i=25;i<=32;i++) {
                p.setPos(helm);
                trial.tick(level,elapsed+i);
            }
            s.check(trial.intents()==1 && !trial.seated(id),"old action survived takeover");
            var controlled=frames[0];
            s.check(controlled.scope().view()!=beforeLease.scope().view() && trial.hint(id).actionable(),
                    "new view during takeover");
            s.receive(p,press(controlled));
            trial.tick(level,elapsed+33);
            s.check(trial.intents()==1 && !trial.seated(id),"raw input while taken");
            var epoch=MatchControl.view(id).epoch();
            s.receive(p,new RoomRequest(0,0,epoch,Op.LOADED,0,0,""));
            s.receive(p,new RoomRequest(0,0,epoch,Op.WAKE,0,0,""));
            s.check(!MatchControl.driving(p) && MatchControl.decisionSeat(id).isHuman()
                    && gm.seat(id).matchId().equals(match),"handback to original seat");
            for (int i=34;i<=40;i++) trial.tick(level,elapsed+i);
            var restored=frames[0];
            s.receive(p,press(controlled));
            trial.tick(level,elapsed+41);
            s.check(trial.intents()==1 && !trial.seated(id) && restored.scope().view()!=controlled.scope().view(),
                    "no pre-wake replay");
            s.receive(p,press(restored));
            trial.tick(level,elapsed+42);
            s.check(trial.intents()==2 && trial.seated(id) && !run.award(receipt),
                    "fresh input after wake, no duplicated receipt");
            Myriad.LOGGER.info("[realm-handoff] cherry={} room: 1201 idle ticks, old offers revoked twice, one fresh input",cherry);
            run.playing(elapsed+42);
            run.freeze(true);
            gm.attachRealmTrial(null);
            s.check(!run.award(new RealmRun.Receipt("late",2,id)) && run.playing(14400).isEmpty(),"frozen");
            s.check(!ground.cleanup(run) && run.snapshot().state()==RealmClock.State.QUARANTINED,
                    "occupied cleanup blocked");
            RealmRunChecks.rejected(()->RealmRun.open(file,UUID.randomUUID(),terrain,427,true,allowed));
            for (var player:s.players) player.setPos(0,180,0);
            s.check(ground.cleanup(run) && run.snapshot().state()==RealmClock.State.RESTORED,"verified recovery");
            s.check(RealmRun.open(file,UUID.randomUUID(),terrain,428,true,allowed).isEmpty(),
                    "only previous opening allowed, fall back to classic");
            var next=RealmRun.open(file,UUID.randomUUID(),terrain,428,true,RealmPlan.Pool.FULL).orElseThrow();
            s.check(next.history().size()==1 && next.receipts().isEmpty(),"next run has distinct receipts");
            next.freeze(false);
            next.cleanup(true);
            Myriad.LOGGER.info("[realm-lifecycle] cherry={} seed=427 same-tick and seated reconnect, stale input, "
                    +"no reroll, no duplicate receipt, early freeze, blocked cleanup and reopen verified",cherry);
        } finally {
            if (s.server.getPlayerList().getPlayer(id)==null) enter(p);
            s.onSend=saved;
            gm.resetToLobby(s.server,false);
            s.removePlayers();
        }
    }
}
