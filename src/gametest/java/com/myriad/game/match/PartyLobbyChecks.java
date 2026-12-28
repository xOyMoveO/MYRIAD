package com.myriad.game.match;

import com.myriad.game.GameManager;
import com.myriad.game.lobby.PartyLobby;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.PartyStatePayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

/** Synthetic-server queue transitions through the registered play receivers. */
final class PartyLobbyChecks {
    private PartyLobbyChecks() {}
    static void beforeAdmission(ArenaFixtureChecks.Suite suite) {
        var players = suite.players;
        var first = players.get(0);
        var second = players.get(1);
        var third = players.get(2);
        var last = players.getLast();
        var server = suite.server;
        suite.lobby(third, "party_invite", last.getUUID().toString());
        var card=QueueLobby.partyState(last);
        suite.check(card.inviterId().equals(third.getUUID()) && card.inviteSize()==1 && card.inviteSeconds()==30
                && card.withoutInvitation().invitation()==0 && card.withoutInvitation().inviter().isEmpty(),
                "Private invite identifies current inviter, party and expiry");
        suite.lobby(last,"party_decline","");
        suite.lobby(third,"party_invite",last.getUUID().toString());
        suite.check(QueueLobby.partyState(last).invitation()==0,"Immediate repeat after decline is rate limited");
        suite.lobby(last,"party_invite",third.getUUID().toString());
        suite.lobby(third,"party_accept","");
        suite.lobby(third,"party_disband","");
        suite.check(PartyLobby.grouped(last.getUUID()),"Only the leader can disband");
        suite.lobby(last,"party_disband","");
        suite.check(!PartyLobby.grouped(last.getUUID()) && !PartyLobby.grouped(third.getUUID()),"Disband releases every member");
        suite.lobby(first, "party_invite", second.getUUID().toString());
        long invitation = QueueLobby.partyState(second).invitation();
        suite.check(invitation != 0 && QueueLobby.partyState(third).invitation() == 0, "invite is recipient-only");
        suite.receive(second, new LobbyNetworking.Action("party_accept", "", invitation + 1));
        suite.check(!PartyLobby.grouped(second.getUUID()), "wrong invitation token rejected");
        suite.lobby(second, "party_accept", "");
        suite.lobby(first, "showcase", "rivet");
        var party = QueueLobby.partyState(second);
        suite.check(party.members().size() == 2 && party.members().getFirst().showcase().equals("rivet"),
                "party showcases do not select a gameplay role");
        var prefix = new java.util.ArrayList<java.util.UUID>();
        int capacity = players.size();
        for (int index = 0; index < capacity - 1; index++) prefix.add(new java.util.UUID(7, index));
        prefix.add(first.getUUID());
        prefix.add(second.getUUID());
        prefix.add(third.getUUID());
        suite.check(PartyLobby.matching(prefix, capacity / 2).isEmpty(),
                "a later solo cannot bypass a party that straddles the full-roster boundary");
        prefix.removeFirst();
        var valid = PartyLobby.matching(prefix, capacity / 2);
        suite.check(valid.size() == capacity && !valid.contains(third.getUUID())
                && valid.indexOf(first.getUUID()) / (capacity / 2) == valid.indexOf(second.getUUID()) / (capacity / 2),
                "after a withdrawal the earliest complete prefix stays intact and excludes the next ticket");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            PartyStatePayload.CODEC.encode(buf, party);
            suite.check(PartyStatePayload.CODEC.decode(buf).equals(party) && !buf.isReadable(),
                    "party state codec round-trips all member fields");
        } finally { buf.release(); }
        suite.lobby(second, "party_promote", first.getUUID().toString());
        suite.check(QueueLobby.partyState(first).members().getFirst().leader(), "a member cannot usurp leadership");
        suite.lobby(first, "party_promote", second.getUUID().toString());
        suite.check(QueueLobby.partyState(second).members().get(1).leader(), "leadership transfers on server");
        suite.lobby(first, "party_ready", "on");
        suite.lobby(first, "party_ready", "off");
        suite.lobby(second, "join", "");
        suite.check(QueueLobby.snapshot(first).count() == 0, "unready member prevents group admission");
        suite.lobby(first, "party_ready", "on");
        suite.lobby(first, "join", "");
        suite.check(QueueLobby.snapshot(first).count() == 0, "only the leader can submit a group");
        suite.lobby(second, "join", "");
        suite.check(QueueLobby.snapshot(first).count() == 2 && !QueueLobby.snapshot(first).canPropose()
                && QueueLobby.partyState(first).members().getFirst().ready(),
                "whole party enrolled atomically and never split for a 1v1 proposal");
        for (var member : players.subList(2, players.size())) suite.lobby(member, "join", "");
        long oldOffer = QueueLobby.partyState(first).offer();
        suite.check(oldOffer != 0 && QueueLobby.partyState(last).seconds() == 15,
                "full group roster offers a 15-second confirmation");
        suite.receive(last, new LobbyNetworking.Action("decline_match", first.getUUID().toString(), oldOffer + 1));
        suite.lobby(first, "party_kick", second.getUUID().toString());
        suite.check(QueueLobby.partyState(last).offer() == oldOffer && QueueLobby.partyState(second).members().size() == 2,
                "a stale refusal or a queued leader cannot evict a party member");
        suite.lobby(first, "accept_match", "");
        suite.lobby(first, "accept_match", "");
        suite.check(QueueLobby.partyState(last).accepted() == 1, "repeated confirmation counts once");
        var anonymous=QueueLobby.partyState(first);
        suite.check(Integer.bitCount(anonymous.acceptedMask())==1
                && anonymous.acceptedMask()==QueueLobby.partyState(last).acceptedMask(),
                "One anonymous confirmation stays in the same seat for all recipients");
        suite.lobby(last, "decline_match", first.getUUID().toString());
        var ended=QueueLobby.partyState(first);
        suite.check(ended.endedOffer()==oldOffer && "declined".equals(ended.endReason())
                && ended.acceptedMask()==0, "Failure feedback has a reason without identifying a player");
        suite.check(QueueLobby.snapshot(first).position() == 1 && QueueLobby.snapshot(last).position() == 0
                && QueueLobby.partyState(second).offer() == 0, "declining removes only the declining ticket");
        suite.lobby(last, "join", "");
        suite.receive(first, new LobbyNetworking.Action("accept_match", "", oldOffer));
        suite.check(QueueLobby.partyState(first).accepted() == 0, "stale confirmation cannot accept new roster");
        suite.lobby(first, "accept_match", "");
        long now = server.overworld().getGameTime();
        suite.clock(now + 299);
        QueueLobby.tick(server);
        suite.check(QueueLobby.partyState(first).seconds() == 1, "confirmation valid until the final tick");
        suite.clock(now + 300);
        QueueLobby.tick(server);
        suite.check(QueueLobby.partyState(first).endReason().equals("timeout"),"Timeout and rejection have different notices");
        suite.check(QueueLobby.snapshot(first).position() == 1 && QueueLobby.snapshot(first).count() == 1
                && QueueLobby.snapshot(first).waitedSeconds() >= 15 && !PartyLobby.grouped(first.getUUID()),
                "timeout removes only absent responders, leaving confirmed FIFO time intact");
        suite.lobby(first, "leave", "");
        suite.lobby(first, "party_invite", second.getUUID().toString());
        suite.lobby(second, "party_accept", "");
        suite.lobby(first, "party_invite", third.getUUID().toString());
        suite.lobby(third, "party_accept", "");
        QueueLobby.removeMember(first.getUUID());
        suite.check(QueueLobby.partyState(second).members().getFirst().leader()
                && !PartyLobby.grouped(first.getUUID()), "disconnect removes the old leader and transfers authority");
        suite.lobby(second, "party_kick", third.getUUID().toString());
        suite.check(!PartyLobby.grouped(second.getUUID()) && !PartyLobby.grouped(third.getUUID()),
                "kick dissolves the last two-person party");
        suite.lobby(first, "party_invite", second.getUUID().toString());
        suite.lobby(second, "party_accept", "");
        suite.lobby(second, "party_ready", "on");
        suite.lobby(first, "join", "");
        for (var member : players.subList(2, players.size())) suite.lobby(member, "join", "");
        for (var member : players) suite.lobby(member, "accept_match", "");
        var manager = GameManager.get();
        suite.check(manager.getPhase() == GameManager.Phase.PICKING
                && manager.factionOf(first) == manager.factionOf(second), "admitted party remains on one side");
        suite.lobby(first, "preselect", "rivet");
        suite.lobby(first, "show_pick", "rivet");
        var enemy = suite.opponent(first);
        suite.check(QueueLobby.snapshot(second).preselected().isEmpty()
                        && QueueLobby.snapshot(second).seats().stream().anyMatch(s -> s.shownRole().equals("rivet"))
                        && QueueLobby.snapshot(enemy).seats().stream().allMatch(s -> s.shownRole().isEmpty()),
                "private preselection stays private and highlights are never sent to enemies");
        suite.lobby(first, "show_pick", "");
        suite.check(QueueLobby.snapshot(second).seats().stream().allMatch(s -> s.shownRole().isEmpty()),
                "withdrawn highlights immediately disappear");
        manager.resetToLobby(server, true);
        QueueLobby.reset(server);
    }
}
