package com.myriad.game.match;

import com.google.gson.JsonObject;
import com.myriad.game.ai.*;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.*;
import com.myriad.network.payload.MatchReportPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.*;

/** An opt-in test-only supplement to the unmodified six-seat runtime report. */
public final class TeamExperiment {
    private TeamExperiment() {}
    private static final Map<String,Experiment.Plan> plans = new LinkedHashMap<>();
    private static final Map<UUID,Row> observations = new LinkedHashMap<>();

    static void begin(List<String> lineup, String mapRun, String builds, long seed, boolean swap) {
        if (System.getProperty("myriad.aiExperiment")==null) return;
        var input = Experiment.input();
        var seats = Experiment.JSON.fromJson(input.get("seats"),Experiment.Plan[].class);
        if (mapRun==null || builds!=null || seats.length!=6 || seed!=input.get("seed").getAsLong()
                || swap!=input.get("swap").getAsBoolean()
                || !Arrays.stream(seats).map(Experiment.Plan::hero).toList().equals(lineup))
            throw new IllegalArgumentException("Invalid team experiment");
        for (var plan:seats) plans.put(plan.hero(),plan);
    }

    static void clear() {
        observations.clear();
        plans.clear();
        ExperimentActions.clear();
    }

    static boolean active() { return !plans.isEmpty(); }

    static AiSeatController create(MatchSeat paired) {
        var plan = Objects.requireNonNull(plans.get(paired.lockedCharacterId()));
        if (paired.difficulty()!=plan.difficulty() || !paired.statAssist().equals(AiStatAssist.NONE))
            throw new IllegalStateException("seat conditions changed");
        AiTacticalBrain brain;
        if (plan.automatic()) brain = (AiTacticalBrain)AiBrainFactory.create(paired);
        else {
            var signals=new AiTeamSignalCoordinator();
            var macro=new AiMacroPlanner(signals);
            var router=new AiHeroCombatRouter(plan.type(),plan.route(),macro,signals);
            long seed=paired.matchId().getLeastSignificantBits() ^ paired.seatIndex()*0x9E3779B97F4A7C15L;
            brain = new AiTacticalBrain(paired,seed).withMacroAdvisor(macro).withHeroPlugin(router);
        }
        var router=(AiHeroCombatRouter)brain.heroPlugin();
        var row=new Row();
        row.hero=plan.hero();
        row.role=AiHeroPool.roleOf(plan.type()).name();
        row.actions=new ExperimentActions(paired.playerId(),router,plan.strategy());
        row.branches=AiBranches.of(router.build()).mask();
        row.route=router.build().buildName();
        row.path=plan.path(false);
        observations.put(paired.playerId(),row);
        return brain;
    }

    private static final class Row {
        String hero, role, route;
        int branches, dangerWindows, recovered, observedTicks;
        ExperimentActions actions;
        com.myriad.character.BuildOrder path;
        Map<String,Object> actual;
        Map<String,Integer> contribution;
        String unlearned, unpurchased;
        int nextPrice;
        List<Map<String,Object>> milestones = new ArrayList<>();
        private transient int lastLevel, lastRank, lastSpec, unspent;
        private transient boolean danger;
    }

    static void sample(AiHeroPlayer bot,long elapsed) {
        var r=observations.get(bot.getUUID());
        if (r==null) return;
        var d=PlayerDataProvider.get(bot);
        if (bot.isSpectator() || !bot.isAlive()) r.danger=false;
        else {
            r.observedTicks++;
            float hp=bot.getHealth()/bot.getMaxHealth();
            if (!r.danger && hp<.3f) { r.danger=true; r.dangerWindows++; }
            if (r.danger && hp>.5f) { r.danger=false; r.recovered++; }
        }
        if (elapsed%10!=1) return;
        int rank=0,spec=0;
        for (String key:com.myriad.character.BuildOrder.ATTRIBUTES) {
            rank+=d.firstGroupAttribute(key);
            spec+=d.specialization(key);
        }
        if (r.lastLevel==d.getLevel() && r.lastRank==rank && r.lastSpec==spec && r.unspent==d.getSkillPoints()) return;
        r.unspent=d.getSkillPoints();
        r.lastLevel=d.getLevel(); r.lastRank=rank; r.lastSpec=spec;
        r.actual=Experiment.actual(bot);
        r.actual.put("tick",elapsed);
        r.milestones.add(r.actual);
    }

    public static void freeze(List<MatchReportPayload.Seat> seats) {
        for (var seat:seats) {
            var row=observations.get(seat.id());
            if (row==null) continue;
            row.contribution=Map.of("healing",seat.healing(),"shielding",seat.shielding(),"control",seat.control(),
                    "building",seat.building(),"camps",seat.camps(),"casts",seat.casts(),
                    "skillDamage",seat.skillDamage(),"basicDamage",seat.basicDamage());
        }
    }

    static void finish(JsonObject report) {
        if (!active()) return;
        var rows=new LinkedHashMap<String,Row>();
        for (var row:observations.values()) {
            if (row.actual==null || row.contribution==null || rows.put(row.hero,row)!=null)
                throw new IllegalStateException("Missing or duplicate contribution "+row.hero);
        }
        if (!rows.keySet().equals(plans.keySet())) throw new IllegalStateException("incomplete roster");
        for (var element : report.getAsJsonArray("seats")) {
            var seat=element.getAsJsonObject();
            var row=rows.get(seat.get("hero").getAsString());
            if (!row.route.equals(seat.get("buildName").getAsString())) throw new IllegalStateException("controller drift");
            if (row.path==null) continue;
            var ranks=seat.getAsJsonObject("attributes");
            var missing=new StringBuilder();
            var seen=new int[6];
            var attributes=com.myriad.character.BuildOrder.ATTRIBUTES;
            int paid=0;
            for (var value:ranks.entrySet()) paid+=value.getValue().getAsInt();
            int end=row.path.purchases().length()+(paid+1)*row.path.cycle().length();
            for (int n=0;n<end;n++) {
                int key=row.path.attributeAt(n);
                var attr=attributes.get(key);
                int rank=ranks.has(attr)?ranks.get(attr).getAsInt():0;
                if (++seen[key]<=rank) continue;
                if (missing.isEmpty()) row.nextPrice=(int)com.myriad.character.FirstGroupGrowth.price(attr,rank);
                missing.append(key);
                if (n>=row.path.purchases().length()) break;
            }
            row.unpurchased=missing.toString();
            row.unlearned=row.path.skills().substring(Math.min(20,seat.get("level").getAsInt()));
        }
        Experiment.result(Map.of("matchId",report.get("matchId").getAsString(), "rows",rows));
    }
}
