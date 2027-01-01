"""Test real jump and crouch against per-seat tidal state on a disposable arena."""
import json
import time
import scene_setup


def observe(dev,clients,out,save,reconnect,signal,until):
    p=clients['pilot']
    o=clients['observer']
    report={}
    def keep(key,pair):
        report[key]=pair
        print('sea',key,[(s['y'],s['tide']['depth'],s['tide']['pressure']) for s in pair.values()],flush=True)
        (out/'dive.json').write_text(json.dumps(report,indent=2)+'\n')

    def key(name,ticks):
        scene_setup.native(p,kind='key',key=name,holdTicks=ticks)
        dev['wait_for']('release '+name,lambda:p.state().get('heldInputs')==0,timeout=4,interval=.05)

    def deep(s):
        return (s.get('tide') or {}).get('depth',0)>=60
    start=until('deep water',deep)
    keep('start',start)
    y=start['pilot']['y']
    until('settled terrain',lambda s:deep(s) and s['tide']['pressure']>=65,10)
    save('pilot','underwater')
    key('key.jump',14)
    time.sleep(.15)
    raised=until('vertical control',lambda s:s.get('tide') is not None)
    keep('raised',raised)
    if raised['pilot']['y']<y+1 or raised['pilot']['tide']['depth']>=start['pilot']['tide']['depth']:
        raise RuntimeError('jump did not ascend')
    key('key.sneak',20)
    settled=until('deep stand',lambda s:deep(s) and abs(s['y']-y)<.1,6)
    keep('settled',settled)
    warning=until('pressure warning',lambda s:deep(s) and s['tide']['pressure']>400 and
                  (s.get('realmHint') or {}).get('key')=='whale.pressure',36)
    keep('warning',warning)
    save('observer','warning')
    reconnect()
    back=until('retained exposure',lambda s:deep(s) and s['tide']['pressure']>400,15)
    if back['observer']['character']!=start['observer']['character']:
        raise RuntimeError('changed diver')
    keep('rejoined',back)
    time.sleep(1.35)
    save('observer','rejoined')
    signal('vent')
    dev['wait_for']('personal decompression',lambda: (o.state().get('tide') or {}).get('pressure')==0,
                    timeout=12,interval=.12)
    released=until('other seat still deep',deep)
    keep('vent',released)
    if released['pilot']['tide']['pressure']<=400 or released['observer']['tide']['pressure']!=0:
        raise RuntimeError('shared pressure')
    save('observer','vent')
    signal('shore')
    dry=until('dry shore',lambda s:(s.get('tide') or {}).get('depth')==0,8)
    keep('dry',dry)
    for role in clients:
        save(role,'dry')
