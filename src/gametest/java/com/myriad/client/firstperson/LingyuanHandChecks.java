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
    }
}
