"""Normalize the three inspected Luoxia raster sources and preview the current VFX atlases."""
from pathlib import Path
import argparse
from PIL import Image

parser = argparse.ArgumentParser()
parser.add_argument("portrait", type=Path)
parser.add_argument("rapid", type=Path)
parser.add_argument("precision", type=Path)
parser.add_argument("--detailed-icons", action="store_true", help="Use the measured frames of the second-edition skill sheets.")
parser.add_argument("--preview", type=Path)
args = parser.parse_args()
asset = Path(__file__).resolve().parents[3] / "src/main/resources/assets/myriad/textures"
portraits = asset / "gui/sprites/portraits"
icons = asset / "gui/sprites/skill_icons/generated/luoxia"
icons.mkdir(exist_ok=True, parents=True)
portrait = Image.open(args.portrait).convert("RGB")
assert portrait.width == portrait.height
portrait.resize((256,256), Image.Resampling.NEAREST).save(portraits / "luoxia.png")
icons64 = []
strips = [
    (args.rapid, [(13,142,438,568),(446,142,870,568),(876,142,1301,568),(1305,142,1731,568),(1737,142,2161,568)],
     ["chase_dusk","dusk_mark","slant_step","feather_burst","thousand_feathers"]),
    (args.precision, [(12,12,713,712),(735,12,1437,712),(1460,12,2161,712)], ["steady_dusk","last_sun","sunset_line"]),
]
for source, bounds, ids in strips:
    sheet = Image.open(source).convert("RGB")
    if args.detailed_icons:
        if len(ids) == 5:
            bounds = [(9,104,434,550), (442,104,867,550), (874,104,1298,550),
                      (1307,104,1731,550), (1739,104,2164,550)]
        else:
            bounds = [(8,6,715,716), (733,6,1439,716), (1457,6,2164,716)]
    for box, key in zip(bounds, ids, strict=True):
        assert 0 <= box[0] < box[2] <= sheet.width and 0 <= box[1] < box[3] <= sheet.height
        icon = sheet.crop(box)
        icon.resize((256,256), Image.Resampling.NEAREST).save(icons / f"luoxia_{key}.png")
        icons64.append(icon.resize((64,64), Image.Resampling.NEAREST))

if args.preview:
    strips_out = [Image.open(asset / f"particle/vfx/luoxia_{kind}.png") for kind in ("wake", "impact")]
    preview = Image.new("RGB",(528,375),(27,25,39))
    for i, icon in enumerate(icons64):
        preview.paste(icon,(8+65*i,8))
    for i, atlas in enumerate(strips_out):
        for x in range(8,520):
            for y in range(80+140*i,208+140*i):
                preview.putpixel((x,y), (119,144,99) if x<264 else (29,28,49))
        preview.paste(atlas,(8,80+140*i),atlas)
    preview.save(args.preview)
