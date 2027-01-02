package com.myriad.client.firstperson;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import java.util.*;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.client.platform.HandRenderContext;

/** Bounded local translucent/fullbright geometry using the already packaged authored pixel atlases. */
public final class AttackTrailRenderer {
    private static final Map<Integer,Identifier> IDS=Map.ofEntries(
            Map.entry(0,id("mesh_glint")),
            Map.entry(AbilityVfxMaterials.NIGHT_GRAY_BLADE,standalone("night_gray_blade")),
            Map.entry(AbilityVfxMaterials.NIGHT_GRAY_WAKE,standalone("night_gray_wake")),
            Map.entry(AbilityVfxMaterials.LINGYUAN_PIXEL_SLASH,standalone("lingyuan_pixel_slash")),
            Map.entry(AbilityVfxMaterials.LINGYUAN_PIXEL_STREAM,standalone("lingyuan_pixel_stream")),
            Map.entry(AbilityVfxMaterials.WAR_HD_EDGE,id("war_hd_edge")),
            Map.entry(AbilityVfxMaterials.WAR_HD_RIBBON,id("war_hd_ribbon")),
            Map.entry(AbilityVfxMaterials.THUNDER_PIXEL_SEAL,standalone("thunder_pixel_seal")),
            Map.entry(AbilityVfxMaterials.THUNDER_PIXEL_SLASH,standalone("thunder_pixel_slash")),
            Map.entry(AbilityVfxMaterials.THUNDER_PIXEL_BOLT,standalone("thunder_pixel_bolt")),
            Map.entry(AbilityVfxMaterials.FENJUE_PIXEL_SLASH,id("fenjue_pixel_slash")),
            Map.entry(AbilityVfxMaterials.FENJUE_PIXEL_STREAM,id("fenjue_pixel_stream")),
            Map.entry(AbilityVfxMaterials.FENJUE_HD_FIRE,id("fenjue_hd_fire")),
            Map.entry(AbilityVfxMaterials.SHUO_SLASH,id("shuo_basic_hd")),
            Map.entry(AbilityVfxMaterials.SHUO_STREAM,id("shuo_stream_hd")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_CUT,id("wind_hd_cut")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_FLOW,id("wind_hd_flow")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_NEEDLE,id("wind_hd_needle")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_FILAMENTS,id("wind_hd_filaments")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_SWEEP_EDGE,id("wind_hd_sweep_edge")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_RING_FLECKS,id("wind_hd_ring_flecks")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_PAPER,id("ink_hd_paper")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_STAMP,id("ink_hd_stamp")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_BRUSH,id("ink_hd_brush")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_CHAIN,id("ink_hd_chain")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_SCRAPS,id("ink_hd_scraps")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_GILT,id("ink_hd_gilt")),
            Map.entry(com.myriad.character.ability.AbilityVfxMaterials.INK_HD_FIBERS,id("ink_hd_fibers")),
            Map.entry(AbilityVfxMaterials.HERB_HD_VINE,id("herb_hd_vine")),
            Map.entry(AbilityVfxMaterials.HERB_HD_RIM,id("herb_hd_rim")),
            Map.entry(AbilityVfxMaterials.HERB_HD_THREAD,id("herb_hd_thread")),
            Map.entry(AbilityVfxMaterials.HERB_HD_DEW,id("herb_hd_dew")),
            Map.entry(AbilityVfxMaterials.HERB_HD_LEAF,id("herb_hd_leaf")),
            Map.entry(AbilityVfxMaterials.HERB_HD_PETAL,id("herb_hd_petal")),
            Map.entry(AbilityVfxMaterials.YIKE_HD_RING,standalone("yike_hd_ring")),
            Map.entry(AbilityVfxMaterials.YIKE_HD_ARC,standalone("yike_hd_arc")),
            Map.entry(AbilityVfxMaterials.YIKE_HD_STREAM,standalone("yike_hd_stream")),
            Map.entry(AbilityVfxMaterials.YIKE_HD_SPARK,standalone("yike_hd_spark")),
            Map.entry(AbilityVfxMaterials.YIKE_HD_MOTES,standalone("yike_hd_motes")),
            Map.entry(AbilityVfxMaterials.KEHENG_HD_RING,id("keheng_hd_ring")),
            Map.entry(AbilityVfxMaterials.KEHENG_HD_ARC,id("keheng_hd_arc")),
            Map.entry(AbilityVfxMaterials.KEHENG_HD_STREAM,id("keheng_hd_stream")),
            Map.entry(AbilityVfxMaterials.KEHENG_HD_SPARK,id("keheng_hd_spark")),
            Map.entry(AbilityVfxMaterials.KEHENG_HD_MOTES,id("keheng_hd_motes")),
            Map.entry(AbilityVfxMaterials.LUOXIA_WAKE,id("luoxia_wake")),
            Map.entry(AbilityVfxMaterials.LUOXIA_IMPACT,id("luoxia_impact")),
            Map.entry(AbilityVfxMaterials.JIE_ARC,id("jie_arc")),
            Map.entry(AbilityVfxMaterials.JIE_RIFT,id("jie_rift")),
            Map.entry(AbilityVfxMaterials.JIE_BURST,id("jie_burst")));
    private AttackTrailRenderer(){}
    private static Identifier id(String name){return Identifier.fromNamespaceAndPath("myriad","textures/particle/vfx/"+name+".png");}
    private static Identifier standalone(String name){return Identifier.fromNamespaceAndPath("myriad","textures/vfx/"+name+".png");}
    public static void submit(HandRenderContext event,List<Quad> quads){
        submit(event.getPoseStack(),event.getSubmitNodeCollector(),quads);
    }
    public static void submit(com.mojang.blaze3d.vertex.PoseStack stack,net.minecraft.client.renderer.SubmitNodeCollector collector,List<Quad> quads){
        if(quads.isEmpty())return;
        var groups=new LinkedHashMap<Integer,List<Quad>>();
        // Translucent quads sorted back to front; immutable snapshots outlive this render callback.
        quads.stream().limit(AttackTrailMesh.MAX_QUADS).sorted(Comparator.comparingDouble(q->(q.a().z+q.b().z+q.c().z+q.d().z)/4))
                .forEach(q->groups.computeIfAbsent(q.material(),key->new ArrayList<>()).add(q));
        for(var group:groups.entrySet()){
            int mat=group.getKey();
            var texture=IDS.get(mat);if(texture==null)continue;
            // Standalone lingyuan_pixel_stream is square; all other trimmed trails share particle textures.
            float vScale=mat==AbilityVfxMaterials.LINGYUAN_PIXEL_STREAM?1f:AbilityVfxMaterials.vTrimScale(mat);
            var snapshot=List.copyOf(group.getValue());
            collector.submitCustomGeometry(stack,RenderTypes.entityTranslucent(texture),(pose,buffer)->{
                for(var q:snapshot){
                    Vec3 qa=q.a(),qb=q.b(),qc=q.c(),qd=q.d();
                    if(vScale<1f){
                        Vec3 mAD=qa.lerp(qd,.5),mBC=qb.lerp(qc,.5);
                        qa=mAD.lerp(qa,vScale);qb=mBC.lerp(qb,vScale);qc=mBC.lerp(qc,vScale);qd=mAD.lerp(qd,vScale);
                    }
                    int color=((int)(Math.clamp(q.alpha(),0,1)*255)<<24)|q.color();
                    float v0=q.startV(),v1=q.endV();if(q.reverseV()){float swap=v0;v0=v1;v1=swap;}
                    var normal=qb.subtract(qa).cross(qc.subtract(qa)).normalize();
                    vertex(buffer,pose,qa,q.startU(),v1,color,normal);vertex(buffer,pose,qb,q.endU(),v1,color,normal);
                    vertex(buffer,pose,qc,q.endU(),v0,color,normal);vertex(buffer,pose,qd,q.startU(),v0,color,normal);
                }
            });
        }
    }
    private static void vertex(VertexConsumer buffer,com.mojang.blaze3d.vertex.PoseStack.Pose pose,Vec3 p,float u,float v,int color,Vec3 normal){
        buffer.addVertex(pose.pose(),(float)p.x,(float)p.y,(float)p.z).setColor(color).setUv(u,v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(pose,(float)normal.x,(float)normal.y,(float)normal.z);
    }
}
