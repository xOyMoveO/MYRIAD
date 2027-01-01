"""A native ceiling walk and wall climb on one arena, including a real reconnection."""
import json
import time

import scene_setup


def observe(dev,clients,out,save,reconnect,signal,until,press,delay,cloudforge):
    report={}
    def keep(label,pair):
        report[label]=pair
        print(label,[(r,s['localUp'],s['cameraSupport'],s['aimDot'],s['x'],s['y'],s['z'])
                     for r,s in pair.items()],flush=True)
        (out/'gravity.json').write_text(json.dumps(report,indent=2)+'\n')

    def require(ok,message):
        if not ok:
            raise RuntimeError(message)

    def config(mode,reduced=0):
        for c in clients.values():
            c.ensure_active()
            require(c.rpc('myriad.skySamples',dict(quality=mode,reduced=reduced))['active'],'no active gravity')

    def restore():
        for c in clients.values():
            c.ensure_active()
            require(c.rpc('myriad.skySamples',dict(restore=1))['restored'],'camera preferences')

    def flip(s):
        return (s.get('realmHint') or {}).get('key')=='inversion.flip' and s['realmHint']['canPress']
    wall='west' if cloudforge else 'east'
    rtt=250 if cloudforge else 150
    delay.roundtrip=rtt
    initial=until('marked faces',flip,12)
    keep('before',initial)
    try:
        config(2)
        press()
        mounted=until('contact',lambda s:s.get('localUp') in ('down',wall),7)
        require(mounted['pilot']['localUp']=='down' and mounted['observer']['localUp']==wall,'per-seat normal')
        signal('level')
        for name,mode,reduced in [('standard',2,0),('minimal',0,0),('comfort',1,0),('immersive',3,0),
                                  ('reduced',3,1),('walk',2,0)]:
            config(mode,reduced)
            def stable(s):
                if not s.get('localUp') or s['aimDot']<.999 or s['localUp'] not in (wall,'down'):
                    return False
                if reduced or mode==0:
                    return s['horizon']>.999 and abs(s['localRoll'])<.001
                if mode==1:
                    return s['horizon']>.999 if s['localUp']=='down' else .20<s['cameraSupport']<.22
                return s['cameraSupport']>.999
            keep(name,until(name,stable,6))
            if name in ('standard','reduced'):
                for role in clients:
                    save(role,name)
        for role,key in [('pilot','key.forward'),('observer','key.left' if cloudforge else 'key.right')]:
            scene_setup.native(clients[role],kind='key',key=key,holdTicks=9)
        for c in clients.values():
            dev['wait_for']('key release',lambda:c.state().get('heldInputs')==0,timeout=4,interval=.05)
        time.sleep(.9)
        moved=until('stable contact',stable,5)
        keep('moved',moved)
        for role,axis,locked in [('pilot','z','y'),('observer','y','x')]:
            a,b=report['walk'][role],moved[role]
            require(b[axis]>a[axis]+.5 and abs(b[locked]-a[locked])<.01,'surface movement '+role)
    finally:
        restore()
    waits=sorted(ms for profile,ms in delay.readings if profile==rtt)
    require(len(waits)>=20 and rtt/2-3<=waits[len(waits)//2]<=rtt/2+20,'latency not exercised')
    report['oneWay']={'count':len(waits),'medianMs':waits[len(waits)//2]}
    reconnect()
    rejoined=until('per-seat release',lambda s:s.get('localUp') in ('up','down'),16)
    require(rejoined['pilot']['localUp']=='down' and rejoined['observer']['localUp']=='up'
            and abs(rejoined['observer']['localRoll'])<.001,'gravity survived departure')
    keep('rejoined',rejoined)
    save('observer','rejoined')
