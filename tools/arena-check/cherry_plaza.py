"""Sculpt the four existing Cherry Rift planters. Coordinates are world blocks."""

import itertools

# Blossom pads, listed from the north edge to the south. Different shoulders on
# each side break up the contour, including in the view along the diagonal lane.

_PADS = (
    ((0, 0),),
    ((0, 0), (-1, 1), (0, 0)),
    ((-1, 0), (-2, 1), (-2, 2), (-1, 2), (0, 1)),
    ((-1, 1), (-2, 2), (-3, 2), (-3, 3), (-2, 3), (-2, 1), (-1, 0)),
)


def _tree(put, north):
    origin = -17 if north else 17
    wood = {}
    petals = set()

    def branch(*points):
        # Hand-cut elbows give the boughs continuous, face-connected bark.
        for start, end in itertools.pairwise(points):
            (axis,) = (i for i in range(3) if start[i] != end[i])
            pos = list(start)
            step = 1 if start[axis] < end[axis] else -1
            for n in range(start[axis], end[axis] + step, step):
                pos[axis] = n
                wood.setdefault(tuple(pos), "xyz"[axis])

    def blossom(x, y, z, layers, turn=0):
        for dy, size in enumerate(layers):
            rows = _PADS[size]
            for dz, (low, high) in enumerate(rows, -(len(rows) // 2)):
                for dx in range(low, high + 1):
                    u, v = ((dx, dz), (-dz, dx), (-dx, -dz), (dz, -dx))[turn]
                    petals.add((x + u, y + dy, z + v))

    # Keep the old trunk's single column at eye level and its three-block
    # shoulder at Y84. Both trees begin branching above the original bed.
    branch((0, 82, 0), (0, 85, 0))
    branch((-1, 84, 0), (1, 84, 0))
    if north:
        # A tall, slightly wind-bent leader above a broad lower skirt.
        branch(
            (0, 85, 0), (0, 87, 0), (1, 87, 0), (1, 90, 0), (1, 90, -1), (1, 92, -1), (0, 92, -1), (0, 94, -1)
        )
        branch((-1, 84, 0), (-1, 86, 0), (-3, 86, 0), (-3, 87, 0), (-3, 87, -1), (-5, 87, -1), (-5, 88, -1))
        branch((1, 84, 0), (1, 85, 0), (2, 85, 0), (2, 87, 0), (4, 87, 0), (4, 87, 1), (4, 89, 1))
        branch((1, 88, 0), (1, 88, -3), (3, 88, -3), (3, 89, -3))
        branch((0, 87, 0), (0, 87, 2), (-2, 87, 2), (-2, 89, 2))
        branch((1, 90, -1), (-2, 90, -1), (-2, 92, -1))
        blossom(-5, 87, -1, (1, 2, 2, 1), 2)
        blossom(-3, 88, -3, (1, 2, 2, 1), 1)
        blossom(-2, 88, 2, (2, 3, 2, 1))
        blossom(4, 88, 1, (2, 3, 2, 1), 2)
        blossom(3, 88, -3, (1, 2, 3, 1), 3)
        blossom(1, 90, 1, (2, 3, 2), 3)
        blossom(-2, 91, -1, (2, 3, 2, 1), 1)
        blossom(1, 92, -2, (2, 3, 2, 2, 1))
        petals.update({(-6, 87, -2), (-6, 86, -2), (-2, 87, 4), (5, 87, 2)})
        lanterns = [(-2, 85, 0)]
    else:
        # Two distinct crowns. Keep the notch open all the way to the fork.
        branch((-1, 84, 0), (-1, 85, 0), (-3, 85, 0), (-3, 87, 0), (-3, 87, -1), (-4, 87, -1), (-4, 90, -1))
        branch((-3, 86, 0), (-3, 86, 2), (-5, 86, 2), (-5, 88, 2))
        branch((-4, 88, -1), (-4, 88, -3), (-5, 88, -3))
        branch((1, 84, 0), (1, 86, 0), (3, 86, 0), (3, 86, 1), (4, 86, 1), (4, 89, 1), (5, 89, 1), (5, 90, 1))
        branch((3, 86, 0), (3, 87, 0), (3, 87, -2), (5, 87, -2), (5, 88, -2))
        branch((4, 87, 1), (4, 87, 3), (4, 88, 3))
        blossom(-5, 87, 2, (1, 2, 2, 1), 1)
        blossom(-5, 88, -2, (2, 3, 2, 1), 2)
        blossom(-4, 89, 0, (2, 3, 3, 2, 1), 3)
        blossom(5, 87, -2, (1, 2, 2, 1), 3)
        blossom(4, 87, 3, (1, 2, 2, 1))
        blossom(4, 88, 1, (2, 3, 3, 2, 1), 1)
        petals.update({(-6, 87, 3), (-6, 86, 3), (6, 87, -3), (4, 87, 4)})
        lanterns = [(-4, 85, 2), (4, 86, -2)]

    for (x, y, z), axis in wood.items():
        put(x, y, origin + z, "cherry_log" if axis == "y" else "cherry_wood", axis=axis)
    for x, y, z in sorted(petals - wood.keys()):
        put(x, y, origin + z, "cherry_leaves", persistent="true", distance="7", waterlogged="false")
    for x, y, z in lanterns:
        put(x, y, origin + z, "lantern", hanging="true", waterlogged="false")


# Read the inscription from the plaza. A broken turquoise arc faces west,
# a vermilion bolt faces east. Both fit the same central post and five-wide cap.
_WEST = (
    "    m",
    "m btd",
    "tddtt",
    "dtCCd",
    "dC*td",
    "tCtdt",
    " dCC ",
)
_EAST = (
    "    m",
    "tmb t",
    "dttdd",
    "dtCCd",
    "td*Ct",
    "dCCtd",
    " tCd ",
)


def _stele(put, side, rows):
    x = 17 * side
    stone = {
        "t": "polished_tuff",
        "b": "cracked_deepslate_bricks",
        "d": "deepslate_bricks",
        "m": "mossy_stone_bricks",
        "C": "waxed_oxidized_cut_copper" if side < 0 else "red_terracotta",
        "*": "sea_lantern" if side < 0 else "ochre_froglight",
    }
    put(x, 82, 0, "polished_deepslate")
    put(x, 83, 0, "chiseled_tuff_bricks")
    for dx in (-1, 0, 1):
        put(x + dx, 84, 0, "waxed_exposed_cut_copper" if dx else "deepslate_tiles")
    for y, row in enumerate(reversed(rows), 85):
        for offset, key in enumerate(row, -2):
            if key != " ":
                put(x, y, side * offset, stone[key])
    # Corbels and copper bindings on the narrower edges of the broken slab.
    for dx in (-1, 1):
        put(x + dx, 85, 0, "chiseled_tuff")
        for z in (-1, 1):
            put(x + dx, 85, z, "polished_tuff_slab", type="bottom", waterlogged="false")
        put(x + dx, 86, 0, "waxed_cut_copper_slab", type="bottom", waterlogged="false")
    put(x, 91, -1, "mossy_stone_brick_slab", type="bottom", waterlogged="false")


def build(get, put):
    """Replace just the four stock trees, leaving all stone rims and beds intact."""
    for x, z in ((0, -17), (0, 17), (-17, 0), (17, 0)):
        for y in range(82, 89):
            for dx in range(-4, 5):
                for dz in range(-4, 5):
                    if get(x + dx, y, z + dz) in ("cherry_log", "cherry_leaves"):
                        put(x + dx, y, z + dz, "air")
    _tree(put, north=True)
    _tree(put, north=False)
    _stele(put, -1, _WEST)
    _stele(put, 1, _EAST)
