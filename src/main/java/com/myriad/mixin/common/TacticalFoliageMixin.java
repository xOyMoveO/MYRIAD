package com.myriad.mixin.common;

import com.myriad.game.lane.VisionSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep vanilla hit tests for every block except the two decorative plants in a tactical patch. */
@Mixin(ClipContext.class)
abstract class TacticalFoliageMixin {
    @Shadow @Final private ClipContext.Block block;

    @Inject(method = "getBlockShape", at = @At("HEAD"), cancellable = true)
    private void myriad$ignoreBrushOutline(BlockState state, BlockGetter blocks, BlockPos pos,
            CallbackInfoReturnable<VoxelShape> result) {
        if (block == ClipContext.Block.OUTLINE && (state.is(Blocks.FERN) || state.is(Blocks.SHORT_GRASS))
                && blocks instanceof Level level && VisionSystem.tacticalFoliage(level, pos)) {
            result.setReturnValue(Shapes.empty());
        }
    }
}
