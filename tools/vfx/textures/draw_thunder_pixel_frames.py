"""Draw six independent pixel animation tracks for the Tianxing mesh renderer.

Run this script, then prepare_thunder_pixel_flipbooks.py. All coordinates are
native texels. Bolt and sweep use horizontal UVs, the downstroke uses vertical
UVs. Strip endpoints are pinned to the center of the two active cell edges.
"""
import math
import random
from pathlib import Path

from PIL import Image, ImageDraw

ART = Path(__file__).resolve().parents[3] / "outputs/tianxing-layers/art"
SIZE, PADDING = 256, 24
PALETTE = ((20, 58, 163), (28, 79, 211), (29, 105, 241), (30, 139, 255),
           (40, 169, 255), (46, 201, 255), (57, 228, 255), (84, 243, 255),
           (126, 250, 255), (172, 252, 255), (200, 254, 255), (228, 254, 255),
           (248, 255, 255), (255, 255, 255))


def ink(index, opacity=255):
    return (*PALETTE[index], round(opacity))


def stroke(draw, path, width, power=1, hot=True):
    """Angular, variable-width cuts. Sharp cores sit inside translucent steps."""
    bands = [(2.7, 1, 43), (1.65, 3, 135), (1, 6, 240), (.63, 12, 255)]
    for size, color, opacity in bands:
        for (x, y, w), (u, v, z) in zip(path, path[1:]):
            length = math.hypot(u-x, v-y)
            if length < .01:
                continue
            dx, dy = (v-y) / length, (x-u) / length
            a, b = w * width * size, z * width * size
            fill = ink(color if hot else max(0, color-5), opacity * power)
            draw.polygon([(round(x+dx*a), round(y+dy*a)), (round(u+dx*b), round(v+dy*b)),
                          (round(u-dx*b), round(v-dy*b)), (round(x-dx*a), round(y-dy*a))], fill)
            if w > .2:
                r = round(a*.72)
                draw.rectangle((x-r, y-r, x+r, y+r), fill)


def star(d, x, y, size, alpha):
    for radius, col, a in [(size, 3, alpha*.27), (size*.72, 7, alpha*.85), (size*.40, 13, alpha)]:
        w = max(1, round(radius*.18))
        points = [(x,y-radius), (x+w,y-w), (x+radius,y), (x+w,y+w),
                  (x,y+radius), (x-w,y+w), (x-radius,y), (x-w,y-w)]
        d.polygon(points, ink(col, a))


def fork(d, phase, vertical):
    longitudinal = [24, 54, 75, 71, 105, 130, 122, 162, 181, 202, 231]
    lateral = [0, -12, 9, -7, 18, 5, 22, -14, 2, -10, 0]
    points = []
    for i, (x, delta) in enumerate(zip(longitudinal, lateral)):
        wobble = 0 if i in (0, 10) else 10*math.sin(i*2.2+phase) + 4*math.sin(3*phase+i)
        y = round(128 + (delta+wobble) * (1.38 if vertical else 1))
        w = .71 + .28*math.sin(i*2.4+phase)
        points.append((y, x, w) if vertical else (x, y, w))
    for i, sign in [(1, -1), (4, 1), (7, -1)]:
        x, y, _ = points[i]
        a = (x, y, .86)
        branch = [a]
        for j, (u, v) in enumerate([(16, 22), (11, 28), (28, 42), (30, 57)]):
            offset = sign * (v + round(7 * math.cos(i+phase+j*2)))
            branch.append((x+offset, y+u, 1-j/3) if vertical else (x+u, y+offset, 1-j/3))
        stroke(d, branch, 2.6 if vertical else 1.9, .88)
    stroke(d, points, (10.8 if vertical else 6.8) * (1+.16*math.cos(phase*2)))


def sweep(d, phase):
    # A fragment of a spiral, mapped across several spatially distinct quads.
    for band in (2, 1, 0):
        path = []
        for i in range(34):
            t = i/33
            x = round(24+207*t)
            pulse = .53 + .45*math.sin(phase - t*10 + band*2)
            jag = 8*math.sin(i*2.21 + phase) + 3*math.cos(i*.72 - phase)
            y = 128 + (band*22*(-1)**band + jag + 12*math.sin(phase+t*7))*math.sin(t*math.pi)
            w = (pulse + .25)*math.sin(math.pi*t)**.6
            path.append((x, round(y), w))
        if band:
            stroke(d, path[3:14], 5, .73, False)
            stroke(d, path[18:31], 3, .85)
        else:
            stroke(d, path, 13)


def crescent(d, phase):
    for band in (2, 1, 0):
        path = []
        for i in range(49):
            angle = i*math.pi/48
            w = math.sin(angle)**.65
            r = 128 - 25*band + 5*math.sin(phase+i*1.31)
            x = 75 + r*math.sin(angle)
            y = 128 - (99 - 6*band)*math.cos(angle)
            path.append((round(x), round(y), w*(.87+.17*math.cos(i*2.31+phase))))
        if band:
            stroke(d, path[3:18], 7, .75, False)
            stroke(d, path[24:41], 5, .8, False)
        else:
            stroke(d, path, 11)


def burst(d, frame):
    t = frame/7
    for i in range(17):
        angle = i * 2.4 + .38
        reach = (56 + 40*math.sin(i*1.9)**2)*(.45 + .55*math.sin(min(1, t*2)*math.pi/2))
        ray = []
        for q, bend, w in [(t*.74, 0, .1), (.36+.45*t, .13, 1), (.58+.28*t, -.05, .42), (1, 0, 0)]:
            ray.append((round(128+reach*q*math.cos(angle+bend)), round(128+reach*q*math.sin(angle+bend)), w))
        stroke(d, ray, (7-i%4)*(1-.65*t), 1-.62*t*t, i % 3 != 0)
    if frame < 5:
        star(d, 128, 128, 52-frame*9, 255)


def frame_for(name, frame):
    image = Image.new("RGBA", (SIZE, SIZE))
    draw = ImageDraw.Draw(image)
    phase = math.tau*frame/8
    if name in ("bolt", "pillar"):
        fork(draw, phase, name == "pillar")
    elif name == "seal":
        sweep(draw, phase)
    elif name == "slash":
        crescent(draw, phase)
    elif name == "impact":
        burst(draw, frame)
    else:
        star(draw, 128, 128, 66 + round(17*math.cos(phase)), 255)
        for i in range(4):
            a = i*math.pi/2 + .7
            stroke(draw, [(128, 128, 1), (128+36*math.cos(a), 128+36*math.sin(a), 0)], 4, .8)
    rng = random.Random(713)
    for i in range(21 if name != "corona" else 6):
        x = rng.randrange(39, 216)
        y = rng.randrange(46, 211) + round(8*math.sin(phase+i))
        k = math.sin(phase + i*1.7)**2
        if k < .15:
            continue
        if i % 5 == 0:
            star(draw, x, y, 3 + round(4*k), 225*k)
        else:
            draw.rectangle((x,y,x+1+i%3,y+1+i%3), ink(5+i%8, 245*k))
    # Clip the source contours at the two UV anchors. Keep 24 transparent texels on each side.
    for a, b in [(0, PADDING-1), (SIZE-PADDING, SIZE-1)]:
        draw.rectangle((a, 0, b, SIZE-1), (0,0,0,0))
        draw.rectangle((0, a, SIZE-1, b), (0,0,0,0))
    return image


if __name__ == "__main__":
    ART.mkdir(parents=True, exist_ok=True)
    sheet = Image.new("RGBA", (SIZE*8, SIZE*6))
    for row, name in enumerate(("slash", "bolt", "impact", "seal", "corona", "pillar")):
        for frame in range(8):
            sheet.paste(frame_for(name, frame), (frame*SIZE, row*SIZE))
    sheet.save(ART/"source_sheet.png")
