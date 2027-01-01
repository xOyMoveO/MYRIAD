package com.myriad.game.duel;

import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.combat.CombatImpactFeedback;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.game.match.DuelArenaChecks;
import com.myriad.game.match.MatchRoomChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.RoomProtocol.Op;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerLifecycleSystem;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

/** Native 1v1 exhibitions. No scripted inputs, finishers, vision grants or stat assistance. */
public final class KehengDuelChecks {
    public static void run(GameTestHelper h) {
        var server=h.getLevel().getServer();
        var suite=new ArenaFixtureChecks.Suite(server);
        var before=GameManager.snapshot();
        boolean mod=ModState.isEnabled(), training=TrainingMode.isEnabled();
        long time=server.overworld().getGameTime();
        try{
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            TrainingMode.setEnabled(false);
            DuelArenaChecks.withCourt(h,()->{
                var viewer=suite.player(610);
                MatchRooms.manage(server,"fixture","grant "+viewer.getUUID());
                try{
                    for(String rival:new String[]{"luoxia","fenjue","hanze"})series(suite,viewer,rival);
                }finally{
                    Duels.abort(server);
                    MatchRooms.manage(server,"fixture","revoke "+viewer.getUUID());
                }
            });
        }catch(Exception e){throw new IllegalStateException(e);}
        finally{
            DuelLobby.clear();QueueLobby.reset(server);AiMatchRuntime.cleanup(server);
            suite.removePlayers();suite.clock(time);GameManager.restore(before,server);
            TrainingMode.setEnabled(training);ModState.setEnabled(mod);
        }
        h.succeed();
    }
    private static void series(ArenaFixtureChecks.Suite suite,ServerPlayer viewer,String rival){
        var server=suite.server;
        MatchRoomChecks.action(suite,viewer,Op.HOST,0,0,"1v1");
        MatchRoomChecks.action(suite,viewer,Op.AI,0,0,"hard,keheng,100,100,100,100");
        MatchRoomChecks.action(suite,viewer,Op.AI,1,0,"hard,"+rival+",100,100,100,100");
        MatchRoomChecks.action(suite,viewer,Op.START,0,0,"");
        suite.check(Duels.active()&&Duels.spectator(viewer.getUUID()),"AI exhibition active "+rival);
        int rounds=0;
        for(int tick=0;Duels.active()&&tick<9000;tick++){
            suite.clock(server.overworld().getGameTime()+1);
            DuelClock.startTick(server);
            KehengTimeFields.clock(server);
            var players=Duels.players();
            boolean fighting=Duels.fighting();
            if(fighting){
                if(Duels.elapsed()==0){
                    suite.check(Duels.publicRoles().equals(java.util.List.of("keheng",rival)),"Actual duel seats");
                    System.out.println("[K-DUEL] "+rival+" build="+PlayerDataProvider.get(players.getFirst()).getSkillLevels());
                }
                for(var p:players)p.level().tickNonPassenger(p);
                PlayerLifecycleSystem.onServerTick(server);
            }
            Duels.tick(server);
            ControlStatusSystem.tick(server);
            CombatImpactFeedback.flush(server);
            if(fighting&&!Duels.fighting()){
                var k=players.getFirst();var t=players.getLast();
                System.out.println("[K-DUEL] vs="+rival+" bout="+(++rounds)+" ticks="+Duels.elapsed()
                        +" hp="+DuelCombat.healthRatio(k)+" rivalHp="+DuelCombat.healthRatio(t)
                        +" damage="+GameManager.get().heroDamageOf(k.getUUID())+" rivalDamage="+GameManager.get().heroDamageOf(t.getUUID()));
            }
        }
        suite.check(rounds>=2&&!Duels.active()&&!AiMatchRuntime.hasSeats(),"Series finished and both sides played: "+rival);
    }
}
