"""Weighted 2D paths. All distances are blocks, all clocks are seconds."""

from bisect import bisect_right
from dataclasses import dataclass
from functools import lru_cache
from heapq import heappop, heappush
from itertools import pairwise
from math import dist


@dataclass(frozen=True)
class Rules:
    layout: str = "garden"
    # Teammate pool instead of duplicating the full nearby share at each seat.
    pool: bool = False
    bounty: float = 1.0
    escort: float = 0.0
    forge: bool = False
    crossing: bool = False
    relief: bool = False
    inner_exit: bool = True
    supply: int = 0
    aggro: bool = True
    clear_first: bool = True
    siege_wave: float = 1
    wave: int = 40
    mobility: float = 1.0
    combat: float = 1.0
    tower: float = 1.0
    vision: float = 24.0
    # Alternative estimates for players' willingness to abandon a wave.
    caution: float = 1.0


@dataclass(frozen=True)
class Site:
    key: str
    kind: str
    node: int
    side: int  # -1 for contested objectives


class Map:
    def __init__(self, layout, forge, crossing=False, inner_exit=True):
        self.nodes = []
        self.edges = []
        self.links = []
        self.sites = []
        self.layout = layout
        if layout == "garden":
            half = [
                (114, -38),
                (104, -41),
                (91, -41),
                (66, -41),
                (46, -41),
                (42, -41),
                (33, -31),
                (16, -14),
                (0, 0),
            ]
            home = (138, -35)
        elif layout == "rings":
            half = [
                (96, 0),
                (80, 0),
                (56, 0),
                (49, -5),
                (44, -9),
                (30, -12),
                (16, -8),
                (0, 0),
            ]
            home = (113, 0)
        elif layout == "delta":
            half = [
                (104, 27),
                (82, 27),
                (61, 26),
                (50, 23),
                (37, 11),
                (23, -6),
                (0, -10),
            ]
            home = (122, 27)
        elif layout in ("braid", "fork"):
            half = [(112, 0), (91, 0), (68, 0), (51, 0), (34, 0), (17, 0), (0, 0)]
            home = (130, 0)
        else:
            raise ValueError(layout)

        def mirror(p):
            return -p[0], -p[1] if layout == "garden" else p[1]

        self.mid = [mirror(p) for p in half] + half[-2::-1]
        self.lane = [self.node(p) for p in self.mid]
        self.path(self.mid)
        self.s = [0.0]
        for a, b in pairwise(self.mid):
            self.s.append(self.s[-1] + dist(a, b))
        self.length = self.s[-1]
        self.home = []
        self.towers = []
        for team in (0, 1):

            def at(p, team=team):
                return p if team else mirror(p)

            line = [at(p) for p in half]
            self.home.append(self.node(at(home)))
            self.path([at(home), line[0]])
            idx = (4, 2, 0) if layout == "garden" else (3, 1, 0)
            self.towers.append(
                [self.s[self.lane.index(self.node(line[i]))] for i in idx]
            )
            if layout == "garden":
                top = [(110, -70), (70, -82), (67, -75)]
                bottom = [(80, 25), (51, 17), (46, 23), (25, 16)]
                outer = [(91, -41), (91, -57), top[0], *top[1:], (46, -41)]
                inner = [(66, -41), (72, -6), *bottom, (0, 0)]
                for route in (
                    outer,
                    inner,
                    [(33, -31), (47, -4), bottom[1]],
                    [(16, -14), bottom[-1]],
                ):
                    self.path(list(map(at, route)))
                for a, b in zip(
                    top + bottom,
                    ("walker", "scout", "scout", "jade", "hare", "hare", "fox"),
                ):
                    self.camp(b, at(a), team)
            elif layout == "rings":
                a = [
                    (80, 0),
                    (68, -26),
                    (48, -30),
                    (40, -37),
                    (33, -36),
                    (19, -32),
                    (0, -43),
                ]
                b = [
                    (80, 0),
                    (74, 27),
                    (67, 24),
                    (48, 22),
                    (33, 22),
                    (24, 19),
                    (14, 26),
                    (0, 34),
                ]
                for route in (
                    a,
                    b,
                    [(56, 0), a[2]],
                    [(30, -12), a[4]],
                    [(16, -8), a[5]],
                    [(56, 0), b[3]],
                    [(44, -9), b[4]],
                    [(16, -8), (13, 10), b[5]],
                    [(0, 0), (13, 10)],
                ):
                    self.path(list(map(at, route)))
                for p, k in zip(
                    [a[1], a[3], a[4], b[1], b[2], b[5]],
                    ("walker", "hare", "hare", "scout", "scout", "fox"),
                ):
                    self.camp(k, at(p), team)
            else:
                # Two exits above and below each tower. In delta the inside
                # chord also bypasses the bend between opposing outer towers.
                if layout == "delta":
                    north = [(83, -3), (58, -18), (35, -28), (0, -58)]
                    south = [(87, 52), (79, 50), (53, 47), (29, 34), (0, 30)]
                else:
                    north = [(82, -28), (55, -30), (30, -30), (0, -58)]
                    south = [(89, 29), (81, 28), (53, 30), (28, 31), (0, 38)]
                for path in [north, south]:
                    self.path([line[1], *map(at, path)])
                    self.path([line[3], at(path[-3])])
                    if inner_exit:
                        self.path([line[5], at(path[-2])])
                    self.path([at(path[-2]), at((0, path[-2][1])), at(path[-1])])
                for p, k in zip(
                    north[:3] + south[:4],
                    ("walker", "hare", "fox", "scout", "scout", "jade", "hare"),
                ):
                    self.camp(k, at(p), team)
        if layout == "garden":
            self.path([(25, 16), (29, 46), (51, 17)])
            self.path([(-16, 14), (-5, 40), (29, 46)])
            self.path([(-67, 75), (-5, 40)])
            self.camp("crab", (29, 46))
            if forge:
                self.path([(-25, -16), (-29, -46), (16, -14)])
                self.camp("forge", (-29, -46))
        elif layout == "rings":
            self.camp("crab", (0, -43))
            self.camp("forge" if forge else "watch", (0, 34))
        else:
            self.camp("crab", north[-1])
            self.camp("forge" if forge else "watch", south[-1])
        if layout == "fork":
            self.path([(0, 0), (0, north[-2][1])])
        if crossing:
            if layout not in ("delta", "braid", "fork"):
                raise ValueError("relay requires a through route")
            # Move two mirrored quick camps into one contested recovery camp.
            self.sites = [site for site in self.sites if site.kind != "fox"]
            self.camp("spring", (0, north[-2][1]))
        self.crab = self.nodes[next(c.node for c in self.sites if c.kind == "crab")]
        self.routes = [self.shortest(i) for i in range(len(self.nodes))]
        self.cost = [[r[0] for r in row] for row in self.routes]
        self.zone_cache = {}

    def node(self, p):
        if p not in self.nodes:
            self.nodes.append(p)
            self.links.append([])
        return self.nodes.index(p)

    def path(self, points):
        for p, q in pairwise(points):
            i, j = self.node(p), self.node(q)
            if i == j or (i, j) in self.edges or (j, i) in self.edges:
                continue
            self.edges.append((i, j))
            self.links[i].append((j, dist(p, q)))
            self.links[j].append((i, dist(p, q)))

    def camp(self, kind, p, side=-1):
        name = ("w", "e", "neutral")[side] + "_" + kind
        if any(c.key == name for c in self.sites):
            name += "_2"
        self.sites.append(Site(name, kind, self.node(p), side))

    def shortest(self, start):
        result = [None] * len(self.nodes)
        queue = [(0, start, ())]
        while queue:
            cost, i, path = heappop(queue)
            if result[i] is not None:
                continue
            result[i] = cost, path
            for j, d in self.links[i]:
                if result[j] is None:
                    heappush(queue, (cost + d, j, path + (j,)))
        if None in result:
            raise ValueError("disconnected map")
        return result

    def point(self, s):
        i = min(len(self.s) - 2, max(0, bisect_right(self.s, s) - 1))
        return along(self.mid[i], self.mid[i + 1], s - self.s[i])

    def nearest(self, s):
        i = bisect_right(self.s, s)
        if i == 0:
            return self.lane[0]
        if i == len(self.s) or s - self.s[i - 1] < self.s[i] - s:
            return self.lane[i - 1]
        return self.lane[i]

    def zone(self, pos):
        key = round(pos[0], 2), round(pos[1], 2)
        if key not in self.zone_cache:
            label = "north" if pos[1] < 0 else "south"
            if any(dist(pos, self.nodes[n]) < 23 for n in self.home):
                label = "base"
            elif any(segment(pos, a, b) <= 15 for a, b in pairwise(self.mid)):
                label = "lane"
            elif dist(pos, self.crab) <= 26:
                label = "crab"
            self.zone_cache[key] = label
        return self.zone_cache[key]


def segment(p, a, b):
    x, z = b[0] - a[0], b[1] - a[1]
    t = max(0, min(1, ((p[0] - a[0]) * x + (p[1] - a[1]) * z) / (x * x + z * z)))
    return dist(p, (a[0] + t * x, a[1] + t * z))


def along(p, q, d):
    scale = d / dist(p, q)
    return p[0] + (q[0] - p[0]) * scale, p[1] + (q[1] - p[1]) * scale


@lru_cache(maxsize=12)
def terrain(layout, forge, crossing=False, inner_exit=True):
    return Map(layout, forge, crossing, inner_exit)
