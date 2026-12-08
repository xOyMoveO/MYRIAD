package com.myriad.mixin.client;

import com.myriad.client.render.BuildingAnimRenderState;
import com.myriad.client.render.BuildingAnimations;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ItemDisplayEntityRenderState.class)
public final class BuildingAnimRenderStateMixin implements BuildingAnimRenderState {
    @Unique
    private BuildingAnimations.Kind myriad$buildingKind;

    @Unique
    private int myriad$buildingEntityId;

    @Unique
    private float myriad$buildingPartialTick;

    @Unique
    private ItemStackRenderState[] myriad$buildingLayers;

    @Override
    public BuildingAnimations.Kind myriad$buildingKind() {
        return myriad$buildingKind;
    }

    @Override
    public void myriad$setBuildingKind(BuildingAnimations.Kind kind) {
        this.myriad$buildingKind = kind;
    }

    @Override
    public int myriad$buildingEntityId() {
        return myriad$buildingEntityId;
    }

    @Override
    public void myriad$setBuildingEntityId(int entityId) {
        this.myriad$buildingEntityId = entityId;
    }

    @Override
    public float myriad$buildingPartialTick() {
        return myriad$buildingPartialTick;
    }

    @Override
    public void myriad$setBuildingPartialTick(float partialTick) {
        this.myriad$buildingPartialTick = partialTick;
    }

    @Override
    public ItemStackRenderState[] myriad$buildingLayers() {
        return myriad$buildingLayers;
    }

    @Override
    public void myriad$setBuildingLayers(ItemStackRenderState[] layers) {
        this.myriad$buildingLayers = layers;
    }
}
