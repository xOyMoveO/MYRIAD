package com.myriad.mixin.client;

import com.myriad.client.render.ClassicMonsterVisual;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(LivingEntityRenderState.class)
public abstract class ClassicMonsterStateMixin implements ClassicMonsterVisual.Holder {
    @Unique private ClassicMonsterVisual myriad$classic;

    @Override
    public ClassicMonsterVisual myriad$classicVisual(boolean create) {
        if (create && myriad$classic == null) myriad$classic = new ClassicMonsterVisual();
        return myriad$classic;
    }
}
