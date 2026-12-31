"""Audit public objective orders without changing Engagement or its random draws.

Run: python -B tools/balance/arena_sim/counterplay.py OUT [PACE_STRESS/raw.jsonl]
Orders include renewals. Expiries count one live assignment per losing seat at
settlement. A forecast uses two consecutive team sightings, never hit ownership.
An order arriving on the settlement step can contest. Otherwise "ours"/"lost"
means the objective closed before that seat reached attack range. Quiet travel
excludes mutual threat range at either end of the step and PvP in the last 6 s.
"""

import json
import sys
from collections import Counter
from copy import copy
from hashlib import sha256
from math import ceil, dist
from pathlib import Path

from audit import csvfile, ratio
from experiment import cases
from field_choice import Funnel
from long_check import STYLES
from model import STEP
from pace_test import Engagement
from relay import build
from relay_study import signature
from replication import ROOT


def in_range(h, c):
    return dist(h.pos, c.pos) <= min(h.reach, 10)


def sight(g, side, c):
    # Match the auction's active seats and ward condition.
    if g.ward_sees(side, c.pos) or any(
        not a.dead and not a.returning and dist(a.pos, c.pos) < g.rules.vision
        for a in g.teams[side]
    ):
        return c.hp
    return None


def finish_steps(previous, current):
    if current and previous is not None and previous > current:
        return ceil(current / (previous - current))
    return None


def approach_steps(g, h, c):
    # Optimistically allow sprint or the current departure boost for the
    # whole route. Damage lands after movement, so a tie can still contest.
    runner = copy(h)
    speed = 2.8 if h.in_base or h.haste else g.profile.sprint
    budget = h.speed * g.rules.mobility * speed * STEP
    for steps in range(ceil(h.distance(g.board, c.site.node) / budget) + 2):
        if in_range(runner, c):
            return steps
        runner.move(g.board, c.site.node, budget)
    raise ValueError("unreachable public target")


def scene(g, h, i):
    c = g.camps[i]
    own = [a for a in g.teams[h.side] if not a.dead and not a.returning]
    seen = [
        e
        for e in g.teams[1 - h.side]
        if not e.dead
        and (
            g.ward_sees(h.side, e.pos)
            or any(dist(a.pos, e.pos) <= g.rules.vision for a in own)
        )
    ]
    return {
        "t": g.t,
        "side": h.side,
        "seat": h.seat,
        "role": h.role,
        "target": i,
        "kind": c.site.kind,
        "inRange": int(in_range(h, c)),
        "ally16": sum(a != h and dist(a.pos, c.pos) <= 16 for a in own),
        "enemyRange": sum(in_range(e, c) for e in seen),
        "threat": int(any(dist(e.pos, h.pos) <= max(e.reach, h.reach) for e in seen)),
        "recent": int(g.t - g.duel_at.get(h, -100) <= 6),
    }


class Orders(Funnel):
    def outcome(self, h, job):
        super().outcome(h, job)
        g = self.game
        if job not in g.public:
            return
        c = g.camps[job]
        hp = sight(g, h.side, c)
        old = g.previous.get((h.side, job))
        finish = finish_steps(old, hp)
        steps = approach_steps(g, h, c)
        row = {
            **scene(g, h, job),
            "repeat": int(h.job == job),
            "preSpawn": int(c.known[h.side] > g.t),
            "previousHp": old,
            "visibleHp": hp,
            "etaSteps": steps,
            "finishSteps": finish,
            "late": int(finish is not None and steps > finish),
            "result": "censored",
            "contact": 0,
        }
        g.orders.append(row)
        g.pending.append((h, row))


class Probe(Engagement):
    policy = "sight"

    def prepare_routes(self, swap):
        super().prepare_routes(swap)
        self.public = [i for i, c in enumerate(self.camps) if c.site.side == -1]
        self.decisions = Orders(self)
        self.previous, self.clears = {}, Counter()
        self.orders, self.pending = [], []
        self.expiries, self.stale = [], []

    def move(self):
        # Sample before movement, including frames without a new auction.
        current = {
            (s, i): sight(self, s, self.camps[i]) for s in (0, 1) for i in self.public
        }
        self.withdrawn = {h for h in self.all if h.returning}
        self.threats = {
            h for h, r in self.stale if scene(self, h, r["target"])["threat"]
        }
        super().move()
        self.previous = current

    def stop(self, h, row):
        if h.dead:
            return "dead"
        if h.returning or (row["t"] < self.t and h in self.withdrawn):
            return "recall"
        if h.job != row["target"]:
            return "reassigned"
        return None

    def follow_order(self, h, row):
        end = self.stop(h, row)
        if not end:
            row["contact"] |= int(self.duel_at.get(h) == self.t)
            if in_range(h, self.camps[h.job]):
                end = "arrived"
            elif h.job in self.winners:
                end = "ours" if self.winners[h.job] == h.side else "lost"
        if end:
            row["result"] = end
        return not end

    def follow_expiry(self, h, row):
        end = self.stop(h, row)
        if end:
            row["end"] = end
            return False
        # A nonnegative job uses the route to the site, even after it closed.
        # Exclude pauses and steps already starting in attack range.
        _, old = self.decisions.before[h]
        row["heldSteps"] += 1
        c = self.camps[h.job]
        if dist(old, c.pos) > min(10, h.reach) and dist(old, h.pos) > 1e-6:
            row["travelSteps"] += 1
            now = scene(self, h, h.job)
            row["combatSteps"] += int(
                h in self.threats or now["threat"] or now["recent"]
            )
        return True

    def jungle(self, damage, occupied):
        self.winners = {}
        super().jungle(damage, occupied)
        self.pending = [(h, r) for h, r in self.pending if self.follow_order(h, r)]
        self.stale = [(h, r) for h, r in self.stale if self.follow_expiry(h, r)]
        for h in self.all:
            if h.dead or h.returning or self.winners.get(h.job) != 1 - h.side:
                continue
            row = {
                **scene(self, h, h.job),
                "seen": int(sight(self, h.side, self.camps[h.job]) is not None),
                "heldSteps": 0,
                "travelSteps": 0,
                "combatSteps": 0,
                "end": "censored",
            }
            self.expiries.append(row)
            self.stale.append((h, row))

    def farm_pay(self, h, gold, xp):
        # The control has single payouts. Ownership is only used after settlement.
        if self.settling and h.job in self.public:
            self.winners[h.job] = h.side
            self.clears[self.camps[h.job].site.kind] += 1
        super().farm_pay(h, gold, xp)


def summary(orders, expired, clears):
    outside = [r for r in orders if not r["inRange"]]
    late = [r for r in outside if r["late"]]
    outcomes = Counter(r["result"] for r in late)
    renewed = [r for r in late if r["repeat"] and r["enemyRange"]]
    return {
        "clears": clears,
        "orders": len(orders),
        "outside": len(outside),
        "visible": sum(r["visibleHp"] is not None for r in outside),
        "falling": sum(r["finishSteps"] is not None for r in outside),
        "late": len(late),
        "lateRepeat": sum(r["repeat"] for r in late),
        "lateRepeatEnemy": len(renewed),
        "lateRepeatEnemyLost": sum(r["result"] == "lost" for r in renewed),
        "lateAlly16": sum(bool(r["ally16"]) for r in late),
        "lateOurs": outcomes["ours"],
        "lateLost": outcomes["lost"],
        "lateArrived": outcomes["arrived"],
        "lateDead": outcomes["dead"],
        "lateRecall": outcomes["recall"],
        "lateReassigned": outcomes["reassigned"],
        "lateCensored": outcomes["censored"],
        "lostAssignments": len(expired),
        "lostInRange": sum(r["inRange"] for r in expired),
        "lostHeld": sum(bool(r["heldSteps"]) for r in expired),
        "lostTravel": sum(bool(r["travelSteps"]) for r in expired),
        "lostTravelSeconds": STEP * sum(r["travelSteps"] for r in expired),
        "quietTravelSeconds": STEP
        * sum(r["travelSteps"] - r["combatSteps"] for r in expired),
    }


def verify(rows, reference):
    original = reference.read_bytes()
    controls = [
        r
        for r in map(json.loads, original.splitlines())
        if r["mode"] == "sight" and r["new"] and r["seed"] == 82339 and not r["swap"]
    ]
    for current, base in zip(rows, controls, strict=True):
        for key, value in current.items():
            if value != base[key]:
                raise ValueError(f"changed stage 4 case {base['case']} {key}")
    return sha256(original).hexdigest()


def run(out, reference=None):
    out.mkdir(parents=True, exist_ok=False)
    orders, expired, rows = [], [], []
    clears = Counter()
    for idx, spec in enumerate(cases(STYLES, range(4), (82339, 85411))):
        if spec[3] != 82339 or spec[4]:
            continue
        g = build(spec, life=825, screen=True, factory=Probe)
        g.prepare_routes(False)
        stats = g.run()
        n = sum(g.log[k] for k in ("lane", "crab", "north", "south"))
        rows.append(
            {
                "case": idx,
                "seed": spec[3],
                "draft": spec[2],
                "style": "-".join(spec[0]),
                "time": stats["seconds"],
                "unresolved": int(stats["winner"] < 0),
                "wing": ratio(g.log["north"] + g.log["south"], n),
                "hit": ratio(g.log["off_hit"], n),
                "loss": ratio(
                    sum(t["lost"] for t in g.sides), sum(t["wave"] for t in g.sides)
                ),
                "pvp": ratio(
                    g.log["north_pvp"] + g.log["south_pvp"],
                    sum(
                        g.log[z + "_pvp"]
                        for z in ("north", "south", "lane", "crab", "base")
                    ),
                ),
                "deaths10": g.log["deaths"] * 600 / stats["seconds"],
                "raid10": sum(p.stolen for p in g.camps) * 600 / stats["seconds"],
                "privateEmpty": 50 * sum(not t["jungle"] for t in g.sides),
                "guardSolo": stats.get("guard_last_hit", 0),
            }
        )
        orders.extend({"case": idx, **r} for r in g.orders)
        expired.extend({"case": idx, **r} for r in g.expiries)
        clears.update(g.clears)
    if any(r["guardSolo"] for r in rows):
        raise ValueError("support farm")
    baseline = verify(rows, reference) if reference else None
    csvfile(out / "cases.csv", rows)
    csvfile(out / "orders.csv", orders)
    csvfile(out / "expiries.csv", expired)
    totals = [{"kind": "all", **summary(orders, expired, sum(clears.values()))}]
    for k, count in sorted(clears.items()):
        totals.append(
            {
                "kind": k,
                **summary(
                    [r for r in orders if r["kind"] == k],
                    [r for r in expired if r["kind"] == k],
                    count,
                ),
            }
        )
    csvfile(out / "summary.csv", totals)
    sources = signature() | {
        k: sha256((ROOT / k).read_bytes()).hexdigest()
        for k in ("long_check.py", "same_tick.py", "pace_test.py", "counterplay.py")
    }
    plan = {
        "groups": len(rows),
        "sources": sources,
        "policy": "sight",
        "seed": 82339,
        "life": 825,
        "layout": "garden",
        "swapped": False,
        "step": STEP,
        "matchedReference": baseline,
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))


if __name__ == "__main__":
    run(*map(Path, sys.argv[1:]))
