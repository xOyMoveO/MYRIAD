package com.myriad.game.hero.casters;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.hanze.FrostFlipbook;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import javax.imageio.ImageIO;

import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Packaged HD 4x2 frost flipbook pixels, alpha gutters, UV cells, continuous cross-packet phases & one-shot stages. */
public final class HanzeFlipbookChecks {
    private HanzeFlipbookChecks() {}

    public static void verify(GameTestHelper h) {
        String[] names = {"stream", "ring", "fissure", "impact", "veil", "aurora", "motes"};
        try {
            for (String name : names) {
                try (var stream = HanzeFlipbookChecks.class.getResourceAsStream(
                        "/assets/myriad/textures/vfx/hanze_anim_" + name + ".png")) {
                    h.assertTrue(stream != null, "Hanze animated atlas is packaged: " + name);
                    var image = ImageIO.read(stream);
                    var hashes = new HashSet<Integer>();
                    int cellH = name.equals("stream") ? 192 : 384;
                    h.assertTrue(image.getWidth() == 1536 && image.getHeight() == cellH * 2 && image.getColorModel().hasAlpha(),
                            "Hanze 4x2 RGBA atlas: " + name);
                    for (int i = 0; i < 8; i++) {
                        int[] pixels = image.getRGB((i % 4) * 384, (i / 4) * cellH, 384, cellH, null, 0, 384);
                        int occupied = 0;
                        hashes.add(Arrays.hashCode(pixels));
                        for (int y = 0; y < cellH; y++) {
                            for (int x = 0; x < 384; x++) {
                                int alpha = pixels[y * 384 + x] >>> 24;
                                if (alpha > 0) occupied++;
                                if (x < 12 || y < 12 || x >= 372 || y >= cellH - 12) {
                                    h.assertTrue(alpha == 0, "No clipped glow or cell bleed: " + name + "/" + i);
                                }
                            }
                        }
                        h.assertTrue(occupied > 0, "Every Hanze flipbook frame contains artwork: " + name + "/" + i);
                    }
                    h.assertTrue(hashes.size() == 8, "Eight unique painted frames per atlas: " + name);
                }
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }

        int[] loops = {HANZE_ANIM_STREAM, HANZE_ANIM_RING, HANZE_ANIM_FISSURE,
                HANZE_ANIM_VEIL, HANZE_ANIM_AURORA, HANZE_ANIM_MOTES};
        for (int material : loops) {
            double step = FrostFlipbook.ticksPerFrame(material);
            var visited = new HashSet<Integer>();
            for (int frame = 0; frame < 8; frame++) {
                var c = FrostFlipbook.loop(material, 0, (float) (frame * step + .01), 0);
                visited.add(c.frame());
                h.assertTrue(c.frame() == frame, "Loop visits all 8 frames in order");
                h.assertTrue(c.u1() - c.u0() == .25f && c.v1() - c.v0() == .5f, "Samples one 4x2 cell");
                h.assertTrue(FrostFlipbook.loop(material, 0, (float) (frame * step + step * 8 + .01), 0).equals(c),
                        "Exact wrap without skipping frames");
            }
            var wrap = FrostFlipbook.sample(material, 0, (float) (step * 7.5), 0);
            h.assertTrue(wrap.current().frame() == 7 && wrap.next().frame() == 0 && Math.abs(wrap.mix() - .5) < 1e-5,
                    "Loop blends smoothly across frame 7->0 seam");
            h.assertTrue(visited.size() == 8, "No frozen frost material");
            for (long time : new long[]{0, 11, 23, 79, 240, 1_000_000_003L, Long.MAX_VALUE - 100}) {
                h.assertTrue(FrostFlipbook.sample(material, time, 1.25f, 2)
                                .equals(FrostFlipbook.sample(material, time + 1, .25f, 2)),
                        "Renewed short packets share continuous world phase even in late worlds");
                h.assertTrue(FrostFlipbook.loop(material, time, .25f, 0).frame()
                                != FrostFlipbook.loop(material, time, .25f, 3).frame(),
                        "Crossed layers maintain independent phase offsets");
            }
        }

        for (int frame = 0; frame < 8; frame++) {
            h.assertTrue(FrostFlipbook.burst((frame + .1) / 8.0).frame() == frame,
                    "One-shot impact preserves ignition->bloom->shatter->fade order");
        }
        h.assertTrue(FrostFlipbook.burst(-1).frame() == 0 && FrostFlipbook.burst(1).frame() == 7
                        && FrostFlipbook.burst(2).frame() == 7,
                "One-shot impact clamps instead of looping back to ignition");
        h.assertTrue(FrostFlipbook.impact(.99).mix() == 0.0, "Terminal impact never blends back to frame 0");

        // Actual runtime cross-packet continuity on renewed shield, field, and flight packets.
        var from = Vec3.ZERO;
        var to = new Vec3(0, 0, 1.5);
        for (var check : new int[][]{
                {AbilityVfxGeometry.SHIELD, 3, HANZE_ANIM_VEIL},
                {AbilityVfxGeometry.SHIELD, 3, HANZE_ANIM_RING},
                {AbilityVfxGeometry.SHIELD, 3, HANZE_ANIM_AURORA},
                {AbilityVfxGeometry.FLIGHT, 5, HANZE_ANIM_STREAM},
                {AbilityVfxGeometry.CHARGE, 4, HANZE_ANIM_FISSURE},
                {AbilityVfxGeometry.CHARGE, 4, HANZE_ANIM_MOTES}
        }) {
            var p = new AbilityVfxPayload(1, -1, 6, check[1], check[0], from, to, 1.2f, 0, 8, 239, false, 1);
            var q = new AbilityVfxPayload(1, -1, 6, check[1], check[0], from, to, 1.2f, 0, 8, 240, false, 1);
            var a = uv(AbilityVfxGeometry.build(p, 1.25f, false), check[2]);
            var b = uv(AbilityVfxGeometry.build(q, .25f, false), check[2]);
            h.assertTrue(!a.isEmpty() && a.equals(b),
                    "Runtime Hanze composition continues exact UV phase across the 240-tick seam: mat=" + check[2]);
        }

        // Actual one-shot burst renderer uses local progress, never global world loop.
        for (int i = 0; i < 8; i++) {
            var burst = new AbilityVfxPayload(1, -1, 6, 4, AbilityVfxGeometry.BURST, from, to, 2.0f, 360, 8, 100, false);
            var mesh = AbilityVfxGeometry.build(burst, i + .1f, false);
            var hit = mesh.stream().filter(q -> q.material() == HANZE_ANIM_IMPACT).findFirst().orElseThrow();
            var c = FrostFlipbook.burst((i + .1) / 8.0);
            h.assertTrue(hit.startU() == c.u0() && hit.startV() == c.v0(),
                    "Hanze burst impact maps local lifetime progress to authored frame " + i);
        }

        System.out.println("[MYRIAD-HANZE-FLIPBOOK] PASS: 7 atlases / 56 unique HD frames, 12px+ alpha gutters, 6 loop rates, one-shot stages, cross-packet continuity");
    }

    private static List<String> uv(List<AbilityVfxGeometry.Quad> mesh, int material) {
        return mesh.stream().filter(q -> q.material() == material)
                .map(q -> q.startU() + "," + q.startV() + "," + q.endU() + "," + q.endV()).toList();
    }
}
