"""Recheck and aggregate completed Realmfall batches offline. Does not trust paths in logs."""
import argparse
from collections import defaultdict
import csv
import hashlib
import json
from pathlib import Path
import re
import statistics
import xml.etree.ElementTree as ET


def require(value, reason):
    if not value:
        raise ValueError(reason)


def read(path):
    return json.loads(path.read_bytes())


def digest(data):
    return hashlib.sha256(data).hexdigest()


def validate(folder, seen):
    row = read(folder / 'verified.json')
    manifest = read(folder.parent / 'manifest.json')
    request = read(folder / 'input.json')
    actual = read(folder / 'summary.json')
    require(all(row[k] == v for k,v in request.items()), 'request changed')
    match = re.fullmatch(r'(cloudforge|cherry)-(\d\d)-([ab])',folder.name)
    require(match is not None, 'case name')
    arena, index, variant = match.groups()
    case = row['case']
    require(int(index) in manifest['pairs'] and variant == ('b' if case['swap'] else 'a'), 'unplanned case')
    require(manifest['arena'] in ('both', arena), 'wrong map for manifest')
    if manifest.get('classic'):
        require(row['scene']=='classic' and not row['strong'], 'control included a scene')
    terrain = row['terrain']
    require(actual['scenarioId'] == terrain['scenarioId'] and actual['tempo'] == terrain['tempo']
            and terrain['tempo'] == {'cloudforge':'CLOUDFORGE_V1','cherry':'CHERRY_V3'}[arena], 'arena mismatch')
    require(row['match'] == actual['matchId'] and row['match'] not in seen and terrain['runId'] not in seen, 'repeated run')
    require(actual['sourceId'] == manifest['source'] == row['source'], 'mixed sources')
    require(actual['final'] and actual['endReason'] == 'crystal' and row['winner'] == actual['winner']
            and row['crystal'] == actual['crystalTick'] > actual['firstTowerTick'] == row['firstTower'] > 0
            and actual['seed'] == case['seed'], 'not a natural finish')
    seats = sorted(actual['seats'],key=lambda seat:seat['seatIndex'])
    require([s['seatIndex'] for s in seats]==list(range(6)), 'six seats')
    roles = ['chixiao','hanze','qingluo','fenjue','luoxia','tianxing']
    lineup = case['lineup']
    heroes = lineup.split(',') if ',' in lineup else [roles[int(i)] for i in lineup]
    require(len(set(heroes))==6 and [s['hero'] for s in seats]==(heroes[3:]+heroes[:3] if case['swap'] else heroes),
            'roster or swap')
    require(all(s['difficulty']==case['blue' if i<3 else 'red'] and s['level']>1 and s['basicAccepted']>0
                and s['distanceTraveled']>40 and s['faction']==('guardian' if i<3 else 'destruction')
                for i,s in enumerate(seats)), 'incomplete participation')
    binding = row['rules']
    name = binding['file']
    require(re.fullmatch(r'balance-[0-9a-f]{64}\.json',name), 'invalid snapshot label')
    raw = (folder.parent / name).read_bytes()
    rules = json.loads(raw)
    require(digest(raw)==binding['sha256'] and
            digest(json.dumps(rules['rules'],sort_keys=True,separators=(',',':'),ensure_ascii=False,allow_nan=False).encode())
            ==binding['rulesSha256']==rules['rulesSha256']==actual['rulesSha256'], 'rules mismatch')
    xml = ET.parse(folder/'report.xml')
    require([c.get('name') for c in xml.iter('testcase')]==['myriad:ai_full_match'] and
            not any(c.tag in ('skipped','error','failure') or any(int(c.get(k,0)) for k in ('skipped','errors','failures'))
                    for c in xml.iter()), 'invalid XML')
    log=(folder/'game.log').read_text(encoding='utf-8',errors='replace')
    require(all(term in log for term in ['1 GAME TESTS COMPLETE','All 1 required tests passed','BUILD SUCCESSFUL',
            f"mapSha256={terrain['mapSha256']} chunks={terrain['chunkCount']} probes=34",
            f"""[ai-full] winner="{row['winner']}" crystal={row['crystal']} """]),
            'missing log evidence')
    require('[ai] controller tick threw' not in log and '[realm-match] experiment failed' not in log, 'controller failure')
    work = [json.loads(t) for t in re.findall(r'\[ai-server-work\] (\{.*\})',log)]
    require(work==row['work'] and [w['phase'] for w in work]==['opening','sustained'], 'server work')
    trial = re.findall(r'\[realm-match\] restored scene=(\w+) elevated=(\d+) court=(\d+) backOnGround=(\d+) lastPhase=(\w+)',log)
    require([list(t) for t in trial]==row['trial'], 'unverified restoration')
    require(row['early']==('[realm-match] natural end before arrival' in log), 'early flag')
    if row['scene']=='classic':
        require('[realm-match]' not in log, 'control was activated')
    elif not row['early']:
        require(len(trial)==1 and trial[0][0]==row['scene'] and
                f"[realm-match] scene={row['scene']} strong={str(row['strong']).lower()} cherry={str(arena=='cherry').lower()}" in log,
                'scene not restored')
    events=re.findall(r"\[realm-match\] sceneIntents=(\d+)",log)
    phases = {}
    for tick, phase in re.findall(r'\[realm-match\] tick=(\d+) phase=(\w+)', log):
        phases.setdefault(phase,int(tick))
    peak_idle=max(s['stationaryNoCombatTicks']/max(1,s['aliveTicks']) for s in seats)
    seen.update((row['match'], terrain['runId']))
    return dict(arena=arena,index=int(index),variant=variant,runId=terrain['runId'],source=row['source'],
                rules=binding['rulesSha256'],mapSha256=terrain['mapSha256'],seed=case['seed'],lineup=lineup,blue=case['blue'],red=case['red'],
                scene=row['scene'],strong=row['strong'],early=row['early'],winner=row['winner'],
                tower=row['firstTower'],crystal=row['crystal'],minutes=round(row['crystal']/1200,3),
                intents=int(events[0]) if events else None,
                court=int(trial[0][2]) if trial else None,back=int(trial[0][3]) if trial else None,
                held=phases.get('HELD'),fortress=phases.get('FORTRESS'),spent=phases.get('SPENT'),
                kills=sum(s['kills'] for s in seats),deaths=sum(s['deaths'] for s in seats),
                gold=sum(s['totalGoldEarned'] for s in seats),
                maxSeatIdlePct=round(100*peak_idle,3),
                longestIdleTicks=max(s['longestStationaryNoCombatTicks'] for s in seats),p50ms=work[1]['p50Ns']/1e6,
                p95ms=work[1]['p95Ns']/1e6,peakms=max(w['peakNs'] for w in work)/1e6,
                over50=sum(w['overTarget'] for w in work),ai95ms=actual['matchAiPerf']['p95Ms'])


def summary(rows):
    groups=defaultdict(list)
    for row in rows:
        groups[row['arena']].append(row)
    out={}
    for key,games in groups.items():
        pairs=defaultdict(list)
        for row in games:
            pairs[row['index']].append(row)
        paired=0
        for a in pairs.values():
            require(len(a)<=2 and len(set(r['variant'] for r in a))==len(a),'duplicate matchup')
            if len(a)==2:
                require(all(a[0][k]==a[1][k] for k in ('seed','lineup','red','blue','scene','strong','source','rules')),
                        'unpaired runs')
                paired+=1
        out[key]=dict(games=len(games),paired=paired,early=sum(g['early'] for g in games),
                      forms=len({(g['scene'],g['strong']) for g in games if not g['early'] and g['scene']!='classic'}),
                      guardianWins=sum(g['winner']=='guardian' for g in games),
                      medianMinutes=statistics.median(g['minutes'] for g in games),
                      p95RangeMs=[min(g['p95ms'] for g in games),max(g['p95ms'] for g in games)],
                      peakMs=max(g['peakms'] for g in games),over50=sum(g['over50'] for g in games),
                      noCourt=[g['runId'] for g in games if g['court']==0],
                      noIntents=[g['runId'] for g in games if g['intents']==0],
                      worstIdlePct=max(g['maxSeatIdlePct'] for g in games),
                      aiP95RangeMs=[min(g['ai95ms'] for g in games),max(g['ai95ms'] for g in games)],
                      noDeployment=[g['runId'] for g in games if g['held'] is not None and g['fortress'] is None])
    return out


def complete_panel(rows, report):
    # An inactive control substituted for an original case must not count as coverage.
    scenes = ('sky', 'whalesea', 'gatestation', 'machinecity', 'ghostmarket', 'timeruins', 'mothertree',
              'starfall', 'inversion', 'colossus', 'convergence')
    schedule = scenes + scenes[:8] + ('classic', 'sky', 'whalesea', 'gatestation', 'inversion', 'convergence')
    require(set(report)=={'cloudforge','cherry'} and
            all(g['paired']==25 and g['games']==50 for g in report.values()),'incomplete panel')
    for row in rows:
        i = row['index']
        require(0 <= i < len(schedule) and row['scene']==schedule[i] and row['strong']==(11<=i<=18)
                and row['seed']==427+i and row['blue']==row['red']==('normal', 'hard', 'easy')[i%3],
                'incorrect panel scenario')
    for i in range(25):
        require(len({r['lineup'] for r in rows if r['index']==i})==1, 'roster differs between maps')


def compare(rows, batches, seen):
    control = {}
    for folder in batches:
        for record in sorted(folder.glob('*/verified.json')):
            r = validate(record.parent, seen)
            key = r['arena'], r['index'], r['variant']
            require(key not in control and r['scene']=='classic' and not r['strong'], 'invalid control')
            control[key] = r
    result = []
    for row in rows:
        key = row['arena'], row['index'], row['variant']
        if key not in control:
            continue
        c = control.pop(key)
        require(row['scene']!='classic' and not row['early'] and
                all(row[k]==c[k] for k in ('source','seed','lineup','blue','red','rules','mapSha256')),
                'different source, map or matchup')
        result.append(dict(arena=row['arena'],index=row['index'],variant=row['variant'],
                           scene=row['scene'],runId=row['runId'],controlId=c['runId'],
                           winner=row['winner'],controlWinner=c['winner'],
                           crystalDeltaTicks=row['crystal']-c['crystal'],towerDeltaTicks=row['tower']-c['tower'],
                           p95DeltaMs=round(row['p95ms']-c['p95ms'],6),
                           maxIdleDeltaTicks=row['longestIdleTicks']-c['longestIdleTicks']))
    require(result and not control and all(sum(1 for r in result if
            (r['arena'],r['index'])==(a['arena'],a['index']))==2 for a in result),
            'control requires matching runs in both directions')
    return result


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('batches',type=Path,nargs='+')
    parser.add_argument('--control', type=Path, action='append', help='Matched classic batch, repeatable')
    parser.add_argument('--csv',type=Path)
    parser.add_argument('--complete',action='store_true',help='Require exactly 25 matched pairs on each map')
    args=parser.parse_args()
    seen=set()
    rows=[]
    for folder in args.batches:
        for record in sorted(folder.glob('*/verified.json')):
            try:
                rows.append(validate(record.parent,seen))
            except Exception as error:
                raise ValueError(f'{record.parent}: {error}') from error
    require(rows and len({r['source'] for r in rows})==1,'missing runs or changed sources')
    report=summary(rows)
    if args.complete:
        complete_panel(rows, report)
    if args.control:
        report['comparison'] = compare(rows, args.control, seen)
    print(json.dumps(report,ensure_ascii=False,indent=2))
    if args.csv:
        with args.csv.open('x',encoding='utf-8',newline='') as f:
            writer=csv.DictWriter(f,fieldnames=list(rows[0]))
            writer.writeheader()
            writer.writerows(rows)


if __name__=='__main__':
    main()
