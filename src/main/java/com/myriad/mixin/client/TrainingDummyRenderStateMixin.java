package com.myriad.mixin.client;

import com.myriad.client.render.TrainingDummyRenderState;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(VillagerRenderState.class)
public final class TrainingDummyRenderStateMixin implements TrainingDummyRenderState {
    @Unique
    private boolean myriad$trainingDummy;

    @Unique
    private boolean myriad$friendlyDummy;

    @Unique
    private float myriad$dummyYaw;

    @Unique
    private float myriad$dummyHurt;

    @Unique
    private final ItemStackRenderState myriad$dummyItem = new ItemStackRenderState();

    @Override
    public boolean myriad$isTrainingDummy() {
        return myriad$trainingDummy;
    }

    @Override
    public void myriad$setTrainingDummy(boolean value) {
        this.myriad$trainingDummy = value;
    }

    @Override
    public boolean myriad$isFriendlyDummy() {
        return myriad$friendlyDummy;
    }

    @Override
    public void myriad$setFriendlyDummy(boolean value) {
        this.myriad$friendlyDummy = value;
    }

    @Override
    public float myriad$dummyYaw() {
        return myriad$dummyYaw;
    }

    @Override
    public void myriad$setDummyYaw(float yaw) {
        this.myriad$dummyYaw = yaw;
    }

    @Override
    public float myriad$dummyHurt() {
        return myriad$dummyHurt;
    }

    @Override
    public void myriad$setDummyHurt(float hurt) {
        this.myriad$dummyHurt = hurt;
    }

    @Override
    public ItemStackRenderState myriad$dummyItem() {
        return myriad$dummyItem;
    }
}
