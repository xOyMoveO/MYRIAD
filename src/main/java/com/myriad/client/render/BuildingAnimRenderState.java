package com.myriad.client.render;

import net.minecraft.client.renderer.item.ItemStackRenderState;

/** Duck interface on ItemDisplayEntityRenderState carrying layered building animation state. */
public interface BuildingAnimRenderState {
    BuildingAnimations.Kind myriad$buildingKind();
    void myriad$setBuildingKind(BuildingAnimations.Kind kind);

    int myriad$buildingEntityId();
    void myriad$setBuildingEntityId(int entityId);

    float myriad$buildingPartialTick();
    void myriad$setBuildingPartialTick(float partialTick);

    ItemStackRenderState[] myriad$buildingLayers();
    void myriad$setBuildingLayers(ItemStackRenderState[] layers);
}
