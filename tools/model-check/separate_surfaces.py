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


def _covered_by_rects(target, rects, eps=1e-5):
    """Exact 2D union coverage test of target=(u0,v0,u1,v1) by clipped axis-aligned rectangles."""
    if not rects:
        return False
    u0, v0, u1, v1 = target
    xs = sorted({u0, u1} | {r[0] for r in rects} | {r[2] for r in rects})
    ys = sorted({v0, v1} | {r[1] for r in rects} | {r[3] for r in rects})
    for xi in range(len(xs) - 1):
        if xs[xi + 1] - xs[xi] <= eps:
            continue
        mx = 0.5 * (xs[xi] + xs[xi + 1])
        for yi in range(len(ys) - 1):
            if ys[yi + 1] - ys[yi] <= eps:
                continue
            my = 0.5 * (ys[yi] + ys[yi + 1])
            if not any(r[0] - eps <= mx <= r[2] + eps and r[1] - eps <= my <= r[3] + eps for r in rects):
                return False
    return True


def _quad_basis(quad, normal):
    edge = tuple(quad[1][k] - quad[0][k] for k in range(3))
    length = math.hypot(*edge)
    if length < 1e-8:
        return None
    u_ax = tuple(x / length for x in edge)
    v_ax = (
        normal[1] * u_ax[2] - normal[2] * u_ax[1],
        normal[2] * u_ax[0] - normal[0] * u_ax[2],
        normal[0] * u_ax[1] - normal[1] * u_ax[0],
    )
    return u_ax, v_ax


def _covered_by_opposite_faces(owner_id, quad, normal, depth, solid_faces_by_normal):
    """Return True if opposite-normal coplanar opaque faces from closed solids cover 100% of quad."""
    key = (round(-normal[0], 2), round(-normal[1], 2), round(-normal[2], 2))
    candidates = solid_faces_by_normal.get(key)
    if not candidates:
        return False
    basis = _quad_basis(quad, normal)
    if basis is None:
        return False
    u_ax, v_ax = basis
    pts1 = [(_dot(p, u_ax), _dot(p, v_ax)) for p in quad]
    u_lo, u_hi = min(x for x, _ in pts1), max(x for x, _ in pts1)
    v_lo, v_hi = min(y for _, y in pts1), max(y for _, y in pts1)
    clipped = []
    for other_id, q2, n2, d2 in candidates:
        if other_id == owner_id:
            continue
        if _dot(normal, n2) > -1 + 1e-5:
            continue
        if abs(depth + d2) > 1e-3:
            continue
        if any(abs(_dot(normal, p) - depth) > 1e-3 for p in q2):
            continue
        pts2 = [(_dot(p, u_ax), _dot(p, v_ax)) for p in q2]
        ou_lo, ou_hi = min(x for x, _ in pts2), max(x for x, _ in pts2)
        ov_lo, ov_hi = min(y for _, y in pts2), max(y for _, y in pts2)
        cu0, cu1 = max(u_lo, ou_lo), min(u_hi, ou_hi)
        cv0, cv1 = max(v_lo, ov_lo), min(v_hi, ov_hi)
        if cu1 <= cu0 + 1e-5 or cv1 <= cv0 + 1e-5:
            continue
        # Only accept rectangles aligned with (u_ax, v_ax) so rotated squares cannot overestimate area.
        area2 = 0.5 * abs(sum(pts2[k][0] * pts2[(k + 1) % 4][1] - pts2[(k + 1) % 4][0] * pts2[k][1] for k in range(4)))
        if abs(area2 - (ou_hi - ou_lo) * (ov_hi - ov_lo)) <= 1e-3 * max(1.0, area2):
            clipped.append((cu0, cv0, cu1, cv1))
    return _covered_by_rects((u_lo, v_lo, u_hi, v_hi), clipped)


def _cull_solid_faces(items, solid_ids):
    """Given items=(owner_id, key, quad) and opaque closed solid_ids, return set of (owner_id, key) hidden."""
    by_owner = defaultdict(list)
    for owner_id, key, quad in items:
        by_owner[owner_id].append((key, quad))
    solids = []
    solid_faces_by_normal = defaultdict(list)
    for owner_id in solid_ids:
        owner_quads = by_owner.get(owner_id, [])
        if len(owner_quads) != 6:
            continue
        planes = []
        for _, quad in owner_quads:
            normal = face_normal(quad)
            depth = _dot(normal, quad[0])
            planes.append((normal, depth))
            nkey = (round(normal[0], 2), round(normal[1], 2), round(normal[2], 2))
            solid_faces_by_normal[nkey].append((owner_id, quad, normal, depth))
        solids.append((owner_id, planes))

    def is_hidden(owner_id, quad):
        direction = face_normal(quad)
        depth = _dot(direction, quad[0])
        for other_id, planes in solids:
            if other_id == owner_id:
                continue
            for normal, pdepth in planes:
                limit = pdepth + 1e-8 - max(0., _dot(normal, direction)) * 1e-5
                if any(_dot(normal, p) > limit for p in quad):
                    break
            else:
                return True
        return _covered_by_opposite_faces(owner_id, quad, direction, depth, solid_faces_by_normal)

    hidden = set()
    for owner_id, key, quad in items:
        if is_hidden(owner_id, quad):
            hidden.add((owner_id, key))
    return hidden


def cull_hidden(model):
    """Remove a face when its full outward side is sealed by closed opaque cubes."""
    elements = model.get("elements", [])
    solid_ids = set()
    items = []
    for i, box in enumerate(elements):
        faces = box["faces"]
        if len(faces) == 6 and all(_opaque(f, model["textures"]) for f in faces.values()):
            solid_ids.add(i)
        for _, name, quad in _cuboid_faces(i, box):
            items.append((i, name, quad))
    for i, name in _cull_solid_faces(items, solid_ids):
        del elements[i]["faces"][name]
    elements[:] = [box for box in elements if box["faces"]]


VFX_MESH_TEXTURES = {
    ("keheng_projectiles_mesh.json", None): "myriad:particle/vfx/keheng_projectiles_atlas",
    ("lingyuan_sword_mesh.json", None): "myriad:particle/vfx/lingyuan_pixel_atlas",
    ("luoxia_arrows.json", None): "myriad:particle/vfx/luoxia_arrow_atlas",
    ("night_shadow_needle_mesh.json", None): "myriad:particle/vfx/night_shadow_needle",
    ("opera_mesh.json", "red_thread"): "myriad:item/red_thread",
    ("opera_mesh.json", "opera_wei_mask"): "myriad:item/opera_silk",
    ("opera_mesh.json", "opera_zuo_mask"): "myriad:item/opera_silk",
    ("qinuo_mesh.json", None): "myriad:item/orbit_drones",
    ("rivet_models_mesh.json", None): "myriad:particle/vfx/rivet_metal",
    ("tianxing_projectiles_mesh.json", None): "myriad:particle/vfx/thunder_projectile_models",
    ("yike_projectiles_mesh.json", None): "myriad:particle/vfx/yike_projectiles_atlas",
}


def _mesh_quad_opaque(row, alpha_img):
    if alpha_img is None:
        return True
    u0, v0, u1, v1 = row[12:16]
    left, right = sorted((u0 * alpha_img.width, u1 * alpha_img.width))
    top, bottom = sorted((v0 * alpha_img.height, v1 * alpha_img.height))
    x0 = max(0, min(alpha_img.width - 1, math.floor(left)))
    x1 = max(x0 + 1, min(alpha_img.width, math.ceil(right)))
    y0 = max(0, min(alpha_img.height - 1, math.floor(top)))
    y1 = max(y0 + 1, min(alpha_img.height, math.ceil(bottom)))
    return alpha_img.crop((x0, y0, x1, y1)).getextrema() == (255, 255)


def cull_mesh_hidden(mesh, *, texture_ref=None, alpha_image=None):
    """Remove baked VFX quads completely sealed by closed opaque cuboids of the same mesh."""
    rows = mesh.get("faces", [])
    if not rows or not mesh.get("parts"):
        return
    quads = list(mesh_faces(rows))
    groups = mesh_groups(quads, mesh["parts"])
    alpha_img = alpha_image
    if alpha_img is None and texture_ref is not None:
        alpha_img = _alpha(texture_ref)
    solid_ids = set()
    items = []
    for gi, group in enumerate(groups):
        if len(group) == 6 and all(_mesh_quad_opaque(rows[qi], alpha_img) for qi in group):
            solid_ids.add(gi)
        for qi in group:
            items.append((gi, qi, quads[qi][2]))
    hidden = _cull_solid_faces(items, solid_ids)
    if not hidden:
        return
    hidden_qis = {qi for _, qi in hidden}
    kept_rows = []
    kept_parts = 0
    for group in groups:
        kept = [rows[qi] for qi in group if qi not in hidden_qis]
        if kept:
            kept_parts += 1
            kept_rows.extend(kept)
    mesh["faces"] = kept_rows
    mesh["parts"] = kept_parts
    for axis, tip in enumerate(("tip_x", "tip_y")):
        if tip in mesh and kept_rows:
            mesh[tip] = max(max(row[axis:12:3]) for row in kept_rows)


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
            for mesh_name, mesh in model.get("meshes", {}).items():
                separate_mesh(mesh)
                tex_ref = VFX_MESH_TEXTURES.get((path.name, mesh_name), VFX_MESH_TEXTURES.get((path.name, None)))
                if tex_ref is not None:
                    cull_mesh_hidden(mesh, texture_ref=tex_ref)
            if model != json.loads(raw):
                fmt = {"indent": 2} if "\n" in raw.strip() else {"separators": (",", ":")}
                path.write_text(json.dumps(model, ensure_ascii=False, **fmt) + "\n", encoding="utf8")
                print(path.name)


if __name__ == "__main__":
    main()
