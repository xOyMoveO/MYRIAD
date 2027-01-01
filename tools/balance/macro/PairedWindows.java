import com.myriad.game.ai.macro.ObjectiveTiming;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.ai.macro.JointPlanner.*;
import java.util.List;
import java.util.SplittableRandom;
import static com.myriad.game.ai.macro.JointPlanner.Job.*;

/** Differential fixtures, no game classes. Replays actual completion times independently of the ranker. */
public final class PairedWindows {
    static Bid bid(Job job, String site, int walk, int work, int back, double prize) {
        return new Bid(job, site, walk, 0, work, back, 2000, prize, 0, 1, false);
    }
    static final Bid LANE = bid(LINE,"wave",0,0,0,0);
    static final List<Bid> HOLD = List.of(LANE);

    static List<Bid> plan(Window w, List<Bid> first, List<Bid> second, List<Bid> third) {
        var r = JointPlanner.solve(w, List.of(first, second, third), 8, JointPlanner.RULES);
        require(r.feasible() <= 216 && r.reviewed() <= 8, "work bound");
        return r.winner().orders();
    }

    static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    // A deliberately concentrated reference, never used by the game. Pay only completed
    // work, once. Charge the observed seat receipts lost at this event, not the planner score.
    record Outcome(int collected, int late, int duplicates, int unguarded, double net) {}
    static Outcome replay(List<Bid> orders, int contact, int required, int travel, int clear, int back, double gold) {
        int trips = (int) orders.stream().filter(b -> b.job() == CAMP).count();
        int late = travel + clear + back > contact ? trips : 0;
        int paid = trips > 0 ? 1 : 0;
        int unguarded = Math.max(0, required - (orders.size() - late));
        return new Outcome(paid, late, trips - paid, unguarded, paid * gold - late * 104 - unguarded * 210);
    }

    public static void main(String[] args) {
        var contact = new Engagement(0, 45, 1, 400, List.of(999, 999, 999));
        var split = new Window(290, 400, 95, 150, 100, 0, 0, 0, 1, .25, contact);
        var escape = bid(FALL_BACK, "relief", 50, 15, 50, 0);
        var quickCover = new Bid(COVER, "relief", 20, 0, 0, 15, 45, 0, 5, 1, false);
        var delayed = new Bid(COVER, "relief", 55, 0, 0, 15, 45, 0, 5, 1, false);
        var harvest = bid(CAMP, "gate", 50, 40, 80, 40);
        var holder = List.of(LANE, escape);
        var assisted = plan(split, holder, List.of(LANE, quickCover, harvest), HOLD);
        require(assisted.contains(quickCover) && !assisted.contains(escape), "timely cover can hold the front");
        var alone = plan(split, holder, List.of(LANE, delayed, harvest), HOLD);
        require(alone.contains(escape) && alone.contains(harvest), "wave return is too late for contact");
        var together = new Engagement(0, 45, 1, 400, List.of(999, 12, 999));
        var held = new Window(290, 400, 95, 150, 100, 0, 0, 0, 1, .25, together);
        var defend = plan(held, holder, List.of(LANE, harvest), HOLD);
        require(!defend.contains(escape) && !defend.contains(harvest),
                "the player already covering the fight matters even before the wave");
        require(ObjectiveTiming.deferral(90, 80, 800) > ObjectiveTiming.deferral(230, 80, 800)
                        && ObjectiveTiming.deferral(90, 240, 800) == 0,
                "a crossing is worth protecting only if we can still take the camp");
        require(ObjectiveTiming.firstStop(450, 800, 100) > ObjectiveTiming.firstStop(850, 800, 100),
                "the first income arrives before a more distant spawn");
        var escort = new Assault(120, 1.5, 300);
        var togetherNow = List.of(LANE, LANE, harvest);
        var lateLine = bid(LINE, "wave", 160, 0, 0, 0);
        require(escort.gain(togetherNow, 1, 0) > 0
                && escort.gain(List.of(LANE, lateLine, harvest), 1, 0) == 0,
                "a real wave can convert with two timely allies, not with two late arrivals");
        var raceWindow = new Window(300, 800, 70, 120, 180, 0, 0, 0, 1, .25);
        var safe = bid(CAMP, "safe", 30, 35, 20, 125);
        for (int eta : new int[]{45, 160}) {
            var contested = bid(CAMP, "front", eta, 30, 40, 95 * ObjectiveTiming.pickupMultiplier(.8, eta + 30, 135, 75));
            var result = plan(raceWindow, List.of(LANE, safe, contested), HOLD, HOLD);
            require(result.contains(contested) == (eta < 100), "race changes the best pickup");
        }
        require(ObjectiveTiming.pickupMultiplier(0, 30, 90, 80) == 1, "no clue has no denial premium");
        require(ObjectiveTiming.canPress(3, 1, 1, 3, 1) && !ObjectiveTiming.canPress(2, 1, 1, 3, 1)
                && !ObjectiveTiming.canPress(3, 1, 0, 3, 1), "count arrivals and conservatively account for missing defenders");
        var next = new Bid(CAMP, "hares", 35, 35, 0, 40, 2000, 180, 0, 1, false, 1, "fox");
        var fox = bid(CAMP, "fox", 20, 15, 25, 65);
        var stop = bid(SECURE, "fox", 12, 25, 20, 240);
        var secondContest = bid(SECURE, "other", 12, 25, 20, 210);
        var race = new Window(260, 800, 100, 150, 160, 0, 0, 0, 1, .25);
        var reserved = plan(race, List.of(LANE, next), List.of(LANE, fox), HOLD);
        require(reserved.contains(next) && !reserved.contains(fox), "adjacent receipt double-counted");
        var patrol = plan(race, List.of(LANE, stop), List.of(LANE, secondContest), List.of(LANE, next));
        require(patrol.stream().filter(b -> b.job() == SECURE).count() == 1
                && !(patrol.contains(stop) && patrol.contains(next)), "one interceptor, no duplicate income");
        var light = new Window(0, 800, 70, 150, 148, 0, 0, 0, 1.65, .25);
        var heavy = new Window(0, 800, 70, 150, 930, 0, 0, 0, 3, .25);
        var choice = List.of(LANE, next);
        require(plan(light, HOLD, HOLD, choice).contains(next) && !plan(heavy, HOLD, HOLD, choice).contains(next),
                "the same clear beats light outer chip but not critical pressure");
        var rng = new SplittableRandom(371);
        int total = 0, left = 0, late = 0, stacked = 0, unsafe = 0, duplicate = 0, baselineMiss = 0;
        double regret = 0;
        var concentrated = List.of(LANE, LANE, LANE);
        for (int i = 0; i < 480; i++) {
            int travel = rng.nextInt(50, 151);
            int clear = rng.nextInt(40, 101);
            int back = rng.nextInt(65, 165);
            int end = travel + clear + back;
            var clearWindow = new Window(end + 140,800,104,152,210,0,0,0,2,.25);
            var costly = new Window(end - 135,800,104,152,210,0,0,0,2,.25);
            var danger = new Window(0,800,104,152,930,0,0,0,3,.25);
            double gold = i % 2 == 0 ? 45 + 192*.22 : 48 + 202*.22;
            var wild = bid(CAMP, "edge", travel, clear, back, gold);
            var menu = List.of(LANE, wild);
            var p = plan(clearWindow, menu, menu, menu);
            var base = replay(concentrated, clearWindow.contact(), 2, travel, clear, back, gold);
            var open = replay(p, clearWindow.contact(), 2, travel, clear, back, gold);
            var bad = replay(plan(costly, menu, menu, menu), costly.contact(), 2, travel, clear, back, gold);
            var urgent = replay(plan(danger, menu, menu, menu), 0, 3, travel, clear, back, gold);
            if (base.net < gold) baselineMiss++;
            if (open.collected == 0) stacked++;
            if (open.collected == 1 && open.late == 0) left++;
            duplicate += open.duplicates + bad.duplicates + urgent.duplicates;
            late += bad.late;
            unsafe += urgent.unguarded;
            regret += gold - open.net + Math.max(0, -bad.net) + Math.max(0, -urgent.net);
            total++;
        }
        System.out.printf("pairs=%d concentrated_missed=%d joint_missed=%d timely=%d late=%d duplicate=%d unsafe=%d%n",
                total,baselineMiss,stacked,left,late,duplicate,unsafe);
        System.out.printf("one-wave opportunity loss=%.2f%n", regret);
        require(regret < 2000 && baselineMiss == total, "observed one-wave loss");
        require(left > 460 && late < 15 && unsafe == 0 && duplicate == 0, "window reversal");
        var wave = new Window(300,800,80,150,480,0,0,0,2,.25);
        var crab = bid(CRAB,"island",30,280,100,440);
        var side = bid(CAMP,"jade",45,120,45,252);
        var assignments = plan(wave,List.of(crab,LANE), List.of(crab, LANE),List.of(crab,side,LANE));
        require(assignments.contains(side) && assignments.contains(crab), "capture once then substitute");
        var push = bid(PUSH,"core",0,80,0,0);
        var attack = new Window(0,800,80,150,0,0,0,3000,3,.25);
        require(plan(attack,List.of(push,LANE),List.of(push,LANE),List.of(push,side,LANE))
                .stream().allMatch(b -> b.job()==PUSH), "all three needed to finish");
        var delayedDefense = new Bid(DEFEND,"outer",130,0,0,0,240,0,0,1,false);
        var damaged = new Window(0,800,83,105,470,0,0,0,2,.25);
        var nearby = bid(CAMP,"ridge",20,110,120,95);
        require(plan(damaged,HOLD,List.of(LANE,nearby,delayedDefense), List.of(LANE,nearby,delayedDefense))
                .contains(nearby), "two other heroes provide adequate cover");
        var solo = JointPlanner.solve(damaged, List.of(List.of(delayedDefense,nearby)), 8, JointPlanner.RULES);
        require(solo.winner().orders().contains(delayedDefense), "late for farm can still save outer");
        var raid = new Bid(RAID,"enemy",30,0,80,70,400,180,82,1,false);
        var guard = bid(AMBUSH,"exit",15,0,50,0);
        require(plan(wave, HOLD, List.of(LANE,raid),List.of(LANE,guard)).contains(guard)
                && !plan(wave,HOLD,HOLD,List.of(LANE,guard)).contains(guard), "cover a real raid only");
        var help = bid(HELP,"hero",10,0,60,0);
        var rescue = new Window(300,800,80,150,480,0,300,0,2,.25);
        require(plan(rescue,HOLD,List.of(help,LANE),List.of(help,side,LANE)).equals(List.of(LANE,help,side)),
                "a single rescue and a distinct journey");
        var box = new Bid(SUPPLY,"west",180,0,100,50,280,100,0,1,false);
        require(!plan(wave,HOLD,HOLD,List.of(LANE,box)).contains(box), "expires before award");
        var other = bid(CAMP,"scout",30,80,45,92);
        var opening = new Window(650,800,90,145,0,0,0,0,1,.25);
        require(plan(opening,HOLD,List.of(side,LANE),List.of(LANE,other)).equals(List.of(LANE,side,other)),
                "two separate trips before wave");
        require(plan(attack,HOLD,HOLD,List.of(new Bid(CAMP,"empty",0,0,100,100,900,0,0,1,false),LANE))
                .getLast().job()==LINE, "no travel reward");
        require(JointPlanner.solve(wave,List.of(List.of(LANE,side)),4,f -> Double.NaN)
                .winner().score() == JointPlanner.solve(wave,List.of(List.of(LANE,side)),4,JointPlanner.RULES)
                .winner().score(), "non-finite value");
        System.out.println("joint crab / take two camps / compulsory siege / guarded raid / rescue / empty / channel / value fallback passed");
    }
}
