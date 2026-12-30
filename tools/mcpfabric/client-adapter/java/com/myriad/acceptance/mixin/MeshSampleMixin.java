package com.myriad.acceptance.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.myriad.acceptance.MeshSamples;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.client.particle.AbilityMeshParticle;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Include view-dependent geometry (Flame Slash, Rivet and Cendu) as well as ordinary meshes. */
@Mixin(value = AbilityMeshParticle.class, remap = false)
public abstract class MeshSampleMixin {
    @ModifyVariable(method="extract", at=@At(value="STORE", ordinal=0), ordinal=0)
    private List<AbilityVfxGeometry.Quad> myriad$geometry(List<AbilityVfxGeometry.Quad> geometry,
            @Local(name="displayed") AbilityVfxPayload effect, @Local(name="visualAge") float age) {
        MeshSamples.record(effect, age, geometry);
        return geometry;
    }
}
