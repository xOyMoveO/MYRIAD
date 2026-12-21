package com.myriad.client.firstperson;

import com.myriad.character.skills.tianxing.ThunderSwordKinematics;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.client.firstperson.ranged.ThunderSkillHandVfx;
import com.myriad.client.firstperson.ranged.ThunderSkillMotion;
import com.myriad.client.firstperson.ranged.ThunderSkillRig;
import com.myriad.client.firstperson.ranged.ThunderSwordMotion;
import com.myriad.client.firstperson.ranged.ThunderSwordRig;
import com.myriad.client.firstperson.*;
import com.myriad.character.skills.tianxing.*;
import com.myriad.network.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.*;
import static com.myriad.network.payload.ThunderSkillViewPayload.*;

public final class ThunderSkillViewChecks {
    private static AbilityVfxPayload mark(int stage) {
        return new AbilityVfxPayload(1, 2, 1, 3, com.myriad.character.ability.AbilityVfxGeometry.SHIELD,
                Vec3.ZERO, new Vec3(0,0,1), .5f, stage, 6, 100, false);
    }

    public static void verify(GameTestHelper h){
        var one = ThunderSkillHandVfx.passive(1, false, 12);
        var two = ThunderSkillHandVfx.passive(2, false, 12);
        h.assertTrue(ThunderSkillHandVfx.passive(0, false, 12).isEmpty()
                && !one.isEmpty() && two.stream().allMatch(q -> q.a().y > .08 && q.c().y < .26)
                && two.stream().anyMatch(q -> q.c().x < 0) && two.stream().anyMatch(q -> q.a().x > 0)
                && one.stream().noneMatch(q -> q.a().x > .06),
                "A second hit lights the opposite quillon, reset leaves no guard mark");
        var still = ThunderSkillHandVfx.passive(2, true, 0, true);
        h.assertTrue(!still.isEmpty() && still.equals(ThunderSkillHandVfx.passive(2, true, 9, true))
                        && !two.equals(ThunderSkillHandVfx.passive(2, false, 9)),
                "Reduced motion freezes the guard pulse without dropping the count or spine");
        var winding = ThunderSkillHandVfx.winding(12,1.36,.77);
        h.assertTrue(winding.size()<=48 && winding.stream().map(q -> q.material()).distinct().count()==3
                && winding.stream().anyMatch(q -> q.a().z < -.05)
                && winding.stream().anyMatch(q -> q.a().z > .05)
                && winding.equals(ThunderSkillHandVfx.winding(12,1.36,.77))
                && !winding.equals(ThunderSkillHandVfx.winding(13,1.36,.77)),
                "Resonance wraps both sides of the blade, stable within one frame and animated between ticks");
        var spine = ThunderSkillHandVfx.passive(0, true, 12);
        h.assertTrue(spine.stream().anyMatch(q -> q.a().y < .32 && q.b().y > 1.34)
                && ThunderSkillHandVfx.passive(0, false, 13).isEmpty(),
                "Only a ready resonance illuminates the blade from collar to tip");
        for (boolean low : new boolean[]{false,true}) {
            var single = ThunderVfxGeometry.build(mark(1), 1, low);
            var paired = ThunderVfxGeometry.build(mark(2), 1, low);
            h.assertTrue(!single.isEmpty() && single.stream().allMatch(q -> q.a().y < 1.12)
                    && paired.stream().anyMatch(q -> q.a().y > 1.12)
                    && paired.stream().allMatch(q -> q.a().y < 1.55),
                    "One low charged mark or two distinct heights below the head, including reduced effects");
        }
        var stun = ThunderVfxGeometry.build(mark(3), 2, true);
        var slow = ThunderVfxGeometry.build(mark(4), 2, true);
        h.assertTrue(stun.stream().anyMatch(q -> q.c().y > 2.3)
                && slow.stream().anyMatch(q -> q.c().y > 2.3)
                && slow.stream().anyMatch(q -> q.a().y < .24)
                && stun.stream().noneMatch(q -> q.a().y < .24),
                "Paralysis drops a short bolt, only the slow branch circles the ankles");
        for (int fps : new int[]{30, 60, 120}) {
            var motion = new ThunderSkillMotion();
            motion.accept(new ThunderSkillViewPayload(ARC_READY,6,100,1),100,0,ThunderSwordMotion.IDLE);
            for (int i = 0; i < fps * .3; i++) {
                var frame = motion.sample(100 + i * 20.0 / fps);
                var right = ThunderSkillRig.sword(frame, false).transformPosition(new Vector3f(0, ThunderSwordKinematics.TIP, 0));
                var left = ThunderSkillRig.sword(frame, true).transformPosition(new Vector3f(0, ThunderSwordKinematics.TIP, 0));
                h.assertTrue(right.isFinite() && left.isFinite() && right.z < -.05 && left.z < -.05
                                && right.distance(-left.x, left.y, left.z) < .0001,
                        "Mirrored W tip stays ahead of near plane at " + fps + " fps");
            }
        }
        var signatures=new HashSet<String>();int count=0;
        for(int action=0;action<=8;action++){
            var m=new ThunderSkillMotion();h.assertTrue(m.accept(new ThunderSkillViewPayload(action,14,100,1),100,0,ThunderSwordMotion.IDLE),"Confirmed thunder hand cue");
            var peak=m.sample(106);signatures.add(peak.main().toString()+peak.off()+peak.showBlade());
            h.assertTrue(peak.showBlade(),"Each skill keeps the weapon readable with player arms hidden");
            for(int i=0;i<120;i++)for(boolean left:new boolean[]{false,true})for(boolean slim:new boolean[]{false,true}){
                double time=100+14*i/120.0;var f=m.sample(time);var sword=ThunderSkillRig.sword(f,left);
                if (action == ARC_READY || action == SLASH_READY) {
                    boolean slash = action == SLASH_READY;
                    var expected = ThunderSwordKinematics.tip(slash ? ThunderSwordKinematics.LEFT_GUARD : ThunderSwordKinematics.LOW,
                            f.progress() / (slash ? ThunderSwordKinematics.SLASH_SETTLE : ThunderSwordKinematics.ARC_SETTLE), left);
                    var q = ThunderSkillHandVfx.camera(f,time,left).getFirst();
                    var center = q.a().lerp(q.c(), .5);
                    h.assertTrue(center.distanceTo(new Vec3(expected.x,expected.y,expected.z)) < 1E-5,
                            "Both hands share the server windup tip");
                }
                if (action == GROUND && i == 0)
                    h.assertTrue(ThunderSkillHandVfx.camera(f,time,left,sword,true).size() == 2,
                            "Reduced blink retains the tip marker without its streak");
                var arm=ThunderSkillRig.main(f,left).mul(ThunderSwordRig.arm(slim,left));
                var palm=arm.transformPosition(new Vector3f((slim?.5f:1f)/16*(left?1:-1),.5f,0));
                h.assertTrue(sword.determinant()>0&&palm.distance(sword.transformPosition(new Vector3f()))<1E-6,"Every skill: same palm and real sword grip, no inverted model");
                if(action==SLASH_FIRE&&f.progress()>.25&&f.progress()<.67){
                    var motion=new ThunderSwordMotion.Frame(f.main(),f.before(),f.after(),1,0);
                    var shaft=sword.transformDirection(new Vector3f(0,1,0)).normalize();var travel=ThunderSwordRig.travel(motion,left);
                    var transverse=new Vector3f(travel).sub(new Vector3f(shaft).mul(travel.dot(shaft))).normalize();
                    h.assertTrue(sword.transformDirection(new Vector3f(1,0,0)).normalize().dot(transverse)>.999,"Slash leads with sharp edge, not the sword's flat face");
                }
                if(f.showOff())h.assertTrue(ThunderSkillRig.off(f,left).determinant()>0,"Offhand anatomical transform remains proper");
                for(var q:ThunderSkillHandVfx.camera(f,time,left))for(var at:List.of(q.a(),q.b(),q.c(),q.d()))
                    h.assertTrue(Double.isFinite(at.x)&&Double.isFinite(at.y)&&at.z<-.05,"Local lightning stays in front of camera");
                h.assertTrue(ThunderSkillHandVfx.camera(f,time,left).size()<=48&&ThunderSkillHandVfx.blade(f,time).size()<=48,"Bounded local quad budgets");
                if(action==GROUND&&f.progress()>=.27&&f.progress()<=.74){
                    var second=ThunderSkillRig.off(f,left).transformPosition(new Vector3f());
                    h.assertTrue(second.distance(sword.transformPosition(new Vector3f(0,-.28f,0)))<1E-6,"Both palms actually clasp the handle during plunge");
                }
                if(action==JUDGMENT_READY&&f.progress()>=.18){
                    var off=ThunderSkillRig.off(f,left).transformPosition(new Vector3f());
                    h.assertTrue(off.distance(sword.transformPosition(new Vector3f(-.075f,(float)ThunderSkillRig.wipeHeight(f.progress()),0)))<1E-6,"Left palm follows actual blade from bottom to top");
                }
                count++;
            }
            h.assertTrue(!m.active(114)&&!m.sample(114).showOff(),"Timeout restores idle and offhand");
        }
        h.assertTrue(signatures.size()>=8,"Different skills/stages have genuinely different gestures");
        var ground=new ThunderSkillMotion();ground.accept(new ThunderSkillViewPayload(GROUND,14,100,1),100,0,ThunderSwordMotion.IDLE);
        var axis=ThunderSkillRig.sword(ground.sample(109),false).transformDirection(new Vector3f(0,1,0)).normalize();
        h.assertTrue(axis.y<-.95,"Ground stab points the actual blade down");
        h.assertTrue(ThunderSkillRig.wipeHeight(.95)>ThunderSkillRig.wipeHeight(.2)+.8,"Blade wipe progresses upward");
        var m=new ThunderSkillMotion();m.accept(new ThunderSkillViewPayload(SLASH_READY,10,100,3),100,0,ThunderSwordMotion.IDLE);
        h.assertTrue(m.sample(109).main().x()<-.3&&m.sample(109).main().y()>=0,"Slash charges at upper-left");
        h.assertTrue(m.accept(new ThunderSkillViewPayload(SLASH_FIRE,10,110,3),110,0,ThunderSwordMotion.IDLE),"Authoritative release follows completed windup");
        h.assertTrue(!m.accept(new ThunderSkillViewPayload(SLASH_READY,10,100,3),111,0,ThunderSwordMotion.IDLE),"Late ready cannot overwrite release");
        m.accept(new ThunderSkillViewPayload(CANCEL,0,111,3),111,0,ThunderSwordMotion.IDLE);
        h.assertTrue(!m.active(111)&&!m.accept(new ThunderSkillViewPayload(SLASH_FIRE,10,110,3),111,0,ThunderSwordMotion.IDLE),"Cancel token cannot revive");
        h.assertTrue(!m.accept(new ThunderSkillViewPayload(GROUND,14,100,2),111,0,ThunderSwordMotion.IDLE),"Old cast rejected");
        m.reset();h.assertTrue(!m.accept(new ThunderSkillViewPayload(GROUND,14,100,1),120,20,ThunderSwordMotion.IDLE),"Expired network cue rejected");
        h.assertTrue(!new ThunderSkillViewPayload(11,8,100,1).valid()&&!new ThunderSkillViewPayload(1,90,100,1).valid(),"Invalid cue rejected");
        var aim=ThunderSkillMotion.aim(8);h.assertTrue(aim.showOff()&&!ThunderSkillHandVfx.camera(aim,108,false).isEmpty(),"Synced aiming has left-hand thunder");
        verifyRecovery(h);
        var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try{var cue=new ThunderSkillViewPayload(JUDGMENT_READY,12,100,9);ThunderSkillViewPayload.CODEC.encode(buf,cue);h.assertTrue(cue.equals(ThunderSkillViewPayload.CODEC.decode(buf)),"Thunder cue wire roundtrip");}finally{buf.release();}
        Vec3 forward=new Vec3(0,0,1);
        h.assertTrue(ThunderJudgmentSkill.inside(new Vec3(8*Math.sin(Math.PI/3),0,4),forward)
                &&!ThunderJudgmentSkill.inside(new Vec3(0,0,8.01),forward)&&!ThunderJudgmentSkill.inside(new Vec3(0,0,-1),forward)
                &&!ThunderJudgmentSkill.inside(new Vec3(5*Math.sin(Math.toRadians(61)),0,5*Math.cos(Math.toRadians(61))),forward),"Exact 8-block / 120-degree sector boundaries");
        var warning=new AbilityVfxPayload(1,-1,1,7,com.myriad.character.ability.AbilityVfxGeometry.CHARGE,Vec3.ZERO,forward,8,120,4,100,false);
        h.assertTrue(ThunderVfxGeometry.build(warning,1,false).stream().flatMap(q->java.util.stream.Stream.of(q.a(),q.b(),q.c(),q.d())).allMatch(p->Math.abs(p.y)<.001),"Judgment telegraph is a ground fan, not an early attack");
        System.out.println("[MYRIAD-THUNDER-SKILL-VIEW] PASS: "+count+" actual grip/skin/mirror poses, physical second grip/wipe, distinct cues, aiming, wire/stale/cancel, exact fan and warning");
    }

    private static void verifyRecovery(GameTestHelper h){
        for(int action:new int[]{SLASH_READY,JUDGMENT_READY,ThunderSkillMotion.AIM}){
            var skill=new ThunderSkillMotion();
            ThunderSkillMotion.Frame before;
            if(action==ThunderSkillMotion.AIM){
                before=ThunderSkillMotion.aim(8);
                skill.settle(before,108);
            }else{
                skill.accept(new ThunderSkillViewPayload(action,14,100,1),100,0,ThunderSwordMotion.IDLE);
                before=skill.sample(108);
                skill.accept(new ThunderSkillViewPayload(CANCEL,0,108,1),108,0,ThunderSwordMotion.IDLE);
            }
            var recovery=skill.recovery(108);
            h.assertTrue(recovery!=null&&recovery.from().equals(before)&&recovery.amount(108)==0
                    &&recovery.amount(109.5)==.5f&&skill.recovery(111)==null,"Cancel starts at the visible charge or aim and settles in three ticks");
            var neutral=skill.sample(109);
            h.assertTrue(!skill.active(109)&&ThunderSkillHandVfx.camera(neutral,109,false).isEmpty()
                    &&ThunderSkillHandVfx.blade(neutral,109).isEmpty(),"Settling neither blocks a new attack nor emits canceled hand effects");
            for(boolean left:new boolean[]{false,true}){
                var held=List.of(ThunderSkillRig.main(before,left),ThunderSkillRig.blade(before,left),ThunderSkillRig.off(before,left));
                var rest=List.of(ThunderSwordRig.wrist(ThunderSwordMotion.IDLE,0,left),ThunderSwordRig.blade(left),ThunderSkillRig.off(neutral,left));
                for(int i=0;i<held.size();i++){
                    var start=ThunderSkillRig.recover(held.get(i),rest.get(i),0);
                    var end=ThunderSkillRig.recover(held.get(i),rest.get(i),1);
                    h.assertTrue(start.equals(held.get(i),1E-5f)&&end.equals(rest.get(i),1E-5f),
                            "The cancel preserves the rendered wrist, blade face and support palm on both hands");
                }
            }
        }
    }
}
