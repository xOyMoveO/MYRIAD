"""Managed loopback trial with two real clients, four lane AI and a fresh arena import.

Run only in an isolated checkout with prepared dev-session assets and the project's
existing EULA file. Never reuse a world. No client or credentials go into reports.
"""
import argparse
import asyncio
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT/'tools/mcpfabric'
SERVER = ROOT/'run-fabric-server'
DEV = TOOLS/'dev-session.py'
CONTEXT = runpy.run_path(str(DEV))
import scene_setup

ROLES = ('pilot','observer')


def check(ok, message):
    if not ok:
        raise RuntimeError(message)


def prepare(shuttle,crossing=False):
    # Only create new files. The managed launcher reads its own accepted EULA as usual.
    check(not SERVER.is_symlink() and (not SERVER.exists() or
          all(p.name=='eula.txt' and not p.is_symlink() for p in SERVER.iterdir())), 'Use a fresh dedicated directory')
    accepted = [SERVER/'eula.txt',ROOT/'run-fabric-arena-fixture/eula.txt']
    check(any(f.is_file() and 'eula=true' in f.read_text().lower().splitlines() for f in accepted),
          'Existing project EULA acceptance required')
    out = subprocess.check_output(['uv','run','--offline','--with','nbtlib==2.0.4','python','-B',
                                   'tools/realmfall/prepare_cloudforge.py' if shuttle else 'tools/realmfall/prepare_cherry.py'],cwd=ROOT,text=True)
    meta=json.loads(out)
    folder=ROOT/'run-fabric-gametest'/('map-'+meta['runId'])
    check(meta['tempo']==('CLOUDFORGE_V1' if shuttle else 'CHERRY_V3') and not (folder/'.started').exists(),'expected fresh map import')
    SERVER.mkdir(exist_ok=True)
    # dev-session will replace both ports and generate a new local RCON password.
    with (SERVER/'server.properties').open('x',encoding='utf-8') as f:
        f.write('server-ip=127.0.0.1\nonline-mode=false\nenforce-secure-profile=false\nwhite-list=false\nmax-players=2\n'
                'level-name=world\nspawn-protection=0\ngenerate-structures=false\nview-distance=6\n'
                'simulation-distance=4\ndifficulty=peaceful\ngamemode=adventure\nmotd=MYRIAD isolated test\n')
        if crossing:
            # Existing imported arena chunks remain untouched. New chunks beyond the
            # arena are void so the journal will only ever target dry air.
            f.write('level-type=minecraft:flat\ngenerator-settings={"layers":[{"block":"minecraft:air","height":1}],"biome":"minecraft:the_void","structure_overrides":[]}\n')
    shutil.copytree(folder/'world',SERVER/'world')
    shutil.copyfile(folder/'arena-map.json',SERVER/'arena-map.json')
    return meta


class LocalDelay:
    """Add a bounded delay per direction to the two local Minecraft transports, in order.
    The status and input bridges remain direct. Do not inspect or persist packet contents."""
    def __init__(self,port):
        self.port=port
        self.roundtrip=0
        self.readings=[]
        self.connected=0

    async def pipe(self,source,dest):
        queue=asyncio.Queue(32)

        async def receive():
            i=0
            while True:
                data=await source.read(65536)
                t=time.monotonic()
                delay=self.roundtrip
                noise=(0,3,-3,1,-1)[i%5] if delay else 0
                await queue.put((t,delay,delay/2000+noise/1000,data))
                i+=1
                if not data:
                    break

        worker=asyncio.create_task(receive())
        try:
            while True:
                t,profile,hold,data=await queue.get()
                if not data:
                    break
                await asyncio.sleep(max(0,t+hold-time.monotonic()))
                dest.write(data)
                await dest.drain()
                self.readings.append((profile,round(1000*(time.monotonic()-t),3)))
        finally:
            worker.cancel()
            dest.close()

    async def accept(self,reader,writer):
        try:
            other,sender=await asyncio.open_connection('127.0.0.1',self.port)
        except OSError:
            writer.close()
            return
        self.connected+=1
        try:
            await asyncio.gather(self.pipe(reader,sender),self.pipe(other,writer))
        except (ConnectionError,OSError):
            pass
        finally:
            self.connected-=1
            sender.close()
            writer.close()


def trial(run,delay,out,sid,mode):
    gates=mode=='gates'
    shuttle=mode=='shuttle'
    chart=mode=='chart'
    skyline=mode=='skyline'
    dev=CONTEXT
    ports=dev['require_session'](sid)
    check(ports.get('mode')=='duo' and ports['hidden'],'hidden pair required')
    clients={r:dev['BridgeClient'](r) for r in ROLES}
    for c in clients.values():
        c.ensure_active()
        check(c.state()['sessionId']==sid,'foreign participant')
    report=[]
    def signal(step):
        dev['require_session'](sid)
        (SERVER/f'trial-{run}-{step}').touch(exist_ok=False)

    def sample(c):
        c.ensure_active()
        s=c.state()
        check(s.get('sessionId')==sid and s.get('heldInputs')==0,'unexpected session or held input')
        return {k:s.get(k) for k in ('realmHint','localUp','cameraSupport','horizon','aimDot','localRoll','northDeck','southDeck','tide','worldTick','clientTick','screen','phase','x','y','z',
                'dimension','character','fps','nativeKeyEvents','heldInputs')}

    def until(goal,criterion,seconds=25):
        deadline=time.monotonic()+seconds
        while time.monotonic()<deadline:
            dev['require_session'](sid)
            pair={k:sample(c) for k,c in clients.items()}
            if all(criterion(s) for s in pair.values()):
                return pair
            time.sleep(.12)
        print('last samples',pair,flush=True)
        raise RuntimeError('Timed out waiting for '+goal)

    def save(role,label):
        c=clients[role]
        c.ensure_active()
        job=c.rpc('myriad.capture',dict(captureFrames=2,intervalTicks=2))
        def done():
            c.ensure_active()
            frame=c.rpc('myriad.captureStatus',dict(captureId=job['captureId']))
            return frame if frame.get('complete') else None
        result=dev['wait_for']('capture '+label,done,timeout=15,interval=.2)
        check(not result.get('error') and len(result['frames'])==2,'missing visual frames')
        for i,frame in enumerate(result['frames']):
            src=Path(frame['path']).resolve(strict=True)
            base=ROOT/('run-fabric-client' if role=='pilot' else 'run-fabric-observer')
            check(src.is_relative_to(base) and src.suffix=='.png','unexpected screenshot')
            shutil.copyfile(src,out/f'{role}-{label}-{i}.png')

    def press():
        for c in clients.values():
            # Keep the mapping active through the client's click-consumption tick.
            # MCPFabric itself uses the physical K key, so dispatch the named binding only.
            scene_setup.native(c,kind='key',key='key.myriad.battlefield',holdTicks=4)
        for c in clients.values():
            c.ensure_active()
            dev['wait_for']('bounded key release',lambda: c.state().get('heldInputs')==0,
                            timeout=3,interval=.04)

    if mode:
        signal(mode)
    signal('start')
    until('two live seats',lambda s:s['phase']=='PLAYING',52)
    for c in clients.values():
        if c.state().get('screen')!='none':
            scene_setup.close(c)

    def reconnect():
        observer=clients['observer']
        observer.ensure_active()
        signal('disconnect')
        def screen():
            observer.ensure_active()
            return observer.rpc('screen.get')
        dev['wait_for']('test disconnect',lambda: screen().get('canJoin'),timeout=12,interval=.2)
        if mode=='control':
            time.sleep(7)
        observer.ensure_active()
        observer.rpc('session.join',{})
        dev['wait_for']('rejoin existing local test',lambda: screen().get('inWorld'),timeout=40,interval=.2)

    if mode=='control':
        actor=clients['observer']
        def control():
            actor.ensure_active()
            s=actor.state()
            room=(s.get('room') or {}).get('control') or {}
            return dict(taken=room.get('taken'),epoch=room.get('epoch'),role=s.get('character'),
                        phase=s.get('phase'),hint=s.get('realmHint'),y=s.get('y'),held=s['heldInputs'])
        def at(label,predicate):
            entry=dev['wait_for'](label,lambda:(s if predicate(s:=control()) else None),timeout=15,interval=.12)
            report.append(entry)
            print(label,entry,flush=True)
            (out/'control.json').write_text(json.dumps(report,indent=2)+'\n')
            return entry
        def offered(s):
            return (s['hint'] or {}).get('key')=='arrival.sky' and s['hint']['canPress']
        start=at('before takeover',lambda s:s['epoch'] and not s['taken'] and offered(s))
        reconnect()
        active=at('AI still driving',lambda s:s['phase']=='PLAYING' and s['taken'] and s['role']==start['role'])
        time.sleep(.65)
        save('observer','taken')
        scene_setup.native(actor,kind='key',key='key.myriad.battlefield',holdTicks=3)
        awake=at('first input for wake only',lambda s:not s['taken'] and s['held']==0 and s['epoch']>active['epoch'])
        signal('returned')
        time.sleep(.6)
        at('fresh offer',lambda s:not s['taken'] and offered(s) and abs(s['y']-103)<.1)
        scene_setup.native(actor,kind='key',key='key.myriad.battlefield',holdTicks=3)
        at('fresh press',lambda s:not s['taken'] and s['held']==0 and s['y']>=106.9)
        save('observer','regained')
    if mode=='aperture':
        import aperture
        aperture.observe(dev,clients,out,save,reconnect,signal)
    if mode=='crossing':
        import crossing
        crossing.observe(dev,clients,out,save,reconnect,press)
    if mode=='beast':
        import beast
        beast.observe(dev,clients,out,save,reconnect,signal,until)
    if mode in ('gravity','gravity_cf'):
        import gravity
        gravity.observe(dev,clients,out,save,reconnect,signal,until,press,delay,mode=='gravity_cf')
    if mode=='dive':
        import dive
        dive.observe(dev,clients,out,save,reconnect,signal,until)
    if skyline:
        import skyline as monitor
        monitor.observe(dev,clients,out,save,reconnect,signal)
    if chart:
        c=clients['pilot']
        peer=clients['observer']
        def release():
            c.ensure_active()
            c.rpc('myriad.release',{})
        def open_map(ground):
            opened=scene_setup.native(c,kind='key',key='key.myriad.tactical_map',holdTicks=20)
            check(opened.get('realmFloor')=='SKY',f"auto floor {opened.get('realmFloor')} open={opened.get('tacticalMapOpen')}")
            if ground:
                scene_setup.native(c,kind='key',key='key.myriad.battlefield',holdTicks=2)
            time.sleep(.22)
            s=c.state()
            check(s.get('realmFloor')==('GROUND' if ground else 'SKY'),'wrong floor after cycle')
            return s
        def pins(scale,moving):
            for endpoint in clients.values():
                endpoint.ensure_active()
                endpoint.rpc('myriad.meshSamples',dict(scale=scale))
            time.sleep(.28)
            frame=open_map(not moving)
            save('pilot',f"scale-{scale}-"+('deck' if moving else 'ground'))
            release()
            old=max((x['serial'] for x in c.state()['mapSignals']),default=0)
            frame=open_map(not moving)
            targets=frame['realmPins']
            if moving:
                pin=next(s for s in targets if s['type']=='PLATFORM' and s['z']<0)
            else:
                entries=[s for s in targets if s['type']=='ENTRY' and abs(s['x'])>30]
                check(len(entries)==4,'missing four outer ramps')
                pin=entries[scale-1]
            # Vanilla may discard the first delta after a GUI resize. Feed a neutral event,
            # then read back the real HUD pointer before sending a button event.
            scene_setup.native(c,kind='map_move',x=frame['tacticalMapX'],y=frame['tacticalMapY'])
            moved=scene_setup.native(c,kind='map_move',x=pin['px'],y=pin['py'])
            cursor=(moved.get('tacticalMapX',-1),moved.get('tacticalMapY',-1))
            print('cursor',cursor,pin,frame.get('logicalMouseGrab'),flush=True)
            check(abs(cursor[0]-pin['px'])<=1 and abs(cursor[1]-pin['py'])<=1,'native cursor outside marker')
            pressed=scene_setup.native(c,kind='mouse',button=0,holdTicks=3)
            def received():
                s=c.state()
                theirs=peer.state()['mapSignals']
                shared=next((x for x in s['mapSignals'] if x['serial']>old and any(
                    x['serial']==y['serial'] and x['x']==y['x'] and x['z']==y['z'] for y in theirs)),None)
                return (shared,s) if shared else None
            try:
                point,after=dev['wait_for']('same mark received on both clients',received,timeout=3,interval=.05)
            finally:
                release()
            record=dict(scale=scale,gui=[frame['guiWidth'],frame['guiHeight']],view=frame['tacticalMapView'],
                        floor=frame['realmFloor'],pin=pin,click=[pressed['tacticalMapX'],pressed['tacticalMapY']],
                        pressDeck=pressed['northDeck'],receivedDeck=after['northDeck'],
                        received={k:point[k] for k in ('serial','kind','x','z')})
            print('chart',record,flush=True)
            check(abs(pin['z']-point['z'])<1e-5,'wrong lane or ramp')
            if moving:
                check(pressed['northDeck']+.1<point['x']<=after['northDeck']+.0001,'stale moving target')
            else:
                check(abs(pin['x']-point['x'])<1e-5,'wrong fixed point')
            report.append(record)
            (out/'chart.json').write_text(json.dumps(report,indent=2)+'\n')
            save('observer',f"scale-{scale}-received-"+('deck' if moving else 'ground'))
        until('initial ferry',lambda s:s.get('northDeck') is not None and s['y']==99)
        initial={r:c.state()['guiWidth'] for r,c in clients.items()}
        try:
            pins(1,False)
            pins(2,False)
            until('ferry in motion',lambda s:s['northDeck']>=-22)
            pins(3,True)
            reconnect()
            until('chart rejoined',lambda s:s.get('northDeck') is not None and s['y']==99,12)
            for scale in (3,4):
                pins(scale,False)
            check(len({e['gui'][0] for e in report})==4,'GUI scales not distinct')
        finally:
            for r,c in clients.items():
                c.ensure_active()
                c.rpc('myriad.meshSamples',dict(scale=3))
                check(c.state()['guiWidth']==initial[r],'restore managed default scale')
    if shuttle:
        def on_deck(s):
            return (s.get('northDeck') is not None and abs(s['x']-s['northDeck'])<1
                    and abs(s['y']-99)<.01 and abs(s['z']+17.5)<1.1)
        def trace(goal,arrived,limit=22):
            deadline=time.monotonic()+limit
            while time.monotonic()<deadline:
                dev['require_session'](sid)
                pair={k:sample(c) for k,c in clients.items()}
                report.append(pair)
                check(all(on_deck(s) for s in pair.values()),f'foot off deck {goal}: {pair}')
                if all(arrived(s) for s in pair.values()):
                    return
                time.sleep(.07)
            raise RuntimeError(f'timed out {goal}: {pair}')
        until('on deck',on_deck)
        trace('departing',lambda s:s['northDeck']>=-19)
        for role in ROLES:
            save(role,'departing')
        trace('moving',lambda s:s['northDeck']>=-12)
        reconnect()
        until('rejoined ferry',on_deck,12)
        for role in ROLES:
            save(role,'reconnected')
        trace('moored',lambda s:s['northDeck']>=25.49)
        time.sleep(.65)
        final={k:sample(c) for k,c in clients.items()}
        report.append(final)
        check(all(on_deck(s) and abs(s['x']-25.5)<.05 for s in final.values()),f'drift at dock: {final}')
        for role in ROLES:
            save(role,'moored')
        check(len(report)>30,'insufficient deck samples')
        (out/'shuttle.json').write_text(json.dumps(report,indent=2)+'\n')
        print('max client drift', {r:max(abs(p[r]['x']-p[r]['northDeck']) for p in report) for r in ROLES},flush=True)
    if gates:
        delay.roundtrip=150
        before=until('locked gate warnings',lambda s:(s.get('realmHint') or {}).get('key')=='gate.last'
                     and s['realmHint']['canPress'] and 10<=s['realmHint']['remaining']<=25)
        press()
        crossed=until('both gate exits',lambda s:(s.get('realmHint') or {}).get('key')=='gate.cooldown',6)
        check(crossed['pilot']['z']>53.5 and crossed['observer']['z']<39.5,'exit mismatch')
        for role in ROLES:
            save(role,'exit')
        signal('mirror')
        # Position and the next authorized hint are separate packets. Do not pair the old
        # exit cooldown with the new entrance, or the lobby snapshot with the return.
        def at_entrance(s):
            hint=s.get('realmHint') or {}
            return (hint.get('visiblePeer') and s['y']==103 and abs(s['z']-46.5)<3
                    and (hint.get('key')=='gate.station' if s['character']=='qingluo'
                         else hint.get('key')=='gate.enter' and hint.get('canPress')))
        outside=until('mutually visible before entering',at_entrance,6)
        check(outside['observer']['realmHint']['key']=='gate.enter','missing mirror entrance')
        delay.roundtrip=150
        scene_setup.native(clients['observer'],kind='key',key='key.myriad.battlefield',holdTicks=4)
        time.sleep(.55)
        inside=until('separate visibility',lambda s:s.get('realmHint') and not s['realmHint']['visiblePeer']
                     and not s['realmHint']['trackedPeer'],6)
        check(inside['observer']['y']==109 and inside['observer']['realmHint']['key']=='gate.return','hall position')
        print('hall tracking',[(r,s['realmHint']['trackedPeer']) for r,s in inside.items()],flush=True)
        for role in ROLES:
            save(role,'mirror')
        reconnect()
        rejoined=until('returned to the entrance',at_entrance,16)
        check(abs(rejoined['observer']['z']-44)<.15,'rejoin not at origin')
        save('observer','returned')
        (out/'portal.json').write_text(json.dumps(dict(before=before,crossed=crossed,outside=outside,
                                                     inside=inside,rejoined=rejoined),indent=2)+'\n')

    for n,rtt in enumerate(() if mode else (0,80,150,250),1):
        delay.roundtrip=rtt
        signal('round-'+str(n))
        def usable(state,key):
            h=state.get('realmHint') or {}
            return state['screen']=='none' and h.get('key')==key and h.get('canPress')
        before=until('two offers',lambda s:usable(s,'arrival.sky') and abs(s['y']-103)<.1)
        check(before['pilot']['realmHint']['x']==25.5 and before['observer']['realmHint']['x']==33.5,
              'private waypoint mismatch')
        for role in ROLES:
            save(role,f'{rtt}-offer')
        started=time.monotonic()
        press()
        high=until('two bridge landings',lambda s:usable(s,'arrival.return') and s['y']>=106.9,8)
        observed=round(1000*(time.monotonic()-started),1)
        for role in ROLES:
            save(role,f'{rtt}-bridge')
        rejoined=None
        if n==3:
            reconnect()
            rejoined=until('same bridge after rejoin',lambda s:usable(s,'arrival.return') and s['y']>=106.9,14)
            check(rejoined['observer']['character']==high['observer']['character'],'changed role')
            save('observer','rejoined')
        press()
        returned=until('two returns',lambda s:s['y']<103.1 and s['y']>=103 and abs(s['z']-46.5)<2.5
                       and (s.get('realmHint') or {}).get('key')=='arrival.sky',8)
        check(delay.connected>=2,'both clients must traverse the local test link')
        readings=sorted(v for t,v in delay.readings if t==rtt)
        check(len(readings)>10,'no concurrent transport samples')
        print('round',n,'configured RTT',rtt,'observed ascent ms',observed,'samples',len(readings),flush=True)
        report.append(dict(round=n,configuredRttMs=rtt,combinedAscentWaitMs=observed,
                           oneWaySamples=len(readings),medianAddedMs=readings[len(readings)//2],
                           before=before,high=high,rejoined=rejoined,returned=returned))
        (out/'rounds.json').write_text(json.dumps(report,indent=2)+'\n')
    delay.roundtrip=0
    signal('finish')
    until('both in lobby',lambda s:s['phase']=='WAITING' and not s.get('realmHint'),20)
    expected=4 if mode=='crossing' else 2 if mode in ('gravity','gravity_cf') else 1 if mode=='control' else 3 if gates or mode=='aperture' else 0 if mode else 16
    def completed():
        server=(dev['STATE_DIR']/'server.log').read_text(errors='replace')
        markers=[line.split('[realm-duo] ',1)[1] for line in server.splitlines() if '[realm-duo] ' in line]
        action='anchors=9' if skyline else f'exact inputs={expected}'
        return markers if f'PASS run={run} {action} participants=6 restored and saved' in markers else None
    markers=dev['wait_for']('saved and released arena',completed,timeout=12,interval=.2)
    check(len([s for s in markers if s.startswith('player=')])==expected and
          sum(s.startswith('resumed ') for s in markers)==1,'unexpected input or rejoin count')
    (out/'server-events.txt').write_text('\n'.join(markers)+'\n')


async def run(args):
    check(not CONTEXT['load_state'](),'existing session must be left untouched')
    bridge=CONTEXT['find_bridge_jar'](args.bridge_jar)
    out=args.output.resolve()
    out.mkdir(parents=True)
    args.port=CONTEXT['session_capacity'].select_ports({},args.port)['server']
    meta=prepare(args.mode in ('shuttle','chart','skyline','gravity_cf'),args.mode=='crossing')
    (out/'input.json').write_text(json.dumps(meta,indent=2)+'\n')
    link=LocalDelay(args.port)
    async with await asyncio.start_server(link.accept,'127.0.0.1',0) as proxy:
        listen=proxy.sockets[0].getsockname()[1]
        env=dict(os.environ,MYRIAD_REALMFALL_DUO=meta['runId'],MYRIAD_REALMFALL_LINK=str(listen))
        def session(*argv):
            subprocess.run([sys.executable,str(DEV),*argv],env=env,cwd=ROOT,check=True)
        sid=None
        try:
            await asyncio.to_thread(session,'up','--mode','duo','--arena','3v3','--port',str(args.port),'--bridge-jar',str(bridge))
            sid=CONTEXT['load_state']()['sessionId']
            await asyncio.to_thread(trial,meta['runId'],link,out,sid,args.mode)
        finally:
            if sid and CONTEXT['load_state']().get('sessionId')==sid:
                await asyncio.to_thread(session,'down')
            await asyncio.to_thread(session,'status','--passive')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument('--shuttle',dest='mode',action='store_const',const='shuttle',help='Track CF-1 ferry travel and reconnect on a moving deck')
    mode.add_argument('--chart',dest='mode',action='store_const',const='chart',help='CF-1 teammate signals with floor selection and reconnect')
    mode.add_argument('--skyline',dest='mode',action='store_const',const='skyline',help='Compare live sky warnings, motion settings and frame intervals')
    mode.add_argument('--dive',dest='mode',action='store_const',const='dive',help='Test submerged disconnect and decompression in Cherry')
    mode.add_argument('--aperture',dest='mode',action='store_const',const='aperture',help='Test sight revocation and cross-gate beams')
    mode.add_argument('--crossing',dest='mode',action='store_const',const='crossing',help='Continuous 1:1 ground to moving foot to back-city passage')
    mode.add_argument('--beast',dest='mode',action='store_const',const='beast',help='Compare independent model detail, clipping and riding the city')
    mode.add_argument('--gravity-cloudforge',dest='mode',action='store_const',const='gravity_cf',help='Cloudforge opposite wall at 250 ms RTT')
    mode.add_argument('--gravity',dest='mode',action='store_const',const='gravity',help='Inverted and wall contact with camera and input checks')
    mode.add_argument('--control',dest='mode',action='store_const',const='control',help='Check room takeover, wake and fresh trial actions')
    mode.add_argument('--gates',dest='mode',action='store_const',const='gates',help='Test simultaneous portal transit and hall disconnect')
    parser.add_argument('--bridge-jar',help='Project-verified local MCPFabric jar')
    parser.add_argument('--port',type=int,default=25763)
    args=parser.parse_args()
    if not 1024<=args.port<=65534:
        parser.error('Expected a non-privileged loopback port pair')
    asyncio.run(run(args))
