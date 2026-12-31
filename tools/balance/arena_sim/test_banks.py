"""Check the playable footprint independently of the artwork."""

import json
import unittest
from collections import Counter, deque
from itertools import pairwise, product
from math import dist, sqrt
from xml.etree import ElementTree

from access import geometry
from banks import SCALE, SOURCE, STANDARD, clearance, layout, render, xy
from banks_passes import forecast, phase
from banks_passes import geometry as active_geometry
from terrain import segment


def walk_beside(roads, brush):
    """Find a connected strip of whole one-block cells outside the grass."""
    counts = Counter(p for edge in roads for p in edge)
    start, end = [p for p in counts if counts[p] == 1]
    seen = {start}
    queue = deque([start])
    while queue:
        x, z = queue.popleft()
        if (x, z) == end:
            return True
        for point in ((x + 1, z), (x - 1, z), (x, z - 1), (x, z + 1)):
            if point in seen:
                continue
            seen.add(point)
            if (
                abs(point[0] - brush["x"]) < (brush["width"] + 1) / 2
                and abs(point[1] - brush["z"]) < (brush["depth"] + 1) / 2
            ):
                continue
            if any(segment(point, a, b) + sqrt(0.5) <= 3 for a, b in roads):
                queue.append(point)
    return False


class Banks(unittest.TestCase):
    def setUp(self):
        self.g = layout()
        self.p = self.g["nodes"]

    def test_plan_matches_graph_and_rules(self):
        _, original = geometry("both")
        g = self.g
        self.assertEqual((len(self.p), len(g["edges"])), (37, 60))
        for key in (
            "nodes",
            "edges",
            "path",
            "camps",
            "sites",
            "tower",
            "inner",
            "bases",
            "crab",
        ):
            self.assertEqual(g[key], original[key])
        rules = json.loads(
            SOURCE.with_name("banks_rules.json").read_text(encoding="utf-8")
        )
        for kind, spec in rules["ordinary"].items():
            marked = {self.p[c["node"]] for c in g["camps"] if c["kind"] == kind}
            self.assertEqual(
                marked, {(s * x, z) for s in (-1, 1) for x, z in spec["east"]}
            )
        for key, kind in (
            ("outer", "tower"),
            ("inner", "inner"),
            ("crystal", "crystals"),
        ):
            x, z = rules["structures"][key]["east"]
            self.assertEqual([self.p[n] for n in g[kind]], [(-x, z), (x, z)])
        for key, side in (("spring", "north"), ("forge", "south")):
            self.assertEqual(
                list(self.p[g["objectives"][key]]), rules["gates"][side]["at"]
            )
            self.assertEqual(g["activityRadius"][key], rules["gates"]["leashRadius"])
        self.assertEqual(list(self.p[g["crab"]]), rules["crab"]["at"])
        self.assertEqual(g["arenaRadius"], {"spring": 7, "forge": 7, "crab": 8})
        self.assertEqual(
            [self.p[i] for i in g["shallows"]], [(-28, 31), (28, 31), (0, 38)]
        )
        self.assertEqual(
            g["distances"]["middle"][0], {"spring": 30, "forge": 38, "crab": 58}
        )

    def test_all_cover_is_clear_of_roads_and_mirrored(self):
        g = self.g
        self.assertEqual(
            Counter(r["kind"] for r in g["terrain"]), {"cover": 10, "brush": 8}
        )
        for r in g["terrain"]:
            self.assertIn({**r, "x": -r["x"]}, g["terrain"])
            if r["kind"] == "cover":
                for a, b in g["edges"]:
                    self.assertGreaterEqual(clearance(r, self.p[a], self.p[b]), 1)
                for kind, i in g["objectives"].items():
                    self.assertGreater(
                        dist((r["x"], r["z"]), self.p[i]),
                        g["arenaRadius"][kind]
                        + dist((0, 0), (r["width"], r["depth"])) / 2,
                    )

    def test_public_schedule_keeps_the_initial_and_opened_roads(self):
        event = self.g["passes"]
        self.assertEqual(event["draw"], {"north": 0.5, "south": 0.5})
        self.assertFalse(event["closeDuringMatch"])
        self.assertEqual(event["reset"], "match_ended_and_field_empty")
        for first, other in (("north", "south"), ("south", "north")):
            self.assertEqual(forecast(139, first), ("closed", None, None))
            self.assertEqual(forecast(140, first), ("closed", first, 155))
            self.assertEqual(phase(154, first), "closed")
            self.assertEqual(phase(155, first), first)
            self.assertEqual(forecast(419, first), (first, None, None))
            self.assertEqual(forecast(420, first), (first, other, 435))
            self.assertEqual(phase(434, first), first)
            self.assertEqual(phase(435, first), "both")
            self.assertEqual(phase(2100, first), "both")

    def test_every_open_road_is_mirrored_and_removes_only_its_wall(self):
        event = self.g["passes"]
        self.assertEqual((event["roadWidth"], event["throatWidth"]), (6, 5))
        for state, count in (
            ("closed", 60),
            ("north", 62),
            ("south", 62),
            ("both", 64),
        ):
            info = event["states"][state]
            self.assertEqual(info["edgeCount"], count)
            new = {(e["from"], e["to"]): e["loweredWall"] for e in info["add"]}
            board, _ = active_geometry(state)
            self.assertEqual(board.nodes, self.p)
            self.assertEqual(len(board.edges), count)
            self.assertEqual(set(board.edges), set(self.g["edges"]).union(new))
            self.assertEqual(len(set(new.values())), count - 60)
            for (i, j), wall in new.items():
                a, b = self.p[i], self.p[j]
                self.assertIn(
                    (self.p.index((-a[0], a[1])), self.p.index((-b[0], b[1]))), new
                )
                for k, r in enumerate(self.g["terrain"]):
                    if k == wall:
                        self.assertEqual(
                            (r["kind"], r["width"], r["depth"]), ("cover", 5, 3)
                        )
                        self.assertLess(segment((r["x"], r["z"]), a, b), 0.6)
                    else:
                        self.assertGreater(clearance(r, a, b), 1)

    def test_brush_has_one_host_road_no_new_links_and_a_clear_bypass(self):
        for r in self.g["terrain"]:
            if r["kind"] != "brush":
                continue
            with self.subTest(brush=r):
                roads = [
                    (self.p[i], self.p[j])
                    for i, j in self.g["edges"]
                    if clearance(r, self.p[i], self.p[j]) <= 0
                ]
                self.assertTrue(roads)
                self.assertTrue(set.intersection(*(set(edge) for edge in roads)))
                corners = [
                    (r["x"] + i * r["width"] / 2, r["z"] + j * r["depth"] / 2)
                    for i, j in product((-1, 1), repeat=2)
                ]
                # A road with round ends is convex. Containing all four corners
                # checks the whole area, including the edges of its 15 cells.
                self.assertTrue(
                    any(all(segment(c, a, b) <= 3 for c in corners) for a, b in roads)
                )
                self.assertTrue(walk_beside(roads, r))

    def test_shipped_svg_uses_the_same_scale_and_edges(self):
        svg = SOURCE.read_text(encoding="utf-8")
        self.assertEqual(svg, render(self.g))
        root = ElementTree.fromstring(svg)
        for (a, b), width in zip(self.g["edges"], self.g["roadWidths"], strict=True):
            line = root.find(f".//*[@id='road-{a}-{b}']")
            points = tuple(int(line.get(k)) for k in ("x1", "y1", "x2", "y2"))
            self.assertEqual(points, (*xy(self.p[a]), *xy(self.p[b])))
            self.assertAlmostEqual(
                dist(points[:2], points[2:]), SCALE * dist(self.p[a], self.p[b])
            )
            self.assertEqual(int(line.get("stroke-width")), width * SCALE)

    def test_independent_deck_uses_only_existing_roads(self):
        rules = json.loads(SOURCE.with_name("banks_starfall.json").read_bytes())
        self.assertEqual(self.g["events"], rules)
        self.assertIn("passes", rules["draw"]["independentOf"])
        self.assertEqual(rules["draw"]["selection"], "uniform_without_replacement")
        root = ElementTree.fromstring(render(self.g))
        marks = root.find(".//*[@id='bank-events']")
        assign = rules["draw"]["assignment"]
        self.assertCountEqual(
            rules["draw"]["cards"], [*assign["fixed"], *assign["paired"]]
        )
        self.assertEqual(assign["second"], "opposite_bank")
        directional = [
            f"{bank}_{card}" for bank in assign["banks"] for card in assign["paired"]
        ]
        self.assertCountEqual(
            [group.get("id") for group in marks], [*assign["fixed"], *directional]
        )
        fixed = {frozenset((self.p[a], self.p[b])) for a, b in self.g["edges"]}
        for bank, destination in (("north", "spring"), ("south", "forge")):
            for side, sign in (("west", -1), ("east", 1)):
                route = [(sign * x, z) for x, z in rules["patrol"]["east"][bank]]
                self.assertEqual(route[-1], self.p[self.g["objectives"][destination]])
                self.assertTrue(
                    all(frozenset(edge) in fixed for edge in pairwise(route))
                )
                path = marks.find(f".//*[@id='{bank}_patrol_{side}']")
                self.assertEqual(
                    path[0].get("points"),
                    " ".join(f"{x},{y}" for x, y in map(xy, route)),
                )
                self.assertEqual(len(path) - 1, len(route) - 1)
                site = next(
                    p for p in rules["supply"]["sites"][bank] if p[0] * sign > 0
                )
                self.assertTrue(
                    any(segment(site, a, b) < 1e-8 for a, b in pairwise(route))
                )
                marker = marks.find(f".//*[@id='{bank}_supply_{side}']")
                self.assertEqual((int(marker.get("x")), int(marker.get("y"))), xy(site))

    def test_standard_and_starfall_share_roads_but_use_separate_decks(self):
        base = json.loads(SOURCE.with_name("banks_events.json").read_bytes())
        self.assertEqual(
            base["draw"]["cards"],
            ["north_supply", "south_supply", "north_patrol", "south_patrol"],
        )
        self.assertNotIn("meteor", base)
        self.assertEqual(self.g["variant"], "starfall")
        self.assertEqual(self.g["eventSource"], "banks_starfall.json")
        old = STANDARD.read_text(encoding="utf-8")
        new = render(self.g)
        self.assertNotIn("星落", old)
        self.assertIn("星落对照", new)
        for group in ("roads", "passes"):
            old_part, new_part = (
                ElementTree.fromstring(svg).find(f".//*[@id='{group}']")
                for svg in (old, new)
            )
            self.assertEqual(
                ElementTree.tostring(old_part), ElementTree.tostring(new_part)
            )

    def test_dust_covers_the_diagonal_but_spares_sightlines_along_main_routes(self):
        meteor = self.g["events"]["meteor"]
        supply = self.g["events"]["supply"]
        self.assertEqual((meteor["radius"], supply["radius"]), (4, 2))
        root = ElementTree.fromstring(render(self.g))
        radius = meteor["radius"]
        for bank, wing, shore in (("north", -1, -30), ("south", 1, 31)):
            z = wing * 25
            self.assertEqual(meteor["sites"][bank], [[-10, z], [10, z]])
            self.assertEqual(supply["sites"][bank], [[-18, shore], [18, shore]])
            for side, sign in (("west", -1), ("east", 1)):
                x = sign * 10
                site = (x, z)
                ring = root.find(f".//*[@id='{bank}_meteor_{side}']")
                self.assertEqual((int(ring.get("cx")), int(ring.get("cy"))), xy(site))
                self.assertEqual(int(ring.get("r")), SCALE * radius)
                # One transect of a six-block diagonal is fully covered. The
                # eight-block spine, lane and shoreline centreline remain clear.
                d = segment(site, (15 * sign, 21 * wing), (0, shore))
                self.assertLess(d + 3, radius)
                self.assertGreater(abs(x) - 4, radius)
                self.assertGreater(abs(z) - 7, radius)
                self.assertGreater(abs(z - shore), radius)
                for box in supply["sites"][bank]:
                    self.assertGreater(dist(site, box), radius + supply["radius"])
                for r in self.g["terrain"]:
                    dx = max(0, abs(x - r["x"]) - r["width"] / 2)
                    dz = max(0, abs(z - r["z"]) - r["depth"] / 2)
                    self.assertGreater(dist((0, 0), (dx, dz)), radius)
                for edge in self.g["passes"]["states"]["both"]["add"]:
                    a, b = self.p[edge["from"]], self.p[edge["to"]]
                    self.assertGreater(
                        segment(site, a, b), radius + self.g["passes"]["roadWidth"] / 2
                    )
                for name, node in self.g["objectives"].items():
                    self.assertGreater(
                        dist(site, self.p[node]),
                        radius + self.g["arenaRadius"][name],
                    )
