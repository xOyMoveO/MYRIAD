"""Pack Cendu's painted motifs and soft light masks into four-frame particle atlases."""

from math import atan2, cos, exp, hypot, sin
from pathlib import Path

from PIL import Image


ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "art_source/cendu/vfx/cendu_layers.png"
DESTINATION = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"
MOTIFS = ("edge", "wake", "sweep", "impact", "rim", "flakes")
HIGHLIGHTS = [round(v + (255 - v) * .23 * (v / 255) ** .6) for v in range(256)]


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


def glow_line(x, y, phase):
    head = .43 - .13 * phase
    envelope = min(1, (x + .96) * 2.25, (.96 - x) * 7)
    hot = exp(-((x - head) / .38) ** 2)
    y -= sin(x * 2.8 + phase * .3) * .065
    penumbra = exp(-(y / (.31 + .042 * phase)) ** 2)
    ridge = exp(-(y / (.10 + .012 * phase)) ** 2)
    return max(0, envelope) * (penumbra * (.28 + .32 * hot) + ridge * (.24 + .16 * hot))


def glow_burst(x, y, phase):
    extent = .56 + .12 * phase
    distance = hypot(x, y)
    haze = exp(-(distance / (.28 + .047 * phase)) ** 2)
    streak = max(exp(-(y / .07) ** 2) * exp(-(x / extent) ** 4),
                 exp(-(x / .07) ** 2) * exp(-(y / (extent * .70)) ** 4))
    return haze * .72 + streak * .33


def glow_rim(x, y, phase):
    edge = hypot(x, y) - (.52 + .064 * phase)
    arc = .72 + .28 * cos(5 * atan2(y, x) + phase * .70)
    return arc * (.64 * exp(-(edge / .046) ** 2) + .26 * exp(-(edge / .125) ** 2))


def write_glows():
    for label, height, effect in (("line", 128, glow_line), ("burst", 256, glow_burst), ("rim", 256, glow_rim)):
        width = 256
        atlas = Image.new("RGBA", (width * 4, height))
        for phase in range(4):
            alpha = Image.new("L", (width, height))
            pixels = [0] * (width * height)
            for y in range(3, height - 3):
                ny = 2 * (y + .5) / height - 1
                for x in range(3, width - 3):
                    nx = 2 * (x + .5) / width - 1
                    pixels[y * width + x] = round(255 * min(1, effect(nx, ny, phase)))
            alpha.putdata(pixels)
            frame = Image.new("RGBA", (width, height), "white")
            frame.putalpha(alpha)
            atlas.paste(frame, (phase * width, 0))
        atlas.save(DESTINATION / f"cendu_glow_{label}.png", optimize=True)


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
                red, green, blue, alpha = frame.split()
                frame = Image.merge("RGBA", (red.point(HIGHLIGHTS), green.point(HIGHLIGHTS), blue.point(HIGHLIGHTS), alpha))
                atlas.paste(clean_alpha(frame), (phase * width, 0))
            atlas.save(DESTINATION / f"cendu_{name}.png", optimize=True)
    write_glows()


if __name__ == "__main__":
    main()
