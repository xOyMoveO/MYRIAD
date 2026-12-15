package com.myriad.client.render;

import net.minecraft.client.renderer.item.ItemStackRenderState;

/** Client render-state hook attached to VillagerRenderState for MYRIAD training dummies. */
public interface TrainingDummyRenderState {
    boolean myriad$isTrainingDummy();

    void myriad$setTrainingDummy(boolean value);

    boolean myriad$isFriendlyDummy();

    void myriad$setFriendlyDummy(boolean value);

    float myriad$dummyYaw();

    void myriad$setDummyYaw(float yaw);

    float myriad$dummyHurt();

    void myriad$setDummyHurt(float hurt);

    ItemStackRenderState myriad$dummyItem();
}
