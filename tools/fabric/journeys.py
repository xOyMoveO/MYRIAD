"""Select MYRIAD player journeys from a diff. Dry-run unless --run is explicit."""
import argparse
from dataclasses import dataclass
from fnmatch import fnmatchcase
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

import evidence
import hero_index

ROOT = Path(__file__).resolve().parents[2]
DEV = "tools/mcpfabric/dev-session.py"
WORLD_UI = {"MYRIAD_WORLD_UI_CAPTURE": "1"}
AI_TESTS = ("ai_fair_vision_micro", "ai_frontline")
CLIENT_CHECKS = ("hero_garbs", "orbit_motion", "spirit_bell_motion", "jade_sword_motion",
                 "match_history", "opera_motion", "frost_staff_motion", "herb_staff_motion", "qianya_motion", "archive_diagrams")


@dataclass(frozen=True)
class Journey:
    args: tuple[str, ...]
    flags: dict[str, str]
    markers: tuple[str, ...]
    follow_up: str


CASES = {
    "client": Journey((DEV, "check"), {}, ("[MYRIAD-CLIENT-CHECKS] PASS:",),
                      "Check running into attack, interrupted reload, re-entry and moving accessories in motion."),
    "editor": Journey((DEV, "smoke"), {**WORLD_UI, "MYRIAD_AI_EDITOR": "1"},
                      tuple("[ai-editor] " + step + " " for step in (
                          "entry", "invite-list", "invite-filter", "admin-search",
                          "admin-selection", "roster", "edit", "cancel")) + ("[MYRIAD-WORLD-UI] PASS:",),
                      "Verify seat state after starting a match. Check reconnect and late invitations separately."),
    "archive": Journey((DEV, "smoke"), {**WORLD_UI, "MYRIAD_ARCHIVE_LABELS": "1"},
                       tuple(f"[MYRIAD-WORLD-UI] guide-{locale}-{scale}-{page} "
                             for locale in ("zh_cn", "en_us") for scale in (3, 4, 2)
                             for page in ("overview", "paused", "static", "playing")) + ("[archive-labels] PASS ",),
                       "Read the chart labels, skill step and tier at each scale. Confirm the return destination."),
    "ai": Journey(("tools/fabric/run-ci-gametests.py", "--offline", *AI_TESTS),
                  {}, tuple("[1/1] myriad:" + test for test in AI_TESTS) + ("Fabric isolated GameTests: 2/2 passed",),
                  "Synthetic decisions only. For terrain evidence compare imported ai_frontline wing traces."),
    "spawn": Journey((DEV, "smoke"), {"MYRIAD_TOWER_CAPTURE": "frontline"},
                     ("[first-spawn] PASS fresh ", "[first-spawn] PASS respawn ",
                      "[first-spawn] PASS reopen ", "[TOWER] PLAYING,"),
                     "Distributed ZIP only. Inspect the spawn and tower captures. No user save is opened."),
}

FILTERS = {"ai": AI_TESTS}


def server_case(name, filters, follow_up):
    FILTERS[name] = filters
    count = len(filters)
    markers = tuple("[1/1] myriad:" + test for test in filters) + (
        f"Fabric isolated GameTests: {count}/{count} passed",)
    CASES[name] = Journey(("tools/fabric/run-ci-gametests.py", "--offline", *filters), {}, markers, follow_up)


server_case("results", ("match_assists",), "Finish each map, read history, return to the original lobby and restart.")
server_case("room", ("match_rooms", "match_spectators"),
            "Host vs spectator: first input, reconnect, seat takeover, vote/cancel and restart. Reject legacy queue requests.")
server_case("realm", ("realmfall",),
            "Both maps: open >=6000 ticks, carrier visibility, interrupted construction and deck recovery.")
server_case("combat", ("combat_regression", "combat_feedback"), "Check missed attacks, cooldowns and half steps.")
server_case("terrain", ("cloudforge", "cherry_minion_route"), "Check gates and minion routes on the imported maps.")
AVAILABLE = hero_index.instances()
for hero in hero_index.roster():
    tests = tuple(hero_index.hero_tests(hero, AVAILABLE))
    if tests:
        server_case("hero-" + hero, tests, "Verify player inputs and collision. For Jie check miss cooldown and half steps.")


# These paths are repository-relative. A shared control can affect more than one journey.
PATHS = {
    ("client",): ("*/client/hud/Skill*.java", "*/client/gui/lobby/Draft*.java",
                  "*/client/gui/lobby/HeroStage.java", "*/client/gui/lobby/ShowcaseDrawer.java",
                  "*/client/gui/choice/*", "*/client/render/Map*.java", "*/client/render/Minimap*.java",
                  "*/client/render/CampMotes.java", "*/client/firstperson/*", "*/client/*Garb*.java", "*/client/MyriadClientChecks.java",
                  "*/client/state/QinuoClient.java", "*/character/skills/qinuo/*", "*/network/payload/WeaponPose*.java"),
    ("editor",): ("*/client/gui/lobby/Ai*.java", "*/game/lobby/AiLobby*.java", "*/client/LobbyClient.java"),
    ("client", "archive"): ("*/client/gui/lobby/*Archive*.java", "*/client/gui/lobby/HeroCatalog.java",
                            "*/client/gui/lobby/SkillDiagram.java", "*/assets/myriad/lang/*.json"),
    ("client", "editor", "archive"): ("*/client/gui/polish/*", "*/client/gui/astral/Dropdown.java",
                                      "*/client/gui/lobby/LobbyScreen.java", "*/client/WorldInterfaceCapture.java"),
    ("ai",): ("*/game/ai/*", "*/game/match/Ai*.java", "*/game/match/BridgePassage.java",
              "*/game/arena/MonsterManager.java", "*/game/lane/*", "tools/arena-check/prepare_ai_map.py"),
    ("spawn", "ai"): ("maps/cherry-rift-frontline/3v3-frontline/*", "tools/arena-check/*cherry*",
                      "*/game/arena/MatchArena.java"),
    ("spawn",): ("*/client/TowerHudCapture.java", "*/client/gui/astral/BundledWorld.java",
                 "*/client/gui/astral/WorldPresets.java", "*/client/gui/astral/Opening.java",
                 "*/client/gui/lobby/VersusCard.java", "*/client/hud/MatchSceneOverlay.java"),
    ("client", "editor", "archive", "spawn"): ("*/client/MyriadClientRenderSmokeTest.java", DEV),
    ("results", "client"): ("*/MatchReport*.java", "*/MatchHistory*.java", "*/MatchResults*.java",
                            "*/ResultArchive*.java", "*/client/gui/Result*.java", "*/ReportOutbox.java", "*/MatchTempo.java", "*/MatchArena.java", "*/ArenaMap*.java"),
    ("room", "client", "editor"): ("*/Room*.java", "*/MatchRoom*.java", "*/WaitingRoom.java",
                                  "*/QueueLobby.java", "*/MatchControl.java", "*/MatchSeat.java",
                                  "*/AiEditorCapture.java", "*/*Takeover*.java", "*/*Spectat*.java",
                         "*/*Vote*.java", "*/*Invitation*.java", "*/*Restart*.java", "*/game/lobby/room/*"),
    ("realm",): ("*/game/realm/*", "*/Realm*.java", "*/Sky*.java", "tools/realmfall/*"),
    ("terrain",): ("*/game/arena/*", "maps/cloudforge/*", "*/game/physics/*", "*/game/map/*"),
    ("combat",): ("*/game/combat/*", "*/myriad/combat/*", "*/character/ability/*", "*/game/battle/*", "*/character/skills/*"),
    ("client", "combat"): ("*/client/audio/*", "*/client/state/KillFeed.java", "*/client/state/SkillChargeClient.java"),
    ("client", "spawn"): ("*/client/input/*", "*/client/intro/*", "*/client/state/MatchScene.java",
                          "*/mixin/client/*", "*/character/HeroProgression.java"),
    **{(name,): (f"*/character/skills/{name[5:]}/*", f"*/game/hero/{name[5:]}/*",
                 f"*/{name[5:].capitalize()}*.java") for name in FILTERS if name.startswith("hero-")},
}


def changed_files(base, root=ROOT):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=root)

    tip = git("rev-parse", "--verify", "--end-of-options", base + "^{commit}").strip().decode()
    start = git("merge-base", tip, "HEAD").strip().decode()
    tracked = git("diff", "--no-renames", "--name-only", "-z", start, "--")
    others = git("ls-files", "--others", "--exclude-standard", "-z")
    return sorted(os.fsdecode(p) for p in (tracked + others).split(b"\0") if p)


def select(paths):
    matches = {name: set() for name in CASES}
    for path in paths:
        for names, patterns in PATHS.items():
            if any(fnmatchcase(path.replace("\\", "/"), pattern) for pattern in patterns):
                for name in names:
                    matches[name].add(path)
    return {name: sorted(files) for name, files in matches.items() if files}


def verify(name, text, folder):
    # Gradle can exit successfully after executing a different smoke branch.
    offset = 0
    for marker in CASES[name].markers:
        pos = text.find(marker, offset)
        if pos < 0:
            raise ValueError(f"Missing or out-of-order evidence: {marker}")
        offset = pos + len(marker)
    if name == "client":
        report = json.loads((folder / "client.json").read_text(encoding="utf-8"))
        if report.get("passed") is not True:
            raise ValueError("Failed client report")
        for check in CLIENT_CHECKS:
            row = report["checks"].get(check, {})
            if row.get("passed") is not True or not row.get("assertions", 0) > 0:
                raise ValueError(f"Missing client assertions: {check}")
    if name in FILTERS:
        rows = json.loads((folder / (name + ".json")).read_text(encoding="utf-8"))
        if [row["filter"] for row in rows] != ["myriad:" + test for test in FILTERS[name]]:
            raise ValueError("Wrong GameTest filters")
        run_id = rows[0]["run_id"]
        if not run_id or f"runs/{run_id})" not in text.replace("\\", "/") or not all(
                row["run_id"] == run_id and row["passed"] is True and row["xml_testcases"] == 1 for row in rows):
            raise ValueError("Incomplete or mismatched GameTest results")


def run(plan, allow_release):
    folder = ROOT / "build/reports/journeys" / evidence.new_run_id()
    folder.mkdir(parents=True, exist_ok=False)
    print(f"Journey logs: {folder}", flush=True)
    rows = {name: {"matched": paths, "status": "pending", "manual": CASES[name].follow_up}
            for name, paths in plan.items()}
    report = {"provenance": evidence.collect_provenance(), "journeys": rows}

    def save():
        (folder / "journeys.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    save()
    for name, row in rows.items():
        if name == "spawn" and not allow_release:
            row.update(status="deferred", reason="Requires explicit --allow-release for the distribution ZIP")
            save()
            print(row["reason"])
            continue
        case = CASES[name]
        # Do not let ambient capture flags select an earlier branch or load a map implicitly.
        env = {k: v for k, v in os.environ.items() if not k.startswith("MYRIAD_")
               or k.startswith("MYRIAD_CAPACITY_") or k in ("MYRIAD_ASSETS_DIR", "MYRIAD_SESSION_ID", "MYRIAD_TASK_OWNER", "MYRIAD_KEEP_RAW")}
        log = folder / (name + ".log")
        row.update(status="running", log=log.name, flags=case.flags, command=case.args)
        save()
        try:
            with log.open("wb") as output:
                proc = subprocess.run([sys.executable, *case.args], cwd=ROOT, env={**env, **case.flags},
                                      stdout=output, stderr=subprocess.STDOUT)
            row["exitCode"] = proc.returncode
            if proc.returncode and "MYRIAD not started:" in log.read_text(encoding="utf-8", errors="replace"):
                row.update(status="not_started", reason="validation queue")
                return 2
            if proc.returncode:
                raise ValueError(f"exit {proc.returncode}")
            if name == "client":
                shutil.copyfile(ROOT / "build/reports/fabric-client-checks.json", folder / "client.json")
            if name in FILTERS:
                shutil.copyfile(ROOT / "build/reports/fabric-ci/results.json", folder / (name + ".json"))
            verify(name, log.read_text(encoding="utf-8", errors="replace"), folder)
            row["status"] = "passed"
        except (OSError, ValueError, TypeError, KeyError, KeyboardInterrupt) as exc:
            row.update(status="failed", reason=str(exc) or "interrupted")
            print(f"FAILED {name}: {row['reason']} ({log})", file=sys.stderr)
            return 1
        finally:
            save()
        print(f"PASS {name} (objective checks only)", flush=True)
    return 2 if any(row["status"] == "deferred" for row in rows.values()) else 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--base", help="Compare the worktree against the merge base with this ref (default origin/main)")
    source.add_argument("--case", action="append", choices=CASES, help="Choose a specific journey instead of diffing")
    parser.add_argument("--run", action="store_true", help="Execute the listed commands serially")
    parser.add_argument("--allow-release", action="store_true", help="Allow the spawn case on the packaged map")
    args = parser.parse_args(argv)
    try:
        paths = [] if args.case else changed_files(args.base or "origin/main")
        plan = ({name: ["explicit"] for name in args.case} if args.case
                else select(paths))
        covered = {p for group in plan.values() for p in group}
        for path in paths:
            if path.startswith("src/main/java/") and path not in covered:
                print("Unmapped:", path)
    except subprocess.CalledProcessError:
        parser.error("Unable to compute the diff. Supply a locally available --base or choose --case.")
    if not plan:
        print("No mapped journeys. No checks ran.")
        return 0
    for name, matches in plan.items():
        case = CASES[name]
        print(f"{name}: {', '.join(matches)}")
        print(" ", *(f"{k}={v}" for k, v in case.flags.items()), "python", *case.args)
        if name == "spawn" and not args.allow_release:
            print("  Deferred without --allow-release")
        print("  Manual:", case.follow_up)
    return run(plan, args.allow_release) if args.run else 0


if __name__ == "__main__":
    raise SystemExit(main())
