package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.platform.HandRenderContext;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.core.Direction;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;

/** Existing authored textures in a bounded local view layer. Never world-space floating particles. */
public final class ThunderSkillHandRenderer {
    private static final String[] TEXTURES={"thunder_pixel_slash","thunder_pixel_bolt","thunder_pixel_impact","thunder_pixel_seal","thunder_pixel_corona","thunder_pixel_pillar"};
    private static final Identifier[] IDS=Arrays.stream(TEXTURES).map(n->Identifier.fromNamespaceAndPath("myriad","textures/particle/vfx/"+n+".png")).toArray(Identifier[]::new);
    private ThunderSkillHandRenderer(){}
    private static final Identifier SWORD = Identifier.fromNamespaceAndPath("myriad", "item/tianxing_thunder_longsword");

    /** Use the same item pass and depth as the sword, even when hand-pass effects are culled. */
    public static void inlay(HandRenderContext event, PoseStack stack, List<Quad> marks) {
        if (marks.isEmpty()) return;
        var sprite = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.ITEMS).getSprite(SWORD);
        var emissive = RenderTypes.entityTranslucentEmissive(sprite.atlasLocation());
        var material = new BakedQuad.MaterialInfo(sprite, net.minecraft.client.renderer.chunk.ChunkSectionLayer.TRANSLUCENT,
                emissive, emissive, emissive, 0, null, 15);
        // Sample the silver highlight in the sword's 256px texture, tinted by the active rune.
        long uv = UVPair.pack(sprite.getU(207.5f / 256), sprite.getV(2.5f / 256));
        var faces = new ArrayList<BakedQuad>();
        for (var q : marks) {
            faces.add(new BakedQuad(q.a().toVector3f(), q.b().toVector3f(), q.c().toVector3f(), q.d().toVector3f(),
                    uv, uv, uv, uv, Direction.UP, material));
        }
        event.getSubmitNodeCollector().submitItem(stack, ItemDisplayContext.NONE, 0xF000F0,
                OverlayTexture.NO_OVERLAY, 0, new int[]{0xFF000000 | marks.getFirst().color()}, ItemQuads.split(faces),
                ItemStackRenderState.FoilType.NONE);
    }

    public static void submit(HandRenderContext event,PoseStack stack,List<Quad> quads){
        if(quads.isEmpty())return;
        var groups=new LinkedHashMap<Integer,List<Quad>>();
        for(var q:quads)groups.computeIfAbsent(q.material(),k->new ArrayList<>()).add(q);
        for(var group:groups.entrySet()){
            int index=group.getKey()-com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_SLASH;if(index<0||index>=IDS.length)continue;
            var snapshot=List.copyOf(group.getValue());
            event.getSubmitNodeCollector().submitCustomGeometry(stack,RenderTypes.entityTranslucentEmissive(IDS[index]),(pose,buffer)->{
                for(var q:snapshot){
                    int color=((int)(Math.clamp(q.alpha(),0,1)*255)<<24)|q.color();
                    float v0=q.startV(),v1=q.endV();if(q.reverseV()){float swap=v0;v0=v1;v1=swap;}
                    Vec3 normal=q.b().subtract(q.a()).cross(q.c().subtract(q.a())).normalize();
                    vertex(buffer,pose,q.a(),q.startU(),v1,color,normal);
                    vertex(buffer,pose,q.b(),q.endU(),v1,color,normal);
                    vertex(buffer,pose,q.c(),q.endU(),v0,color,normal);
                    vertex(buffer,pose,q.d(),q.startU(),v0,color,normal);
                }
            });
        }
    }
    private static void vertex(VertexConsumer buffer,PoseStack.Pose pose,Vec3 v,float u,float vv,int color,Vec3 normal){
        buffer.addVertex(pose.pose(),(float)v.x,(float)v.y,(float)v.z).setColor(color).setUv(u,vv)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(pose,(float)normal.x,(float)normal.y,(float)normal.z);
    }
}
