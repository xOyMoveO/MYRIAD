package com.myriad.client;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Objective asset, option, and skill-coupled dynamic geometry checks for Chixiao/Tianxing/Lingyuan/Hanze garbs. */
public final class HeroGarbChecks {
    private HeroGarbChecks() {}

    public static void verify(ClientAssertions h) {
        // 1. All packaged 3D bone models, item definitions, and textures exist on classpath.
        h.assertTrue(HeroGarbRenderer.ALL_GARB_PARTS.size() == 8, "Eight hero garb sets registered");
        for (var entry : HeroGarbRenderer.ALL_GARB_PARTS.entrySet()) {
            String hero = entry.getKey();
            h.assertTrue(HeroGarbChecks.class.getResource("/assets/myriad/textures/item/" + hero + "_garb.png") != null,
                    "Packaged garb texture for " + hero);
            for (String part : entry.getValue()) {
                h.assertTrue(HeroGarbChecks.class.getResource("/assets/myriad/models/item/" + part + ".json") != null,
                        "Packaged garb model: " + part);
                h.assertTrue(HeroGarbChecks.class.getResource("/assets/myriad/items/" + part + ".json") != null,
                        "Packaged garb item definition: " + part);
            }
        }

        // 2. Toggle options default ON on visual settings page (page 2).
        for (var opt : List.of(Option.CHIXIAO_COSMETICS, Option.TIANXING_COSMETICS,
                Option.LINGYUAN_COSMETICS, Option.HANZE_COSMETICS,
                Option.YUNSHENG_COSMETICS, Option.SHUO_COSMETICS,
                Option.RIVET_COSMETICS, Option.CENDU_COSMETICS,
                Option.YINGXIAO_COSMETICS)) {
            h.assertTrue(opt.page == 2 && opt.initial == 1 && opt.min == 0 && opt.max == 1,
                    "Cosmetic toggle defaults ON on page 2: " + opt);
        }

        // 3. Skill-coupled dynamic quad geometry stays finite and scales with state across normal & reduced motion.
        var idle = HeroGarbMotion.Frame.sample(16f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var active = HeroGarbMotion.Frame.sample(24f, 0.9f, 0.4f, 0.9f, 0.85f, 0.9f, 0.6f, 0.8f, 0.7f);

        var cxIdle = HeroGarbRenderer.chixiaoDynamicQuads(idle, 0, false, 0, false, false, 0.05f, 0f, false);
        var cxUlt = HeroGarbRenderer.chixiaoDynamicQuads(active, 4, true, 4, true, true, 0.12f, 0.1f, false);
        var cxReduced = HeroGarbRenderer.chixiaoDynamicQuads(active, 4, true, 4, true, false, 0.05f, 0f, true);
        h.assertTrue(!cxIdle.isEmpty() && cxUlt.size() > cxIdle.size(), "Chixiao War God/valor expands dynamic geometry");
        assertFinite(h, "chixiao", cxIdle);
        assertFinite(h, "chixiao_ult", cxUlt);
        assertFinite(h, "chixiao_reduced", cxReduced);

        var txIdle = HeroGarbRenderer.tianxingDynamicQuads(idle, 0, 0, false, 0.5f, 0f, 0.92f, false);
        var txUlt = HeroGarbRenderer.tianxingDynamicQuads(active, 2, 2, true, 2.2f, 0.2f, 1.15f, false);
        var txReduced = HeroGarbRenderer.tianxingDynamicQuads(active, 2, 2, true, 0.785f, 0f, 1.10f, true);
        h.assertTrue(!txIdle.isEmpty() && txUlt.size() > txIdle.size(), "Tianxing wedges/guard/resonance expand arcs");
        assertFinite(h, "tianxing", txIdle);
        assertFinite(h, "tianxing_ult", txUlt);
        assertFinite(h, "tianxing_reduced", txReduced);

        var lyIdle = HeroGarbRenderer.lingyuanDynamicQuads(idle, 0, false, false, false, 0f, false);
        var lyUlt = HeroGarbRenderer.lingyuanDynamicQuads(active, 6, true, true, true, 0.2f, false);
        var lyReduced = HeroGarbRenderer.lingyuanDynamicQuads(active, 6, true, true, true, 0f, true);
        h.assertTrue(!lyIdle.isEmpty() && lyUlt.size() > lyIdle.size(), "Lingyuan sword-mantle/ult expands ribbons & halo");
        assertFinite(h, "lingyuan", lyIdle);
        assertFinite(h, "lingyuan_ult", lyUlt);
        assertFinite(h, "lingyuan_reduced", lyReduced);

        var hzIdle = HeroGarbRenderer.hanzeDynamicQuads(idle, false, false, false, false, false);
        var hzUlt = HeroGarbRenderer.hanzeDynamicQuads(active, true, true, true, true, false);
        var hzReduced = HeroGarbRenderer.hanzeDynamicQuads(active, true, false, true, true, true);
        h.assertTrue(!hzIdle.isEmpty() && hzUlt.size() > hzIdle.size(), "Hanze frost barrier/ult expands aurora & hex ring");
        assertFinite(h, "hanze", hzIdle);
        assertFinite(h, "hanze_ult", hzUlt);
        assertFinite(h, "hanze_reduced", hzReduced);

        var ysIdle = HeroGarbRenderer.yunshengDynamicQuads(idle, false, false, false, false, false, false);
        var ysUlt = HeroGarbRenderer.yunshengDynamicQuads(active, true, true, true, true, true, false);
        var ysReduced = HeroGarbRenderer.yunshengDynamicQuads(active, true, true, false, true, true, true);
        h.assertTrue(!ysIdle.isEmpty() && ysUlt.size() > ysIdle.size(), "Yunsheng covenant/ult expands halo & crane motes");
        assertFinite(h, "yunsheng", ysIdle);
        assertFinite(h, "yunsheng_ult", ysUlt);
        assertFinite(h, "yunsheng_reduced", ysReduced);

        var shIdle = HeroGarbRenderer.shuoDynamicQuads(idle, false, 0, false, 0, 0f, -0.24f, false);
        var shUlt = HeroGarbRenderer.shuoDynamicQuads(active, true, 100, true, 2, -1.6f, 0.35f, false);
        var shReduced = HeroGarbRenderer.shuoDynamicQuads(active, true, 100, true, 2, -1.6f, 0.35f, true);
        h.assertTrue(!shIdle.isEmpty() && shUlt.size() > shIdle.size(), "Shuo drawn/burst expands crescent slash aura");
        assertFinite(h, "shuo", shIdle);
        assertFinite(h, "shuo_ult", shUlt);
        assertFinite(h, "shuo_reduced", shReduced);

        var rvIdle = HeroGarbRenderer.rivetDynamicQuads(idle, false, false, false, false, false, 4.6f, 3.9f, 4.9f, false);
        var rvUlt = HeroGarbRenderer.rivetDynamicQuads(active, true, true, true, true, true, 6.2f, 3.2f, 5.7f, false);
        var rvReduced = HeroGarbRenderer.rivetDynamicQuads(active, true, true, true, true, true, 6.2f, 3.2f, 5.7f, true);
        h.assertTrue(!rvIdle.isEmpty() && rvUlt.size() > rvIdle.size(), "Rivet overload/hold expands arcs, jets & hex field");
        assertFinite(h, "rivet", rvIdle);
        assertFinite(h, "rivet_ult", rvUlt);
        assertFinite(h, "rivet_reduced", rvReduced);

        var yxIdle = HeroGarbRenderer.yingxiaoDynamicQuads(idle, 0, false, false, false, false, 0f, 0.45f, 0f, false);
        var yxUlt = HeroGarbRenderer.yingxiaoDynamicQuads(active, 2, true, true, true, true, -2.0f, 1.3f, 0.15f, false);
        var yxReduced = HeroGarbRenderer.yingxiaoDynamicQuads(active, 2, true, true, true, true, -2.0f, 1.3f, 0.15f, true);
        h.assertTrue(!yxIdle.isEmpty() && yxUlt.size() > yxIdle.size(), "Yingxiao clones/death-mark/veil expands shadow wisps & echo blades");
        assertFinite(h, "yingxiao", yxIdle);
        assertFinite(h, "yingxiao_ult", yxUlt);
        assertFinite(h, "yingxiao_reduced", yxReduced);
    }

    private static void assertFinite(ClientAssertions h, String label, List<Quad> quads) {
        h.assertTrue(!quads.isEmpty(), label + " produces quads");
        for (Quad q : quads) {
            for (Vec3 v : List.of(q.a(), q.b(), q.c(), q.d())) {
                h.assertTrue(Double.isFinite(v.lengthSqr()), label + " finite vertex");
            }
            h.assertTrue(Float.isFinite(q.alpha()) && q.alpha() >= 0f && q.alpha() <= 1f, label + " valid alpha");
        }
    }
}
