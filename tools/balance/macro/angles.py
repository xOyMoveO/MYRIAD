"""Compare hit geometry and the route actually executed in two matched sets of single games."""
import argparse
import json
from collections import Counter
from pathlib import Path

if __package__:
    from .review import compare, read
else:
    from review import compare, read


def ledger(seats):
    counts, proposals, stops = Counter(), Counter(), Counter()
    kinds = {key: Counter() for key in ("cut", "side", "hide", "corner")}
    for seat in seats:
        angles = seat["angles"]
        for field in ("entries", "rear", "crossfire", "opposed", "near"):
            counts[field] += angles[field]
        for field in ("brushInsideTicks", "brushHoldTicks", "aliveTicks", "basicAccepted", "heroDamage"):
            counts[field] += seat[field]
        counts["skills"] += sum(seat["skillAccepted"])
        proposals.update(angles["decisions"])
        for trip in angles["journeys"]:
            kind = kinds[trip["route"]]
            kind["taken"] += 1
            for key in ("reached", "wait", "release", "contact"):
                if trip[key] >= 0:
                    if trip[key] < trip["start"]:
                        raise ValueError("receipt before departure")
                    kind[key] += 1
            kind["waitTicks"] += trip["waiting"]
            kind["concealedTicks"] += trip.get("concealed", 0)
            if trip.get("concealed", 0):
                kind["concealedWaits"] += 1
                kind["hiddenHits"] += int(trip["contact"] >= 0)
            if trip["contact"] >= 0:
                if not 0 <= trip["release"] <= trip["contact"] <= trip["release"] + 50:
                    raise ValueError("hit without a timely handoff")
                for key in ("crossed", "behind", "assisted", "angled"):
                    kind[key] += int(trip.get(key, False))
            if trip["release"] < 0:
                stops[trip.get("stop", "open")] += 1
    if not counts["opposed"] <= counts["crossfire"] <= counts["near"] <= counts["entries"]:
        raise ValueError("inconsistent angles")
    return dict(outcomes=counts, decisions=proposals, routes=kinds, stopped=stops)


def summarize(folder, before, after, keys):
    results = {}
    all_seats = {before: [], after: []}
    for key in keys:
        dirs = {name: folder / (name + "-" + key) for name in all_seats}
        # Require identical terrain, rules, build choices, sides, tiers, seed and natural crystal endings.
        pair = compare(dirs[before], dirs[after])
        results[key] = {}
        for name, d in dirs.items():
            info = pair["before" if name == before else "after"]
            seats = read(next(d.glob("summaries/*.json")))["seats"]
            results[key][name] = dict(version=info["source"], seconds=info["seconds"], winner=info["winner"],
                                      **ledger(seats))
            all_seats[name].extend(seats)
    results["all"] = {name: ledger(seats) for name, seats in all_seats.items()}
    return results


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("folder", type=Path)
    cli.add_argument("--before", default="before")
    cli.add_argument("--after", default="after")
    cli.add_argument("--keys", nargs="+", default=["ch", "cf", "ch2", "cf2"])
    args = cli.parse_args()
    print(json.dumps(summarize(args.folder, args.before, args.after, args.keys), indent=2, ensure_ascii=False))
