"""Observe the public Warden cycle, not a simulated screenshot clock."""
import json
import statistics
import time

import scene_setup


def observe(dev,clients,out,save,reconnect,signal):
    host=clients['pilot']
    def check(ok,why):
        if not ok:
            raise RuntimeError(why)

    def sky(c):
        c.ensure_active()
        return c.state().get('skyBattle',{})

    def wait(label,func,timeout=15):
        return dev['wait_for'](label,func,timeout=timeout,interval=.09)

    def pair(predicate):
        frames={r:sky(c) for r,c in clients.items()}
        return frames if all(predicate(f) for f in frames.values()) else None

    def configure(c,**params):
        c.ensure_active()
        return c.rpc('myriad.skySamples',params)

    def start(quality):
        for r,c in clients.items():
            check(configure(c,quality=quality,reduced=int(r=='observer'))['active'],'no active sky')

    def stats(rows):
        data=sorted(row[0]/1e6 for row in rows)
        return dict(count=len(rows),p50ms=round(statistics.median(data),3),
                    p95ms=round(data[(len(data)*95-1)//100],3),peakMs=round(data[-1],3))

    report={'inputs':[],'window':[]}
    try:
        wait('two clients in ring stage',lambda:pair(lambda f:f.get('phase')=='RINGS'))
        start(0)
        save('pilot','sealed-rings')
        for key in ('WEST','EAST','NORTH'):
            for remaining in (3,2,1):
                frame=wait('anchor '+key,lambda:(f if (f:=sky(host)).get('action')==key
                                     and f.get(key.lower())==remaining else None))
                scene_setup.native(host,kind='key',key='key.myriad.battlefield',holdTicks=2)
                wait('release',lambda:host.state().get('heldInputs')==0)
                after=wait('accepted anchor',lambda:(f if (f:=sky(host)).get(key.lower())==remaining-1 else None))
                report['inputs'].append([key,frame['tick'],after['tick'],remaining-1])
            print('released',key,flush=True)
        def warden(f):
            return f.get('phase')=='WARDEN' and f['health']==24 and f['west']==f['north']==f['east']==0
        report['before']=wait('first sweep',lambda:pair(lambda f:warden(f) and f['attack']==0))
        reconnect()
        report['rejoined']=wait('same stage after disconnect',lambda:pair(warden))
        check(abs(report['rejoined']['pilot']['tick']-report['rejoined']['observer']['tick'])<=8,'cross-client skew')
        # Full cycle is 480 game ticks. Keep screenshots out of the subsequent timing window.
        for quality in range(4):
            start(quality)
            same=wait('warning active on both clients',lambda:pair(lambda f:warden(f) and f['attack']==quality
                     and f['impact']>=32),32)
            for role in clients:
                save(role,f'q{quality}-warning-{quality}')
            start(quality)
            first=sky(host)['tick']
            wait('live full cycle',lambda:sky(host).get('tick',-1)>=first+484,42)
            for r,c in clients.items():
                raw=configure(c)
                rows=raw['frames']
                check(raw['muted'] and raw['dropped']==0 and len(rows)>=160,'invalid timed window')
                check(all(row[4]==quality and row[5]==int(r=='observer') for row in rows),'quality mismatch')
                attacks=sorted({row[2] for row in rows if row[2]>=0 and row[3]>0})
                check(attacks==list(range(4)),'missing attack geometry')
                label=f'{r}-q{quality}'
                (out/(label+'.json')).write_text(json.dumps(rows,separators=(',',':'))+'\n')
                summary=dict(quality=quality,reduced=r=='observer',muted=True,attacks=attacks,
                             ticks=[rows[0][1],rows[-1][1]],**stats(rows))
                report['window'].append(summary)
                print('sky frames',label,summary,flush=True)
            (out/'skyline.json').write_text(json.dumps(report,indent=2)+'\n')
        signal('look-up')
        time.sleep(.6)
        for q in range(4):
            start(q)
            time.sleep(.35)
            for role in clients:
                save(role,f'q{q}-crown')
    finally:
        for c in clients.values():
            check(configure(c,restore=1)['restored'],'settings not restored')
    return report
