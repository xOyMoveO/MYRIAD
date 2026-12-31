"""Short player route counterexamples. No policy, random draw or match clock."""

import json
import sys
from copy import deepcopy
from hashlib import sha256
from itertools import product
from math import dist, sqrt
from pathlib import Path
from statistics import mean

from access import NAMES, geometry
from audit import csvfile
from model import STEP
from relay_study import signature
from replication import NORMAL, ROOT
from terrain import along

DESIGNS = (*NAMES, "elbows")
PANEL = tuple(product((45, 60, 90), (1.5, 3), (4.2, 5.4)))
EPS = 1e-8


def layout(name):
    if name != "elbows":
        return geometry(name)
    # Keep both lateral entrances but close the last direct middle shortcut.
    # Never mutate the cached graph used by the other interventions.
    board, spec = deepcopy(geometry("sides"))
    mid, north = spec["middle"], spec["sites"][0]
    board.edges.remove((mid, north))
    for a, b in ((mid, north), (north, mid)):
        board.links[a] = [(j, d) for j, d in board.links[a] if j != b]
    board.routes = [board.shortest(i) for i in range(len(board.nodes))]
    board.cost = [[x[0] for x in row] for row in board.routes]
    return board, dict(spec, id=name, name="双侧折口", edges=board.edges)


def span(a, b, circles):
    """Interval along one road inside all discs, including tangencies."""
    length = dist(a, b)
    ux, uy = (b[0] - a[0]) / length, (b[1] - a[1]) / length
    low, high = 0, length
    for (x, y), r in circles:
        dx, dy = x - a[0], y - a[1]
        center = dx * ux + dy * uy
        delta = r * r - (dx * uy - dy * ux) ** 2
        if delta < -EPS:
            return None
        offset = sqrt(max(delta, 0))
        low, high = max(low, center - offset), min(high, center + offset)
        if low > high + EPS:
            return None
    return low, high


def road_points(board, spec, payout=None):
    """Split roads where a player enters camp range or a central payout."""
    mid, (north, south) = spec["middle"], spec["sites"]
    circles = [
        (payout or board.nodes[mid], 24),
        (board.nodes[north], 10),
        (board.nodes[south], 10),
    ]
    graph = deepcopy(board)
    for i, j in board.edges:
        a, b = board.nodes[i], board.nodes[j]
        length = dist(a, b)
        cuts = {
            t
            for circle in circles
            for t in span(a, b, [circle]) or ()
            if EPS < t < length - EPS
        }
        # Separate points at geometric road crossings preserve connectivity.
        # Keeping the original edge in parallel does not shorten the path.
        prev, last = i, 0
        for t in sorted(cuts):
            new = len(graph.nodes)
            graph.nodes.append(along(a, b, t))
            graph.links.append([(prev, t - last)])
            graph.links[prev].append((new, t - last))
            prev, last = new, t
        if cuts:
            graph.links[prev].append((j, length - last))
            graph.links[j].append((prev, length - last))
    cost = [[d for d, _ in graph.shortest(i)] for i in range(len(graph.nodes))]
    zones = [
        [i for i, p in enumerate(graph.nodes) if dist(p, center) <= radius + EPS]
        for center, radius in circles
    ]
    return cost, zones


def paths(cost, spec, zones):
    """Pick the same firing point for arrival, stationary attack and departure."""
    mid = spec["middle"]
    pay, north, south = zones
    pairs = list(product(north, south))

    def approach(start):
        return [min(cost[start][i] for i in gate) for gate in (north, south)]

    def sweep(starts):
        walk = {i: min(cost[s][i] for s in starts) for i in north + south}
        return min(walk[a] + cost[a][b] + walk[b] for a, b in pairs)

    return {
        "central": approach(mid),
        "flank": [approach(i) for i in spec["flank"]],
        "sweep": sweep([mid]),
        "share": sweep(pay),
        "cross": min(cost[a][b] for a, b in pairs),
        "pair": min(min(cost[mid][a], cost[mid][b]) + cost[a][b] for a, b in pairs),
    }


def control(point, ranged, team, clear, notice, speed):
    """Independent threats, simultaneous threats, and uncontested harvest."""

    def spare(distance):
        return clear - notice - distance / speed

    out = {}
    for label, route in (("", point), ("range", ranged)):
        for key in ("sweep", "share"):
            total = 2 * clear + route[key] / speed
            field = label + key.title() if label else key
            out[field + "S"] = total
            out[field + "40"] = int(total <= 40 + EPS)
    central = point["central"]
    # Both alerts at t=0. The controller can choose either order. A full
    # action on both targets requires two distinct stationary intervals.
    either = spare(max(ranged["central"]))
    pair = spare(ranged["pair"])
    return {
        **out,
        "northReach": int(spare(central[0]) >= -EPS),
        "southReach": int(spare(central[1]) >= -EPS),
        "bothReach": int(spare(max(central)) >= -EPS),
        "flankReach": int(spare(max(point["flank"][1 - team])) >= -EPS),
        "pairReach": int(spare(point["pair"]) >= -EPS),
        "pairMarginS": spare(point["pair"]),
        "rangeBothReach": int(either >= -EPS),
        "rangeBothAction": int(either + EPS >= STEP),
        "rangePairReach": int(pair >= -EPS),
        "rangePairAction": int(pair + EPS >= 2 * STEP),
        "rangePairMarginS": pair - 2 * STEP,
    }


def exchange(board, spec, ranged, team, first, clear, notice, speed):
    """Controller opens first at t=0. Trader hears this and takes the other."""
    a, b = spec["sites"][first], spec["sites"][1 - first]
    tower = spec["tower"][team]
    flank = spec["flank"][team]
    cost = board.cost
    x, y = board.nodes[tower][0], board.nodes[b][1]
    # A possible allied rendezvous, not a safe zone or a guaranteed ally.
    camps = (c["node"] for c in spec["camps"])
    cover = min(
        (i for i in camps if board.nodes[i][0] * x > 0 and board.nodes[i][1] * y > 0),
        key=lambda i: cost[b][i],
    )
    setup = cost[flank][b] / speed
    out = {"coverNode": cover, "setupS": setup}
    for move, attack in (("stage", notice), ("rotate", notice + setup)):
        # The trader waits for the first hit cue even if already staged.
        # The controller can anticipate the exit and route there directly
        # on clearing, or abort even earlier upon hearing the counter-hit.
        out[move + "StartS"] = attack
        leave = min(clear, attack + notice)
        out[move + "BreakCost"] = 1 - leave / clear if leave < clear else 0.0
        # Sensitivity: a ranged controller chooses a near edge of the first
        # target and needs one full attack interval before the trader clears.
        spare = attack + clear - leave - ranged["cross"] / speed - STEP
        out[move + "BreakActionS"] = spare
        out[move + "BreakAction"] = int(spare >= -EPS)
        for choice, depart in (("", clear), ("Break", leave)):
            for key, dest in (("Claim", b), ("Cover", cover), ("Exit", tower)):
                # Equal speed: intercepting anywhere on the return path
                # implies the pursuer can reach its endpoint at least as soon.
                lead = depart - attack - clear + (cost[a][dest] - cost[b][dest]) / speed
                label = move + choice + key
                out[label + "S"] = lead
                out[label] = int(lead > EPS)
    return out


def options(board, spec, hp):
    cost, zones = road_points(board, spec)
    point = paths(cost, spec, [zones[0], *[[i] for i in spec["sites"]]])
    ranged = paths(cost, spec, zones)
    for dps, notice, speed in PANEL:
        for team, first in product((0, 1), repeat=2):
            conditions = (hp / dps, notice, speed)
            yield {
                "name": spec["id"],
                "hp": hp,
                "dps": dps,
                "notice": notice,
                "speed": speed,
                "team": team,
                "first": ("north", "south")[first],
                **control(point, ranged, team, *conditions),
                **exchange(board, spec, ranged, team, first, *conditions),
            }


def overlaps(board, spec):
    """Length of valid road, not dwell probability. Separate fixed and moving fronts."""
    for offset in range(-24, 25, 4):
        center = board.length / 2 + offset
        pos = board.point(center)
        reach = NORMAL.advance * STEP / 2
        lo, hi = center - reach, center + reach
        # A disc is convex. Testing the ends and all intervening lane
        # corners covers the entire two-second passage in either direction.
        travel = [lo, hi, *(s for s in board.s if lo < s < hi)]
        cost, zones = road_points(board, spec, pos)
        seconds = 2 * 825 / 60 + paths(cost, spec, zones)["share"] / 5.4
        for wing, site in zip(("north", "south"), spec["sites"], strict=True):

            def length(points, gate=site):
                circles = [(board.nodes[gate], 10)] + [
                    (board.point(s), 24) for s in points
                ]
                return sum(
                    max(0, interval[1] - interval[0])
                    for i, j in board.edges
                    if (interval := span(board.nodes[i], board.nodes[j], circles))
                )

            yield {
                "name": spec["id"],
                "offset": offset,
                "wing": wing,
                "staticRoad": length([center]),
                "movingRoad": length(travel),
                "sweepS": seconds,
                "spareS": 40 - seconds,
            }


def summarize(rows):
    # The four direction/side probes per setting are not four more trials.
    return {
        "name": rows[0]["name"],
        "hp": rows[0]["hp"],
        "n": len(PANEL),
        "routes": len(rows),
        **{
            key: mean(r[key] for r in rows)
            for key in list(rows[0])[7:]
            if key != "coverNode" and not key.endswith(("S", "Cost"))
        },
    }


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    plan = {
        "sources": signature()
        | {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in ("access.py", "wing_options.py")
        },
        "maps": [],
        "units": "Seconds, blocks, damage/s. Equal DPS and speed within a setting.",
        "n": "12 settings per HP. Average both directions and both teams equally. Fractions, not probabilities.",
        "control": "sweep40: unopposed middle -> both -> middle within 40s. share40 allows any road point within 24 blocks of middle at each end, for two hypothetical stationary payments.",
        "reach": "bothReach/flankReach: can choose either race from middle/own flank. pairReach: can touch both in one simultaneous split, zero dwell. Ties count as contact.",
        "trade": "Controller starts first at t=0. Trader on team 0 west/1 east responds after notice from opposite gate (stage) or own flank (rotate). setupS is prior positioning time saved.",
        "departure": "Controller aims directly at one destination after clearing first. Break permits leaving at the earlier counter-hit cue plus notice. BreakCost is fraction of first target HP still alive.",
        "margin": "Positive trader lead in seconds at other target clear (Claim), same-wing allied-side camp (Cover), or outer tower (Exit). Each pursuer destination is an independent best response.",
        "range": f"Point contact by default. range* permits stationary hits within 10 blocks (jungle cap). Action needs {STEP}s per target. BreakActionS is the pursuing controller's spare time for a ranged hit before the trader clears, positive favors controller.",
        "overlap": f"overlap.csv: blocks of road from which a stationary player can fire within 10 and share within 24. Signed lane offset. Moving front centered on offset travels {NORMAL.advance * STEP} blocks over {STEP}s. sweepS is a separate 825/60/5.4 two-target trip with payouts at the same fixed offset, 40s apart.",
        "limits": "No skills, combat, visibility simulation or allies. Exit races use point contact only. Arrival is an opportunity; no guaranteed denial, safety, income or wave coverage.",
    }
    raw, summaries, overlap = [], [], []
    for name in DESIGNS:
        board, spec = layout(name)
        plan["maps"].append(spec)
        overlap.extend(overlaps(board, spec))
        for hp in (550, 825):
            rows = list(options(board, spec, hp))
            raw.extend(rows)
            summaries.append(summarize(rows))
    csvfile(out / "overlap.csv", overlap)
    csvfile(out / "options.csv", raw)
    csvfile(out / "summary.csv", summaries)
    (out / "plan.json").write_text(json.dumps(plan, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    run(Path(sys.argv[1]))
