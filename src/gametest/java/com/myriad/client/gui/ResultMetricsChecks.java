package com.myriad.client.gui;

import com.myriad.client.ClientAssertions;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.payload.MatchReportPayload.Event;
import com.myriad.network.payload.MatchReportPayload.Kind;
import com.myriad.network.payload.PartyStatePayload.Member;
import com.myriad.network.payload.MatchReportPayload.Seat;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

public final class ResultMetricsChecks {
    public static void verify(ClientAssertions h) {
        var screen = com.myriad.client.ResultArchiveChecks.preview();
        for (var format : ResultCard.Format.values()) {
            var card = screen.card(format,false,true,true,true,1920);
            h.assertTrue(card.rows().size() == (format==ResultCard.Format.TEAM?6:1), "Exact card population");
            h.assertTrue(!card.toString().contains("Fixture_") && !card.toString().contains("S+")
                    && card.rows().stream().allMatch(r -> r.name().isEmpty()), "Default export has no identity or grade");
            var named = screen.card(format,true,false,false,false,3840);
            h.assertTrue(!named.toString().contains("S+") && named.rows().stream().allMatch(r ->
                    r.name().startsWith("Fixture_") && r.awards().isEmpty() && r.kda().isEmpty() && r.stats().isEmpty()),
                    "Including names never opts into other fields");
        }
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
        var source = new Seat(id,0,0,0,0,0,1,75,175,List.of(),List.of());
        var unknown = new Seat(id,-1,-1,-1,-1,-1,-1,-1,-1,List.of(),List.of());
        int basic = ResultMetrics.COMPARISONS.get(1);
        int skill = ResultMetrics.COMPARISONS.get(2);
        h.assertTrue(ResultMetrics.value(ally, source, basic) == 175 && ResultMetrics.value(ally, source, skill) == 75
                && ResultMetrics.COMPARISONS.get(3) == 1, "Hero damage leads to basic and skill damage before damage taken");
        h.assertTrue(ResultMetrics.value(ally, unknown, basic) == -1 && ResultMetrics.value(ally, null, skill) == -1
                && ResultMetrics.value(ally, healer, basic) == 0, "Missing sources and recorded zero remain distinct");
        timeline(h, ally, foe);
    }

    private static void timeline(ClientAssertions h, MatchResultEntry ally, MatchResultEntry foe) {
        var bot = new MatchResultEntry("Bot", "guardian", "luoxia", 10, 1, 0, 0, 900, 50, 25, 0, true, "AI");
        var rows = List.of(bot, ally, foe);
        var kill = new Event(60, Kind.FIRST, 0, 2, List.of(1), -34, 6, "luoxia_sunset_line", -1);
        var text = MatchResultsScreen.eventDetails(rows, kill);
        h.assertTrue(text.getString().contains("X -34") && text.getString().contains("Z 6")
                && field(text, "event.actor").startsWith("[AI] Bot") && field(text, "event.victim").startsWith("C · ")
                && field(text, "assist").startsWith("A · ") && field(text, "event.skill").equals("skill.myriad.luoxia_sunset_line"),
                "Use frozen actor, victim, assist, skill and position");
        var camp = new Event(90, Kind.RESOURCE, 1, -1, List.of(), 12, 9, "monster.myriad.cherry_rift_crab", 86);
        var payout = MatchResultsScreen.eventDetails(rows, camp);
        h.assertTrue(field(payout, "event.camp").equals(camp.source())
                && field(payout, "event.gold").equals("86"), "Use actual killer payout");
        var zero = new Event(91, Kind.RESOURCE, 1, -1, List.of(), 12, 9, camp.source(), 0);
        h.assertTrue(field(MatchResultsScreen.eventDetails(rows, zero), "event.gold").equals("0"), "Preserve paid zero");
        var absent = new Event(92, Kind.RESOURCE, -1, -1, List.of(), 12, 9, "monster.myriad.unknown", -1);
        var partial = MatchResultsScreen.eventDetails(rows, absent);
        h.assertTrue(!partial.getString().contains(absent.source()) && field(partial, "event.gold").equals("—")
                && field(partial, "event.actor").equals("—"), "Never synthesize a source, reward or seat");
        var start = new Event(0, Kind.START, -1, -1, List.of(), 0, 0, "", -1);
        h.assertTrue(MatchResultsScreen.eventDetails(rows, start).getString().isEmpty(), "No false origin for a match boundary");
    }

    // CLIENT_STARTED may precede language application. Inspect the arguments supplied to the client.
    private static String field(Component details, String key) {
        for (var line : details.getSiblings()) {
            if (line.getContents() instanceof TranslatableContents t && t.getKey().equals("screen.myriad.report." + key)) {
                Object value = t.getArgs()[0];
                if (value instanceof Component name && name.getContents() instanceof TranslatableContents tc) return tc.getKey();
                return value.toString();
            }
        }
        throw new AssertionError("Missing report field " + key);
    }

    private static Seat seat(int healing,int shield,int control) {
        return new Seat(UUID.randomUUID(),healing,shield,control,0,0,100,0,0,List.of(),List.of());
    }
}
