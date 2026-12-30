"""Matched 2×2×2 diagnostic for AI policy, jade beast experience and camp layout."""
import argparse
from collections import defaultdict
import itertools
import json
from pathlib import Path
from statistics import fmean

if __package__:
    from . import ai_coordination as coordination, ai_matches as stats
else:
    import ai_coordination as coordination
    import ai_matches as stats

CELLS = tuple(f"{i:03b}" for i in range(8))
AXES = ("AI", "经验", "点位")
SITES = ("west_garden_jade_beast", "east_garden_jade_beast")


def differences(values):
    """Mean paired changes, differences of changes, and their three-way contrast."""
    result = {}
    for n in (1, 2, 3):
        for axes in itertools.combinations(range(3), n):
            # Difference along each selected axis. Average the unselected axes.
            name = " × ".join(AXES[i] for i in axes)
            total = sum(values[k] * (-1) ** sum(k[i] == "0" for i in axes) for k in CELLS)
            result[name] = total / 2 ** (3 - n)
    return result


def metrics(data):
    trips = hits = danger = returns = 0
    kills = [0, 0]
    for seat in data["seats"]:
        activity = seat["campActivity"]
        stats.require(isinstance(activity, dict), "missing_camp_activity")
        for index, site in enumerate(SITES):
            if site not in activity:
                continue
            point = activity[site]
            stats.require(all(type(point[key]) is int and point[key] >= 0 for key in ("trips", "hits", "receipts")),
                          "invalid_point_counters")
            events = [e for e in seat["wingEvents"] if e["point"] == site]
            stats.require(point["receipts"] == len(events), "unmatched_jade_receipt")
            trips += point["trips"]
            hits += point["hits"]
            kills[index] += len(events)
            stats.require(all(e["outcome"] in ("death", "lane", "fountain", "pending") for e in events),
                          "unknown_return")
            danger += sum(e["outcome"] == "death" for e in events)
            returns += sum(e["outcome"] == "lane" for e in events)
        stats.require(all(e["point"] in activity for e in seat["wingEvents"] if e["point"] in SITES),
                      "missing_jade_receipt")
    seconds = data["durationSeconds"]
    return dict(minutes=seconds / 60, trips=trips, hits=hits, west=kills[0], east=kills[1],
                returns=returns, deathsBeforeReturn=danger, killsPerTenMinutes=sum(kills) * 600 / seconds)


def analyze(inputs):
    blocks, fingerprints, maps, xp = defaultdict(dict), {}, {}, {}
    positions = {}
    fixed = None
    seen = set()
    for cell, path in inputs:
        stats.require(cell in CELLS, "invalid_cell")
        path = Path(path)
        manifest = json.loads((path / "manifest.json").read_text(encoding="utf-8"))
        coordination.check_batch(path, manifest)
        stats.require(manifest["tempo"] == "CHERRY_V3" and manifest.get("mapSha256"), "expected_frontline")
        layout, code = manifest["mapSha256"], manifest["sourceFingerprint"]
        stats.require(maps.setdefault(cell[2], layout) == layout, "layout_drift")
        stats.require(fingerprints.setdefault(cell[:2], code) == code, "source_drift")
        rules = json.loads((path / "balance-snapshot.json").read_bytes())["rules"]
        arena = rules["battlefield"]["maps"]["3v3"]
        stats.require(arena["tempoProfile"]["value"] == rules["modeProfiles"]["cherry_3v3"]["profile"]["value"]
                      == manifest["tempo"], "reference_snapshot_does_not_match_import")
        # Only the two marker coordinates may vary. Leave their type, elevation
        # and all other terrain definitions in the equality comparison.
        coords = {}
        for site in SITES:
            entry = arena["camps"][site]
            stats.require(entry["type"]["value"] == "cherry_jade_beast", "wrong_camp_type")
            point = entry["position"]["value"]
            stats.require(all(type(point[k]) is int for k in ("x", "y", "z")), "invalid_marker")
            coords[site] = [point.pop("x"), point.pop("z")]
        stats.require(positions.setdefault(cell[2], coords) == coords, "marker_drift")
        value = rules["battlefield"]["monsters"]["types"]["cherry_jade_beast"]["baseExperience"].pop("value")
        stats.require(type(value) is int and value > 0 and xp.setdefault(cell[1], value) == value, "reward_drift")
        if fixed is None:
            fixed = rules
        stats.require(rules == fixed, "unrelated_rule_change")
        for case in manifest["cases"]:
            stats.require(case["status"] == "passed", "failed_or_missing_case")
            game = coordination.load_game(path, manifest, case, "all")
            stats.require(game["matchId"] not in seen, "reused_match")
            seen.add(game["matchId"])
            data = json.loads((path / "summaries" / (game["case"] + ".json")).read_bytes())
            # Learned branches are outcomes of a policy change. Forced templates,
            # assistance, seed, seats and sides must match within each block.
            assist = tuple(tuple(sorted(s["assistPercent"].items())) for s in sorted(
                data["seats"], key=lambda s: s["seatIndex"]))
            key = (data["seed"], game["condition"][1], assist, game.get("forcedBuilds"))
            group = blocks[key]
            stats.require(cell not in group, "duplicate_cell_in_block")
            group[cell] = dict(case=game["case"], matchId=game["matchId"], rules=game["rulesSha256"],
                               source=code, layout=layout, **metrics(data))
    stats.require(blocks and all(set(g) == set(CELLS) for g in blocks.values()), "incomplete_block")
    stats.require(len(set(maps.values())) == 2 and positions["0"] != positions["1"] and xp["1"] > xp["0"],
                  "missing_factor_change")
    for reward in "01":
        stats.require(fingerprints["0" + reward] != fingerprints["1" + reward], "identical_ai_sources")
    results = []
    for group in blocks.values():
        delta = differences({cell: g["killsPerTenMinutes"] for cell, g in group.items()})
        results.append(dict(cells=group, differences=delta))
    mean = {k: fmean(row["differences"][k] for row in results) for k in results[0]["differences"]}
    return dict(experience=xp, layouts=maps, positions=positions, sources=fingerprints,
                blocks=results, meanDifferences=mean)


def render(report):
    lines = ["# 翡翠兽交叉对照", "",
             f"三位依次表示 AI 版本、基础经验（{report['experience']['0']} 或 {report['experience']['1']}）、点位版本。"
             "每组固定席位、阵营、难度、辅助、指定模板和种子。各格统计双方合计。", "",
             "| 组 | 组合 | 分钟 | 任务段 | 命中 | 西侧实收 | 东侧实收 | 回线笔数 | 回线前阵亡笔数 | 每十分钟实收 |",
             "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for i, group in enumerate(report["blocks"], 1):
        for cell in CELLS:
            row = group["cells"][cell]
            lines.append(f"| {i} | `{cell}` | {row['minutes']:.1f} | {row['trips']} | {row['hits']} | "
                         f"{row['west']} | {row['east']} | {row['returns']} | {row['deathsBeforeReturn']} | "
                         f"{row['killsPerTenMinutes']:.3f} |")
    lines.extend(["", "## 各组等权的每十分钟实收变化", "",
                  "单项为切换该因素的平均差，两项为差中之差，三项为二阶差的变化。"
                  "相同种子不保证战况相同。一格一局不能估计格内随机波动。请核对源码和地图差异，"
                  "仅凭指纹无法保证只改了预定因素。", ""])
    lines += [f"- {name}　{delta:+.3f}" for name, delta in report["meanDifferences"].items()]
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cell", nargs=2, action="append", required=True, metavar=("BITS", "BATCH"))
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    try:
        report = analyze(args.cell)
    except (OSError, ValueError, IndexError, KeyError, TypeError, AttributeError) as err:
        parser.error(str(err))
    args.output.mkdir(parents=True, exist_ok=False)
    (args.output / "jade.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (args.output / "jade.md").write_text(render(report), encoding="utf-8")


if __name__ == "__main__":
    main()
