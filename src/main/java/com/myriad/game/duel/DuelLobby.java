package com.myriad.game.duel;

import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.game.lobby.PartyLobby;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.Packets;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Admission adapter for a locked public room, with per-player spectator consent. */
public final class DuelLobby {
    private DuelLobby() {}
    record Ai(String opponent, int difficulty, int damage, int durability) {
        static Ai parse(String action) {
            String[] a = action.split(":", -1);
            if (a.length != 5 || !a[0].equals("ai") || !(a[1].equals("random") || a[1].equals("mirror")
                    || CharacterType.byId(a[1]) != null)) return null;
            try {
                int d = Integer.parseInt(a[2]), out = Integer.parseInt(a[3]), tank = Integer.parseInt(a[4]);
                return d >= 0 && d <= 2 && valid(out) && valid(tank) ? new Ai(a[1], d, out, tank) : null;
            } catch (NumberFormatException ignored) { return null; }
        }
        private static boolean valid(int n) { return n >= 50 && n <= 200 && n % 5 == 0; }
    }
    public static boolean startRoom(MinecraftServer server,List<com.myriad.game.ai.MatchSeat.Spec> specs,boolean open) {
        if (specs.size()!=2 || !DuelArena.verify(server)) return false;
        var a=specs.get(0);
        var b=specs.get(1);
        return Duels.start(server,new Ticket(a.playerId(),b.playerId(),config(b),0,DuelSeries.token(),config(a)),open);
    }
    private static Ai config(com.myriad.game.ai.MatchSeat.Spec spec) {
        if (spec.playerId()!=null) return null;
        return new Ai(spec.pinnedCharacterId().isEmpty()?"random":spec.pinnedCharacterId(),spec.difficulty().ordinal(),
                spec.statAssist().damagePercent(),spec.statAssist().tankinessPercent());
    }
    record Ticket(UUID first, UUID second, Ai ai, long time, long token,Ai blue) {
        Ticket(UUID first, UUID second, Ai ai, long time, long token) { this(first,second,ai,time,token,null); }
        Ai bot(int i) { return i==0 ? blue : ai; }
        int humans() { return (ai==null?1:0) + (blue==null?1:0); }
        boolean contains(UUID id) { return id.equals(first) || id.equals(second); }
        UUID other(UUID id) { return id.equals(first) ? second : first; }
    }
    private static final Map<UUID,DuelView> sent=new HashMap<>();
    public static void clear() { sent.clear(); }
    public static void remove(UUID id) { sent.remove(id); }
    static void handle(ServerPlayer player,long revision,String action) {
        if (action.equals("watch")) Duels.watch(player);
    }
    static void send(ServerPlayer p,boolean force) {
        var server=p.level().getServer();
        boolean watch=MatchSpectators.canObserveDuel(p);
        var view=new DuelView("LOBBY",0,0,0,0,0,24,false,false,1,100,100,false,watch,false,"",
                DuelView.Side.EMPTY,DuelView.Side.EMPTY,!DuelArena.available(server)?"missing":watch?"watchable":
                GameManager.get().getPhase()==GameManager.Phase.WAITING?"free":"busy","",false,"");
        var old=sent.put(p.getUUID(),view);
        if (force || !view.equals(old)) Packets.sendToPlayer(p,view);
    }
}
