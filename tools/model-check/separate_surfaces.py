"""Final export pass for runtime cuboids and baked quads. Run after regenerating assets."""
from collections import defaultdict
from functools import lru_cache
import json
import math

from check_coplanar import (FACES, MODELS_ROOT, _cuboid_faces, _dot, face_normal, face_overlaps,
                            find_coplanar_overlaps, mesh_faces)

# Model pixels. Only the overlapping wall moves; pivots and UV islands stay fixed.
STEP = 0.016
SIDES = {name: (axis, high) for axis, high, name in FACES}


def layers(hits):
    """Reuse a depth for non-neighbours, even on long chains of rim segments."""
    earlier = defaultdict(set)
    for i, j, a, b in hits:
        earlier[j, b].add((i, a))
    assigned = {}
    for key in sorted(earlier):
        used = {assigned.get(other, 0) for other in earlier[key]}
        assigned[key] = next(n for n in range(len(used)+1) if n not in used)
    return {key: n * STEP for key, n in assigned.items() if n}


def separate_boxes(elements):
    for _ in range(8):
        faces = (face for i, el in enumerate(elements) for face in _cuboid_faces(i, el))
        offsets = layers(face_overlaps(faces))
        if not offsets:
            return
        for (i, side), distance in offsets.items():
            axis, high = SIDES[side]
            end = elements[i]["to" if high else "from"]
            end[axis] = round(end[axis] + (distance if high else -distance), 7)
            if not -16 <= end[axis] <= 32:
                raise ValueError("Separation exceeds native item bounds")
    raise ValueError(f"Overlapping cuboids: {find_coplanar_overlaps(elements)[:5]}")


def mesh_groups(quads, count):
    # Compilers emit each box contiguously. Hidden sides can be absent, so do
    # not blindly split a culled mesh into groups of six.
    groups = []
    corners = set()
    for i, _, quad in quads:
        vertices = set(quad)
        if not corners or len(corners | vertices) > 8 or len(groups[-1]) == 6:
            groups.append([])
            corners = set()
        groups[-1].append(i)
        corners.update(vertices)
    if len(groups) != count:
        raise ValueError("Cannot identify source cuboids for baked mesh")
    for group in groups:
        normals = [face_normal(quads[i][2]) for i in group]
        for i, normal in enumerate(normals):
            for other in normals[:i]:
                dot = _dot(normal, other)
                if min(abs(dot), abs(dot+1)) > 1e-5:
                    raise ValueError("Baked faces do not form an orthogonal cuboid")
    return groups


def separate_mesh(mesh):
    rows = mesh["faces"]
    for _ in range(8):
        quads = list(mesh_faces(rows))
        offsets = layers(face_overlaps(quads))
        if not offsets:
            return
        for group in mesh_groups(quads, mesh["parts"]):
            # Weld only within this cuboid. Move the shared corners of the
            # adjoining walls as well so the change cannot open a seam.
            shifts = defaultdict(lambda: [0., 0., 0.])
            for i in group:
                distance = offsets.get((i, "quad"))
                if distance:
                    quad = quads[i][2]
                    normal = face_normal(quad)
                    for point in quad:
                        for k in range(3):
                            shifts[point][k] += distance * normal[k]
            if shifts:
                for i in group:
                    for vertex, point in enumerate(quads[i][2]):
                        if point in shifts:
                            rows[i][3*vertex:3*vertex+3] = [
                                round(x+d, 7) for x, d in zip(point, shifts[point])]
        # Keep the leading vertex bound to the gameplay endpoint.
        for axis, tip in enumerate(("tip_x", "tip_y")):
            if tip in mesh:
                mesh[tip] = max(max(row[axis:12:3]) for row in rows)
    raise ValueError("Unresolved mesh faces")


def _opaque(face, textures):
    ref = face["texture"]
    visited = set()
    while ref.startswith("#"):
        if ref in visited:
            raise ValueError(f"Cyclic texture reference: {ref}")
        visited.add(ref)
        ref = textures[ref[1:]]
    if not ref.startswith("myriad:") or "uv" not in face or "cullface" in face:
        return False
    alpha = _alpha(ref)
    u, v, s, t = face["uv"]
    left, right = sorted((u * alpha.width / 16, s * alpha.width / 16))
    top, bottom = sorted((v * alpha.height / 16, t * alpha.height / 16))
    return alpha.crop((math.floor(left), math.floor(top),
                       math.ceil(right), math.ceil(bottom))).getextrema() == (255, 255)


@lru_cache(maxsize=128)
def _alpha(ref):
    from PIL import Image
    with Image.open(MODELS_ROOT.parent / "textures" / (ref[7:] + ".png")) as image:
        return image.convert("RGBA").getchannel("A")


def cull_hidden(model):
    """Remove a face only when its full outward side lies in a closed opaque cube."""
    elements = model.get("elements", [])
    solids = []
    for i, box in enumerate(elements):
        faces = box["faces"]
        if len(faces) != 6 or not all(_opaque(f, model["textures"]) for f in faces.values()):
            continue
        planes = []
        for _, _, quad in _cuboid_faces(i, box):
            normal = face_normal(quad)
            planes.append((normal, _dot(normal, quad[0])))
        solids.append((i, planes))

    def hidden(i, quad):
        # The cube is convex. Checking all corners plus the outward direction
        # distinguishes touching internal faces from exposed flush surfaces.
        direction = face_normal(quad)
        for j, planes in solids:
            if j == i:
                continue
            for normal, depth in planes:
                limit = depth + 1e-8 - max(0., _dot(normal, direction)) * 1e-5
                if any(_dot(normal, p) > limit for p in quad):
                    break
            else:
                return True
        return False

    for i, box in enumerate(elements):
        for _, name, quad in _cuboid_faces(i, box):
            if hidden(i, quad):
                del box["faces"][name]
    elements[:] = [box for box in elements if box["faces"]]


def main():
    for root in (MODELS_ROOT, MODELS_ROOT.parent / "vfx"):
        for path in sorted(root.rglob("*.json")):
            if "cherry_rift_bones" in path.parts:
                continue  # always derive these from the complete rest pose
            raw = path.read_text(encoding="utf8")
            model = json.loads(raw)
            separate_boxes(model.get("elements", []))
            if "cherry_rift" not in path.parts:
                cull_hidden(model)
            for mesh in model.get("meshes", {}).values():
                separate_mesh(mesh)
            if model != json.loads(raw):
                fmt = {"indent": 2} if "\n" in raw.strip() else {"separators": (",", ":")}
                path.write_text(json.dumps(model, ensure_ascii=False, **fmt) + "\n", encoding="utf8")
                print(path.name)


if __name__ == "__main__":
    main()
