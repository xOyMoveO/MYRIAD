package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.GameManager.Phase;
import com.myriad.game.ai.*;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.RoomProtocol.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import static com.myriad.network.RoomProtocol.Op.*;

/** Drive the registered request codec and receiver with distinct, non-op player connections. */
public final class MatchRoomChecks {
    private static long serial;
    private final ArenaFixtureChecks.Suite s;
    private MatchRoomChecks(ArenaFixtureChecks.Suite suite) { s=suite; }
    static void run(GameTestHelper h) {
        var suite=new ArenaFixtureChecks.Suite(h.getLevel().getServer());
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            new MatchRoomChecks(suite).verify();
            com.myriad.Myriad.LOGGER.info("[rooms] {} checks passed",suite.passed.size());
            h.succeed();
        } catch (Exception e) { throw new IllegalStateException(e); }
        finally {
            if (GameManager.get()!=null) GameManager.get().resetToLobby(suite.server,false);
            QueueLobby.reset(suite.server);
            suite.removePlayers();
        }
    }
    private void verify() throws Exception {
        var gm=GameManager.get();
        var host=s.player(0); var rival=s.player(1); var third=s.player(2); var other=s.player(3);
        s.lobby(host,"join","");
        s.check(!MatchRooms.waiting(),"retired queue cannot admit a player");
        var before=MatchRooms.view(host);
        s.receive(host,new RoomRequest(++serial,0,0,CREATE,0,0,"3v3"));
        var first=MatchRooms.view(host);
        s.check(before.room()==0 && first.host() && first.seats().size()==6 && first.takeover().equals(Bot.NORMAL)
                && !first.realmfall(),
                "first non-admin creator owns six seats, default takeover and default realmfall off");
        s.receive(rival,new RoomRequest(++serial,0,0,CREATE,0,0,"1v1"));
        s.check(!MatchRooms.view(rival).host() && !MatchRooms.view(rival).duel(),"one public room across modes");
        action(s,rival,JOIN,3,0,"");
        action(s,third,JOIN,1,0,"");
        action(s,rival,READY,1,0,"");
        action(s,third,READY,1,0,"");
        var stale=MatchRooms.view(host);
        action(s,host,AI,2,0,"hard,,100,100,150,75");
        action(s,host,FILL,-1,0,"normal");
        var filled=MatchRooms.view(host);
        s.check(filled.full() && filled.blocked().isEmpty() && filled.seats().get(2).bot().assist().scaleXp(100)==75
                && filled.seats().get(2).bot().assist().scaleIncome(100)==150,"AI edits preserve ready and independent income");
        s.receive(host,new RoomRequest(++serial,first.room(),stale.revision(),REMOVE,2,0,""));
        s.check(MatchRooms.view(host).full(),"stale remove cannot evict a changed target");
        action(s,host,UNIFY,-1,0,"easy");
        s.check(MatchRooms.view(host).seats().stream().allMatch(v->v.ready() && (v.human()
                || !v.bot().differs(AiDifficulty.EASY))),"full override preserves humans");
        action(s,rival,REALMFALL,-1,-1,"");
        s.check(!MatchRooms.view(host).realmfall() && MatchRooms.view(host).realmfallWorld().isEmpty(),
                "non-host cannot toggle realmfall");
        action(s,host,REALMFALL,2,-1,"sky_normal");
        s.check(!MatchRooms.view(host).realmfall() && MatchRooms.view(host).realmfallWorld().isEmpty(),
                "cannot pick realmfall world while mode is off");
        action(s,host,REALMFALL,1,-1,"");
        s.check(MatchRooms.view(host).realmfall() && MatchRooms.view(host).realmfallWorld().isEmpty()
                && MatchRooms.view(rival).realmfall() && MatchRooms.view(rival).realmfallWorld().isEmpty()
                && "realmfall".equals(MatchRooms.view(host).event())
                && !MatchRooms.view(rival).self(rival.getUUID()).ready(),
                "host enables realmfall (default random) visible to all and resets non-host readiness");
        action(s,rival,READY,1,0,"");
        action(s,rival,REALMFALL,2,-1,"sky_normal");
        s.check(MatchRooms.view(host).realmfallWorld().isEmpty(),"non-host cannot specify realmfall world");
        action(s,host,REALMFALL,2,-1,"sky");
        s.check(MatchRooms.view(host).realmfallWorld().isEmpty(),"ambiguous legacy sky world value rejected");
        action(s,host,REALMFALL,2,-1,"sky_normal");
        s.check(MatchRooms.view(host).realmfall() && "sky_normal".equals(MatchRooms.view(host).realmfallWorld())
                && "sky_normal".equals(MatchRooms.view(rival).realmfallWorld())
                && !MatchRooms.view(rival).self(rival.getUUID()).ready(),
                "host specifies sky_normal visible to all and resets non-host readiness");
        action(s,rival,READY,1,0,"");
        action(s,host,REALMFALL,2,-1,"sky_strong");
        s.check(MatchRooms.view(host).realmfall() && "sky_strong".equals(MatchRooms.view(host).realmfallWorld())
                && "sky_strong".equals(MatchRooms.view(rival).realmfallWorld())
                && !MatchRooms.view(rival).self(rival.getUUID()).ready(),
                "host specifies sky_strong visible to all and resets non-host readiness");
        action(s,host,REALMFALL,2,-1,"");
        s.check(MatchRooms.view(host).realmfall() && MatchRooms.view(host).realmfallWorld().isEmpty(),
                "host switches realmfall world back to random");
        action(s,host,REALMFALL,2,-1,"sky_strong");
        action(s,host,REALMFALL,0,-1,"");
        s.check(!MatchRooms.view(host).realmfall() && MatchRooms.view(host).realmfallWorld().isEmpty()
                && !MatchRooms.view(rival).realmfall(),
                "host disables realmfall and clears specified world");
        action(s,rival,READY,1,0,"");
        action(s,third,READY,1,0,"");
        action(s,rival,START,0,0,"");
        s.check(gm.getPhase()==Phase.WAITING,"only host can start");
        action(s,host,START,0,0,"");
        s.check(gm.getPhase()==Phase.PICKING && gm.participantCount()==6,"manual start enters draft directly");
        var firstPicker=gm.queueCurrentPicker();
        var actor=s.server.getPlayerList().getPlayer(firstPicker);
        s.check(actor!=null && gm.canPass(firstPicker),"human picks before own AI");
        var order=java.util.List.copyOf(gm.queuePickOrder());
        s.lobby(actor,"pass","");
        s.check(gm.queueCurrentPicker().equals(order.get(3)) && firstPicker.equals(gm.queuePickOrder().get(4))
                && order.get(1).equals(gm.queuePickOrder().get(1)),"pass rotates only pending teammates");
        action(s,other,CREATE,-1,0,"1v1");
        s.check(MatchRooms.view(other).duel() && MatchRooms.view(other).busy() && !MatchRooms.view(other).realmfall(),
                "next room remains independent");
        action(s,other,REALMFALL,1,-1,"");
        s.check(!MatchRooms.view(other).realmfall(),"1v1 duel room rejects realmfall toggle");
        action(s,other,INVITE_ALL,-1,-1,"");
        s.check(MatchRooms.view(host).prompts().isEmpty() && MatchRooms.view(rival).prompts().isEmpty(),
                "next room cannot invite players in the current draft");
        gm.resetToLobby(s.server,true);
        s.check(MatchRooms.view(other).host(),"ending current draft preserves waiting room");
        action(s,other,LEAVE,0,0,"");
        action(s,host,CREATE,0,0,"3v3");
        action(s,host,SIZE,1,1,"");
        action(s,rival,JOIN,-1,0,"");
        action(s,rival,READY,1,0,"");
        action(s,host,START,0,0,"");
        s.check(gm.getPhase()==Phase.PICKING && !gm.canPass(host.getUUID()),"one-per-side lane no pass");
        for (int i=0;i<2;i++) s.lobby(s.server.getPlayerList().getPlayer(gm.queueCurrentPicker()),"lock",CharacterType.playableValues()[i].getId());
        s.clock(gm.queuePreparationDeadline()); gm.tick(s.server,s.server.overworld().getGameTime());
        s.check(gm.getPhase()==Phase.PLAYING,"room draft reaches combat");
        long at=s.server.overworld().getGameTime()+1900;
        s.clock(at); gm.tick(s.server,at);
        s.clock(at+600); gm.tick(s.server,at+600);
        s.check(MatchRooms.view(host).control().warn(),"30 second idle warning");
        input(rival,INPUT);
        s.clock(at+1200); gm.tick(s.server,at+1200);
        s.check(MatchRooms.view(host).control().taken() && !MatchRooms.view(rival).control().taken(),"60 second takeover");
        s.check(MatchRooms.view(third).observed().isEmpty(),"waiting players receive no takeover detail");
        s.check(com.myriad.game.lobby.MatchSpectators.enter(third) && MatchRooms.view(third).observed().size()==1
                && MatchRooms.view(third).observed().getFirst().id().equals(host.getUUID()),
                "authorized spectator receives the controller without a scoreboard");
        com.myriad.game.lobby.MatchSpectators.leave(third);
        s.check(MatchRooms.view(third).observed().isEmpty(),"leaving revokes the controller feed");
        var arrow=new net.minecraft.world.entity.projectile.arrow.Arrow(host.level(),host.getX(),host.getY()+1,host.getZ(),
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW),null);
        arrow.setOwner(host);
        host.level().addFreshEntity(arrow);
        gm.recordDamageTaken(host,7);
        gm.report().healed(host.getUUID(),9);
        action(s,third,CREATE,0,0,"3v3");
        var wallet=com.myriad.player.PlayerDataProvider.get(host).getGold();
        var progress=com.myriad.game.arena.MatchProgress.checkpoint();
        var encoded=com.myriad.game.arena.MatchProgress.JSON.toJson(progress);
        com.myriad.game.arena.MatchProgress.restoreCheckpoint(s.server,com.google.gson.JsonParser.parseString(encoded).getAsJsonObject());
        gm=GameManager.get();
        s.check(MatchControl.recovering() && MatchRooms.view(third).room()==0,"restore discards unstarted room only");
        input(host,LOADED);
        s.check(MatchControl.waitForPlayers(s.server),"single returning player does not end recovery wait");
        input(rival,LOADED);
        s.check(!MatchControl.waitForPlayers(s.server) && MatchRooms.view(host).control().taken()
                && com.myriad.player.PlayerDataProvider.get(host).getGold()==wallet,"restored seat, controller and wallet");
        input(host,LOADED); input(host,WAKE);
        s.check(!MatchRooms.view(host).control().taken() && gm.getPhase()==Phase.PLAYING,"wake returns the same seat");
        s.check(MatchControl.origin(host,arrow) && !MatchControl.origin(host,host),"launch survives handback");
        gm.recordDamage(host,rival,17,arrow);
        gm.recordDamage(host,rival,11,host);
        arrow.discard();
        gm.endMatch(com.myriad.game.Faction.GUARDIAN);
        var results=gm.report().forPlayer(host.getUUID());
        var split=results.seats().get(results.self()).takeover();
        s.check(split!=null && split.damage()==17 && split.taken()==7 && split.healing()==9,
                "takeover origin and checkpointed stats in single result seat");
        gm.tick(s.server,at+1301);
        s.check(gm.getPhase()==Phase.WAITING,"results release arena");
    }
    private void input(ServerPlayer p,Op op) {
        s.receive(p,new RoomRequest(0,0,MatchRooms.view(p).control().epoch(),op,0,0,""));
    }
    static void bots(ArenaFixtureChecks.Suite s,ServerPlayer host,com.myriad.game.lobby.AiLobbyConfig cfg) {
        action(s,host,CREATE,-1,0,"3v3");
        for (int i=1;i<6;i++) {
            var bot=new Bot(cfg.effectiveDifficulty(i),cfg.slotPinnedRole(i),cfg.effectiveAssist(i));
            action(s,host,AI,i,0,bot.encode());
        }
        action(s,host,START,0,0,"");
        s.check(GameManager.get().getPhase()==Phase.PICKING,"admitted configured AI seats");
    }
    public static void duel(ArenaFixtureChecks.Suite s,ServerPlayer host,ServerPlayer other,String pin,boolean open) {
        action(s,host,CREATE,0,0,"1v1");
        if (other!=null) {
            action(s,other,JOIN,-1,0,"");
            if (open) action(s,other,WATCH,0,0,"");
            action(s,other,READY,1,0,"");
        } else action(s,host,AI,1,0,"normal,"+pin+",100,100,100,100");
        if (open) action(s,host,WATCH,0,0,"");
        action(s,host,START,0,0,"");
        s.check(com.myriad.game.duel.Duels.active(),"manual room duel admission");
    }

    public static void enter(ArenaFixtureChecks.Suite s,java.util.List<ServerPlayer> players) {
        var host=players.getFirst();
        action(s,host,CREATE,-1,0,"3v3");
        if (players.size()!=6) action(s,host,SIZE,players.size()/2,1,"");
        for (var p:players) if (p!=host) action(s,p,JOIN,-1,0,"");
        for (var p:players) if (p!=host) action(s,p,READY,1,0,"");
        s.check(MatchRooms.view(host).blocked().isEmpty(),"all room seats ready, no countdown");
        action(s,host,START,0,0,"");
        s.check(GameManager.get().getPhase()==Phase.PICKING,"room starts through registered receiver");
    }
    /** A result button identifies the completed series even with two stale no-room client snapshots. */
    public static void resultVote(ArenaFixtureChecks.Suite s,ServerPlayer p,java.util.UUID match,boolean accept) {
        s.receive(p,new RoomRequest(++serial,0,0,DUEL_REMATCH,accept?1:0,-1,match.toString()));
    }
    public static void action(ArenaFixtureChecks.Suite s,ServerPlayer p,Op op,int from,int to,String value) {
        var v=MatchRooms.view(p);
        long rev=op==READY?v.self(p.getUUID()).consent():v.revision();
        s.receive(p,new RoomRequest(++serial,v.room(),rev,op,from,to,value));
    }
}
