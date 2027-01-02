package com.myriad.game.lobby;

import com.myriad.Myriad;
import com.myriad.game.*;
import com.myriad.game.ai.*;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.duel.*;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.Packets;
import com.myriad.network.RoomProtocol.*;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

/** Sole public admission path for arena and lane matches. All writes run on the server thread. */
public final class MatchRooms {
    private MatchRooms() {}
    private static long serial=System.currentTimeMillis();
    private static WaitingRoom room;
    private static RoomPolicy policy;
    private static DuelRematch duelRematch;
    private static MinecraftServer world;
    private static boolean unreadable;
    private static final Map<UUID,Long> requests=new HashMap<>();
    private static final Map<UUID,View> sent=new HashMap<>();
    private static final Map<UUID,WaitingRoom> previous=new HashMap<>();
    static long next() { return ++serial; }
    public static void clear() {
        room=null; world=null; policy=null; duelRematch=null; requests.clear(); sent.clear(); previous.clear();
    }
    private static void load(MinecraftServer server) {
        if (world==server) return;
        clear(); world=server;
        policy=RoomPolicy.load(server);
        unreadable=policy==null;
        if (unreadable) { policy=new RoomPolicy(); policy.restricted=true; }
    }
    public static boolean waiting() { return room!=null; }
    public static int occupied() {
        return room==null ? 0 : room.count(0,false)+room.count(1,false);
    }
    public static int capacity() { return room==null?6:room.seats.length; }
    public static boolean admin(ServerPlayer p) {
        return p!=null && (p.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)
                || p.level().getServer().isSingleplayerOwner(p.nameAndId()));
    }
    static boolean canCreate(ServerPlayer p) { return eligible(p) && policy.create(p); }
    static boolean eligible(ServerPlayer p) {
        return p!=null && !(p instanceof AiHeroPlayer) && ModState.isActiveFor(p) && p.isAlive()
                && !GameManager.get().isParticipant(p.getUUID()) && !Duels.participant(p.getUUID())
                && !com.myriad.game.intro.Trial.owns(p);
    }
    private static boolean busy() { return GameManager.get().getPhase()!=GameManager.Phase.WAITING || Duels.active(); }
    private static void revoke(MinecraftServer server) {
        if (room==null) return;
        var owner=server.getPlayerList().getPlayer(room.owner.id);
        if (owner!=null && policy.create(owner) && (room.index(room.owner.id)>=0 || policy.organize(owner))) return;
        for (var m:room.members.values()) {
            if (m!=room.owner && canCreate(server.getPlayerList().getPlayer(m.id))) { room.transfer(m); return; }
        }
        room=null;
    }
    public static String manage(MinecraftServer server,String actor,String args) {
        load(server);
        String result=adminAction(server,args.split(" "));
        Myriad.LOGGER.info("[room] actor={} action={} result={}",actor,args,result.isEmpty()?"OK":result);
        broadcast(server);
        return result;
    }
    private static String adminAction(MinecraftServer server,String[] args) {
        if (args.length==0) return "invalid";
        String op=args[0];
        if (op.equals("status")) return (room==null?"—":room.owner.name+" "+room.members.keySet()+" / "+room.excluded)
                +" | "+policy.restricted+" "+policy.creators+" / "+policy.organizers;
        if (op.equals("close")) { room=null; return ""; }
        if (op.equals("end")) {
            if (GameManager.get()==null || !ModState.isEnabled()) return "unavailable";
            if (Duels.active()) Duels.abort(server);
            else GameManager.get().finishNoFaultEnd("room.myriad.end");
            return "";
        }
        UUID target=null;
        if (args.length>1) {
            try { target=UUID.fromString(args[1]); }
            catch (IllegalArgumentException bad) {
                var p=server.getPlayerList().getPlayerByName(args[1]);
                if (p==null) return "unavailable";
                target=p.getUUID();
            }
        }
        if (op.equals("appoint") || op.equals("kick")) {
            if (room==null || target==null || !room.members.containsKey(target) || room.host(target)) return "invalid";
            if (op.equals("kick")) kick(target,server.overworld().getGameTime());
            else if (canCreate(server.getPlayerList().getPlayer(target))) room.transfer(room.members.get(target));
            else return "denied";
            return "";
        }
        if (unreadable) return "save";
        var backup=RoomPolicy.load(server);
        if (backup==null) return "save";
        boolean check=false;
        switch (op) {
            case "restrict","open" -> {
                policy.restricted=op.equals("restrict");
                check=room!=null && policy.restricted && !policy.creators.contains(room.owner.id);
            }
            case "allow","deny","grant","revoke" -> {
                if (target==null) return "invalid";
                var list=op.equals("allow") || op.equals("deny") ? policy.creators : policy.organizers;
                if (op.equals("allow") || op.equals("grant")) list.add(target);
                else {
                    list.remove(target);
                    check=room!=null && room.host(target) && (op.equals("deny") ? policy.restricted : room.index(target)<0);
                }
            }
            default -> { return "invalid"; }
        }
        if (!policy.save(server)) { policy=backup; return "save"; }
        if (check) revoke(server);
        return "";
    }
    private static void kick(UUID target,long now) {
        Myriad.LOGGER.info("[room] host={} removed={} at={}",room.owner.id,target,now);
        room.remove(target); room.excluded.put(target,now+1200);
    }
    static void exit(UUID id) {
        if (room==null || !room.members.containsKey(id)) return;
        if (room.host(id)) room=null;
        else room.remove(id);
    }
    static void disconnect(ServerPlayer p) {
        UUID id=p.getUUID(); requests.remove(id); sent.remove(id);
        if (duelRematch!=null) duelRematch.withdraw(id);
        if (room==null) return;
        var m=room.members.get(id);
        if (m==null) return;
        m.offline=p.level().getServer().overworld().getGameTime()+600;
        m.reset(); room.changed("offline");
    }
    static void tick(MinecraftServer server,long now) {
        load(server);
        if (room!=null) {
            if (room.owner.offline==0) {
                var host=server.getPlayerList().getPlayer(room.owner.id);
                if (host!=null && (!policy.create(host) || room.index(room.owner.id)<0 && !policy.organize(host))) revoke(server);
            }
        }
        if (room!=null) {
            room.offers.values().removeIf(o->o.deadline()<=now);
            room.invitations.values().removeIf(i->i.deadline()<=now);
            for (var m:List.copyOf(room.members.values())) {
                ServerPlayer p=server.getPlayerList().getPlayer(m.id);
                if (m.offline!=0) {
                    if (now>=m.offline) exit(m.id);
                    else if (eligible(p)) { m.offline=0; m.last=now; room.changed("online"); }
                } else if (p==null || !ModState.isActiveFor(p)) exit(m.id);
                else if (!m.away && now-m.last>=2400) {
                    if (room.host(m.id)) room=null;
                    else { m.away=true; m.reset(); room.changed("away"); }
                }
                if (room==null) break;
            }
        }
        if (now%10==0) broadcast(server);
    }
    public static void activity(ServerPlayer p) {
        if (room==null) return;
        var m=room.members.get(p.getUUID());
        if (m!=null && m.offline==0) {
            m.last=p.level().getServer().overworld().getGameTime();
            if (m.away) { m.away=false; room.changed("online"); }
        }
    }
    public static String handle(ServerPlayer player, RoomRequest r) {
        MinecraftServer server=player.level().getServer();
        UUID id=player.getUUID();
        if (server.getPlayerList().getPlayer(id)!=player || !ModState.isActiveFor(player)
                || com.myriad.game.intro.Trial.owns(player)) return "denied";
        load(server);
        if (r.op()==Op.INPUT || r.op()==Op.WAKE || r.op()==Op.LOADED) {
            if (r.op()==Op.INPUT) activity(player);
            MatchControl.input(player,r);
            return "";
        }
        boolean duplicate=r.id()<=requests.getOrDefault(id,0L);
        if (!duplicate) requests.put(id,r.id());
        String result=duplicate ? "changed" : apply(player,r,server,server.overworld().getGameTime());
        if (!duplicate && r.op()!=Op.REFRESH) activity(player);
        send(player,r.id(),result);
        if (result.isEmpty() && r.op()!=Op.REFRESH) broadcast(server);
        return result;
    }
    private static String apply(ServerPlayer p,RoomRequest r,MinecraftServer server,long now) {
        UUID id=p.getUUID();
        if (r.op()==Op.REFRESH) return "";
        if (r.op()==Op.ADMIN && (r.value().length()>64 || !r.value().matches("[a-z]+( [a-zA-Z0-9_-]{1,36})?"))) return "invalid";
        // Live PvP result buttons from two connections may both have seen no room. Match by
        // the completed series, not the global room revision, without touching a different room.
        if (r.op()==Op.DUEL_REMATCH) return duelReplay(server,p,r,now);
        if (r.room()!=(room==null?0:room.id)) return "changed";
        // A restricted sender can request, but cannot create a room in the recipient's name.
        // The invitation token is scoped to the other seat, including when no room exists yet.
        if ((r.op()==Op.ACCEPT || r.op()==Op.DECLINE) && duelRematch!=null) {
            long token=duelRematch.inviteFor(id,now);
            if (token!=0 && Long.toString(token).equals(r.value())) {
                if (!eligible(p)) return "unavailable";
                if (r.op()==Op.DECLINE) { duelRematch.withdraw(duelRematch.opponent(id)); return ""; }
                if (!policy.create(p) || !eligible(server.getPlayerList().getPlayer(duelRematch.opponent(id)))) return "unavailable";
                return duelReplay(server,p,new RoomRequest(r.id(),0,0,Op.DUEL_REMATCH,1,-1,duelRematch.result.toString()),now);
            }
        }
        if (r.op()==Op.ADMIN) {
            if (!admin(p) || room!=null && room.revision!=r.revision() || r.value().equals("status")
                    || r.value().equals("end")) return "denied";
            return manage(server,p.getGameProfile().name(),r.value());
        }
        if (!eligible(p)) return "unavailable";
        if (room==null) {
            if (!policy.create(p)) return "denied";
            if (r.op()==Op.REMATCH) return replay(server,p,now);
            boolean outside=r.op()==Op.HOST;
            if (outside && !policy.organize(p) || !outside && r.op()!=Op.CREATE && r.op()!=Op.CREATE_TEAM) return "denied";
            if (!Set.of("1v1","3v3").contains(r.value())) return "invalid";
            var draft=new WaitingRoom(p,r.value().equals("1v1"),MatchArena.paired()?policy.cloud:MatchArena.cloudforge(),outside,now);
            if (r.op()==Op.CREATE_TEAM && PartyLobby.grouped(id)) {
                String result=draft.join(server,id,true,-1,now);
                if (!result.isEmpty()) return result;
            }
            if (duelRematch!=null) duelRematch.roomTaken();
            room=draft; return "";
        }
        var self=room.members.get(id);
        if (r.op()==Op.READY) {
            if (self==null || room.host(id) || self.offline!=0 || r.revision()!=self.consent) return "changed";
            self.ready=r.from()==1; self.away=false; self.consent=next(); room.revision=next(); room.event="ready";
            return "";
        }
        if (r.op()==Op.ACCEPT && duelRematch!=null) {
            var invite=room.invitations.get(id);
            if (invite!=null && duelRematch.seatInvite(room.id,id,invite.token()) && Long.toString(invite.token()).equals(r.value())) {
                if (invite.ignored() || invite.deadline()<=now) return "expired";
                return duelReplay(server,p,new RoomRequest(r.id(),0,0,Op.DUEL_REMATCH,1,-1,duelRematch.result.toString()),now);
            }
        }
        if (r.op()==Op.ACCEPT || r.op()==Op.DECLINE || r.op()==Op.WITHDRAW) return room.answer(p,r,now);
        if (r.revision()!=room.revision) return "changed";
        switch (r.op()) {
            case JOIN,TEAM -> { return room.join(server,id,r.op()==Op.TEAM,r.from(),now); }
            case LEAVE -> { exit(id); return ""; }
            case WATCH -> {
                if (!room.duel) {
                    if (!room.host(id) || room.count(0,true)+room.count(1,true)==0) return "denied";
                    room.open=!room.open; room.changed("watch"); return "";
                }
                if (self==null || room.index(id)<0) return "denied";
                self.watch=!self.watch; room.revision=next(); return "";
            }
            case MOVE,TRANSFER,REPLACE,INVITE -> { return room.offer(p,r,now); }
            default -> { if (!room.host(id) || !policy.create(p)) return "denied"; }
        }
        switch (r.op()) {
            case INVITE_ALL -> { return room.inviteAll(server,now); }
            case MAP -> {
                if (room.duel || !MatchArena.paired() || room.cloud==(r.from()==1)) return "map";
                room.cloud=r.from()==1; room.reset(); room.changed("map");
            }
            case REALMFALL -> {
                if (room.duel) return "invalid";
                if (r.from() == 2) {
                    if (!room.realmfall || com.myriad.game.realm.RealmWorldChoice.parse(r.value()) == null) return "invalid";
                    if (room.realmfallWorld.equals(r.value())) return "";
                    room.realmfallWorld = r.value();
                    room.reset();
                    room.changed("realmfall");
                } else {
                    boolean next = r.from() >= 0 ? r.from() == 1 : !room.realmfall;
                    if (room.realmfall == next) return "";
                    room.realmfall = next;
                    if (!next) room.realmfallWorld = "";
                    room.reset();
                    room.changed("realmfall");
                }
            }
            case SIZE -> { return room.resize(r.from(),r.to()==1); }
            case PRESET -> { return room.preset(r.value()); }
            case AI,REMOVE,FILL,UNIFY,TAKEOVER -> { return room.ai(r); }
            case KICK -> {
                if (!room.valid(r.from())) return "invalid";
                var m=room.seats[r.from()];
                if (m==null || m.bot!=null || m==room.owner) return "denied";
                kick(m.id,now);
            }
            case PREVIEW -> { room.shuffle(); room.revision=next(); }
            case SHUFFLE -> {
                if (room.preview==null) return "changed";
                room.seats=room.preview; room.reset(); room.changed("shuffle");
            }
            case START -> { return start(server,p,now); }
            default -> { return "invalid"; }
        }
        return "";
    }
    private static String replay(MinecraftServer server,ServerPlayer p,long now) {
        var old=previous.get(p.getUUID());
        if (old==null || old.index(p.getUUID())<0 && !policy.organize(p)) return "denied";
        if (duelRematch!=null) duelRematch.roomTaken();
        room=new WaitingRoom(p,old.duel,old.cloud,old.index(p.getUUID())<0,now);
        room.seats=new WaitingRoom.Member[old.seats.length];
        room.takeover=old.takeover; room.open=old.open;
        room.realmfall=!old.duel && old.realmfall;
        room.realmfallWorld=room.realmfall ? old.realmfallWorld : "";
        for (int i=0;i<old.seats.length;i++) {
            var m=old.seats[i];
            if (m==old.owner) room.seats[i]=room.owner;
            else if (m.bot!=null) room.seats[i]=new WaitingRoom.Member(m.bot);
            else room.offer(p,new RoomRequest(0,0,0,Op.INVITE,0,0,m.id.toString()),now);
        }
        return "";
    }
    public static void duelFinished(UUID id) {
        if (duelRematch!=null) duelRematch.finish(id);
    }
    private static String duelReplay(MinecraftServer server,ServerPlayer p,RoomRequest request,long now) {
        var ticket=duelRematch;
        UUID id=p.getUUID();
        if (ticket==null || !ticket.allows(id,request.value()) || !eligible(p)) return "expired";
        if (request.from()==0) {
            ticket.withdraw(id);
            // A cancel sent just after the vote can cross the other player's confirmation.
            if (room!=null && ticket.owns(room.id) && room.members.containsKey(id)) exit(id);
            return "";
        }
        if (request.from()!=1) return "invalid";
        var peer=server.getPlayerList().getPlayer(ticket.opponent(id));
        if (room!=null) {
            if (!ticket.owns(room.id)) return "changed";
            if (room.members.containsKey(id)) {
                if (room.host(id) && !room.full() && policy.create(p) && eligible(peer)
                        && ticket.waiting(peer.getUUID(),now)) {
                    ticket.withdraw(peer.getUUID());
                    return joinReady(server,peer.getUUID(),now);
                }
                return ""; // duplicate clicks must not override a subsequent manual unready
            }
            if (peer==null || !room.host(peer.getUUID()) || !eligible(peer) || !policy.create(peer)
                    || room.owner.offline!=0) return "unavailable";
            var invite=room.invitations.get(id);
            if (invite==null || invite.ignored() || invite.deadline()<=now) {
                if (room.full() || room.excluded.getOrDefault(id,0L)>now) return "unavailable";
                // The old invitation is not consent. A fresh click asks the owner to confirm again.
                ticket.waitForHost(id,now,WaitingRoom.INVITE_TICKS,next());
                return "";
            }
            return joinReady(server,id,now);
        }
        if (ticket.bound()) return "expired"; // cancelled/disbanded room; never resurrect it
        if (!policy.create(p)) {
            if (!canCreate(peer)) return "denied";
            ticket.waitForHost(id,now,WaitingRoom.INVITE_TICKS,next());
            return "";
        }
        // Server receipt order selects the first *permitted* creator. Never make a non-voter a member.
        boolean peerVoted=peer!=null && eligible(peer) && ticket.waiting(peer.getUUID(),now);
        room=new WaitingRoom(p,true,false,false,now);
        ticket.bind(room.id);
        if (peerVoted) return joinReady(server,peer.getUUID(),now);
        if (eligible(peer) && room.offer(p,new RoomRequest(0,0,0,Op.INVITE,0,0,peer.getUUID().toString()),now).isEmpty())
            ticket.seatInvite(room.invitations.get(peer.getUUID()).token());
        return "";
    }
    private static String joinReady(MinecraftServer server,UUID id,long now) {
        String error=room.join(server,id,false,-1,now);
        if (!error.isEmpty()) return error;
        duelRematch.withdraw(id);
        var member=room.members.get(id);
        member.ready=true;
        member.consent=next();
        room.changed("ready");
        return "";
    }
    private static String blocked(MinecraftServer server) {
        if (busy()) return "busy";
        if (room.owner.offline>0) return "offline";
        if (!room.full()) return "empty";
        if (room.duel ? !DuelArena.available(server) : MatchArena.active()!=MatchArena.Mode.DUEL
                || !MatchArena.paired() && room.cloud!=MatchArena.cloudforge()) return "map";
        for (var m:room.members.values()) {
            if (m.offline>0 || !eligible(server.getPlayerList().getPlayer(m.id))) return "offline";
            if (!m.ready) return "waiting";
        }
        return "";
    }
    private static String start(MinecraftServer server,ServerPlayer host,long now) {
        String reason=blocked(server);
        if (!reason.isEmpty()) return reason;
        var draft=room;
        boolean external=draft.index(host.getUUID())<0;
        if (external && !policy.organize(host)) return "denied";
        boolean before=MatchArena.cloudforge();
        boolean started=false;
        var gm=GameManager.get();
        try {
            if (!draft.duel && before!=draft.cloud && !MatchArena.switchLane(server,draft.cloud)) return "map";
            if (!draft.duel && (!MatchArena.refreshReadiness(server) || !AiLobbyManager.isAiRouteReady(server))) return "map";
            List<ServerPlayer> players=new ArrayList<>();
            List<MatchSeat.Spec> seats=new ArrayList<>();
            boolean open=true;
            for (int i=0;i<draft.seats.length;i++) {
                var m=draft.seats[i];
                if (m.id!=null) {
                    var player=server.getPlayerList().getPlayer(m.id);
                    if (MatchSpectators.watching(player)) MatchSpectators.leave(player);
                    players.add(player);
                    open &= m.watch;
                }
                seats.add(new MatchSeat.Spec(m.bot==null?ParticipantType.HUMAN:ParticipantType.AI,m.id,"",
                        i<draft.side()?Faction.GUARDIAN:Faction.DESTRUCTION,
                        m.bot==null?null:m.bot.difficulty(),m.bot==null?AiStatAssist.NONE:m.bot.assist(),
                        m.bot==null?"":m.bot.hero()));
            }
            boolean ok=draft.duel ? DuelLobby.startRoom(server,seats,open)
                    : gm.startSeatedMatch(server,players,seats,draft.realmfall,draft.realmfallWorld);
            if (!ok) return "failed";
            if (!draft.duel) MatchControl.begin(server,draft.takeover,players.isEmpty() || draft.open,external?host.getUUID():null);
            if (external && (open || !draft.duel || admin(host))) {
                if (TrainingGround.isTraining(host)) TrainingGround.leave(host);
                boolean watching=draft.duel?Duels.watch(host):players.isEmpty() && MatchSpectators.enterExhibition(host);
                if (players.isEmpty() && !watching) return "failed";
            }
            started=true;
            if (!draft.duel && !unreadable) { policy.cloud=draft.cloud; policy.save(server); }
            duelRematch=draft.duel && players.size()==2
                    ? new DuelRematch(Duels.matchId(),players.get(0).getUUID(),players.get(1).getUUID()) : null;
            previous.put(host.getUUID(),draft);
            room=null;
            QueueLobby.notifyLobbyChanged();
            return "";
        } catch (RuntimeException e) {
            Myriad.LOGGER.error("Room {} could not start",draft.id,e); return "failed";
        } finally {
            if (!started) {
                if (Duels.active()) Duels.abort(server);
                if (gm.getPhase()!=GameManager.Phase.WAITING) gm.resetToLobby(server,true);
                if (MatchArena.cloudforge()!=before) MatchArena.switchLane(server,before);
            }
        }
    }
    public static View view(ServerPlayer p) {
        var server=p.level().getServer();
        load(server);
        long now=server.overworld().getGameTime();
        UUID id=p.getUUID();
        var r=room;
        var m=r==null?null:r.members.get(id);
        var seats=new ArrayList<Seat>();
        var prompts=new ArrayList<Prompt>();
        var shuffle=new ArrayList<String>();
        int warning=0;
        if (r!=null && eligible(p)) {
            for (var s:r.seats) seats.add(s==null?new Seat(null,"",null,false,0,false,0,false):s.view(now));
            if (r.host(id) && r.preview!=null)
                for (var s:r.preview) shuffle.add(s==null?"—":s.name);
            var invitation=r.invitations.get(id);
            if (invitation!=null && !invitation.ignored() && invitation.deadline()>now && server.getPlayerList().getPlayer(r.owner.id)!=null)
                prompts.add(new Prompt(invitation.token(),duelRematch!=null && duelRematch.seatInvite(r.id,id,invitation.token())
                        ? "DUEL_JOIN" : Op.INVITE.name(),r.owner.name,0,0,WaitingRoom.seconds(invitation.deadline(),now),r.owner.id));
            for (var o:r.offers.values()) if (o.pending().contains(id) && o.deadline()>now) {
                var from=server.getPlayerList().getPlayer(o.sender());
                if (from!=null) prompts.add(new Prompt(o.token(),o.kind().name(),from.getGameProfile().name(),
                        o.from(),o.to(),WaitingRoom.seconds(o.deadline(),now)));
            }
            for (var o:r.offers.values()) if (o.kind()==Op.MOVE && id.equals(o.sender()) && o.deadline()>now) {
                var names=o.pending().stream().map(r.members::get).filter(Objects::nonNull)
                        .map(member->member.name).sorted().toList();
                prompts.add(new Prompt(o.token(),"SENT",String.join("、",names),o.from(),o.to(),
                        WaitingRoom.seconds(o.deadline(),now)));
            }
            if (m!=null && !m.away && now-m.last>=1800) warning=WaitingRoom.seconds(m.last+2400,now);
        } else r=null;
        if (duelRematch!=null && canCreate(p) && (room==null || duelRematch.owns(room.id) && room.host(id) && !room.full())) {
            long token=duelRematch.inviteFor(id,now);
            if (token!=0) {
                var sender=server.getPlayerList().getPlayer(duelRematch.opponent(id));
                if (eligible(sender)) prompts.add(new Prompt(token,room==null?"DUEL_HOST":"DUEL_CONFIRM",sender.getGameProfile().name(),
                        0,0,duelRematch.seconds(now),sender.getUUID()));
            }
        }
        return new View(r==null?0:r.id,r==null?0:r.revision,r!=null && r.duel,r!=null && r.cloud,MatchArena.paired(),
                r==null?null:r.owner.id,r==null?"":r.owner.name,r!=null && r.host(id),m!=null,
                canCreate(p),policy.organize(p),admin(p),admin(p)&&policy.restricted,r==null || r.open || r.count(0,true)+r.count(1,true)==0,busy(),r==null?"":blocked(server),
                r==null?"":r.event,seats,prompts,shuffle,r==null?null:r.takeover,warning,
                r==null?0:WaitingRoom.seconds(r.owner.offline,now),GameManager.get().canPass(id),GameManager.get().passedOnce(id),
                previous.containsKey(id),MatchControl.view(id),observed(p),
                r!=null && !r.duel && r.realmfall, r!=null && !r.duel && r.realmfall ? r.realmfallWorld : "",
                duelRematch!=null && (duelRematch.waiting(id,now) || prompts.stream().anyMatch(Prompt::duelInvitation) || r!=null && m!=null && duelRematch.owns(r.id)
                        && duelRematch.opponent(id)!=null) ? duelRematch.result : null);
    }
    // Free cameras see controller changes, never the participant scoreboard, fog data or coordinates.
    private static List<Observed> observed(ServerPlayer player) {
        if (!MatchControl.active() || !MatchSpectators.watching(player)) return List.of();
        var gm=GameManager.get();
        return gm.queuePickOrder().stream().filter(MatchControl::taken)
                .map(id->new Observed(id,gm.queueName(id),MatchControl.tag(id,false))).toList();
    }
    static void send(ServerPlayer p,long reply,String error) {
        if (!ModState.isActiveFor(p) || p instanceof AiHeroPlayer || GameManager.get()==null) return;
        View view=view(p);
        sent.put(p.getUUID(),view);
        Packets.sendToPlayer(p,new RoomState(next(),reply,error,view));
    }
    public static void sync(ServerPlayer p) { send(p,0,""); }
    private static void broadcast(MinecraftServer server) {
        if (GameManager.get()==null) return;
        for (var p:server.getPlayerList().getPlayers()) {
            if (!ModState.isActiveFor(p) || p instanceof AiHeroPlayer) continue;
            var v=view(p);
            if (!v.equals(sent.put(p.getUUID(),v))) Packets.sendToPlayer(p,new RoomState(next(),0,"",v));
        }
    }
}
