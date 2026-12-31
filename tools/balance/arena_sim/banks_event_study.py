"""Public event clock, alternative player routes and fixed-position patrol sightings."""

import csv
import json
import sys
from hashlib import sha256
from itertools import islice, pairwise, product
from math import ceil, dist
from pathlib import Path
from random import Random

from audit import csvfile
from banks import footprints
from banks_movement import JUMP_SPEED, steps, travel_time
from banks_passes import PASSES, geometry
from terrain import along
from wing_options import span

ROOT = Path(__file__).parent
STANDARD = json.loads((ROOT / "banks_events.json").read_bytes())
RULES = json.loads((ROOT / "banks_starfall.json").read_bytes())
CLOCK, CARDS = RULES["clock"], RULES["draw"]["cards"]
SUPPLY, PATROL = RULES["supply"], RULES["patrol"]
ASSIGNMENT = RULES["draw"]["assignment"]
TPS = CLOCK["ticksPerSecond"]
SPEEDS = (("walk", 4.2), ("walk", 5.4), ("jump", JUMP_SPEED))


def compare_rules(standard, starfall):
    """Changing one patrol card must not silently change either shared effect."""
    for key in ("clock", "supply", "patrol"):
        if standard[key] != starfall[key]:
            raise ValueError(f"event control mismatch: {key}")
    for section, keys in (
        (
            "draw",
            (
                "selection",
                "refill",
                "drawAt",
                "preselectNext",
                "authority",
                "independentOf",
                "sharedBy",
            ),
        ),
        ("checkpoint", ("restore", "clock", "supply", "patrol", "payout")),
    ):
        for key in keys:
            if standard[section][key] != starfall[section][key]:
                raise ValueError(f"event control mismatch: {section}.{key}")


def standard_rows(now, seed):
    """Keep 6aea7864's draw stream and column format for the recommended deck."""
    rng = Random(seed)
    cards = STANDARD["draw"]["cards"]
    clock = STANDARD["clock"]
    pool = []
    t = clock["firstReveal"]
    while t <= now:
        if not pool:
            pool = cards.copy()
        card = rng.choice(pool)
        pool.remove(card)
        yield {
            "reveal": t,
            "start": t + clock["notice"],
            "card": card,
            "chance": 1 / (len(pool) + 1),
            "remaining": tuple(pool or cards),
        }
        t += clock["interval"]


def check_standard(path, seed):
    rows = list(standard_rows(1200, seed))
    if not path.exists():
        csvfile(path, rows)
    with path.open(encoding="utf-8-sig", newline="") as f:
        saved = list(csv.DictReader(f))
    expected = [dict(r, chance=round(r["chance"], 5)) for r in rows]
    if saved != [{k: str(v) for k, v in row.items()} for row in expected]:
        raise ValueError("standard-clock.csv differs from the 6aea7864 replay")


def deck(seed):
    """Serializable server-side example. Card and bank draws have separate streams."""
    return {
        "next_reveal_tick": CLOCK["firstReveal"] * TPS,
        "remaining_set": CARDS.copy(),
        "assigned_banks": {},
        "private_random_state": [seed, 0],
        "current_card": None,
        "current_bank": None,
        "start_tick": None,
    }


def public_view(state, tick):
    """Reconnecting reads only already published information, never a random draw."""
    start = state["start_tick"]
    if start is not None and tick < start - CLOCK["notice"] * TPS:
        raise ValueError("cannot read a newer checkpoint for an earlier tick")
    return {
        "card_catalog": CARDS.copy(),
        "current_card": state["current_card"],
        "current_bank": state["current_bank"],
        "remaining_set": state["remaining_set"].copy(),
        "assigned_banks": state["assigned_banks"].copy(),
        "countdown": max(0, start - tick) / TPS if start is not None else None,
    }


def meteor_phase(state, tick):
    """Derive the state at restore. No replay of an impact or extension of expiry."""
    if state["current_card"] != "meteor":
        return None
    age = tick - state["start_tick"]
    if not -CLOCK["notice"] * TPS <= age < RULES["meteor"]["duration"] * TPS:
        return None
    if age < -RULES["meteor"]["approach"] * TPS:
        return "notice"
    return "approach" if age < 0 else "active"


def reveal(state, tick, choose=None, assign=None):
    """Advance once at the scheduled notice. The optional draws enumerate fixtures."""
    if tick != state["next_reveal_tick"]:
        return None
    seed, ordinal = state["private_random_state"]
    pool = state["remaining_set"]
    chance = 1 / len(pool)
    choose = choose or Random(f"{seed}/card/{ordinal}").choice
    card = choose(tuple(pool))
    if card not in pool:
        raise ValueError("card unavailable")
    banks = state["assigned_banks"]
    bank_chance = 1
    if card in ASSIGNMENT["fixed"]:
        bank = ASSIGNMENT["fixed"][card]
    else:
        if not banks:
            group = ordinal // len(CARDS)
            assign = assign or Random(f"{seed}/bank/{group}").choice
            options = tuple(ASSIGNMENT["banks"])
            bank_chance = 1 / len(options)
            index = options.index(assign(options))
            other = next(c for c in ASSIGNMENT["paired"] if c != card)
            banks.update({card: options[index], other: options[1 - index]})
        bank = banks[card]

    state["current_card"] = card
    state["current_bank"] = bank
    state["start_tick"] = tick + CLOCK["notice"] * TPS
    state["private_random_state"][1] += 1
    state["next_reveal_tick"] += CLOCK["interval"] * TPS
    pool.remove(card)
    reset = not pool
    if reset:
        pool.extend(CARDS)
        banks.clear()
    return {
        "reveal": tick // TPS,
        "start": state["start_tick"] // TPS,
        "card": card,
        "bank": bank,
        "chance": chance,
        "bankChance": bank_chance,
        "jointChance": chance * bank_chance,
        "remaining": tuple(pool),
        "assigned": banks.copy(),
        "reset": int(reset),
    }


def reveals(now, choose=None, assign=None, *, seed=29417):
    """Only advance the published prefix. No preselection of a future card or bank."""
    state = deck(seed)
    while state["next_reveal_tick"] <= now * TPS:
        yield reveal(state, state["next_reveal_tick"], choose, assign)


def clock_rows(now, seed):
    for row in reveals(now, seed=seed):
        yield row | {k: json.dumps(row[k]) for k in ("remaining", "assigned")}


def approach(board, start, site):
    """First point of the closed disc on any road, even a diagonal."""
    best = float("inf")
    radius = SUPPLY["radius"]
    for i, j in board.edges:
        a, b = board.nodes[i], board.nodes[j]
        interval = span(a, b, [(site, radius)])
        if interval is not None:
            lo, hi = interval
            best = min(
                best, board.cost[start][i] + lo, board.cost[start][j] + dist(a, b) - hi
            )
    if best == float("inf"):
        raise ValueError("unreachable supply")
    return best


def travel(blocks, mode, speed):
    if mode == "jump":
        return travel_time(blocks, mode="jump", ms=0.10, departure=False)
    return ceil(blocks / speed * TPS - 1e-8) / TPS


def supplies():
    # First notice follows the first pass opening. Later notices have both.
    for roads in ("north", "south", "both"):
        b, spec = geometry(roads)
        for bank, side in product(SUPPLY["sites"], (0, 1)):
            origins = {
                "middle": spec["middle"],
                "flank": spec["flank"][side],
                "mouth": b.nodes.index(PASSES[bank][side][0]),
                "tower": spec["tower"][side],
            }
            sites = SUPPLY["sites"][bank]
            for name, start in origins.items():
                own, rival = (approach(b, start, sites[k]) for k in (side, 1 - side))
                for (mode, speed), reaction in product(
                    SPEEDS, (1.5, 3, CLOCK["notice"])
                ):
                    home_at, away_at = (
                        max(0, reaction + travel(d, mode, speed) - CLOCK["notice"])
                        for d in (own, rival)
                    )
                    finish = home_at + SUPPLY["channel"]
                    yield {
                        "bank": bank,
                        "roads": roads,
                        "side": side,
                        "origin": name,
                        "mode": mode,
                        "speed": speed,
                        "reaction": reaction,
                        "ownBlocks": own,
                        "rivalBlocks": rival,
                        "ownAt": home_at,
                        "rivalAt": away_at,
                        "ownFinish": finish,
                        "swap": int(finish < SUPPLY["duration"]),
                        "contest": int(away_at <= finish < SUPPLY["duration"]),
                        "vsStaged": int(away_at <= SUPPLY["channel"]),
                    }


def rolling(blocks):
    # Favour the runner: leave the first disc at full speed on the best
    # phase of the twelve-tick jump cycle, even while completing a claim.
    end = 480 + 24 + ceil(blocks * TPS / JUMP_SPEED)
    samples = [s.blocks for s in islice(steps(), 480, end)]
    return (
        min(
            next(
                j - i
                for j in range(i + 1, len(samples))
                if samples[j] - samples[i] >= blocks
            )
            for i in range(12)
        )
        / TPS
    )


def double_claims():
    # Both banks have straight, uninterrupted roads between the inner edges.
    for bank, pair in SUPPLY["sites"].items():
        gap = dist(*pair) - 2 * SUPPLY["radius"]
        for mode, speed in SPEEDS:
            duration = 2 * SUPPLY["channel"] + travel(gap, mode, speed)
            fastest = 2 * SUPPLY["channel"] + (
                rolling(gap) if mode == "jump" else travel(gap, mode, speed)
            )
            yield {
                "bank": bank,
                "mode": mode,
                "speed": speed,
                "gap": gap,
                "seconds": duration,
                "possible": int(duration < SUPPLY["duration"]),
                "rollingSeconds": fastest,
                "rollingPossible": int(fastest < SUPPLY["duration"]),
            }


def on_path(points, distance):
    for a, b in pairwise(points):
        length = dist(a, b)
        if distance <= length:
            return along(a, b, distance)
        distance -= length
    return tuple(points[-1])


def lamps(bank, t):
    path = PATROL["east"][bank]
    distance = sum(dist(a, b) for a, b in pairwise(path)) * t / PATROL["duration"]
    x, z = on_path(path, distance)
    return (-x, z), (x, z)


def snapshot(bank, pulse, position, flags=()):
    """One seat at one pulse, for the opposing team. Both beams yield one marker."""
    if pulse not in PATROL["pulses"] or set(flags).intersection(PATROL["exclude"]):
        return None
    if any(dist(p, position) <= PATROL["radius"] for p in lamps(bank, pulse)):
        return tuple(position), pulse + PATROL["display"]
    return None


def brushes(bank):
    for kind, x, z, w, h in footprints():
        if kind != "brush" or (z < 0) != (bank == "north"):
            continue
        for point in product(
            range(x - w // 2, x + w // 2 + 1), range(z - h // 2, z + h // 2 + 1)
        ):
            yield "inner" if abs(x) < 34 else "outer", point


def patrols():
    for bank, t in product(PATROL["east"], PATROL["pulses"]):
        _, (x, z) = lamps(bank, t)
        lit = [group for group, p in brushes(bank) if snapshot(bank, t, p)]
        yield {
            "bank": bank,
            "pulse": t,
            "x": x,
            "z": z,
            "innerCells": lit.count("inner"),
            "outerCells": lit.count("outer"),
            "expires": t + PATROL["display"],
        }


def crossings():
    # Moving against a beam can cross its entire path between two pulses.
    # Start one block outside and continue on the same approach to the rear camp.
    for bank, rear in (("north", (82, -28)), ("south", (81, 28))):
        a, b = PATROL["east"][bank][:2]
        path = [along(a, b, PATROL["radius"] + 1), a, rear]
        for t in PATROL["pulses"]:
            p = on_path(path, 4.2 * t)
            yield {
                "bank": bank,
                "pulse": t,
                "x": p[0],
                "z": p[1],
                "gap": min(dist(p, lamp) for lamp in lamps(bank, t)),
                "detected": int(snapshot(bank, t, p) is not None),
            }


def run(out):
    out.mkdir(parents=True, exist_ok=True)
    seed = 29417
    compare_rules(STANDARD, RULES)
    baseline = out / "standard-clock.csv"
    check_standard(baseline, seed)
    outputs = {baseline.name: sha256(baseline.read_bytes()).hexdigest()}
    for name, rows in (
        ("clock", clock_rows(1200, seed)),
        ("supply", supplies()),
        ("double", double_claims()),
        ("patrol", patrols()),
        ("crossing", crossings()),
    ):
        path = out / f"event-{name}.csv"
        csvfile(path, rows)
        outputs[path.name] = sha256(path.read_bytes()).hexdigest()
    plan = {
        "outputs": outputs,
        "sources": {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in (
                "banks_events.json",
                "banks_starfall.json",
                "banks_event_study.py",
                "banks_movement.py",
                "banks_passes.py",
                "banks_rules.json",
                "banks.py",
                "terrain.py",
                "access.py",
                "audit.py",
                "wing_options.py",
            )
        },
        "clock": "Illustrative public histories through 1200s. Standard replays the original draw stream; starfall uses separate card and bank streams. These are examples, not paired outcomes.",
        "decks": {
            "standard-clock.csv": "banks_events.json",
            "event-clock.csv": "banks_starfall.json",
        },
        "seed": seed,
        "probability": "chance is card probability just before notice. bankChance is conditional on the drawn card. jointChance is their product. Only the first paired draw in each group samples a bank.",
        "published": "remaining and assigned are the public state AFTER the draw. reset=1 refills the pool and clears the pairing; the current card and bank still apply.",
        "history": "Standard retains the 6aea7864 deck with one patrol per shore. The starfall alternative has only one patrol. Timing, supply and patrol rules match exactly.",
        "sites": "Matched mirror starts. Reaction is seconds after notice. 15 means holding position until activation. Approach to 2-block disc on the centreline. Times from activation, wait before opening omitted. No combat or information about the opponent.",
        "swap": "Both pursue their respective near sites. Contest instead approaches the far site no later than an equally fast opponent's finish. vsStaged assumes the opponent already waited there.",
        "speed": "Times rounded up to ticks. Walk at constant speed. Jump starts at rest, base 0.10 without departure boost. Direct route estimates omit turns and collision. Double starts staged, rollingSeconds grants the best settled phase of twelve jump ticks or the same constant walk.",
        "patrol": "Covered brush cell centres on the active bank, 30 per group. Flags exclude invisible, independent and dead players. A marker expires after two seconds.",
        "crossing": "One east-side walk at 4.2 against the beam, then stop at the next camp.",
    }
    (out / "event-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    run(Path(sys.argv[1]))
