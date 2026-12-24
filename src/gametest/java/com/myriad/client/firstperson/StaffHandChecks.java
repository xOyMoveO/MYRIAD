package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.hanze.IceVfxGeometry;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.client.firstperson.hand.StaffHandMotion;
import com.myriad.client.firstperson.hand.StaffHandRig;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import java.util.HashSet;
import java.util.List;
import static com.myriad.character.ability.StaffHandCues.*;

public final class StaffHandChecks {
    private StaffHandChecks() {}

    public static void verify(GameTestHelper h) {
        for (boolean frost : new boolean[] {true, false}) {
            var m = new StaffHandMotion(frost);
            var poses = new HashSet<StaffHandMotion.Pose>();
            var idle = m.pose(0);
            for (int skill = 2; skill <= 7; skill++) {
                m.reset();
                m.cue(skill, CAST, 0, 12, 0, 12);
                h.assertTrue(m.pose(0).equals(idle), "Starts continuously from the current pose");
                poses.add(m.pose(1.5));
                for (double age = 0; age <= 12; age += .25) {
                    var pose = m.pose(age);
                    for (boolean mirror : new boolean[] {false, true}) {
                        for (boolean slim : new boolean[] {false, true}) {
                            var wrist = StaffHandRig.arm(pose, mirror, false, slim, .21f);
                            float x = (slim ? .5f : 1f) / 16 * (mirror ? -1 : 1);
                            var actual = wrist.transformPosition(new Vector3f(-x, .5f, 0));
                            var item = StaffHandRig.item(pose, frost, mirror, .21f).getTranslation(new Vector3f());
                            h.assertTrue(actual.distance(item) < 1e-5, "The item's origin stays on the palm");
                            h.assertTrue(item.z < -.9f && item.y < -.4f, "Grip stays below the center of view");
                        }
                    }
                }
                h.assertTrue(m.pose(12).equals(idle), "Release returns to idle");
            }
            h.assertTrue(poses.size() == 6, "Distinct active poses");
            for (int i = 0; i < 4; i++) {
                m.cue(0, BASIC, 16 + i * 12, 9, 0, 12);
                h.assertTrue(m.combo() == i % 3, "Three confirmed launches rotate the combo");
            }
            m.cue(0, BASIC, 120, 9, 0, 12);
            h.assertTrue(m.combo() == 0, "Pause restarts combo");
            m.cue(4, AIM, 133, 7, 0, 12);
            var ready = m.pose(136);
            h.assertTrue(!ready.equals(idle), "Aim has its own pose");
            m.cue(4, STOP, 136, 7, 0, 12);
            h.assertTrue(m.pose(136).equals(ready) && m.pose(140).equals(idle), "Cancel settles without release");
            m.cue(4, AIM, 141, 7, 0, 12);
            h.assertTrue(m.pose(148).equals(idle), "Lost refresh cannot hold pose indefinitely");
        }
        verifyFrostSilhouettesAndCastLight(h);
        verifyHerbSilhouettes(h);
        verifyFrostInspect(h);
        verifyIceVfxGeometry(h);
        verifyHerbVfxGeometry(h);
    }

    private static void verifyFrostInspect(GameTestHelper h) {
        var herb = new StaffHandMotion(false);
        h.assertTrue(herb.inspect(10.0) && herb.inspecting(10.0), "Qingluo staff has its own dedicated herb inspect");
        h.assertTrue(!herb.pose(26.0).equals(new StaffHandMotion(true).pose(26.0)),
                "Qingluo herb inspect uses distinct choreography from Hanze frost inspect");
        var m = new StaffHandMotion(true);
        var idle = StaffHandRig.item(m.pose(0), true, false, 0);
        h.assertTrue(m.inspect(10.0) && m.inspecting(10.0) && m.active(10.0), "Hanze inspect starts when idle");
        h.assertTrue(!m.inspect(16.0), "Duplicate Hanze inspect ignored while active");
        h.assertTrue(!Double.isFinite(m.releaseAge(25.0)), "Hanze inspect does not fire cast light");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(StaffHandMotion.FROST_INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + StaffHandMotion.FROST_INSPECT_DURATION * i / steps;
                var pose = m.pose(t);
                var right = StaffHandRig.item(pose, true, false, 0);
                var left = StaffHandRig.item(pose, true, true, 0);
                h.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0 && left.determinant() > 0,
                        "Hanze inspect finite and positive-handed at fps=" + fps);
                var rg = right.getTranslation(new Vector3f());
                var lg = left.getTranslation(new Vector3f());
                h.assertTrue(Math.abs(rg.x + lg.x) < 1e-5f && Math.abs(rg.y - lg.y) < 1e-5f && Math.abs(rg.z - lg.z) < 1e-5f,
                        "Hanze inspect bilateral grip mirror");
                var rt = right.transformPosition(new Vector3f(0, 1.10f, 0));
                var lt = left.transformPosition(new Vector3f(0, 1.10f, 0));
                h.assertTrue(Math.abs(rt.x + lt.x) < 1e-4f && Math.abs(rt.y - lt.y) < 1e-4f && Math.abs(rt.z - lt.z) < 1e-4f,
                        "Hanze inspect bilateral crown mirror");
                h.assertTrue(rg.z <= -.25f && rt.z < -.10f && pose.palm().y <= -1.20,
                        "Hanze inspect clears near plane and keeps offhand hidden");
                h.assertTrue(right.equals(StaffHandRig.item(m.pose(t), true, false, 0), 1e-6f),
                        "Hanze inspect single-frame idempotence");
            }
        }
        h.assertTrue(!m.inspecting(10.0 + StaffHandMotion.FROST_INSPECT_DURATION)
                && StaffHandRig.item(m.pose(10.0 + StaffHandMotion.FROST_INSPECT_DURATION), true, false, 0).equals(idle, 1e-5f),
                "Hanze inspect returns cleanly to idle");
        m.inspect(100.0);
        var before = StaffHandRig.item(m.pose(124.0), true, false, 0);
        m.cue(0, BASIC, 124.0, 9, 0, 12);
        h.assertTrue(!m.inspecting(124.0) && StaffHandRig.item(m.pose(124.0), true, false, 0).equals(before, 1e-4f),
                "Hanze cast/basic interrupts inspect continuously");
        m.reset();
        m.inspect(200.0);
        var preCancel = m.pose(222.0);
        m.cancelInspect(222.0);
        h.assertTrue(m.pose(222.0).equals(preCancel) && m.pose(226.0).equals(StaffHandMotion.FROST_IDLE),
                "Hanze inspect cancel eases smoothly to idle");
    }

    private static void verifyFrostSilhouettesAndCastLight(GameTestHelper h) {
        var m = new StaffHandMotion(true);
        var idle = m.pose(0);

        // Sample peak beat poses for ordinary basic, volley shots 0/1/2, wall raise (W), and charge (E-A HOLD).
        m.reset(); m.cue(0, BASIC, 0, 9, 0, 12); var basic0 = m.pose(0.95);
        m.reset(); m.cue(2, CAST, 0, 7, 0, 12); var v0 = m.pose(0.95);
        m.reset(); m.cue(2, CAST, 0, 7, 1, 12); var v1 = m.pose(0.95);
        m.reset(); m.cue(2, CAST, 0, 7, 2, 12); var v2 = m.pose(0.95);
        h.assertTrue(m.pose(8.5).equals(idle), "Heavy 3rd icicle finishes after 8.5 ticks");
        m.reset(); m.cue(3, CAST, 0, 12, 0, 12); var brace = m.pose(0.95);
        h.assertTrue(m.pose(10.5).equals(idle), "Wall raise (BRACE) finishes after 10.5 ticks");
        m.reset(); m.cue(4, HOLD, 0, 8, 0.0, 12); m.cue(4, HOLD, 2, 8, 1.0, 12); var holdFull = m.pose(5.0);
        m.reset(); m.cue(4, CAST, 0, 12, 0, 12); var zero = m.pose(0.95);

        double dV2V0 = axisAngleDeg(v2.axis(), v0.axis());
        double dV2V1 = axisAngleDeg(v2.axis(), v1.axis());
        double dV2Basic = axisAngleDeg(v2.axis(), basic0.axis());
        double dBraceV2 = axisAngleDeg(brace.axis(), v2.axis());
        double dBraceBasic = axisAngleDeg(brace.axis(), basic0.axis());
        double dBraceHold = axisAngleDeg(brace.axis(), holdFull.axis());
        double dBraceZero = axisAngleDeg(brace.axis(), zero.axis());

        h.assertTrue(dV2V0 >= 18.0 && dV2V1 >= 18.0 && dV2Basic >= 14.0,
                "Heavy 3rd icicle silhouette distinct from shots 0/1 and basic: " + dV2V0 + "/" + dV2V1 + "/" + dV2Basic);
        h.assertTrue(brace.axis().normalize().y > 0.85
                        && dBraceV2 >= 40.0 && dBraceBasic >= 35.0 && dBraceHold >= 35.0 && dBraceZero >= 30.0,
                "Wall raise (BRACE) stays upright and clearly distinct from shots/charge/plant");
        h.assertTrue(holdFull.grip().y < idle.grip().y - 0.06 && holdFull.grip().x < idle.grip().x - 0.12,
                "E-A HOLD compresses inward and lower than idle");

        // Verify lower-edge WeaponCastLight stays completely clear of crosshair across all Frost actions.
        double maxLightY = Double.NEGATIVE_INFINITY;
        double maxNdcY = Double.NEGATIVE_INFINITY;
        double tanHalfFov = Math.tan(Math.toRadians(35));
        float attachY = (float) StaffHandMotion.FROST_LIGHT_Y;
        float len = (float) StaffHandMotion.FROST_LIGHT_LEN;
        int[][] cases = {{0, BASIC, 0}, {2, CAST, 0}, {2, CAST, 1}, {2, CAST, 2},
                {3, CAST, 0}, {4, CAST, 0}, {5, CAST, 0}, {6, CAST, 0}, {7, CAST, 0}};
        for (int[] c : cases) {
            for (boolean mirror : new boolean[] {false, true}) {
                m.reset();
                m.cue(c[0], c[1], 0, 12, c[2], 12);
                for (double age = 0; age <= 2.5; age += 0.25) {
                    var pose = m.pose(age);
                    var model = StaffHandRig.item(pose, true, mirror, 0f);
                    var at = model.transformPosition(new Vector3f(0, attachY, 0), new Vector3f());
                    var dir = model.transformDirection(new Vector3f(0, -1, 0), new Vector3f()).normalize();
                    var tail = new Vector3f(at).fma(-len * 0.3f, dir);
                    var tip = new Vector3f(at).fma(len * (0.6f + (float) (age / 2.5)), dir);
                    for (Vector3f pt : new Vector3f[] {tail, at, tip}) {
                        double ndcY = pt.y / (-pt.z * tanHalfFov);
                        maxLightY = Math.max(maxLightY, pt.y);
                        maxNdcY = Math.max(maxNdcY, ndcY);
                        h.assertTrue(pt.z < -0.2f && pt.y < -0.20f && ndcY < -0.15,
                                "Frost WeaponCastLight stays at lower edge off crosshair; skill=" + c[0]
                                        + " mirror=" + mirror + " pt=" + pt + " ndcY=" + ndcY);
                    }
                }
            }
        }
        System.out.printf("[MYRIAD-STAFF-HAND] PASS frost silhouettes (v2-v0=%.1fdeg v2-v1=%.1fdeg brace-v2=%.1fdeg brace-hold=%.1fdeg) maxLightY=%.3f maxNdcY=%.3f%n",
                dV2V0, dV2V1, dBraceV2, dBraceHold, maxLightY, maxNdcY);
    }

    private static void verifyHerbSilhouettes(GameTestHelper h) {
        var m = new StaffHandMotion(false);
        var idle = m.pose(0);

        m.reset(); m.cue(0, BASIC, 0, 9, 0, 12); var basic0 = m.pose(1.4);
        m.reset(); m.cue(2, CAST, 0, 12, 0, 12); var dew = m.pose(1.4);
        m.reset(); m.cue(2, SELF, 0, 12, 0, 12); var dewIn = m.pose(1.4);
        m.reset(); m.cue(3, CAST, 0, 12, 0, 12); var seed = m.pose(1.4);
        m.reset(); m.cue(5, CAST, 0, 12, 0, 12); var threadCast = m.pose(1.4);
        m.reset(); m.cue(5, AIM, 0, 10, 0, 12);
        var threadHold1 = m.pose(4.0);
        m.cue(5, AIM, 6, 10, 0, 12);
        var threadHold2 = m.pose(10.0);
        h.assertTrue(threadHold1.equals(threadHold2), "E-B sustained AIM refresh keeps tether hold steady");
        m.cue(5, STOP, 10, 7, 0, 12);
        h.assertTrue(m.pose(10.0).equals(threadHold2) && m.pose(13.5).equals(idle),
                "E-B tether STOP settles cleanly to idle without jump");

        for (int skill : new int[]{0, 2, 3, 6, 7}) {
            for (int fps : new int[]{30, 60, 120}) {
                m.reset();
                m.cue(5, AIM, 8, 7, 0, 12);
                m.cue(skill, skill == 0 ? BASIC : CAST, 11, 12, 0, 12);
                m.cue(5, AIM, 12, 7, 0, 12);
                for (double now = 12; now < 14; now += 20.0 / fps) {
                    h.assertTrue(Math.abs(m.releaseAge(now) - (now - 11)) < 1e-5
                                    && m.pose(now).equals(m.pose(now)) && Double.isFinite(m.pose(now).axis().length()),
                            "Tether cannot steal active release at " + fps + " fps, skill " + skill);
                }
                m.cue(5, AIM, 24, 7, 0, 12);
                h.assertTrue(m.pose(27).equals(threadHold1), "Thread resumes after release");
            }
        }

        double dSeedDew = axisAngleDeg(seed.axis(), dew.axis());
        double dSeedBasic = axisAngleDeg(seed.axis(), basic0.axis());
        double dDewBasic = axisAngleDeg(dew.axis(), basic0.axis());
        double dDewSelf = axisAngleDeg(dew.axis(), dewIn.axis());
        double dThreadDew = axisAngleDeg(threadHold1.axis(), dew.axis());
        double dThreadSeed = axisAngleDeg(threadHold1.axis(), seed.axis());
        double dThreadCastDew = axisAngleDeg(threadCast.axis(), dew.axis());

        h.assertTrue(seed.axis().normalize().y < -0.35 && seed.grip().y < idle.grip().y - 0.12
                        && dSeedDew >= 30.0 && dSeedBasic >= 40.0,
                "W BriarSeed plants downward with distinct drop/axis vs Q/basic: dSeedDew=" + dSeedDew + " dSeedBasic=" + dSeedBasic);
        h.assertTrue(dew.axis().normalize().z < -0.90 && dDewBasic >= 20.0 && dDewSelf >= 50.0
                        && dewIn.grip().z > dew.grip().z + 0.20,
                "Q VerdantDew points forward vs basic and draws inward on self-heal: dDewBasic=" + dDewBasic + " dDewSelf=" + dDewSelf);
        h.assertTrue(dThreadDew >= 50.0 && dThreadSeed >= 70.0 && dThreadCastDew >= 35.0
                        && threadHold1.grip().x > idle.grip().x + 0.10,
                "E-B LifeThread sustained AIM hold stays distinct from Q and W: dThreadDew=" + dThreadDew + " dThreadSeed=" + dThreadSeed);

        for (StaffHandMotion.Pose pose : new StaffHandMotion.Pose[] {basic0, dew, dewIn, seed, threadCast, threadHold1}) {
            for (boolean mirror : new boolean[] {false, true}) {
                for (boolean slim : new boolean[] {false, true}) {
                    var wrist = StaffHandRig.arm(pose, mirror, false, slim, .21f);
                    float x = (slim ? .5f : 1f) / 16 * (mirror ? -1 : 1);
                    var actual = wrist.transformPosition(new Vector3f(-x, .5f, 0));
                    var itemMat = StaffHandRig.item(pose, false, mirror, .21f);
                    var item = itemMat.getTranslation(new Vector3f());
                    h.assertTrue(Float.isFinite(item.x) && Float.isFinite(item.y) && Float.isFinite(item.z)
                                    && Float.isFinite(actual.x) && Float.isFinite(actual.y) && Float.isFinite(actual.z),
                            "Herb pose transforms stay finite");
                    h.assertTrue(actual.distance(item) < 1e-5 && item.z < -.9f && item.y < -.4f,
                            "Herb pose stays palm-locked and below crosshair: mirror=" + mirror + " slim=" + slim + " item=" + item);
                }
            }
            // ADR 0009 sagittal left/right mirror invariant.
            var rightItem = StaffHandRig.item(pose, false, false, .21f).getTranslation(new Vector3f());
            var leftItem = StaffHandRig.item(pose, false, true, .21f).getTranslation(new Vector3f());
            h.assertTrue(Math.abs(leftItem.x + rightItem.x) < 1e-5
                            && Math.abs(leftItem.y - rightItem.y) < 1e-5
                            && Math.abs(leftItem.z - rightItem.z) < 1e-5,
                    "Herb left/right mirror invariant holds: right=" + rightItem + " left=" + leftItem);
        }
        // ADR 0009 60fps continuous transition check: CAST -> AIM (at t=8) -> refresh (t=12) -> STOP (t=16) -> idle -> reset.
        m.reset();
        m.cue(5, CAST, 0, 10, 0, 12);
        var prevGrip = m.pose(0).grip();
        for (double t = 1.0 / 3.0; t <= 20.0; t += 1.0 / 3.0) {
            if (Math.abs(t - 8.0) < 0.01) m.cue(5, AIM, t, 7, 0, 12);
            if (Math.abs(t - 12.0) < 0.01) m.cue(5, AIM, t, 7, 0, 12);
            if (Math.abs(t - 16.0) < 0.01) m.cue(5, STOP, t, 7, 0, 12);
            var curGrip = m.pose(t).grip();
            h.assertTrue(curGrip.distanceTo(prevGrip) < 0.25,
                    "60fps E-B CAST->AIM->STOP transition stays continuous at t=" + t);
            prevGrip = curGrip;
        }
        h.assertTrue(m.pose(20.0).equals(idle), "E-B returns to idle after STOP");
        m.cue(5, AIM, 30, 10, 0, 12);
        m.reset();
        h.assertTrue(m.pose(31).equals(idle), "reset() immediately returns staff motion to idle");
        System.out.printf("[MYRIAD-STAFF-HAND] PASS herb silhouettes (seed-dew=%.1fdeg seed-basic=%.1fdeg dew-basic=%.1fdeg dew-self=%.1fdeg thread-dew=%.1fdeg thread-seed=%.1fdeg)%n",
                dSeedDew, dSeedBasic, dDewBasic, dDewSelf, dThreadDew, dThreadSeed);
    }

    private static void verifyIceVfxGeometry(GameTestHelper h) {
        Vec3 origin = new Vec3(0, 10, 0);
        // 1. Heavy 3rd icicle vs normal icicle flight mesh.
        var lightFlight = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 6, 2, AbilityVfxGeometry.FLIGHT, origin, origin.add(0, 0, 1.5),
                0.22f, 0f, 3, 1, false, 1), 0.5f, false);
        var heavyFlight = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 6, 2, AbilityVfxGeometry.FLIGHT, origin, origin.add(0, 0, 1.5),
                0.38f, IceVfxGeometry.ANGLE_HEAVY_ICICLE, 3, 1, false, 2), 0.5f, false);
        h.assertTrue(heavyFlight.size() > lightFlight.size() && maxSpread(heavyFlight, origin) > maxSpread(lightFlight, origin),
                "Heavy 3rd icicle renders thicker/richer mesh than light icicle");

        // 2. Frost stack pips (1 vs 2) stay below head/health bar.
        var stack1 = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 6, 0, AbilityVfxGeometry.BURST, origin, origin.add(0, 0, 1),
                0.39f, IceVfxGeometry.ANGLE_STACK_BASE + 1, 3, 1, false), 0.5f, false);
        var stack2 = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 6, 0, AbilityVfxGeometry.BURST, origin, origin.add(0, 0, 1),
                0.39f, IceVfxGeometry.ANGLE_STACK_BASE + 2, 3, 1, false), 0.5f, false);
        h.assertTrue(stack2.size() > stack1.size() && maxRelY(stack2, origin.y) < 1.1,
                "Frost stack pips scale per stack and remain below overhead health bar");

        // 3. Root shackle strictly at ankles (y <= 0.40); brittle cracks strictly on torso (0.45..1.55).
        var rootCuff = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 6, 0, AbilityVfxGeometry.SEAL, origin, origin.add(0, 0, 1),
                0.48f, IceVfxGeometry.ANGLE_ROOT_SHACKLE, 3, 1, false), 0.5f, false);
        var brittleCrack = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 6, 0, AbilityVfxGeometry.BURST, origin, origin.add(0, 0, 1),
                0.48f, IceVfxGeometry.ANGLE_BRITTLE_CRACK, 3, 1, false), 0.5f, false);
        h.assertTrue(!rootCuff.isEmpty() && maxRelY(rootCuff, origin.y) <= 0.40,
                "Root shackle sits strictly at ankle height");
        h.assertTrue(!brittleCrack.isEmpty() && minRelY(brittleCrack, origin.y) >= 0.40
                        && maxRelY(brittleCrack, origin.y) <= 1.55,
                "Brittle torso cracks stay on torso without covering health bar");

        // 4. Shield shells (P-B v=1, W v=3, U-B v=7) sit below head/health bar and differ from brittle cracks.
        for (int v : new int[] {1, 3, 7}) {
            var shield = AbilityVfxGeometry.build(new AbilityVfxPayload(
                    1, 2, 6, v, AbilityVfxGeometry.SHIELD, origin, origin.add(0, 1.7, 0),
                    0.65f, 0f, 8, 1, false), 0.5f, false);
            h.assertTrue(!shield.isEmpty() && maxRelY(shield, origin.y) <= 1.55
                            && maxRadialXZ(shield, origin) > maxRadialXZ(brittleCrack, origin) + 0.15,
                    "Shield shell v=" + v + " sits outside brittle torso cracks and below health bar");
        }

        // 5. 3-stack snap vs direct freeze flashes differ.
        var snapStack = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 6, 0, AbilityVfxGeometry.BURST, origin, origin.add(0, 0, 1),
                0.56f, IceVfxGeometry.ANGLE_FREEZE_SNAP_STACK, 7, 1, false), 0.5f, false);
        var snapDirect = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 6, 0, AbilityVfxGeometry.BURST, origin, origin.add(0, 0, 1),
                0.56f, IceVfxGeometry.ANGLE_FREEZE_DIRECT, 7, 1, false), 0.5f, false);
        h.assertTrue(!snapStack.equals(snapDirect) && maxRelY(snapDirect, origin.y) <= 1.75,
                "Direct freeze flash is distinct from 3-stack freeze snap");

        // 6. E-B 60deg / 6b fan sector along +Z and diagonal (1,0,1): strictly forward cone, never a full ring!
        for (Vec3 dir : new Vec3[] {new Vec3(0, 0, 1), new Vec3(1, 0, 1).normalize()}) {
            var arc = AbilityVfxGeometry.build(new AbilityVfxPayload(
                    1, -1, 6, 5, AbilityVfxGeometry.ARC, origin.add(0, 0.7, 0), origin.add(dir).add(0, 0.7, 0),
                    6.0f, 60.0f, 10, 1, false), 2.0f, false);
            h.assertTrue(!arc.isEmpty(), "E-B fan arc emits quads");
            double maxDist = 0;
            for (var q : arc) {
                for (Vec3 pt : new Vec3[] {q.a(), q.b(), q.c(), q.d()}) {
                    Vec3 flat = pt.subtract(origin).multiply(1, 0, 1);
                    double len = flat.length();
                    maxDist = Math.max(maxDist, len);
                    if (len > 0.4) {
                        double dot = flat.normalize().dot(dir);
                        h.assertTrue(dot >= Math.cos(Math.toRadians(36.0)),
                                "E-B fan vertex stays inside forward 60deg cone (dot=" + dot + ", dir=" + dir + ")");
                    }
                }
            }
            h.assertTrue(maxDist >= 5.8 && maxDist <= 6.5, "E-B fan extends to ~6 blocks; maxDist=" + maxDist);
        }
        System.out.printf("[MYRIAD-ICE-VFX] PASS heavy=%d light=%d rootMaxY=%.2f brittleY=[%.2f,%.2f]%n",
                heavyFlight.size(), lightFlight.size(), maxRelY(rootCuff, origin.y),
                minRelY(brittleCrack, origin.y), maxRelY(brittleCrack, origin.y));
    }

    private static void verifyHerbVfxGeometry(GameTestHelper h) {
        Vec3 origin = new Vec3(0, 10, 0);

        // 1. Bud SEAL angle encoding stays strictly within AbilityVfxPayload.valid() bounds [0..363].
        h.assertTrue(HerbVfxGeometry.encodeBudAngle(99.6f, false) < HerbVfxGeometry.encodeBudAngle(100f, false),
                "Fractional growth cannot display a ripe heart before server maturity");
        var lifetime = new com.myriad.character.ability.AbilityVisualLifetime();
        for (int kind : new int[]{AbilityVfxGeometry.SEAL, AbilityVfxGeometry.BEAM, AbilityVfxGeometry.SHIELD}) {
            int variant = kind == AbilityVfxGeometry.SEAL ? 3 : kind == AbilityVfxGeometry.BEAM ? 5 : 7;
            var old = new AbilityVfxPayload(1, 2, 7, variant, kind, origin, origin, 1, 220, 9, 4, false, 41);
            var next = new AbilityVfxPayload(1, 2, 7, variant, kind, origin, origin, 1, 221, 9, 5, false, 41);
            var other = new AbilityVfxPayload(1, 2, 7, variant, kind, origin, origin, 1, 0, 9, 5, false, 42);
            var ordinary = new AbilityVfxPayload(1, 2, 7, variant, kind, origin, origin, 1, 0, 9, 5, false);
            h.assertTrue(HerbVfxGeometry.replaces(next, old) && !HerbVfxGeometry.replaces(next, other)
                    && !HerbVfxGeometry.replaces(next, ordinary) && !HerbVfxGeometry.replaces(ordinary, next),
                    "Only the same visual instance is refreshed");
            lifetime.end(new AbilityVfxPayload(1, -1, 7, variant, AbilityVfxGeometry.CANCEL,
                    origin, origin, 0, 2, 1, 6, false, 41), 6);
            h.assertTrue(lifetime.finished(old, 6) && lifetime.finished(next, 6) && !lifetime.finished(other, 6),
                    "Retired instances reject queued frames without clearing siblings");
        }
        int angUnripe = HerbVfxGeometry.encodeBudAngle(0f, false);
        int angHalf = HerbVfxGeometry.encodeBudAngle(50f, false);
        int angRipe = HerbVfxGeometry.encodeBudAngle(100f, false);
        int angProtected = HerbVfxGeometry.encodeBudAngle(50f, true);
        var pUnripe = new AbilityVfxPayload(1, -1, 7, 3, AbilityVfxGeometry.SEAL, origin, origin, 0.8f, angUnripe, 8, 1, false);
        var pHalf = new AbilityVfxPayload(1, -1, 7, 3, AbilityVfxGeometry.SEAL, origin, origin, 0.8f, angHalf, 8, 1, false);
        var pRipe = new AbilityVfxPayload(1, -1, 7, 3, AbilityVfxGeometry.SEAL, origin, origin, 0.8f, angRipe, 8, 1, false);
        var pProtected = new AbilityVfxPayload(1, -1, 7, 3, AbilityVfxGeometry.SEAL, origin, origin, 0.8f, angProtected, 8, 1, false);
        for (int variant : new int[] {2, 3, 5}) {
            var vp = new AbilityVfxPayload(1, -1, 7, variant, AbilityVfxGeometry.SEAL, origin, origin, 0.8f, angUnripe, 8, 1, false);
            h.assertTrue(vp.valid() && HerbVfxGeometry.isBudSeal(vp),
                    "Bud SEAL valid and recognized for variant=" + variant);
        }

        var unripe = AbilityVfxGeometry.build(pUnripe, 0.5f, false);
        var half = AbilityVfxGeometry.build(pHalf, 0.5f, false);
        var ripe = AbilityVfxGeometry.build(pRipe, 0.5f, false);
        var ripeReduced = AbilityVfxGeometry.build(pRipe, 0.5f, true);
        var prot = AbilityVfxGeometry.build(pProtected, 0.5f, false);
        h.assertTrue(!unripe.isEmpty() && !half.equals(unripe) && ripe.size() > unripe.size(),
                "Unripe vs half-grown vs ripe bud SEAL geometries differ and ripe adds flower crown");
        h.assertTrue(ripeReduced.size() < ripe.size() && !ripeReduced.isEmpty(),
                "Reduced motion simplifies ripe bud SEAL while keeping readable silhouette");
        h.assertTrue(prot.size() > half.size() && maxRadialXZ(prot, origin) > maxRadialXZ(half, origin) + 0.1,
                "Stomp-protected bud adds protective rim quads outside unprotected bud");

        // 2. Bloom (ANGLE_BUD_BLOOM) vs stomp (ANGLE_BUD_STOMP) vs growth (ANGLE_BUD_GROWTH).
        var bloom = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 3, AbilityVfxGeometry.BURST, origin, origin, 4.5f, HerbVfxGeometry.ANGLE_BUD_BLOOM, 16, 1, false), 8f, false);
        var stomp = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 3, AbilityVfxGeometry.BURST, origin, origin, 0.9f, HerbVfxGeometry.ANGLE_BUD_STOMP, 10, 1, false), 5f, false);
        var growth = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 2, AbilityVfxGeometry.BURST, origin, origin, 0.9f, HerbVfxGeometry.ANGLE_BUD_GROWTH, 10, 1, false), 5f, false);
        h.assertTrue(bloom.size() > stomp.size() && maxRadialXZ(bloom, origin) > maxRadialXZ(stomp, origin) + 1.0,
                "Bloom BURST expands wide flower ring distinct from stomp");
        h.assertTrue(!stomp.equals(growth) && maxRadialXZ(growth, origin) < 1.25,
                "Growth pulse stays localized and distinct from stomp");

        // 3. BorrowedLife WARD vs OVERDRAFT vs SURVIVE geometry.
        var ward = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 7, 7, AbilityVfxGeometry.SHIELD, origin, origin.add(0, 1.7, 0), 0.85f, HerbVfxGeometry.ANGLE_WARD_RING, 8, 1, false), 1f, false);
        var overdraft = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, 2, 7, 7, AbilityVfxGeometry.SHIELD, origin, origin.add(0, 1.7, 0), 0.90f, HerbVfxGeometry.ANGLE_OVERDRAFT_RING, 6, 1, false), 1f, false);
        var survive = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 7, AbilityVfxGeometry.BURST, origin, origin, 2.2f, HerbVfxGeometry.ANGLE_SURVIVE_BURST, 14, 1, false), 4f, false);
        h.assertTrue(!ward.isEmpty() && !overdraft.isEmpty() && !ward.equals(overdraft),
                "BorrowedLife WARD and OVERDRAFT rings render distinct silhouettes");
        h.assertTrue(!survive.isEmpty() && maxRadialXZ(survive, origin) > maxRadialXZ(ward, origin) + 0.3,
                "BorrowedLife SURVIVE burst expands beyond ward ring");

        // 4. LifeThread tether vs relay vs rescue geometry.
        Vec3 far = origin.add(0, 0, 8);
        var tether = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 5, AbilityVfxGeometry.BEAM, origin, far, 0.12f, HerbVfxGeometry.ANGLE_THREAD_TETHER, 8, 1, false), 2f, false);
        var relay = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 5, AbilityVfxGeometry.BEAM, origin, far, 0.12f, HerbVfxGeometry.ANGLE_THREAD_RELAY, 10, 1, false), 2f, false);
        var rescue = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 5, AbilityVfxGeometry.BEAM, origin, far, 0.16f, HerbVfxGeometry.ANGLE_THREAD_RESCUE, 12, 1, false), 2f, false);
        h.assertTrue(!tether.isEmpty() && !relay.isEmpty() && !rescue.isEmpty()
                        && !tether.equals(relay) && !relay.equals(rescue) && !tether.equals(rescue),
                "LifeThread tether, relay, and rescue beams have distinct geometries");

        // 5. P-B CHARGE bead count scales 1..3.
        var dew1 = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 1, AbilityVfxGeometry.CHARGE, origin, origin, 1f, 0f, 8, 1, false), 1f, false);
        var dew3 = AbilityVfxGeometry.build(new AbilityVfxPayload(
                1, -1, 7, 1, AbilityVfxGeometry.CHARGE, origin, origin, 3f, 0f, 8, 1, false), 1f, false);
        h.assertTrue(dew3.size() == dew1.size() * 3,
                "P-B CHARGE emits 2 quads per dew stack (1 vs 3): dew1=" + dew1.size() + " dew3=" + dew3.size());

        assertNoBlackTints(h, unripe, "unripe bud");
        assertNoBlackTints(h, half, "half bud");
        assertNoBlackTints(h, ripe, "ripe bud");
        assertNoBlackTints(h, ripeReduced, "ripe reduced bud");
        assertNoBlackTints(h, prot, "protected bud");
        assertNoBlackTints(h, bloom, "bloom burst");
        assertNoBlackTints(h, stomp, "stomp burst");
        assertNoBlackTints(h, growth, "growth pulse");
        assertNoBlackTints(h, ward, "ward ring");
        assertNoBlackTints(h, overdraft, "overdraft ring");
        assertNoBlackTints(h, survive, "survive burst");
        assertNoBlackTints(h, tether, "thread tether");
        assertNoBlackTints(h, relay, "thread relay");
        assertNoBlackTints(h, rescue, "thread rescue");
        assertNoBlackTints(h, dew1, "dew1");
        assertNoBlackTints(h, dew3, "dew3");

        boolean hasWarmOverdraft = false;
        for (var q : overdraft) {
            int rgb = q.color() & 0xFFFFFF;
            int r = (rgb >> 16) & 0xFF;
            int bl = rgb & 0xFF;
            if (r > 200 && r > bl + 60) {
                hasWarmOverdraft = true;
                break;
            }
        }
        h.assertTrue(hasWarmOverdraft, "OVERDRAFT ring carries unmistakable warm amber/crimson-amber tint");

        System.out.printf("[MYRIAD-HERB-VFX] PASS bud=%d/%d/%d prot=%d bloom=%d stomp=%d growth=%d ward=%d overdraft=%d survive=%d thread=%d/%d/%d%n",
                unripe.size(), half.size(), ripe.size(), prot.size(),
                bloom.size(), stomp.size(), growth.size(),
                ward.size(), overdraft.size(), survive.size(),
                tether.size(), relay.size(), rescue.size());
    }

    private static void assertNoBlackTints(GameTestHelper h, List<AbilityVfxGeometry.Quad> quads, String label) {
        h.assertTrue(!quads.isEmpty(), label + " emits quads");
        for (var q : quads) {
            int rgb = q.color() & 0xFFFFFF;
            h.assertTrue(rgb >= 0x101010, label + " contains dark/black tint (possible frame/tint swap): 0x"
                    + Integer.toHexString(rgb));
        }
    }

    private static double axisAngleDeg(Vec3 a, Vec3 b) {
        return Math.toDegrees(Math.acos(Math.clamp(a.normalize().dot(b.normalize()), -1.0, 1.0)));
    }

    private static double maxSpread(List<AbilityVfxGeometry.Quad> quads, Vec3 origin) {
        double max = 0;
        for (var q : quads)
            for (Vec3 pt : new Vec3[] {q.a(), q.b(), q.c(), q.d()})
                max = Math.max(max, Math.hypot(pt.x - origin.x, pt.y - origin.y));
        return max;
    }

    private static double minRelY(List<AbilityVfxGeometry.Quad> quads, double baseY) {
        double min = Double.POSITIVE_INFINITY;
        for (var q : quads)
            for (Vec3 pt : new Vec3[] {q.a(), q.b(), q.c(), q.d()})
                min = Math.min(min, pt.y - baseY);
        return min;
    }

    private static double maxRelY(List<AbilityVfxGeometry.Quad> quads, double baseY) {
        double max = Double.NEGATIVE_INFINITY;
        for (var q : quads)
            for (Vec3 pt : new Vec3[] {q.a(), q.b(), q.c(), q.d()})
                max = Math.max(max, pt.y - baseY);
        return max;
    }

    private static double maxRadialXZ(List<AbilityVfxGeometry.Quad> quads, Vec3 origin) {
        double max = 0;
        for (var q : quads)
            for (Vec3 pt : new Vec3[] {q.a(), q.b(), q.c(), q.d()})
                max = Math.max(max, Math.hypot(pt.x - origin.x, pt.z - origin.z));
        return max;
    }
}
