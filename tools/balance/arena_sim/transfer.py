"""Back-test the abstract crossover on the controller's rosters, fog and solo-camp constraints."""

import csv
import json
import sys
from dataclasses import replace
from hashlib import sha256
from math import dist
from pathlib import Path
from statistics import mean

from audit import csvfile, load, ratio
from check_study import contrasts, extra
from crossover import Conservative, definitions, identity
from last_hits import Races
from model import Camp
from placement import relocate
from replication import ARCHETYPES, NORMAL

ROOT = Path(__file__).parent
VARIANTS = ("proxy", "vision", "payment", "dispatch")
OFFSETS = (0, 211, 977, 1429)


class Scouted(Camp):
    """Knowing a marker and seeing the kill are different. Only crab has a global timer."""

    def observe(self, side, t, visible):
        if visible:
            super().observe(side, t, True)

    def clear(self, side, t):
        prior = self.known[1 - side]
        super().clear(side, t)
        self.known[1 - side] = prior


class Dispatch(Races):
    """Proxy for personal risk checks and the team's single spare seat."""

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        if not super().feasible(
            h, c, heroes, known, walk, pressure, hazard, attackers, allies
        ):
            return False
        if c.site.kind == "crab":
            return True
        if h.heal or allies or hazard:
            return False
        if self.t < 35:
            return c.mob.first == 20 and c.site.side == h.side
        ongoing = h.job >= 0 and self.camps[h.job] is c
        if not ongoing and (
            h.hp < h.maxhp * 0.62
            or any(dist(h.pos, e.pos) < 15 for e in known)
            or c.mob.first >= 40
            and (h.xp < 1035 or h.hp < h.maxhp * 0.72)
            or walk > 110
            or any(
                a != h and a.job >= 0 and dist(a.pos, self.camps[a.job].pos) < 16
                for a in heroes
            )
        ):
            return False
        if h.hp < h.maxhp * 0.4:
            return False
        point = self.board.nodes[self.front[h.side]]
        ready = 0
        for ally in heroes:
            if ally == h:
                continue
            near = sum(dist(ally.pos, e.pos) < 17 for e in known)
            if near and (
                ally.hp < ally.maxhp * 0.55
                or near >= 3
                or near == 2
                and ally.hp < ally.maxhp * 0.72
            ):
                return False
            if (
                ally.hp >= ally.maxhp * 0.48
                and min(ally.distance(self.board, node) for node in self.board.lane)
                <= 18
                and dist(ally.pos, point) < (27 if pressure else 45)
            ):
                ready += 1
        return ready >= (1 if self.adaptive and not pressure and not attackers else 2)

    def cover_value(self, *args):
        return super().cover_value(*args) if self.adaptive else 0

    def opportunity(self, *args):
        return super().opportunity(*args) if self.adaptive else 1


def panel():
    """Input rows are controller cases, never used to choose actions or award income."""
    with (ROOT / "field_reference.csv").open(encoding="utf-8-sig") as f:
        reference = list(csv.DictReader(f))
    cases = {}
    for row in reference:
        if cases.setdefault(row["group"], row["case"]) != row["case"]:
            raise ValueError("mixed roster")
    if len(cases) != 4 or sorted((r["cell"], r["group"]) for r in reference) != sorted(
        (key, group) for key, *_ in definitions() for group in cases
    ):
        raise ValueError("unmatched controls")
    return reference, cases


def setup(config, variant, case, offset):
    _, rules, adaptive, eco = config
    ids, seed, blue, red, *reverse = case.split("-")
    lineup = [ARCHETYPES[k] for k in ids.split(",")]
    teams = [lineup[:3], lineup[3:]]
    ctor = Dispatch if variant == "dispatch" else Races if adaptive else Conservative
    game = ctor(
        rules,
        ("balanced", "balanced"),
        teams[::-1] if reverse else teams,
        int(seed) + offset,
        bool(reverse),
        profile=NORMAL,
        tiers=(blue, red),
    )
    game.adaptive = adaptive
    if rules.layout == "fork":
        relocate(game, "jade")
        for i, c in enumerate(game.camps):
            if c.site.kind not in ("spring", "forge"):
                continue
            site = c.site
            if not eco:
                site = replace(site, kind="walker" if site.kind == "spring" else "jade")
            game.camps[i] = trial = (Camp if variant == "proxy" else Scouted)(
                site, game.board
            )
            if variant in ("payment", "dispatch") and site.kind == "forge":
                trial.mob = replace(trial.mob, gold=115, xp=295)
    return game


def run(out):
    reference, cases = panel()
    out.mkdir(parents=True, exist_ok=False)
    plan = {
        "variants": [
            variant + "-" + c[0] for variant in VARIANTS for c in definitions()
        ],
        "per_variant": len(cases) * len(OFFSETS),
        "rosters": cases,
        "offsets": OFFSETS,
        "sources": identity()
        | {
            name: sha256((ROOT / name).read_bytes()).hexdigest()
            for name in (
                "transfer.py",
                "field_reference.csv",
                "check_study.py",
                "audit.py",
            )
        },
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))
    path = out / "games.jsonl"
    with path.open("w") as f:
        for n, (group, case) in enumerate(cases.items()):
            for i, offset in enumerate(OFFSETS):
                for config in definitions():
                    for variant in VARIANTS:
                        raw = setup(config, variant, case, offset).run()
                        raw.update(
                            case=n * len(OFFSETS) + i,
                            design=variant + "-" + config[0],
                            draft=group,
                            seed=int(case.split("-")[1]) + offset,
                            swap=case.endswith("-swap"),
                            styles=["balanced"] * 2,
                        )
                        print(json.dumps(raw, separators=(",", ":")), file=f)
            print("finished block", group, flush=True)
    (out / "complete.sha256").write_text(sha256(path.read_bytes()).hexdigest())
    groups = load(out)
    comparisons = []
    effects = []
    checks = []
    for variant in VARIANTS:
        cells = {key: groups[variant + "-" + key] for key, *_ in definitions()}
        for row in contrasts(cells):
            effects.append({"model": variant, **row})
        for r in reference:
            subset = [g for g in cells[r["cell"]] if g["draft"] == r["group"]]
            if len(subset) != len(OFFSETS):
                raise ValueError("missing replicate")

            def wing(g):
                return ratio(
                    g.get("north", 0) + g.get("south", 0),
                    sum(g.get(k, 0) for k in ("north", "south", "lane", "crab")),
                )

            observed = float(r["other"])
            prediction = mean(map(wing, subset))
            comparisons.append(
                {
                    "model": variant,
                    "cell": r["cell"],
                    "group": r["group"],
                    "observed": observed,
                    "predicted": prediction,
                    "error": prediction - observed,
                    "seconds": float(r["time"]),
                    "projected": mean(g["seconds"] for g in subset),
                }
            )
        for key, cell in cells.items():
            m = extra(cell)
            checks.append(
                {
                    "model": variant,
                    "cell": key,
                    "camp": m["camp_outside"],
                    "cover": m["line_outside"],
                    "boss": m["boss_outside"],
                    "support": m["guard_net"],
                    "lost": m["lost"],
                    "whole": m["empty_packs"],
                    "incomplete": sum(g["winner"] < 0 for g in cell),
                }
            )
    csvfile(out / "predictions.csv", comparisons)
    csvfile(out / "contrasts.csv", effects)
    csvfile(out / "actions.csv", checks)
    csvfile(out / "errors.csv", errors(comparisons))


def errors(rows):
    for variant in VARIANTS:
        for cell in ("all", "garden", "fork"):
            local = [
                x
                for x in rows
                if x["model"] == variant
                and (
                    cell == "all" or x["cell"][0] == ("0" if cell == "garden" else "1")
                )
            ]
            yield {
                "model": variant,
                "layout": cell,
                "observed": mean(r["observed"] for r in local),
                "predicted": mean(r["predicted"] for r in local),
                "bias": mean(r["error"] for r in local),
                "mae": mean(abs(r["error"]) for r in local),
                "durationMae": mean(abs(r["seconds"] - r["projected"]) for r in local),
            }


if __name__ == "__main__":
    run(Path(sys.argv[1]))
