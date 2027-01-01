"""Bake WBR-CR-001 into nested, flat-colour cuboids. Run after editing the source model."""
import argparse
import json
import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT/'tools/assets/models'), str(ROOT/'tools/model-check')]
from render_bbmodel import cuboid_faces, transform, NORMALS
from check_coplanar import face_normal, face_overlaps

SRC = ROOT/'art_source/realms/worldbearer/cr/wbr-cr-001'
DEST = ROOT/'src/main/resources/assets/myriad/realm/worldbearer.json'


def crossing_clearance(mesh):
    """Conservative WBR-CR-001 swept boxes for both 1:1 transfer lanes."""
    bounds=[]
    for part in mesh:
        a=part['vertices']
        low=[8*min(a[i::3]) for i in range(3)]
        high=[8*max(a[i::3]) for i in range(3)]
        if part['group']==3:
            high[1]+=4  # complete stroke of the right foreleg
        bounds.append((part['id'],low,high))
    for z in [-239.5,-235.5]:
        outside=214-(z+239.5)
        berth=-32.5-(z+239.5)
        # The top-contact segments are checked in the rising foot's frame.
        path=[(420.5,16,z),(184.3,16,z),(184.3,36,z),(182.5,36,z),(outside,44,z),
              (outside,285,z),(outside,285,berth),(48.5,285,berth),(48.5,240,berth)]
        for start,end in zip(path,path[1:]):
            lo=[min(a,b)-d for a,b,d in zip(start,end,(.299,0,.299))]
            hi=[max(a,b)+d for a,b,d in zip(start,end,(.299,1.8,.299))]
            for name,a,b in bounds:
                if all(a[i]<hi[i]-1e-6 and b[i]>lo[i]+1e-6 for i in range(3)):
                    raise ValueError(('Blocked crossing',name,start,end))


def bake():
    low = json.loads((SRC/'silhouette.bbmodel').read_text())['elements']
    parts = json.loads((SRC/'distant.bbmodel').read_text())['elements']
    spec = json.loads((SRC/'distant.spec.json').read_text())
    palette = {r['id']:int(r['fill'][1:],16) for r in spec['atlas']['regions'] if 'fill' in r}
    definitions = {p['id']:p for p in spec['parts']}
    distant = {p['name'] for p in low}
    assert len(parts)==len(definitions)==389 and len(distant)==145
    # All levels share vertex positions. Additional detail is additive, never a second shell.
    mesh = []
    seams = {}
    template = {}
    for part in parts:
        key = part['name']
        definition = definitions[key]
        assert definition['pos']==part['from'] and definition.get('rot',[0,0,0])==part['rotation']
        assert all(abs(x+y-z)<1e-6 for x,y,z in zip(part['from'],definition['size'],part['to']))
        root = key
        group = 0
        while root:
            if root=='skull':
                group=1
                break
            if root in ('lfore','rfore','lhind','rhind'):
                group=2 if root in ('lfore','rhind') else 3
                break
            root=definitions[root].get('parent')
        lod=0 if key in distant else 1 if math.prod(definition['size'])>=10 else 2
        if key in ('lforefoot','rforefoot','lhindfoot','rhindfoot'):
            west=key.startswith('l')
            fore='fore' in key
            center=[4*(a+b) for a,b in zip(part['from'],part['to'])]
            assert center==[-128 if west else 128,16,-200 if fore else 184]
            assert definition['size']==[14,4,16] and lod==0
        eye=(int(key[-1])+1+(3 if key.startswith('r') else 0)) if key[1:].startswith('eye') and key[-1].isdigit() else 0
        corners=[]
        for face,vertices in cuboid_faces(part).items():
            points=[tuple(round(v,6) for v in transform(pt,part)) for pt in vertices]
            normal=transform(NORMALS[face],part,True)
            if sum(a*b for a,b in zip(normal,face_normal(points)))<0:
                points.reverse()
            for point in points:
                if point not in corners: corners.append(point)
            indices=[corners.index(pt) for pt in points]
            if template.setdefault(face,indices)!=indices:
                raise ValueError('Unstable winding at '+key+' '+face)
        assert len(corners)==8
        color=palette[key]
        mesh.append(dict(id=key,lod=lod,group=group,eye=eye,rgb=color,cap=palette.get(key+'_cap',color),
                         vertices=[x for point in corners for x in point]))
        seams[key]=(part['from'],part['to'])
    mesh.sort(key=lambda p:p['lod'])
    # Crossing the switches must not open the load-bearing joints, including the low head pose.
    for a,b,offset in [('skull','neck',-6.2),('neck','body',0),('shell','body',0),('garden','shell',0),
                       ('lforefoot','lfore',0),('rforefoot','rfore',0),('lhindfoot','lhind',0),('rhindfoot','rhind',0)]:
        assert all(next(row for row in mesh if row['id']==k)['lod']==0 for k in (a,b))
        for i in range(3):
            dy=offset if i==1 else 0
            assert max(seams[a][0][i]+dy,seams[b][0][i])<=min(seams[a][1][i]+dy,seams[b][1][i]), (a,b,i)
    for lowered in (False,True):
        for step in (0,1,-1):
            faces=[]
            for i,row in enumerate(mesh):
                v=row['vertices']
                dy=(-6.2 if lowered else 0) if row['group']==1 else 2.2 if row['group']==(2 if step==1 else 3) and step else 0
                for name,idx in template.items():
                    quad=[(v[3*k],v[3*k+1]+dy,v[3*k+2]) for k in idx]
                    faces.append((i,name,quad))
            errors=list(face_overlaps(faces))
            if errors:
                raise ValueError((lowered,step,len(errors),[(mesh[i]['id'],mesh[j]['id'],f) for i,j,f,_ in errors[:6]]))
    crossing_clearance(mesh)
    levels=[sum(p['lod']<=k for p in mesh) for k in range(3)]
    print('WBR-CR-001',levels,'6 poses, 8 joints, 4 contact boxes, 2 full-scale routes, no coplanar overlap')
    return ('{"faces":'+json.dumps(list(template.values()))+',"parts":[\n'
            +',\n'.join(json.dumps(p,separators=(',',':')) for p in mesh)+'\n]}\n')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check',action='store_true')
    text=bake()
    if parser.parse_args().check:
        if DEST.read_text()!=text: raise SystemExit('Stale worldbearer geometry')
    else:
        DEST.parent.mkdir(exist_ok=True,parents=True)
        DEST.write_text(text)
