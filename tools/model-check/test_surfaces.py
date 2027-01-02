"""Run with python -m unittest discover -s tools/model-check."""
import unittest
from unittest.mock import patch

from check_coplanar import FACES, _cuboid_faces, face_overlaps, find_coplanar_overlaps, mesh_faces
from separate_surfaces import cull_hidden, cull_mesh_hidden, separate_boxes, separate_mesh


def box(start=0, **rotation):
    return {"from": [start, 0, 0], "to": [start+2, 2, 2],
            "faces": {name: {"texture": "#skin"} for _, _, name in FACES},
            "rotation": rotation}


class SurfaceTests(unittest.TestCase):
    def test_pivot_and_rotation(self):
        for axis, sides in (("x", {"west", "east"}), ("y", {"up", "down"}),
                            ("z", {"north", "south"})):
            boxes = [box(**{axis: 20}), box(axis=axis, angle=-35, origin=[1, 1, 1])]
            self.assertEqual({s for _, _, s in find_coplanar_overlaps(boxes)}, sides)
            separate_boxes(boxes)
            self.assertFalse(find_coplanar_overlaps(boxes))
            self.assertEqual(boxes[1]["rotation"]["origin"], [1, 1, 1])

    def test_tangent_and_missing_faces(self):
        self.assertFalse(find_coplanar_overlaps([box(), box(2)]))
        a, b = box(), box(z=45)
        del a["faces"]["north"]
        del b["faces"]["south"]
        self.assertFalse(find_coplanar_overlaps([a, b]))

    def test_different_local_normals(self):
        a, b = box(), box(z=90, origin=[1, 1, 1])
        a["faces"] = {"up": {}}
        b["faces"] = {"east": {}}
        self.assertEqual(find_coplanar_overlaps([a, b]), [(0, 1, "east")])
        separate_boxes([a, b])
        self.assertGreater(b["to"][0], 2)

    def test_multiaxis_and_nonintersecting_corners(self):
        # Rotation around X then Y maps the north face to up.
        a, b = box(), box(x=90, y=30, origin=[1, 1, 1])
        a["faces"] = {"up": {}}
        b["faces"] = {"north": {}}
        self.assertEqual(find_coplanar_overlaps([a, b]), [(0, 1, "north")])
        self.assertFalse(find_coplanar_overlaps([a, box(5, y=30, origin=[6, 1, 1])]))

    def test_shared_corners(self):
        rows = [[v for point in quad for v in point] + [0, 0, 1, 1, 255]
                for el in [box(), box(z=30)] for _, _, quad in _cuboid_faces(0, el)]
        separate_mesh({"parts": 2, "faces": rows})
        self.assertFalse(list(face_overlaps(mesh_faces(rows))))
        self.assertEqual(len({p for _, _, quad in mesh_faces(rows[6:]) for p in quad}), 8)

    @patch("separate_surfaces._opaque", side_effect=lambda f, _: f["texture"] == "#skin")
    def test_occlusion(self, _):
        a, b = box(), box(2)
        b["faces"]["east"]["texture"] = "#glass"
        cull_hidden({"elements": [a, b], "textures": {}})
        self.assertIn("east", a["faces"])
        self.assertNotIn("west", b["faces"])
        a, b = box(), box(2)
        b["to"][1] = 1
        cull_hidden({"elements": [a, b], "textures": {}})
        self.assertIn("east", a["faces"])
        self.assertNotIn("west", b["faces"])
        self.assertIn("up", a["faces"])

    @patch("separate_surfaces._opaque", return_value=True)
    def test_opposite_coplanar_union_occlusion(self, _):
        # Box A's east wall is sealed by the union of two stacked opaque cubes B (bottom) and C (top).
        a = box(0)
        b = {"from": [2, 0, 0], "to": [4, 1, 2], "faces": {name: {"texture": "#skin"} for _, _, name in FACES}}
        c = {"from": [2, 1, 0], "to": [4, 2, 2], "faces": {name: {"texture": "#skin"} for _, _, name in FACES}}
        cull_hidden({"elements": [a, b, c], "textures": {}})
        self.assertNotIn("east", a["faces"])
        self.assertNotIn("west", b["faces"])
        self.assertNotIn("west", c["faces"])
        self.assertNotIn("up", b["faces"])
        self.assertNotIn("down", c["faces"])
        self.assertIn("west", a["faces"])

    def test_mesh_hidden_cull_and_idempotency(self):
        rows = [[v for point in quad for v in point] + [0, 0, 1, 1, 255]
                for el in [box(0), box(2)] for _, _, quad in _cuboid_faces(0, el)]
        mesh = {"parts": 2, "tip_y": 2.0, "faces": rows}
        cull_mesh_hidden(mesh)
        self.assertEqual(mesh["parts"], 2)
        self.assertEqual(len(mesh["faces"]), 10)  # touching east + west culled
        before = list(mesh["faces"])
        cull_mesh_hidden(mesh)
        self.assertEqual(mesh["faces"], before)


if __name__ == "__main__":
    unittest.main()
