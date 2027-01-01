"""Observe a visible target, revoke the sight and check two shots at the remaining range."""
import json
import time
import scene_setup


def observe(dev,clients,out,save,reconnect,signal):
    host=clients['pilot']
    other=clients['observer']
    shots=[]
    def check(ok,why):
        if not ok:
            raise RuntimeError(why)
    def wait(why,fn,timeout=7):
        return dev['wait_for'](why,fn,timeout=timeout,interval=.04)
    def read():
        host.ensure_active()
        return host.state()
    def view(present,hops=None):
        state=read()
        lens=state.get('gateWindow')
        if not lens or (lens['height']>0)!=present or hops is not None and lens['hops']!=hops:
            return None
        return state
    def aim(label,present,hops,fire=False):
        wait('travel available',lambda:(read().get('realmHint') or {}).get('key')=='gate.travel')
        scene_setup.native(host,kind='key',key='key.sneak',holdTicks=20)
        try:
            state=wait('authorized station aperture '+label,lambda:view(present,hops),.72)
            other.ensure_active()
            check(not other.state().get('gateWindow'),'another seat received my aperture')
            lens=state['gateWindow']
            check(state['realmHint']['key']=='gate.beam' and state['realmHint']['canPress'],'beam cooldown')
            if fire:
                scene_setup.native(host,kind='key',key='key.myriad.battlefield',holdTicks=2)
                wait('spent beam',lambda:not (read().get('realmHint') or {}).get('canPress',True),.65)
            save('pilot',label)
            snapshots=dict(label=label,lens=lens,fire=fire,worldTick=state['worldTick'])
            print('window',snapshots,flush=True)
            shots.append(snapshots)
            (out/'aperture.json').write_text(json.dumps(shots,indent=2)+'\n')
        finally:
            host.rpc('myriad.release',{})
        wait('old image withdrawn',lambda:not read().get('gateWindow') and read()['heldInputs']==0)
        if fire:
            time.sleep(1.3)
    wait('both opposing doors',lambda:(read().get('realmHint') or {}).get('key')=='gate.travel')
    time.sleep(2)
    aim('one',True,1)
    signal('lost')
    time.sleep(.45)
    aim('hidden',False,2,True)
    signal('second')
    time.sleep(.45)
    aim('two',True,2,True)
    reconnect()
    wait('target rejoined',lambda:other.state().get('phase')=='PLAYING')
    aim('restored',True,2)
    signal('beyond')
    time.sleep(.45)
    aim('range',False,2,True)
    check(shots[0]['lens']['height']>shots[2]['lens']['height'],'near and far apparent size')
