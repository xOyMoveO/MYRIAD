package com.myriad.game.lobby;

import com.myriad.character.CharacterType;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.arena.MatchArena;
import com.myriad.network.RoomProtocol.*;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** One server-thread aggregate. Never owns a live arena, hero entity, or active match clock. */
final class WaitingRoom {
    static final int INVITE_TICKS = 600;
    static final class Member {
        final UUID id;
        final String name;
        final Bot bot;
        long consent = MatchRooms.next(), last, offline;
        boolean ready, away, watch;
        Member(ServerPlayer p,long now) {
            id = p.getUUID(); name = p.getGameProfile().name(); last = now; bot = null;
        }
        Member(Bot preset) { id = null; name = "AI"; bot = preset; ready = true; }
        void reset() { if (bot == null) { ready = false; consent = MatchRooms.next(); } }
        Seat view(long now) {
            return new Seat(id,name,bot,ready,seconds(offline,now),away,consent,watch);
        }
    }
    static int seconds(long deadline,long now) { return (int)Math.max(0,(deadline-now+19)/20); }
    record Offer(long token, Op kind, UUID sender, int from, int to, Set<UUID> pending, long deadline, Member source, Member target) {}
    record Invitation(long token, long deadline, boolean ignored) {}
    // One independent reply per recipient. A full server must not exhaust the seat-request queue.
    final Map<UUID,Invitation> invitations = new HashMap<>();
    final long id = MatchRooms.next();
    final boolean duel;
    final Map<UUID,Member> members = new LinkedHashMap<>();
    final Map<UUID,Long> excluded = new HashMap<>();
    final Map<Long,Offer> offers = new LinkedHashMap<>();
    Member owner;
    Member[] seats, preview;
    boolean cloud, versus, open=true, realmfall;
    String realmfallWorld = "";
    long revision;
    String event = "";
    Bot takeover;

    WaitingRoom(ServerPlayer creator,boolean duel,boolean cloud,boolean outside,long now) {
        this.duel = duel;
        this.cloud = !duel && cloud;
        owner = new Member(creator,now);
        owner.ready = true;
        members.put(owner.id,owner);
        seats = new Member[duel ? 2 : 6];
        if (!outside) seats[0] = owner;
        if (!duel) takeover = Bot.NORMAL;
        changed("create");
    }
    int index(UUID id) {
        for (int i=0;i<seats.length;i++) if (seats[i]!=null && id.equals(seats[i].id)) return i;
        return -1;
    }
    boolean valid(int i) { return i>=0 && i<seats.length; }
    boolean full() { return !Arrays.asList(seats).contains(null); }
    boolean host(UUID who) { return who.equals(owner.id); }
    int side() { return seats.length/2; }
    int count(int team,boolean humans) {
        int n=0;
        for (int i=team*side();i<(team+1)*side();i++)
            if (seats[i]!=null && (!humans || seats[i].bot==null)) n++;
        return n;
    }
    void reset() { members.values().forEach(Member::reset); }
    void changed(String why) {
        revision = MatchRooms.next();
        event = why;
        if (!versus && count(0,true)>0 && count(1,true)>0) {
            versus = true;
            reset();
            event = "versus";
        }
        owner.ready = true;
        preview = null;
        if (full()) invitations.clear();
        offers.values().removeIf(o -> {
            // A seat request stays valid when another player readies or the host edits an unrelated bot.
            if (!Set.of("ai","takeover","watch").contains(why)) return true;
            return !valid(o.from) || seats[o.from]!=o.source || o.kind==Op.MOVE && (!valid(o.to) || seats[o.to]!=o.target);
        });
    }
    void transfer(Member next) {
        if (index(owner.id)<0) members.remove(owner.id);
        owner.reset();
        invitations.clear();
        owner = next;
        changed("transfer");
    }
    void remove(UUID id) {
        int i=index(id);
        if (i>=0) seats[i]=null;
        members.remove(id);
        changed("leave");
    }
    String join(MinecraftServer server,UUID actor,boolean party,int slot,long now) {
        var ids = party ? PartyLobby.team(actor) : List.of(actor);
        if (ids.isEmpty()) return "leader";
        int team = valid(slot) ? slot/side() : -1;
        List<Member> add = new ArrayList<>();
        for (UUID id:ids) {
            var p=server.getPlayerList().getPlayer(id);
            if (!MatchRooms.eligible(p) || excluded.getOrDefault(id,0L)>now) return "unavailable";
            if (members.containsKey(id)) {
                int i=index(id);
                if (!party || i<0 || team>=0 && team!=i/side()) return "split";
                team=i/side();
            } else add.add(new Member(p,now));
        }
        if (add.isEmpty()) return "changed";
        if (team<0) {
            team = count(0,true)<=count(1,true) ? 0 : 1;
            if (side()-count(team,false)<add.size()) team=1-team;
        }
        if (side()-count(team,false)<add.size() || slot!=-1 && (!valid(slot) || seats[slot]!=null))
            return party ? "split" : "full";
        for (Member m:add) {
            if (slot<0) {
                slot=team*side();
                while (seats[slot]!=null) slot++;
            }
            seats[slot]=m;
            members.put(m.id,m);
            invitations.remove(m.id);
            offers.values().removeIf(o->o.pending.contains(m.id));
            slot=-1;
        }
        changed("join");
        return "";
    }
    String resize(int n,boolean confirm) {
        if (duel || n<1 || n>3 || n==side()) return "invalid";
        Member[] next = new Member[n*2];
        for (int t=0;t<2;t++) {
            if (count(t,true)>n) return t==0 ? "blue" : "red";
            if (count(t,false)>n && !confirm) return "confirm";
            int remaining=count(t,true), pos=n*t;
            for (int i=t*side();i<(t+1)*side();i++) {
                var m=seats[i];
                if (m==null) continue;
                if (m.bot==null) remaining--;
                else if (pos+remaining>=(t+1)*n) continue;
                next[pos++]=m;
            }
        }
        seats=next; reset(); changed("size"); return "";
    }
    static Bot parse(String raw,boolean duel) {
        try {
            String[] v=raw.split(",",-1);
            if (v.length!=6 || AiDifficulty.byId(v[0])==null) return null;
            if (!v[1].isEmpty() && !(duel && v[1].equals("mirror")) && CharacterType.byId(v[1])==null) return null;
            var a=new AiStatAssist(Integer.parseInt(v[2]),Integer.parseInt(v[3]),
                    Integer.parseInt(v[4]),Integer.parseInt(v[5]));
            if (duel && (a.incomePercent()!=100 || a.xpPercent()!=100)) return null;
            return new Bot(AiDifficulty.byId(v[0]),v[1],a);
        } catch (IllegalArgumentException e) { return null; }
    }
    String preset(String encoded) {
        String[] values=encoded.split(";",-1);
        if (values.length!=seats.length+1) return "invalid";
        Bot next=parse(values[0],false);
        if (!values[0].equals("off") && (next==null || !next.hero().isEmpty() || duel)) return "invalid";
        var copy=seats.clone();
        var pinned=new HashSet<String>();
        for (int i=0;i<seats.length;i++) {
            if (seats[i]!=null && seats[i].id!=null) continue;
            if (values[i+1].equals("-")) { copy[i]=null; continue; }
            Bot b=parse(values[i+1],duel);
            if (b==null) return "invalid";
            if (!duel && !b.hero().isEmpty() && !pinned.add(b.hero())) return "duplicate";
            copy[i]=new Member(b);
        }
        takeover=next; seats=copy; changed("ai"); return "";
    }
    String ai(RoomRequest r) {
        int i=r.from();
        switch (r.op()) {
            case TAKEOVER -> {
                if (duel) return "invalid";
                Bot b=parse(r.value(),false);
                if (!r.value().equals("off") && (b==null || !b.hero().isEmpty())) return "invalid";
                takeover=b;
            }
            case AI, REMOVE -> {
                if (!valid(i) || seats[i]!=null && seats[i].bot==null) return "changed";
                if (r.op()==Op.REMOVE) seats[i]=null;
                else {
                    Bot bot=parse(r.value(),duel);
                    if (bot==null) return "invalid";
                    if (!duel && !bot.hero().isEmpty()) for (int k=0;k<seats.length;k++)
                        if (k!=i && seats[k]!=null && seats[k].bot!=null && seats[k].bot.hero().equals(bot.hero()))
                            return "duplicate";
                    seats[i]=new Member(bot);
                }
            }
            case FILL, UNIFY -> {
                var level=AiDifficulty.byId(r.value());
                if (level==null || full() && r.op()==Op.FILL) return "invalid";
                boolean applied=false;
                for (int k=0;k<seats.length;k++) {
                    if (seats[k]==null) seats[k]=new Member(Bot.NORMAL.reset(level));
                    else if (r.op()==Op.UNIFY && seats[k].bot!=null) seats[k]=new Member(seats[k].bot.reset(level));
                    else continue;
                    applied=true;
                }
                if (!applied) return "noai";
            }
            default -> { return "invalid"; }
        }
        changed(r.op()==Op.TAKEOVER ? "takeover" : "ai"); return "";
    }
    // Enumerate at most 20 partitions. Human balance dominates party cohesion.
    void shuffle() {
        var list=Arrays.asList(seats.clone());
        Collections.shuffle(list);
        int best=Integer.MAX_VALUE;
        for (int mask=0;mask<1<<seats.length;mask++) {
            if (Integer.bitCount(mask)!=side()) continue;
            int diff=0, split=0;
            List<Member> left=new ArrayList<>(),right=new ArrayList<>();
            for (int i=0;i<list.size();i++) {
                var m=list.get(i);
                boolean blue=(mask & (1<<i))!=0;
                (blue?left:right).add(m);
                if (m==null || m.id==null) continue;
                diff+=blue?1:-1;
                for (Member other:blue?right:left)
                    if (other!=null && PartyLobby.together(m.id,other.id)) split++;
            }
            int score=Math.abs(diff)*100+split;
            if (score<best) {
                left.addAll(right); preview=left.toArray(Member[]::new); best=score;
            }
        }
    }
    String swap(int a,int b) {
        if (!valid(a) || !valid(b) || a==b || seats[a]==null) return "changed";
        if (seats[a]!=owner) seats[a].reset();
        if (seats[b]!=null && seats[b]!=owner) seats[b].reset();
        Member m=seats[a]; seats[a]=seats[b]; seats[b]=m;
        changed("move"); return "";
    }
    private String invite(ServerPlayer target,long now,boolean direct) {
        if (!MatchRooms.eligible(target)) return "unavailable";
        UUID id=target.getUUID();
        if (members.containsKey(id) || !direct && excluded.getOrDefault(id,0L)>now) return "unavailable";
        var existing=invitations.get(id);
        if (existing!=null && existing.deadline>now && (!direct || !existing.ignored)) return "alreadyInvited";
        if (direct) excluded.remove(id);
        invitations.put(id,new Invitation(MatchRooms.next(),now+INVITE_TICKS,false));
        return "";
    }
    String inviteAll(MinecraftServer server,long now) {
        if (full()) return "full";
        int count=0;
        for (var target:server.getPlayerList().getPlayers()) {
            if (invite(target,now,false).isEmpty()) count++;
        }
        return count==0?"noInvitees":"";
    }
    String offer(ServerPlayer p,RoomRequest r,long now) {
        int a=r.from(), b=r.to();
        UUID self=p.getUUID();
        var pending=new HashSet<UUID>();
        switch (r.op()) {
            case MOVE -> {
                if (!valid(a) || !valid(b) || a==b || seats[a]==null) return "changed";
                if (!host(self) && (!self.equals(seats[a].id) || seats[b]!=null && seats[b].bot!=null)) return "denied";
                for (int i:new int[]{a,b}) if (seats[i]!=null && seats[i].id!=null
                        && !self.equals(seats[i].id)) pending.add(seats[i].id);
                if (pending.isEmpty()) return swap(a,b);
            }
            case TRANSFER -> {
                if (!host(self) || !valid(a) || seats[a]==null || seats[a].id==null || seats[a]==owner
                        || !MatchRooms.canCreate(p.level().getServer().getPlayerList().getPlayer(seats[a].id))) return "denied";
                pending.add(seats[a].id);
            }
            case REPLACE -> {
                if (!full() || members.containsKey(self) || !valid(a) || seats[a].bot==null ||
                        excluded.getOrDefault(self,0L)>now) return "denied";
                pending.add(owner.id);
            }
            case INVITE -> {
                if (!host(self)) return "denied";
                if (full()) return "full";
                UUID target;
                try { target=UUID.fromString(r.value()); } catch (IllegalArgumentException e) { return "invalid"; }
                return invite(p.level().getServer().getPlayerList().getPlayer(target),now,true);
            }
            default -> { return "invalid"; }
        }
        if (offers.size()>=32 || offers.values().stream().anyMatch(o -> o.sender.equals(self)
                && o.kind==r.op() && !Collections.disjoint(o.pending,pending))) return "pending";
        long token=MatchRooms.next();
        offers.put(token,new Offer(token,r.op(),self,a,b,pending,now+600,valid(a)?seats[a]:null,valid(b)?seats[b]:null));
        return "";
    }
    String answer(ServerPlayer actor,RoomRequest r,long now) {
        long token;
        try { token=Long.parseLong(r.value()); } catch(NumberFormatException e) { return "invalid"; }
        UUID id=actor.getUUID();
        var invitation=invitations.get(id);
        if (invitation!=null && invitation.token==token) {
            if (invitation.ignored || invitation.deadline<=now) return "expired";
            if (r.op()==Op.WITHDRAW) return "denied";
            if (r.op()==Op.DECLINE) {
                // Repeat broadcasts must respect an ignore for the rest of this invitation window.
                invitations.put(id,new Invitation(token,invitation.deadline,true));
                return "";
            }
            invitations.remove(id);
            var server=actor.level().getServer();
            if (!MatchRooms.eligible(server.getPlayerList().getPlayer(owner.id))) return "unavailable";
            return join(server,id,false,-1,now);
        }
        var o=offers.get(token);
        if (o==null || o.deadline<=now) return "expired";
        if (r.op()==Op.WITHDRAW) {
            if (!o.sender.equals(actor.getUUID())) return "denied";
            offers.remove(token);
            return "";
        }
        if (!o.pending.remove(actor.getUUID())) return "expired";
        if (r.op()==Op.DECLINE) { offers.remove(token); return ""; }
        if (!o.pending.isEmpty()) return "";
        offers.remove(token);
        var server=actor.level().getServer();
        var sender=server.getPlayerList().getPlayer(o.sender);
        if (!MatchRooms.eligible(sender)) return "unavailable";
        switch (o.kind) {
            case TRANSFER -> {
                if (!MatchRooms.canCreate(actor)) return "denied";
                transfer(members.get(actor.getUUID()));
            }
            case REPLACE -> {
                if (members.containsKey(o.sender) || excluded.getOrDefault(o.sender,0L)>now) return "changed";
                var m=new Member(sender,now); seats[o.from]=m; members.put(m.id,m); changed("join");
            }
            case MOVE -> { return swap(o.from,o.to); }
            default -> { return "invalid"; }
        }
        return "";
    }
}
