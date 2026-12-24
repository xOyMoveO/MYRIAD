package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.yike.YikeWeaponAnimation;
import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.hand.InkHandEffects;
import com.myriad.client.firstperson.hand.InkHandMotion;
import com.myriad.client.firstperson.hand.InkHandRig;
import com.myriad.client.firstperson.hand.StaffHandMotion;
import com.myriad.client.firstperson.hand.StaffHandRig;
import com.myriad.client.firstperson.hand.StaffHandView;
import com.myriad.client.firstperson.ranged.KehengView;
import com.myriad.client.firstperson.ranged.LuoxiaBowPrototype;
import com.myriad.client.firstperson.ranged.LuoxiaBowView;
import com.myriad.client.firstperson.ranged.YikeWeaponView;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import java.util.List;
import java.util.UUID;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.myriad.character.ability.StaffHandCues.BASIC;
import static com.myriad.character.skills.xuanchen.InkCastAnimation.RELEASE;

/**
 * Objective 30/60/120 fps kinematic, sagittal left-hand mirror, crosshair clearance, interruption,
 * and trait-linked VFX assertions for the 5 newly added first-person weapon inspects:
 * Qingluo, Xuanchen, Yike, Luoxia, and Keheng.
 */
public final class NewFiveInspectChecks {
    private NewFiveInspectChecks() {}

    public static void verify(ClientAssertions h) {
        verifyQingluo(h);
        verifyXuanchen(h);
        verifyYike(h);
        verifyLuoxia(h);
        verifyKeheng(h);
    }

    private static void verifyQingluo(ClientAssertions h) {
        var m = new StaffHandMotion(false);
        var idle = StaffHandRig.item(m.pose(0), false, false, 0);
        h.assertTrue(m.inspect(10.0) && m.inspecting(10.0) && m.active(10.0), "Qingluo inspect starts when idle");
        h.assertTrue(!m.inspect(16.0), "Duplicate Qingluo inspect ignored while active");
        h.assertTrue(!Double.isFinite(m.releaseAge(25.0)), "Qingluo inspect does not fire cast light");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(StaffHandMotion.HERB_INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + StaffHandMotion.HERB_INSPECT_DURATION * i / steps;
                var pose = m.pose(t);
                var right = StaffHandRig.item(pose, false, false, 0);
                var left = StaffHandRig.item(pose, false, true, 0);
                assertFinitePositive(h, right, left, "Qingluo inspect fps=" + fps);
                assertMirrorPoint(h, right, left, new Vector3f(0, 0, 0), 1e-4f, "Qingluo grip mirror");
                assertMirrorPoint(h, right, left, new Vector3f(0, 0.94f, 0), 1e-4f, "Qingluo leaf-cup mirror");
                var rg = right.getTranslation(new Vector3f());
                var rt = right.transformPosition(new Vector3f(0, 1.40f, 0));
                h.assertTrue(rg.z <= -.25f && rt.z < -.15f && pose.palm().y <= -1.20,
                        "Qingluo inspect clears near clip and keeps offhand hidden");
                h.assertTrue(right.equals(StaffHandRig.item(m.pose(t), false, false, 0), 1e-6f),
                        "Qingluo inspect single-frame idempotence");
            }
        }
        h.assertTrue(!m.inspecting(10.0 + StaffHandMotion.HERB_INSPECT_DURATION)
                        && StaffHandRig.item(m.pose(10.0 + StaffHandMotion.HERB_INSPECT_DURATION), false, false, 0).equals(idle, 1e-5f),
                "Qingluo inspect settles seamlessly to idle");

        // Trait-linked VFX check: base vs stacked ripe buds/ward/overdraft vs reduced motion.
        var mid = StaffHandRig.item(m.pose(10.0 + StaffHandMotion.HERB_INSPECT_DURATION * 0.34), false, false, 0);
        var qBase = StaffHandView.inspectHerbBloom(mid, 0.34, 32.0, 0, 0, 0, false, false, false);
        var qLinked = StaffHandView.inspectHerbBloom(mid, 0.34, 32.0, 3, 2, 4, true, false, false);
        var qOverdraft = StaffHandView.inspectHerbBloom(mid, 0.34, 32.0, 2, 0, 2, false, true, false);
        var qReduced = StaffHandView.inspectHerbBloom(mid, 0.34, 32.0, 3, 2, 4, true, false, true);
        assertValidQuads(h, qBase, "Qingluo base bloom");
        assertValidQuads(h, qLinked, "Qingluo linked bloom");
        assertValidQuads(h, qOverdraft, "Qingluo overdraft bloom");
        assertValidQuads(h, qReduced, "Qingluo reduced bloom");
        h.assertTrue(qLinked.size() > qBase.size(), "Qingluo live stacks/ward enrich bloom geometry");
        h.assertTrue(qReduced.size() < qLinked.size(), "Qingluo reduced motion simplifies bloom");
        h.assertTrue(!qOverdraft.equals(qBase), "Qingluo Borrowed Life overdraft shifts bloom palette");

        // Continuous interruption by basic cast & sprint cancel.
        m.inspect(100.0);
        var preBasic = StaffHandRig.item(m.pose(120.0), false, false, 0);
        m.cue(0, BASIC, 120.0, 9, 0, 12);
        h.assertTrue(!m.inspecting(120.0) && StaffHandRig.item(m.pose(120.0), false, false, 0).equals(preBasic, 1e-4f),
                "Qingluo basic attack interrupts inspect continuously");
        m.reset();
        m.inspect(200.0);
        var preCancel = m.pose(220.0);
        m.cancelInspect(220.0);
        h.assertTrue(m.pose(220.0).equals(preCancel) && m.pose(224.0).equals(StaffHandMotion.HERB_IDLE),
                "Qingluo sprint cancel eases back to idle");
    }

    private static void verifyXuanchen(ClientAssertions h) {
        var m = new InkHandMotion();
        var idle = InkHandRig.flag(m.pose(0), 0);
        h.assertTrue(m.inspect(10.0) && m.inspecting(10.0) && m.active(10.0), "Xuanchen inspect starts when idle");
        h.assertTrue(!m.inspect(16.0), "Duplicate Xuanchen inspect ignored while active");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(InkHandMotion.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + InkHandMotion.INSPECT_DURATION * i / steps;
                var pose = m.pose(t);
                var right = InkHandRig.flag(pose, 0);
                var left = HandedView.weapon(right, true);
                assertFinitePositive(h, right, left, "Xuanchen inspect fps=" + fps);
                assertMirrorPoint(h, right, left, new Vector3f(0, 0, 0), 1e-4f, "Xuanchen grip mirror");
                assertMirrorPoint(h, right, left, new Vector3f(0, 0.92f, 0), 1e-4f, "Xuanchen tip mirror");
                var rg = right.getTranslation(new Vector3f());
                var rt = right.transformPosition(new Vector3f(0, 0.92f, 0));
                h.assertTrue(rg.z <= -.25f && rt.z < -.25f && pose.palm().y <= -1.14,
                        "Xuanchen inspect clears near clip and keeps offhand hidden");
                float ndcX = rt.x / Math.max(0.1f, -rt.z);
                float ndcY = rt.y / Math.max(0.1f, -rt.z);
                h.assertTrue(Math.abs(ndcX) > 0.11f || Math.abs(ndcY) > 0.08f,
                        "Xuanchen inspect preserves central portal-aiming window");
                h.assertTrue(right.equals(InkHandRig.flag(m.pose(t), 0), 1e-6f),
                        "Xuanchen inspect single-frame idempotence");
            }
        }
        h.assertTrue(!m.inspecting(10.0 + InkHandMotion.INSPECT_DURATION)
                        && InkHandRig.flag(m.pose(10.0 + InkHandMotion.INSPECT_DURATION), 0).equals(idle, 1e-5f),
                "Xuanchen inspect settles seamlessly to idle");

        double tPeak = 10.0 + InkHandMotion.INSPECT_DURATION * 0.34;
        var qBase = InkHandEffects.inspectGeometry(m, tPeak, 0f, false, false, false);
        var qPortal = InkHandEffects.inspectGeometry(m, tPeak, 0f, true, true, false);
        var qReduced = InkHandEffects.inspectGeometry(m, tPeak, 0f, true, true, true);
        assertValidQuads(h, qBase, "Xuanchen base inspect");
        assertValidQuads(h, qPortal, "Xuanchen portal+refract inspect");
        assertValidQuads(h, qReduced, "Xuanchen reduced inspect");
        h.assertTrue(qPortal.size() > qBase.size(), "Xuanchen live portal/refraction adds seal & stele quads");
        h.assertTrue(qReduced.size() < qPortal.size(), "Xuanchen reduced motion simplifies orbiting talismans");

        // Interruption by prepare() / cast() / sprint cancel.
        m.inspect(100.0);
        m.prepare(0, 120.0, 20);
        h.assertTrue(!m.inspecting(120.0), "Xuanchen prepare() immediately preempts inspect");
        m.reset();
        m.inspect(200.0);
        m.cue(2, RELEASE, 215.0, 15, 0, 20);
        h.assertTrue(!m.inspecting(215.0), "Xuanchen cast cue immediately preempts inspect");
        m.reset();
        m.inspect(300.0);
        var preCancel = m.pose(320.0);
        m.cancelInspect(320.0);
        h.assertTrue(m.pose(320.0).equals(preCancel) && m.pose(325.0).equals(InkHandMotion.IDLE),
                "Xuanchen sprint cancel settles cleanly to idle");
    }

    private static void verifyYike(ClientAssertions h) {
        var startIdle = YikeWeaponAnimation.firstPersonLayout(0, 0, false, Double.POSITIVE_INFINITY);
        var f0 = YikeWeaponAnimation.inspectSample(0.0, false);
        var f1 = YikeWeaponAnimation.inspectSample(1.0, false);
        h.assertTrue(Math.abs(f0.palmX() - startIdle.palmX()) < 1e-6 && Math.abs(f1.palmX() - startIdle.palmX()) < 1e-6
                        && f0.weaponPose().petal0() == 0 && f1.weaponPose().petal0() == 0,
                "Yike inspect begins and ends seamlessly at closed idle");
        // Staggered 3-petal diagnostic opening order (petal0 leads petal1 leads petal2).
        var stagger = YikeWeaponAnimation.inspectSample(0.28, false).weaponPose();
        h.assertTrue(stagger.petal0() > stagger.petal1() && stagger.petal1() > stagger.petal2(),
                "Yike tri-petal inspect opens petals sequentially: "
                        + stagger.petal0() + "/" + stagger.petal1() + "/" + stagger.petal2());
        var peak = YikeWeaponAnimation.inspectSample(0.54, false).weaponPose();
        h.assertTrue(peak.petal0() > 25.0 && peak.petal1() > 25.0 && peak.petal2() > 25.0
                        && peak.ringSlide() > 1.4 && peak.ringTwist() > 180.0,
                "Yike peak inspect holds full tri-petal bloom and sliding/rotating collimator");

        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(YikeWeaponAnimation.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double u = (double) i / steps;
                var right = YikeWeaponView.inspectMatrix(u, false);
                var left = YikeWeaponView.inspectMatrix(u, true);
                assertFinitePositive(h, right, left, "Yike inspect fps=" + fps);
                assertMirrorPoint(h, right, left, new Vector3f(0, 0, 0), 1e-4f, "Yike grip mirror");
                assertMirrorPoint(h, right, left, new Vector3f(0, (float) YikeWeaponAnimation.MUZZLE_LOCAL_Y, 0),
                        1e-4f, "Yike muzzle mirror");
                var rg = right.getTranslation(new Vector3f());
                var rm = right.transformPosition(new Vector3f(0, (float) YikeWeaponAnimation.MUZZLE_LOCAL_Y, 0));
                h.assertTrue(rg.z <= -.50f && rm.z <= -1.0f, "Yike inspect clears near clip");
                double sx = rm.x / (-rm.z), sy = rm.y / (-rm.z);
                h.assertTrue(sx >= 0.12 && sy <= -0.06,
                        "Yike inspect muzzle stays clear of crosshair into lower-right quadrant (sx=" + sx + ", sy=" + sy + ")");
                h.assertTrue(right.equals(YikeWeaponView.inspectMatrix(u, false), 1e-6f),
                        "Yike inspect single-frame idempotence");
            }
        }
        var fPeak = YikeWeaponAnimation.inspectSample(0.54, false);
        var matPeak = YikeWeaponView.inspectMatrix(0.54, false);
        var qBase = YikeWeaponView.inspectSpectrumQuads(matPeak, fPeak, 40.0, 0, 0, false, false);
        var qLinked = YikeWeaponView.inspectSpectrumQuads(matPeak, fPeak, 40.0, 3, 3, true, false);
        var qReduced = YikeWeaponView.inspectSpectrumQuads(matPeak, fPeak, 40.0, 3, 3, true, true);
        assertValidQuads(h, qBase, "Yike base spectrum");
        assertValidQuads(h, qLinked, "Yike linked spectrum");
        assertValidQuads(h, qReduced, "Yike reduced spectrum");
        h.assertTrue(qLinked.size() > qBase.size(), "Yike live prisms/marks/shield add calibration geometry");
        h.assertTrue(qReduced.size() < qLinked.size(), "Yike reduced motion simplifies optical halo");
    }

    private static void verifyLuoxia(ClientAssertions h) {
        var proto = new LuoxiaBowPrototype();
        var idleRight = proto.sample(0, false, 0, 0, false);
        h.assertTrue(proto.inspect(10.0) && proto.inspecting(10.0), "Luoxia inspect starts when idle");
        h.assertTrue(!proto.inspect(18.0), "Duplicate Luoxia inspect ignored while active");

        float maxDraw = 0f;
        float minOffset = 0f, maxOffset = 0f;
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(LuoxiaBowPrototype.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + LuoxiaBowPrototype.INSPECT_DURATION * i / steps;
                var right = proto.sample(t, false, 0, 0, false);
                var left = proto.sample(t, true, 0, 0, false);
                assertFinitePositive(h, right.bow(), left.bow(), "Luoxia inspect fps=" + fps);
                h.assertTrue(right.arrows() == 0 && left.arrows() == 0, "Luoxia inspect never fakes a loaded arrow");
                assertMirrorPoint(h, right.bow(), left.bow(), new Vector3f(0, 0, 0), 1e-4f, "Luoxia grip mirror");
                assertMirrorPoint(h, right.bow(), left.bow(), new Vector3f(right.serving(), 0, 0), 1e-4f, "Luoxia serving mirror");
                var rg = right.bow().getTranslation(new Vector3f());
                h.assertTrue(rg.z <= -.80f && rg.x >= .40f && rg.y <= -.12f,
                        "Luoxia inspect bow stays clear of near clip and crosshair");
                maxDraw = Math.max(maxDraw, right.draw());
                minOffset = Math.min(minOffset, right.stringOffset());
                maxOffset = Math.max(maxOffset, right.stringOffset());
                h.assertTrue(right.bow().equals(proto.sample(t, false, 0, 0, false).bow(), 1e-6f),
                        "Luoxia inspect single-frame idempotence");
            }
        }
        h.assertTrue(maxDraw > 0.08f && maxOffset > 0.04f && minOffset < -0.05f,
                "Luoxia inspect flexes limbs and vibrates real 3D bowstring on pluck: draw=" + maxDraw
                        + " offset=[" + minOffset + "," + maxOffset + "]");
        var endRight = proto.sample(10.0 + LuoxiaBowPrototype.INSPECT_DURATION, false, 0, 0, false);
        h.assertTrue(!proto.inspecting(10.0 + LuoxiaBowPrototype.INSPECT_DURATION)
                        && endRight.bow().getTranslation(new Vector3f()).distance(idleRight.bow().getTranslation(new Vector3f())) < 0.02f,
                "Luoxia inspect returns smoothly to idle");

        double tPluck = 10.0 + LuoxiaBowPrototype.INSPECT_DURATION * 0.37;
        var fPluck = proto.sample(tPluck, false, 0, 0, false);
        var qBase = LuoxiaBowView.inspectSunsetQuads(fPluck, 0.37, tPluck, 0, false, false, false, false);
        var qLinked = LuoxiaBowView.inspectSunsetQuads(fPluck, 0.37, tPluck, 5, true, true, true, false);
        var qReduced = LuoxiaBowView.inspectSunsetQuads(fPluck, 0.37, tPluck, 5, true, true, true, true);
        assertValidQuads(h, qBase, "Luoxia base sunset pluck");
        assertValidQuads(h, qLinked, "Luoxia linked sunset pluck");
        assertValidQuads(h, qReduced, "Luoxia reduced sunset pluck");
        h.assertTrue(qLinked.size() > qBase.size(), "Luoxia live chase stacks/dusk mark enrich sunset feathers");
        h.assertTrue(qReduced.size() < qLinked.size(), "Luoxia reduced motion simplifies feathers");

        // Real bow draw cancels inspect immediately.
        proto.inspect(100.0);
        proto.accept(new LuoxiaBowPosePayload(UUID.randomUUID(), 1, 0, Phase.DRAW, 0, 11, 11, 0, 0, 120), 120.0);
        h.assertTrue(!proto.inspecting(120.0), "Real Luoxia DRAW payload immediately cancels inspect");
    }

    private static void verifyKeheng(ClientAssertions h) {
        // Verify 4 discrete watchmaker escapement steps.
        h.assertTrue(KehengView.escapementStep(0.10) == 0.0
                        && Math.abs(KehengView.escapementStep(0.25) - 1.0) < 0.05
                        && Math.abs(KehengView.escapementStep(0.35) - 2.0) < 0.05
                        && Math.abs(KehengView.escapementStep(0.45) - 3.0) < 0.05
                        && Math.abs(KehengView.escapementStep(0.56) - 4.0) < 0.05,
                "Keheng watchmaker escapement ticks cleanly across 4 discrete beats");

        var startRight = KehengView.inspectItemMatrix(0.0, false);
        var endRight = KehengView.inspectItemMatrix(1.0, false);
        h.assertTrue(startRight.equals(endRight, 1e-4f), "Keheng 360-degree salute returns cleanly to idle matrix");

        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(KehengView.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double u = (double) i / steps;
                var right = KehengView.inspectItemMatrix(u, false);
                var left = KehengView.inspectItemMatrix(u, true);
                assertFinitePositive(h, right, left, "Keheng inspect fps=" + fps);
                assertMirrorPoint(h, right, left, new Vector3f(0, 0, 0), 1e-4f, "Keheng origin mirror");
                assertMirrorPoint(h, right, left, new Vector3f(0, (30f - 8f) / 16f, 0), 1e-4f, "Keheng tip mirror");
                var rg = right.getTranslation(new Vector3f());
                var rt = right.transformPosition(new Vector3f(0, (30f - 8f) / 16f, 0));
                h.assertTrue(rg.z <= -.50f && rt.z <= -.50f, "Keheng inspect clears near clip");
                // Keep central crosshair cone clear on right hand.
                double sx = rt.x / (-rt.z), sy = rt.y / (-rt.z);
                h.assertTrue(Math.abs(sx) > 0.05 || Math.abs(sy) > 0.05,
                        "Keheng inspect needle tip never blocks dead-center crosshair (sx=" + sx + ", sy=" + sy + ")");
                h.assertTrue(right.equals(KehengView.inspectItemMatrix(u, false), 1e-6f),
                        "Keheng inspect single-frame idempotence");
            }
        }
        var matDial = KehengView.inspectItemMatrix(0.36, false);
        var qDialBase = KehengView.inspectChronoQuads(matDial, 0.36, 30.0, 0, false, false, false, 0, false);
        var qDialLinked = KehengView.inspectChronoQuads(matDial, 0.36, 30.0, 3, true, true, true, 4, false);
        var qDialReduced = KehengView.inspectChronoQuads(matDial, 0.36, 30.0, 3, true, true, true, 4, true);
        assertValidQuads(h, qDialBase, "Keheng base dial");
        assertValidQuads(h, qDialLinked, "Keheng linked dial");
        assertValidQuads(h, qDialReduced, "Keheng reduced dial");
        h.assertTrue(!qDialLinked.equals(qDialBase), "Keheng live marks/theft modify chronometric dial");
        h.assertTrue(qDialReduced.size() < qDialLinked.size(), "Keheng reduced motion simplifies dial");

        var matSalute = KehengView.inspectItemMatrix(0.72, false);
        var qSalute = KehengView.inspectChronoQuads(matSalute, 0.72, 52.0, 3, true, false, true, 2, false);
        assertValidQuads(h, qSalute, "Keheng salute tip-chime");
    }

    private static void assertFinitePositive(ClientAssertions h, Matrix4f right, Matrix4f left, String label) {
        h.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0 && left.determinant() > 0,
                label + " finite and positive-handed");
    }

    private static void assertMirrorPoint(ClientAssertions h, Matrix4f right, Matrix4f left,
                                          Vector3f local, float eps, String label) {
        var rp = right.transformPosition(new Vector3f(local));
        var lp = left.transformPosition(new Vector3f(local));
        h.assertTrue(Math.abs(rp.x + lp.x) < eps && Math.abs(rp.y - lp.y) < eps && Math.abs(rp.z - lp.z) < eps,
                label + " right=" + rp + " left=" + lp);
    }

    private static void assertValidQuads(ClientAssertions h, List<Quad> quads, String label) {
        h.assertTrue(!quads.isEmpty(), label + " emits non-empty quads");
        for (var q : quads) {
            h.assertTrue(Double.isFinite(q.a().x) && Double.isFinite(q.a().y) && Double.isFinite(q.a().z)
                            && Double.isFinite(q.c().x) && Double.isFinite(q.c().y) && Double.isFinite(q.c().z)
                            && q.a().z < -0.10 && q.c().z < -0.10
                            && q.alpha() > 0f && q.alpha() <= 1f,
                    label + " quad vertices finite, ahead of near-clip, and bounded alpha");
        }
    }
}
