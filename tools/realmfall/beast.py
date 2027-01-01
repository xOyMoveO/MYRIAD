"""Two-client WBR-CR-001 test. Compare the same pose at different LODs on a single server."""
import json
import statistics
import time


def observe(dev,clients,out,save,reconnect,signal,until):
    report={}
    def read(role,reset=False):
        c=clients[role]
        c.ensure_active()
        return c.rpc('myriad.beastSamples',dict(reset=int(reset)))

    def require(ok,why):
        if not ok:
            raise RuntimeError(why)

    def sample(label,detail,parts,visible,shot=True):
        def ready():
            row=read('pilot')
            return row if row['detail']==detail and row['total']==parts and visible(row['visible']) else None
        try:
            dev['wait_for'](label,ready,timeout=9,interval=.12)
        except RuntimeError:
            print('last',read('pilot'),read('observer'),flush=True)
            raise
        for role in clients:
            initial=read(role,True)
            if label=='far':
                report['load-'+role]={k:v for k,v in initial.items() if k!='frames'}
        time.sleep(1.15)
        for role in clients:
            data=read(role,True)
            rows=sorted(v/1e6 for v in data['frames'])
            require(len(rows)>=5 and data['dropped']==0,'incomplete frame window')
            if role=='observer':
                require(data['detail']=='LOCAL' and data['total']==389 and data['visible']>0,'peer detail leaked')
            else:
                require(data['detail']==detail and data['total']==parts and visible(data['visible']),'unstable '+label)
            data.update(p50ms=round(statistics.median(rows),3),p95ms=round(rows[(len(rows)*95-1)//100],3),
                        maxMs=round(rows[-1],3))
            report[label+'-'+role]=data
            print(label,role,data['detail'],data['visible'],data['total'],len(rows),data['p95ms'],flush=True)
        (out/'beast.json').write_text(json.dumps(report,indent=2)+'\n')
        if shot:
            save('pilot',label)
    def in_scene(s):
        return (s.get('realmHint') or {}).get('key','').startswith('colossus.')
    until('two worldbearer views',in_scene)
    sample('far','DISTANT',141,lambda n:n>80)
    save('observer','near-peer')
    for label,detail,n,condition in [
            ('middle','SEGMENT',336,lambda v:v>100),
            ('near','LOCAL',389,lambda v:v>100),
            ('partial','LOCAL',389,lambda v:0<v<389),
            ('away','LOCAL',389,lambda v:v==0)]:
        signal(label)
        sample(label,detail,n,condition)
    require(report['partial-pilot']['visible']<report['near-pilot']['visible'],'no geometry clipped')
    signal('full')
    sample('full','FULL',389,lambda v:0<v<389)
    signal('city')
    settled=until('stable city',lambda s:in_scene(s) and abs(s['y']-109)<.01,9)
    time.sleep(.6)
    save('pilot','city')
    reconnect()
    rejoined=until('same back city',lambda s:in_scene(s) and abs(s['y']-109)<.01,18)
    require(settled['observer']['character']==rejoined['observer']['character'],'seat changed')
    report['stable']=settled
    report['rejoined']=rejoined
    (out/'beast.json').write_text(json.dumps(report,indent=2)+'\n')
    save('observer','rejoined')
