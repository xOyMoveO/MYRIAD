"""Synthesize and decode-check 48 mono one-shots. Requires numpy and ffmpeg."""
import json, subprocess
from pathlib import Path
import numpy as np

ASSETS = Path(__file__).resolve().parents[2] / "src/main/resources/assets/myriad"
OUT = ASSETS / "sounds/skill/cendu"
RATE = 44100
# Cue, duration, resonant pitch, sweep ratio, turbulence, noise smoothing samples.
BANK = [
    ("wood",.18,173,-.22,.45,9), ("silk",.24,660,-.65,2,4),
    ("draw",.30,345,.85,.82,6), ("ring",.51,1250,-.03,.06,3),
    ("jab1",.18,290,.55,.57,6), ("jab2",.19,333,-.28,.66,7),
    ("jab3",.21,380,.62,.69,4), ("jab4",.26,232,.25,.71,9),
    ("perfect",.49,989,.014,.10,5), ("crest1",.28,330,.18,.32,21),
    ("crest2",.34,415,.19,.34,19), ("crest3",.52,494,.2,.4,14),
    ("ebb",.38,490,-.64,.64,18), ("shield",.28,219,.15,.42,13),
    ("break",.43,410,-.6,.78,3), ("step",.24,197,.62,1,12),
    ("guard",.29,140,-.35,.4,5), ("catch",.36,699,-.09,.32,7),
    ("dodge",.32,570,.43,.49,4), ("sweep",.88,106,-.45,1.2,22),
    ("rush",.59,152,.75,1.5,15), ("wave",.78,112,.27,1,28),
    ("fracture",.26,804,-.39,.54,2), ("flurry",.42,738,.26,.15,6)
]

def synth(params, seed):
    cue,seconds,freq,sweep,air,smooth=params
    rng=np.random.default_rng(seed)
    t=np.arange(round(seconds*RATE))/RATE
    u=t/seconds
    phase=2*np.pi*freq*rng.uniform(.958,1.042)*t*(1+sweep*u/2)
    tone=np.sin(phase)+.38*np.sin(phase*2.01)+.18*np.sin(phase*3.82)*np.exp(-u*7)
    noise=np.convolve(rng.standard_normal(len(t)),np.ones(smooth)/np.sqrt(smooth),'same')
    water=np.zeros_like(t)
    for _ in range(9):
        a=np.maximum(0,t-rng.uniform(.01,seconds*.76))
        water+=np.sin(a*rng.uniform(2000,9000)*(1+8*a))*np.exp(-85*a)
    body=tone*np.exp(-5*u)+air*noise*(.42+.3*np.sin(6*u))*np.exp(-2*u)
    if cue not in ('wood','guard','ring','silk','draw'): body+=.25*water
    body*=np.minimum(t/.005,1)*np.minimum(1,(1-u)*7)
    return (.66*body/np.max(np.abs(body))).astype('<f4')

def main():
    OUT.mkdir(parents=True,exist_ok=True)
    path=ASSETS/'sounds.json'
    obj=json.loads(path.read_text('utf8'))
    for i,row in enumerate(BANK):
        names=[]
        for n in (1,2):
            name=f'{row[0]}_{n}'
            dest=OUT/(name+'.ogg')
            samples=synth(row,22300+i*2+n)
            cmd=['ffmpeg','-loglevel','error','-y']
            subprocess.run(cmd+['-f','f32le','-ar',str(RATE),'-ac','1','-i','-','-c:a','libvorbis','-q:a','5',str(dest)],input=samples.tobytes(),check=True)
            raw=subprocess.check_output(cmd+['-i',str(dest),'-f','f32le','-'])
            x=np.frombuffer(raw,dtype='<f4')
            assert abs(len(x)-len(samples))<=1024 and .08<max(abs(x))<1 and np.std(x)>.01 and np.std(x[-128:])<.02,name
            names.append('myriad:skill/cendu/'+name)
            print(name,len(x),round(max(abs(x)),3),round(np.std(x),4))
        obj['cendu_'+row[0]]={'sounds':names}
    path.write_text(json.dumps(obj,ensure_ascii=False,indent=2)+'\n','utf8')

if __name__=='__main__':
    main()
