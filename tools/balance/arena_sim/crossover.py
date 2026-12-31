"""Three-factor crossover, including a proxy for the legacy lane-cover policy."""

import json
import sys
from dataclasses import asdict, replace
from hashlib import sha256
from itertools import product
from math import dist
from pathlib import Path

from experiment import DRAFTS, cases
from last_hits import Races, signature
from placement import relocate
from replication import BASES, CANDIDATE, NORMAL, TRIALS


class Conservative(Races):
    """Proxy only. All contestants still use the same combat and route model."""

    def cover_value(self, h, assigned, pressure, pushing, attackers):
        return 0.0

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        if not super().feasible(
            h, c, heroes, known, walk, pressure, hazard, attackers, allies
        ):
            return False
        if self.t < 35 or c.site.kind == "crab":
            return True
        if hazard or walk > 76 or any(dist(h.pos, e.pos) < 15 for e in known):
            return False
        if c.mob.first >= 40 and h.xp < 1035:
            return False
        if any(
            a.hp < a.maxhp * 0.55 and any(dist(a.pos, e.pos) < 17 for e in known)
            for a in heroes
        ):
            return False
        front = self.board.nodes[self.front[h.side]]
        ready = sum(
            a != h
            and a.hp >= a.maxhp * 0.48
            and dist(a.pos, front) < (27 if pressure else 45)
            for a in heroes
        )
        return ready >= 2

    def opportunity(self, h, c, assigned, work, back, allies):
        return 1.0


def definitions():
    for new, eco, adaptive in product((False, True), repeat=3):
        key = "".join(str(int(k)) for k in (new, eco, adaptive))
        geometry = CANDIDATE if new else BASES["garden"]
        supply = CANDIDATE if eco else BASES["garden"]
        # A new site with no resource mechanism is still a contestable medium
        # monster. The geometry-only control uses the same gold/XP schedule.
        yield (
            key,
            replace(
                geometry,
                pool=supply.pool,
                relief=supply.relief,
                bounty=supply.bounty,
                siege_wave=supply.siege_wave,
                wave=supply.wave,
                supply=supply.supply,
            ),
            adaptive,
            eco,
        )


def matchup(r, adaptive, eco, row):
    duel, teams, draft, seed, swap = row
    styles = duel[::-1] if swap else duel
    game = (Races if adaptive else Conservative)(
        r, styles, teams[::-1] if swap else teams, seed, swap, profile=NORMAL
    )
    if r.layout == "fork":
        relocate(game, "jade")
        if not eco:
            # Remove the spring heal and forge wave bonus without changing
            # their position. Combat and payment use ordinary V3 camp types.
            from model import Camp

            for i, c in enumerate(game.camps):
                if c.site.kind in ("spring", "forge"):
                    kind = "walker" if c.site.kind == "spring" else "jade"
                    game.camps[i] = Camp(replace(c.site, kind=kind), game.board)
    raw = game.run()
    raw.update(draft=draft, seed=seed, swap=swap, styles=styles)
    return raw


def identity():
    return {
        **signature(),
        "crossover.py": sha256(Path(__file__).read_bytes()).hexdigest(),
    }


def run(out):
    rows = list(cases(TRIALS, range(4), (37273, 39839, 40483)))
    out.mkdir(parents=True, exist_ok=False)
    labels = {
        key: {"rules": asdict(r), "adaptive": adaptive, "economy": eco}
        for key, r, adaptive, eco in definitions()
    }
    plan = {
        "panel": "crossover",
        "code": identity(),
        "variants": labels,
        "per_variant": len(rows),
        "drafts": DRAFTS,
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))
    with (out / "games.jsonl").open("w") as f:
        for key, r, adaptive, eco in definitions():
            for i, row in enumerate(rows):
                result = matchup(r, adaptive, eco, row)
                result.update(design=key, case=i)
                f.write(
                    json.dumps(result, separators=(",", ":"), allow_nan=False) + "\n"
                )
            f.flush()
            print(key, len(rows), flush=True)
    if identity() != plan["code"]:
        raise ValueError("revision drift")
    (out / "complete.sha256").write_text(
        sha256((out / "games.jsonl").read_bytes()).hexdigest() + "\n"
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]) / "crossover")
