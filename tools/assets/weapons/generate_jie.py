"""Compile Broken Crescent and Jie garments through MYRIAD's editable cuboid pipeline."""
from pathlib import Path
import json
import sys
from itertools import count
from uuid import uuid5, NAMESPACE_URL

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT/'art_source/jie-rift'
ASSETS = ROOT/'src/main/resources/assets/myriad'
sys.path.insert(0, str(ROOT/'.agents/skills/minecraft-ai-generate-bbmodel/scripts'))
import generate_bbmodel as compiler

COLORS = {
    'wood': ('231b2b','34293a','181322'), 'ink': ('171425','252237','0e0d1c'),
    'steel': ('383349','484460','28263d'), 'rim': ('746b95','a89dc7','554e74'),
    'silver': ('c4c6ee','d7dbff','a7a6cd'), 'edge': ('f5faff','dff1ff','edf5ff'),
    'light': ('e1d5ff','ffefff','cdbaff'), 'violet': ('8950f5','7030b4','b578ff'),
    'abyss': ('43286d','342055','573694'), 'gold': ('dba662','f2cd89','b07e43'),
    'straw': ('a57546','d0a466','775132'), 'rope': ('62445c','73566b','423045'),
    'snow': ('e0ddf1','fcfaff','cbc5e1'), 'cloth': ('302640','3b3251','252030'),
}
PARTS = []
REGIONS = []
for i,(name,colors) in enumerate(COLORS.items()):
    x, y = 16*(i%8), 16*(i//8)
    # Continuous edge light and shade, including the smaller cropped UVs.
    for suffix, u, width, tone in (('rim',0,2,1), ('body',2,11,0), ('shade',13,3,2)):
        REGIONS.append(dict(id=name+'_'+suffix, rect=[x+u,y,width,16], fill='#'+colors[tone]))


def cube(name,center,size,color,rotation=0):
    idx = list(COLORS).index(color)
    u,v = 16*(idx%8),16*(idx//8)
    faces={}
    for k,side in enumerate(('north','east','south','west','up','down')):
        i,j = ((0,1),(2,1),(0,1),(2,1),(0,2),(0,2))[k]
        w,h = (min(16,max(1,round(size[a]*3))) for a in (i,j))
        faces[side]={'uv':[u,v,u+w,v+h],'region':color}
    PARTS.append(dict(id=name,pos=[c-w/2 for c,w in zip(center,size)],size=list(size),
                      pivot=list(center),rot=[0,0,rotation],uv_mode='per_face',faces=faces))


def write(path,data):
    path.write_text(json.dumps(data,indent=2)+'\n',encoding='utf8')


def compile_item(name, variants=None, display=None):
    spec=dict(meta=dict(name=name,schema_version=1),target='item',
              atlas=dict(width=128,height=32,regions=REGIONS),parts=PARTS,face_details=[])
    write(OUT/(name+'.spec.json'),spec)
    compiler.validate_schema(spec)
    issues=compiler.validate_geometry(spec)
    serial=count()
    compiler._uuid=lambda:str(uuid5(NAMESPACE_URL,f'myriad:{name}/{next(serial)}'))
    texture=compiler.render_atlas(spec,128,32)
    model=compiler.build_bbmodel(spec,128,32,texture,name+'.png',preserve_subgrid=True)
    issues+=compiler.validate_bbmodel(model,spec)
    if issues:
        raise ValueError(issues)
    model['meta'].update(model_format='java_block',format_version='4.10')
    model['textures'][0].update(name=name+'.png',folder='item',namespace='myriad')
    model['display']=display or {}
    write(OUT/(name+'.bbmodel'),model)
    (ASSETS/f'textures/item/{name}.png').write_bytes(texture)
    for variant,predicate in (variants or {name:lambda _:True}).items():
        elements=[]
        for e in model['elements']:
            if not predicate(e['name']):
                continue
            assert min(e['from'])>=-16 and max(e['to'])<=32,e['name']
            obj={k:e[k] for k in ('name','from','to')}
            if e['rotation'][2]:
                obj['rotation']=dict(origin=e['origin'],axis='z',angle=e['rotation'][2],rescale=False)
            obj['faces']={face:dict(uv=[value/(8 if ix%2==0 else 2) for ix,value in enumerate(f['uv'])],
                                    texture='#0',**({'light_emission':12} if 'rune' in e['name'] else {}))
                          for face,f in e['faces'].items()}
            elements.append(obj)
        assert elements,variant
        item=dict(credit='MYRIAD / art_source/jie-rift/'+name+'.spec.json',ambientocclusion=False,
                  gui_light='front',textures={'0':'myriad:item/'+name,'particle':'myriad:item/'+name},
                  elements=elements,display=display or {})
        write(ASSETS/f'models/item/{variant}.json',item)
        write(ASSETS/f'items/{variant}.json',dict(model=dict(type='minecraft:model',model='myriad:item/'+variant)))
    print(name,len(PARTS),'cuboids')
    PARTS.clear()


def weapon():
    cube('haft',(8,5,8),(1.125,38,1.125),'wood')
    cube('pike',(8,-14,8),(.625,3.75,.625),'silver')
    cube('spike',(8,-15.5,8),(.375,1,.375),'edge')
    for i,y in enumerate((-12,-9,1,11,17,21,23)):
        cube('ferrule'+str(i),(8,y,8),(1.625,.875,1.625),'steel')
        cube('lip'+str(i),(8,y+.5,8),(1.75,.1875,1.75),'gold' if i in (0,4,6) else 'rim')
    for i in range(12):
        cube('wrap'+str(i),(8,2+i*.72,8),(1.31,.62,1.31),'ink' if i%2 else 'cloth')
    cube('flange',(8,23.7,8),(2.5,.625,2.5),'rim')
    cube('rune_gap',(8,24.64,8),(.44,1.12,.44),'violet',22.5)
    cube('rune_star',(8,24.64,8),(.72,.72,.72),'light',45)
    cube('socket',(8,26.6,8),(3.25,2.5,2.25),'steel')
    cube('crest',(8,27.7,8),(3.25,3.25,2.5),'ink',45)
    cube('core',(8,27.7,8),(2.4,2.4,2.65),'gold',45)
    cube('rune_lens',(8,27.7,8),(2,2,2.8),'abyss',45)
    cube('rune_eye',(8,27.7,8),(.5,1.5,3),'light',22.5)
    # Curved back claw to the right of the socket.
    for i in range(9):
        cube('spur'+str(i),(9.5+i*.625,27+.30*i-.065*i*i,8),(.75,2.55-.23*i,1.2-.08*i),'steel' if i<6 else 'silver')
    # The inner and outer parabolas meet at a thin downturned silver point.
    for i in range(45):
        u=i/44
        x=6.5-i*.49
        upper=29.2+4*u-15*u*u
        lower=25.3+5*u-12.4*u*u
        middle=(upper+lower)*.5
        width=upper-lower+.30*u
        depth=1.5-.95*u
        cube(f'blade{i}',(x,middle,8),(.49,width+.21,depth),'ink')
        cube(f'bevel{i}',(x,lower+.32*width,8),(.47,width*.49,depth+.07),'steel')
        cube(f'silver{i}',(x,lower+.14*width,8),(.45,.28*width+.125,depth+.14),'silver')
        cube(f'edge{i}',(x,lower-.035,8),(.43,.21+.36*u,depth+.21),'edge')
        if i%7 in (2,3,4) and i<34:
            cube(f'rune{i}',(x,middle+.1,8),(.41,.1875,depth+.28),'violet')
        if i<41:
            cube(f'rail{i}',(x,upper,8),(.46,.1875,depth+.03),'rim')
    for i,(x,y,w,a) in enumerate([(5.3,30.6,2.4,0),(1.6,31.05,3.2,0),(-2.55,30.75,3.2,0),
                                   (-6.55,29.1,3.4,22.5),(-10.1,26.45,2.9,45),(-13.1,23.3,2.4,45)]):
        cube(f'shard{i}',(x,y,8),(w,.82,.72),'ink',a)
        cube(f'shard_rim{i}',(x,y+.12,8),(w*.84,.50,.84),'steel',a)
        cube(f'shard_tip{i}',(x,y+.36,8),(w*.56,.28,.64),'silver',a)
        cube(f'shard_rune{i}',(x,y+.08,8),(w*.66,.22,.96),'violet',a)
    def pose(r,t,s):return dict(rotation=r,translation=t,scale=[s]*3)
    display={'gui':pose([0,12,-30],[.8,.2,0],.33),'ground':pose([0,0,-45],[0,2,0],.34),
             'fixed':pose([0,0,0],[0,0,0],.34)}
    for hand in ('right','left'):
        display['thirdperson_'+hand+'hand']=pose([10,-90,0],[0,-1.5,1.5],.88)
        display['firstperson_'+hand+'hand']=pose([-32,85,0],[0,2,0],.53)
    compile_item('queyue',{'queyue':lambda _:True,'queyue_haft':lambda s:not s.startswith('shard'),
                            'queyue_shards':lambda s:s.startswith('shard')},display)


def clothes():
    cube('hair_crown',(8,11.75,8),(8.9,1.7,8.9),'snow')
    cube('hair_brow',(8,9.95,12.24),(8.7,2.35,.52),'snow')
    cube('hair_back',(8,8.5,3.85),(8.6,6.4,1.2),'silver')
    for i in (-1,1):
        cube(f'hair_lock{i+1}',(8+i*4.2,7.1,9.55),(1.15,8.6,3.85),'snow')
        cube(f'hair_side{i+1}',(8+i*4.3,7.7,6.6),(1.15,8.2,2.25),'silver')
    for i in range(8):
        cube(f'hair_bang{i}',(4.5+i,9.2,12.36+(i%2)*.07),(1.02,3.1-.25*(i%4),.42),'snow',-22.5 if i<4 else 22.5)
    cube('hair_tie',(8,13.4,5.7),(2.9,1.3,2.9),'gold')
    cube('hair_knot',(8,14.9,5.3),(3.2,2.1,3.5),'silver')
    cube('hair_pin',(8.6,14.55,5.25),(6.8,.42,.42),'gold',22.5)
    for i in range(4):
        cube(f'tail_strand{i}',(7+i*.73,7.8,8+(i%2)*.14-.07),(.88,10.4-i%3,1.22-i*.05),'silver' if i%2 else 'snow')
    cube('tunic_body',(8,8,8),(8.5,12.3,4.5),'ink')
    for i in (-1,1):
        cube('tunic_wrap'+str(i+1),(8+i*1.7,11.6,10.43),(1.16,5.7,.3),'silver' if i>0 else 'cloth',-22.5*i)
    cube('tunic_belt',(8,4.8,8),(8.8,1.6,4.8),'steel')
    cube('tunic_gem',(8,4.8,10.55),(1,1,.45),'gold',45)
    cube('straw_mantle',(8,9.1,8),(6.2,1.3,5.8),'straw')
    for i in range(6):
        cube(f'straw_fiber{i}',(5.3+i*1.08,7.2-(i%2)*.35,8+(i%2)*.08),(.96,4.4+i%3*.55,5.4-i*.06),'straw' if i%2 else 'gold')
    cube('sleeve_arm',(8,8,8),(4.32,10,4.4),'cloth')
    cube('sleeve_cuff',(8,3.45,8),(4.6,.8,4.65),'silver')
    cube('coat_panel',(8,8,8),(4.15,10,4.45),'ink')
    cube('coat_trim',(8,3,8),(4.24,.65,4.6),'silver')
    cube('halo_iron',(8,8,8),(4.6,1.25,.82),'ink')
    cube('halo_lip',(8,8.55,8),(3.9,.30,.94),'silver')
    cube('halo_rune',(8,7.65,8),(3.4,.26,1.06),'violet')
    cube('halo_joint',(8,8,8),(1.55,1.55,1.2),'rim',45)
    cube('halo_gem',(8,8,8),(1.05,1.05,1.36),'light',45)
    cube('ear_stem',(8,8,8),(.24,4.8,.24),'gold')
    for i in range(6):
        cube('ear_grain'+str(i),(8+(-1)**i*.30,8.4-.52*i,8+(i%2)*.06),(.52,.78,.50),'gold' if i%2 else 'straw',(-1)**i*22.5)
    cube('grip_palm',(8,8,8),(2.45,2.75,2.45),'ink')
    for i in range(4):
        cube('grip_finger'+str(i),(8.25,7.1+i*.58,9.24),(2.1,.46,.56),'silver' if i%2==0 else 'cloth')
    cube('grip_thumb',(6.75,8.5,8.85),(.76,1.65,1.05),'steel',22.5)
    cube('grip_wrap',(8,8,6.68),(2.58,2.4,.38),'steel')
    cube('grip_trim',(8,9.35,8),(2.66,.35,2.66),'silver')
    cube('grip_pin',(8,8,6.42),(.85,.85,.24),'gold',45)
    cube('orb_rune_core',(8,8,8),(3.2,3.2,3.2),'violet',45)
    cube('orb_rune_band',(8,8,8),(1.2,4.2,3.8),'light',22.5)
    cube('orb_rune_glow',(8,8,8),(4.2,1.2,3.8),'light',45)
    cube('orb_rune_eye',(8,8,8),(1.6,1.6,4.2),'edge',45)
    compile_item('jie_garb',{'jie_garb_'+n:lambda k,n=n:k.startswith(n+'_')
                             for n in ('hair','tail','tunic','straw','sleeve','coat','halo','ear','grip','orb')})


if __name__=='__main__':
    weapon()
    clothes()
