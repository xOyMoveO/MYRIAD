#!/usr/bin/env python
"""Generate upgraded high-craft Xianxia UI skins matching MYRIAD's modern lobby/draft/HUD style:
1. src/main/resources/assets/myriad/textures/gui/sprites/xianxia/tab_panel.png (512x256, 2x 9-slice border=24 logical / 48px physical)
   - Fixes historical inverted faction polarity: LEFT = Guardian Cyan (#28E5F6/#59C7FF), RIGHT = Destruction Crimson (#F7342C/#FF625C)
   - Clean 45-degree chamfered corners with soft alpha drop shadow (no opaque black outer rectangle)
   - Rich antique bronze-gold double frame (#71492C -> #B69868 -> #F5D79D), compact <=38px corner fretwork clearing portraits/titles
   - Clean uniform dark-teal center (#0B1B23 a=238) that stretches smoothly under stretch_inner=true
2. src/main/resources/assets/myriad/textures/gui/combat_chat.png (192x72, 3-slice UV contract for CombatChat.java)
   - Aligns directly with combat_hud.png (#101718 contour, #202B2E fill, #617975/#84CCAD jade bevel, #D0B592/#F5D79D chamfer corner pins)
   - Uses crisp 2px border strokes so 32->22 vertical downscaling stays clean without 1px flicker
   - Fixes vertical/horizontal border ordering seam bug and gives unmistakable focused rim glow
"""
from __future__ import annotations

import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "src/main/resources/assets/myriad/textures/gui"


def _lerp(c1: tuple[int, ...], c2: tuple[int, ...], t: float) -> tuple[int, ...]:
    t = max(0.0, min(1.0, t))
    return tuple(int(round(a + (b - a) * t)) for a, b in zip(c1, c2))


def generate_tab_panel() -> None:
    w, h = 512, 256
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()

    # Chamfered silhouette with 6px outer soft-shadow margin so corners float cleanly
    # Outer frame inset = 4px (leaving 4px soft shadow on all 4 sides), 14px 45-deg chamfer
    margin = 4
    chamfer = 14

    def signed_dist(x: int, y: int) -> float:
        """Exact signed distance inside the chamfered octagon (negative outside, 0 at edge, positive inside)."""
        dx = min(x - margin, (w - 1 - margin) - x)
        dy = min(y - margin, (h - 1 - margin) - y)
        diag = (dx + dy - chamfer) / math.sqrt(2.0)
        if dx >= 0 and dy >= 0:
            return min(float(dx), float(dy), diag)
        ox = max(0, -dx)
        oy = max(0, -dy)
        box_out = -math.hypot(ox, oy)
        # Ensure corners outside the 45-degree chamfer follow the diagonal rather than a square shadow ghost
        return min(box_out, diag)

    for y in range(h):
        for x in range(w):
            sd = signed_dist(x, y)
            if sd < -4.0:
                continue
            if sd < 0.0:
                # Soft dark-teal ambient drop shadow outside chamfered frame
                a = int(round(115 * max(0.0, 1.0 + sd / 4.0) ** 1.6))
                px[x, y] = (4, 10, 14, a)
                continue

            # Faction polarity: LEFT = Guardian Cyan (#28E5F6 / #59C7FF), RIGHT = Destruction Crimson (#F7342C / #FF625C)
            # Smooth neutral antique-gold blend near the center so stretching never shifts color abruptly!
            side_is_left = x < w // 2
            # Only tint corners/outermost 44px on left & right (inside border=48px 9-slice region!)
            dist_lr = min(x, w - 1 - x)
            dist_tb = min(y, h - 1 - y)
            corner_proximity = max(0.0, 1.0 - math.hypot(dist_lr / 42.0, dist_tb / 42.0))
            edge_side_tint = max(0.0, 1.0 - dist_lr / 46.0)
            faction_color = (72, 206, 245) if side_is_left else (240, 88, 76)
            faction_deep = (20, 74, 96) if side_is_left else (96, 32, 32)

            # Smooth continuous metallic gold rim (uniform mid-gold across stretchable y=48..208!)
            v_frac = y / (h - 1.0)
            top_lift = max(0.0, 1.0 - y / 44.0)
            bot_shade = max(0.0, (y - (h - 45.0)) / 44.0)
            gold_dark = (84, 58, 30)
            gold_mid = (186, 154, 102)
            gold_hi = (245, 215, 157)
            gold_col = _lerp(gold_mid, gold_hi, top_lift * 0.72)
            gold_col = _lerp(gold_col, (152, 122, 76), bot_shade * 0.55)

            if sd < 2.0:
                # Crisp 2px outer obsidian-bronze contour
                col = (14, 22, 25, 252)
            elif sd < 5.0:
                # 3px main antique champagne-gold outer molding (continuous smooth gradient, zero y=128 seam!)
                t_bevel = (sd - 2.0) / 3.0
                outer_rim = _lerp(gold_col, gold_hi, 0.35 * (1.0 - bot_shade))
                c = _lerp(outer_rim, gold_col, t_bevel)
                if corner_proximity > 0.15:
                    c = _lerp(c, faction_color, corner_proximity * 0.22)
                col = (*c, 255)
            elif sd < 7.5:
                # 2.5px recessed dark groove
                c = _lerp((10, 22, 26), faction_deep, edge_side_tint * 0.45)
                col = (*c, 252)
            elif sd < 9.5:
                # 2px inner sage-jade / antique-gold hairline bevel
                base_inner = (102, 134, 128)
                c = _lerp(base_inner, gold_mid, 0.45)
                if edge_side_tint > 0.05:
                    c = _lerp(c, faction_color, edge_side_tint * 0.35)
                col = (*c, 250)
            else:
                # Interior fill: clean, smooth, stretch-safe dark Xianxia slate-teal with subtle top-to-bottom depth
                # Keep horizontal middle (48..464) horizontally uniform so stretch_inner=true has ZERO banding!
                interior_top = (14, 34, 42)
                interior_mid = (10, 26, 34)
                interior_bot = (8, 20, 27)
                if v_frac < 0.45:
                    base = _lerp(interior_top, interior_mid, v_frac / 0.45)
                else:
                    base = _lerp(interior_mid, interior_bot, (v_frac - 0.45) / 0.55)

                # Subtle inner vignette shadow right inside the border (only within 48px border zone)
                inner_ao = max(0.0, 1.0 - (sd - 9.5) / 10.0)
                base = _lerp(base, (5, 12, 16), inner_ao * 0.45)

                # Subtle faction aura wash strictly confined inside left/right 46px 9-slice margin
                if edge_side_tint > 0.0:
                    base = _lerp(base, faction_deep, (edge_side_tint ** 1.6) * 0.42)

                # Compact ornate Xianxia L-corner fretwork & inlaid faction jewel (strictly inside 36px of edge!)
                dx = min(x - margin, (w - 1 - margin) - x)
                dy = min(y - margin, (h - 1 - margin) - y)
                if dx <= 34 and dy <= 34:
                    # Stepped outer bronze corner L-bracket
                    on_arm_h = (12 <= dy <= 14 and 12 <= dx <= 32)
                    on_arm_v = (12 <= dx <= 14 and 12 <= dy <= 32)
                    on_hook_h = (18 <= dy <= 19 and 18 <= dx <= 26)
                    on_hook_v = (18 <= dx <= 19 and 18 <= dy <= 26)
                    if on_arm_h or on_arm_v:
                        base = _lerp(gold_mid, gold_hi, 0.55)
                    elif on_hook_h or on_hook_v:
                        base = _lerp(gold_dark, gold_mid, 0.65)
                    # Faceted diamond faction jewel nested in chamfer notch (dx, dy around 15..20)
                    jd = abs(dx - 16.0) + abs(dy - 16.0)
                    if jd <= 4.2:
                        if jd <= 1.8:
                            base = _lerp(faction_color, (245, 252, 255), 0.55)
                        elif jd <= 3.2:
                            base = faction_color
                        else:
                            base = gold_hi

                col = (*base, 240)

            px[x, y] = col

    out = ASSETS / "sprites/xianxia/tab_panel.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out, format="PNG", optimize=True)
    print(f"Generated {out.relative_to(ROOT)} ({w}x{h})")


def generate_combat_chat() -> None:
    """192x72 3-slice chat input bar matching combat_hud.png.
    Unfocused strip: v = 0..31 (32px tall)
    Blank gap:       v = 32..39 (8px transparent)
    Focused strip:   v = 40..71 (32px tall)
    Caps:            u = 0..5 (left 6px), u = 6..185 (middle 180px), u = 186..191 (right 6px)
    """
    w, h = 192, 72
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()

    def draw_strip(v0: int, focused: bool) -> None:
        sh = 32
        chamfer = 4  # clean 4px chamfer well inside 6px caps
        outer_dark = (14, 22, 24)
        if focused:
            bevel_top = (165, 229, 214)   # LobbyTheme.JADE / bright mint
            bevel_side = (132, 204, 173)  # combat_hud ready mint
            bevel_bot = (84, 146, 132)
            fill_top = (34, 48, 52)
            fill_bot = (24, 36, 40)
            fill_alpha = 246
            rivet_hi = (248, 224, 166)    # bright champagne gold
            rivet_lo = (196, 158, 96)
        else:
            bevel_top = (97, 121, 117)    # combat_hud sage-jade bevel #617975
            bevel_side = (78, 102, 100)
            bevel_bot = (54, 74, 76)
            fill_top = (28, 39, 43)       # matches combat_hud #202B2E family
            fill_bot = (19, 28, 32)
            fill_alpha = 236
            rivet_hi = (208, 181, 146)    # combat_hud champagne rivet #D0B592
            rivet_lo = (132, 110, 78)

        for ly in range(sh):
            y = v0 + ly
            for x in range(w):
                dx = min(x, w - 1 - x)
                dy = min(ly, sh - 1 - ly)
                # 45-degree chamfer cut at corners (strictly symmetrical horizontal & vertical!)
                if dx + dy < chamfer - 1:
                    continue
                # Chamfer anti-aliased outer pixel
                if dx + dy == chamfer - 1:
                    px[x, y] = (*outer_dark, 180)
                    continue

                # Uniform edge depth from ALL 4 edges + chamfer diagonal -> ZERO corner seam inversion!
                dist_edge = min(dx, dy)
                dist_diag = dx + dy - chamfer

                if dist_edge < 2 or dist_diag < 2:
                    # 2px outer obsidian contour (#101718 family, survives 32->22 scaling crisply!)
                    px[x, y] = (*outer_dark, 250)
                elif dist_edge < 4 or dist_diag < 4:
                    # 2px inner jade bevel (same order on both horizontal & vertical edges!)
                    if ly < 4:
                        c = bevel_top
                    elif ly >= sh - 4:
                        c = bevel_bot
                    else:
                        c = bevel_side
                    # Corner chamfer gold rivet pins strictly inside the 6px cap (dx in 2..4, dy in 2..4)
                    if dx <= 4 and dy <= 4:
                        c = rivet_hi if (dx + dy <= 6) else rivet_lo
                    px[x, y] = (*c, 252)
                else:
                    # Interior fill (horizontally uniform across u=6..185 so 3-slice stretch is spotless)
                    t = (ly - 4) / max(1.0, (sh - 9.0))
                    base = _lerp(fill_top, fill_bot, t)
                    # Crisp 1px inner top sheen when focused, subtle inner shadow otherwise
                    if ly == 4:
                        base = _lerp(base, bevel_top if focused else outer_dark, 0.28 if focused else 0.32)
                    elif ly == sh - 5:
                        base = _lerp(base, outer_dark, 0.30)
                    # Subtle bronze accent dot tucked inside each end-cap (u=4..5 / 186..187, centered vertically)
                    if dx == 4 and 13 <= ly <= 18:
                        base = _lerp(base, rivet_hi if focused else rivet_lo, 0.55)
                    px[x, y] = (*base, fill_alpha)

    draw_strip(0, focused=False)
    draw_strip(40, focused=True)

    out = ASSETS / "combat_chat.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out, format="PNG", optimize=True)
    print(f"Generated {out.relative_to(ROOT)} ({w}x{h})")


def main() -> int:
    generate_tab_panel()
    generate_combat_chat()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
