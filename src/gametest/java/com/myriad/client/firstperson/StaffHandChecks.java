package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.hanze.IceVfxGeometry;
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
        verifyFrostInspect(h);
        verifyIceVfxGeometry(h);
    }

    private static void verifyFrostInspect(GameTestHelper h) {
        var herb = new StaffHandMotion(false);
        h.assertTrue(!herb.inspect(10.0), "Qingluo staff does not use Hanze frost inspect");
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
