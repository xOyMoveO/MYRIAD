package com.myriad.client.gui;

import com.myriad.client.ClientAssertions;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.payload.PartyStatePayload.Member;
import com.myriad.network.payload.MatchReportPayload.Seat;
import java.util.List;
import java.util.UUID;

public final class ResultMetricsChecks {
    public static void verify(ClientAssertions h) {
        var id = UUID.randomUUID();
        var captain = new Member(id,"A","",true,false);
        var ready = new Member(UUID.randomUUID(),"B","",false,true);
        var waiting = new Member(ready.id(),"B","",false,false);
        var party = List.of(captain,ready);
        h.assertTrue(MatchResultsScreen.acceptsParty(true,6,List.of(),id),"Solo rematch should remain available");
        h.assertTrue(!MatchResultsScreen.acceptsParty(true,6,party,id),"Party cannot request an AI rematch");
        h.assertTrue(MatchResultsScreen.acceptsParty(false,6,party,id),"Ready captain may submit");
        h.assertTrue(!MatchResultsScreen.acceptsParty(false,6,party,ready.id()),"Only captain may submit");
        h.assertTrue(!MatchResultsScreen.acceptsParty(false,6,List.of(captain,waiting),id),"Missing readiness");
        h.assertTrue(!MatchResultsScreen.acceptsParty(false,2,party,id),"Oversized party");
        var ally = new MatchResultEntry("A","guardian","qingluo",10,1,0,2,4500,250,500,20000);
        var mate = new MatchResultEntry("B","guardian","rivet",11,5,0,1,4500,750,1500,0);
        var foe = new MatchResultEntry("C","destruction","hanze",12,4,2,0,5000,10000,500,0);
        var rows = List.of(ally,mate,foe);
        Seat healer = seat(500,1000,5);
        Seat guard = seat(0,1000,3);
        var top = ResultMetrics.top(rows,List.of(healer,guard,seat(9000,9000,99)),0);
        h.assertTrue(top.size()==3 && top.getFirst().metric()==2 && top.getFirst().share()==1,
                "Healing should lead a support's own team");
        h.assertTrue(top.get(1).metric()==4 && top.get(2).metric()==3, "Compare team shares and use stable ties");
        h.assertTrue(top.stream().noneMatch(t->t.metric()==7 || t.metric()==9),"Do not count incoming heals or casts");
        var missing = ResultMetrics.top(List.of(ally,mate),List.of(healer,seat(-1,0,0)),0);
        h.assertTrue(missing.stream().noneMatch(t->t.metric()==2),"Incomplete team totals cannot be ranked");
        h.assertTrue(ResultMetrics.top(rows,List.of(),0).isEmpty(),"No invented metrics for an absent report");
        h.assertTrue(ResultMetrics.top(rows,List.of(healer,guard,guard),-1).isEmpty(),"No highlights without MVP");
    }

    private static Seat seat(int healing,int shield,int control) {
        return new Seat(UUID.randomUUID(),healing,shield,control,0,0,100,0,0,List.of(),List.of());
    }
}
