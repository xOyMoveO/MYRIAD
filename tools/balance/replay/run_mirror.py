"""Run a fixed-level six-seat comparison, never a recorded win."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import xml.etree.ElementTree as ET

if __package__:
    from . import run_ai_matches as matches
else:
    import run_ai_matches as matches


def require(condition, message):
    if not condition:
        raise ValueError(message)


def run(world, output, seed, role, raider, tier, opening=False):
    seconds, level = (70, 1) if opening else (600, 8)
    require(not opening or raider == -1, "opening isolates six autonomous seats")
    out = output.resolve()
    require(not out.is_relative_to(world.resolve()), "output belongs outside the imported world")
    out.mkdir(parents=True, exist_ok=False)
    info = matches.prepare_map(world)
    source = matches.fingerprint()
    case = matches.Case("012345", seed, tier, tier, builds="AAAAAA")
    xml = out / "report.xml"
    command = matches.command(case, info["scenarioId"], source, xml, info["runId"])
    command.extend(["-PaiEconomy=true", f"-PaiMirror={role}", f"-PaiMirrorRaider={raider}"])
    if opening:
        command.append("-PaiMirrorOpening=true")
    log = out / "game.log"
    manifest = dict(**info, source=source, seed=seed, role=role, raiderSeat=raider, tier=tier, seconds=seconds, level=level)
    (out / "mirror.json").write_text(json.dumps(manifest, indent=2) + "\n")
    require(matches.launch(command, log, 600) == 0, "mirror GameTest failed, inspect game.log")
    test, = ET.parse(xml).findall(".//testcase")
    require(test.get("name") == "myriad:ai_full_match" and not list(test), "missing GameTest pass")
    lines = log.read_text().splitlines()
    proof, = [s.split("[ai-mirror] ")[1] for s in lines if "[ai-mirror] " in s]
    require(any("All 1 required tests passed" in s for s in lines), "incomplete test")
    folder = matches.ROOT / info["runDir"] / "outputs" / "ai-telemetry"
    summary, = folder.glob("match-*-summary.json")
    timeline, = folder.glob("match-*-timeline.jsonl")
    data = json.loads(summary.read_bytes())
    require(matches.fingerprint() == source == data["sourceId"] and data["seed"] == seed
            and data["scenarioId"] == info["scenarioId"], "different source or setting")
    require(data["endReason"] == "mirror_window" and data["elapsedTicks"] == seconds * 20 + 1
            and not data["winner"], "not an isolated fixed-length sample")
    seats = data["seats"]
    require({s["seatIndex"] for s in seats} == set(range(6)) and len(seats) == 6, "invalid lineup")
    require(len({s["buildName"] for s in seats}) == 1 and all(s["hero"] == role and s["level"] == level
            and set(s["assistPercent"].values()) == {100} and s["difficulty"] == tier and not s["attributesBought"] and not s["suppliesBought"]
            and s["basicAccepted"] > 0 for s in seats), "different seats")
    samples = data["jungle"]["samples"]
    require({s["seat"] for s in samples if s["reason"].startswith("script_")}
            == (set() if raider < 0 else {raider}), "different script")
    require({s["level"] for s in samples} == {level} and sum(s["tick"] == seconds * 20 for s in samples) == 6,
            "different levels or missing checkpoint")
    raw, binding = matches.paired_snapshot(data)
    (out / "balance-snapshot.json").write_bytes(raw)
    shutil.copyfile(summary, out / "summary.json")
    shutil.copyfile(timeline, out / "timeline.jsonl")
    manifest.update(matchId=data["matchId"], snapshot=binding, equality=proof, build=seats[0]["buildName"],
                    hashes={k: hashlib.sha256((out / k).read_bytes()).hexdigest()
                            for k in ("summary.json", "timeline.jsonl", "report.xml")})
    (out / "mirror.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print(proof, data["matchId"])


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--world", type=Path, required=True)
    cli.add_argument("--output", type=Path, required=True)
    cli.add_argument("--seed", type=int, default=991)
    cli.add_argument("--role", choices=matches.stats.HERO_NAMES, default="sulan")
    cli.add_argument("--raider-seat", type=int, choices=range(-1, 6), default=-1)
    cli.add_argument("--tier", choices=("normal", "hard"), default="hard")
    cli.add_argument("--opening", action="store_true", help="Use level 1 for the first 70 seconds")
    args = cli.parse_args(argv)
    with matches.session_capacity.batch(matches.ROOT, "ai-mirror"):
        run(args.world, args.output, args.seed, args.role, args.raider_seat, args.tier, args.opening)


if __name__ == "__main__":
    main()
