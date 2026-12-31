"""Paired old-garden and 825-gate sensitivity to time spent recovering at home.

The control immediately departs at full HP. Only the time before departing
changes here. No skills, mana, channel safety, healing items or movement
inside the 6-block fountain are modelled. Death keeps its original respawn.
"""

import argparse
import csv
import json
from hashlib import sha256
from math import ceil, dist
from pathlib import Path
from statistics import mean
from zipfile import ZipFile

from audit import ZONES, csvfile, ratio
from field_windows import reduce_game
from model import LIMIT, STEP
from pace_test import Engagement
from relay import build
from relay_study import signature
from replication import ROOT, history

MODES = ("sight", "fountain", "gate", "gate-fountain")


def dwell(hp_fraction):
    # LaneSystem.tickFountains restores 10%/s. AiMacroPlanner exits at
    # 85% HP when mana is ready. Round up to the next simulator step.
    return max(0, ceil((0.85 - hp_fraction) / (0.10 * STEP) - 1e-9)) * STEP


class Recovery(Engagement):
    policy = "sight"
    wait = False

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.release = {}
        self.outer = [None, None]
        self.inner = [None, None]
        self.approaches = {}
        self.early_total = {}

    def move(self):
        # Game.move normally teleports a retreating seat after 8s without
        # damage, then immediately lets it bid and depart. A walk arriving
        # at the end of the step can depart only from the next step.
        walking = {}
        for h in self.all:
            if h in self.release:
                if h.dead or self.release[h] <= self.t:
                    del self.release[h]
                    h.returning = False
                    self.rethink[h.side] = self.t
                else:
                    continue
            if h.dead or not h.returning:
                continue
            delay = dwell(h.hp / h.maxhp) if self.wait else 0
            if self.t - h.last_hit < 8:
                walking[h] = delay
            elif delay:
                h.spawn(self.board)
                h.returning = True
                self.release[h] = self.t + delay
                self.log["recalls"] += 1
                self.rethink[h.side] = self.t

        # Kept on their teams as living, recovering seats, out of the
        # auction. Do not run the legacy immediate refill a second time.
        seats = self.all
        for h in self.release:
            h.zone = "base"
            h.active = h.hurt = False
            self.log["wait_seconds"] += STEP
        self.all = [h for h in seats if h not in self.release]
        try:
            super().move()
        finally:
            self.all = seats
        for h, delay in walking.items():
            if h.node == h.next == h.home:
                self.log["walks"] += 1
                if delay:
                    h.returning = True
                    self.release[h] = self.t + STEP + delay

    def lane(self, damage, occupied):
        # Count waves once, even if they stay under the tower for many steps.
        for defending in (0, 1):
            if self.tier[defending] == 1:
                post = self.board.towers[defending][1]
                waves = [w for w in self.waves[1 - defending] if abs(w.s - post) <= 12]
                for w in waves:
                    self.approaches.setdefault((defending, w.issued), self.t)
                if waves:
                    self.check_shots(defending, occupied)
        super().lane(damage, occupied)
        for side in (0, 1):
            if self.tier[side] and self.outer[side] is None:
                self.outer[side] = self.t
            if self.tier[side] >= 2 and self.inner[side] is None:
                self.inner[side] = self.t

    def check_shots(self, defending, occupied):
        # Observe Game.lane's priority without changing it. This counts an
        # available shot, not evidence that shooting would be a better move.
        enemy = self.waves[defending]
        for h in self.teams[1 - defending]:
            if h.dead or h.returning or h in occupied:
                continue
            pad = self.profile.range_pad if h.reach >= 12 else 0
            if dist(h.pos, self.post[defending]) <= h.reach + 3 + pad:
                self.log["options"] += 1
                if enemy and dist(h.pos, self.board.point(enemy[0].s)) <= h.reach + 4:
                    self.log["spent"] += 1

    def counts(self):
        camps = [c for c in self.camps if c.site.kind != "crab"]
        return {
            "valid": sum(self.log[z] for z in ZONES) // STEP,
            "strikes": self.log["off_hit"] // STEP,
            "spawns": sum(c.count for c in camps),
            "clears": sum(c.clears for c in camps),
        }

    def measure(self):
        super().measure()
        if self.t + STEP == 600:
            self.early_total = self.counts()


def phases(seconds, first, inner):
    # The three restricted time spans add up to the observed duration
    # even if the first high-ground tower survived to the simulation limit.
    cut = seconds if inner is None else inner
    if not 0 <= first <= cut <= seconds:
        raise ValueError("invalid structure order")
    return {"first": first, "inner": cut - first, "final": seconds - cut}


def activity(full, early):
    return {
        "hit": ratio(full["strikes"], full["valid"]),
        "clear": ratio(full["clears"], full["spawns"]),
        "earlyHit": ratio(early["strikes"], early["valid"]),
        "earlyClear": ratio(early["clears"], early["spawns"]),
    }


def simulate(row, mode):
    *spec, tiers = row
    g = build(spec, factory=Recovery, native=not mode.startswith("gate"))
    g.tiers = tiers
    g.wait = mode.endswith("fountain")
    g.controlled = ()
    g.prepare_routes(spec[-1])
    stats = g.run()
    t = stats["seconds"]
    if t < 600 or g.log["guard_last_hit"]:
        raise ValueError("missing early window or support assigned an ordinary camp")
    first = min(v for v in g.outer if v is not None)
    inner = min((v for v in g.inner if v is not None), default=None)
    all_time = g.counts()
    if all_time["valid"] != g.metrics["valid"]:
        raise ValueError("unmatched active seat denominators")
    return dict(
        case=spec[2],
        seed=spec[3],
        mode=mode,
        time=t,
        timeout=int(stats["winner"] < 0),
        **phases(t, first, inner),
        innerAt=inner,
        westOuter=g.outer[0],
        eastOuter=g.outer[1],
        bothLost=int(None not in g.outer),
        firstArrival=min(g.approaches.values(), default=None),
        arrivals=len(g.approaches),
        options=g.log["options"],
        spentOnWave=g.log["spent"],
        waits=g.log["wait_seconds"],
        walks=g.log["walks"],
        recalls=g.log["recalls"],
        deaths=g.log["deaths"],
        kills=sum(s["kills"] for s in g.sides),
        wing=ratio(g.metrics["wing"], g.metrics["valid"]),
        **activity(all_time, g.early_total),
        spawns=all_time["spawns"],
        clears=all_time["clears"],
        missed=ratio(sum(s["lost"] for s in g.sides), sum(s["wave"] for s in g.sides)),
        support=60 * stats["guard_net"] / stats["guard_duration"]
        if stats.get("guard_duration")
        else None,
        raid10=600 * sum(c.stolen for c in g.camps) / t,
    )


def read_csv(path):
    with path.open(encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))


def observe(archive, r, timeline_hashes):
    key = f"sample/{r['case']}"
    name = r["lineup_seed_tiers"]
    raw = archive.read(f"{key}/summaries/{name}.json")
    if sha256(raw).hexdigest() != r["summarySha256"]:
        raise ValueError("unmatched reference")
    m = json.loads(raw)
    if m["endReason"] != "crystal" or m["rulesSha256"] != r["rulesSha256"]:
        raise ValueError("unmatched rules or incomplete game")
    ticks = archive.read(f"{key}/runs/{name}/timeline.jsonl")
    timeline_hashes[key] = sha256(ticks).hexdigest()
    # The first timestamp without both tier-3 towers is an upper bound
    # (10-second samples). No minion positions are inferred from tower HP.
    inner = next(
        f["elapsedSec"]
        for f in map(json.loads, ticks.splitlines())
        if f["elapsedSec"] > 0
        and sum(s["tier"] == 3 and s["hp"] > 0 for s in f["structures"]) < 2
    )
    early = list(reduce_game(m, False))[-1]
    if early["end"] != 600:
        raise ValueError("mismatched early window")
    events = [
        e.split(",", 3) for e in m["fieldTrace"] if e.startswith(("spawn,", "death,"))
    ]
    camps = [e[0] for e in events if "crab" not in e[2]]
    guards = [h for h in m["seats"] if h["hero"] in ("qingluo", "yunsheng")]
    t = m["durationSeconds"]
    return dict(
        mode="sample",
        case=int(r["case"]),
        time=t,
        timeout=0,
        **phases(t, float(r["firstTowerSec"]), inner),
        innerAt=inner,
        bothLost=int(not any(s["tier"] == 1 and s["hp"] > 0 for s in m["structures"])),
        deaths=sum(h["deaths"] for h in m["seats"]),
        kills=int(r["heroKills"]),
        recalls=sum(h["recallCompleted"] for h in m["seats"]),
        wing=ratio(int(r["other"]), sum(int(r[k]) for k in ("lane", "crab", "other"))),
        earlyHit=ratio(early["hit"], early["valid"]),
        earlyClear=ratio(early["clears"], early["spawns"]),
        spawns=camps.count("spawn"),
        clears=camps.count("death"),
        clear=ratio(camps.count("death"), camps.count("spawn")),
        support=60 * mean(h["totalGoldEarned"] - 500 for h in guards) / t
        if guards
        else None,
    )


def summarize(mode, rows):
    def avg(k):
        values = [r[k] for r in rows if r.get(k) is not None]
        return mean(values) if values else None

    elapsed = sum(r["time"] for r in rows)
    metrics = (
        "wing",
        "hit",
        "clear",
        "earlyHit",
        "earlyClear",
        "support",
        "missed",
        "raid10",
    )
    return dict(
        mode=mode,
        n=len(rows),
        firstMean=avg("first"),
        postMean=avg("time") - avg("first"),
        totalMean=avg("time"),
        unresolved=sum(r["timeout"] for r in rows),
        innerMean=avg("inner"),
        finalMean=avg("final"),
        bothLost=sum(r["bothLost"] for r in rows) if "bothLost" in rows[0] else None,
        noArrival=sum(not r["arrivals"] for r in rows)
        if "arrivals" in rows[0]
        else None,
        arrivalsMean=avg("arrivals"),
        noInner=sum(r["innerAt"] is None for r in rows)
        if "innerAt" in rows[0]
        else None,
        options=sum(r["options"] for r in rows) if "options" in rows[0] else None,
        spentOnWave=sum(r["spentOnWave"] for r in rows)
        if "spentOnWave" in rows[0]
        else None,
        **{
            k + "10": sum(r[k] for r in rows) * 600 / elapsed if k in rows[0] else None
            for k in ("deaths", "kills", "recalls", "walks", "waits")
        },
        **{k: avg(k) for k in metrics},
    )


def run(out, archive_path=None, pursuit=None):
    refs = {
        int(r["case"]): r
        for r in read_csv(ROOT / "reference.csv")
        if r["cohort"] == "sample"
    }
    specs = [
        r
        for r in history()
        if r[3] == int(refs[r[2]]["lineup_seed_tiers"].split("-")[1])
    ]
    if len(specs) != len(refs) or {r[2] for r in specs} != set(refs):
        raise ValueError("duplicate or missing case")
    out.mkdir(exist_ok=False, parents=True)
    plan = {
        "limit": LIMIT,
        "sources": signature()
        | {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in (
                "calibration_probe.py",
                "field_windows.py",
                "long_check.py",
                "same_tick.py",
                "pace_test.py",
            )
        },
        "timelines": {},
    }
    summaries = []
    if archive_path:
        with ZipFile(archive_path) as archive:
            raw = [observe(archive, r, plan["timelines"]) for r in refs.values()]
        csvfile(out / "observed.csv", raw)
        summaries.append(summarize("sample", raw))
    controls = {}
    if pursuit:
        plan["pursuitSha256"] = sha256(pursuit.read_bytes()).hexdigest()
        for mode in ("sight", "escort"):
            study = [
                {k: float(r[k]) for k in ("time", "first", "wing", "hit", "deaths")}
                | {k: int(r[k]) for k in ("timeout", "case", "seed")}
                for r in read_csv(pursuit)
                if r["mode"] == mode
            ]
            keys = {(r["case"], r["seed"]) for r in study}
            if keys != {(r[2], r[3]) for r in history()} or len(study) != len(keys):
                raise ValueError("unpaired historical study")
            if mode == "sight":
                controls = {(r["case"], r["seed"]): r for r in study}
            summaries.append(summarize(mode + "-study", study))
    trials = []
    for mode in MODES:
        rows = [simulate(r, mode) for r in specs]
        if mode == "sight" and controls:
            for r in rows:
                prior = controls[r["case"], r["seed"]]
                if any(
                    round(r[k], 5) != prior[k]
                    for k in ("time", "first", "deaths", "timeout", "wing", "hit")
                ):
                    raise ValueError("old control changed")
        summaries.append(summarize(mode, rows))
        trials += rows
        print(mode, len(rows), flush=True)
    csvfile(out / "trials.csv", trials)
    csvfile(out / "summary.csv", summaries)
    (out / "plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    parser.add_argument(
        "--archive", type=Path, help="Original eight-brush evidence.zip"
    )
    parser.add_argument("--pursuit", type=Path, help="Original pace_test trials.csv")
    args = parser.parse_args()
    run(args.out, args.archive, args.pursuit)
