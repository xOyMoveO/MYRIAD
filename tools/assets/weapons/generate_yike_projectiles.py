"""Compile reviewed +Y photon projectile specs, embed their shared material atlas,
and export the actual cuboid UV faces through the common roster mesh compiler.
No held weapon, icon, audio or gameplay file is regenerated.
"""
from pathlib import Path
import io
import json
import sys
import uuid
from PIL import Image,ImageDraw,ImageFont
sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "tools/assets/models"))
from generate_yike_weapon import load_compiler,atlas_image
from render_bbmodel import render

ROOT=Path(__file__).resolve().parents[3]
SOURCE=ROOT/"art_source/yike/projectiles"
ASSET=ROOT/"src/main/resources/assets/myriad"
sys.path.insert(0,str(ROOT/"tools/vfx/models"))
from compile_roster_projectiles import compile_models


NAMES = ("basic", "shell", "fixed", "mobile", "refract_one", "refract_two", "heavy", "shrapnel", "prism")


def optical_atlas(spec):
    """Shared material tiles for the prism, collimator, thermal vents and inlaid fins."""
    atlas = atlas_image(spec)
    draw = ImageDraw.Draw(atlas)
    for region in spec["atlas"]["regions"]:
        x, y, _, _ = region["rect"]
        dark, light = region["palette"]
        name = region["id"]
        if name == "radiator":
            for row in range(8, 56, 6):
                draw.rectangle((x+8, y+row, x+55, y+row+2), fill=dark)
                draw.line((x+10, y+row+3, x+53, y+row+3), fill=light)
        elif name in ("champagne", "titanium", "prism_ice", "sapphire"):
            for start, end, color in [(6,14,dark),(15,19,light),(38,43,light),(50,58,dark)]:
                draw.rectangle((x+start,y+5,x+end,y+58),fill=color)
            draw.polygon([(x+20,y+5),(x+37,y+5),(x+20,y+38)],fill=light)
            draw.polygon([(x+44,y+18),(x+44,y+58),(x+26,y+58)],fill=dark)
            if name=="prism_ice":
                draw.line((x+28,y+49,x+34,y+33,x+34,y+8),fill="#FFFFFF",width=3)
        elif name in ("enamel", "ceramic_armor", "cobalt_panel"):
            for offset in (11, 43):
                draw.line((x+6,y+offset,x+26,y+offset,x+33,y+offset+6,x+57,y+offset+6),fill=dark,width=2)
            for offset in (21,26,31):
                draw.line((x+offset,y+29,x+offset+5,y+34),fill=dark,width=2)
            draw.rectangle((x+35,y+23,x+41,y+25),fill="#38DBFF")
    return atlas


def main():
    compiler=load_compiler();paths={};shared=None
    for key in (name + suffix for name in NAMES for suffix in ("", "_lod")):
        spec=json.loads((SOURCE/(key+".spec.json")).read_text());compiler.validate_schema(spec);compiler.validate_geometry(spec)
        atlas=optical_atlas(spec);buf=io.BytesIO();atlas.save(buf,format="PNG");png=buf.getvalue()
        if shared is None:shared=png
        assert shared==png
        counter=iter(range(1000));compiler._uuid=lambda:str(uuid.uuid5(uuid.NAMESPACE_URL,key+":"+str(next(counter))))
        model=compiler.build_bbmodel(spec,256,256,png,"yike_projectiles_atlas")
        assert not compiler.validate_bbmodel(model,spec)
        path=SOURCE/(key+".bbmodel");path.write_text(json.dumps(model,indent=2)+"\n", newline="\n");paths[key]=path
        print(f"OK {key}: {len(model['elements'])} real cuboids / {len(model['elements'])*6} UV faces")
    (SOURCE/"yike_projectiles_atlas.png").write_bytes(shared)
    (ASSET/"textures/particle/vfx/yike_projectiles_atlas.png").write_bytes(shared)
    result=compile_models(paths,ASSET/"vfx/yike_projectiles_mesh.json")
    assert all(mesh["tip_y"]==64 for mesh in result["meshes"].values())
    sheet = Image.new("RGBA", (1440, 2220), "#0A1323")
    font = ImageFont.load_default(size=19)
    for i, key in enumerate(NAMES):
        label = Image.new("RGBA", (480, 740), "#0A1323")
        for suffix, x, scale in [("", 0, 9), ("_lod", 330, 4)]:
            name = key + suffix
            view = render(paths[name], view="isometric", size=(330 if not suffix else 150, 660),
                          scale=scale, background="#0A1323")
            label.alpha_composite(view, (x, 64))
        draw = ImageDraw.Draw(label)
        draw.text((18, 16), key.upper().replace("_", " "), font=font, fill="#87E6FF")
        draw.text((377, 16), "LOD", font=font, fill="#998EFF")
        label.save(SOURCE / (key + "_model_preview.png"))
        sheet.alpha_composite(label, (i % 3 * 480, i // 3 * 740))
    sheet.save(SOURCE / "projectile_models_preview.png")


if __name__ == "__main__":
    main()
