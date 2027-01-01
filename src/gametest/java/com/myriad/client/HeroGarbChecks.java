package com.myriad.client;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.client.render.OperaRenderer;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.QinuoClient;
import java.util.List;
import java.util.Set;
import net.minecraft.world.phys.Vec3;

/** Objective asset, option, and skill-coupled dynamic geometry checks for all HeroGarbRenderer cosmetics. */
public final class HeroGarbChecks {
    private HeroGarbChecks() {}

    public static void verify(ClientAssertions h) {
        // 1. All packaged 3D bone models, item definitions, and textures exist on classpath.
        var expected = Set.of("chixiao", "tianxing", "lingyuan", "hanze", "yunsheng", "jie", "qinuo", "yinzhe", "huzuo", "shuo",
                "rivet", "yingxiao", "qingluo", "xuanchen", "yike", "luoxia", "keheng");
        var registered = HeroGarbRenderer.ALL_GARB_PARTS.keySet();
        h.assertTrue(registered.equals(expected), "Expected garb sets " + expected + ", registered " + registered);
        for (var entry : HeroGarbRenderer.ALL_GARB_PARTS.entrySet()) {
            String hero = entry.getKey();
            h.assertTrue(!entry.getValue().isEmpty(), "Registered garb parts for " + hero);
            h.assertTrue(HeroGarbChecks.class.getResource("/assets/myriad/textures/item/" + ("huzuo".equals(hero)?"opera_silk":hero+"_garb") + ".png") != null,
                    "Packaged garb texture for " + hero);
            for (String part : entry.getValue()) {
                h.assertTrue(HeroGarbChecks.class.getResource("/assets/myriad/models/item/" + part + ".json") != null,
                        "Packaged garb model: " + part);
                h.assertTrue(HeroGarbChecks.class.getResource("/assets/myriad/items/" + part + ".json") != null,
                        "Packaged garb item definition: " + part);
            }
        }

        h.assertTrue(QinuoClient.armorScale(0)==1 && QinuoClient.armorScale(1)==2, "Sky Armor visual scale endpoints");
        for (int i=1; i<=72; i++) {
            float current=QinuoClient.armorScale(i/72f);
            float previous=QinuoClient.armorScale((i-1)/72f);
            h.assertTrue(current>=previous && current-previous<.03f, "Continuous Sky Armor scale "+i);
        }

        // 2. Toggle options default ON on visual settings page (page 2).
        for (var opt : List.of(Option.CHIXIAO_COSMETICS, Option.TIANXING_COSMETICS,
                Option.LINGYUAN_COSMETICS, Option.HANZE_COSMETICS,
                Option.YUNSHENG_COSMETICS, Option.JIE_COSMETICS, Option.QINUO_COSMETICS, Option.YINZHE_COSMETICS, Option.SHUO_COSMETICS,
                Option.RIVET_COSMETICS, Option.CENDU_COSMETICS,
                Option.YINGXIAO_COSMETICS, Option.QINGLUO_COSMETICS,
                Option.XUANCHEN_COSMETICS, Option.YIKE_COSMETICS,
                Option.LUOXIA_COSMETICS, Option.KEHENG_COSMETICS)) {
            h.assertTrue(opt.page == 2 && opt.initial == 1 && opt.min == 0 && opt.max == 1,
                    "Cosmetic toggle defaults ON on page 2: " + opt);
        }

        // 3. Skill-coupled dynamic quad geometry stays finite and scales with state across normal & reduced motion.
        var idle = HeroGarbMotion.Frame.sample(16f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var active = HeroGarbMotion.Frame.sample(24f, 0.9f, 0.4f, 0.9f, 0.85f, 0.9f, 0.6f, 0.8f, 0.7f);

        for (String hero : List.of("shuo", "qingluo", "yunsheng", "xuanchen", "keheng")) {
            h.assertTrue(HeroGarbRenderer.ALL_GARB_PARTS.get(hero).contains(hero + "_garb_belt"),
                    "Stationary waistband independent of rear cloth for " + hero);
        }
        for (int i = 0; i <= 100; ++i) {
            float stride = i * 0.012f;
            float pitch = HeroGarbRenderer.hemPitch(10.75f, .08f, 0, stride, -stride);
            h.assertTrue(pitch == HeroGarbRenderer.hemPitch(10.75f, .08f, 0, -stride, stride),
                    "Either trailing leg lifts the hem");
            h.assertTrue(pitch >= .08f && pitch <= 1.3f &&
                    pitch >= HeroGarbRenderer.hemPitch(2f, .08f, 0, stride, -stride),
                    "Waist and shoulder cloth clear the stride without inversion");
            float x = i * .14f;
            float z = HeroGarbRenderer.rearDepth(x, 4f, 2f, active);
            h.assertTrue(z >= HeroGarbRenderer.rearDepth(-x, 4f, 2f, idle)
                    && (x > 9 || z >= 8f) && (x < 12 || z == 4f), "Moving shoulder clearance");
        }

        Vec3 camera = new Vec3(0, 1.6, -4), eye = new Vec3(0, 1.6, 0);
        h.assertTrue(OperaRenderer.blocksOwnerView(camera, eye, new Vec3(0, 0, -4))
                && OperaRenderer.blocksOwnerView(camera, eye, new Vec3(0, 0, -2)),
                "Reserve twin clears the camera and its line of sight");
        h.assertTrue(!OperaRenderer.blocksOwnerView(camera, eye, new Vec3(1, 0, -2))
                && !OperaRenderer.blocksOwnerView(camera, eye, new Vec3(0, 0, 1)),
                "Actors beside and beyond the owner remain visible");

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

        var qlIdle = HeroGarbRenderer.qingluoDynamicQuads(idle, 0, 0, 0, false, false, false, false);
        var qlUlt = HeroGarbRenderer.qingluoDynamicQuads(active, 4, 2, 3, true, true, false, false);
        var qlOverdraft = HeroGarbRenderer.qingluoDynamicQuads(active, 3, 1, 2, false, false, true, true);
        h.assertTrue(!qlIdle.isEmpty() && qlUlt.size() > qlIdle.size(), "Qingluo buds/canopy expands botanical halo & dew glints");
        assertFinite(h, "qingluo", qlIdle);
        assertFinite(h, "qingluo_ult", qlUlt);
        assertFinite(h, "qingluo_reduced", qlOverdraft);

        var xcIdle = HeroGarbRenderer.xuanchenDynamicQuads(idle, false, false, false, false);
        var xcUlt = HeroGarbRenderer.xuanchenDynamicQuads(active, true, true, true, false);
        var xcReduced = HeroGarbRenderer.xuanchenDynamicQuads(active, true, true, true, true);
        h.assertTrue(!xcIdle.isEmpty() && xcUlt.size() > xcIdle.size(), "Xuanchen portals/array expands calligraphic ring & gate brackets");
        assertFinite(h, "xuanchen", xcIdle);
        assertFinite(h, "xuanchen_ult", xcUlt);
        assertFinite(h, "xuanchen_reduced", xcReduced);

        var ykIdle = HeroGarbRenderer.yikeDynamicQuads(idle, 0, 0, 0, false, false, 0.04f, false);
        var ykUlt = HeroGarbRenderer.yikeDynamicQuads(active, 3, 3, 3, true, true, 0.40f, false);
        var ykReduced = HeroGarbRenderer.yikeDynamicQuads(active, 3, 3, 3, true, true, 0.40f, true);
        h.assertTrue(!ykIdle.isEmpty() && ykUlt.size() > ykIdle.size(), "Yike prisms/beam/steady expands photonic conduits & octagonal reticle");
        assertFinite(h, "yike", ykIdle);
        assertFinite(h, "yike_ult", ykUlt);
        assertFinite(h, "yike_reduced", ykReduced);

        var lxIdle = HeroGarbRenderer.luoxiaDynamicQuads(idle, false, false, false, false, 0, false, false);
        var lxUlt = HeroGarbRenderer.luoxiaDynamicQuads(active, true, true, true, true, 4, true, false);
        var lxReduced = HeroGarbRenderer.luoxiaDynamicQuads(active, true, true, true, true, 4, true, true);
        h.assertTrue(!lxIdle.isEmpty() && lxUlt.size() > lxIdle.size(), "Luoxia sweet-spot/chase expands sunset horizon arc & feather pips");
        assertFinite(h, "luoxia", lxIdle);
        assertFinite(h, "luoxia_ult", lxUlt);
        assertFinite(h, "luoxia_reduced", lxReduced);

        var khIdle = HeroGarbRenderer.kehengDynamicQuads(idle, 0, false, false, false, 0, 0f, 0f, 0f, false);
        var khUlt = HeroGarbRenderer.kehengDynamicQuads(active, 3, true, true, true, 3, 0.2f, 1.04f, 0.2f, false);
        var khReduced = HeroGarbRenderer.kehengDynamicQuads(active, 3, true, true, true, 3, 0.2f, 1.04f, 0f, true);
        h.assertTrue(!khIdle.isEmpty() && khUlt.size() > khIdle.size(), "Keheng marks/theft/captured expands vernier ticks, echo shards & streaks");
        assertFinite(h, "keheng", khIdle);
        assertFinite(h, "keheng_ult", khUlt);
        assertFinite(h, "keheng_reduced", khReduced);

        var yzIdle = HeroGarbRenderer.yinzheDynamicQuads(idle, 0, false, false, false);
        var yzForm = HeroGarbRenderer.yinzheDynamicQuads(active, 3, true, false, false);
        var yzHive = HeroGarbRenderer.yinzheDynamicQuads(active, 4, true, true, false);
        var yzReduced = HeroGarbRenderer.yinzheDynamicQuads(active, 4, true, true, true);
        h.assertTrue(!yzIdle.isEmpty() && yzForm.size() > yzIdle.size() && yzHive.size() > yzForm.size(),
                "Yinzhe form/hive expands chitin halo, ribbons & venom motes");
        assertFinite(h, "yinzhe", yzIdle);
        assertFinite(h, "yinzhe_form", yzForm);
        assertFinite(h, "yinzhe_hive", yzHive);
        assertFinite(h, "yinzhe_reduced", yzReduced);

        // 4. Quantitative 30/60/120 fps first-person kinematics gate for Qianya (ADR 0009).
        h.assertTrue(com.myriad.client.firstperson.QianyaView.testStaleFence(), "Qianya stale-receipt fence rejects late/duplicate contact");
        var moves = com.myriad.network.payload.WeaponPosePayload.Move.values();
        for (int fps : new int[]{30, 60, 120}) {
            int steps = Math.max(6, fps / 5);
            for (var move : new com.myriad.network.payload.WeaponPosePayload.Move[]{
                    com.myriad.network.payload.WeaponPosePayload.Move.FIRST,
                    com.myriad.network.payload.WeaponPosePayload.Move.SECOND,
                    com.myriad.network.payload.WeaponPosePayload.Move.THIRD,
                    com.myriad.network.payload.WeaponPosePayload.Move.FINAL,
                    com.myriad.network.payload.WeaponPosePayload.Move.CLEAVE,
                    com.myriad.network.payload.WeaponPosePayload.Move.NEEDLE,
                    com.myriad.network.payload.WeaponPosePayload.Move.ECHO,
                    com.myriad.network.payload.WeaponPosePayload.Move.STEP,
                    com.myriad.network.payload.WeaponPosePayload.Move.DOME,
                    com.myriad.network.payload.WeaponPosePayload.Move.LINE}) {
                for (int i = 0; i <= steps; i++) {
                    double t = i / (double) steps;
                    var r = com.myriad.client.firstperson.QianyaView.samplePose(move, t, false);
                    var l = com.myriad.client.firstperson.QianyaView.samplePose(move, t, true);
                    h.assertTrue(r.grip().isFinite() && r.rotation().isFinite() && r.scale() > 0, "Qianya right finite");
                    h.assertTrue(l.grip().isFinite() && l.rotation().isFinite() && l.scale() > 0, "Qianya left finite");
                    h.assertTrue(r.grip().z <= -0.25f && l.grip().z <= -0.25f, "Qianya near-clip safety: " + move);
                    h.assertTrue(Math.abs(l.grip().x + r.grip().x) < 1e-4f
                            && Math.abs(l.grip().y - r.grip().y) < 1e-4f
                            && Math.abs(l.grip().z - r.grip().z) < 1e-4f, "Qianya sagittal grip mirror");
                    h.assertTrue(Math.abs(l.rotation().x - r.rotation().x) < 1e-4f
                            && Math.abs(l.rotation().y + r.rotation().y) < 1e-4f
                            && Math.abs(l.rotation().z + r.rotation().z) < 1e-4f
                            && Math.abs(l.rotation().w - r.rotation().w) < 1e-4f, "Qianya sagittal quat mirror");
                }
            }
        }
        var yzIdlePose = com.myriad.client.firstperson.QianyaView.samplePose(null, 0, false);
        h.assertTrue(Math.abs(yzIdlePose.grip().x) >= 0.30f && yzIdlePose.grip().y <= -0.30f, "Qianya idle crosshair clearance");

        // 5. PhaseIntegrator & large-uptime dynamic ribbon continuity (no phase-multiplication twitching at t=50,000).
        var integrator = new HeroGarbMotion.PhaseIntegrator();
        float p0 = integrator.advance(50000.0, 0.06f);
        float pSame = integrator.advance(50000.0, 0.25f);
        h.assertTrue(Math.abs(pSame - p0) < 1e-6f, "PhaseIntegrator is frame-idempotent on duplicate timestamp");
        float pNext = integrator.advance(50000.25, 0.24f);
        h.assertTrue(Math.abs((pNext - p0) - 0.06f) < 1e-4f,
                "PhaseIntegrator advances strictly by dt*rate without t*deltaRate explosion: delta=" + (pNext - p0));

        // Ribbon quads at large uptime (t = 50,000) must transition smoothly when speed rises 0.0 -> 0.25 in 0.25t.
        var fStill = HeroGarbMotion.Frame.sample(50000.0f, 0.0f, 0.0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var fMove = HeroGarbMotion.Frame.sample(50000.25f, 0.25f, 0.0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var ysA = HeroGarbRenderer.yunshengDynamicQuads(fStill, false, false, false, false, false, false);
        var ysB = HeroGarbRenderer.yunshengDynamicQuads(fMove, false, false, false, false, false, false);
        var qlA = HeroGarbRenderer.qingluoDynamicQuads(fStill, 0, 0, 0, false, false, false, false);
        var qlB = HeroGarbRenderer.qingluoDynamicQuads(fMove, 0, 0, 0, false, false, false, false);
        var cxA = HeroGarbRenderer.chixiaoDynamicQuads(fStill, 0, false, 0, false, false, 0.05f, 0f, false);
        var cxB = HeroGarbRenderer.chixiaoDynamicQuads(fMove, 0, false, 0, false, false, 0.05f, 0f, false);
        assertRibbonSmooth(h, "yunsheng_ribbon_t50000", ysA, ysB, 0.22);
        assertRibbonSmooth(h, "qingluo_ribbon_t50000", qlA, qlB, 0.22);
        assertRibbonSmooth(h, "chixiao_ribbon_t50000", cxA, cxB, 0.22);
    }

    private static void assertRibbonSmooth(ClientAssertions h, String label, List<Quad> a, List<Quad> b, double maxDelta) {
        h.assertTrue(a.size() == b.size() && !a.isEmpty(), label + " matching quad count");
        double worst = 0.0;
        for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
            worst = Math.max(worst, a.get(i).a().distanceTo(b.get(i).a()));
            worst = Math.max(worst, a.get(i).b().distanceTo(b.get(i).b()));
        }
        h.assertTrue(worst <= maxDelta, label + " smooth vertex delta at t=50000 (worst=" + worst + ")");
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
