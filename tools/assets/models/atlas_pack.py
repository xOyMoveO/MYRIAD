"""Deterministic MaxRects power-of-two UV atlas packer for MYRIAD cuboid generators."""
from __future__ import annotations

POT_SIZES: tuple[tuple[int, int], ...] = tuple(
    sorted(
        [
            (w, h)
            for w in (32, 64, 128, 256, 512, 1024)
            for h in (32, 64, 128, 256, 512, 1024)
            if max(w, h) <= 4 * min(w, h)
        ],
        key=lambda size: (size[0] * size[1], abs(size[0] - size[1]), size[0]),
    )
)


def maxrects_pack(
    rects: list[tuple[object, int, int]],
    width: int,
    height: int,
    reserved: tuple[tuple[int, int, int, int], ...] = (),
) -> dict[object, tuple[int, int, int, int]] | None:
    """Pack (key, w, h) rectangles into width x height using Best-Short-Side-Fit."""
    free: list[tuple[int, int, int, int]] = [(0, 0, width, height)]

    def subtract(
        boxes: list[tuple[int, int, int, int]], used: tuple[int, int, int, int]
    ) -> list[tuple[int, int, int, int]]:
        ux, uy, uw, uh = used
        out: list[tuple[int, int, int, int]] = []
        for fx, fy, fw, fh in boxes:
            if ux >= fx + fw or ux + uw <= fx or uy >= fy + fh or uy + uh <= fy:
                out.append((fx, fy, fw, fh))
                continue
            if ux > fx:
                out.append((fx, fy, ux - fx, fh))
            if ux + uw < fx + fw:
                out.append((ux + uw, fy, fx + fw - (ux + uw), fh))
            if uy > fy:
                out.append((fx, fy, fw, uy - fy))
            if uy + uh < fy + fh:
                out.append((fx, uy + uh, fw, fy + fh - (uy + uh)))
        pruned: list[tuple[int, int, int, int]] = []
        for i, a in enumerate(out):
            ax, ay, aw, ah = a
            if aw <= 0 or ah <= 0:
                continue
            contained = False
            for j, b in enumerate(out):
                if i == j:
                    continue
                bx, by, bw, bh = b
                if ax >= bx and ay >= by and ax + aw <= bx + bw and ay + ah <= by + bh:
                    if (ax, ay, aw, ah) != (bx, by, bw, bh) or j < i:
                        contained = True
                        break
            if not contained:
                pruned.append(a)
        return pruned

    for block in reserved:
        free = subtract(free, block)

    placed: dict[object, tuple[int, int, int, int]] = {}
    ordered = sorted(rects, key=lambda r: (-max(r[1], r[2]), -r[1] * r[2], str(r[0])))
    for key, w, h in ordered:
        best: tuple[tuple[int, int, int, int], int, int] | None = None
        for fx, fy, fw, fh in free:
            if w <= fw and h <= fh:
                score = (min(fw - w, fh - h), max(fw - w, fh - h), fy, fx)
                if best is None or score < best[0]:
                    best = (score, fx, fy)
        if best is None:
            return None
        _, px, py = best
        placed[key] = (px, py, w, h)
        free = subtract(free, (px, py, w, h))
    return placed


def pack_smallest_pot(
    rects: list[tuple[object, int, int]],
    *,
    reserved: tuple[tuple[int, int, int, int], ...] = (),
    candidates: tuple[tuple[int, int], ...] = POT_SIZES,
) -> tuple[int, int, dict[object, tuple[int, int, int, int]]]:
    """Return (width, height, placements) for the smallest candidate POT canvas that fits."""
    min_w = max((r[0] + r[2] for r in reserved), default=0)
    min_h = max((r[1] + r[3] for r in reserved), default=0)
    for width, height in candidates:
        if width < min_w or height < min_h:
            continue
        placed = maxrects_pack(rects, width, height, reserved=reserved)
        if placed is not None:
            return width, height, placed
    raise ValueError(f"Unable to pack {len(rects)} tiles within candidate atlas sizes")
