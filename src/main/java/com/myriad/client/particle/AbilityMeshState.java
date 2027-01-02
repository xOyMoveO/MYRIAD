package com.myriad.client.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/** Finite arbitrary quads submitted through Minecraft's normal particle pipeline. */
final class AbilityMeshState extends QuadParticleRenderState {
    private record Entry(Quad q,Vec3 camera,float u0,float u1,float v0,float v1,float nearAlpha,double depth,int light,SingleQuadParticle.Layer layer) {}
    private final List<Entry> mesh=new ArrayList<>();
    private final java.util.Set<SingleQuadParticle.Layer> standaloneLayers=new java.util.LinkedHashSet<>();
    private boolean hasModels,hasFlame,hasGround,hasOrdinary,hasGlow;
    void addMesh(Quad q,Vec3 camera,net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,float nearAlpha) {
        addMesh(q,camera,sprite,nearAlpha,0xF000F0);
    }
    void addMesh(Quad q,Vec3 camera,net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,float nearAlpha,int light) {
        addMesh(q,camera,sprite,nearAlpha,light,false);
    }
    void addMesh(Quad q,Vec3 camera,net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,float nearAlpha,int light,boolean flame) {
        float vScale=AbilityVfxMaterials.vTrimScale(q.material());
        if(vScale<1f){
            Vec3 mAD=q.a().lerp(q.d(),.5), mBC=q.b().lerp(q.c(),.5);
            q=new Quad(mAD.lerp(q.a(),vScale),mBC.lerp(q.b(),vScale),mBC.lerp(q.c(),vScale),mAD.lerp(q.d(),vScale),
                    q.color(),q.alpha(),q.material(),q.reverseV(),q.startU(),q.endU(),q.startV(),q.endV());
        }
        SingleQuadParticle.Layer standalone=VfxSheetLayers.layer(q.material());
        float u0,u1,v0,v1;
        if(standalone!=null){
            u0=q.startU();u1=q.endU();v0=q.startV();v1=q.endV();
        }else{
            u0=sprite.getU0();u1=sprite.getU1();v0=sprite.getV0();v1=sprite.getV1();
            float range=u1-u0;u1=u0+range*q.endU();u0=u0+range*q.startU();
            float vRange=v1-v0;v1=v0+vRange*q.endV();v0=v0+vRange*q.startV();
        }
        if(q.reverseV()){float swap=v0;v0=v1;v1=swap;}
        if(q.material()==0){u0=u1=(u0+u1)*.5f;v0=v1=(v0+v1)*.5f;}
        double dx=(q.a().x+q.b().x+q.c().x+q.d().x)*.25-camera.x;
        double dy=(q.a().y+q.b().y+q.c().y+q.d().y)*.25-camera.y;
        double dz=(q.a().z+q.b().z+q.c().z+q.d().z)*.25-camera.z;
        if(mesh.size()<16384){
            SingleQuadParticle.Layer layer;
            if (standalone != null) {
                layer = standalone;
                standaloneLayers.add(standalone);
            } else if (AbilityVfxMaterials.cenduGlow(q.material())
                    || AbilityVfxMaterials.hanzeGlow(q.material())
                    || q.material()==AbilityVfxMaterials.LINGYUAN_PIXEL_FILAMENT
                    || q.material()==AbilityVfxMaterials.LINGYUAN_PIXEL_MOTES) {
                layer = CenduGlowLayer.LAYER;
                hasGlow = true;
            } else if (flame && AbilityVfxMaterials.flameGround(q.material())) {
                layer = FlameTransparentLayer.GROUND;
                hasGround = true;
            } else if (flame) {
                layer = FlameTransparentLayer.LAYER;
                hasFlame = true;
            } else {
                layer = SingleQuadParticle.Layer.TRANSLUCENT;
                hasOrdinary = true;
            }
            mesh.add(new Entry(q,camera,u0,u1,v0,v1,nearAlpha,dx*dx+dy*dy+dz*dz,light,layer));
            hasModels|=q.material()>=com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING
                    &&q.material()<=com.myriad.character.ability.AbilityVfxMaterials.RIVET_MODEL
                    ||q.material()==com.myriad.character.ability.AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL
                    ||q.material()==com.myriad.character.ability.AbilityVfxMaterials.NIGHT_NEEDLE_MODEL
                    ||q.material()>=com.myriad.character.ability.AbilityVfxMaterials.NIGHT_GRAY_BLADE
                    &&q.material()<=com.myriad.character.ability.AbilityVfxMaterials.NIGHT_GRAY_IMPACT
                    ||q.material()>=com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_SLASH
                    &&q.material()<=com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PROJECTILE_MODEL
                    ||q.material()>=com.myriad.character.ability.AbilityVfxMaterials.FENJUE_PIXEL_SLASH
                    &&q.material()<=com.myriad.character.ability.AbilityVfxMaterials.FENJUE_CRISP_SLASH;}
    }
    int remaining(){return 16384-mesh.size();}
    void sortTranslucent(){hasModels=true;}
    /** A closed sword is accepted whole, never cut off at the frame budget. */
    boolean addModelBatch(List<Quad> quads,Vec3 camera,net.minecraft.client.particle.SpriteSet sprites,float nearAlpha){
        int count=0;for(var q:quads)if(modelFaceVisible(q,camera))count++;
        if(count>remaining())return false;
        for(var q:quads)if(modelFaceVisible(q,camera))addMesh(q,camera,sprites.get(Math.clamp(q.material(),0,
                com.myriad.character.ability.AbilityVfxMaterials.MAX),com.myriad.character.ability.AbilityVfxMaterials.MAX),nearAlpha);
        return true;
    }
    private static boolean modelFaceVisible(Quad q,Vec3 camera){
        if(q.material()!=com.myriad.character.ability.AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.NIGHT_NEEDLE_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PROJECTILE_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.INK_HD_HEAD_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.INK_BANNER_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.FROST_PROJECTILE_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.HERB_HD_SEED_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.WIND_HD_WING_MODEL
                &&!com.myriad.character.ability.WarSpiritModels.material(q.material())
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.KEHENG_PROJECTILE_MODEL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.YIKE_PROJECTILE_MODEL
                &&q.material()!=AbilityVfxMaterials.OPERA_STEEL && q.material()!=AbilityVfxMaterials.OPERA_SILK
                &&q.material()!=AbilityVfxMaterials.QINUO_METAL
                &&q.material()!=com.myriad.character.ability.AbilityVfxMaterials.RIVET_MODEL)return true;
        return q.b().subtract(q.a()).cross(q.c().subtract(q.a())).dot(camera.subtract(q.a()))>1E-10;
    }
    @Override public void clear(){super.clear();mesh.clear();standaloneLayers.clear();hasModels=hasFlame=hasGround=hasOrdinary=hasGlow=false;}
    @Override public boolean isEmpty(){return mesh.isEmpty();}
    @Override public java.util.Set<SingleQuadParticle.Layer> layers(){
        var layers=new java.util.LinkedHashSet<SingleQuadParticle.Layer>();
        if(hasOrdinary)layers.add(SingleQuadParticle.Layer.TRANSLUCENT);
        if(hasGround)layers.add(FlameTransparentLayer.GROUND);
        if(hasFlame)layers.add(FlameTransparentLayer.LAYER);
        if(hasGlow)layers.add(CenduGlowLayer.LAYER);
        layers.addAll(standaloneLayers);
        return java.util.Collections.unmodifiableSet(layers);
    }
    @Override public void submit(SubmitNodeCollector collector,CameraRenderState camera) {
        if(!isEmpty())collector.submitQuadParticleGroup(this);
    }
    @Override public void buildLayer(SingleQuadParticle.Layer layer,VertexConsumer builder) {
        // Closed sword meshes and overlapping ash-gray planes share one back-to-front order.
        if(layer!=CenduGlowLayer.LAYER&&!VfxSheetLayers.isGlow(layer)&&(hasModels||hasFlame||hasGround))
            mesh.sort(java.util.Comparator.comparingDouble(Entry::depth).reversed());
        for(var e:mesh) {
            if(!e.layer.equals(layer))continue;
            var q=e.q;int argb=((int)(Math.clamp(q.alpha()*e.nearAlpha,0,1)*255)<<24)|q.color();
            vertex(builder,q.a(),e,argb,e.u0,e.v1,0,1);vertex(builder,q.b(),e,argb,e.u1,e.v1,1,1);
            vertex(builder,q.c(),e,argb,e.u1,e.v0,1,0);vertex(builder,q.d(),e,argb,e.u0,e.v0,0,0);
        }
    }
    private static void vertex(VertexConsumer b,Vec3 p,Entry e,int color,float u,float v,int col,int row) {
        int light=e.light;
        if (e.layer==FlameTransparentLayer.GROUND) light=groundLight(e.q,light,col,row);
        Vec3 relative=p.subtract(e.camera);
        b.addVertex((float)relative.x,(float)relative.y,(float)relative.z).setUv(u,v).setColor(color).setLight(light);
    }

    // UV2 uses the low byte of each short for light. The dedicated shader decodes
    // tile coordinates from the spare bits before sampling the vanilla lightmap.
    static int groundLight(Quad q,int light,int col,int row) {
        boolean ring=q.material()==AbilityVfxMaterials.FENJUE_FLOW_RING;
        if (!ring && q.material()!=AbilityVfxMaterials.FENJUE_FLOW_FIELD) return light;
        float u=col==0?q.startU():q.endU(), v=row==0?q.startV():q.endV();
        int x=Math.round((u*4-(int)(q.startU()*4))*32);
        int y=Math.round((v*2-(int)(q.startV()*2))*32);
        boolean pool=q.endU()-q.startU()>.24f;
        return light | ((1+x+(ring?64:0))<<8) | ((1+y+(pool?64:0))<<24);
    }
}
