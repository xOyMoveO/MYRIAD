package com.myriad.client.firstperson;

import com.google.gson.JsonParser;
import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.firstperson.dagger.CenduSpearContact;
import com.myriad.client.firstperson.dagger.CenduSpearPrototype;
import com.myriad.client.firstperson.dagger.CenduSpearPrototype.Move;
import com.myriad.network.payload.AbilityVfxPayload;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.myriad.character.ability.AbilityVfxGeometry.BURST;

/**
 * Quantitative numerical gate for Cendu's camera-space spear kinematics and hit-stop fence.
 * Runs at 30 / 60 / 120 fps across REST, every Move, and real skill chains before rendering.
 */
public final class CenduSpearViewChecks {
    private static final float TAN_HALF_HUD_FOV = (float) Math.tan(Math.toRadians(35));

    private CenduSpearViewChecks() {}

    private static List<Vector3f> spearVertices() {
        try (var in = CenduSpearViewChecks.class.getResourceAsStream("/assets/myriad/models/item/liangchao_spear.json")) {
            if (in == null) throw new IllegalStateException("Missing liangchao_spear.json item model");
            var root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            var out = new ArrayList<Vector3f>();
            for (var element : root.getAsJsonArray("elements")) {
                var part = element.getAsJsonObject();
                if (part.has("rotation")) {
                    throw new IllegalStateException("Spear vertex checker requires rotation support if model adds cube rotations");
                }
                var from = part.getAsJsonArray("from");
                var to = part.getAsJsonArray("to");
                for (int i = 0; i < 8; i++) {
                    out.add(new Vector3f(
                            (i & 1) == 0 ? from.get(0).getAsFloat() : to.get(0).getAsFloat(),
                            (i & 2) == 0 ? from.get(1).getAsFloat() : to.get(1).getAsFloat(),
                            (i & 4) == 0 ? from.get(2).getAsFloat() : to.get(2).getAsFloat()));
                }
            }
            return out;
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Vector3f modelPoint(Matrix4f item, float x, float y, float z) {
        return item.transformPosition(new Vector3f(x / 16f - 0.5f, y / 16f - 0.5f, z / 16f - 0.5f));
    }

    private static Vector3f projectHud(Vector3f p) {
        float divisor = -2f * p.z * TAN_HALF_HUD_FOV;
        return new Vector3f(p.x / divisor, p.y / divisor, 0);
    }

    private static void verifyContactFence() {
        var c = new CenduSpearContact();
        // 1. Whiff leaves animationTime untouched and vibration at zero.
        c.start(-1, 100, 102.0, 104.5);
        equal("whiff follows swing", c.animationTime(106), 106);
        equal("whiff zero vibration", c.vibration(103), 0);

        // 2. Early basic receipt queues cleanly until contactOpen (0.85 tick hold).
        var basic = new CenduSpearContact();
        basic.start(-1, 100, 102.0, 104.5);
        basic.receiveBasic(100, 100.1);
        equal("basic early queued", basic.impactAge(101.9), -1);
        equal("basic opens at contactOpen", basic.impactAge(102.0), 0);
        equal("basic hold compresses 0.85 ticks at 90% loss", basic.animationTime(103.5), 103.5 - 0.9 * 0.85);
        if (Math.abs(basic.vibration(102.10625)) < 0.01) {
            throw new AssertionError("Confirmed basic hit should vibrate briefly");
        }
        equal("basic vibration stops after hold", basic.vibration(103.0), 0);

        // 3. Same-tick pre-arrival skill BURST (SpearCombat order) attaches ONLY to matching variant.
        checkPreArrival(2, true, 1.25);
        checkPreArrival(2, false, 0.85);
        checkPreArrival(7, true, 1.50);
        checkPreArrival(4, true, 1.35);

        // 4. Outer-edge R-A upgrade on same tick beats inner-edge hit.
        var sweep = new CenduSpearContact();
        sweep.receiveSkill(6, false, 200, 200.05);
        sweep.receiveSkill(6, true, 200, 200.05);
        sweep.start(6, 200.0, 202.0, 206.0);
        equal("outer sweep keeps heavy 1.50 hold", sweep.animationTime(204.0), 204.0 - 0.9 * 1.50);

        // 5. Wrong-variant pre-arrival receipt is discarded when a different variant starts.
        var mismatch = new CenduSpearContact();
        mismatch.receiveSkill(2, true, 300, 300.05);
        mismatch.start(5, 300.0, 302.0, 305.0);
        equal("wrong variant does not freeze", mismatch.impactAge(302.5), -1);

        // 6. Late receipt after first sample does not rewind weapon clock, and cancel fences stale stamps.
        var late = new CenduSpearContact();
        late.start(-1, 400, 402.0, 405.0);
        equal("prior frame before late hit", late.animationTime(403.0), 403.0);
        late.receiveBasic(401, 402.8);
        equal("late receipt stays monotonic", late.animationTime(403.0), 403.0);
        equal("late receipt activates forward", late.animationTime(404.0), 404.0 - 0.9 * 0.85);

        var fenced = new CenduSpearContact();
        fenced.start(2, 500, 502.0, 505.0);
        fenced.receiveSkill(2, true, 501, 501.1);
        fenced.cancel();
        fenced.start(-1, 503, 505.0, 507.0);
        fenced.receiveBasic(501, 503.2);
        equal("stale stamp from cancelled skill ignored", fenced.impactAge(505.2), -1);

        fenced.reset();
        fenced.receiveBasic(504, 505.0);
        equal("reset discards pending receipts", fenced.impactAge(506.0), -1);

        // 7. Cadence consistency at 30 / 60 / 144 fps.
        for (int fps : new int[]{30, 60, 144}) {
            var rate = new CenduSpearContact();
            rate.start(2, 600, 602.0, 605.0);
            rate.receiveSkill(2, true, 601, 601.1);
            double dt = 20.0 / fps;
            for (double t = 601; t < 606; t += dt) {
                double lost = 0.9 * Math.min(1.25, Math.max(0, t - 602.0));
                equal("skill weapon time at " + fps + " fps", rate.animationTime(t), t - lost);
                equal("same-frame idempotent sample", rate.animationTime(t), t - lost);
            }
        }
    }

    private static void checkPreArrival(int variant, boolean tip, double expectedHold) {
        var c = new CenduSpearContact();
        c.receiveSkill(variant, tip, 100, 100.05);
        c.start(variant, 100.0, 101.5, 104.5);
        equal("pre-arrival opens at contactOpen", c.impactAge(101.5), 0);
        equal("pre-arrival hold " + variant + "/" + tip, c.animationTime(104.0), 104.0 - 0.9 * expectedHold);
    }

    private static void equal(String msg, double actual, double expected) {
        if (!(Math.abs(actual - expected) < 1e-8)) {
            throw new AssertionError(msg + ": expected " + expected + ", got " + actual);
        }
    }

    private static void checkFrame(GameTestHelper h, CenduSpearPrototype proto, List<Vector3f> vertices,
            List<Vector3f> anchors, double t, String label) {
        var right = proto.item(t, false);
        var left = proto.item(t, true);
        h.assertTrue(right.isFinite() && left.isFinite()
                        && right.determinant() > 0 && left.determinant() > 0,
                label + ": finite matrices and positive face winding at t=" + t);
        h.assertTrue(proto.item(t, false).equals(right, 1e-6f),
                label + ": same-frame sampling must be idempotent");
        for (var v : vertices) {
            var cam = modelPoint(right, v.x, v.y, v.z);
            h.assertTrue(Float.isFinite(cam.x) && Float.isFinite(cam.y) && Float.isFinite(cam.z) && cam.z < -0.15f,
                    label + ": spear vertex breaches near-plane safety z=" + cam.z + " at t=" + t);
            var camL = modelPoint(left, v.x, v.y, 16f - v.z);
            h.assertTrue(camL.z < -0.15f, label + ": left mirrored vertex near-plane safe");
        }
        for (var a : anchors) {
            var r = modelPoint(right, a.x, a.y, a.z);
            var l = modelPoint(left, a.x, a.y, 16f - a.z);
            h.assertTrue(l.distance(-r.x, r.y, r.z) < 1e-4f,
                    label + ": sagittal left-hand mirror mismatch for anchor " + a + " err=" + l.distance(-r.x, r.y, r.z));
        }
    }

    private static void checkRestClearance(GameTestHelper h, Matrix4f rest, List<Vector3f> vertices) {
        for (var v : vertices) {
            var p = projectHud(modelPoint(rest, v.x, v.y, v.z));
            h.assertTrue(p.x > 0.04f,
                    "REST pose must keep spear clear of crosshair axis, px=" + p.x);
            if (v.y >= 8f) {
                h.assertTrue(p.x < 8f / 9f && Math.abs(p.y) < 0.5f,
                        "REST spear grip and head must stay framed inside 16:9 viewport, p=" + p);
            }
        }
    }

    public static void verify(GameTestHelper h) {
        verifyContactFence();
        verifyThirdPersonGrip(h);
        var kit = new CenduSpearPrototype();
        for (int step=0;step<=60;step++) {
            float weight = Math.min(1,Math.min(step/15f,(60-step)/20f));
            kit.stance(0,0,0,1,weight,1.9f*(float)Math.sin(step*.079)*weight);
            var right = kit.item(step,false);
            var left = kit.item(step,true);
            var tip = CenduSpearPrototype.spearTip(right);
            h.assertTrue(CenduSpearPrototype.spearTip(left).distance(-tip.x,tip.y,tip.z)<1e-5f,
                    "Watch mirror at "+step);
        }
        var vertices = spearVertices();
        var anchors = List.of(
                new Vector3f(8f, -14.5f, 8f),    // pommel_tip
                new Vector3f(8f, 8f, 8f),        // grip center
                new Vector3f(6.5f, 14.5f, 8f),   // asymmetric -X tide_tab
                new Vector3f(5.125f, 18f, 8f),   // wave_left_3
                new Vector3f(10.875f, 18f, 8f),  // wave_right_3
                new Vector3f(8f, 24f, 7.125f),   // glass spine front
                new Vector3f(8f, 24f, 8.875f),   // glass spine back
                new Vector3f(8f, 31.625f, 8f));  // tip_point

        var proto = new CenduSpearPrototype();
        var rest = proto.item(0, false);
        checkFrame(h, proto, vertices, anchors, 0, "REST");
        checkRestClearance(h, rest, vertices);
        h.assertTrue(CenduSpearPrototype.spearTip(rest).distance(modelPoint(rest, 8f, 31.625f, 8f)) < 1e-5f,
                "spearTip helper must match model tip_point");

        int totalSamples = 0;

        // 1. Four distinct strikes and interruptible short grip
        double cadence = 20.0;
        for (int cut = 0; cut < 4; cut++) {
            double start = 100.0 + cut * cadence;
            var before = proto.item(start, false);
            proto.attack(start, cadence, start);
            h.assertTrue(proto.move() == Move.valueOf("BASIC_" + cut), "Unexpected thrust " + cut);
            h.assertTrue(proto.item(start, false).equals(before, 1e-4f),
                    "Chained basic attack " + cut + " must inherit prior pose without jump");
            for (int fps : new int[]{30, 60, 120}) {
                double step = 20.0 / fps;
                for (int f = 0; start + step * f <= proto.settledAt(); f++) {
                    checkFrame(h, proto, vertices, anchors, start + step * f, "BASIC_" + cut);
                    totalSamples++;
                }
            }
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f),
                "Uninterrupted basic combo must settle back to REST");

        proto.stance(0,0,0,1,1,1.6f);
        var watch = proto.item(177, false);
        proto.attack(177, 20, 177, true);
        h.assertTrue(proto.move() == Move.SHORT && proto.item(177,false).equals(watch,1e-5f),
                "Watch interrupts directly into short grip");
        proto.stance(1,0,1,1,0,0);
        for (int i=0;i<=72;i++) checkFrame(h,proto,vertices,anchors,177+i/6.0,"SHORT");
        proto.reset();
        h.assertTrue(proto.item(192,false).equals(rest,1e-5f), "Reset clears short grip and watch");

        // 2. W Retreat -> Q Charge -> Q Thrust Release
        proto.reset();
        proto.startMove(Move.STEP_RETREAT, 3, 200.0, 200.0);
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            for (int f = 0; f * step <= 4.0; f++) {
                checkFrame(h, proto, vertices, anchors, 200.0 + f * step, "STEP_RETREAT");
                totalSamples++;
            }
        }
        var preChargeQ = proto.item(204.0, false);
        proto.startMove(Move.CHARGE_Q, 2, 204.0, 204.0);
        h.assertTrue(proto.item(204.0, false).equals(preChargeQ, 1e-4f), "W -> Q charge transition continuous");
        for (double dt = 0; dt <= 6.0; dt += 20.0 / 60.0) {
            checkFrame(h, proto, vertices, anchors, 204.0 + dt, "CHARGE_Q");
            totalSamples++;
        }
        var preReleaseQ = proto.item(210.0, false);
        proto.releaseHold(210.0, 210.0);
        proto.startMove(Move.SKILL_THRUST, 2, 210.0, 210.0);
        h.assertTrue(proto.item(210.0, false).equals(preReleaseQ, 1e-4f),
                "Same-tick releaseHold + SKILL_THRUST must remain continuous");
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            for (int f = 0; 210.0 + f * step <= proto.settledAt(); f++) {
                checkFrame(h, proto, vertices, anchors, 210.0 + f * step, "SKILL_THRUST");
                totalSamples++;
            }
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f),
                "Q thrust settles cleanly to REST");

        // 3. E-A Brace -> Intercept + smooth hold cancel
        proto.reset();
        proto.startMove(Move.BRACE, 4, 300.0, 300.0);
        for (double dt = 0; dt <= 6.0; dt += 20.0 / 60.0) {
            checkFrame(h, proto, vertices, anchors, 300.0 + dt, "BRACE");
            if (dt >= 3.2) {
                var tipP = projectHud(CenduSpearPrototype.spearTip(proto.item(300.0 + dt, false)));
                h.assertTrue(tipP.y < -0.02f, "BRACE holds tip below crosshair center, py=" + tipP.y);
            }
            totalSamples++;
        }
        var preIntercept = proto.item(306.0, false);
        proto.startMove(Move.INTERCEPT, 4, 306.0, 306.0);
        h.assertTrue(proto.item(306.0, false).equals(preIntercept, 1e-4f), "BRACE -> INTERCEPT continuous");
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            for (int f = 0; 306.0 + f * step <= proto.settledAt(); f++) {
                checkFrame(h, proto, vertices, anchors, 306.0 + f * step, "INTERCEPT");
                totalSamples++;
            }
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f), "INTERCEPT settles to REST");

        // Verify cancelled CHARGE_Q smoothly returns to REST without snapping.
        proto.reset();
        proto.startMove(Move.CHARGE_Q, 2, 350.0, 350.0);
        var held = proto.item(354.0, false);
        proto.releaseHold(354.0, 354.0);
        h.assertTrue(proto.item(354.0, false).equals(held, 1e-4f), "releaseHold never snaps");
        for (double dt = 0; dt <= 5.0; dt += 20.0 / 60.0) {
            checkFrame(h, proto, vertices, anchors, 354.0 + dt, "RELEASE_HOLD");
            totalSamples++;
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f), "releaseHold settles to REST");

        // 4. E-B Sidestep & R-A Sweep + R-B Rush -> BreakThrust
        proto.reset();
        proto.startMove(Move.STEP_SIDE, 5, 400.0, 400.0);
        for (double dt = 0; dt <= 9.6; dt += 20.0 / 60.0) {
            checkFrame(h, proto, vertices, anchors, 400.0 + dt, "STEP_SIDE");
            totalSamples++;
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f), "STEP_SIDE settles to REST");

        proto.reset();
        proto.startMove(Move.CHARGE_SWEEP, 6, 500.0, 500.0);
        for (double dt = 0; dt <= 4.0; dt += 20.0 / 60.0) {
            checkFrame(h, proto, vertices, anchors, 500.0 + dt, "CHARGE_SWEEP");
            totalSamples++;
        }
        var preSweep = proto.item(504.0, false);
        proto.startMove(Move.SWEEP, 6, 504.0, 504.0);
        h.assertTrue(proto.item(504.0, false).equals(preSweep, 1e-4f), "CHARGE_SWEEP -> SWEEP continuous");
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            for (int f = 0; 504.0 + f * step <= proto.settledAt(); f++) {
                double t = 504.0 + f * step;
                checkFrame(h, proto, vertices, anchors, t, "SWEEP");
                if (t >= 504.0 + 0.9 + 4.2) {
                    var item = proto.item(t, false);
                    for (var v : vertices) {
                        var p = projectHud(modelPoint(item, v.x, v.y, v.z));
                        if (Math.abs(p.x) < 0.10f) {
                            h.assertTrue(p.y < -0.02f,
                                    "SWEEP low recovery must pass below crosshair, found (" + p.x + "," + p.y + ") at t=" + t);
                        }
                    }
                }
                totalSamples++;
            }
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f), "SWEEP settles to REST");

        proto.reset();
        proto.startMove(Move.CHARGE_RUSH, 7, 600.0, 600.0);
        checkFrame(h, proto, vertices, anchors, 603.5, "CHARGE_RUSH");
        proto.startMove(Move.STEP_RUSH, 7, 604.0, 604.0);
        checkFrame(h, proto, vertices, anchors, 606.0, "STEP_RUSH");
        proto.startMove(Move.BREAK_THRUST, 7, 608.0, 608.0);
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            for (int f = 0; 608.0 + f * step <= proto.settledAt(); f++) {
                checkFrame(h, proto, vertices, anchors, 608.0 + f * step, "BREAK_THRUST");
                totalSamples++;
            }
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f), "BREAK_THRUST settles to REST");

        // 5. Slow-time TRAIL extension keeps STEP_* active past 9.6 ticks with zero jump or double-play.
        proto.reset();
        proto.startMove(Move.STEP_RUSH, 7, 700.0, 700.0);
        for (int tick = 1; tick <= 16; tick++) {
            double t = 700.0 + tick;
            var before = proto.item(t, false);
            h.assertTrue(proto.extendStep(Move.STEP_RUSH, 7, t, 2.5),
                    "Slow-time TRAIL at tick " + tick + " must extend active STEP_RUSH without restart");
            h.assertTrue(proto.item(t, false).equals(before, 1e-5f),
                    "Extending STEP_RUSH must never cause a pose jump at tick " + tick);
            checkFrame(h, proto, vertices, anchors, t, "STEP_RUSH_SLOW");
            totalSamples++;
        }
        h.assertTrue(proto.active(716.0) && proto.move() == Move.STEP_RUSH,
                "Slow-time STEP_RUSH remains active through tick 16");
        for (double t = 716.5; t <= proto.settledAt(); t += 0.5) {
            checkFrame(h, proto, vertices, anchors, t, "STEP_RUSH_SLOW_RECOVER");
            totalSamples++;
        }
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f),
                "Slow-time extended STEP_RUSH settles cleanly to REST");

        // 6. Interrupt / fast-turn stance extremes stay safe and reset leaves zero residue.
        proto.reset();
        proto.stance(1f, 1f, 1f, 1f, 1f, 1.9f);
        checkFrame(h, proto, vertices, anchors, 750.0, "FAST_TURN_STANCE_POS");
        proto.stance(1f, 0f, 1f, 1f, 1f, -1.9f);
        checkFrame(h, proto, vertices, anchors, 750.5, "FAST_TURN_STANCE_NEG");
        proto.startMove(Move.BRACE, 4, 751.0, 751.0);
        proto.reset();
        h.assertTrue(proto.move() == null && !proto.active(751.5) && proto.item(751.5, false).equals(rest, 1e-5f),
                "Reset after interrupt and fast-turn stance leaves zero residue");

        // 7. Weapon inspect (量潮 · 观锋): 30/60/120 fps mirror/near-plane/crosshair gates, attack interrupt & cancel blend.
        h.assertTrue(proto.inspect(800.0) && proto.inspecting(800.0) && proto.move() == Move.INSPECT,
                "Cendu spear inspect starts cleanly when idle");
        h.assertTrue(!proto.inspect(810.0), "Duplicate Cendu inspect ignored while active");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(CenduSpearPrototype.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 800.0 + CenduSpearPrototype.INSPECT_DURATION * i / steps;
                checkFrame(h, proto, vertices, anchors, t, "INSPECT_FPS_" + fps);
                totalSamples++;
            }
        }
        h.assertTrue(!proto.inspecting(800.0 + CenduSpearPrototype.INSPECT_DURATION)
                && proto.item(800.0 + CenduSpearPrototype.INSPECT_DURATION, false).equals(rest, 1e-5f),
                "Cendu inspect settles cleanly to REST");
        proto.inspect(900.0);
        var inspectMid = proto.item(920.0, false);
        proto.attack(920.0, 14.0, 920.0);
        h.assertTrue(!proto.inspecting(920.0) && proto.item(920.0, false).equals(inspectMid, 1e-4f),
                "Cendu basic attack interrupts inspect continuously");
        proto.reset();
        proto.inspect(1000.0);
        var cancelMid = proto.item(1018.0, false);
        proto.cancelInspect(1018.0);
        h.assertTrue(!proto.inspecting(1018.0) && proto.item(1018.0, false).equals(cancelMid, 1e-4f)
                && proto.item(1024.0, false).equals(rest, 1e-5f),
                "Cendu inspect cancel blends continuously back to REST");

        // Ensure CenduVfx.BASIC signal stays distinct and non-colliding.
        var basicSig = new AbilityVfxPayload(1, -1, CenduVfx.THEME, 2, BURST, Vec3.ZERO, Vec3.ZERO,
                0.28f, CenduVfx.BASIC, 6, 100, false);
        h.assertTrue(basicSig.angle() == CenduVfx.BASIC && basicSig.variant() == 2,
                "CenduVfx.BASIC signal preserves expected fields");

        System.out.println("[MYRIAD-CENDU-SPEAR-VIEW] PASS: " + totalSamples
                + " matrix/vertex/mirror/crosshair samples at 30/60/120 fps and contact fence checks");
    }

    private static Matrix4f thirdPersonItemMatrix(com.google.gson.JsonObject held, boolean left) {
        var rot = held.getAsJsonArray("rotation");
        var trans = held.getAsJsonArray("translation");
        var scale = held.getAsJsonArray("scale");
        float rx = rot.get(0).getAsFloat(), ry = rot.get(1).getAsFloat(), rz = rot.get(2).getAsFloat();
        float tx = trans.get(0).getAsFloat(), ty = trans.get(1).getAsFloat(), tz = trans.get(2).getAsFloat();
        return new Matrix4f()
                .rotateX((float) Math.toRadians(-90))
                .rotateY((float) Math.toRadians(180))
                .translate((left ? -1f : 1f) / 16f, 2f / 16f, -10f / 16f)
                .translate((left ? -tx : tx) / 16f, ty / 16f, tz / 16f)
                .rotateXYZ(
                        (float) Math.toRadians(rx),
                        (float) Math.toRadians(left ? -ry : ry),
                        (float) Math.toRadians(left ? -rz : rz))
                .scale(scale.get(0).getAsFloat(), scale.get(1).getAsFloat(), scale.get(2).getAsFloat())
                .translate(-0.5f, -0.5f, -0.5f);
    }

    private static void verifyThirdPersonGrip(GameTestHelper h) {
        try (var in = CenduSpearViewChecks.class.getResourceAsStream("/assets/myriad/models/item/liangchao_spear.json")) {
            if (in == null) throw new IllegalStateException("Missing liangchao_spear.json item model");
            var display = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("display");
            Matrix4f rightMat = thirdPersonItemMatrix(display.getAsJsonObject("thirdperson_righthand"), false);
            Matrix4f leftMat = thirdPersonItemMatrix(display.getAsJsonObject("thirdperson_lefthand"), true);

            for (boolean left : new boolean[]{false, true}) {
                Matrix4f m = left ? leftMat : rightMat;
                Vector3f fist = new Vector3f((left ? 1f : -1f) / 16f, 10f / 16f, -0.5f / 16f);
                Vector3f pivot = m.transformPosition(new Vector3f(8f / 16f, 11.5f / 16f, 8f / 16f));
                Vector3f tip = m.transformPosition(new Vector3f(8f / 16f, 31.625f / 16f, 8f / 16f));
                Vector3f pommel = m.transformPosition(new Vector3f(8f / 16f, -14.5f / 16f, 8f / 16f));

                h.assertTrue(pivot.distance(fist) < 0.02f,
                        "Third-person upper-middle pivot must sit in fist center, dist=" + pivot.distance(fist));
                h.assertTrue(tip.z < -0.75f && tip.y < 10f / 16f,
                        "Third-person spear tip must point forward-upward, tip=" + tip);
                h.assertTrue(pommel.z > 0.75f && pommel.y > 10f / 16f && (22f / 16f - pommel.y) > 0.20f,
                        "Third-person pommel must stay aft, below shoulder, and clear of floor, pommel=" + pommel);
            }

            for (float y : new float[]{-14.5f, 11.5f, 31.625f}) {
                Vector3f p = new Vector3f(8f / 16f, y / 16f, 8f / 16f);
                Vector3f r = rightMat.transformPosition(new Vector3f(p));
                Vector3f l = leftMat.transformPosition(new Vector3f(p));
                h.assertTrue(l.distance(-r.x, r.y, r.z) < 1e-4f,
                        "Third-person left/right anchors must mirror sagittally for y=" + y + ", err=" + l.distance(-r.x, r.y, r.z));
            }
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
