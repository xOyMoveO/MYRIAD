"""Render the editable keyframes of CF-1 into a silent 20 Hz comparison reel."""
import json
from pathlib import Path
import subprocess

from PIL import Image, ImageDraw
from render_bbmodel import render

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT/"build/cloudforge"


def sample(keys, tick):
    for a,b in zip(keys,keys[1:]):
        if b["time"]*20>=tick:
            alpha=(tick/20-a["time"])/(b["time"]-a["time"])
            start=a["data_points"][0]
            end=b["data_points"][0]
            return [float(start[k])*(1-alpha)+float(end[k])*alpha for k in "xyz"]
    raise ValueError(tick)


def pose(model, name, tick):
    anim=next(c for c in model["animations"] if c["name"]==name)["animators"]
    elements={e["uuid"]:e for e in model["elements"]}
    def visit(nodes, inherited):
        for node in nodes:
            if isinstance(node,str):
                elements[node]["_transform"]=inherited
                continue
            frames=anim.get(node["uuid"],{}).get("keyframes",[])
            moves=[]
            for channel, key in (("rotation","rotation"),("position","translation")):
                keys=[k for k in frames if k["channel"]==channel]
                if keys:
                    moves.append({"origin":node["origin"],key:sample(keys,tick)})
            visit(node["children"],moves+inherited)
    visit(model["outliner"],[])


def main():
    models=[json.loads((ROOT/f"art_source/cloudforge/cloudforge_{name}.bbmodel").read_bytes())
            for name in ("spring","forge","young_crab")]
    OUT.mkdir(exist_ok=True,parents=True)
    cmd=["ffmpeg","-loglevel","error","-y","-f","rawvideo","-framerate","20","-s","1200x400",
         "-pix_fmt","rgba","-i","-","-c:v","libx264","-crf","16","-pix_fmt","yuv420p","-movflags","+faststart",
         str(OUT/"cloudforge-motion.mp4")]
    with subprocess.Popen(cmd,stdin=subprocess.PIPE) as encoder:
        for name,length in [("idle",48),("move",24),("move",24),("attack",19),("attack",19)]:
            for tick in range(length):
                panel=Image.new("RGBA",(1200,400),"#16232c")
                for i,model in enumerate(models):
                    pose(model,name,tick)
                    panel.paste(render(model,size=(400,400),center=(0,14),scale=6.9),(400*i,0))
                draw=ImageDraw.Draw(panel)
                for x in (400,800):
                    draw.line((x,24,x,376),fill="#314854")
                draw.rectangle((0,396,1200*(tick+1)/length,399),fill="#ffbd65" if name=="attack" else "#50b9ac")
                if name=="attack" and tick==11:
                    panel.save(OUT/"strike.png")
                encoder.stdin.write(panel.tobytes())
        encoder.stdin.close()
        if encoder.wait():
            raise RuntimeError("Preview encoding failed")


if __name__=="__main__":
    main()
