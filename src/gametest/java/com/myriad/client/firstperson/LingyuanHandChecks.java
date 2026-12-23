package com.myriad.client.firstperson;

import com.myriad.client.firstperson.blade.LingyuanHandMotion;
import com.myriad.client.firstperson.blade.LingyuanHandRig;
import java.util.HashSet;
import net.minecraft.gametest.framework.GameTestHelper;
import org.joml.Vector3f;
import static com.myriad.character.skills.lingyuan.LingyuanHandCues.*;

public final class LingyuanHandChecks {
    public static void verify(GameTestHelper h) {
        var m=new LingyuanHandMotion();
        var poses=new HashSet<LingyuanHandMotion.Pose>();
        for(int skill=2;skill<=7;skill++){
            m.reset();
            m.cue(skill,skill==2?DASH:skill==7?GATHER:CAST,0,7,1);
            poses.add(m.pose(2));
            for(double t=0;t<=12;t+=.25) for(boolean left:new boolean[]{false,true}) {
                var sword=LingyuanHandRig.sword(m,t,left,.17f);
                for(boolean slim:new boolean[]{false,true}){
                    var arm=LingyuanHandRig.arm(m.pose(t),left,false,slim,.17f,sword);
                    float x=(slim?.5f:1f)/16*(left?-1:1);
                    var palm=arm.transformPosition(new Vector3f(-x,.5f,0));
                    h.assertTrue(palm.distance(sword.getTranslation(new Vector3f()))<1e-5 && sword.determinant()>0,
                            "Both hands attach blade grip without mirroring model winding");
                }
            }
            h.assertTrue(m.pose(12).equals(LingyuanHandMotion.IDLE),"Every hand move has a finite return");
        }
        h.assertTrue(poses.size()==6,"Six distinct silhouettes");
        m.reset();
        m.cue(0,BASIC,0,9,20);
        var idle = LingyuanHandRig.sword(m,0,false,0).transformPosition(new Vector3f(0,1.20625f,0));
        var point = LingyuanHandRig.sword(m,MeleeStrokeTiming.HIT,false,0).transformPosition(new Vector3f(0,1.20625f,0));
        h.assertTrue(point.z < idle.z - .7 && point.y < -.28 && Math.abs(point.x) < .28,
                "First attack presents a clear forward thrust under the reticle");
        for (int swing = 0; swing < 3; swing++) {
            double start = 4 * swing;
            var before = m.pose(start);
            if (swing > 0) m.cue(0, BASIC, start, 9, 6);
            h.assertTrue(m.pose(start).equals(before) && m.pose(start + MeleeStrokeTiming.HIT).point() > .95
                    && m.pose(start + MeleeStrokeTiming.END_OF_CUT).point() >= .7,
                    "Each renewed flight guides with two fingers through contact and follow-through");
        }
        var guided = m.pose(10);
        m.cue(3, CAST, 10, 12, 0);
        h.assertTrue(m.pose(10).equals(guided) && m.pose(20).equals(LingyuanHandMotion.IDLE),
                "Recall picks up the current gesture and releases it");
        m.reset();
        m.cue(0,BASIC,0,9,20);
        var earlier = m.pose(1-MeleeStrokeTiming.ENTRY_SAMPLE);
        var during = m.pose(1);
        m.cue(0,BASIC,1,9,20);
        h.assertTrue(m.pose(1).equals(during) &&
                m.pose(1.008).grip().subtract(during.grip()).dot(during.grip().subtract(earlier.grip())) > 0,
                "The next attack initially carries the current grip direction");
        m.reset();
        for(int i=0;i<4;i++){
            m.cue(0,BASIC,20*i,9,20);
            h.assertTrue(m.combo()==i%3,"Accepted swings rotate across three moves");
        }
        m.cue(0,BASIC,120,9,20);
        h.assertTrue(m.combo()==0,"Pause resets combo");
        m.cue(7,CHOP,130,6,.5);
        var hand=m.pose(132);
        m.cue(7,STOP,132,7,0);
        h.assertTrue(m.pose(132).equals(hand)&&m.pose(136).equals(LingyuanHandMotion.IDLE),"Interrupt unloads the chop instead of replaying impact");
        verifyInspect(h);
    }

    private static void verifyInspect(GameTestHelper h) {
        var m = new LingyuanHandMotion();
        var idle = LingyuanHandRig.sword(m, 0, false, 0);
        h.assertTrue(m.inspect(10.0) && m.inspecting(10.0) && m.active(10.0), "Lingyuan inspect starts when idle");
        h.assertTrue(!m.inspect(15.0), "Duplicate Lingyuan inspect ignored while active");
        h.assertTrue(Double.isNaN(m.basicStart(20.0)), "Lingyuan inspect does not emit attack trail");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(LingyuanHandMotion.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + LingyuanHandMotion.INSPECT_DURATION * i / steps;
                var right = LingyuanHandRig.sword(m, t, false, 0);
                var left = LingyuanHandRig.sword(m, t, true, 0);
                h.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0 && left.determinant() > 0,
                        "Lingyuan inspect finite and positive-handed at fps=" + fps);
                var rg = right.getTranslation(new Vector3f());
                var lg = left.getTranslation(new Vector3f());
                h.assertTrue(Math.abs(rg.x + lg.x) < 1e-5f && Math.abs(rg.y - lg.y) < 1e-5f && Math.abs(rg.z - lg.z) < 1e-5f,
                        "Lingyuan inspect bilateral grip mirror");
                var rt = right.transformPosition(new Vector3f(0, 1.20625f, 0));
                var lt = left.transformPosition(new Vector3f(0, 1.20625f, 0));
                h.assertTrue(Math.abs(rt.x + lt.x) < 1e-4f && Math.abs(rt.y - lt.y) < 1e-4f && Math.abs(rt.z - lt.z) < 1e-4f,
                        "Lingyuan inspect bilateral tip mirror");
                h.assertTrue(rg.z <= -.25f && rt.z < -.10f, "Lingyuan inspect clears near plane");
                h.assertTrue(right.equals(LingyuanHandRig.sword(m, t, false, 0), 1e-6f),
                        "Lingyuan inspect single-frame idempotence");
            }
        }
        h.assertTrue(!m.inspecting(10.0 + LingyuanHandMotion.INSPECT_DURATION)
                && LingyuanHandRig.sword(m, 10.0 + LingyuanHandMotion.INSPECT_DURATION, false, 0).equals(idle, 1e-5f),
                "Lingyuan inspect returns cleanly to idle");
        // Interrupt mid-360 spin with an attack preserves exact sword matrix (no roll pop!).
        m.inspect(100.0);
        double midSpin = 128.0;
        var before = LingyuanHandRig.sword(m, midSpin, false, 0);
        m.cue(0, BASIC, midSpin, 9, 20);
        h.assertTrue(!m.inspecting(midSpin) && LingyuanHandRig.sword(m, midSpin, false, 0).equals(before, 1e-4f),
                "Lingyuan attack mid-spin preserves exact blade orientation without roll pop");
        m.reset();
        m.inspect(200.0);
        var cancelBefore = LingyuanHandRig.sword(m, 224.0, false, 0);
        m.cancelInspect(224.0);
        h.assertTrue(LingyuanHandRig.sword(m, 224.0, false, 0).equals(cancelBefore, 1e-4f)
                && LingyuanHandRig.sword(m, 228.5, false, 0).equals(idle, 1e-5f),
                "Lingyuan inspect cancel unwinds smoothly to idle");
    }
}
