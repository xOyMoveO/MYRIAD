"""Pack Cendu's six transparent source motifs into four-frame particle atlases."""

from pathlib import Path

from PIL import Image


ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "art_source/cendu/vfx/cendu_layers.png"
DESTINATION = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"
MOTIFS = ("edge", "wake", "sweep", "impact", "rim", "flakes")


def clean_alpha(image):
    # Keep the edge pixels and remove the near-transparent generation matte.
    alpha = image.getchannel("A")
    palette = [min(255, round(max(0, a - 6) * 32 / 245) * 8) for a in range(256)]
    image.putalpha(alpha.point(palette))
    clean = Image.new("RGBA", image.size)
    clean.alpha_composite(image)
    return clean


def strip_frame(motif, name, phase):
    width = (250, 248, 234, 209)[phase] if name == "edge" else (245, 250, 244, 229)[phase]
    height = round(motif.height * width / motif.width * (0.88, 1, 1.1, 1.2)[phase])
    pixels = motif.resize((width, height), Image.Resampling.LANCZOS)
    frame = Image.new("RGBA", (256, 128))
    left = 253 - width if name == "edge" else (256 - width) // 2
    frame.alpha_composite(pixels, (left, (128 - height) // 2))
    return frame


def radial_frame(motif, name, phase):
    side = 128 if name == "flakes" else 256
    if name == "impact":
        scales, angles = (0.68, 0.85, 0.94, 0.94), (0, 4, 9, 13)
        pivot = (194, 198)
    elif name == "rim":
        scales, angles = (0.80, 0.87, 0.92, 0.96), (0, 8, 16, 25)
        pivot = (196, 197)
    else:
        scales, angles = (0.63, 0.78, 0.88, 0.97), (0, -11, -23, -38)
        pivot = (197, 195)
    radius = max(pivot[0], motif.width - pivot[0], pivot[1], motif.height - pivot[1])
    pixels = motif.crop((pivot[0] - radius, pivot[1] - radius, pivot[0] + radius, pivot[1] + radius))
    size = round(side * scales[phase])
    pixels = pixels.resize((size, size), Image.Resampling.LANCZOS)
    pixels = pixels.rotate(angles[phase], resample=Image.Resampling.BICUBIC)
    frame = Image.new("RGBA", (side, side))
    frame.alpha_composite(pixels, ((side - size) // 2, (side - size) // 2))
    if name == "flakes":
        # Sharpen the small accent layer into visible square pixels.
        frame = frame.resize((64, 64), Image.Resampling.BOX).resize((128, 128), Image.Resampling.NEAREST)
    return frame


def main():
    with Image.open(SOURCE) as source:
        if source.mode != "RGBA" or source.size != (1536, 1024):
            raise ValueError("Expected a 3-by-2 sheet of transparent 512px cells")
        for index, name in enumerate(MOTIFS):
            column, row = index % 3, index // 3
            x, y = column * 512, row * 512
            cell = clean_alpha(source.crop((x, y, x + 512, y + 512)))
            motif = cell.crop(cell.getbbox())
            if row == 0:
                frames = [strip_frame(motif, name, phase) for phase in range(4)]
            else:
                frames = [radial_frame(motif, name, phase) for phase in range(4)]
            width, height = frames[0].size
            atlas = Image.new("RGBA", (width * 4, height))
            for phase, frame in enumerate(frames):
                atlas.paste(clean_alpha(frame), (phase * width, 0))
            atlas.save(DESTINATION / f"cendu_{name}.png", optimize=True)


if __name__ == "__main__":
    main()
