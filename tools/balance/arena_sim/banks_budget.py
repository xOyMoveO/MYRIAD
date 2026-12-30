"""Six disjoint itineraries. A capacity calculation, without AI, combat or victory."""

import argparse
import json
from collections import Counter, defaultdict
from functools import cache
from hashlib import sha256
from heapq import heappop, heappush
from itertools import combinations, pairwise, product
from math import dist, isclose, sqrt
from pathlib import Path

from audit import csvfile
from banks_passes import geometry, phase
from banks_trips import BOARD, DPS, FIELD, GATES, LANE, ROOT, RULES, TYPES, trips
from choose import value

END = 900
ROLES = {"line": 4.2, "hunter": 5.4, "guard": 4.2}
LEGACY = {"first": 240, "respawn": 240, "hp": 2500, "hpPerRespawn": 500}
STYLES = ("trade", "cover", "contest")
ROADS = cache(lambda state: geometry(state)[0])
REGIONS = ("base", "lane", "crab", "other", "crab18")


@cache
def partition(i, j):
    """Split an edge at the region boundaries, using the same precedence as Map.zone."""
    a, b = BOARD.nodes[i], BOARD.nodes[j]
    dx, dz = b[0] - a[0], b[1] - a[1]
    cuts = {0, 1}
    if dz:
        cuts.update((z - a[1]) / dz for z in (-15, 15))
    # The lane on this board is a single straight segment with round ends.
    for node, radius in (
        (BOARD.home[0], 23),
        (BOARD.home[1], 23),
        (BOARD.lane[0], 15),
        (BOARD.lane[-1], 15),
        (FIELD["crab"], 26),
        (FIELD["crab"], 18),
    ):
        x, z = BOARD.nodes[node]
        dot = (a[0] - x) * dx + (a[1] - z) * dz
        length2 = dx * dx + dz * dz
        d = dot * dot - length2 * ((a[0] - x) ** 2 + (a[1] - z) ** 2 - radius**2)
        if d > 0 and length2:
            cuts.update((s * sqrt(d) - dot) / length2 for s in (-1, 1))
    start = 0
    parts = []
    for end in sorted(t for t in cuts if 0 < t <= 1):
        t = (start + end) / 2
        p = a[0] + t * dx, a[1] + t * dz
        zone = BOARD.zone(p)
        parts.append(
            (
                start,
                end,
                "other" if zone in ("north", "south") else zone,
                zone == "crab" and dist(p, BOARD.crab) <= 18,
            )
        )
        start = end
    return parts


class Trip:
    def __init__(self, book, side, role, start, name, home=False):
        self.seat = side, role
        self.name, self.start, self.t = name, start, start
        self.anchor = FIELD["middle"] if role == "line" else FIELD["flank"][side]
        self.here = FIELD["bases"][side] if home else self.anchor
        self.speed = ROLES[role]
        self.state = phase(start, book.first)
        self.time = Counter()

    def segment(self, dest, duration, action):
        remaining = max(0, END - self.t)
        for lo, hi, zone, inner in partition(self.here, dest):
            span = max(0, min(remaining, hi * duration) - lo * duration)
            self.time[zone] += span
            if inner:
                self.time["crab18"] += span
            self.time[action] += span
        self.here = dest
        self.t += duration

    def go(self, dest):
        route = ROADS(self.state).routes[self.here][dest][1]
        for n in route:
            self.segment(
                n, dist(BOARD.nodes[self.here], BOARD.nodes[n]) / self.speed, "walk"
            )
        return self

    def stay(self, until, action):
        self.segment(self.here, max(0, until - self.t), action)
        return self


def lane_rate(t):
    # The second collector's ordinary nearby share. A screening estimate,
    # ignoring special minions, variance, catch-up and the tactical value of a push.
    base = [LANE["units"][k] for k in LANE["formation"]]
    growth = 1 + min(1, t / LANE["rewardCapAt"])
    gold = (
        sum(u["baseGold"] for u in base)
        * RULES["economy"]["goldScale"]
        * LANE["sharedGoldPercent"]
        / 100
    )
    xp = (
        sum(u["baseXp"] for u in base)
        * RULES["economy"]["laneXpPercent"]
        / 100
        * LANE["sharedXpPercent"]
        / 100
    )
    return value(gold, xp) * growth / LANE["interval"]


class Ledger:
    def __init__(self, first, style, dps):
        self.first, self.style, self.dps = first, style, dps
        self.slots = defaultdict(list)
        self.log = []
        self.count = Counter(
            {
                k: 0
                for k in (
                    "noPack",
                    "single",
                    "pair",
                    "chain",
                    "partialByTime",
                    "cover",
                    "saved",
                    "ordinaryGold",
                    "ordinaryXp",
                    "swapReceipts",
                )
            }
        )
        self.receipts, self.windows, self.options = [], [], []

    def reserve(self, trip, reject=None):
        used = self.slots[trip.seat]
        if trip.start >= END:
            reject = "after horizon"
        if not reject and any(a.start < trip.t and trip.start < a.t for a in used):
            reject = "busy"
        if not reject:
            if trip.here != trip.anchor:
                raise ValueError("missing return")
            used.append(trip)
        self.log.append(
            {
                "side": trip.seat[0],
                "role": trip.seat[1],
                "job": trip.name,
                "start": trip.start,
                "returnAt": trip.t,
                "roads": trip.state,
                "status": reject or ("cut" if trip.t > END else "booked"),
                **{
                    k: 0 if reject else trip.time[k]
                    for k in (*REGIONS, "walk", "work", "contact", "wait")
                },
            }
        )
        return not reject

    def crab(self, name, ready, hp, side):
        # Compare both clocks under the same knowledge of the next spawn.
        # A single team supplies the damage. Opponents pressure or attempt a steal.
        trade = self.style == "trade"
        attack = ["hunter"] if trade else ["hunter", "guard"]
        defense = ["guard"] if trade else ["hunter", "guard"]
        group = []
        for s, roles in ((side, attack), (1 - side, defense)):
            depart = ready - TYPES[name]["publicCountdown"]
            if s != side and self.style != "contest":
                depart = ready + 2
            for role in roles:
                group.append(Trip(self, s, role, depart, name).go(FIELD["crab"]))
        start = max([ready, *(a.t for a in group[: len(attack)])])
        contact = min(a.t for a in group[len(attack) :])
        clear = hp / (self.dps * (1 if trade else 1.75))
        stop = max(start, contact)
        delay = 8 if stop < start + clear else 0
        finish = start + clear + delay
        cutoff = RULES["juvenile"]["withdraw"] if name == "juvenile" else float("inf")
        end = min(finish, cutoff)
        for a in group:
            if a.t >= end:
                self.reserve(a.go(a.anchor), "late")
                continue
            if a.seat[0] == side:
                a.stay(start, "wait").stay(min(stop, end), "work")
                a.stay(min(stop + delay, end), "contact").stay(end, "work")
            else:
                brief = a.seat[1] == "guard" and self.style != "contest"
                a.stay(min(a.t + 8, end) if brief else end, "contact")
            if not self.reserve(a.go(a.anchor)):
                raise ValueError("overlapping boss rounds")
        self.windows.append((side, start, end))
        self.count["bossSpawns"] += 1
        self.count["bossClears"] += finish < cutoff and finish <= END
        return finish

    def bosses(self, clock):
        rule = LEGACY if clock == "legacy" else RULES["crab"]
        if clock == "current":
            young = RULES["juvenile"]
            self.crab("juvenile", young["first"], young["hp"], 1)
        ready, generation = rule["first"], 0
        while ready < END:
            hp = rule["hp"] + generation * rule["hpPerRespawn"]
            finish = self.crab("crab", ready, hp, generation % 2)
            ready = finish + rule["respawn"]
            generation += 1

    def gates(self):
        # Trade opposite shores. A blocked collector retries one wave later.
        due = [
            (GATES["first"] - GATES["publicCountdown"], k, 0, GATES["first"])
            for k in (0, 1)
        ]
        while due:
            t, bank, gen, spawn = heappop(due)
            if spawn >= END or t >= END:
                continue
            name, node = ("north", "south")[bank], FIELD["sites"][bank]
            side = bank ^ (gen % 2)
            runner = Trip(self, side, "hunter", t, name).go(node)
            runner.stay(spawn, "wait")
            finish = runner.t + GATES["hp"] / self.dps
            if not self.reserve(runner.stay(finish, "work").go(runner.anchor)):
                heappush(due, (t + LANE["interval"], bank, gen, spawn))
                continue
            self.count[name + "Clears"] += finish <= END
            if finish <= END:
                self.receipts.append((side, name, finish))
            # A protector can accompany the north heal or check a rival instead.
            if self.style == "contest" or self.style == "cover" and bank == 0:
                s = 1 - side if self.style == "contest" else side
                guard = Trip(self, s, "guard", t, name).go(node)
                late = guard.t >= finish
                guard.stay(spawn, "wait").stay(finish, "contact").go(guard.anchor)
                self.reserve(guard, "late" if late else None)
            spawn = finish + GATES["respawn"]
            heappush(due, (spawn - GATES["publicCountdown"], bank, gen + 1, spawn))

    def farm(self, side, flexible):
        groups = dict(trips(side))
        packs = {
            "scouts": groups["scout"],
            "hares": groups["hare"],
            "upper": groups["jade"] + groups["walker"],
        }
        ready = {i: TYPES[k]["first"] for group in packs.values() for k, i in group}
        generation = Counter()
        rules = RULES["v3Camps"]

        def route(pack, t, name):
            runner = Trip(self, side, "hunter", t, name, home=t == 0)
            payments = []
            for k, i in pack:
                scale = 1 + rules["ordinaryAddedBaseHpPerGeneration"] * max(
                    0, generation[i] - rules["ordinaryGrowthFromGeneration"] + 1
                )
                runner.go(i).stay(ready[i], "wait")
                runner.stay(runner.t + TYPES[k]["hp"] * scale / self.dps, "work")
                payments.append((k, i, runner.t))
            return runner.go(runner.anchor), payments

        def accept(trip, payments):
            if not self.reserve(trip):
                return
            for k, i, finish in payments:
                if finish > END:
                    continue
                ready[i] = finish + TYPES[k]["respawn"]
                generation[i] += 1
                self.receipts.append((side, k, finish))
                self.count["ordinaryClears"] += 1
                self.count["ordinaryGold"] += TYPES[k]["gold"]
                self.count["ordinaryXp"] += TYPES[k]["xp"]
            if (
                self.style != "trade"
                and len(payments) == 2
                and payments[0][0] == "jade"
            ):
                # Cover the junction to the upper pair, even when the guard
                # has a different booking that prevents a longer escort.
                guard = Trip(self, side, "guard", trip.start, "screen").go(
                    payments[0][1]
                )
                late = guard.t >= payments[-1][2]
                guard.stay(payments[-1][2], "contact").go(guard.anchor)
                self.count["cover"] += self.reserve(guard, "late" if late else None)

        accept(*route(packs["scouts"], 0, "scouts"))
        if not flexible:
            for t in range(LANE["first"], END, LANE["interval"]):
                due, name = min(
                    (max(ready[i] for _, i in pack), name)
                    for name, pack in packs.items()
                )
                if due > t:
                    self.count["noPack"] += 1
                    continue
                accept(*route(packs[name], t, name))
        else:
            # The same shore and boss reservations leave these exact free
            # windows. An upper opportunity case, not a live decision rule.
            booked = sorted(self.slots[side, "hunter"], key=lambda a: a.start)
            corridors = (packs["upper"], packs["hares"][::-1] + packs["scouts"][::-1])
            for j, item in enumerate(booked):
                t = item.t
                deadline = min(END, booked[j + 1].start) if j + 1 < len(booked) else END
                while t < deadline:
                    best, bid, denied = None, lane_rate(t), 0
                    pairs, possible = set(), set()
                    for corridor in corridors:
                        live = [pair for pair in corridor if ready[pair[1]] <= t]
                        for n in range(1, len(live) + 1):
                            for group in combinations(live, n):
                                a, payment = route(group, t, "outing")
                                if n == 2:
                                    pairs.update(i for _, i in group)
                                if a.t > deadline:
                                    denied += 1
                                    continue
                                if n == 2:
                                    possible.update(i for _, i in group)
                                rate = sum(
                                    value(TYPES[k]["gold"], TYPES[k]["xp"])
                                    for k, _ in group
                                ) / (a.t - t)
                                if rate > bid:
                                    best, bid = (a, payment), rate
                    saved, path, end = 0, [], None
                    if best:
                        a, payment = best
                        accept(*best)
                        end = a.t
                        path = [i for _, i, _ in payment]
                        costs = ROADS(a.state).cost
                        saved = (
                            sum(
                                costs[i][a.anchor] + costs[a.anchor][n] - costs[i][n]
                                for i, n in pairwise(path)
                            )
                            / a.speed
                        )
                        self.count["saved"] += saved
                        self.count[
                            "single"
                            if len(path) == 1
                            else "pair"
                            if len(path) == 2
                            else "chain"
                        ] += 1
                        self.count["partialByTime"] += (
                            len(path) == 1 and path[0] in pairs - possible
                        )
                    self.options.append(
                        {
                            "side": side,
                            "start": t,
                            "deadline": deadline,
                            "nodes": path,
                            "backAt": end,
                            "deniedTime": denied,
                            "laneRate": lane_rate(t),
                            "routeRate": bid if best else None,
                            "saved": saved,
                        }
                    )
                    t = (
                        end
                        if best
                        else min([deadline, *(r for r in ready.values() if r > t)])
                    )
        self.count["ordinarySpawns"] += sum(
            generation[i] + int(t < END) for i, t in ready.items()
        )

    def run(self, clock, flexible=False):
        for s, role in product((0, 1), ("line", "guard")):
            a = Trip(self, s, role, 0, "opening", home=True)
            self.reserve(a.go(a.anchor))
        self.bosses(clock)
        self.gates()
        for s in (0, 1):
            self.farm(s, flexible)
        records = []
        for seat, items in sorted(self.slots.items()):
            total = sum((a.time for a in items), Counter())
            used = sum(min(a.t, END) - a.start for a in items)
            if not isclose(used, sum(total[k] for k in REGIONS[:4])):
                raise ValueError("invalid partition")
            records.append(
                {
                    "side": seat[0],
                    "role": seat[1],
                    "idle": END - used,
                    **{k: total[k] for k in REGIONS},
                }
            )
        if len(records) != 6:
            raise ValueError("missing seat")

        def total(k):
            return sum(r[k] for r in records)

        valid = 6 * END - total("base")
        regions = {
            "lane": total("lane") + total("idle"),
            "other": total("other"),
            "crab": total("crab"),
            "crab18": total("crab18"),
        }
        regions["other18"] = regions["other"] + regions["crab"] - regions["crab18"]
        report = {
            "valid": valid,
            "base": total("base"),
            "idle": total("idle"),
            **{k + "Seconds": v for k, v in regions.items()},
            **{k: 100 * v / valid for k, v in regions.items()},
            **self.count,
            "busy": sum(r["status"] == "busy" for r in self.log),
        }
        swaps = {
            (s, k, t)
            for s, k, t in self.receipts
            if any(
                s != lead and start <= t < finish
                for lead, start, finish in self.windows
            )
        }
        report["swapReceipts"] = len(swaps)
        report["late"] = sum(r["status"] == "late" for r in self.log)
        report["cut"] = sum(r["status"] == "cut" for r in self.log)
        report["workOther"] = sum(
            r["work"] for r in self.log if r["job"] not in ("juvenile", "crab")
        )
        report["fieldTrips"] = sum(
            r["job"] in ("scouts", "hares", "upper", "outing")
            and r["status"] in ("booked", "cut")
            for r in self.log
        )
        for kind in RULES["ordinary"]:
            report[kind + "Clears"] = sum(
                receipt == kind for _, receipt, _ in self.receipts
            )
        report["swapRounds"] = sum(
            any(s != lead and start <= t < finish for s, k, t in swaps)
            for lead, start, finish in self.windows
        )
        report["spareCrew"] = sum(r["idle"] for r in records if r["role"] != "line")
        report["otherNeed"] = max(0, valid * 0.25 - regions["other"])
        report["laneExcess"] = max(0, regions["lane"] - valid * 0.60)
        report["crabExcess"] = max(0, regions["crab"] - valid * 0.15)
        waves = len(range(LANE["first"], END, LANE["interval"]))
        report["otherNeedPerTeamWave"] = report["otherNeed"] / (2 * waves)
        report["laneExcessPerTeamWave"] = report["laneExcess"] / (2 * waves)
        return report, records


def export(out):
    rows, roles, events, flexible, choices = [], [], [], [], []
    flex_roles, flex_events = [], []
    for clock, style, first, dps in product(
        ("legacy", "current"), STYLES, ("north", "south"), DPS
    ):
        meta = {"clock": clock, "style": style, "first": first, "dps": dps}
        game = Ledger(first, style, dps)
        report, seats = game.run(clock)
        rows.append(meta | report)
        roles.extend(meta | r for r in seats)
        events.extend(meta | r for r in game.log)
        alt = Ledger(first, style, dps)
        extra, people = alt.run(clock, True)
        flex_roles.extend(meta | r for r in people)
        flex_events.extend(meta | r for r in alt.log)
        flexible.append(
            meta
            | extra
            | {
                "addedOther": extra["otherSeconds"] - report["otherSeconds"],
                "addedGold": extra["ordinaryGold"] - report["ordinaryGold"],
                "addedXp": extra["ordinaryXp"] - report["ordinaryXp"],
            }
        )
        choices.extend(meta | r for r in alt.options)
    out.mkdir(parents=True, exist_ok=True)
    exports = {
        "budget": rows,
        "budget-roles": roles,
        "budget-events": events,
        "budget-flex": flexible,
        "budget-choices": choices,
        "budget-flex-roles": flex_roles,
        "budget-flex-events": flex_events,
    }
    for name, data in exports.items():
        csvfile(out / (name + ".csv"), data)
    files = [
        "banks_budget.py",
        "banks_trips.py",
        "banks_passes.py",
        "banks_rules.json",
        "terrain.py",
        "access.py",
        "audit.py",
        "choose.py",
    ]
    plan = {
        "sources": {f: sha256((ROOT / f).read_bytes()).hexdigest() for f in files},
        "exports": {
            name + ".csv": sha256((out / (name + ".csv")).read_bytes()).hexdigest()
            for name in exports
        },
        "seconds": END,
        "clockWindow": "[0,900), includes initial departure, fountain radius <23 excluded; no 20s trim.",
        "status": "busy and late reject the trip before departure. returnAt is a candidate time. Cut trips are charged until 900.",
        "speeds": ROLES,
        "legacy": LEGACY,
        "clocks": "Equal advance knowledge; timing and HP only.",
        "exclusions": "No forced deaths, extra base stays, combat outcome, buffs or map score.",
        "idle": "Unscheduled time at the lane anchor. This is an upper bound on lane presence.",
        "priority": "Crab before shore objectives before own camps. Opposite banks alternate. No trip starts twice.",
        "flex": "Keep the opening, shore and crab bookings. Compare one to four currently live own monsters in route order against a nearby share. Value one XP at 0.44 gold. Use full knowledge of booked windows and no invasions.",
        "receipts": "Count scheduled finishes by 900s. Swap means an opposite team's completion during a boss attempt. It does not establish intent.",
        "regions": "The primary crab radius is 26. Crab18 and other18 reclassify the identical paths. Both use lane distance <=15. Role lane time excludes idle in the detailed records.",
        "ordinary": "Clears by 900s over all generations already spawned before 900s, including unfinished ones. Each monster has its own clock.",
        "assumptions": "Guard supplies 75% of the hunter's DPS where assisting the boss. One interruption of 8 s. Reactive departures incur 2 s of delay.",
    }
    (out / "budget-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    export(parser.parse_args().output)
