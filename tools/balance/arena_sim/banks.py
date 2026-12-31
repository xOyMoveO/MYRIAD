"""Draw the starfall comparison and retain the original standard plan."""

import argparse
import json
from itertools import pairwise
from math import atan2, degrees, dist
from pathlib import Path
from subprocess import run
from xml.sax.saxutils import escape

from access import geometry
from banks_passes import CLOCK, DRAW, FIRST, REMINDER, SECOND, STATES, passages

NAME = "樱隙 · 双岸"
SOURCE = Path(__file__).with_suffix(".svg")
STANDARD = SOURCE.with_name("standard.svg")
STARFALL = SOURCE.with_name("banks_starfall.json")
WIDTH, HEIGHT, SCALE = 1800, 1530, 6
INK, TEXT, MUTED = "#101d2a", "#f2f3ee", "#b2c9d6"
BLUE, RED = "#78c9ff", "#ff9185"
JADE, GOLD, ORANGE = "#70e3cd", "#ffdb89", "#ffab6d"
PASS = "#f8a8d7"
SUPPLY, PATROL, METEOR = "#f7e979", "#c3b5ff", "#ffae87"
MOBS = {
    "walker": "重装步行机",
    "scout": "侦察机",
    "hare": "霜兔",
    "jade": "翡翠兽",
}


def road_width(a, b):
    if a[1] == b[1] == 0:
        return 14
    return 8 if a[0] == b[0] == 0 else 6


def footprints():
    # Centres and full spans in blocks. Grass is walkable.
    for side in (-1, 1):
        for wing in (-1, 1):
            yield "brush", side * 14, wing * 19, 3, 5
            yield "brush", side * 67, wing * 28, 5, 3
            yield "cover", side * 7, wing * 15, 3, 7
            yield "cover", side * 32, wing * 13, 5, 3
        yield "cover", side * 7, -42, 3, 5


def clearance(rect, a, b):
    """Lower bound on rectangular clearance outside the round-ended corridor.

    Use separating axes of the segment and box. A positive gap along any
    axis proves separation, including at a diagonal or a segment endpoint.
    """
    x, z, w, d = (rect[k] for k in ("x", "z", "width", "depth"))
    dx, dz = b[0] - a[0], b[1] - a[1]
    cross = abs(dx * (z - a[1]) - dz * (x - a[0]))
    offset = (w * abs(dz) + d * abs(dx)) / 2
    return (
        max(
            0,
            (cross - offset) / dist(a, b),
            min(a[0], b[0]) - x - w / 2,
            x - max(a[0], b[0]) - w / 2,
            min(a[1], b[1]) - z - d / 2,
            z - max(a[1], b[1]) - d / 2,
        )
        - road_width(a, b) / 2
    )


def event(g):
    """Index new walkable segments separately; wall centres are not waypoints."""
    nodes = g["nodes"]
    walls = {
        (r["x"], r["z"]): i for i, r in enumerate(g["terrain"]) if r["kind"] == "cover"
    }
    states = {}
    for state in STATES:
        extra = [
            {"from": nodes.index(a), "to": nodes.index(b), "loweredWall": walls[door]}
            for a, door, b in passages(state)
        ]
        states[state] = {"edgeCount": len(g["edges"]) + len(extra), "add": extra}
    return {
        **CLOCK,
        "secondsFrom": "match_start",
        "roadWidth": 6,
        "throatWidth": 5,
        "states": states,
    }


def layout():
    board, g = geometry("both")
    p = g["nodes"]
    g.update(
        name=NAME,
        variant="starfall",
        eventSource=STARFALL.name,
        coordinates="x east, z south, blocks from lane centre",
        crystals=[g["path"][0], g["path"][-1]],
        objectives={"spring": g["sites"][0], "forge": g["sites"][1], "crab": g["crab"]},
        activityRadius={"spring": 5, "forge": 5},
        arenaRadius={"spring": 7, "forge": 7, "crab": 8},
        elevations={
            "lane": 0,
            "base": 2,
            "northCamps": 2,
            "spring": 0,
            "crab": -2,
            "south": -1,
        },
        shallows=[p.index(pt) for pt in ((-28, 31), (28, 31), (0, 38))],
        roadWidths=[road_width(p[a], p[b]) for a, b in g["edges"]],
        events=json.loads(STARFALL.read_bytes()),
        terrain=[],
        distances={},
    )
    for kind, x, z, width, depth in footprints():
        feature = {"kind": kind, "x": x, "z": z, "width": width, "depth": depth}
        if kind == "cover":
            feature["height"] = 3
            gap = min(clearance(feature, p[i], p[j]) for i, j in g["edges"])
            if gap < 1:
                raise ValueError(f"insufficient road clearance at {(x, z)}")
            feature["clearanceMin"] = round(gap, 5)
        g["terrain"].append(feature)
    g["passes"] = event(g)
    for origin in ("middle", "flank", "tower", "inner", "bases"):
        starts = [g[origin]] if origin == "middle" else g[origin]
        g["distances"][origin] = [
            {k: round(board.cost[i][j], 5) for k, j in g["objectives"].items()}
            for i in starts
        ]
    return g


def xy(point):
    return (WIDTH // 2 + point[0] * SCALE, 506 + point[1] * SCALE)


def symbols():
    return f"""<defs>
  <pattern id="grid" width="60" height="60" x="0" y="26" patternUnits="userSpaceOnUse">
    <path d="M0 60 V0 H60" stroke="#263a47" stroke-width="1.3" fill="none"/>
  </pattern>
  <g id="tower" stroke-linejoin="round">
    <path d="M-16 -16 H-9 V-9 H-4 V-16 H4 V-9 H9 V-16 H16 V-3 L11 1 V11 H15 V16 H-15 V11 H-11 V1 L-16 -3 Z" stroke="{INK}" stroke-width="3"/>
    <path d="M-3 13 V5 Q0 -1 3 5 V13 Z" fill="{INK}"/>
  </g>
  <g id="crystal">
    <path d="M0 -22 L15 -8 L10 11 L0 21 L-10 11 L-15 -8 Z" stroke="{INK}" stroke-width="3"/>
    <path d="M0 -21 V21 M-15 -8 H15 L0 2 L-15 -8" stroke="{INK}" stroke-width="2" fill="none"/>
  </g>
  <g id="base">
    <circle r="18" stroke="{INK}" stroke-width="3"/>
    <path d="M0 -12 Q-8 -3 -8 2 A8 8 0 0 0 8 2 Q8 -3 0 -12" fill="{INK}"/>
  </g>
  <g id="flank">
    <path d="M0 -12 L12 0 L0 12 L-12 0 Z" fill="{INK}" stroke="{TEXT}" stroke-width="3"/>
    <circle r="3" fill="{TEXT}"/>
  </g>
  <g id="grass" stroke-linecap="round">
    <rect x="-15" y="-9" width="30" height="18" rx="4" fill="#328563" stroke="#91e5a6" stroke-width="2"/>
    <path d="M-9 4 l3 -8 M-2 4 l3 -8 M5 4 l3 -8" stroke="#bcf3ba" stroke-width="3"/>
  </g>
  <g id="shut">
    <rect x="-15" y="-9" width="30" height="18" rx="3" fill="#9a4876" stroke="{PASS}" stroke-width="3"/>
    <path d="M-10 6 l6 -12 M-3 6 l6 -12 M4 6 l6 -12" stroke="{PASS}" stroke-width="3"/>
  </g>
  <g id="walker">
    <rect x="-17" y="-17" width="34" height="34" rx="7" fill="#b5c9eb" stroke="{INK}" stroke-width="3"/>
    <path d="M-10 9 V-2 H-6 V-10 H6 V-2 H10 V9 M-7 -3 H7" fill="none" stroke="{INK}" stroke-width="4"/>
  </g>
  <g id="jade">
    <path d="M0 -20 L17 -10 V10 L0 20 L-17 10 V-10 Z" fill="#99d9aa" stroke="{INK}" stroke-width="3"/>
    <path d="M-10 -10 L-6 3 L0 9 L6 3 L10 -10 L0 -2 Z" fill="{INK}"/>
  </g>
  <g id="scout">
    <circle r="16" fill="#b5c9eb" stroke="{INK}" stroke-width="3"/>
    <circle r="6" fill="{INK}"/>
    <path d="M-12 0 H12" stroke="{INK}" stroke-width="3"/>
  </g>
  <g id="hare">
    <circle r="17" fill="#ece2ff" stroke="{INK}" stroke-width="3"/>
    <path d="M-7 5 L-10 -10 Q-4 -12 0 1 Q4 -12 10 -10 L7 5 Q0 15 -7 5 Z" fill="{INK}"/>
  </g>
  <g id="cache" stroke="{INK}" stroke-width="3">
    <rect x="-14" y="-12" width="28" height="24" rx="4" fill="{SUPPLY}"/>
    <path d="M-13 -3 H13 M-4 -4 V3 H4 V-4 Z" fill="{INK}"/>
  </g>
  <path id="pulse" d="M-6 -7 L4 0 L-6 7" stroke="{PATROL}" stroke-width="4" stroke-linejoin="round" fill="none"/>
</defs>"""


def event_marks(events):
    """Both bank variants share a card for each of patrol and meteor."""
    parts = ['<g id="bank-events">']
    meteor = events["meteor"]
    for bank in ("north", "south"):
        parts.append(f'<g id="{bank}_patrol">')
        for side, sign in (("west", -1), ("east", 1)):
            route = [xy((sign * x, z)) for x, z in events["patrol"]["east"][bank]]
            points = " ".join(f"{x},{z}" for x, z in route)
            parts.append(f'<g id="{bank}_patrol_{side}">')
            parts.append(
                f'<polyline points="{points}" stroke="{PATROL}" stroke-width="4" fill="none"/>'
            )
            for (x, y), (u, v) in pairwise(route):
                # Leave the supply markers, the central arena and its label clear.
                step = (
                    0.15
                    if u == x
                    else 0.58
                    if bank == "north" and u == WIDTH // 2
                    else 0.64
                )
                cx, cy = x + step * (u - x), y + step * (v - y)
                angle = degrees(atan2(v - y, u - x))
                parts.append(
                    f'<use xlink:href="#pulse" transform="translate({cx:.2f} {cy:.2f}) rotate({angle:.2f})"/>'
                )
            parts.append("</g>")
        parts.append(f'</g><g id="{bank}_meteor">')
        for coord in meteor["sites"][bank]:
            x, y = xy(coord)
            side = "west" if coord[0] < 0 else "east"
            parts.append(
                f'<circle id="{bank}_meteor_{side}" cx="{x}" cy="{y}" r="{meteor["radius"] * SCALE}" '
                f'fill="{METEOR}" fill-opacity="0.12" stroke="{METEOR}" stroke-width="3.5"/>'
            )
        parts.append(f'</g><g id="{bank}_supply">')
        for coord in events["supply"]["sites"][bank]:
            x, y = xy(coord)
            side = "west" if coord[0] < 0 else "east"
            parts.append(
                f'<use id="{bank}_supply_{side}" xlink:href="#cache" x="{x}" y="{y}"/>'
            )
        parts.append("</g>")
    parts.append("</g>")
    return "\n".join(parts)


def render(g):
    p = [xy(point) for point in g["nodes"]]
    svg = [
        f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="{WIDTH}" height="{HEIGHT}" viewBox="0 0 {WIDTH} {HEIGHT}" role="img" aria-labelledby="title desc" font-family="PingFang SC, Microsoft YaHei, Noto Sans CJK SC, sans-serif">',
        f'<title id="title">{NAME}　星落对照　3v3 战术平面图</title>',
        '<desc id="desc">西侧守护，东侧毁灭。中路直通北泉、蟹坑和南炉。虚线箭头示意接应和撤退。紫线表示巡灯路线，黄箱表示沿岸补给点，橙圈标出接应斜路上的星落范围。每轮只抽一张牌，东西同步。同组的巡灯和星落分处两岸。山口独立抽签，原路全程畅通。</desc>',
        symbols(),
        f'<rect width="{WIDTH}" height="{HEIGHT}" fill="{INK}"/>',
        '<rect x="36" y="104" width="1728" height="714" rx="20" fill="#142932"/>',
        '<rect x="36" y="104" width="1728" height="714" rx="20" fill="url(#grid)" stroke="#36505d" stroke-width="2"/>',
    ]
    add = svg.append

    def text(x, y, label, size=23, colour=TEXT, anchor="middle", bold=False):
        add(
            f'<text x="{x}" y="{y}" font-size="{size}" text-anchor="{anchor}" fill="{colour}" font-weight="{650 if bold else 500}">{escape(label)}</text>'
        )

    def icon(name, point, colour=TEXT):
        add(
            f'<use xlink:href="#{name}" x="{point[0]}" y="{point[1]}" fill="{colour}"/>'
        )

    def line(a, b, colour, width, extra=""):
        add(
            f'<line x1="{a[0]}" y1="{a[1]}" x2="{b[0]}" y2="{b[1]}" stroke="{colour}" stroke-width="{width}" {extra}/>'
        )

    def dot(point, radius, colour, extra=""):
        add(
            f'<circle cx="{point[0]}" cy="{point[1]}" r="{radius}" fill="{colour}" {extra}/>'
        )

    def arrow(a, b, colour, start=0.12, end=0.88):
        x, y = a
        dx, dy = b[0] - x, b[1] - y
        u, v = dx / dist(a, b), dy / dist(a, b)
        tx, ty = x + dx * end, y + dy * end
        line(
            (x + dx * start, y + dy * start),
            (tx - u * 9, ty - v * 9),
            colour,
            4,
            'stroke-dasharray="10 6"',
        )
        add(
            f'<path d="M{tx:.2f} {ty:.2f} l{-14 * u + 8 * v:.2f} {-14 * v - 8 * u:.2f} l{-16 * v:.2f} {16 * u:.2f} Z" fill="{colour}"/>'
        )

    text(56, 68, NAME, 46, TEXT, "start", True)
    add(
        f'<rect x="326" y="28" width="160" height="51" rx="9" fill="#422f2a" stroke="{METEOR}" stroke-width="2"/>'
    )
    text(406, 64, "星落对照", 29, METEOR, bold=True)
    text(524, 66, "万象 MYRIAD    /    3v3 战术图 · 初始路网", 24, MUTED, "start")
    text(1744, 66, "主路 14 格　·　南北直道 8 格　·　支路 6 格", 24, TEXT, "end")
    text(93, 159, "北", 22, MUTED, bold=True)
    add('<path d="M93 170 L107 205 L93 198 L79 205 Z" fill="#c2d5df"/>')
    for z in range(-40, 41, 20):
        text(46, xy((0, z))[1] + 6, str(z), 17, MUTED, "start")
    text(1715, 128, "X →", 17, MUTED)
    text(65, 128, "Z ↓", 17, MUTED)
    line((1530, 174), (1650, 174), MUTED, 3)
    for x in (1530, 1590, 1650):
        line((x, 167), (x, 181), MUTED, 3)
    text(1664, 181, "20 格", 20, MUTED, "start")
    text(1717, 221, "高度相对主路，网格 10 格", 20, MUTED, "end")

    events = g["events"]
    clock, supply, patrol = events["clock"], events["supply"], events["patrol"]
    meteor = events["meteor"]
    reveal = clock["firstReveal"]
    add('<g id="event-key">')
    add(
        '<rect x="86" y="218" width="256" height="172" rx="13" fill="#152332" stroke="#53667c" stroke-width="2"/>'
    )
    text(214, 245, "候选事件　每轮抽 1 张", 22, TEXT, bold=True)
    text(214, 274, "北补给、南补给、巡灯、星落", 18, TEXT)
    text(214, 300, "巡灯与星落分处两岸", 19, MUTED)
    text(214, 325, "四张抽完再洗，东西同步", 19, MUTED)
    text(214, 351, f"{reveal} 秒预告，{reveal + clock['notice']} 秒生效", 19, TEXT)
    text(214, 376, f"此后每 {clock['interval']} 秒一轮", 19, TEXT)
    add(
        '<rect x="1460" y="241" width="276" height="145" rx="13" fill="#152332" stroke="#53667c" stroke-width="2"/>'
    )
    icon("cache", (1489, 266))
    text(
        1513,
        274,
        f"补给　{supply['duration']} 秒内引导 {supply['channel']} 秒",
        20,
        SUPPLY,
        "start",
        True,
    )
    text(1513, 302, f"每处 {supply['gold']} 金、{supply['xp']} 经验", 20, TEXT, "start")
    line((1478, 314), (1718, 314), "#405b6b", 1)
    line((1476, 337), (1497, 337), PATROL, 4)
    icon("pulse", (1499, 337))
    text(
        1513,
        344,
        f"巡灯　{patrol['duration']} 秒 · {patrol['pulses'][1]} 秒一闪",
        19,
        PATROL,
        "start",
        True,
    )
    text(1513, 372, f"小地图快照保留 {patrol['display']} 秒", 20, TEXT, "start")
    for x in (74, 1478):
        add(
            f'<rect x="{x}" y="641" width="256" height="146" rx="13" fill="#152332" stroke="#53667c" stroke-width="2"/>'
        )
    dot((106, 670), 17, "none", f'stroke="{METEOR}" stroke-width="3"')
    text(137, 678, f"星落　半径 {meteor['radius']} 格", 21, METEOR, "start", True)
    text(202, 709, "落在所选岸的两条斜路", 19, TEXT)
    text(202, 739, f"落地前 {meteor['approach']} 秒描圈", 20, TEXT)
    text(202, 768, f"扬尘 {meteor['duration']} 秒，无伤害", 20, TEXT)
    text(1606, 678, "尘幕双向遮挡视线", 21, METEOR, bold=True)
    text(1606, 709, "隔尘无法发起锁定", 19, TEXT)
    text(1606, 739, f"同圈或相距 {meteor['closeRange']} 格内除外", 19, TEXT)
    text(1606, 768, "可通行、盲打，弹道不变", 19, TEXT)
    add("</g>")

    # Paint all road borders before the faces so junctions stay visibly open.
    roads = list(zip(g["edges"], g["roadWidths"], strict=True))
    for group, pad in [("banks", 5), ("roads", 0)]:
        add(f'<g id="{group}" stroke-linecap="round">')
        for (a, b), w in sorted(roads, key=lambda r: r[1]):
            colour = (
                "#60737b" if pad else {14: "#415570", 8: "#45626b", 6: "#34525a"}[w]
            )
            line(
                p[a], p[b], colour, w * SCALE + pad, "" if pad else f'id="road-{a}-{b}"'
            )
        add("</g>")
    # The two southern lines on each side traverse a shared open fan.
    points = " ".join(f"{p[i][0]},{p[i][1]}" for i in g["shallows"])
    add(
        f'<polygon id="shallows" points="{points}" fill="#3b6670" stroke="#3b6670" stroke-width="32" stroke-linejoin="round"/>'
    )
    for key, radius in g["arenaRadius"].items():
        dot(
            p[g["objectives"][key]],
            radius * SCALE,
            "#577681",
            f'id="arena-{key}" stroke="#9cb5b7" stroke-width="2"',
        )
    add('<g id="guides">')
    for (a, b), w in roads:
        if w < 14:
            line(p[a], p[b], "#749099", 1.6, 'stroke-dasharray="5 6"')
    for i, pos in enumerate(p):
        dot(pos, 4, "#c4d7d9", f'id="node-{i}"')
    add("</g>")
    for x in range(-120, 121, 40):
        text(xy((x, 0))[0], 128, str(x), 17, MUTED)
    for side, colour in enumerate((BLUE, RED)):
        outer, base, flank = g["tower"][side], g["bases"][side], g["flank"][side]
        sign = 1 if side else -1
        for y in (466, 546):
            line((p[base][0], y), (p[flank][0], y), colour, 3)
        for k, icon_id, label in (
            ("bases", "base", "泉水"),
            ("crystals", "crystal", "水晶"),
            ("inner", "tower", "高地塔"),
            ("tower", "tower", "外塔"),
        ):
            pos = p[g[k][side]]
            icon(icon_id, pos, colour)
            text(pos[0], pos[1] + 38, label, 19, TEXT)
        icon("flank", p[flank])
        text(p[base][0], 427, "毁灭" if side else "守护", 27, colour, bold=True)
        arrow(p[flank], xy((15 * sign, -21)), JADE, 0.16, 0.68)
        arrow(xy((15 * sign, -21)), p[g["sites"][0]], JADE, 0.18, 0.48)
        arrow(xy((28 * sign, 31)), p[outer], GOLD, end=0.78)
        text(xy((sign * 70, 0))[0], 222, "北侧中野台地  +2", 21, MUTED)
        text(xy((sign * 120, 0))[0], 606, "基地高地  +2", 20, MUTED)
    text(900, 514, "主路 0", 23, TEXT, bold=True)
    add('<g id="terrain">')
    states = g["passes"]["states"]
    gates = {entry["loweredWall"] for entry in states["both"]["add"]}
    for i, entry in enumerate(g["terrain"]):
        x, y = xy((entry["x"], entry["z"]))
        if entry["kind"] == "brush":
            if entry["width"] == 3:
                add(f'<g transform="rotate(90 {x} {y})">')
                icon("grass", (x, y))
                add("</g>")
            else:
                icon("grass", (x, y))
        elif i in gates:
            icon("shut", (x, y))
        else:
            w, d = SCALE * entry["width"], SCALE * entry["depth"]
            add(
                f'<rect id="cover-{i}" x="{x - w // 2}" y="{y - d // 2}" width="{w}" height="{d}" rx="3" fill="#b58a62" stroke="#efc99f" stroke-width="2"/>'
            )
    add("</g>")
    add(event_marks(events))
    for c in g["camps"]:
        pos, kind = p[c["node"]], c["kind"]
        icon(kind, pos)
        if kind != "scout":
            text(
                pos[0],
                pos[1] + (62 if kind == "hare" else -44),
                MOBS[kind],
                23,
                TEXT,
                bold=True,
            )
    for sign in (-1, 1):
        text(xy((sign * 85, 0))[0], 739, "双侦察机", 23, TEXT, bold=True)
    for kind, label, hue in [
        ("spring", "泉", JADE),
        ("forge", "炉", ORANGE),
        ("crab", "蟹", GOLD),
    ]:
        center = p[g["objectives"][kind]]
        if kind in g["activityRadius"]:
            dot(
                center,
                SCALE * g["activityRadius"][kind],
                INK,
                f'stroke="{hue}" stroke-width="3" stroke-dasharray="8 4"',
            )
        dot(center, 23, hue, f'stroke="{INK}" stroke-width="3"')
        text(center[0], center[1] + 8, label, 24, INK, bold=True)
    text(968, 166, "蟹坑  −2", 25, GOLD, "start", True)
    text(900, 801, "南炉  ·  浅滩  −1", 23, ORANGE, bold=True)
    text(900, 278, "北泉 0", 19, JADE, bold=True)

    icon("grass", (75, 866))
    text(104, 874, "战术草丛 × 8", 22, TEXT, "start")
    add(
        '<rect x="278" y="857" width="30" height="18" rx="3" fill="#b58a62" stroke="#efc99f" stroke-width="2"/>'
    )
    text(323, 874, "固定掩体 × 6", 22, TEXT, "start")
    icon("shut", (506, 866))
    text(535, 874, "山口闸墙 × 4", 22, PASS, "start")
    icon("flank", (716, 866))
    text(744, 874, "接应口", 22, TEXT, "start")
    dot((879, 866), 23, "#577681", 'stroke="#9cb5b7" stroke-width="2"')
    dot(
        (879, 866),
        16,
        INK,
        f'stroke="{JADE}" stroke-width="2.5" stroke-dasharray="6 4"',
    )
    text(915, 874, "场地与 5 格活动圈", 22, TEXT, "start")
    arrow((1135, 866), (1205, 866), JADE)
    text(1215, 874, "近端接应", 22, TEXT, "start")
    arrow((1345, 866), (1415, 866), GOLD)
    text(1425, 874, "塔侧撤退", 22, TEXT, "start")
    text(1734, 874, "道路均可双向通行", 21, MUTED, "end")
    line((58, 907), (1742, 907), "#36505d", 2)
    for x, title, colour, note in [
        (60, "北泉  /  续战", JADE, "击杀点 18 格内友军回复 15% 最大生命"),
        (668, "幼蟹 → 裂隙蟹  /  争夺", GOLD, "从北泉直上，或沿两侧支路包抄"),
        (1250, "南炉  /  推进", ORANGE, "下一波兵生命和对兵伤害提升 20%"),
    ]:
        text(x, 954, title, 25, colour, "start", True)
        text(x, 996, note, 23, TEXT, "start")

    # Four matching, north-up crops. The overview keeps its original scale.
    add('<g id="passes">')
    line((58, 1034), (1742, 1034), "#36505d", 2)
    text(58, 1082, "山口开启顺序", 32, PASS, "start", True)
    text(
        1742,
        1080,
        f"{DRAW} 秒公示抽签结果　·　{FIRST} 秒先开一岸　·　{REMINDER} 秒提醒　·　{SECOND} 秒再开另一岸",
        24,
        TEXT,
        "end",
    )
    mid, scale = 1302, 3

    # Keep only the central forks and both outer towers for the detail.
    def local(node):
        x, z = g["nodes"][node]
        return (x * scale, z * scale)

    add('<defs><g id="junction" stroke-linecap="round">')
    for (a, b), w in roads:
        if all(abs(g["nodes"][i][0]) <= 55 and g["nodes"][i][1] >= -31 for i in (a, b)):
            line(local(a), local(b), "#466071" if w == 14 else "#354f5c", w * scale)
    points = " ".join(f"{local(i)[0]},{local(i)[1]}" for i in g["shallows"])
    add(f'<polygon points="{points}" fill="#354f5c"/>')
    for side, colour in enumerate((BLUE, RED)):
        dot(local(g["tower"][side]), 8, colour)
    for name, label, colour in (("spring", "泉", JADE), ("forge", "炉", ORANGE)):
        x, z = local(g["objectives"][name])
        dot((x, z), 16, colour)
        text(x, z + 7, label, 19, INK, bold=True)
    add("</g></defs>")
    for cx, state, heading in [
        (230, "closed", "开局  ·  四闸关闭"),
        (662, "north", f"先开北岸  ·  {CLOCK['draw']['north']:.0%}"),
        (1138, "south", f"先开南岸  ·  {CLOCK['draw']['south']:.0%}"),
        (1570, "both", "两岸全通"),
    ]:
        add(f'<g id="state-{state}">')
        add(
            f'<rect x="{cx - 192}" y="1114" width="384" height="334" rx="16" stroke="#3e5a68" stroke-width="2" fill="#142932"/>'
        )
        text(cx, 1155, heading, 25, TEXT, bold=True)
        icon("junction", (cx, mid))
        opened = states[state]["add"]
        add(f'<g transform="translate({cx} {mid})">')
        for edge in opened:
            a, b = local(edge["from"]), local(edge["to"])
            line(a, b, PASS, scale * g["passes"]["roadWidth"], 'stroke-linecap="round"')
            line(a, b, "#562948", 2.5, 'stroke-dasharray="6 4"')
        for i in sorted(gates - {r["loweredWall"] for r in opened}):
            gate = g["terrain"][i]
            add(
                f'<g transform="translate({scale * gate["x"]} {scale * gate["z"]}) scale(0.7)">'
            )
            icon("shut", (0, 0))
            add("</g>")
        add("</g></g>")
    for x in (446, 1354):
        text(x, mid + 9, "→", 32, MUTED, bold=True)
    text(900, mid + 9, "或", 25, MUTED, bold=True)
    line((62, 1485), (122, 1485), MUTED, 3)
    for x in (62, 122):
        line((x, 1478), (x, 1492), MUTED, 3)
    text(138, 1492, "20 格", 20, MUTED, "start")
    line((287, 1485), (347, 1485), PASS, 13)
    text(370, 1492, "新增支路宽 6 格，闸口净宽 5 格", 22, TEXT, "start")
    text(
        1742,
        1492,
        "同一岸东西两闸同时沉下，本局不再升起。原有通路始终开放。",
        22,
        TEXT,
        "end",
    )
    add("</g>")
    add("</svg>")
    return "\n".join(svg) + "\n"


def export(out, update=False):
    data = layout()
    svg = render(data)
    if update:
        SOURCE.write_text(svg, encoding="utf-8")
    elif SOURCE.read_text(encoding="utf-8") != svg:
        raise ValueError("regenerate the tracked SVG using --update")
    out.mkdir(parents=True, exist_ok=True)
    (out / "banks.json").write_text(
        json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (out / "banks.svg").write_text(svg, encoding="utf-8")
    (out / "standard.svg").write_bytes(STANDARD.read_bytes())
    run(
        ["rsvg-convert", "-o", str(out / "banks.png"), str(out / "banks.svg")],
        check=True,
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--update", action="store_true")
    args = parser.parse_args()
    export(args.output, args.update)
