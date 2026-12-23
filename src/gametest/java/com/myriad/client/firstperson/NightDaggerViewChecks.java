package com.myriad.client.firstperson;

import com.google.gson.JsonParser;
import com.myriad.client.firstperson.dagger.NightDaggerMotion;
import com.myriad.client.firstperson.dagger.NightDaggerRig;
import com.myriad.client.firstperson.dagger.NightSkillHandVfx;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.gametest.framework.GameTestHelper;
import org.joml.Vector3f;

/** Cosmetic math can run on a dedicated server without loading the client renderer. */
public final class NightDaggerViewChecks {
    private NightDaggerViewChecks() { }
    public static void verify(GameTestHelper h) {
        var motion=new NightDaggerMotion();
        h.assertTrue(motion.sample(0).equals(NightDaggerMotion.IDLE),"Always-visible idle starts at rest");
        double next=0;
        for (int combo=0;combo<6;combo++) {
            motion.attack(next,20);
            h.assertTrue(motion.index()==combo%3,"Forward stab, overhead hammer, forward-grip slash, repeat");
            double middle = next + motion.duration() * .5;
            h.assertTrue(motion.offStrike(middle) == (combo % 3 == 1), "Second cut passes to the opposite dagger");
            var guard = motion.guard(middle);
            h.assertTrue(guard.equals(motion.guard(middle)) && guard.x() > NightDaggerMotion.IDLE.x()
                    && guard.y() < NightDaggerMotion.IDLE.y(), "Guard retracts off the reticle and sampling is idempotent");
            h.assertTrue(motion.guard(next + motion.duration()).equals(NightDaggerMotion.IDLE), "Guard settles with the strike");
            for (int i=0;i<=200;i++) {
                var pose=motion.sample(next+motion.duration()*i/200);
                for (boolean left:new boolean[]{false,true}) for (boolean slim:new boolean[]{false,true}) {
                    var wrist=NightDaggerRig.wrist(pose,left);
                    var arm=new org.joml.Matrix4f(wrist).mul(NightDaggerRig.daggerArm(slim,left));
                    var blade=new org.joml.Matrix4f(wrist).mul(NightDaggerRig.blade(left,pose.grip()));
                    // Anatomical palm centre is eight pixels from shoulder, not the model pivot.
                    var palm=arm.transformPosition(new Vector3f((slim?.5f:1f)/16*(left?1:-1),.5f,0));
                    var grip=blade.transformPosition(new Vector3f());
                    h.assertTrue(palm.isFinite() && grip.distance(palm)<1E-6,
                            "Both arm widths/hands keep the handle at the palm on every frame");
                    h.assertTrue(wrist.determinant()>0 && blade.determinant()>0,"No negative scaling/cull inversion");
                }
                var r=NightDaggerRig.wrist(pose,false).transformPosition(new Vector3f());
                var l=NightDaggerRig.wrist(pose,true).transformPosition(new Vector3f());
                h.assertTrue(Math.abs(r.x+l.x)<1E-6 && Math.abs(r.y-l.y)<1E-6 && Math.abs(r.z-l.z)<1E-6,
                        "Left-handed wrist path mirrors the right-handed path");
            }
            h.assertTrue(motion.sample(next+motion.duration()).equals(NightDaggerMotion.IDLE),"Smooth return to persistent idle");
            next+=20;
        }
        motion.attack(next+80,20);
        h.assertTrue(motion.index()==0,"A pause restarts with forward stab");
        motion.attack(next+82,20);
        var before=motion.sample(next+83);
        motion.attack(next+83,10);
        h.assertTrue(motion.sample(next+83).equals(before),"Fast follow-up preserves the current pose");
        motion.reset();
        h.assertTrue(motion.index()==-1 && motion.sample(next+84).equals(NightDaggerMotion.IDLE),"Lifecycle reset clears the chain");
        for (double speed:new double[]{1,8,20,60,Double.NaN})
            h.assertTrue(NightDaggerMotion.durationFor(speed)>=6 && NightDaggerMotion.durationFor(speed)<=72,
                    "Cosmetic recovery remains bounded and never changes gameplay attack speed");
        motion.attack(0,20);
        h.assertTrue(motion.sample(motion.tickAt(.40)).z()<-1.05,"First attack visibly stabs forward");
        motion.attack(20,20);
        var raised=motion.sample(motion.tickAt(.30));
        var struck=motion.sample(motion.tickAt(.56));
        h.assertTrue(raised.y() - struck.y() > .34 && raised.z() - struck.z() > .48,
                "The downward accent sends the hand forward from above the sight line");
        for (int i=0;i<=24;i++) {
            var contact=motion.sample(motion.tickAt(.47 + .23*i/24));
            var tip=NightDaggerRig.wrist(contact,false).mul(NightDaggerRig.blade(false,contact.grip()))
                    .transformPosition(new Vector3f(.06375f,.5925f,0));
            h.assertTrue(tip.z()<contact.z()-.34 && Math.abs(tip.x()/-tip.z())<.05
                            && tip.y()/-tip.z()>-.12 && tip.y()/-tip.z()<.02,
                    "The reverse-grip tip stays on the forward target through HIT and follow-through");
        }
        h.assertTrue(raised.grip()==0 && struck.grip()==0,"Overhead attack retains reverse grip");
        motion.attack(40,20);
        h.assertTrue(motion.sample(motion.tickAt(.36)).grip()==180 && motion.sample(motion.tickAt(.62)).grip()==180
                        && motion.sample(motion.tickAt(.62)).x()<-.1,
                "Third attack completes the forward-grip turn BEFORE the slash");
        var interrupted=motion.sample(42);
        motion.interrupt(42);
        motion.interrupt(43);
        h.assertTrue(motion.progress(42)<0&&motion.sample(42).equals(interrupted)&&
                motion.sample(43).grip()<interrupted.grip()&&motion.sample(45).equals(NightDaggerMotion.IDLE),
                "An interrupted basic cut stops its trail and relaxes the current grip despite repeated stun updates");
        var reverse=NightDaggerRig.blade(false,0).transformDirection(new Vector3f(0,1,0)).normalize();
        var forward=NightDaggerRig.blade(false,180).transformDirection(new Vector3f(0,1,0)).normalize();
        h.assertTrue(reverse.dot(forward)<-.999,"Forward grip reverses the blade axis, not just its wide face");
        h.assertTrue(NightDaggerMotion.IDLE.x() > .5 && NightDaggerRig.VIEW_SCALE <= .75,
                "Idle grip stays at the side at reduced scale");
        // 854 x 480, vertical FOV 70, bottom quarter reserved for the compact combat panel.
        double focal = 240 / Math.tan(Math.toRadians(35));
        for (boolean left : new boolean[]{false, true}) {
            var idle = NightDaggerMotion.IDLE;
            var blade = NightDaggerRig.wrist(idle, left).mul(NightDaggerRig.blade(left, idle.grip()));
            for (var local : new Vector3f[]{new Vector3f(), new Vector3f(.06375f, .5925f, 0)}) {
                var point = blade.transformPosition(local);
                double x = focal * point.x() / -point.z();
                double y = 240 - focal * point.y() / -point.z();
                h.assertTrue(point.z() < -.1 && Math.abs(x) < 427 && (left ? -x : x) > 24 && y > 264 && y < 360,
                        "Both idle daggers clear the reticle and hotbar, projected offset " + x + ", y=" + y);
            }
        }
        // First-person weapon inspect ("影刺 · 翻刃观锋"): 30/60/120 fps gates, mirror, near-plane, VFX, interrupt & cancel.
        motion.reset();
        h.assertTrue(motion.inspect(100), "Yingxiao inspect starts from idle");
        h.assertTrue(!motion.inspect(105), "Duplicate inspect press is ignored while active");
        h.assertTrue(motion.progress(110) < 0, "Inspect never activates basic attack swing trail");
        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            for (double t = 100.0; t < 100.0 + NightDaggerMotion.INSPECT_DURATION; t += step) {
                var p1 = motion.sample(t);
                var p2 = motion.sample(t);
                h.assertTrue(p1.equals(p2), "Inspect sample is single-frame idempotent at " + fps + "fps");
                for (boolean left : new boolean[]{false, true}) {
                    for (boolean slim : new boolean[]{false, true}) {
                        var wrist = NightDaggerRig.wrist(p1, left);
                        var arm = new org.joml.Matrix4f(wrist).mul(NightDaggerRig.daggerArm(slim, left));
                        var blade = new org.joml.Matrix4f(wrist).mul(NightDaggerRig.blade(left, p1.grip()));
                        var palm = arm.transformPosition(new Vector3f((slim ? .5f : 1f) / 16 * (left ? 1 : -1), .5f, 0));
                        var grip = blade.transformPosition(new Vector3f());
                        var tip = blade.transformPosition(new Vector3f(.06375f, .5925f, 0));
                        h.assertTrue(palm.isFinite() && grip.distance(palm) < 1E-6,
                                "Inspect preserves palm-to-grip lock across arm widths/hands");
                        h.assertTrue(wrist.determinant() > 0 && blade.determinant() > 0,
                                "Inspect never inverts matrix handedness");
                        h.assertTrue(grip.z < -0.20f && tip.z < -0.20f,
                                "Inspect stays safely clear of camera near clip plane");
                    }
                }
                var rWrist = NightDaggerRig.wrist(p1, false).transformPosition(new Vector3f());
                var lWrist = NightDaggerRig.wrist(p1, true).transformPosition(new Vector3f());
                h.assertTrue(Math.abs(rWrist.x + lWrist.x) < 1E-5 && Math.abs(rWrist.y - lWrist.y) < 1E-5
                                && Math.abs(rWrist.z - lWrist.z) < 1E-5,
                        "Inspect wrist path mirrors sagittally for left-handed view");
                var rAxis = NightDaggerRig.wrist(p1, false).mul(NightDaggerRig.blade(false, p1.grip()))
                        .transformPosition(new Vector3f(0f, .5925f, 0));
                var lAxis = NightDaggerRig.wrist(p1, true).mul(NightDaggerRig.blade(true, p1.grip()))
                        .transformPosition(new Vector3f(0f, .5925f, 0));
                h.assertTrue(Math.abs(rAxis.x + lAxis.x) < 1E-5 && Math.abs(rAxis.y - lAxis.y) < 1E-5
                                && Math.abs(rAxis.z - lAxis.z) < 1E-5,
                        "Inspect blade shaft axis mirrors sagittally for left-handed view");
            }
        }
        var midInspect = motion.sample(100.0 + NightDaggerMotion.INSPECT_DURATION * 0.50);
        h.assertTrue(Math.abs(midInspect.grip() - 180.0) < 1E-6, "Inspect flips cleanly into forward grip mid-flourish");
        var vfxNorm = NightSkillHandVfx.inspectBlade(0.36, 121.6, false);
        var vfxRed = NightSkillHandVfx.inspectBlade(0.36, 121.6, true);
        h.assertTrue(!vfxNorm.isEmpty() && !vfxRed.isEmpty() && vfxRed.getFirst().alpha() < vfxNorm.getFirst().alpha(),
                "Inspect blade sheen emits finite quads and attenuates under reduced motion");
        h.assertTrue(!motion.inspecting(100.0 + NightDaggerMotion.INSPECT_DURATION)
                        && motion.sample(100.0 + NightDaggerMotion.INSPECT_DURATION).equals(NightDaggerMotion.IDLE),
                "Inspect settles smoothly back to persistent idle");
        // Continuous attack interruption from mid-inspect
        motion.inspect(200);
        var midPose = motion.sample(220);
        motion.attack(220, 20);
        h.assertTrue(!motion.inspecting(220) && motion.index() == 0 && motion.sample(220).equals(midPose),
                "Attack interrupts inspect seamlessly from current pose");
        // Cancel blend back to idle (sprint/stun/channel)
        motion.reset();
        motion.inspect(300);
        var cancelPose = motion.sample(328);
        motion.cancelInspect(328);
        h.assertTrue(!motion.inspecting(328) && motion.sample(328).equals(cancelPose)
                        && motion.sample(332).equals(NightDaggerMotion.IDLE),
                "Cancelled inspect blends smoothly back to idle");
        try {
            var loader=NightDaggerViewChecks.class.getClassLoader();
            try(var in=loader.getResourceAsStream("assets/myriad/items/yingxiao_shadow_dagger.json")) {
                h.assertTrue(in!=null,"First-person-only dagger model definition is packaged");
            }
            try(var in=loader.getResourceAsStream("assets/myriad/models/item/yingxiao_shadow_dagger.json")) {
                var json=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                h.assertTrue(json.getAsJsonArray("elements").size()==321,"Approved detailed dagger geometry is packaged");
                var display=json.getAsJsonObject("display");
                for(String hand:new String[]{"thirdperson_righthand","thirdperson_lefthand"}) {
                    var held=display.getAsJsonObject(hand);
                    var rotation=held.getAsJsonArray("rotation");
                    h.assertTrue(rotation.get(0).getAsInt()==-90 && rotation.get(1).getAsInt()==90
                                    && rotation.get(2).getAsInt()==-90,
                            "Actual weapon retains the player's approved reverse grip in both third-person hands");
                    var offset=held.getAsJsonArray("translation");
                    h.assertTrue(Math.abs(offset.get(1).getAsDouble()+1.577)<1E-6
                                    && Math.abs(offset.get(2).getAsDouble()-1.439)<1E-6,
                            "Actual weapon retains the approved palm offsets");
                    var scale=held.getAsJsonArray("scale");
                    for(int axis=0;axis<3;axis++)
                        h.assertTrue(Math.abs(scale.get(axis).getAsDouble()-1.5)<1E-6,
                                "Only third-person dagger display is enlarged to 150%, in both hands");
                }
                for(String context:new String[]{"gui","ground","fixed"})
                    h.assertTrue(display.has(context),"Dagger also defines inventory, dropped-item and frame display");
            }
            try(var in=loader.getResourceAsStream("assets/myriad/items/yingci.json")) {
                var json=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                h.assertTrue(json.getAsJsonObject("model").get("type").getAsString().equals("minecraft:model")
                                && json.getAsJsonObject("model").get("model").getAsString().equals("myriad:item/yingxiao_shadow_dagger"),
                        "Actual Yingci item uses the new dagger in third-person and inventory, not just a first-person copy");
            }
        } catch(java.io.IOException e) { throw new IllegalStateException(e); }
        System.out.println("[MYRIAD-NIGHT-FIRSTPERSON] PASS: 3-step chain, smooth reset/interruption, 4824 hand/grip poses, left/slim, no mirrored cull inversion, scoped assets");
    }
}
