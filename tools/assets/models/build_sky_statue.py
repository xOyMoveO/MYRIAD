"""Awakened Celestial Titan Statue (sky-arch-006) for Strong Sky City (Awakening of the Gods).
Distinct silhouette from the Warden: crowned robed arbiter colossus rising from a floating plinth,
bearing a Celestial Astrolabe Scepter and Equilibrium Scale beneath a sunburst diadem and twin halo."""
from math import cos, sin, pi
from build_cloudforge import Sculpt, ROOT
from build_sky_warden import enamel

SOURCE = ROOT / "art_source/realms/skycity/arch/sky-arch-006"


def statue():
    m = Sculpt("sky_colossus_statue", 32, 3, duration=60, hit=40)
    b = m.box

    # Stepped floating stone plinth & nadir levitation crystal
    root = b("plinth", (0, 12, 0), (22, 6, 18), "slate")
    b("plinth_upper", (0, 16, 0), (19, 3, 15), "ivory", root)
    b("plinth_trim", (0, 18, 0), (20.5, 1.5, 16.5), "brass", root)
    b("plinth_keel", (0, 7, 0), (14, 5, 12), "teal", root)
    b("plinth_tip", (0, 3, 0), (8, 4, 8), "slate", root)
    b("plinth_gem", (0, 0, 0), (4, 4, 4), "light", root, tilt=45)
    for sx in (-1, 1):
        for sz in (-1, 1):
            tag = ("w" if sx < 0 else "e") + ("n" if sz < 0 else "s")
            b("corner_" + tag, (sx * 10, 15, sz * 8), (3, 7, 3), "brass", root)
            b("beacon_" + tag, (sx * 10, 19.5, sz * 8), (2.2, 2.2, 2.2), "light", root, tilt=45)

    # Tall draped marble body & gilded breastplate
    torso = b("torso", (0, 31, 0), (15, 25, 11), "ivory", root, (0, 19, 0))
    b("robe_hem", (0, 21, 0), (18, 5, 13), "pearl", torso)
    b("robe_gold", (0, 19.5, -1), (18.6, 1.5, 13.6), "brass", torso)
    b("sash", (0, 30, -5.6), (5, 22, 1.6), "teal", torso)
    b("sash_edge", (0, 30, -6.2), (2.2, 20, 1.2), "gold", torso)
    b("chest", (0, 39, -1), (18, 10, 12), "ivory", torso)
    b("mantle", (0, 44.5, 0), (20, 3, 13), "brass", torso)
    b("chest_seal", (0, 39, -7.2), (7, 7, 1.8), "brass", torso, tilt=45)
    b("chest_core", (0, 39, -8.3), (4.5, 4.5, 1.2), "light", torso, tilt=45)
    b("belt", (0, 28, 0), (17, 3, 12.5), "brass", torso)
    b("belt_jewel", (0, 28, -6.8), (3.5, 3.5, 1.5), "patina", torso, tilt=45)

    # Crowned Arbiter Head with twin radiant eyes & 7-ray sunburst diadem
    head = b("head", (0, 51, -1), (10, 10, 10), "pearl", torso, (0, 46, -1))
    b("mask", (0, 51, -6.2), (8.5, 7.5, 1.6), "ivory", head)
    b("brow", (0, 55.2, -6.4), (9.5, 1.8, 2.2), "brass", head)
    for sx, side in ((-1, "L"), (1, "R")):
        b("eye_" + side, (sx * 2.4, 52.2, -7.2), (2.1, 1.3, 1.0), "light", head)
        b("cheek_guard_" + side, (sx * 5.2, 50, -1), (2.2, 8, 8.5), "slate", head)
        b("ear_fin_" + side, (sx * 6.5, 53, 0), (1.8, 7, 4), "gold", head, tilt=-sx * 22.5)
    diadem = b("diadem", (0, 57, -1), (11, 2.5, 9), "gold", head, (0, 56, -1))
    for i, angle in enumerate((-60, -40, -20, 0, 20, 40, 60)):
        rad = angle * pi / 180
        length = 11 if angle == 0 else 9 if abs(angle) == 20 else 7 if abs(angle) == 40 else 5.5
        rx = (2.8 + length * 0.45) * sin(rad)
        ry = 57.5 + (1.8 + length * 0.45) * cos(rad)
        b(f"ray_{i}", (rx, ry, -1.5), (1.6, length, 1.6), "gold" if i % 2 == 0 else "brass", diadem, tilt=-angle)
        if angle == 0:
            b("ray_crown_gem", (rx, ry + 5.6, -2.0), (2.4, 2.4, 1.8), "light", diadem, tilt=45)
    # Sculpted rear mantle folds for a regal 360-degree silhouette
    b("cloak_back", (0, 32, 6.2), (14, 23, 2.6), "slate", torso)
    b("cloak_spine", (0, 34, 7.6), (4.5, 20, 1.6), "brass", torso)
    b("cloak_gem", (0, 41, 8.6), (3.4, 3.4, 1.2), "patina", torso, tilt=45)

    # Dorsal Twin Celestial Astrolabe Halo
    halo = b("halo_hub", (0, 45, 9), (4, 4, 2), "light", torso, (0, 45, 9), 45)
    for ring_idx, (radius, mat, z_off) in enumerate(((19, "gold", 9), (14, "patina", 11.5))):
        n = 16
        for j in range(n):
            a = j * 2 * pi / n
            x = radius * sin(a)
            y = 45 + radius * cos(a)
            tilt = (-(j * 22.5) + 45) % 90 - 45
            sz = [radius * 0.36, 1.35, 1.6]
            if (j % 8) in (3, 4, 5, 6):
                sz[0], sz[1] = sz[1], sz[0]
            b(f"halo_{ring_idx}_{j}", (x, y, z_off), sz, mat, halo, tilt=tilt)
            if ring_idx == 0 and j % 4 == 0:
                b(f"halo_star_{j}", (x, y, z_off - 0.8), (3.2, 3.2, 1.8), "light", halo, tilt=45)

    # Layered Winged Shoulder Pauldrons
    for sx, side in ((-1, "L"), (1, "R")):
        b("pauldron_" + side, (sx * 12, 43, 0), (8, 6, 11), "slate", torso, tilt=sx * 22.5)
        b("pauldron_cap_" + side, (sx * 14, 46, 0), (9, 2.5, 12), "brass", torso, tilt=sx * 22.5)
        b("pauldron_gem_" + side, (sx * 13, 43, -5.8), (3, 3, 1.5), "light", torso, tilt=45)

    # Right Arm holding the Towering Celestial Astrolabe Scepter
    r_arm = b("right_arm", (15, 34, -2), (6, 14, 6), "ivory", torso, (13, 41, -1))
    b("right_cuff", (15, 29, -4), (7, 3, 7), "brass", r_arm)
    b("right_hand", (15, 26, -7), (5.5, 5.5, 6), "pearl", r_arm)
    scepter = b("scepter_shaft", (15, 36, -10), (2.2, 44, 2.2), "brass", r_arm, (15, 26, -10))
    b("scepter_butt", (15, 14, -10), (3.2, 4, 3.2), "slate", scepter)
    b("scepter_collar", (15, 55, -10), (5, 3, 5), "gold", scepter)
    b("scepter_ring_l", (11.5, 60, -10), (1.6, 8, 2), "gold", scepter, tilt=-22.5)
    b("scepter_ring_r", (18.5, 60, -10), (1.6, 8, 2), "gold", scepter, tilt=22.5)
    b("scepter_crown", (15, 64.5, -10), (6, 2, 2.2), "gold", scepter)
    b("scepter_orb", (15, 60, -10), (4.8, 4.8, 4.8), "light", scepter, tilt=45)
    b("scepter_tip", (15, 68, -10), (2.5, 5, 2.5), "patina", scepter)

    # Left Arm holding the Golden Equilibrium Scale Disc (clear of plinth corner)
    l_arm = b("left_arm", (-15.5, 35.5, -2), (6, 13, 6), "ivory", torso, (-13, 41, -1))
    b("left_cuff", (-15.5, 31, -4.5), (7, 3, 7), "brass", l_arm)
    b("left_hand", (-15.5, 29, -7.5), (5.5, 5.5, 6), "pearl", l_arm)
    scale = b("scale_bar", (-16.5, 31.5, -11.5), (13, 1.8, 2.2), "gold", l_arm, (-16.5, 31.5, -11.5))
    b("scale_pivot", (-16.5, 33, -11.5), (3, 3.5, 3), "brass", scale)
    for sx, side in ((-1, "A"), (1, "B")):
        px = -16.5 + sx * 5.5
        b("scale_chain_" + side, (px, 28, -11.5), (1.0, 6, 1.0), "brass", scale)
        b("scale_pan_" + side, (px, 24.5, -11.5), (4.8, 1.6, 4.8), "teal", scale)
        b("scale_glow_" + side, (px, 26, -11.5), (2.2, 2.2, 2.2), "light", scale, tilt=45)

    # Animations: majestic slow levitation in idle/move, raised scepter decree & spinning halo in attack
    m.beat(root, 1, 1.2, "position")
    m.beat(halo, 2, 10)
    m.beat(head, 1, 4)
    m.beat(r_arm, 0, 5)
    m.beat(l_arm, 0, -5)
    m.beat(scale, 2, 8)

    m.strike(halo, 2, -25, 135)
    m.strike(r_arm, 0, -48, -12)
    m.strike(l_arm, 0, -28, 14)
    m.strike(head, 0, -14, 8)
    m.strike(root, 1, 2.6, 0.4, "position")
    m.pose(diadem, "scale", 1, 1.12, 1.22, 1.08, 1)

    SOURCE.mkdir(parents=True, exist_ok=True)
    preview_dir = ROOT / "build/cloudforge"
    preview_dir.mkdir(parents=True, exist_ok=True)
    m.write(source=SOURCE, painter=enamel, style="enamel")
    for view in ("isometric", "front", "side"):
        (SOURCE / f"{view}.png").write_bytes((preview_dir / f"{m.name}-{view}.png").read_bytes())


if __name__ == "__main__":
    statue()
