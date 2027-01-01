package com.myriad.game.ai.macro;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * World-free, deterministic search. Times are relative ticks on the same released clock.
 * A bid is a journey through the first useful action and back to the next responsibility.
 * Site keys are public locations, never entities or aim points.
 */
public final class JointPlanner {
    private JointPlanner() {}

    public enum Job {
        LINE, CAMP, SECURE, EXCHANGE, RAID, CRAB, DEFEND, PUSH, HELP, AMBUSH, INTERCEPT, SUPPLY, RECOVER, FALL_BACK, COVER;

        public boolean timeSensitive() {
            return this == CAMP || this == SECURE || this == EXCHANGE || this == FALL_BACK || this == COVER;
        }
    }

    public record Bid(Job job, String site, int travel, int ready, int work, int back, int cutoff,
                      double reward, double risk, double contribution, boolean retained, double share, String neighbour) {
        public Bid(Job job, String site, int travel, int ready, int work, int back, int cutoff,
                   double reward, double risk, double contribution, boolean retained, double share) {
            this(job, site, travel, ready, work, back, cutoff, reward, risk, contribution, retained, share, null);
        }

        public Bid(Job job, String site, int travel, int ready, int work, int back, int cutoff,
                   double reward, double risk, double contribution, boolean retained) {
            this(job, site, travel, ready, work, back, cutoff, reward, risk, contribution, retained, 1);
        }

        public Bid withShare(double weight) {
            return new Bid(job, site, travel, ready, work, back, cutoff, reward, risk, contribution, retained, weight, neighbour);
        }

        public Bid {
            Objects.requireNonNull(job);
            Objects.requireNonNull(site);
            if (neighbour != null && (site.equals(neighbour) || job != Job.CAMP && job != Job.EXCHANGE))
                throw new IllegalArgumentException("invalid follow-up camp");
            if (travel < 0 || ready < 0 || work < 0 || back < 0 || share < 0 || share > 1
                    || !Double.isFinite(reward + risk + contribution + share))
                throw new IllegalArgumentException("invalid bid");
        }

        public boolean onLine() { return job == Job.LINE || job == Job.DEFEND || job == Job.PUSH; }
        public double finish(double pace) { return Math.max(travel * pace, ready) + work * pace; }
        public boolean feasible() { return finish(1) < cutoff; }
    }

    /** A separate, shorter horizon for a local fight. The threatened seat
     * and the list of potential arrivals use the order of this team's menus.
     * Only physically close teammates who stay on this front, or explicit
     * cover orders completing in time, can reduce the exposure. */
    public record Engagement(int seat, int deadline, int needed, double loss, List<Integer> onFront) {
        public Engagement {
            onFront = List.copyOf(onFront);
            if (seat < 0 || seat >= onFront.size() || deadline < 1 || needed < 1
                    || loss < 0 || !Double.isFinite(loss)) throw new IllegalArgumentException("bad engagement");
        }

        double exposure(List<Bid> orders, double pace) {
            if (orders.get(seat).job == Job.FALL_BACK) return loss * .12;
            int arrived = 0;
            for (int i = 0; i < orders.size(); i++) {
                if (i == seat) continue;
                var b = orders.get(i);
                if (b.job == Job.COVER && b.finish(pace) < deadline
                        || b.onLine() && onFront.get(i) * pace < deadline) arrived++;
            }
            return loss * Math.max(0, needed - arrived) / needed;
        }
    }

    /** How much of the approaching friendly wave can be converted before
     * a visible detached defender can get back? No bonus for a lone late arrival. */
    public record Assault(int until, double defenders, double value) {
        public Assault {
            if (until < 1 || defenders < 0 || value < 0 || !Double.isFinite(defenders + value))
                throw new IllegalArgumentException("invalid wave attack");
        }

        public double gain(List<Bid> orders, double pace, double present) {
            double force = present;
            for (var b : orders) {
                if (!b.onLine() && b.job() != Job.CAMP && b.job() != Job.SECURE) continue;
                double arrival = b.onLine() ? b.travel * pace : b.finish(pace) + b.back * pace;
                force += b.contribution * Math.clamp((until - arrival) / 30, 0, 1);
            }
            return value * Math.clamp(force - Math.max(1, defenders), 0, 1);
        }
    }

    /** First and following wave, marginal share, loss from an uncovered front and common objectives. */
    public record Window(int contact, int period, double share, double capture, double incoming,
                         double externalCover, double fight, double siege, double contest, double riskWeight,
                         Engagement engagement, Assault assault) {
        public Window(int contact, int period, double share, double capture, double incoming,
                      double externalCover, double fight, double siege, double contest, double riskWeight,
                      Engagement engagement) {
            this(contact, period, share, capture, incoming, externalCover, fight, siege, contest, riskWeight, engagement, null);
        }

        public Window(int contact, int period, double share, double capture, double incoming,
                      double externalCover, double fight, double siege, double contest, double riskWeight) {
            this(contact, period, share, capture, incoming, externalCover, fight, siege, contest, riskWeight, null);
        }

        public Window {
            if (period <= 0 || contact < 0) throw new IllegalArgumentException("invalid wave clock");
        }
    }

    /** Only these aggregates cross the scorer and optional data boundary. No seat or world identity. */
    public record Features(double income, double missed, double exposed, double fight, double siege,
                           double neutral, double risk, double switching) {}

    @FunctionalInterface
    public interface Value {
        double estimate(Features f);
    }

    public static final Value RULES = f -> f.income - f.missed - f.exposed + f.fight + f.siege
            + f.neutral - f.risk - f.switching;

    public record Plan(List<Bid> orders, Features features, double score) {
        public Plan { orders = List.copyOf(orders); }
    }
    public record Result(Plan winner, Plan alternative, int feasible, int reviewed) {}

    private static final Comparator<Plan> BEST = Comparator.comparingDouble(Plan::score).reversed();
    private static final int MAX_BIDS = 6;

    /** Protect the incumbent and the best alternative that changes who can catch the wave. */
    public static Result solve(Window w, List<List<Bid>> menus, int samples, Value value) {
        return solve(w, menus, samples, value, new int[]{-1, -1, -1});
    }

    /** A flank with a designated AI anchor needs that teammate on the front in the same plan.
     * An external anchor was already checked in the released snapshot. */
    public static Result solve(Window w, List<List<Bid>> menus, int samples, Value value, int[] anchors) {
        if (anchors.length < menus.size()) throw new IllegalArgumentException("missing anchor slots");
        if (menus.isEmpty() || menus.size() > 3 || samples < 1 || samples > 12)
            throw new IllegalArgumentException("one to three seats, one to twelve scenarios");
        if (w.engagement != null && w.engagement.onFront.size() != menus.size())
            throw new IllegalArgumentException("missing contact arrival");
        var bounded = new ArrayList<List<Bid>>(menus.size());
        for (var menu : menus) {
            if (menu.size() == 1 && menu.getFirst().feasible()) {
                bounded.add(menu);
                continue;
            }
            var ranked = menu.stream().filter(Bid::feasible).sorted(Comparator
                    .comparingDouble((Bid b) -> quick(w, b)).reversed()
                    .thenComparing(Bid::job).thenComparing(Bid::site)).toList();
            var keep = new ArrayList<Bid>(MAX_BIDS);
            for (var b : ranked) if (b.onLine() || b.retained || b.job == Job.FALL_BACK || b.job == Job.COVER || b.job == Job.RECOVER || b.job == Job.HELP || b.job == Job.SECURE || b.job == Job.AMBUSH || b.job == Job.INTERCEPT || b.job == Job.RAID)
                add(keep, b);
            // Preserve the best one-seat replacement even behind several cooperative combat bids.
            for (var b : ranked) if (!b.onLine() && b.job != Job.CRAB) { add(keep, b); break; }
            for (var b : ranked) add(keep, b);
            bounded.add(keep);
        }
        var all = new ArrayList<Plan>();
        combine(w, bounded, new Bid[menus.size()], 0, all, value, anchors);
        if (all.isEmpty()) throw new IllegalArgumentException("no feasible allocation");
        all.sort(BEST);
        int limit = samples <= 3 ? 4 : 8;
        var shortlist = new ArrayList<>(all.subList(0, Math.min(all.size(), limit / 2)));
        var first = all.getFirst().orders;
        for (int i = 0; i < first.size(); ++i) {
            for (var p : all) {
                if (p.orders.get(i).onLine() != first.get(i).onLine()) {
                    if (!shortlist.contains(p) && shortlist.size() < limit) shortlist.add(p);
                    break;
                }
            }
        }
        for (var p : all) {
            if (shortlist.size() == limit) break;
            if (!shortlist.contains(p)) shortlist.add(p);
        }
        var finals = new ArrayList<Plan>(shortlist.size());
        for (var p : shortlist) {
            double sum = 0;
            double[] scores = new double[samples];
            for (int j = 0; j < samples; ++j) {
                // Shared time quantiles: a slow approach also delays escape and reinforcement.
                double q = (j + .5) / samples;
                double pace = q < .2 ? .9 : q >= .7 ? 1 + (q - .7) : 1;
                // The deterministic scorer already priced pace 1. Adjacent identical
                // quantiles have the same value but retain their full sample weight.
                if (pace == 1) scores[j] = p.score;
                else if (pace == .9 && j > 0) scores[j] = scores[j - 1];
                else scores[j] = checked(value, project(w, p.orders, pace));
                sum += scores[j];
            }
            java.util.Arrays.sort(scores);
            int tail = Math.max(1, (samples + 3) / 4);
            double worst = 0;
            for (int j = 0; j < tail; ++j) worst += scores[j];
            double mean = sum / samples;
            finals.add(new Plan(p.orders, p.features, mean - w.riskWeight * (mean - worst / tail)));
        }
        finals.sort(BEST);
        return new Result(finals.getFirst(), finals.size() > 1 ? finals.get(1) : null, all.size(), finals.size());
    }

    private static double checked(Value value, Features f) {
        double estimate = value.estimate(f);
        return Double.isFinite(estimate) ? estimate : RULES.estimate(f);
    }

    private static void add(List<Bid> keep, Bid b) {
        if (keep.size() < MAX_BIDS && !keep.contains(b)) keep.add(b);
    }

    private static double quick(Window w, Bid b) {
        double late = Math.max(0, b.finish(1) + b.back - w.contact);
        return b.reward - b.risk + (b.retained ? 12 : 0)
                - w.share * b.share * Math.min(2, late / w.period) - b.travel * .035;
    }

    private static void combine(Window w, List<List<Bid>> menus, Bid[] at, int index, List<Plan> out, Value value, int[] anchors) {
        if (index == menus.size()) {
            boolean raid = false, guard = false;
            for (Bid b : at) {
                raid |= b.job == Job.RAID;
                guard |= b.job == Job.AMBUSH;
            }
            // The proposed lookout has no independent payoff without a raider.
            if (guard && !raid) return;
            for (int i = 0; i < at.length; ++i) {
                if (at[i].job != Job.INTERCEPT) continue;
                int mate = anchors[i];
                if (mate >= at.length || mate >= 0 && !at[mate].onLine()) return;
            }
            if (raid) for (Bid b : at) if (b.job != Job.RAID && b.job != Job.AMBUSH && !b.onLine()) return;
            var orders = List.of(at);
            var f = project(w, orders, 1);
            out.add(new Plan(orders, f, checked(value, f)));
            return;
        }
        outer: for (var b : menus.get(index)) {
            for (int i = 0; i < index; ++i) {
                // An anticipated second clear may not also pay a different seat.
                if (b.neighbour != null && (b.neighbour.equals(at[i].site) || b.neighbour.equals(at[i].neighbour))
                        || b.site.equals(at[i].neighbour)) continue outer;
                if (b.job == at[i].job && (b.job == Job.SECURE || b.job == Job.EXCHANGE)) continue outer;
                if (b.site.equals(at[i].site) && switch (b.job) {
                    case CAMP, SECURE, EXCHANGE, RAID, SUPPLY, AMBUSH, INTERCEPT -> true;
                    default -> false;
                }) continue outer;
            }
            at[index] = b;
            combine(w, menus, at, index + 1, out, value, anchors);
        }
    }

    public static Features project(Window w, List<Bid> orders, double pace) {
        double cover = w.externalCover, attacks = 0, aid = 0, crab = 0, crabPrize = 0;
        double income = 0, missed = 0, risk = 0, switching = 0;
        double raidExposure = 0, screen = 0, intercept = 0;
        for (var b : orders) {
            double end = b.finish(pace);
            boolean success = end < b.cutoff;
            double returning = b.onLine() ? b.travel * pace : end + b.back * pace;
            // A partial wave lost is charged exactly once per departing seat. The last-hit pool
            // below is lost only if the whole team misses the wave.
            double lost = Math.min(2, Math.max(0, (returning - w.contact) / 105.0));
            if (lost > 1) lost = 1 + Math.clamp((returning - w.contact - w.period) / 105.0, 0, 1);
            missed += b.share * w.share * lost;
            if (b.job == Job.DEFEND) {
                // The first minion may be lost while there is still time to save the tower.
                // Do not zero out every defender who arrives after the receipt window.
                if (success) cover += b.contribution / (1 + returning / 440);
            } else if (b.onLine() || returning <= w.contact) {
                cover += b.contribution * (1 - Math.min(1, lost));
            }
            if (!b.retained) switching += 6;
            risk += b.risk * pace;
            if (!success) continue;
            double strength = b.contribution / (1 + b.travel * pace / 440);
            switch (b.job) {
                case CRAB -> { crab += strength; crabPrize = Math.max(crabPrize, b.reward); }
                case PUSH -> attacks += strength;
                case HELP -> aid += strength;
                case SECURE -> {
                    // A timely denial and an earlier return are both more useful.
                    intercept += b.reward / (1 + end / 160);
                    if (returning > w.contact && b.back == 0) cover += strength * .4;
                }
                case INTERCEPT -> {
                    // A nearby turn into a fight still contributes to immediate defense,
                    // but a slow crossing cannot replace the lane holder.
                    intercept += b.reward / (1 + end / 180);
                    if (returning > w.contact && b.back == 0)
                        cover += strength * (b.share == 0 ? .85 : Math.clamp(1 - end / 100, 0, 1));
                }
                case RAID -> {
                    income += b.reward;
                    raidExposure += b.risk * pace;
                }
                case AMBUSH -> screen = strength;
                default -> income += b.reward;
            }
        }
        // A guard only mitigates the approach risk of a concurrent raid. No reward for standing in brush.
        risk -= raidExposure * Math.min(.75, screen);
        // Returning in time for the wave is not the same as arriving before
        // an ally falls. Each alternative pays for the missing bodies once.
        if (w.engagement != null) risk += w.engagement.exposure(orders, pace);
        double unsecured = Math.max(0, 1 - cover);
        double exposed = w.capture * unsecured + w.incoming * Math.max(0, w.contest - cover);
        double neutral = crabPrize * Math.min(1, crab / Math.max(.65, w.contest * .72));
        double fight = w.fight * Math.min(1, aid) + intercept;
        double siege = w.siege * Math.min(1, (attacks + w.externalCover) / Math.max(1, w.contest));
        if (w.assault != null) siege += w.assault.gain(orders, pace, w.externalCover);
        return new Features(income, missed, exposed, fight, siege, neutral, risk, switching);
    }
}
