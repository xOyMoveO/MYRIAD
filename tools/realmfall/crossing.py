"""Walk the same east forefoot in one life. No position commands or camera cuts between stations."""
import json
import time

import scene_setup


def observe(dev,clients,out,save,reconnect,press):
    run={'path':[], 'windows':{}}
    def keep():
        (out/'crossing.json').write_text(json.dumps(run,indent=2)+'\n')

    def require(ok,why):
        if not ok:
            raise RuntimeError(why)

    def state(c):
        c.ensure_active()
        s=c.state()
        hint=s.get('realmHint') or {}
        return {**{k:s.get(k) for k in ('x','y','z','heldInputs','clientTick','character','phase','screen')},
                'stage':hint.get('key','').removeprefix('colossus.'),'ready':hint.get('canPress',False)}

    def frame():
        pair={role:state(c) for role,c in clients.items()}
        run['path'].append(pair)
        if len(run['path'])%30==0:
            keep()
            print('along',[(r,s['stage'],round(s['x'],2),round(s['y'],2),round(s['z'],2)) for r,s in pair.items()],flush=True)
        return pair

    def wait(label,predicate,timeout=18):
        def both():
            pair=frame()
            if all(predicate(s) for s in pair.values()): return pair
        return dev['wait_for'](label,both,timeout=timeout,interval=.15)

    def window(key):
        for role,c in clients.items():
            c.ensure_active()
            row=c.rpc('myriad.beastSamples',dict(reset=1))
            timings=sorted(row['frames'])
            require(timings and not row['dropped'],'frame capture '+key)
            row['p95ms']=round(timings[(len(timings)*95-1)//100]/1e6,3)
            row['maxMs']=round(timings[-1]/1e6,3)
            print(key,role,row['detail'],len(timings),row['visible'],row['peakChunks'],row['p95ms'],flush=True)
            run['windows'][key+'-'+role]=row
        keep()

    try:
        start=wait('both starting on foot',lambda s:s['stage']=='chain' and abs(s['y']-42)<.05)
        time.sleep(1)
        window('start')
        require(run['windows']['start-pilot']['detail']=='DISTANT' and
                run['windows']['start-observer']['detail']=='SEGMENT','initial detail')
        save('pilot','distant')
        deadline=time.monotonic()+140
        seen=set()
        while True:
            sample=frame()
            require(time.monotonic()<deadline,'road did not reach the foot')
            if all(s['ready'] and not s['heldInputs'] for s in sample.values()):break
            pilot=sample['pilot']
            for x,key,level in [(359,'middle','SEGMENT'),(251,'close','LOCAL')]:
                if pilot['x']<x and key not in seen:
                    window(key)
                    require(run['windows'][key+'-pilot']['detail']==level,'missed '+level)
                    seen.add(key)
                    save('pilot',key)
            for role,c in clients.items():
                s=sample[role]
                require(s['stage']=='chain' and abs(s['y']-42)<.1,'left approach '+str(s))
                if s['x']>184.31 and s['heldInputs']==0:
                    scene_setup.native(c,kind='key',key='key.forward',holdTicks=20)
            time.sleep(.125)
        require(len(seen)==2,'missing LOD boundary')
        # If a release left a small gap, walk into the physical face and stop there.
        for c in clients.values():
            scene_setup.native(c,kind='key',key='key.forward',holdTicks=8)
        stop=wait('foot collision',lambda s:s['heldInputs']==0 and s['ready'] and abs(s['x']-184.3)<.02)
        window('contact')
        save('pilot','contact')
        press()
        wait('attached to foot',lambda s:s['stage']=='ascend' and s['ready'])
        save('observer','toe')
        # Stay for more than a complete 80-tick lift cycle. Never move via RPC.
        samples=[]
        while len(samples)<2 or min(samples[-1][r]['clientTick']-samples[0][r]['clientTick'] for r in clients)<90:
            pair=frame()
            require(all(s['stage']=='ascend' for s in pair.values()),'dropped from the foot')
            samples.append(pair)
            time.sleep(.1)
        for role in clients:
            heights=[x[role]['y'] for x in samples]
            require(max(heights)-min(heights)>3.7 and abs(stop[role]['y']-42)<.01,'moving contact '+role)
        window('toe')
        press()
        wait('chain lift',lambda s:s['stage']=='rising' and s['y']>92)
        save('pilot','armour')
        wait('outer shell',lambda s:s['y']>246,22)
        window('shell')
        save('observer','rim')
        wait('crossing above canopy',lambda s:s['z']>417,25)
        save('pilot','roof')
        berth=wait('stable lake',lambda s:s['stage']=='arrived' and abs(s['y']-266)<.01,35)
        time.sleep(.8)
        window('city')
        save('pilot','landed')
        reconnect()
        back=wait('city after reconnect',lambda s:s['stage']=='arrived' and abs(s['y']-266)<.01,18)
        for role in clients:
            require(start[role]['character']==back[role]['character'] and
                    sum((back[role][k]-berth[role][k])**2 for k in 'xyz')<.02,'city drift '+role)
        save('observer','rejoined')
    finally:
        keep()
