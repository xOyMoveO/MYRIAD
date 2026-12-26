package com.myriad.game.combat;

import com.myriad.client.firstperson.dagger.NightBasicTrail;
import com.myriad.client.firstperson.dagger.NightDaggerMotion;
import com.myriad.client.firstperson.heavy.FlameBasicTrail;
import com.myriad.client.firstperson.heavy.FlameDaoMotion;
import com.myriad.client.firstperson.ranged.ThunderBasicTrail;
import com.myriad.client.firstperson.ranged.ThunderSwordMotion;
import com.myriad.client.firstperson.*;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import java.util.*;
import net.minecraft.gametest.framework.GameTestHelper;

/** Pure camera-geometry/timeline checks, no physical-client renderer is loaded by the server. */
public final class BasicAttackTrailChecks {
    public static void verify(GameTestHelper h){
        var night=new NightDaggerMotion();var thunder=new ThunderSwordMotion();var flame=new FlameDaoMotion();
        h.assertTrue(NightBasicTrail.mesh(night,0,false).isEmpty()&&ThunderBasicTrail.mesh(thunder,0,false).isEmpty()
                &&FlameBasicTrail.mesh(flame,0,false).isEmpty(),"No idle attack glow");
        int meshes=0;
        for(int cut=0;cut<3;cut++){
            double start=cut*22;night.attack(start,20);thunder.attack(start,20);flame.attack(start,20);
            h.assertTrue(Math.abs(night.tickAt(cut==0?.40:cut==1?.47:.49)-start-MeleeStrokeTiming.HIT)<1E-6
                    && Math.abs(thunder.tickAt(.44)-start-MeleeStrokeTiming.HIT)<1E-6
                    && Math.abs(flame.tickAt(.42)-start-MeleeStrokeTiming.HIT)<1E-6,
                    "HIT falls within the submission tick for all three weapons and cuts");
            h.assertTrue(thunder.duration()>20 && flame.duration()>20 && night.duration()>20,
                    "A just-recovered press can enter directly from the preceding recovery");
            for(int role=0;role<3;role++){
                double duration=role==0?night.duration():role==1?thunder.duration():flame.duration();
                var materials=role==0?Set.of(0,NIGHT_GRAY_BLADE,NIGHT_GRAY_WAKE):role==1?Set.of(0,THUNDER_PIXEL_SEAL,THUNDER_PIXEL_BOLT):Set.of(0,FENJUE_PIXEL_SLASH,FENJUE_PIXEL_STREAM);int visible=0;
                float peakTipAlpha=0;
                for(int step=0;step<=100;step++)for(boolean left:new boolean[]{false,true}){
                    double at=start+(step==100 ? duration : step*.045);
                    var quads=role==0?NightBasicTrail.mesh(night,at,left):role==1?ThunderBasicTrail.mesh(thunder,at,left):FlameBasicTrail.mesh(flame,at,left);
                    h.assertTrue(quads.size()<=AttackTrailMesh.MAX_QUADS,"Strict local trail budget");
                    if(!quads.isEmpty())visible++;
                    for(var q:quads)if(q.material()==0){
                        peakTipAlpha=Math.max(peakTipAlpha,q.alpha());
                        h.assertTrue(q.color()==(role==0?0xF5F7FF:role==1?0xB5F5FF:0xFFAC58),"Bright tip retains silver/cyan/amber role tint");
                    }
                    validate(h,quads,materials);meshes++;
                    var repeated=role==0?NightBasicTrail.mesh(night,at,left):role==1?ThunderBasicTrail.mesh(thunder,at,left):FlameBasicTrail.mesh(flame,at,left);
                    h.assertTrue(quads.equals(repeated),"Same timestamp yields same trail, independent of render FPS/history");
                    if(step==0||step==100)h.assertTrue(quads.isEmpty(),"No trail at attack entry or after completion");
                }
                h.assertTrue(visible>30,"Every one of the nine attacks has readable swept geometry, including the stab");
                h.assertTrue(Math.abs(peakTipAlpha-(role==2?.686f:.80f))<=.01f,"Peak tip opacity matches the weapon, including the softer flame trail");
            }
        }
        // Equip animation moves the current weapon and every swept slice by the same amount.
        double at=thunder.tickAt(.42);
        var a=ThunderBasicTrail.mesh(thunder,at,false,0);var b=ThunderBasicTrail.mesh(thunder,at,false,1);
        h.assertTrue(!a.isEmpty()&&a.size()==b.size(),"Equip test is inside the real cutting phase");
        for(int i=0;i<a.size();i++)h.assertTrue(Math.abs(a.get(i).a().y-b.get(i).a().y-.48)<1E-5,"Equip progress cannot detach thunder trail");
        at=flame.tickAt(.42);a=FlameBasicTrail.mesh(flame,at,false,0);b=FlameBasicTrail.mesh(flame,at,false,1);
        h.assertTrue(!a.isEmpty()&&a.size()==b.size(),"Flame equip phase has geometry");
        for(int i=0;i<a.size();i++)h.assertTrue(Math.abs(a.get(i).a().y-b.get(i).a().y-.48)<1E-5,"Equip progress cannot detach flame trail");
        night.reset();thunder.reset();flame.reset();
        h.assertTrue(NightBasicTrail.mesh(night,45,false).isEmpty()&&ThunderBasicTrail.mesh(thunder,45,false).isEmpty()
                &&FlameBasicTrail.mesh(flame,45,false).isEmpty(),"Reset interrupts all glow immediately");
        h.assertTrue(NightBasicTrail.mesh(night,Double.NaN,false).isEmpty()&&ThunderBasicTrail.mesh(thunder,Double.POSITIVE_INFINITY,false).isEmpty()
                &&FlameBasicTrail.mesh(flame,Double.NaN,false).isEmpty(),"Invalid clock cannot create a trail");
        System.out.println("[MYRIAD-BASIC-TRAIL] PASS: "+meshes+" actual timeline/hand meshes, all nine attacks visible, themed materials/UV/budget, no idle/end/reset glow, deterministic FPS-independent samples and equip attachment");
    }
    private static void validate(GameTestHelper h,List<Quad> quads,Set<Integer> materials){
        for(var q:quads){
            h.assertTrue(materials.contains(q.material())&&q.alpha()>0&&q.alpha()<=.83,"Role-specific material and bounded brighter translucent strength");
            h.assertTrue(q.startU()>=0&&q.endU()<=1&&q.startU()<q.endU()&&q.startV()>=0&&q.endV()<=1&&q.startV()<q.endV(),"Flipbook subcell UV is safe");
            for(var p:List.of(q.a(),q.b(),q.c(),q.d()))h.assertTrue(Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z)&&p.z<-.055,"Trail finite and beyond near plane");
            h.assertTrue(q.b().subtract(q.a()).cross(q.c().subtract(q.a())).lengthSqr()>1E-14,"No zero-area emitted quads");
        }
    }
}
