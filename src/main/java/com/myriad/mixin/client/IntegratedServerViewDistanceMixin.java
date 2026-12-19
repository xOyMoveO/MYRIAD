package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.player.PlayerLifecycleSystem;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 在内置服（单人及局域网联机）启用 MYRIAD 时，直接限制 IntegratedServer 每刻计算的视距与模拟距离上限，
 * 既对房主与局域网玩家生效，也避免与客户端渲染距离设置反复互改刷屏，关闭模组后自动恢复原设置。
 */
@Mixin(IntegratedServer.class)
public abstract class IntegratedServerViewDistanceMixin {
    @ModifyExpressionValue(
            method = "tickServer",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 0)
    )
    private int myriad$capViewDistance(int original) {
        return PlayerLifecycleSystem.shouldCapServerDistances()
                ? Math.min(original, PlayerLifecycleSystem.MAX_VIEW_DISTANCE)
                : original;
    }

    @ModifyExpressionValue(
            method = "tickServer",
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 1)
    )
    private int myriad$capSimulationDistance(int original) {
        return PlayerLifecycleSystem.shouldCapServerDistances()
                ? Math.min(original, PlayerLifecycleSystem.MAX_SIMULATION_DISTANCE)
                : original;
    }
}
