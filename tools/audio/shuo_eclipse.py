"""Re-cut the five shipped CC0 Foley stems. Run with uv run --with numpy --with soundfile."""
import json
from pathlib import Path
import numpy as np
import soundfile as sf

root=Path(__file__).resolve().parents[2]/'src/main/resources/assets/myriad'
out=root/'sounds/skill/shuo'
bank=json.loads((root/'sounds.json').read_text())
# Lead, layer, playback rate, layer delay (ms), tail length (ms), variants.
recipes={
    'cut_down':('slash','charge',.95,25,260,3),
    'cut_rise':('slash','draw',1.22,17,210,3),
    'cut_sweep':('slash','slash',.82,49,290,3),
    'cut_return':('draw','slash',1.18,34,245,3),
    'step':('charge','slash',1.25,32,185,2),
    'graze':('slash','draw',1.48,24,155,2),
    'perfect':('parry','sheathe',1.37,36,205,2),
    'break_arrow':('sheathe','parry',1.68,24,125,2),
    'mark':('parry','draw',1.5,44,154,2),
    'burst':('sheathe','parry',.73,23,255,2),
    'ready':('draw','parry',1.42,85,300,1),
    'pursuit':('charge','sheathe',1.58,66,212,1),
    'flash':('draw','slash',.89,62,310,1),
    'reverse':('slash','parry',1.03,70,245,1),
    'interrupt':('parry','draw',.8,90,350,1),
    'silent':('charge','draw',.62,117,560,1),
    'finish':('parry','sheathe',.55,64,465,1),
    'kill':('draw','parry',.76,105,420,1),
    'moon_1':('slash','draw',.91,50,245,1),
    'moon_2':('slash','parry',1.15,60,257,1),
    'moon_3':('parry','slash',.71,40,355,1),
    'friction':('charge','draw',.9,82,350,1),
}
for name,(lead,layer,speed,delay,length,count) in recipes.items():
    entries=[]
    for i in range(count):
        mix=np.zeros(length*48)
        for stem,rate,offset,gain in [(lead,speed+.064*i,0,1),(layer,1.16-.07*i,delay*48,.48)]:
            samples,hz=sf.read(out/(stem+'.ogg'))
            assert samples.ndim==1
            mix[offset:]+=gain*np.interp(np.arange(len(mix)-offset)*rate*hz/48000,
                                         np.arange(len(samples)),samples,right=0)
        mix[:96]*=np.linspace(0,1,96)
        mix[-1200:]*=np.linspace(1,0,1200)**2
        key=f'{name}_{i+1}'
        sf.write(out/(key+'.ogg'),mix*.46/max(abs(mix)),48000,subtype='VORBIS')
        entries.append(dict(name='myriad:skill/shuo/'+key,attenuation_distance=18))
    bank['shuo_'+name]=dict(sounds=entries)
(root/'sounds.json').write_text(json.dumps(bank,ensure_ascii=False,indent=2)+'\n')
print(','.join(json.dumps(k) for k in recipes))
