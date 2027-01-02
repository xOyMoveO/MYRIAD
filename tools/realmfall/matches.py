"""Run one or more of the 25 paired Realmfall AI trials per shipped arena.

A pair keeps seed, participants, tier and map fixed. Swap the two teams only.
Use the existing isolated importer, real crystal rule and report verifier.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools/balance/replay'))
import run_ai_matches as replay
import prepare_cherry
import prepare_cloudforge

BASE = ('sky', 'whalesea', 'gatestation', 'machinecity', 'ghostmarket', 'timeruins', 'mothertree', 'starfall')
SCENES = BASE + ('inversion', 'colossus', 'convergence')
# 19 world forms, a classic control, and five repetitions with a different roster.
PANEL = ([(key, False) for key in SCENES] + [(key, True) for key in BASE]
         + [('classic',False), ('sky',False), ('whalesea',False), ('gatestation',False),
            ('inversion',False), ('convergence',False)])
MAPS = {'cloudforge': prepare_cloudforge, 'cherry': prepare_cherry}


def select(index, swap, classic=False):
    key, strong = ('classic', False) if classic else PANEL[index]
    roster = ('012345', *replay.ROSTER)[index % 5]
    tier = ('normal', 'hard', 'easy')[index % 3]
    return key, strong, replay.Case(roster, 427+index, tier, tier, swap)


def run(directory, arena, index, swap, source, classic):
    key, strong, case = select(index, swap, classic)
    run_id = f"{arena}-{index:02d}-{'b' if swap else 'a'}"
    out = directory / run_id
    out.mkdir()
    meta = MAPS[arena].prepare()
    record = dict(case=case.record(), scene=key, strong=strong, terrain=meta, source=source)
    (out/'input.json').write_text(json.dumps(record, indent=2) + '\n', encoding='utf-8')
    os.environ.pop('MYRIAD_REALMFALL_MATCH', None)
    if key != 'classic':
        os.environ['MYRIAD_REALMFALL_MATCH'] = key
    os.environ['MYRIAD_REALMFALL_STRONG'] = '1' if strong else '0'
    command = replay.command(case, meta['scenarioId'], source, out/'report.xml', meta['runId'])
    command.extend(['--max-workers=2','--no-parallel'])
    print(f"{run_id} {meta['runId']} {key} strong={strong} {case.name}", flush=True)
    start = time.time_ns()
    status = replay.launch(command, out/'game.log', timeout=900)
    if status:
        raise RuntimeError(f"{run_id} exited {status}, see game.log")
    raw, match, snapshot, binding = replay.verify(case, meta['scenarioId'], source, out, start, arena=meta)
    (out/'summary.json').write_bytes(raw)
    snapshot_path = directory / f"balance-{binding['sha256']}.json"
    if not snapshot_path.exists():
        snapshot_path.write_bytes(snapshot)
    if hashlib.sha256(snapshot_path.read_bytes()).hexdigest() != binding['sha256']:
        raise RuntimeError('Mismatched archived rules')
    binding['file'] = snapshot_path.name
    data = json.loads(raw)
    log = (out/'game.log').read_text(encoding='utf-8',errors='replace')
    if '[ai] controller tick threw' in log or '[realm-match] experiment failed' in log:
        raise RuntimeError('Unexpected actor failure')
    work = [json.loads(line) for line in re.findall(r'\[ai-server-work\] (\{.*\})',log)]
    result = re.findall(r'\[realm-match\] restored scene=(\w+) elevated=(\d+) court=(\d+) backOnGround=(\d+) lastPhase=(\w+)',log)
    early = '[realm-match] natural end before arrival' in log
    if key != 'classic' and not early:
        if (len(result)!=1 or result[0][0]!=key or
                f'[realm-match] scene={key} strong={str(strong).lower()} cherry={str(arena=="cherry").lower()}' not in log):
            raise RuntimeError('Unexpected activation or missing verified cleanup')
    if len(work)!=2 or data.get('endReason')!='crystal' or not data.get('final'):
        raise RuntimeError('Missing server measurements or natural crystal result')
    row = dict(record, match=match, rules=binding, winner=data['winner'], firstTower=data['firstTowerTick'],
               crystal=data['crystalTick'], work=work, trial=result, early=early)
    (out/'verified.json').write_text(json.dumps(row,indent=2)+'\n',encoding='utf-8')
    print(f"{run_id} crystal={row['crystal']} winner={row['winner']} trial={result}",flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path, required=True,help='New output directory')
    parser.add_argument('--arena',choices=(*MAPS, 'both'),default='both')
    parser.add_argument('--pairs',type=int,nargs='+',choices=range(len(PANEL)),default=[0])
    parser.add_argument('--classic', action='store_true',
                        help='Omit the scene only, with the same seed, roster and difficulty')
    parser.add_argument('--list',action='store_true')
    args = parser.parse_args()
    if len(set(args.pairs))!=len(args.pairs):
        parser.error('Pair indices must be unique')
    if args.list:
        for i in args.pairs:
            print(i,select(i, False, args.classic))
        return
    out = args.output.resolve()
    out.mkdir(parents=True)
    source = replay.fingerprint()
    manifest = dict(source=source, commit=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip(),
                    dirty=bool(subprocess.check_output(['git','status','--porcelain'],cwd=ROOT)),pairs=args.pairs,
                    arena=args.arena,classic=args.classic)
    (out/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='utf-8')
    for index in args.pairs:
        for arena in MAPS if args.arena=='both' else (args.arena,):
            for swap in False,True:
                with replay.session_capacity.batch(ROOT,'realmfall-match'):
                    if replay.fingerprint()!=source:
                        raise RuntimeError('Source changed; start a separate batch')
                    run(out,arena,index,swap,source,args.classic)


if __name__ == '__main__':
    main()
