package com.myriad.game.match;

import com.myriad.game.GameManager;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.RoomProtocol.*;
import net.minecraft.gametest.framework.GameTestHelper;
import static com.myriad.game.match.MatchRoomChecks.action;
import static com.myriad.network.RoomProtocol.Op.*;

/** Races through production receivers. Invitations grant no authority over the final seat. */
public final class AiLobbyArbitrationChecks {
    private AiLobbyArbitrationChecks() {}
    public static void run(GameTestHelper helper) {
        var s=new ArenaFixtureChecks.Suite(helper.getLevel().getServer());
        try {
            s.install();
            s.command("myriad mod on");
            s.command("myriad arena 3v3");
            var a=s.player(1); var b=s.player(2); var c=s.player(3); var d=s.player(4);
            action(s,a,CREATE,0,0,"5v5");
            s.check(!MatchRooms.waiting(),"closed 5v5 cannot be created");
            s.command("myriad room restrict");
            action(s,a,CREATE,0,0,"3v3");
            s.check(!MatchRooms.waiting(),"UUID access policy denies an unauthorized creator");
            s.command("myriad room allow "+a.getUUID());
            s.command("myriad room allow "+b.getUUID());
            action(s,a,CREATE,0,0,"3v3");
            action(s,a,SIZE,1,1,"");
            action(s,b,INVITE_ALL,-1,-1,"");
            s.check(MatchRooms.view(c).prompts().isEmpty(),"outsider cannot broadcast room invites");
            action(s,a,INVITE,0,0,b.getUUID().toString());
            var invite=MatchRooms.view(b).prompts().getFirst();
            action(s,a,INVITE_ALL,-1,-1,"");
            var cInvite=MatchRooms.view(c).prompts().getFirst();
            var dInvite=MatchRooms.view(d).prompts().getFirst();
            s.check(MatchRooms.view(a).prompts().isEmpty() && MatchRooms.view(b).prompts().equals(java.util.List.of(invite))
                    && cInvite.kind().equals("INVITE") && cInvite.seconds()==30 && cInvite.token()!=dInvite.token()
                    && MatchRooms.occupied()==1,"broadcast skips host and pending invite and reserves no seats");
            action(s,d,ACCEPT,0,0,""+cInvite.token());
            s.check(!MatchRooms.view(d).member() && MatchRooms.view(c).prompts().contains(cInvite),"cannot use another recipient's token");
            action(s,d,DECLINE,0,0,""+dInvite.token());
            action(s,a,INVITE_ALL,-1,-1,"");
            s.check(MatchRooms.view(d).prompts().isEmpty() && MatchRooms.view(c).prompts().contains(cInvite),
                    "ignore is independent and duplicate broadcast does not re-prompt");
            action(s,c,JOIN,-1,0,"");
            action(s,a,INVITE_ALL,-1,-1,"");
            action(s,b,ACCEPT,0,0,""+invite.token());
            s.check(MatchRooms.view(c).member() && !MatchRooms.view(b).member()
                    && MatchRooms.view(b).prompts().isEmpty() && MatchRooms.view(d).prompts().isEmpty(),
                    "public join wins over stale invitation and full room cannot broadcast");
            action(s,a,KICK,1,0,"");
            action(s,a,INVITE_ALL,-1,-1,"");
            s.check(MatchRooms.view(c).prompts().isEmpty(),"broadcast does not undo a targeted kick");
            action(s,c,JOIN,1,0,"");
            s.check(!MatchRooms.view(c).member(),"removed member cannot rejoin immediately");
            action(s,a,INVITE,0,0,c.getUUID().toString());
            action(s,c,JOIN,1,0,"");
            s.check(MatchRooms.view(c).member(),"fresh invite removes exclusion");
            action(s,a,SIZE,3,1,"");
            action(s,b,JOIN,2,0,"");
            action(s,b,READY,1,0,"");
            action(s,c,READY,1,0,"");
            action(s,a,AI,1,0,"hard,chixiao,150,110,75,125");
            action(s,a,MOVE,1,4,"");
            action(s,a,AI,1,0,"normal,chixiao,100,100,100,100");
            var v=MatchRooms.view(a);
            s.check(v.seats().get(1).empty() && v.seats().get(4).bot().assist().xpPercent()==125,
                    "AI configuration follows movement and duplicate pin refused");
            action(s,a,TAKEOVER,0,0,"off");
            action(s,a,FILL,0,0,"normal");
            s.check(MatchRooms.view(a).takeover()==null && MatchRooms.view(a).blocked().isEmpty(),
                    "modifying AI preserves all ready states");
            action(s,d,REPLACE,5,0,"");
            var replacement=MatchRooms.view(a).prompts().getFirst();
            action(s,a,REMOVE,5,0,"");
            action(s,a,ACCEPT,0,0,""+replacement.token());
            s.check(!MatchRooms.view(d).member(),"stale replacement cannot claim a changed seat");
            action(s,c,MOVE,3,0,"");
            var request=MatchRooms.view(a).prompts().getFirst();
            s.check(MatchRooms.view(c).prompts().getFirst().kind().equals("SENT"),"requester can revisit their pending swap");
            s.lobby(a,"refresh","");
            s.clock(s.server.overworld().getGameTime()+100);
            var again=MatchRooms.view(a).prompts().getFirst();
            s.check(request.token()==again.token() && again.seconds()==25,"reopening does not renew request");
            action(s,c,WITHDRAW,0,0,""+request.token());
            action(s,a,ACCEPT,0,0,""+request.token());
            s.check(MatchRooms.view(a).prompts().isEmpty() && a.getUUID().equals(MatchRooms.view(a).seats().getFirst().id()),
                    "withdrawn swap cannot be accepted");
            action(s,a,TRANSFER,2,0,"");
            s.check(!MatchRooms.view(b).host(),"transfer waits for explicit acceptance");
            action(s,b,ACCEPT,0,0,""+MatchRooms.view(b).prompts().getFirst().token());
            s.check(MatchRooms.view(b).host() && !MatchRooms.view(a).self(a.getUUID()).ready(),"previous host unready");
            s.command("myriad room deny "+b.getUUID());
            s.check(MatchRooms.view(a).host(),"revocation transfers to earliest eligible player");
            action(s,a,PREVIEW,0,0,"");
            s.check(!MatchRooms.view(a).shuffle().isEmpty() && MatchRooms.view(c).shuffle().isEmpty(),
                    "private shuffle preview");
            action(s,a,SHUFFLE,0,0,"");
            s.check(!MatchRooms.view(c).self(c.getUUID()).ready(),"shuffle resets player readiness");
            s.command("myriad room close");
            s.command("myriad room open");
            s.lobby(b,"party_invite",c.getUUID().toString());
            s.lobby(c,"party_accept","");
            action(s,a,CREATE,0,0,"3v3");
            action(s,b,JOIN,3,0,"");
            action(s,b,TEAM,-1,0,"");
            s.check(MatchRooms.view(c).self(c.getUUID())!=null && MatchRooms.view(c).seats().get(4).id().equals(c.getUUID()),
                    "remaining party members join atomically on the existing side");
            long now=s.server.overworld().getGameTime();
            s.clock(now+1800);QueueLobby.tick(s.server);
            s.check(MatchRooms.view(a).warning()==30,"90-second room warning");
            s.clock(now+2400);QueueLobby.tick(s.server);
            s.check(!MatchRooms.waiting() && GameManager.get().getPhase()==GameManager.Phase.WAITING,"120-second timeout disbands only the room");

            action(s,a,CREATE,0,0,"1v1");
            var online=java.util.stream.IntStream.range(10,44).mapToObj(s::player).toList();
            action(s,a,INVITE_ALL,-1,-1,"");
            s.check(online.stream().allMatch(p->MatchRooms.view(p).prompts().size()==1),
                    "every eligible player beyond the 32-request seat queue receives a prompt");
            var old=MatchRooms.view(b).prompts().getFirst();
            s.clock(s.server.overworld().getGameTime()+601);
            action(s,b,ACCEPT,0,0,""+old.token());
            s.check(!MatchRooms.view(b).member() && MatchRooms.view(b).prompts().isEmpty(),"expired broadcast cannot join");
            action(s,a,INVITE_ALL,-1,-1,"");
            action(s,b,ACCEPT,0,0,""+MatchRooms.view(b).prompts().getFirst().token());
            s.check(MatchRooms.view(b).member() && !MatchRooms.view(b).self(b.getUUID()).ready()
                    && MatchRooms.view(c).prompts().isEmpty(),"first acceptance fills duel and still requires readiness");

            helper.succeed();
        } catch (Exception error) { throw new IllegalStateException(error); }
        finally {
            QueueLobby.reset(s.server);
            s.removePlayers();
        }
    }
}
