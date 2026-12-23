package com.myriad.client.firstperson;

import com.myriad.client.firstperson.heavy.FlameDaoMotion;
import com.myriad.client.firstperson.heavy.FlameDaoContact;
import com.myriad.client.firstperson.heavy.FlameDaoHeat;
import com.myriad.client.firstperson.heavy.FlameDaoRig;
import com.myriad.client.firstperson.*;
import net.minecraft.gametest.framework.GameTestHelper;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Real view-rig maths, not a Minecraft client visual or server hit-timing test. */
public final class FlameDaoViewChecks {
    private static void verifyContact(GameTestHelper h) {
        var contact = new FlameDaoContact();
        contact.begin(10, 4000);
        h.assertTrue(contact.sample(11) == 11, "Whiff never stalls the blade");
        contact.confirm(4000, 4001, 11, true);
        contact.confirm(4001, 4001, 11, false);
        h.assertTrue(Math.abs(contact.sample(12.5) - 11.15) < 1e-6, "One molten hold for all victims");
        contact.begin(14, 4004);
        contact.confirm(4003, 4004, 14, true);
        h.assertTrue(contact.sample(15) == 15, "Previous window cannot confirm this cut");
        contact.confirm(4007, 4008, 18, true);
        h.assertTrue(contact.sample(19) == 19, "Late contact discarded");
        contact.reset();
        contact.begin(1, 20);
        contact.confirm(20, 20, 1, false);
        h.assertTrue(contact.sample(1.8) == 1.8 && contact.sample(2) < 2, "Early receipt waits for HIT");
        contact.cancel();
        h.assertTrue(contact.sample(2.1) == 2.1, "Cancel drops pending recoil");
        contact.begin(32, 260);
        contact.rate(32, .5);
        contact.confirm(260, 260, 32, true);
        h.assertTrue(Math.abs(contact.sample(33.7) - 32.85) < 1e-6, "Half-rate hit reaches the authored contact pose");
        h.assertTrue(Math.abs(contact.sample(35.2) - 32.925) < 1e-6, "Real-time molten pause under half speed");
        double before = contact.sample(36);
        contact.rate(36, 1);
        h.assertTrue(contact.sample(36) == before && Math.abs(contact.sample(42) - contact.sample(41) - 1) < 1e-6,
                "Removing slow preserves pose and restores normal recovery");
        contact.reset();
        h.assertTrue(!contact.confirmed() && contact.sample(0) == 0, "Changing worlds clears contact and rate");
    }

    private static void verifyHeat(GameTestHelper h) {
        for (int fps : new int[]{30, 60, 120}) {
            var motion = new FlameDaoMotion();
            var contact = new FlameDaoContact();
            for (int i = 0; i < 3; i++) {
                int start = 20 * i;
                motion.attack(start, 12);
                contact.begin(start, 9000 + start);
                contact.confirm(9000 + start, 9000 + start, start, true);
                for (int n = 0; n < fps; n++) {
                    double now = start + n * 20d / fps;
                    double t = contact.sample(now);
                    h.assertTrue(t == contact.sample(now) && t <= now && t >= now - 1.36, "Stable visual clock");
                    var frame = motion.frame(t);
                    for (boolean left : new boolean[]{false, true}) {
                        var m = FlameDaoRig.wrist(frame.pose(), 0, left).mul(FlameDaoRig.blade(frame, left));
                        for (int state = 0; state <= 3; state++) {
                            var quads = FlameDaoHeat.mesh(m, state, now);
                            h.assertTrue(quads.isEmpty() == (state == 0) && quads.size() <= 14, "Heat mesh budget");
                            for (var q : quads) for (var v : java.util.List.of(q.a(), q.b(), q.c(), q.d()))
                                h.assertTrue(Double.isFinite(v.lengthSqr()) && v.z < -.051, "Heat clears near plane");
                        }
                    }
                }
            }
        }
    }

    private static void verifyGarb(GameTestHelper h) {
        h.assertTrue(FlameDaoHeat.GARB_PARTS.size() == 5, "Five Fenjue third-person garb bone groups");
        for (String part : FlameDaoHeat.GARB_PARTS) {
            h.assertTrue(FlameDaoViewChecks.class.getResource("/assets/myriad/models/item/" + part + ".json") != null,
                    "Packaged garb model: " + part);
            h.assertTrue(FlameDaoViewChecks.class.getResource("/assets/myriad/items/" + part + ".json") != null,
                    "Packaged garb item definition: " + part);
        }
        h.assertTrue(FlameDaoViewChecks.class.getResource("/assets/myriad/textures/item/fenjue_garb.png") != null,
                "Packaged fenjue_garb texture");
        h.assertTrue(FlameDaoHeat.furnaceGlowQuads(0, 12f, false).isEmpty(), "Normal heat has dormant back furnace");
        var red = FlameDaoHeat.furnaceGlowQuads(1, 12f, false);
        var overheat = FlameDaoHeat.furnaceGlowQuads(2, 12f, false);
        var locked = FlameDaoHeat.furnaceGlowQuads(3, 12f, false);
        h.assertTrue(red.size() == 6 && locked.size() == 6 && overheat.size() == 14,
                "Back furnace shows 3-slit core on Red/Locked and adds twin exhaust flames on Overheat");
        h.assertTrue(FlameDaoHeat.furnaceGlowQuads(2, 12f, true).size() == 14,
                "Reduced motion preserves finite overheat furnace glow");
        for (var q : overheat) {
            for (var v : java.util.List.of(q.a(), q.b(), q.c(), q.d())) {
                h.assertTrue(Double.isFinite(v.lengthSqr()), "Finite furnace glow geometry");
            }
        }
    }

    private static void verifyInspect(GameTestHelper h) {
        var motion = new FlameDaoMotion();
        var idleFrame = motion.frame(0);
        var idleBlade = FlameDaoRig.wrist(idleFrame.pose(), 0, false).mul(FlameDaoRig.blade(idleFrame, false, 0));
        h.assertTrue(!motion.inspect(Double.NaN), "Invalid clock rejected");
        h.assertTrue(motion.inspect(10.0) && motion.inspecting(10.0), "Inspect starts when idle");
        h.assertTrue(!motion.inspect(15.0), "Duplicate inspect ignored while active");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(FlameDaoMotion.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + FlameDaoMotion.INSPECT_DURATION * i / steps;
                var f = motion.frame(t);
                double extra = motion.inspectRoll(t);
                var right = FlameDaoRig.wrist(f.pose(), 0, false).mul(FlameDaoRig.blade(f, false, extra));
                var left = FlameDaoRig.wrist(f.pose(), 0, true).mul(FlameDaoRig.blade(f, true, extra));
                h.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0 && left.determinant() > 0,
                        "Fenjue inspect finite and positive-handed at fps=" + fps);
                var rg = right.getTranslation(new Vector3f());
                var lg = left.getTranslation(new Vector3f());
                h.assertTrue(Math.abs(rg.x + lg.x) < 1e-5f && Math.abs(rg.y - lg.y) < 1e-5f && Math.abs(rg.z - lg.z) < 1e-5f,
                        "Fenjue inspect bilateral grip mirror");
                var rt = right.transformPosition(new Vector3f(0, 1.390625f, 0));
                var lt = left.transformPosition(new Vector3f(0, 1.390625f, 0));
                h.assertTrue(Math.abs(rt.x + lt.x) < 1e-4f && Math.abs(rt.y - lt.y) < 1e-4f && Math.abs(rt.z - lt.z) < 1e-4f,
                        "Fenjue inspect bilateral tip mirror");
                h.assertTrue(rg.z <= -.25f && rt.z < -.10f, "Fenjue inspect clears near plane");
                h.assertTrue(right.equals(FlameDaoRig.wrist(motion.frame(t).pose(), 0, false)
                        .mul(FlameDaoRig.blade(motion.frame(t), false, motion.inspectRoll(t))), 1e-6f),
                        "Fenjue inspect single-frame idempotence");
            }
        }
        h.assertTrue(!motion.inspecting(10.0 + FlameDaoMotion.INSPECT_DURATION)
                && FlameDaoRig.wrist(motion.frame(10.0 + FlameDaoMotion.INSPECT_DURATION).pose(), 0, false)
                        .mul(FlameDaoRig.blade(motion.frame(10.0 + FlameDaoMotion.INSPECT_DURATION), false, 0))
                        .equals(idleBlade, 1e-5f), "Fenjue inspect settles back to exact idle");
        // Interrupt by attack preserves exact blade transform at interruption tick.
        h.assertTrue(motion.inspect(100.0), "Inspect restarts after settle");
        double cutAt = 122.0;
        var preFrame = motion.frame(cutAt);
        var preBlade = FlameDaoRig.wrist(preFrame.pose(), 0, false)
                .mul(FlameDaoRig.blade(preFrame, false, motion.inspectRoll(cutAt)));
        h.assertTrue(motion.attack(cutAt, 14.0) && !motion.inspecting(cutAt), "Attack immediately takes over inspect");
        var postFrame = motion.frame(cutAt);
        var postBlade = FlameDaoRig.wrist(postFrame.pose(), 0, false).mul(FlameDaoRig.blade(postFrame, false, 0));
        h.assertTrue(preBlade.equals(postBlade, 1e-4f), "Attack inherits exact Fenjue inspect pose & roll");
        // Smooth sprint/stun cancel returns cleanly to idle.
        motion.reset();
        motion.inspect(200.0);
        var cancelBefore = motion.sample(220.0);
        motion.cancelInspect(220.0);
        h.assertTrue(motion.sample(220.0).equals(cancelBefore) && motion.sample(224.0).equals(FlameDaoMotion.IDLE),
                "Fenjue inspect cancel blends smoothly to idle");
    }

    public static void verify(GameTestHelper h){
        verifyContact(h);
        verifyHeat(h);
        verifyGarb(h);
        verifyInspect(h);
        h.assertTrue(FlameDaoRig.allowed(true,"fenjue",true,true),"Only own living Fenjue dao view enabled");
        h.assertTrue(!FlameDaoRig.allowed(false,"fenjue",true,true)&&!FlameDaoRig.allowed(true,"tianxing",true,true)
                &&!FlameDaoRig.allowed(true,"fenjue",false,true)&&!FlameDaoRig.allowed(true,"fenjue",true,false),"Role/mod/camera-life/item gates");
        var motion=new FlameDaoMotion();int poses=0;
        for(int cut=0;cut<3;cut++){
            double start=cut*22;h.assertTrue(motion.attack(start,20)&&motion.index()==cut,"Three accepted cuts cycle");
            h.assertTrue(!motion.attack(start,20)&&motion.index()==cut,"Same-tick duplicate cannot advance combo");
            for(int i=0;i<=120;i++)for(float equip:new float[]{0,.5f,1})for(boolean left:new boolean[]{false,true})for(boolean slim:new boolean[]{false,true}){
                var frame=motion.frame(start+motion.duration()*i/120);
                var wrist=FlameDaoRig.wrist(frame.pose(),equip,left);
                var arm=FlameDaoRig.hand(frame.pose(),equip,left).mul(FlameDaoRig.arm(slim,left));
                var blade=new Matrix4f(wrist).mul(FlameDaoRig.blade(frame,left));
                var palm=arm.transformPosition(new Vector3f((slim?.5f:1)/16*(left?1:-1),.5f,0));
                var end=FlameDaoRig.forearmEnd(left);
                var sleeveAxis=arm.transformDirection(new Vector3f(0,1,0)).normalize();
                h.assertTrue(sleeveAxis.dot(new Vector3f(palm).sub(end).normalize())>.9999f,
                        "Fist and sleeve stay on the same straight axis at every grip position");
                h.assertTrue(end.isFinite()&&end.y/-end.z<-Math.tan(Math.toRadians(55)),"Forearm continues below even a 110-degree vertical field, no visible elbow/end cap");
                h.assertTrue(palm.isFinite()&&palm.distance(blade.transformPosition(new Vector3f()))<1E-6,"Fist/handle remain attached in all skin/equip/hand variants");
                h.assertTrue(blade.isFinite()&&wrist.determinant()>0&&blade.determinant()>0,"Finite rotations, no mirror winding flip");
                if(frame.progress()>=.21&&frame.progress()<=.64){
                    var shaft=blade.transformDirection(new Vector3f(0,1,0)).normalize();
                    var travel=FlameDaoRig.travel(frame,left);
                    var transverse=new Vector3f(travel).sub(new Vector3f(shaft).mul(travel.dot(shaft))).normalize();
                    var edge=blade.transformDirection(new Vector3f(1,0,0)).normalize();
                    var normal=blade.transformDirection(new Vector3f(0,0,1)).normalize();
                    h.assertTrue(edge.dot(transverse)>.999,"Single sharp +X edge leads actual travel, not broad-face slap");
                    h.assertTrue(Math.abs(normal.dot(transverse))<.002,"Blade plane contains cutting direction");
                }
                poses++;
            }
            var from=tip(motion.frame(motion.tickAt(.20)));var to=tip(motion.frame(motion.tickAt(.65)));
            float dx=to.x/-to.z-from.x/-from.z,dy=to.y/-to.z-from.y/-from.z;
            h.assertTrue(cut==0?dx<-.5&&dy<-.35:cut==1?dx>.5&&dy>.35:dx<-.5&&Math.abs(dy)<.05,
                    "Projected descending / rising / horizontal cut paths: "+cut+" dx="+dx+" dy="+dy);
        }
        for(boolean left:new boolean[]{false,true}){
            var frame=new FlameDaoMotion().frame(0);var b=FlameDaoRig.wrist(frame.pose(),0,left).mul(FlameDaoRig.blade(frame,left));
            var edge=b.transformDirection(new Vector3f(1,0,0)).normalize();
            var side=b.transformDirection(new Vector3f(0,0,1)).normalize();
            h.assertTrue(Math.abs(side.dot(b.getTranslation(new Vector3f()).normalize()))>.82 && Math.abs(edge.z)<.45,"The broad resting face is visible from the camera on either side");
        }
        motion.reset();motion.attack(0,20);
        var before=motion.frame(4);var pose=before.pose();
        var right=FlameDaoRig.wrist(pose,0,false).mul(FlameDaoRig.blade(before,false));
        motion.attack(4,20);var after=motion.frame(4);
        var next=FlameDaoRig.wrist(after.pose(),0,false).mul(FlameDaoRig.blade(after,false));
        h.assertTrue(after.pose().equals(pose)&&right.equals(next,1E-5f),"Fast restart preserves exact wrist and edge twist");
        motion.attack(200,20);h.assertTrue(motion.index()==0,"Long pause starts first cut");
        motion.attack(10,20);h.assertTrue(motion.index()==0,"Tick rollback starts first cut");
        h.assertTrue(!motion.attack(Double.NaN,20)&&motion.sample(Double.POSITIVE_INFINITY).equals(FlameDaoMotion.IDLE),"Invalid clock is safe");
        for(float bad:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY})
            h.assertTrue(FlameDaoRig.wrist(FlameDaoMotion.IDLE,bad,false).isFinite(),"Invalid equip interpolation safe");
        for(double recovery:new double[]{1,20,100,Double.NaN}){
            motion.reset();motion.attack(0,recovery);
            h.assertTrue(motion.duration()>=6&&motion.duration()<=72,"Cosmetic duration follows bounded attack speed");
            h.assertTrue(motion.sample(motion.duration()).equals(FlameDaoMotion.IDLE),"Completion returns idle");
        }
        motion.reset();h.assertTrue(motion.index()==-1&&motion.frame(100).cut()==-1,"Reset clears combo");
        System.out.println("[MYRIAD-FENJUE-FIRSTPERSON] PASS: "+poses+" skin/equip/hand palm attachments, real sharp-edge/travel alignment; descending/rising/horizontal paths, continuity/clock/lifecycle and bounded duration");
    }
    private static Vector3f tip(FlameDaoMotion.Frame f){
        return FlameDaoRig.wrist(f.pose(),0,false).mul(FlameDaoRig.blade(f,false)).transformPosition(new Vector3f(0,1.390625f,0));
    }
}
