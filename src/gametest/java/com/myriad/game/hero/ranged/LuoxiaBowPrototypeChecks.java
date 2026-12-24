package com.myriad.game.hero.ranged;

import com.google.gson.JsonParser;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.client.firstperson.ranged.LuoxiaBowPrototype;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Test anchor positions on the same authored bow models that supply the four first-person shapes. */
public final class LuoxiaBowPrototypeChecks {
    private static final float[] DRAWS = {0, .13f, .52f, 1};
    private static final UUID ARCHER = new UUID(1, 2);
    private static final java.util.Set<String> ANCHORS = java.util.Set.of("handle", "serving", "upper_nock", "lower_nock");
    private record Shape(Vector3f grip, Vector3f serving, Vector3f upper, Vector3f lower) { }

    private static Shape readShape(int stage) {
        String model = stage == 0 ? "guixia_bow" : "guixia_bow_pulling_" + (stage - 1);
        String path = "/assets/myriad/models/item/" + model + ".json";
        try (var in = LuoxiaBowPrototypeChecks.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing bow model " + path);
            var elements = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("elements");
            var anchors = new java.util.HashMap<String, Vector3f>();
            for (var value : elements) {
                var e = value.getAsJsonObject();
                var name = e.get("name").getAsString();
                if (!ANCHORS.contains(name)) continue;
                var a = e.getAsJsonArray("from");
                var b = e.getAsJsonArray("to");
                var centre = new Vector3f();
                for (int i = 0; i < 3; i++)
                    centre.setComponent(i, (a.get(i).getAsFloat() + b.get(i).getAsFloat()) / 32f - .5f);
                anchors.put(name, centre);
            }
            if (anchors.size() != 4) throw new IllegalStateException("Incomplete bow anchors in " + model);
            return new Shape(anchors.get("handle"), anchors.get("serving"), anchors.get("upper_nock"), anchors.get("lower_nock"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read bow model " + model, e);
        }
    }

    private static Vector3f serving(Shape[] shapes, float draw, float vibration) {
        int end = 1;
        while (end < 3 && draw > DRAWS[end]) end++;
        float t = (draw - DRAWS[end - 1]) / (DRAWS[end] - DRAWS[end - 1]);
        return new Vector3f(shapes[end - 1].serving).lerp(shapes[end].serving, t).add(vibration, 0, 0);
    }

    private static LuoxiaBowPosePayload cue(int token, int skill, Phase phase, float work, int tick) {
        return new LuoxiaBowPosePayload(ARCHER, token, skill, phase, work, 11, 11, 24, -9, tick);
    }

    private static LuoxiaBowPosePayload sweetCue(int token, int skill, Phase phase, float work, int tick, boolean sweet) {
        return new LuoxiaBowPosePayload(ARCHER, token, skill, phase, work, 11, 11, 24, -9, tick,
                sweet ? LuoxiaBowPosePayload.FLAG_SWEET_SPOT : 0);
    }

    private static AbilityVfxPayload effect(int anchor, int theme, int variant, int kind, int angle, int life) {
        return new AbilityVfxPayload(42, anchor, theme, variant, kind, Vec3.ZERO, new Vec3(0, 0, 1),
                .22f, angle, life, 100, false);
    }

    private static void verifyWorldChargeScope(GameTestHelper h) {
        int charge = AbilityVfxGeometry.CHARGE;
        var hold = effect(-1, 14, 2, charge, 1, 3);
        h.assertTrue(LuoxiaBowPrototype.replacesWorldCharge(hold, 42, true),
                "The owner's held full-draw bow supplies the matching first-person charge cue");
        h.assertTrue(!LuoxiaBowPrototype.replacesWorldCharge(hold, 42, false)
                        && !LuoxiaBowPrototype.replacesWorldCharge(hold, 43, true),
                "Third-person and other archers' full-draw cues stay in the world");
        for (var cue : java.util.List.of(effect(-1, 14, 2, charge, 0, 5),
                effect(-1, 14, 2, charge, 0, 3), effect(-1, 14, 2, charge, 1, 5),
                effect(23, 14, 2, charge, 1, 3), effect(-1, 13, 2, charge, 1, 3),
                effect(-1, 14, 7, AbilityVfxGeometry.BEAM, 1, 3), effect(-1, 14, 7, charge, 1, 3),
                effect(-1, 14, 5, charge, 1, 3), effect(-1, 14, 6, charge, 1, 3))) {
            h.assertTrue(!LuoxiaBowPrototype.replacesWorldCharge(cue, 42, true),
                    "Release, other skills, anchored effects, and other themes keep their own world cue: " + cue);
        }
    }

    // Compare the visible line through both limb tips, including the perspective of their depths.
    private static double cant(LuoxiaBowPrototype.Frame frame, Shape shape) {
        var a = frame.bow().transformPosition(new Vector3f(shape.upper));
        var b = frame.bow().transformPosition(new Vector3f(shape.lower));
        return Math.toDegrees(Math.atan2(a.x / -a.z - b.x / -b.z, a.y / -a.z - b.y / -b.z));
    }

    private static void verifyReadyMarker(GameTestHelper h, Shape fullBow) {
        var motion = new LuoxiaBowPrototype();
        motion.accept(cue(7, 1, Phase.DRAW, 8, 1), 1);
        h.assertTrue(motion.sample(2, false, 0, 0, false).readyPulse() == -1,
                "Partial draw hides the full-draw marker");
        motion.accept(cue(7, 1, Phase.DRAW, 11, 3), 3);
        h.assertTrue(motion.sample(3.5, false, 0, 0, false).readyPulse() == -1,
                "The marker waits for the limbs to reach full draw");
        float peak = 0;
        for (int i = 0; i <= 40; i++) {
            float pulse = motion.sample(4.5 + i * .2, false, 0, 0, false).readyPulse();
            h.assertTrue(pulse >= 0 && pulse <= 1, "Full draw keeps the marker visible within its brightness range");
            peak = Math.max(peak, pulse);
        }
        var right = motion.sample(13, false, 0, 0, false);
        var anchor = right.readyAnchor();
        var nock = right.arrow(0).getTranslation(new Vector3f());
        var upper = right.bow().transformPosition(new Vector3f(fullBow.upper));
        var string = upper.sub(nock);
        var offset = new Vector3f(anchor).sub(nock);
        float t = offset.dot(string) / string.lengthSquared();
        h.assertTrue(t > 0 && t < .35f && offset.distance(new Vector3f(string).mul(t)) < .012f,
                "Marker hugs the upper string near the serving");
        h.assertTrue(anchor.z < 0 && Math.hypot(anchor.x, anchor.y) / -anchor.z > .1,
                "The mounted marker clears the centre sightline");
        var mirrored = motion.sample(13, true, 0, 0, false).readyAnchor();
        h.assertTrue(mirrored.distance(-anchor.x, anchor.y, anchor.z) < 1e-4,
                "Left main hand mirrors the marker with the bow");
        h.assertTrue(peak > .25f && right.readyPulse() == 0, "The ready flash settles to the low held marker");
        motion.accept(cue(7, 1, Phase.DRAW, 11, 14), 14);
        for (int i = 0; i <= 6; i++)
            h.assertTrue(motion.sample(14 + i, false, 0, 0, false).readyPulse() == 0,
                    "A full-draw heartbeat cannot restart the flash");
        motion.accept(cue(7, 1, Phase.EARLY, 1, 21), 21);
        h.assertTrue(motion.sample(21, false, 0, 0, false).readyPulse() == -1, "Early let-go hides the marker");
    }

    public static void verify(GameTestHelper h) {
        verifyWorldChargeScope(h);
        Shape[] shapes = {readShape(0), readShape(1), readShape(2), readShape(3)};
        for (int i = 0; i < shapes.length; i++) {
            var s = shapes[i];
            h.assertTrue(s.grip.length() < 1e-5f && s.upper.y > 0 && s.lower.y < 0,
                    "The grip is the fixed origin shared by all four authored stages");
            if (i > 0) h.assertTrue(s.upper.distance(s.lower) < shapes[i - 1].upper.distance(shapes[i - 1].lower)
                            && s.serving.x > shapes[i - 1].serving.x,
                    "The limb tips flex inward as the string serving is drawn back");
        }
        var motion = new LuoxiaBowPrototype();
        var idle = motion.sample(0, false, 0, 0, false);
        h.assertTrue(!idle.loaded() && idle.arrows() == 0 && idle.draw() == 0 && idle.readyPulse() == -1,
                "The idle bow carries no arrow or ready marker");
        verifyReadyMarker(h, shapes[3]);
        double idleCant = cant(idle, shapes[0]);
        double leftCant = cant(motion.sample(0, true, 0, 0, false), shapes[0]);
        h.assertTrue(Math.abs(idleCant) > 25 && Math.abs(idleCant + leftCant) < .01,
                "Both idle bows have a visible, geometrically mirrored cant");
        float[] pull = new float[12];
        for (int work = 0; work <= 11; work++) {
            motion.accept(cue(1, 1, Phase.DRAW, work, work), work);
            double at = work + .8;
            var right = motion.sample(at, false, 0, 0, false);
            var left = motion.sample(at, true, 0, 0, false);
            var modelServing = serving(shapes, right.draw(), right.stringOffset());
            var atString = right.bow().transformPosition(new Vector3f(modelServing));
            var atArrow = right.arrow(0).getTranslation(new Vector3f());
            pull[work] = right.serving();
            h.assertTrue(right.loaded() && right.arrows() == 1 && atString.distance(atArrow) < 1e-4f,
                    "The real string serving and arrow tail must coincide at work=" + work);
            var mirrored = left.arrow(0).getTranslation(new Vector3f());
            h.assertTrue(mirrored.distance(-atArrow.x, atArrow.y, atArrow.z) < 1e-4f
                            && right.bow().determinant() > 0 && left.bow().determinant() > 0,
                    "Both main hands must mirror the nocked arrow with positive model winding");
            h.assertTrue(right.bow().equals(motion.sample(at, false, 0, 0, false).bow(), 1e-6f),
                    "Sampling the other hand must not advance a draw or vibration");
        }
        h.assertTrue(pull[3] - pull[0] > pull[11] - pull[8], "Early draw covers more string distance for equal work");
        var full = motion.sample(17, false, 0, 0, false);
        h.assertTrue(Math.abs(cant(full, shapes[3])) > 18, "Full draw retains a visible cant off the central sightline");
        float maxTravel = 0;
        float minTension = Float.POSITIVE_INFINITY, maxTension = Float.NEGATIVE_INFINITY;
        var stringAtRest = full.arrow(0).getTranslation(new Vector3f());
        for (int i = 1; i <= 24; i++) {
            var frame = motion.sample(17 + i / 12.0, false, 0, 0, false);
            maxTravel = Math.max(maxTravel, frame.arrow(0).getTranslation(new Vector3f()).distance(stringAtRest));
            minTension = Math.min(minTension, frame.stringOffset());
            maxTension = Math.max(maxTension, frame.stringOffset());
        }
        h.assertTrue(full.draw() > .99f && maxTravel > 1e-5f && maxTravel < .02f,
                "Full draw holds tension with bounded local movement: " + maxTravel);
        h.assertTrue(minTension < 0 && maxTension > 0, "The held serving vibrates on both sides of its loaded position");

        motion.accept(cue(1, 1, Phase.RELEASE, 11, 20), 20);
        var fired = motion.sample(20.5, false, 0, 0, false);
        h.assertTrue(!fired.loaded() && fired.arrows() == 0 && fired.releaseAge() >= 0 && fired.readyPulse() == -1,
                "Only confirmed release starts the empty-bow rebound");
        h.assertTrue(fired.bow().m32() < full.bow().m32() - .01f && fired.draw() < full.draw(),
                "The grip springs forward as the limbs unload");
        float firstOscillation = motion.sample(21.5, false, 0, 0, false).stringOffset();
        float secondOscillation = motion.sample(22.2, false, 0, 0, false).stringOffset();
        h.assertTrue(firstOscillation * secondOscillation < 0, "Released string crosses the slack position");
        motion.reset();
        motion.accept(cue(2, 1, Phase.DRAW, 3, 30), 30);
        motion.sample(31, false, 0, 0, false);
        motion.accept(cue(2, 1, Phase.CANCEL, 3, 32), 32);
        var cancelled = motion.sample(32.5, false, 0, 0, false);
        h.assertTrue(!cancelled.loaded() && cancelled.arrows() == 0 && cancelled.releaseAge() < 0
                        && cancelled.stringOffset() == 0 && cancelled.readyPulse() == -1,
                "Cancelling a partial draw removes the arrow without a firing impulse");
        motion.reset();
        motion.accept(cue(3, 7, Phase.LOCK, 11, 40), 40);
        var lockedRight = motion.sample(42, false, 0, 0, false);
        var lockedLeft = motion.sample(42, true, 0, 0, false);
        var rightAxis = lockedRight.arrow(0).transformDirection(new Vector3f(-1, 0, 0)).normalize();
        var leftAxis = lockedLeft.arrow(0).transformDirection(new Vector3f(-1, 0, 0)).normalize();
        h.assertTrue(lockedRight.loaded() && lockedLeft.loaded() && lockedRight.readyPulse() == -1
                        && lockedLeft.readyPulse() == -1 && rightAxis.z < 0 && leftAxis.z < 0
                        && rightAxis.x > 0 && leftAxis.x > 0 && lockedRight.target().equals(lockedLeft.target(), 1e-6f)
                        && rightAxis.dot(leftAxis) > .97,
                "Switching main hands keeps both arrows aimed towards the same off-axis lock");
        for (var frame : new LuoxiaBowPrototype.Frame[]{lockedRight, lockedLeft}) {
            var arrow = frame.arrow(0);
            var toTarget = new Vector3f(frame.target()).sub(arrow.getTranslation(new Vector3f())).normalize();
            h.assertTrue(toTarget.dot(arrow.transformDirection(new Vector3f(-1, 0, 0)).normalize()) > .99999f,
                    "The actual arrow mesh axis converges on the world lock from its own serving");
        }
        verifySweetSpotCue(h);
        verifyMultiRateAndCrosshair(h, shapes);
        verifyStepRecoveryAndThirdPerson(h);
        System.out.println("[MYRIAD-LUOXIA-PROTOTYPE] PASS: real serving and nock, draw stages, mirrored hands, full draw, release/cancel, locked aim, multi-rate crosshair, step settle and 3p motion");
    }

    private static void verifySweetSpotCue(GameTestHelper h) {
        var motion = new LuoxiaBowPrototype();
        motion.accept(sweetCue(9, -1, Phase.DRAW, 8, 1, false), 1);
        h.assertTrue(!motion.sample(1.5, false, 0, 0, false).sweetSpot(),
                "Partial draw before sweet spot has sweetSpot=false");
        motion.accept(sweetCue(9, -1, Phase.DRAW, 11, 2, true), 2);
        var activeRight = motion.sample(2.5, false, 0, 0, false);
        var activeLeft = motion.sample(2.5, true, 0, 0, false);
        h.assertTrue(activeRight.sweetSpot() && activeRight.sweetPulse() > 0f && activeRight.sweetPulse() <= 1f
                        && activeLeft.sweetSpot() && activeLeft.sweetPulse() == activeRight.sweetPulse(),
                "Sweet-spot draw activates golden pulse symmetrically on both hands");
        h.assertTrue(activeLeft.readyAnchor().distance(-activeRight.readyAnchor().x,
                        activeRight.readyAnchor().y, activeRight.readyAnchor().z) < 1e-4f,
                "Sweet-spot anchor mirrors cleanly across the sagittal plane");
        motion.accept(sweetCue(9, -1, Phase.DRAW, 11, 9, false), 9);
        var expired = motion.sample(9.5, false, 0, 0, false);
        h.assertTrue(!expired.sweetSpot() && expired.sweetPulse() == 0f
                        && expired.loaded() && expired.draw() > .99f && expired.readyPulse() >= 0f,
                "Expiring sweet spot dims the golden cue while keeping full draw and calm ready marker");
    }

    private static void verifyMultiRateAndCrosshair(GameTestHelper h, Shape[] shapes) {
        // 30 / 60 / 120 fps sampling (dt = 2/3, 1/3, 1/6 tick) across both passives & hands
        double[] dts = {2.0 / 3.0, 1.0 / 3.0, 1.0 / 6.0};
        for (int skill : new int[]{-1, 1}) {
            float maxWork = skill == 1 ? 20f : 11f;
            for (double dt : dts) {
                var proto = new LuoxiaBowPrototype();
                for (double t = 0; t <= 26; t += dt) {
                    if (t < 12) {
                        // Variable draw speed (mid-draw AS jump at t=6)
                        float work = Math.min(maxWork, (float) (t < 6 ? t * (maxWork / 14.0) : maxWork * (6.0 / 14.0) + (t - 6) * (maxWork / 5.0)));
                        boolean sweet = work >= maxWork && t < 11.2;
                        proto.accept(new LuoxiaBowPosePayload(ARCHER, 20, skill, Phase.DRAW, work, 11f, maxWork,
                                0, 0, (long) Math.floor(t), sweet ? LuoxiaBowPosePayload.FLAG_SWEET_SPOT : 0), t);
                    } else if (t < 15) {
                        proto.accept(new LuoxiaBowPosePayload(ARCHER, 20, skill, Phase.DRAW, maxWork, 11f, maxWork,
                                0, 0, (long) Math.floor(t), 0), t);
                    } else if (t < 15.5) {
                        proto.accept(new LuoxiaBowPosePayload(ARCHER, 20, skill, Phase.RELEASE, 1, 1, 1,
                                0, 0, (long) Math.floor(t), 0), t);
                    }
                    for (boolean left : new boolean[]{false, true}) {
                        var f = proto.sample(t, left, 0, 0, false);
                        h.assertTrue(Float.isFinite(f.draw()) && Float.isFinite(f.bow().m32()) && f.bow().m32() < -0.15f,
                                "Finite matrix and near-clip safe at skill=" + skill + " dt=" + dt + " t=" + t);
                        if (f.loaded()) {
                            var modelServing = serving(shapes, f.draw(), f.stringOffset());
                            var atString = f.bow().transformPosition(new Vector3f(modelServing));
                            var atArrow = f.arrow(0).getTranslation(new Vector3f());
                            h.assertTrue(atString.distance(atArrow) < 1e-4f,
                                    "String and arrow nock stay locked under mid-draw speed change at t=" + t);
                            if (f.sweetSpot() || f.readyPulse() >= 0f) {
                                var anchor = f.readyAnchor();
                                float ferruleRadius = f.sweetSpot() ? 0.0128f * 1.42f * 1.85f : 0.0105f * 1.42f * 1.50f;
                                double radial = Math.hypot(anchor.x, anchor.y) - ferruleRadius;
                                h.assertTrue(anchor.z < -0.15f && radial / -anchor.z > 0.08,
                                        "Lit string ferrule clears center crosshair (skill=" + skill + " left=" + left + " sweet=" + f.sweetSpot() + ")");
                            }
                        }
                    }
                }
            }
        }
    }

    private static void verifyStepRecoveryAndThirdPerson(GameTestHelper h) {
        var proto = new LuoxiaBowPrototype();
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 30, 1, Phase.DRAW, 10f, 11f, 20f, 0, 0, 1), 1);
        float baseY = proto.sample(5, false, 0, 0, false).bow().m31();
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 31, 3, Phase.STEP, 0f, 1f, 1f, 90, 0, 5), 5);
        var midStep = proto.sample(7.2, false, 0, 0, true);
        h.assertTrue(midStep.loaded() && midStep.bow().m31() < baseY - 0.03f,
                "Half-draw Slant Step keeps arrow loaded and lowers grip smoothly");
        h.assertTrue(midStep.bow().equals(proto.sample(7.2, false, 0, 0, true).bow(), 1e-6f),
                "Step pose sampling is strictly frame-idempotent");
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 31, 3, Phase.STEP, 1f, 1f, 1f, 90, 0, 8), 8);
        float halfRecoverY = proto.sample(10.0, false, 0, 0, false).bow().m31();
        float settledY = proto.sample(13.0, false, 0, 0, false).bow().m31();
        h.assertTrue(halfRecoverY > midStep.bow().m31() + 0.01f && halfRecoverY < settledY - 0.005f
                        && Math.abs(settledY - baseY) < 0.01f,
                "Bow settles smoothly back to aim after Slant Step instead of snapping");

        // Third-person LuoxiaBowMotion: limb deformation stages & light vs heavy readability
        var m0 = com.myriad.client.firstperson.ranged.LuoxiaBowMotion.sample(null, 0, false);
        var mLight = com.myriad.client.firstperson.ranged.LuoxiaBowMotion.sample(
                new LuoxiaBowPosePayload(ARCHER, 40, -1, Phase.DRAW, 11f, 11f, 11f, 0, 0, 1, LuoxiaBowPosePayload.FLAG_SWEET_SPOT), 0, false);
        var mHalf = com.myriad.client.firstperson.ranged.LuoxiaBowMotion.sample(
                new LuoxiaBowPosePayload(ARCHER, 41, 1, Phase.DRAW, 10f, 11f, 20f, 0, 0, 1), 0, false);
        var mHeavy = com.myriad.client.firstperson.ranged.LuoxiaBowMotion.sample(
                new LuoxiaBowPosePayload(ARCHER, 42, 1, Phase.DRAW, 20f, 11f, 20f, 0, 0, 1, LuoxiaBowPosePayload.FLAG_SWEET_SPOT), 0, false);
        var mLastSun = com.myriad.client.firstperson.ranged.LuoxiaBowMotion.sample(
                new LuoxiaBowPosePayload(ARCHER, 43, 5, Phase.WINDUP, 1f, 1f, 1f, 0, 0, 1), 0, false);
        h.assertTrue(m0.stage() == 0 && mHalf.stage() == 2 && mHeavy.stage() == 3
                        && m0.nock() < mHalf.nock() && mHalf.nock() < mHeavy.nock(),
                "Third-person bow flex progresses monotonically across idle/half/full draw");
        h.assertTrue(mLight.roll() > 0 && mHeavy.roll() < 0 && mLastSun.roll() < 0
                        && mHeavy.crouch() > 0 && mLight.crouch() == 0
                        && "basic".equals(mLight.mesh()) && "full_draw".equals(mHeavy.mesh()),
                "Third-person shoulder cant, brace crouch, and arrow mesh distinguish light from heavy shots");
    }
}
