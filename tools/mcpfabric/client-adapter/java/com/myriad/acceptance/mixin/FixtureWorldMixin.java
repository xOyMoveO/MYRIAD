package com.myriad.acceptance.mixin;

import dev.mcpfabric.McpFabric;
import dev.mcpfabric.handlers.support.Takeover;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the experimental-lifecycle prompt for the launcher's verified synthetic fixture. */
@Mixin(WorldOpenFlows.class)
public abstract class FixtureWorldMixin {
    @Inject(method = "askForBackup", at = @At("HEAD"), cancellable = true)
    private void myriad$enterFixture(LevelStorageSource.LevelStorageAccess access, boolean oldCustomized,
            Runnable proceed, Runnable cancel, CallbackInfo ci) {
        String fixture = System.getProperty("myriad.fixture", "");
        if (oldCustomized || fixture.isBlank() || !fixture.equals(access.getLevelId())
                || !Boolean.getBoolean("myriad.acceptance") || Takeover.paused()) return;
        McpFabric.LOGGER.info("[myriad-acceptance] Entering experimental test fixture {}", fixture);
        ci.cancel();
        proceed.run();
    }
}
