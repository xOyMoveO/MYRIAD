package com.myriad.client.particle;

import com.myriad.character.ability.AbilityVfxMaterials;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Lazy standalone particle layers for large hero flipbooks so they stay out of the global particles atlas. */
final class VfxSheetLayers {
    private static final SingleQuadParticle.Layer[] LAYERS = new SingleQuadParticle.Layer[AbilityVfxMaterials.MAX + 1];
    private static final Set<SingleQuadParticle.Layer> GLOW_LAYERS = Collections.newSetFromMap(new IdentityHashMap<>());

    static {
        for (int material = 1; material <= AbilityVfxMaterials.MAX; material++) {
            String path = AbilityVfxMaterials.standaloneTexture(material);
            if (path == null) continue;
            Identifier texture = Identifier.fromNamespaceAndPath("myriad", path);
            boolean glow = AbilityVfxMaterials.hanzeGlow(material)
                    || material == AbilityVfxMaterials.LINGYUAN_PIXEL_FILAMENT
                    || material == AbilityVfxMaterials.LINGYUAN_PIXEL_MOTES;
            SingleQuadParticle.Layer layer = glow
                    ? CenduGlowLayer.forTexture(texture)
                    : new SingleQuadParticle.Layer(true, texture, RenderPipelines.TRANSLUCENT_PARTICLE,
                            SingleQuadParticle.Layer.TRANSLUCENT.oitPipelineSet());
            LAYERS[material] = layer;
            if (glow) GLOW_LAYERS.add(layer);
        }
    }

    private VfxSheetLayers() {}

    static SingleQuadParticle.Layer layer(int material) {
        return material >= 0 && material < LAYERS.length ? LAYERS[material] : null;
    }

    static boolean isGlow(SingleQuadParticle.Layer layer) {
        return GLOW_LAYERS.contains(layer);
    }
}
