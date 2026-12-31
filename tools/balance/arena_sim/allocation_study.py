"""Matched opening decisions. One serial run per output directory, no server."""

import argparse
import json
from collections import Counter, defaultdict
from hashlib import sha256
from math import dist
from pathlib import Path
from statistics import mean, median
from time import monotonic

from access import equip
from approaches import END
from audit import WINGS, ZONES, csvfile, ratio
from experiment import cases
from long_check import STYLES, outcome
from model import STEP
from paired_outcomes import METRICS, paired
from relay import build
from replication import ROOT

SCREEN = (82339, 85411)
HOLDOUT = (92033, 93211)
ARMS = ("base", "price", "plan", "both")
CHALLENGE = ("base", "both", "new-left", "new-right")


def switches(arm, swap):
    """Index physical sides after the roster/style swap, not before it."""
    if arm in ("new-left", "new-right"):
        side = (int(swap) ^ int(arm == "new-right"),)
        return side, side
    return (
        (0, 1) if arm in ("price", "both") else (),
        (0, 1) if arm in ("plan", "both") else (),
    )


def exposed(g, h):
    # Same collection radius as lane payouts and proximity as screen_contact.
    return (
        not h.dead
        and dist(h.pos, g.board.nodes[g.front[h.side]]) <= 24
        and not any(
            a != h and not a.dead and dist(h.pos, a.pos) < 20 for a in g.teams[h.side]
        )
        and sum(not e.dead and dist(h.pos, e.pos) < 20 for e in g.teams[1 - h.side])
        >= 2
    )


def guard_watch(g):
    # Sample after movement, before damage. The next sample observes deaths
    # caused by that step, including t=88. No guard is a missing observation.
    guards = [h for h in g.all if h.heal]
    frames = {h.side: {"exposed": [], "deaths": []} for h in guards}
    dead, measure = set(), g.measure

    def watch():
        for h in guards:
            log = frames[h.side]
            if h.dead and (h, h.dead) not in dead:
                dead.add((h, h.dead))
                log["deaths"].append(g.t - STEP)
            if g.t < 90 and exposed(g, h):
                log["exposed"].append(g.t)
        if g.t == 90:
            g.measure = measure
        measure()

    g.measure = watch
    return frames


def observe(g):
    # Passive hooks. Capture actual finishing payments, not bids or visits.
    clears, windows = [], {}
    pay, advance = g.farm_pay, g.towers_and_waves

    def payment(h, gold, xp):
        before = h.gold, h.xp
        pay(h, gold, xp)
        if g.settling:
            c = g.camps[h.job]
            clears.append(
                {
                    "t": g.t,
                    "side": h.side,
                    "seat": h.seat,
                    "job": h.job,
                    "kind": c.site.kind,
                    "home": c.site.side,
                    "generation": c.count,
                    "gold": h.gold - before[0],
                    "xp": h.xp - before[1],
                }
            )

    def sample():
        # Clock boundaries exclude actions, deaths and stipends at the right endpoint.
        if g.t in (60, END):
            windows[g.t] = [
                dict(
                    g.sides[i],
                    gold=sum(h.gold for h in team),
                    xp=sum(h.xp for h in team),
                )
                for i, team in enumerate(g.teams)
            ]
        advance()

    g.farm_pay, g.towers_and_waves = payment, sample
    return clears, windows


def team(g, spec, stats, clears, windows, guards, side):
    slot = side ^ int(spec[-1])
    style = spec[0][slot]
    own = [e for e in clears if e["side"] == side]
    opening = [e for e in own if e["home"] == side and e["t"] < 60]
    counts = Counter(e["kind"] for e in opening)
    jobs = {e["job"] for e in opening}
    complete = any(
        g.camps.index(g.partners[i]) in jobs for i in jobs if i in g.partners
    )
    final, minute, early = g.sides[side], windows[60][side], windows[END][side]
    if len(own) != final["camps"] or counts["scout"] != final["early_scouts"]:
        raise ValueError("camp payment and kill counts disagree")
    ordinary = [e for e in own if e["home"] >= 0]
    winner = stats["winner"]
    helpers = [h.gold - 500 for h in g.teams[side] if h.heal]
    watch = guards.get(side)
    return {
        "side": side,
        "slot": slot,
        "style": style,
        "pricing": int(side in g.pricing),
        "planning": int(side in g.planning),
        "win": int(winner == side),
        "defeat": int(winner == 1 - side),
        "unresolved": int(winner < 0),
        "score": 0.5 if winner < 0 else float(side == winner),
        "guardAlone90": len(watch["exposed"]) * STEP if watch else None,
        "guardDeaths90": len(watch["deaths"]) if watch else None,
        "guardAloneDeaths90": len(set(watch["deaths"]).intersection(watch["exposed"]))
        if watch
        else None,
        "scouts": counts["scout"],
        "hares": counts["hare"],
        "pair": 100 * (counts["scout"] == 2),
        "anyPair": 100 * complete,
        "privateEmpty": 100 * (not final["jungle"]),
        "empty": 100 * (not final["field"]),
        "ordinary": len(ordinary),
        "gate": final["field"] - len(ordinary),
        "crab": final["camps"] - final["field"],
        "farmGold": sum(e["gold"] for e in ordinary),
        "farmXp": sum(e["xp"] for e in ordinary),
        "gold60": minute["gold"],
        "xp60": minute["xp"],
        "gold420": early["gold"],
        "xp420": early["xp"],
        "gold": final["gold"],
        "xp": final["xp"],
        "support": mean(helpers) * 60 / stats["seconds"] if helpers else None,
        "loss": ratio(final["lost"], final["wave"]),
        "earlyLoss": ratio(early.get("lost", 0), early.get("wave", 0)),
    }


def one(spec, arm, layout, policy, factory):
    g = build(
        spec,
        "garden" if layout == "garden" else "fork",
        life=825,
        screen=True,
        factory=factory,
    )
    equip(g, layout)
    g.pricing, g.planning = switches(arm, spec[-1])
    g.policy = policy
    if g.controlled != (0, 1):
        raise ValueError("expected identical follow-up strategy")
    g.prepare_routes(spec[-1])
    clears, windows = observe(g)
    guards = guard_watch(g)
    stats = g.run()
    row = outcome(g, stats, arm, spec)
    if len({(e["job"], e["generation"]) for e in clears}) != len(clears):
        raise ValueError("duplicate payment for one camp generation")
    if len({(e["t"], e["side"], e["seat"]) for e in g.opening}) != len(g.opening):
        raise ValueError("duplicate assignment for one seat and time")
    if END not in windows or g.early is None:
        raise ValueError("incomplete common window")
    teams = [team(g, spec, stats, clears, windows, guards, s) for s in (0, 1)]
    normal = [t for t in teams if t["style"] != "lane_only"]
    early = windows[END]
    pvp = sum(g.log[k + "_pvp"] for k in (*ZONES, "base"))
    row.update(
        anyPair=mean(t["anyPair"] for t in teams),
        nonLanePair=mean(t["anyPair"] for t in normal),
        nonLanePrivateEmpty=mean(t["privateEmpty"] for t in normal),
        nonLaneEmpty=mean(t["empty"] for t in normal),
        earlyWing=ratio(
            sum(g.early.get(z, 0) for z in WINGS), sum(g.early.get(z, 0) for z in ZONES)
        ),
        earlyLoss=ratio(
            sum(t.get("lost", 0) for t in early), sum(t["wave"] for t in early)
        ),
        northPvp=ratio(g.log["north_pvp"], pvp),
        southPvp=ratio(g.log["south_pvp"], pvp),
        unresolved=int(row["winner"] < 0),
    )
    for key in ("guardAlone90", "guardDeaths90", "guardAloneDeaths90"):
        row[key] = mean(teams[s][key] for s in guards) if guards else None
    if abs(sum(row[z] for z in ("lane", "crab", "wing")) - 100) > 1e-6:
        raise ValueError("incomplete time partition")
    return {
        "metrics": row,
        "teams": teams,
        "opening": g.opening,
        "clears": clears,
        "windows": windows,
        "guards": guards,
        "sites": [c.site.key for c in g.camps],
        "counts": stats["sites"],
    }


def contrasts(groups, holdout):
    weights = {"both - base": {"both": 1, "base": -1}}
    if not holdout:
        weights.update(
            price={"price": 0.5, "base": -0.5, "both": 0.5, "plan": -0.5},
            plan={"plan": 0.5, "base": -0.5, "both": 0.5, "price": -0.5},
            interaction={"both": 1, "plan": -1, "price": -1, "base": 1},
        )
    # The earlier helper uses "native" only to identify the roster/style block.
    blocks = [dict(group, native=group["base"]) for group in groups]
    for name, coeff in weights.items():
        for k in (
            *METRICS,
            "anyPair",
            "nonLanePair",
            "nonLanePrivateEmpty",
            "nonLaneEmpty",
            "earlyWing",
            "earlyLoss",
            "northPvp",
            "southPvp",
            "unresolved",
            "guardAlone90",
            "guardDeaths90",
            "guardAloneDeaths90",
        ):
            r = paired(blocks, name, k, coeff)
            if r:
                yield r
    if holdout:
        yield paired(
            blocks, "head to head", "leftStyleScore", {"new-left": 1, "new-right": -1}
        )


def summarize(out, groups, teams, holdout):
    rows = [r for group in groups for r in group.values()]
    csvfile(out / "pairs.csv", rows)
    summary = []
    for arm in groups[0]:
        selected = [group[arm] for group in groups]
        line = {
            "arm": arm,
            "n": len(selected),
            "timeouts": sum(r["unresolved"] for r in selected),
        }
        for k in list(selected[0])[list(selected[0]).index("time") :]:
            if k != "winner":
                values = [r[k] for r in selected if r[k] is not None]
                line[k] = (
                    (median if k in ("time", "first") else mean)(values)
                    if values
                    else None
                )
        summary.append(line)
    csvfile(out / "summary.csv", summary)
    csvfile(out / "teams.csv", teams)
    parts = defaultdict(list)
    for t in teams:
        arm = t["arm"]
        if arm.startswith("new-"):
            arm = "challenger" if t["planning"] else "opponent"
        for style in ("all", t["style"]):
            parts[arm, style].append(t)
        if t["style"] != "lane_only":
            parts[arm, "nonLane"].append(t)
    strategies = []
    for (arm, style), part in parts.items():
        line = {
            "arm": arm,
            "style": style,
            "n": len(part),
            "guards": sum(r["guardAlone90"] is not None for r in part),
        }
        for k in list(part[0])[list(part[0]).index("win") :]:
            values = [r[k] for r in part if r[k] is not None]
            combine = sum if k in ("win", "defeat", "unresolved") else mean
            line[k] = combine(values) if values else None
        strategies.append(line)
    csvfile(out / "strategies.csv", strategies)
    csvfile(out / "paired.csv", contrasts(groups, holdout))


def sources(factory):
    # Restrict the digest to the controller chain and the modules used here.
    modules = {cls.__module__ for cls in factory.__mro__ if cls is not object}
    modules.update(
        (
            "access",
            "allocation_study",
            "audit",
            "choose",
            "experiment",
            "model",
            "paired_outcomes",
            "placement",
            "replication",
            "terrain",
        )
    )
    return {
        p.name: sha256(p.read_bytes()).hexdigest()
        for p in (ROOT / f"{name}.py" for name in sorted(modules))
    }


def run(out, holdout, layout):
    from team_plan import Allocation

    if not holdout and layout != "garden":
        raise ValueError("screen must match the pace_stress panel")
    policy, seeds, arms = (
        ("escort", HOLDOUT, CHALLENGE) if holdout else ("sight", SCREEN, ARMS)
    )
    schedule = list(cases(STYLES, range(4), seeds))
    plan = {
        "sources": sources(Allocation),
        "groups": len(schedule),
        "seeds": seeds,
        "arms": arms,
        "life": 825,
        "policy": policy,
        "layout": layout,
        "screen": True,
        "controlled": (0, 1),
        "earlyEnd": END,
    }
    out.mkdir(exist_ok=False, parents=True)
    start = monotonic()
    groups, teams = [], []
    with (out / "raw.jsonl").open("x") as f:
        for i, spec in enumerate(schedule):
            (left, right), _, draft, seed, swap = spec
            meta = {
                "case": i,
                "left": left,
                "right": right,
                "draft": draft,
                "seed": seed,
                "swap": int(swap),
            }
            group = {}
            for arm in arms:
                record = one(spec, arm, layout, policy, Allocation)
                print(json.dumps(meta | record, allow_nan=False), file=f, flush=True)
                group[arm] = meta | record["metrics"]
                teams.extend(dict(meta, arm=arm, **t) for t in record["teams"])
            groups.append(group)
            if (i + 1) % 8 == 0:
                print(
                    i + 1,
                    "/",
                    len(schedule),
                    round(monotonic() - start, 1),
                    "s",
                    flush=True,
                )
    summarize(out, groups, teams, holdout)
    if sources(Allocation) != plan["sources"]:
        raise ValueError("simulation source changed during run")
    plan["raw"] = sha256((out / "raw.jsonl").read_bytes()).hexdigest()
    (out / "plan.json").write_text(json.dumps(plan, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--holdout", action="store_true")
    parser.add_argument("--layout", choices=("garden", "both"), default="garden")
    args = parser.parse_args()
    run(args.output, args.holdout, args.layout)
