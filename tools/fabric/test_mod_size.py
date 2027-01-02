"""Offline unit tests for tools/fabric/mod_size.py."""
from __future__ import annotations

import io
import json
from pathlib import Path
import struct
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import mod_size


class ModSizePolicyTests(unittest.TestCase):
    def setUp(self) -> None:
        self.policy = mod_size.load_policy()

    def test_rule_selection_matches_expected_buckets(self) -> None:
        self.assertEqual(mod_size.select_png_rule("gui/lobby/mode_3v3.png", self.policy)["name"], "lobby_mode_cards")
        self.assertEqual(mod_size.select_png_rule("gui/astral/title.png", self.policy)["name"], "astral_scenes")
        self.assertEqual(
            mod_size.select_png_rule("gui/sprites/skill_icons/generated/shuo/foo.png", self.policy)["name"],
            "skill_icons",
        )
        self.assertEqual(mod_size.select_png_rule("environment/sky_helios.png", self.policy)["mode"], "lossless")
        self.assertEqual(mod_size.select_png_rule("block/spirit_core.png", self.policy)["mode"], "lossless")

    def test_jar_audit_detects_stray_and_duplicates(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / "sample.jar"
            with zipfile.ZipFile(jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
                zf.writestr("assets/myriad/models/blockbench/foo.spec.json", "{}")
                zf.writestr("assets/myriad/textures/a.png", b"same-bytes-1234567890")
                zf.writestr("assets/myriad/textures/b.png", b"same-bytes-1234567890")
                zf.writestr("com/myriad/Myriad.class", b"\xca\xfe\xba\xbe" * 16)
            report = mod_size.audit_jar(jar)
            self.assertEqual(report["entry_count"], 4)
            self.assertEqual(report["stray_source_entries"], ["assets/myriad/models/blockbench/foo.spec.json"])
            self.assertGreater(report["duplicate_wasted_bytes"], 0)

    def test_png_ancillary_and_ihdr_parsing(self) -> None:
        import zlib

        def chunk(ctype: bytes, data: bytes) -> bytes:
            return struct.pack(">I", len(data)) + ctype + data + struct.pack(">I", zlib.crc32(ctype + data) & 0xFFFFFFFF)

        png = (
            b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0))
            + chunk(b"caBX", b"metadata-payload")
            + chunk(b"IDAT", zlib.compress(b"\x00\x01\x02\x03\x04\x05\x06\x00\x07\x08\x09\x0a\x0b\x0c"))
            + chunk(b"IEND", b"")
        )
        self.assertEqual(mod_size.png_ihdr_color_type(png), 2)
        total, by_type = mod_size.png_ancillary_stats(png)
        self.assertEqual(total, len(b"metadata-payload") + 12)
        self.assertEqual(by_type, {"caBX": len(b"metadata-payload") + 12})


class ModSizeOptimizerTests(unittest.TestCase):
    def setUp(self) -> None:
        try:
            import imagequant  # noqa: F401
            import oxipng  # noqa: F401
            from PIL import Image  # noqa: F401
        except ImportError:
            self.skipTest("Run via `uv run --with ...` to exercise imagequant/oxipng tests")
        self.policy = mod_size.load_policy()

    def test_opaque_rgba_converts_to_opaque_and_preserves_rgb_channels(self) -> None:
        from PIL import Image

        im = Image.new("RGBA", (64, 64), (40, 120, 200, 255))
        buf = io.BytesIO()
        im.save(buf, format="PNG")
        rule = {"name": "test_lossless", "mode": "lossless"}
        out, meta = mod_size.optimize_png_bytes(buf.getvalue(), rule, self.policy, oxipng_level=2)
        self.assertNotIn(mod_size.png_ihdr_color_type(out), (0, 4, 6))
        self.assertEqual(meta["action"], "lossless")

        keep_rule = {"name": "test_vfx_keep", "mode": "lossless", "preserve_alpha_channel": True}
        out_keep, _ = mod_size.optimize_png_bytes(buf.getvalue(), keep_rule, self.policy, oxipng_level=2)
        self.assertTrue(mod_size.png_has_alpha_chunk(out_keep))

    def test_alpha_bleed_protection_blocks_png8_on_bright_zero_alpha_edges(self) -> None:
        from PIL import Image

        im = Image.new("RGBA", (128, 128), (255, 220, 120, 0))
        for y in range(24, 104):
            for x in range(24, 104):
                im.putpixel((x, y), ((x * 2) % 256, (y * 2) % 256, (x + y) % 256, 200))
        buf = io.BytesIO()
        im.save(buf, format="PNG")
        rule = {
            "name": "test_vfx",
            "mode": "png8",
            "dither": 0.5,
            "min_psnr": 20.0,
            "min_ssim": 0.8,
            "protect_alpha_bleed": True,
            "min_size_bytes": 0,
        }
        _, meta = mod_size.optimize_png_bytes(buf.getvalue(), rule, self.policy, oxipng_level=2)
        self.assertTrue((meta["skip_reason"] or "").startswith("alpha_bleed_protected"))
        self.assertNotEqual(meta["action"], "png8")

    def test_png8_is_idempotent_on_indexed_input(self) -> None:
        import random
        from PIL import Image

        rng = random.Random(42)
        im = Image.new("RGB", (128, 128))
        for y in range(128):
            for x in range(128):
                base_r = 40 + (x * 120) // 128 + rng.randint(-12, 12)
                base_g = 60 + (y * 120) // 128 + rng.randint(-12, 12)
                base_b = 110 + ((x + y) * 60) // 256 + rng.randint(-12, 12)
                im.putpixel((x, y), (max(0, min(255, base_r)), max(0, min(255, base_g)), max(0, min(255, base_b))))
        buf = io.BytesIO()
        im.save(buf, format="PNG")
        rule = {
            "name": "test_png8",
            "mode": "png8",
            "dither": 0.5,
            "min_psnr": 30.0,
            "min_ssim": 0.9,
            "min_size_bytes": 0,
        }
        first, m1 = mod_size.optimize_png_bytes(buf.getvalue(), rule, self.policy, oxipng_level=2)
        self.assertEqual(m1["action"], "png8")
        second, m2 = mod_size.optimize_png_bytes(first, rule, self.policy, oxipng_level=2)
        self.assertEqual(m2["skip_reason"], "already_indexed")
        self.assertEqual(first, second)


if __name__ == "__main__":
    unittest.main()
