"""Native client inputs for Jie branch checks in an existing isolated duo training session."""
from pathlib import Path
import json
import runpy
import time
import scene_setup as scene

TOOLS = Path(__file__).resolve().parent


def main():
    dev = runpy.run_path(str(TOOLS/'dev-session.py'))
    state = dev['load_state']()
    if state.get('mode') != 'duo':
        raise SystemExit('Start an isolated duo dev-session first')
    p, o = (dev['BridgeClient'](role) for role in ('pilot','observer'))
    r = dev['RconClient']('127.0.0.1', state['rconPort'], state['rconPassword']).command
    out = TOOLS.parents[1]/'outputs'/'jie-combat'/time.strftime('%Y%m%d-%H%M%S')
    out.mkdir(parents=True)
    frames = {}
    report = {}

    def take(tag):
        for c in (p,o):
            c.ensure_active()
            name = tag+'-'+c.role
            cap = c.rpc('myriad.capture', {'captureFrames':1,'intervalTicks':1})['captureId']
            frames[name] = c.run_dir/'screenshots/myriad'/cap/'frame-000.png'
            s = c.state()
            report[name] = {k:s[k] for k in ('character','level','skills','heldInputs','cooldowns',
                                             'mana','worldTick','clientTick','x','y','z','mainItem')}

    def key(slot):
        scene.key(p,'myriad.skill_'+slot)

    try:
        scene.prepare(o,'shuo',[],r,dev['click_lobby_action'])
        scene.prepare(p,'jie',['jie_tinggu','jie_gouyue','jie_ruxi','jie_tanyue','jie_gutian'],
                      r,dev['click_lobby_action'])
        scene.pose(p,r,.5,0,23)
        scene.pose(o,r,3.0,180,15)
        time.sleep(.3)
        take('ready')
        key('r')
        time.sleep(.68)
        take('duel')
        key('w')
        time.sleep(.36)
        take('inner')
        key('w')
        time.sleep(.36)
        take('inner_end')
        scene.native(p,kind='mouse',button=0)
        time.sleep(.20)
        key('e')
        time.sleep(.50)
        take('step-guide')
        key('e')
        time.sleep(.45)
        take('reap-guide')
        key('e')
        time.sleep(.48)
        take('finish')
        assert report['duel-pilot']['cooldowns'][3]>0
        assert report['inner_end-pilot']['cooldowns'][1]==0
        assert report['finish-pilot']['cooldowns'][2]>0
        time.sleep(2.6)
        take('outside')
        scene.prepare(p,'jie',['jie_liubai','jie_gouyue','jie_ruxi','jie_hengguan','jie_hefeng'],
                      r,dev['click_lobby_action'])
        scene.pose(p,r,.5,0,0)
        scene.pose(o,r,4.5,180,16)
        key('w')
        time.sleep(.62)
        key('w')
        time.sleep(.55)
        take('ring')
        key('q')
        time.sleep(.65)
        take('hook')
        key('e')
        time.sleep(.52)
        take('field')
        scene.native(p,kind='mouse',button=0)
        time.sleep(.28)
        take('wave')
        key('r')
        time.sleep(.53)
        take('lines')
        time.sleep(.75)
        take('closing')
        time.sleep(.44)
        take('fold')
        time.sleep(1.1)
        take('after')
        assert abs(report['hook-observer']['z']-3)<.1
        assert all(cd>0 for cd in report['after-pilot']['cooldowns'][:4])
    finally:
        for client in (p,o):
            client.release_inputs()
        for tag,path in frames.items():
            if path.exists():
                (out/(tag+'.png')).write_bytes(path.read_bytes())
        (out/'states.json').write_text(json.dumps(report,indent=2),encoding='utf8')
        print(out)


if __name__=='__main__':
    main()
