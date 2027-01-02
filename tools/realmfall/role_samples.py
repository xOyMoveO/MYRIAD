"""Build the offline hero evidence from two imported suites and a complete, separate match panel."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

from audit_matches import complete_panel, digest, read, require, summary, validate

SCENES = ('sky','whalesea','gatestation','machinecity','ghostmarket','timeruins','mothertree',
          'starfall','inversion','colossus','convergence')
ARENAS = ('cloudforge','cherry')


def matrix(prefix, arena):
    paths = [Path(str(prefix)+ext) for ext in ('.json','.log','.xml')]
    meta = read(paths[0])
    log = paths[1].read_text(encoding='utf-8')
    xml = ET.parse(paths[2])
    require([t.get('name') for t in xml.iter('testcase')]==['myriad:realmfall'] and
            not any(t.tag in ('error','failure','skipped') or any(int(t.get(k,0))
                    for k in ('errors','failures','skipped')) for t in xml.iter()), 'not a passing realm suite')
    require(all(term in log for term in ('imported test scope=all','1 GAME TESTS COMPLETE','BUILD SUCCESSFUL',
            'All 1 required tests passed','import='+meta['runId'],f"mapSha256={meta['mapSha256']} chunks={meta['chunkCount']} probes=34",
            f'map={arena} verified=17 save and release complete')) and '[realmfall-role-failure]' not in log,
            'missing full import or release')
    skills = None
    for key in SCENES:
        world = 'SKY_CITY' if key=='sky' else key
        seed = 427 if key=='sky' else 562
        action = 451 if key=='convergence' else seed
        base = rf'map={arena} world={world} seed={seed} center=\([^\n]+?\) LEFT\+RIGHT cases=40 '
        runs = re.findall(r'\[realmfall-actions\] '+base+rf'actionSeed={action} passed ([^\n]+)',log)
        spells = re.findall(r'\[realmfall-heroes\] '+base+r'C2S primary skills ([^\n]+)',log)
        require(len(runs)==len(spells)==1, 'missing or duplicate role group '+key)
        verified = dict(pair.split('=') for pair in runs[0].split())
        require(len(verified)==len(set(verified.values()))==20 and list(verified.values())==spells[0].split(),
                'skill selection mismatch')
        require(skills is None or skills==verified,'role assignment changed')
        skills = verified
    return skills, dict(run=meta['runId'],mapSha256=meta['mapSha256'],
                        sha256={p.suffix[1:]:digest(p.read_bytes()) for p in paths})


def clients(logs, roles):
    """Count real client interactions only in complete drafts with both synchronized hands."""
    index = {}
    for path in logs:
        log = path.read_text(encoding='utf-8')
        drafts = re.findall(r'\[realmfall-roster\] draft (\w+) scene=(\w+)',log)
        require(drafts and 'BUILD SUCCESSFUL' in log and
                re.findall(r'\[realmfall-roster\] PASS drafts=(\d+)',log)==[str(len(drafts))] and
                '[realmfall-client] PASS title journal, six tabs and back' in log, 'unfinished client roster')
        for role,key in drafts:
            require(role in roles and role not in index and key in SCENES[1:], 'unexpected client role or scene')
            section=log.split(f'[realmfall-roster] draft {role} scene={key}\n',1)[-1]
            done=f'[realmfall-roster] restored {role} scene={key}\n'
            require(done in section,'draft never restored')
            sample=section.split(done,1)[0]
            hands=re.findall(rf'{key} language=\w+ hand=(\w+) gui=[234]',sample)
            require(len(hands)==2 and set(hands)=={'LEFT','RIGHT'} and
                    hands==re.findall(rf'{key} server hand=(\w+) feet=',sample),'hand mismatch')
            require(sample.count('PASS 2 scene(s), cleared hints, lobby, cherry=true')==1 and
                    sample.count('host input ')==(4 if key=='convergence' else 2) and
                    sample.count(f'restored {key} presses=')==2,'inputs or scene restore missing')
            for hand in hands:
                for tag in ('prompt','action'):
                    require(sample.count(f'_realmfall-{role}-{hand}-{key}-{tag}.png')==1, 'missing capture')
            index[role]=key
    require(set(index)==set(roles),'incomplete client role set')
    return index


def collect(args):
    suites = {}
    a,suites['cloudforge'] = matrix(args.cloudforge, 'cloudforge')
    b,suites['cherry'] = matrix(args.cherry, 'cherry')
    require(a==b,'different rosters')
    rows,seen,heads = [],set(),set()
    appearances,arrivals = Counter(),Counter()
    for batch in args.batches:
        manifest = read(batch/'manifest.json')
        require(not manifest['dirty'], 'use clean match runs')
        heads.add(manifest['commit'])
        for f in sorted(batch.glob('*/verified.json')):
            row = validate(f.parent, seen)
            arena, key = row['arena'],row['scene']
            require(suites[arena]['mapSha256']==row['mapSha256'],'different map content')
            rows.append(row)
            if key=='classic' or row['early']:
                continue
            seats = {p['seatIndex']:p['hero'] for p in read(f.parent/'summary.json')['seats']}
            log = (f.parent/'game.log').read_text(encoding='utf-8')
            reached = re.findall(r'\[realm-match\] arrival seat=(\d+) tick=\d+ team=(\w+)',log)
            require(len({int(i) for i,t in reached})==len(reached)==row['court'],'arrival count')
            for hero in seats.values():
                require(hero in a,'foreign seat')
                appearances[key,hero,arena]+=1
            for seat,team in reached:
                i=int(seat)
                require(team==('GUARDIAN' if i<3 else 'DESTRUCTION'),'arrival team mismatch')
                arrivals[key,seats[i],arena]+=1
    complete_panel(rows, summary(rows))
    require(len(heads)==1 and len({r['source'] for r in rows})==1,'mixed versions')
    # Compact pairs [appearances, confirmed arrivals]. Never infer a missing skill from a win.
    data = {k:{h:' '.join(f"{appearances[k,h,m]}/{arrivals[k,h,m]}" for m in ARENAS)
               for h in sorted(a) if any(appearances[k,h,m] for m in ARENAS)} for k in SCENES}
    return dict(suites=suites,skills=a,client=clients(args.client,a) if args.client else {},panel=dict(commit=heads.pop(),source=rows[0]['source'],
                scenes=data))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for arena in ARENAS:
        parser.add_argument('--'+arena,required=True,type=Path,help='Shared prefix of import JSON, log and XML')
    parser.add_argument('--client',type=Path,action='append',help='Roster smoke log, repeatable')
    parser.add_argument('--output',type=Path,required=True,help='New evidence file')
    parser.add_argument('batches',nargs='+',type=Path)
    args=parser.parse_args()
    data=collect(args)
    with args.output.open('x',encoding='utf-8') as f:
        json.dump(data,f,sort_keys=True,ensure_ascii=False,indent=2)
        f.write('\n')


if __name__=='__main__':
    main()
