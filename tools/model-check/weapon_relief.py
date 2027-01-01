"""Resolve coincident outward faces in overlapping weapon ornaments before UV export."""
from check_coplanar import FACES, find_coplanar_overlaps


def separate_faces(parts, step=.006):
    # Move only the conflicting face of the later detail. Keep its opposite face
    # and rotation anchor stationary, including on the animated weapon layers.
    axes = {face: (axis, high) for axis, high, face in FACES}
    for _ in range(16):
        boxes = []
        for part in parts:
            pos = part["pos"]
            end = [a+b for a, b in zip(pos, part["size"])]
            rotation = dict(zip("xyz", part.get("rot", ())), origin=part.get("pivot", pos))
            boxes.append({"from": pos, "to": end, "rotation": rotation})
        conflicts = find_coplanar_overlaps(boxes)
        if not conflicts:
            return
        for index, face in sorted({(j, side) for _, j, side in conflicts}):
            part = parts[index]
            axis, high = axes[face]
            part["preserve_subgrid"] = True
            if not high:
                part.setdefault("pivot", list(part["pos"]))
                part["pos"][axis] = round(part["pos"][axis] - step, 6)
            part["size"][axis] = round(part["size"][axis] + step, 6)
    raise ValueError("Unresolved weapon face overlaps")
