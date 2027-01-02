"""Short, repeatable two-view captures on the synthetic training ground."""
import json
from pathlib import Path
import shutil
import retention
import sys
import time
from uuid import uuid4

FABRIC_TOOLS = Path(__file__).resolve().parents[1] / "fabric"
if str(FABRIC_TOOLS) not in sys.path:
    sys.path.insert(0, str(FABRIC_TOOLS))
import evidence  # noqa: E402

import scene_setup as setup
from scene_media import export

PRESETS = {
    "chixiao-locked": ("g2_chixiao_ua", 3, ["locked"]),
    "keheng-time": ("keheng_zhongke", 4, ["burst"]),
    "keheng-q": ("keheng_chizhen", 4, ["hit", "miss"]),
    "chixiao-q": ("g2_chixiao_n1", 3, ["hit", "miss"]),
    "chixiao-wave": ("g2_chixiao_mb", 8, ["hit", "blocked"]),
    "lingyuan-fusion": ("g2_lingyuan_ub", 10, ["fusion"]),
}
VIEWS = ["pilot", "observer"]


def configuration(raw, only=None):
    if not isinstance(raw, dict) or set(raw) - {"preset", "distance", "views", "cases", "formats"}:
        raise ValueError("Expected preset, distance, views, cases and formats only")
    preset = raw.get("preset")
    if not isinstance(preset, str) or preset not in PRESETS:
        raise ValueError("Choose " + ", ".join(PRESETS))
    _, distance, cases = PRESETS[preset]
    config = dict(distance=distance, cases=cases, views=VIEWS, formats=["png", "mp4"])
    config.update(raw)
    d = config["distance"]
    limit = {"keheng-time": (3, 5), "keheng-q": (2, 7), "chixiao-locked": (2, 5), "chixiao-q": (2, 5), "chixiao-wave": (6, 12), "lingyuan-fusion": (8, 12)}[preset]
    if type(d) not in (float, int) or not limit[0] <= d <= limit[1]:
        raise ValueError(f"{preset}: distance must be in {limit}")
    for field, allowed in (("cases", cases), ("formats", ["png", "mp4"])):
        values = config[field]
        if (not isinstance(values, list) or not values or any(x not in allowed for x in values)
                or len(set(values)) != len(values)):
            raise ValueError(f"{field}: choose unique entries from {allowed}")
    if config["views"] != VIEWS:
        raise ValueError("This capture requires both pilot and observer")
    if only:
        if only not in config["cases"]:
            raise ValueError(f"Unknown case {only}")
        config["cases"] = [only]
    return config


def drain(client, cursor, events):
    packet = client.rpc("myriad.presentation")
    fresh = [item for item in packet["events"] if item["sequence"] > cursor]
    events.extend(fresh)
    last = packet["lastSequence"]
    if last < cursor or last - cursor != len(fresh) or any(
            row["sequence"] != cursor + i for i, row in enumerate(fresh, 1)):
        raise RuntimeError(f"{client.role}: lost presentation events after {cursor}, latest {last}")
    return last


def player(state, name):
    for target in state["observedPlayers"]:
        if target["name"] == name:
            return target
    raise ValueError(f"Missing target {name}")


def cast(client, skill, confirm=False):
    slot = setup.ready(client.state(), skill)
    receipt = setup.key(client, "myriad.skill_" + slot)
    if confirm:
        setup.wait_state(client, lambda s: s["placementType"], "placement preview", 2)
        setup.native(client, kind="mouse", button=0)
    setup.wait_state(client, lambda s: s["cooldowns"]["qwer".index(slot)] > 0,
                     f"not cast: {skill}", 3)
    return {k: receipt[k] for k in ("worldTick", "clientTick", "nativeKeyEvents")}


def analyze(report, skill):
    start = report["before"]["pilot"]
    owner = player(start, "MyriadPilot")["id"]
    target = player(start, "MyriadObserver")
    index = setup.definition(skill)["index"]
    evidence = {}
    for role, events in report["events"].items():
        ability = [e for e in events if e["type"] == "ability_vfx"]
        evidence[role] = [e for e in ability if e["owner"] == owner and
                          e["variant"] == index and not e.get("personal")]
    if report["case"] == "locked":
        after = report["after"]
        if (any(evidence.values()) or after["skills"] or after["cooldowns"][3]
                or after["mana"] < start["mana"] or min(report["targetHealth"]) < target["health"]
                or after["nativeKeyEvents"] <= start["nativeKeyEvents"]):
            raise RuntimeError("Level-one R rejection not verified")
        # No cast exists. Use one common world tick and explicitly label the input.
        report["anchor"] = {role: {"worldTick": report["input"]["worldTick"], "type": "input"}
                            for role in VIEWS}
        return "locked"
    # Pair by server-issued owner, skill, visual kind, angle and start tick.
    def event_id(e):
        return tuple(e[k] for k in ("owner", "variant", "kind", "angle", "started"))
    other = {event_id(e): e for e in evidence["observer"]}
    for e in evidence["pilot"]:
        if event_id(e) in other and e["kind"] not in (0, 1, 12):
            report["anchor"] = {"pilot": e, "observer": other[event_id(e)]}
            break
    else:
        raise RuntimeError("Missing shared cast event")
    blocked = []
    for events in report["events"].values():
        blocked.append({e["started"] for e in events if e.get("owner") == target["id"] and e.get("kind") == 3
                        and e.get("angle") in (270, 271) and e["started"] >= report["anchor"]["pilot"]["started"]})
    if blocked[0] != blocked[1]:
        raise RuntimeError("Missing interception on one client")
    if skill == "g2_lingyuan_ub":
        for role, events in evidence.items():
            cancels = [e for e in events if e["kind"] == 12 and e["angle"] == 1]
            flights = [e for e in events if e["kind"] == 9 and e["angle"] == 180]
            report.setdefault("fusionFlights", {})[role] = len(flights)
            if len(flights) != 4:
                raise RuntimeError(f"{role}: expected four fusion flights")
            if not cancels:
                raise RuntimeError(f"{role}: missing same-tick cancelSkill before fusion flights")
            chop_cancel = max(cancels, key=lambda e: e.get("sequence", -1))
            if any(f["started"] < chop_cancel["started"]
                   or (f.get("sequence") is not None and chop_cancel.get("sequence") is not None
                       and f["sequence"] <= chop_cancel["sequence"])
                   for f in flights):
                raise RuntimeError(f"{role}: fusion flight arrived before same-tick cancelSkill")
            after_visible = [e for e in events if e["kind"] != 12 and e["started"] >= chop_cancel["started"]
                             and (e.get("sequence") is None or chop_cancel.get("sequence") is None
                                  or e["sequence"] > chop_cancel["sequence"])]
            report.setdefault("sameTickCancel", {})[role] = {
                "cancelStarted": chop_cancel["started"],
                "cancelSequence": chop_cancel.get("sequence"),
                "survivingFlights": len(flights),
                "postCancelVisibleCount": len(after_visible),
            }
    hp = report["targetHealth"]
    damage = hp[0] - min(hp)
    if all(blocked) and damage > 0:
        raise RuntimeError("Intercepted but target took damage")
    return "blocked" if all(blocked) else "hit" if damage > 0 else "miss"


def locked_input(client, skill, state):
    if state["level"] != 1 or state["skills"] or state["mana"] < setup.definition(skill)["mana"]:
        raise ValueError("Expected a level-one character with mana and no learned ultimate")
    try:
        setup.ready(state, skill)
    except setup.LockedUltimate:
        pass
    else:
        raise ValueError("Expected ultimate lock")
    receipt = setup.key(client, "myriad.skill_r")
    return {k: receipt[k] for k in ("worldTick", "clientTick", "nativeKeyEvents")}


def collect(folder, clients, config, case, report, performance):
    pilot, observer = clients["pilot"], clients["observer"]
    skill = PRESETS[config["preset"]][0]
    fusion = case == "fusion"
    burst = case == "burst"
    count = 39 if burst else 36 if fusion else 20
    ids, cursors = {}, {}
    try:
        for role, client in clients.items():
            cursors[role] = client.rpc("myriad.presentation")["lastSequence"]
            report["events"][role] = []
            report["frames"][role] = []
            if not performance:
                ids[role] = client.rpc("myriad.capture", {"captureFrames": count, "intervalTicks": 2 if burst else 1})["captureId"]
        if case == "blocked":
            report["wall"] = cast(observer, "g1_sulan_ma")
        time.sleep(.16)
        before = {r: c.state() for r, c in clients.items()}
        report["before"] = {r: {k: s[k] for k in ("worldTick", "clientTick", "character", "level",
            "mana", "skills", "cooldowns", "nativeKeyEvents", "observedPlayers", "yaw", "pitch")} for r, s in before.items()}
        target = player(before["pilot"], "MyriadObserver")
        if abs(target["z"] - before["pilot"]["z"] - config["distance"]) > .2:
            raise ValueError("Target moved before cast")
        report["targetHealth"] = [target["health"]]
        report["outcome"] = "not_cast"
        report["input"] = (locked_input(pilot, skill, before["pilot"]) if case == "locked"
                           else cast(pilot, skill))
        if burst:
            # Use the same native controls as a player. Cooldown receipt alone cannot establish damage timing.
            start = report["input"]["worldTick"]
            setup.wait_state(pilot, lambda s: s["worldTick"] >= start+11, "independent time opens")
            report["peel"] = cast(pilot, "keheng_chizhen")
            setup.wait_state(pilot, lambda s: s["worldTick"] >= report["peel"]["worldTick"]+5, "Q release")
            report["cuts"] = cast(pilot, "keheng_chijie")
            report["pendingSamples"] = []
        report["outcome"] = "unknown"
        deadline = time.monotonic() + 25
        complete = set()
        while time.monotonic() < deadline:
            for role, client in clients.items():
                cursors[role] = drain(client, cursors[role], report["events"][role])
                st = client.state()
                if performance:
                    report.setdefault("samples", {}).setdefault(role, {})[st["clientTick"]] = st["frameTimeNs"]
                if role == "pilot":
                    report["targetHealth"].append(player(st, "MyriadObserver")["health"])
                    ticks = st["clientTick"] - report["input"]["clientTick"]
                    if burst:
                        report["pendingSamples"].append([st["worldTick"],report["targetHealth"][-1]])
                if not performance and role not in complete:
                    status = client.rpc("myriad.captureStatus", {"captureId": ids[role]})
                    if status.get("error"):
                        raise RuntimeError(status["error"])
                    if status["complete"]:
                        complete.add(role)
            if ticks >= (65 if burst else 42 if fusion else 18) and (performance or len(complete) == 2):
                break
            time.sleep(.09)
        else:
            raise RuntimeError("Capture timed out")
        after = pilot.state()
        report["after"] = {k: after[k] for k in ("mana", "skills", "cooldowns", "nativeKeyEvents", "worldTick")}
    finally:
        for role, capture_id in ids.items():
            try:
                track = report["frames"][role]
                status = clients[role].rpc("myriad.captureStatus", {"captureId": capture_id})
                (folder / role).mkdir(exist_ok=True)
                for i, f in enumerate(status["frames"]):
                    out = f"{role}/{i:02}.png"
                    shutil.copyfile(f["path"], folder / out)
                    report.setdefault("_spool", []).append((Path(f["path"]), folder / out,
                                                            clients[role].run_dir, capture_id))
                    track.append(dict(path=out, worldTick=f["worldTick"], clientTick=f["clientTick"]))
                    if (role == "pilot" and "input" in report
                            and f["clientTick"] >= report["input"]["clientTick"]):
                        report["targetHealth"].append(player(f, "MyriadObserver")["health"])
                if len(track) != count:
                    raise ValueError(f"{len(track)} of {count} frames")
            except Exception as error:
                report.setdefault("missing", {})[role] = str(error)
    report["outcome"] = analyze(report, skill)
    if report.get("missing"):
        raise RuntimeError(str(report["missing"]))
    if not performance:
        export(folder, report, config)
    if burst:
        opened = report["anchor"]["pilot"]["started"]
        # Stationary pair, no opposing control or time dilation on the caster.
        # Each cut is one BURST. Verify both timelines even while damage is deferred.
        for role, events in report["events"].items():
            contacts = [(e["angle"], e["started"]) for e in events
                        if e["type"] == "ability_vfx" and e["owner"] == report["anchor"]["pilot"]["owner"]
                        and e["variant"] == 4 and e["kind"] == 3]
            report.setdefault("cutsByView", {})[role] = contacts
        first = next((tick for stage, tick in report["cutsByView"]["pilot"] if stage == 220), None)
        if first is None:
            raise RuntimeError("Missing first Thousand Instants contact")
        expected_cuts = sorted((stage + i, first + offset + tick)
                               for stage, offset in ((220, 0), (226, 12))
                               for i, tick in enumerate((0, 2, 4, 6, 8, 15)))
        for role, contacts in report["cutsByView"].items():
            if sorted(contacts) != expected_cuts:
                raise RuntimeError(f"{role}: unexpected Thousand Instants contacts {contacts}")
        samples = report["pendingSamples"]
        early = [hp for tick, hp in samples if 24 <= tick-opened <= 43]
        end = [hp for tick, hp in samples if tick-opened >= 55]
        if not early or not end or min(early) < target["health"] or min(end) >= target["health"]:
            raise RuntimeError("Expected delayed damage across the release boundary")
    expected = "hit" if fusion or burst else case
    if report["outcome"] != expected:
        raise RuntimeError(f"Expected {expected}, observed {report['outcome']}")


def run(config, performance, state, clients, command, lobby_action, progress, output):
    run_id = time.strftime("%Y%m%d-%H%M%S") + "-" + uuid4().hex[:8]
    folder = output / run_id
    folder.mkdir(parents=True)
    (folder / "case.json").write_text(json.dumps(config, indent=2), encoding="utf-8")
    prov = evidence.collect_provenance()
    records = []
    failed = False
    pilot, observer = clients["pilot"], clients["observer"]
    skill = PRESETS[config["preset"]][0]
    hero = setup.definition(skill)["role"]
    for case in config["cases"]:
        path = folder / case
        path.mkdir()
        print("Capture:", path, flush=True)
        report = dict(revision=state["revision"], runId=run_id, provenance=prov, case=case,
                      preset=config["preset"], events={}, frames={},
                      mode="performance" if performance else "media", status="incomplete")
        try:
            for client in clients.values():
                client.ensure_active()
                if client.state()["sessionId"] != state["sessionId"]:
                    raise RuntimeError("Wrong session")
            progress("prepare " + case)
            fusion = case == "fusion"
            skills = ["g2_lingyuan_mb", skill] if fusion else [skill]
            if case == "burst":
                skills = ["keheng_kehen", "keheng_chizhen", "keheng_chijie", skill]
            locked = case == "locked"
            setup.prepare(pilot, hero, [] if locked else skills,
                          command, lobby_action, level=1 if locked else 20)
            setup.prepare(observer, "sulan", ["g1_sulan_ma"] if case == "blocked" else [], command, lobby_action)
            setup.pose(observer, command, -2 + config["distance"], 180, 4)
            setup.pose(pilot, command, -2, 90 if case == "miss" else 0, 26 if fusion else 0)
            time.sleep(.35)
            if fusion:
                report["formation"] = cast(pilot, "g2_lingyuan_mb", confirm=True)
                setup.pose(pilot, command, -2, 0, 0)
                time.sleep(.55)
            progress("capture " + case)
            collect(path, clients, config, case, report, performance)
            report["status"] = "passed"
        except Exception as exc:
            failed = True
            report["error"] = str(exc)
            retry = f'python tools/mcpfabric/dev-session.py capture-scene --file "{folder / "case.json"}" --case {case}'
            print(f"{case}: {exc}. Retry: {retry}" + (" --performance" if performance else ""), flush=True)
        finally:
            has_audio = any(e["type"] == "sound_submission" for events in report["events"].values() for e in events)
            audio_source = "events_only" if has_audio else "silent"
            report["audio"] = {"track": "none", "source": audio_source}
            artifacts = []
            for fname in ("report.json", "contact.png", "duo.mp4"):
                candidate = path / fname
                if fname == "report.json" or candidate.is_file():
                    try:
                        artifacts.append(str(candidate.relative_to(evidence.ROOT)))
                    except ValueError:
                        artifacts.append(str(candidate))
            rec = evidence.make_record(
                kind="live",
                run_id=run_id,
                provenance=prov,
                hero=hero,
                build=f"preset:{config['preset']}",
                scene=f"{config['preset']}/{case}",
                views=config["views"],
                test_id=f"scene:{config['preset']}:{case}",
                audio_source=audio_source,
                result="passed" if report["status"] == "passed" else "failed",
                artifacts=artifacts,
                reason=report.get("error", ""),
                extra={"outcome": report.get("outcome"), "mode": report["mode"], "distance": config["distance"]},
            )
            spool = report.pop("_spool", [])
            report["evidence"] = rec
            records.append(rec)
            (path / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
            manifest = {"schema": evidence.SCHEMA, "run_id": run_id, "provenance": prov, "records": records}
            (folder / "evidence.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
            retention.finish(path, "capture-scene", report["status"], spool,
                             references=["report.json", "../evidence.json"])
    return int(failed)
